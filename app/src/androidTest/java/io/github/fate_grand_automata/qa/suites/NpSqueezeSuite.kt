package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpField
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpLevel
import io.github.fate_grand_automata.scripts.supportSelection.SupportBounds
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelReader
import io.github.fate_grand_automata.sensing.RustSupportScoreEngine
import io.github.lib_automata.Pattern
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

// #495, #811
internal fun FixtureApi.verifyNpSqueeze(): JSONObject {
    val origin = case.getJSONArray("region720")
    val rows = case.getJSONArray("rows")
    val results = JSONArray()
    val problems = mutableListOf<String>()
    val engines = SupportEngineCase(this)
    problems += engines.providerProblems()
    val npEngine = engines.npLevel
    val state = engines.use {
        verifyRows(origin, rows, results, problems, npEngine)
        it.state()
    }
    if (npEngine != null && state != SupportEngineCase.LOADED) problems += "engine $state"
    if (npEngine != null && npEngine.unavailableReason != RustSupportScoreEngine.CLOSED) {
        problems += "closing the score engine left the NP level engine open: ${npEngine.unavailableReason}"
    }
    check(problems.isEmpty()) { "${problems.joinToString()} | $results" }
    val result = JSONObject().put("rows", results).put("engine", state)
    if (npEngine == null) result.put("skipped", SupportEngineCase.NOT_IN_BUILD)
    return result
}

private class RecordingNpEngine(private val inner: SupportNpLevelEngine) : SupportNpLevelEngine by inner {
    val reads = mutableListOf<EngineNpLevel>()

    override fun readNpLevel(suffix: Pattern): EngineNpLevel = inner.readNpLevel(suffix).also { reads += it }
}

private fun FixtureApi.verifyRows(
    origin: JSONArray,
    rows: JSONArray,
    results: JSONArray,
    problems: MutableList<String>,
    engine: SupportNpLevelEngine?,
) {
    for (index in 0 until rows.length()) {
        val row = rows.getJSONObject(index)
        val rowY = row.getInt("rowY720")
        val bound = SupportBounds(locations.support.defaultBounds.copy(y = rowY * 2))
        val prefix = useSameSnapIn { SupportNpLevelReader(this).findLevelPrefix(bound) }
        val truth = row.getInt("np")
        val expected = row.getJSONArray("prefix720")
        val expectedWidth = row.getInt("prefixWidth720")
        val found = prefix?.let {
            listOf(it.x / 2 - origin.getInt(0), it.y / 2 - origin.getInt(1) - rowY, it.width / 2, it.height / 2)
        }
        val result = JSONObject()
            .put("rowY720", rowY)
            .put("prefix", found?.let { JSONArray(it) } ?: JSONObject.NULL)
            .put("expectedPrefix", expected)
            .put("expectedWidth", expectedWidth)
            .put("truth", truth)
        results.put(result)
        when {
            found == null -> problems += "row $rowY: no Lv. found"

            abs(found[0] - expected.getInt(0)) > PLACE_TOLERANCE_720 ||
                abs(found[1] - expected.getInt(1)) > PLACE_TOLERANCE_720 ->
                problems += "row $rowY: Lv. found at the wrong place"

            abs(found[2] - expectedWidth) > WIDTH_TOLERANCE_720 -> problems += "row $rowY: Lv. found at the wrong width"
        }
        if (engine == null) continue
        val recorder = RecordingNpEngine(engine)
        val read = useSameSnapIn { SupportNpLevelReader(this, engine = recorder).readLevel(bound) }
        val level = read.level
        result.put("np", level ?: JSONObject.NULL)
        result.put("answeredBy", if (level == null) "none" else "engine")
        result.put("unknownReason", read.unknownReason ?: JSONObject.NULL)
        result.put(
            "engineReads",
            JSONArray(
                recorder.reads.map { engineRead ->
                    JSONObject()
                        .put("level", engineRead.field.levelOrNull ?: JSONObject.NULL)
                        .put("reason", (engineRead.field as? EngineNpField.Unknown)?.reason?.name ?: JSONObject.NULL)
                        .put("text", engineRead.text)
                        .put("confidence", engineRead.confidence?.toDouble() ?: JSONObject.NULL)
                        .put("digitConfidence", engineRead.digitConfidence?.toDouble() ?: JSONObject.NULL)
                        .put(
                            "digitConfidenceAmongDigits",
                            engineRead.digitConfidenceAmongDigits?.toDouble() ?: JSONObject.NULL,
                        )
                        .put("acceptedAmongDigits", engineRead.acceptedAmongDigits)
                        .put("detail", engineRead.detail ?: JSONObject.NULL)
                },
            ),
        )
        if (level != null && level != truth) problems += "row $rowY: wrong NP level"
        if (recorder.reads.any { it.field.levelOrNull?.let { value -> value != truth } == true }) {
            problems += "row $rowY: the engine read a wrong NP level"
        }
        if (row.optBoolean("engineRequired") && level != truth) {
            problems += "row $rowY: NP level not read"
        }
    }
}

private const val PLACE_TOLERANCE_720 = 4
private const val WIDTH_TOLERANCE_720 = 1
