package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.models.BondFrame
import io.github.fate_grand_automata.scripts.models.BondValue
import io.github.fate_grand_automata.scripts.modules.BondReader
import io.github.fate_grand_automata.scripts.modules.NoBondEngine
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bond suite: reads a full 16:9 frame with the production BondReader and compares it with the case labels.
 * kind: "normal" (five columns: [base, bonus], "MAX" or "UNKNOWN"), "popup" (level-up popup),
 * or "other" (a frame that is not a bond result).
 *
 * The bond screen is read by the engine alone (issue #811 step 3b), on the engine the providers give
 * ([BondEngineCase]). Without the engine in the build a normal or popup case reports itself skipped with
 * [BondEngineCase.NOT_IN_BUILD], which `run.py --native` turns into a failure; an "other" frame is read without an
 * engine, since nothing on it is read. `engineRequired` (the result columns, 0..4, of a normal case, or `true` for a
 * popup's level) makes the engine's own answer of those crops required. `engineBlank` (result columns, 0..4) names the
 * empty columns of a normal case: the engine must answer them Blank.
 *
 * An `engineUnavailable` popup case reads the frame as a run whose engine is unavailable does ([NoBondEngine], the
 * binding of a build without the engine): the level is unknown with the engine's reason, and the MAX stop follows the
 * digit-width rule alone (`expected_stop`). It runs on every build.
 */
internal fun FixtureApi.verifyBond(): JSONObject {
    if (case.optBoolean("engineUnavailable")) return verifyBondEngineUnavailable()
    if (case.getString("kind") == "other") {
        val frame = BondReader(this).read()
        check(frame is BondFrame.Other) { "expected a non-bond frame, got $frame" }
        return JSONObject().put("frame", frame::class.java.simpleName)
    }
    val engineCase = BondEngineCase(this)
    // Whatever fails, from reading the case on, the engine is closed, so that one case's failure leaves no engine open.
    try {
        return verifyBondRead(engineCase)
    } finally {
        engineCase.close()
    }
}

private fun FixtureApi.verifyBondRead(engineCase: BondEngineCase): JSONObject {
    val result = JSONObject()
    val engine = engineCase.engine
    if (engine == null) {
        val problems = engineCase.finish(emptyList(), emptySet(), emptyList(), result)
        check(problems.isEmpty()) { "bond engine: ${problems.joinToString()} | $result" }
        return result.put("skipped", BondEngineCase.NOT_IN_BUILD)
    }
    val reader = BondReader(this, engine = engine)
    val frame = reader.read()
    result.put("frame", frame::class.java.simpleName)
    result.put("evidence", JSONArray(reader.lastColumns.map { it.compact() }))
    // Per result column (0..4), or 0 for the popup's level; the engine's reads are matched to them below.
    val expectedByColumn = mutableMapOf<Int, String?>()
    val requiredColumns = mutableSetOf<Int>()
    when (case.getString("kind")) {
        "normal" -> {
            check(frame is BondFrame.Normal) { "expected a normal bond result, got $frame | ${result.get("evidence")}" }
            val columns = JSONArray(frame.values.map { value ->
                when (value) {
                    is BondValue.Gain -> JSONArray(listOf(value.base, value.bonus))
                    BondValue.Max -> "MAX"
                    BondValue.Unknown -> "UNKNOWN"
                }
            })
            result.put("columns", columns)
            val skipped = case.optJSONObject("skipColumns") ?: JSONObject()
            result.put("skippedColumns", skipped)
            for (key in skipped.keys()) {
                require(key.toInt() in 0..4 && skipped.getString(key).isNotBlank()) { "column skip needs an index and reason" }
            }
            val expected = case.getJSONArray("expected")
            check(expected.length() == 5 && columns.length() == 5)
            for (index in 0..4) if (!skipped.has(index.toString())) {
                check(columns.get(index).toString() == expected.get(index).toString()) {
                    "column ${index + 1}: ${columns.get(index)} != ${expected.get(index)} | ${result.get("evidence")}"
                }
            }
            val wanted = case.optJSONArray("engineRequired")?.let { list -> (0 until list.length()).map { list.getInt(it) }.toSet() }.orEmpty()
            for (index in 0..4) {
                val label = expected.get(index)
                if (label == "MAX") continue
                if (index in wanted) requiredColumns += index
                expectedByColumn[index] = label.toString().replace(" ", "").takeUnless { skipped.has(index.toString()) || label == "UNKNOWN" }
            }
            // An empty column (`engineBlank`, the result columns 0..4) is answered Blank by the engine.
            val blank = case.optJSONArray("engineBlank")?.let { list -> (0 until list.length()).map { list.getInt(it) } }.orEmpty()
            for (index in blank) {
                check(reader.lastColumns.firstOrNull { it.column == index }?.reason == BondReader.BLANK_REASON) {
                    "column ${index + 1} was not read blank by the engine | ${result.get("evidence")}"
                }
            }
        }
        "popup" -> {
            check(frame is BondFrame.LevelUp) { "expected a level-up popup, got $frame" }
            putPopup(result, frame, reader)
            expectedByColumn[0] = case.optIntOrNull("expected_level")?.toString()
            if (case.optBoolean("engineRequired")) requiredColumns += 0
        }
        else -> error("Unknown bond kind ${case.getString("kind")}")
    }
    // The engine is asked for the columns that are not MAX and not clipped, in column order: the n-th read belongs
    // to the n-th such column, which is not the n-th column when one before it was clipped.
    val (columns, accepted) = if (frame is BondFrame.LevelUp) listOf(0) to listOf(reader.lastLevelByEngine) else {
        val asked = reader.lastColumns.filter { it.value != BondValue.Max && it.reason != BondReader.CLIPPED_REASON }
        asked.map { it.column } to asked.map { it.reason == BondReader.ENGINE_REASON }
    }
    val report = JSONObject()
    val expected = columns.map { expectedByColumn[it] }
    val required = columns.indices.filter { columns[it] in requiredColumns }.toSet()
    val problems = engineCase.finish(expected, required, accepted, report) +
        (requiredColumns - columns.toSet()).sorted().map { "the engine was not asked for column ${it + 1} (clipped or MAX)" }
    check(problems.isEmpty()) { "bond engine: ${problems.joinToString()} | $report" }
    return result.put("engineCase", report)
}

/** A popup read with no engine: the level is unknown with its reason, and the width rule alone decides the stop. */
private fun FixtureApi.verifyBondEngineUnavailable(): JSONObject {
    check(case.getString("kind") == "popup") { "engineUnavailable is a popup case" }
    val reader = BondReader(this, engine = NoBondEngine)
    val frame = reader.read()
    check(frame is BondFrame.LevelUp) { "expected a level-up popup, got $frame" }
    val result = JSONObject().put("frame", frame::class.java.simpleName).put("engine", "unavailable (NoBondEngine)")
    putPopup(result, frame, reader)
    val reason = reader.lastLevelUnknownReason
    check(frame.reachedLevel == null && reason != null && reason.startsWith("Unavailable: ")) {
        "an unavailable engine must leave the level unknown with its reason: $frame, $reason"
    }
    return result
}

private fun FixtureApi.putPopup(result: JSONObject, frame: BondFrame.LevelUp, reader: BondReader) {
    val level = frame.reachedLevel
    val column = frame.resultIndex
    result.put("level", level ?: JSONObject.NULL).put("column", column ?: JSONObject.NULL)
    result.put("atLeastTen", frame.atLeastTen ?: JSONObject.NULL)
    result.put("levelUnknownReason", reader.lastLevelUnknownReason ?: JSONObject.NULL)
    if (case.has("expected_stop")) {
        check((frame.atLeastTen == true) == case.getBoolean("expected_stop")) { "unexpected popup stop: $frame | $result" }
    }
    check(level == case.optIntOrNull("expected_level")) { "level $level != ${case.opt("expected_level")} | $result" }
    check(column == case.optIntOrNull("expected_column")) { "column $column != ${case.opt("expected_column")}" }
}

private fun JSONObject.optIntOrNull(key: String): Int? = if (has(key) && !isNull(key)) getInt(key) else null
