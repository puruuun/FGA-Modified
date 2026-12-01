package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.di.script.ScriptsModule
import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.modules.EngineWeekly
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyField
import io.github.fate_grand_automata.scripts.modules.NoWeeklyEngine
import io.github.fate_grand_automata.scripts.modules.WeeklyCrop
import io.github.fate_grand_automata.scripts.modules.WeeklyEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.fate_grand_automata.sensing.RustSupportScoreEngine
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Pattern
import org.json.JSONArray
import org.json.JSONObject

/**
 * The weekly route engine case of the `weeklyRoute` suite: the engines come from the same `@Provides` methods Hilt
 * calls for a script run ([ScriptsModule.provideNativeReader], [ScriptsModule.provideSupportScoreEngine] with the
 * app's context, [ScriptsModule.provideWeeklyEngine]), never from [RustSupportScoreEngine.forApp]. The views read
 * the frame again with engine-first readers on [engine], which records every engine answer, and report who answered
 * each crop. [finish] then checks, on an engine build: the flag provider matches the model the APK packages, the
 * provider gave an engine, the engine loaded and did not fail, no engine AP differs from [expectedAp] when the case
 * knows it, and every crop kind in `required` got an answer from the engine itself (an AP, or a text the view
 * reports as accepted in [accepted]). Without the engine in the build it reports `not in this build`.
 */
internal class WeeklyEngineCase(private val api: FixtureApi) {
    private class Recording(private val inner: WeeklyEngine) : WeeklyEngine by inner {
        val reads = mutableListOf<Pair<WeeklyCrop, EngineWeekly>>()
        override fun readWeekly(crop: Pattern, kind: WeeklyCrop): EngineWeekly = inner.readWeekly(crop, kind).also { reads += kind to it }
    }

    private val nativeReader = ScriptsModule.provideNativeReader()
    private val scoreEngine: SupportScoreEngine? =
        if (nativeReader) ScriptsModule.provideSupportScoreEngine(api.appContext, ExitManager(), nativeReader) else null
    private val provided: WeeklyEngine? = scoreEngine?.let { ScriptsModule.provideWeeklyEngine(it) }
    private val recording = provided?.let { Recording(it) }

    /** The engine to give the readers, or null without the engine in the build. */
    val engine: WeeklyEngine? get() = recording

    private var closed = false

    /** Closes the engine once; [finish] does, and the views call it as well when their own checks fail first. */
    fun close() {
        if (closed) return
        closed = true
        scoreEngine?.close()
    }

    /**
     * [accepted] are the text crop kinds whose engine text the view's reader accepted (its `answeredBy` is the engine);
     * [required] the crop kinds the engine must answer itself.
     */
    fun finish(expectedAp: Int?, accepted: Set<WeeklyCrop>, required: Set<WeeklyCrop>, report: JSONObject): List<String> {
        val problems = mutableListOf<String>()
        val packaged = runCatching { api.appContext.assets.open(RustSupportScoreEngine.PIN_ASSET).close() }.isSuccess
        if (packaged != nativeReader) problems += "provideNativeReader() is $nativeReader but the model pin is ${if (packaged) "" else "not "}packaged"
        val recording = recording
        if (recording == null) {
            report.put("engine", "not in this build")
            return problems
        }
        try {
            if (provided === NoWeeklyEngine) problems += "the weekly route provider gave no engine on an engine build"
            // loadTime first: asking unavailableReason of an engine no crop reached would load it here.
            val state = if (recording.loadTime == null) "never loaded"
                else recording.unavailableReason?.let { "failed: $it" } ?: "loaded"
            if (state != "loaded" && (recording.reads.isNotEmpty() || required.isNotEmpty())) problems += "engine $state"
            report.put("engine", state)
            report.put("engineReads", JSONArray(recording.reads.map { (kind, read) ->
                JSONObject().put("crop", kind.name)
                    .put("ap", read.apOrNull ?: JSONObject.NULL)
                    .put("reason", (read.field as? EngineWeeklyField.Unknown)?.reason?.name ?: JSONObject.NULL)
                    .put("text", read.text)
                    .put("confidence", read.confidence?.toDouble() ?: JSONObject.NULL)
                    .put("weakest", read.weakest?.toDouble() ?: JSONObject.NULL)
                    .put("detail", read.detail ?: JSONObject.NULL)
                    .put("answeredBy", if (read.apOrNull != null || kind in accepted) "engine" else "kotlin")
            }))
            if (expectedAp != null) {
                for ((kind, read) in recording.reads) {
                    val ap = read.apOrNull ?: continue
                    if (ap != expectedAp) problems += "the engine read $kind as $ap, expected $expectedAp"
                }
            }
            for (kind in required) {
                val answered = recording.reads.any { (k, read) -> k == kind && (read.apOrNull != null || kind in accepted) }
                if (!answered) problems += "the engine did not answer $kind"
            }
        } finally {
            close()
        }
        return problems
    }
}
