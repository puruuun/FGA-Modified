package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.models.BondFrame
import io.github.fate_grand_automata.scripts.models.BondValue
import io.github.fate_grand_automata.scripts.modules.BondEngine
import io.github.fate_grand_automata.scripts.modules.BondReader
import io.github.lib_automata.*
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bond suite: reads a full 16:9 frame with the production BondReader and compares it with the case labels.
 * kind: "normal" (five columns: [base, bonus], "MAX" or "UNKNOWN"), "popup" (level-up popup),
 * or "other" (a frame that is not a bond result).
 *
 * Every case also reads the frame again with the engine-first reader on the engine the providers give
 * ([BondEngineCase]), reporting who answered each crop. The engine-first frame must match the labels as the
 * Tesseract one does; `engineRequired` (the result columns, 0..4, of a normal case, or `true` for a popup's level)
 * makes the engine's own answer of those crops required. Forced level-OCR-failure cases are about the width
 * fallback and skip the engine pass. `engineBlank` (result columns, 0..4) names the empty columns of a normal case: the
 * engine must answer them Blank, and with `engineRequired` covering the other columns Tesseract is not asked at all.
 */
internal fun FixtureApi.verifyBond(): JSONObject {
    val levelOcr = if (case.optBoolean("forceLevelOcrFailure")) object : OcrService by ocr {
        override fun detectTextLine(pattern: Pattern, options: TextLineOcrOptions) = OcrText("", 0)
    } else ocr
    val reader = BondReader(this, levelOcr)
    val frame = reader.read()
    val result = JSONObject().put("frame", frame::class.java.simpleName)
    result.put("evidence", JSONArray(reader.lastColumns.map { it.compact() }))
    when (case.getString("kind")) {
        "normal" -> {
            check(frame is BondFrame.Normal) { "expected a normal bond result, got $frame" }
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
                    "column ${index + 1}: ${columns.get(index)} != ${expected.get(index)}"
                }
            }
        }
        "popup" -> {
            check(frame is BondFrame.LevelUp) { "expected a level-up popup, got $frame" }
            val level = frame.reachedLevel
            val column = frame.resultIndex
            result.put("level", level ?: JSONObject.NULL).put("column", column ?: JSONObject.NULL)
            result.put("atLeastTen", frame.atLeastTen ?: JSONObject.NULL)
            if (case.has("expected_stop")) {
                check((frame.atLeastTen == true) == case.getBoolean("expected_stop")) { "unexpected popup stop: $frame" }
            }
            check(level == case.optIntOrNull("expected_level")) { "level $level != ${case.opt("expected_level")}" }
            check(column == case.optIntOrNull("expected_column")) { "column $column != ${case.opt("expected_column")}" }
        }
        "other" -> check(frame is BondFrame.Other) { "expected a non-bond frame, got $frame" }
        else -> error("Unknown bond kind ${case.getString("kind")}")
    }
    if (case.optBoolean("forceLevelOcrFailure")) {
        result.put("engineCase", JSONObject().put("engine", "skipped: forced level OCR failure"))
    } else {
        result.put("engineCase", verifyBondEngine())
    }
    return result
}

/** The engine pass: the same frame through the engine-first reader, against the same labels. */
private fun FixtureApi.verifyBondEngine(): JSONObject {
    val engineCase = BondEngineCase(this)
    // Whatever fails, from reading the case on, the engine is closed, so that one case's failure leaves no engine open.
    try {
        return verifyBondEngine(engineCase)
    } finally {
        engineCase.close()
    }
}

