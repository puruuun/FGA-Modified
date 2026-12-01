package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.di.script.ScriptsModule
import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpField
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpLevel
import io.github.fate_grand_automata.scripts.supportSelection.SupportBounds
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.NoSupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelReader
import io.github.fate_grand_automata.sensing.RustSupportScoreEngine
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Pattern
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Horizontally squeezed NP lines (#495, NP level research 2026-11-27): NP line crops through the production
 * [SupportNpLevelReader]. Each row's "Lv." must be found within [PLACE_TOLERANCE_720] of its prefix720 and with a
 * width within [WIDTH_TOLERANCE_720] of prefixWidth720 (the squeezed template width), and the level is the truth or
 * unknown, never another level. A row with readRequired must read the level: those are the lines whose suffix crop
 * is the same as before the width sweep and whose level Tesseract read on the device then.
 *
 * The engine case (NP level, PR 2; providers since #774): in a build that carries the engine (`run.py --native`), the
 * engines come from the same `@Provides` methods Hilt calls for a script run ([ScriptsModule.provideNativeReader],
 * [ScriptsModule.provideSupportScoreEngine] with the app's context, [ScriptsModule.provideSupportNpLevelEngine] on that
 * score engine), not from [RustSupportScoreEngine.forApp], so a provider that stopped binding the engine or stopped
 * handing it to the NP level read fails here. Each row is read again by the engine-first reader on the provided NP
 * level engine, and every engine answer is reported (`engineReads`: level or reason, text, confidences) with
 * `answeredBy` (`engine`, `kotlin` or `none`). It fails when the engine or the engine-first reader gives a wrong
 * level, when a row with engineRequired is not answered by the engine itself with its level, when the flag provider
 * disagrees with the model the APK packages, when the NP level provider gave no engine, when the engine was never loaded or ended failed (`engine` in the report: `loaded`,
 * `never loaded` or `failed: <reason>`, read from the engine after the rows, not from the build flag), and when closing
 * the score engine at the end, as `RunEngines` does at a run's end, did not close the NP level engine too. Without the
 * engine in the build the report says `not in this build` and only the Tesseract checks run.
 */
internal fun FixtureApi.verifyNpSqueeze(): JSONObject {
    val origin = case.getJSONArray("region720")
    val rows = case.getJSONArray("rows")
    val results = JSONArray()
    val problems = mutableListOf<String>()
    val nativeReader = ScriptsModule.provideNativeReader()
    // The flag the providers get must match what this APK packages, or an engine build could report "not in this build".
    val packaged = runCatching { appContext.assets.open(RustSupportScoreEngine.PIN_ASSET).close() }.isSuccess
    if (packaged != nativeReader) problems += "provideNativeReader() is $nativeReader but the model pin is ${if (packaged) "" else "not "}packaged"
    val scoreEngine = if (nativeReader) ScriptsModule.provideSupportScoreEngine(appContext, ExitManager(), nativeReader) else null
    val npEngine = scoreEngine?.let { ScriptsModule.provideSupportNpLevelEngine(it) }
    if (npEngine === NoSupportNpLevelEngine) problems += "the NP level provider gave no engine on an engine build"
    val engineState = try {
        verifyRows(origin, rows, results, problems, npEngine)
        npEngine?.let { engineState(it) }
    } finally {
        scoreEngine?.close()
    }
    if (engineState != null && engineState != ENGINE_LOADED) problems += "engine $engineState"
    if (npEngine != null && npEngine.unavailableReason != RustSupportScoreEngine.CLOSED) {
        problems += "closing the score engine left the NP level engine open: ${npEngine.unavailableReason}"
    }
    check(problems.isEmpty()) { "${problems.joinToString()} | $results" }
    return JSONObject().put("rows", results).put("engine", engineState ?: "not in this build")
}

/**
 * The engine's own state after the rows. [SupportNpLevelEngine.loadTime] is read first: asking
 * [SupportNpLevelEngine.unavailableReason] of an engine that no row reached would load it here.
 */
private fun engineState(engine: SupportNpLevelEngine): String {
    if (engine.loadTime == null) return "never loaded"
    return engine.unavailableReason?.let { "failed: $it" } ?: ENGINE_LOADED
}

private const val ENGINE_LOADED = "loaded"

/** Passes every read to the app's engine and keeps its answers for the report. */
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
        val reader = SupportNpLevelReader(this, ocr)
        val prefix = useSameSnapIn { reader.findLevelPrefix(bound) }
        val level = useSameSnapIn { reader.read(bound) }
        val truth = row.getInt("np")
        val expected = row.getJSONArray("prefix720")
        val expectedWidth = row.getInt("prefixWidth720")
        // 720p, relative to the crop.
        val found = prefix?.let {
            listOf(it.x / 2 - origin.getInt(0), it.y / 2 - origin.getInt(1) - rowY, it.width / 2, it.height / 2)
        }
        val result = JSONObject()
            .put("rowY720", rowY)
            .put("prefix", found?.let { JSONArray(it) } ?: JSONObject.NULL)
            .put("expectedPrefix", expected)
            .put("expectedWidth", expectedWidth)
            .put("np", level ?: JSONObject.NULL)
            .put("truth", truth)
        results.put(result)
        when {
            found == null -> problems += "row $rowY: no Lv. found"
            abs(found[0] - expected.getInt(0)) > PLACE_TOLERANCE_720 || abs(found[1] - expected.getInt(1)) > PLACE_TOLERANCE_720 ->
                problems += "row $rowY: Lv. found at the wrong place"
            abs(found[2] - expectedWidth) > WIDTH_TOLERANCE_720 -> problems += "row $rowY: Lv. found at the wrong width"
        }
        if (level != null && level != truth) problems += "row $rowY: wrong NP level"
        if (row.optBoolean("readRequired") && level != truth) problems += "row $rowY: NP level not read"
        if (engine != null) {
            val recorder = RecordingNpEngine(engine)
            val engineFirst = useSameSnapIn { SupportNpLevelReader(this, ocr, engine = recorder).read(bound) }
            result.put("engineFirst", engineFirst ?: JSONObject.NULL)
            val engineAnswered = engineFirst != null && recorder.reads.lastOrNull()?.field?.levelOrNull == engineFirst
            result.put("answeredBy", if (engineFirst == null) "none" else if (engineAnswered) "engine" else "kotlin")
            result.put("engineUnavailable", engine.unavailableReason ?: JSONObject.NULL)
            result.put("engineReads", JSONArray(recorder.reads.map { read ->
                JSONObject()
                    .put("level", read.field.levelOrNull ?: JSONObject.NULL)
                    .put("reason", (read.field as? EngineNpField.Unknown)?.reason?.name ?: JSONObject.NULL)
                    .put("text", read.text)
                    .put("confidence", read.confidence?.toDouble() ?: JSONObject.NULL)
                    .put("digitConfidence", read.digitConfidence?.toDouble() ?: JSONObject.NULL)
                    .put("digitConfidenceAmongDigits", read.digitConfidenceAmongDigits?.toDouble() ?: JSONObject.NULL)
                    .put("acceptedAmongDigits", read.acceptedAmongDigits)
                    .put("detail", read.detail ?: JSONObject.NULL)
            }))
            if (engineFirst != null && engineFirst != truth) problems += "row $rowY: wrong NP level from the engine-first reader"
            if (recorder.reads.any { it.field.levelOrNull?.let { read -> read != truth } == true }) {
                problems += "row $rowY: the engine read a wrong NP level"
            }
            if (row.optBoolean("engineRequired") && recorder.reads.none { it.field.levelOrNull == truth }) {
                problems += "row $rowY: the engine did not read the NP level"
            }
        }
    }
}

private const val PLACE_TOLERANCE_720 = 4
private const val WIDTH_TOLERANCE_720 = 1