private fun FixtureApi.verifyBondEngine(engineCase: BondEngineCase): JSONObject {
    val report = JSONObject()
    // Per result column (0..4), or 0 for the popup's level; the reads are matched to them after the pass.
    val expectedByColumn = mutableMapOf<Int, String?>()
    val requiredColumns = mutableSetOf<Int>()
    when (case.getString("kind")) {
        "normal" -> {
            val labels = case.getJSONArray("expected")
            val skipped = case.optJSONObject("skipColumns") ?: JSONObject()
            val wanted = case.optJSONArray("engineRequired")?.let { list -> (0 until list.length()).map { list.getInt(it) }.toSet() }.orEmpty()
            // The engine reads the columns that are not MAX, left to right.
            for (index in 0..4) {
                val label = labels.get(index)
                if (label == "MAX") continue
                if (index in wanted) requiredColumns += index
                expectedByColumn[index] = label.toString().replace(" ", "").takeUnless { skipped.has(index.toString()) || label == "UNKNOWN" }
            }
        }
        "popup" -> {
            expectedByColumn[0] = case.optIntOrNull("expected_level")?.toString()
            if (case.optBoolean("engineRequired")) requiredColumns += 0
        }
    }
    val pass = engineCase.engine?.let { engine -> verifyBondEnginePass(engine, report) }
    // The engine is asked for the columns that are not MAX and not clipped, in column order: the n-th read belongs
    // to the n-th such column, which is not the n-th column when one before it was clipped.
    val columns = pass?.columns.orEmpty()
    val expected = columns.map { expectedByColumn[it] }
    val required = columns.indices.filter { columns[it] in requiredColumns }.toSet()
    val problems = engineCase.finish(expected, required, pass?.accepted.orEmpty(), report) +
        (if (pass == null) emptyList() else (requiredColumns - columns.toSet()).sorted().map { "the engine was not asked for column ${it + 1} (clipped or MAX)" })
    check(problems.isEmpty()) { "bond engine: ${problems.joinToString()} | $report" }
    return report
}

/** The columns the engine was asked about, in reading order (0 for the popup's level), and per read whether the reader kept its value. */
private class EnginePass(val columns: List<Int>, val accepted: List<Boolean>)

private fun FixtureApi.verifyBondEnginePass(engine: BondEngine, report: JSONObject): EnginePass {
    val first = BondReader(this, ocr, engine = engine)
    val callsBefore = ocr.calls
    val frame = first.read()
    report.put("frame", frame::class.java.simpleName)
    report.put("evidence", JSONArray(first.lastColumns.map { it.compact() }))
    val labelsHold = when (case.getString("kind")) {
        "normal" -> frame is BondFrame.Normal && (0..4).all { index ->
            val skipped = case.optJSONObject("skipColumns") ?: JSONObject()
            skipped.has(index.toString()) ||
                shown(frame.values[index]) == case.getJSONArray("expected").get(index).toString().replace(" ", "")
        }
        "popup" -> frame is BondFrame.LevelUp && frame.reachedLevel == case.optIntOrNull("expected_level") &&
            frame.resultIndex == case.optIntOrNull("expected_column") &&
            (!case.has("expected_stop") || (frame.atLeastTen == true) == case.getBoolean("expected_stop"))
        else -> frame is BondFrame.Other
    }
    // An empty column (`engineBlank`, the result columns 0..4) is answered Blank by the engine and never reaches Tesseract.
    val blank = case.optJSONArray("engineBlank")?.let { list -> (0 until list.length()).map { list.getInt(it) } }.orEmpty()
    for (index in blank) {
        check(first.lastColumns.firstOrNull { it.column == index }?.reason == BondReader.BLANK_REASON) {
            "column ${index + 1} was not read blank by the engine | ${first.lastColumns.map { it.compact() }}"
        }
    }
    if (blank.isNotEmpty()) {
        report.put("tesseractCalls", ocr.calls - callsBefore)
        check(ocr.calls == callsBefore) { "Tesseract was asked ${ocr.calls - callsBefore} times for a frame the engine reads | ${first.lastColumns.map { it.compact() }}" }
    }
    check(labelsHold) { "engine-first frame $frame does not match the labels | ${first.lastColumns.map { it.compact() }}" }
    if (frame is BondFrame.LevelUp) return EnginePass(listOf(0), listOf(first.lastLevelByEngine))
    val asked = first.lastColumns.filter { it.value != BondValue.Max && it.reason != BondReader.CLIPPED_REASON }
    return EnginePass(asked.map { it.column }, asked.map { it.reason == BondReader.ENGINE_REASON })
}

private fun shown(value: BondValue): String = when (value) {
    is BondValue.Gain -> "[${value.base},${value.bonus}]"
    BondValue.Max -> "MAX"
    BondValue.Unknown -> "UNKNOWN"
}

private fun JSONObject.optIntOrNull(key: String): Int? = if (has(key) && !isNull(key)) getInt(key) else null
