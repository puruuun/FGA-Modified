package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.di.script.ScriptsModule
import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.modules.EngineNpTurns
import io.github.fate_grand_automata.scripts.modules.EngineTurnsField
import io.github.fate_grand_automata.scripts.modules.NoNpTurnsEngine
import io.github.fate_grand_automata.scripts.modules.NpTurnsEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.fate_grand_automata.sensing.RustSupportScoreEngine
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Pattern
import org.json.JSONArray
import org.json.JSONObject

/**
 * The NP change turns engine case of the `npType` suite: the engines come from the same `@Provides` methods Hilt
 * calls for a script run ([ScriptsModule.provideNativeReader], [ScriptsModule.provideSupportScoreEngine] with the
 * app's context, [ScriptsModule.provideNpTurnsEngine]), never from [RustSupportScoreEngine.forApp]. The case reads
 * the banner crop with the engine-first reader on [engine], which records every engine answer. [finish] then checks,
 * on an engine build: the flag provider matches the model the APK packages, the provider gave an engine, the engine
 * loaded and did not fail, no engine answer is a wrong number, a crop without a banner got no number from the
 * engine, and a crop marked `engineRequired` was answered by the engine itself with its turns. Without the engine in
 * the build it reports `not in this build` and checks nothing. The engine is closed at the end, as `RunEngines` does.
 */
internal class NpTurnsEngineCase(private val api: FixtureApi) : AutoCloseable {
    private class Recording(private val inner: NpTurnsEngine) : NpTurnsEngine by inner {
        val reads = mutableListOf<EngineNpTurns>()
        override fun readNpTurns(crop: Pattern): EngineNpTurns = inner.readNpTurns(crop).also { reads += it }
    }

    private val nativeReader = ScriptsModule.provideNativeReader()
    private val scoreEngine: SupportScoreEngine? =
        if (nativeReader) ScriptsModule.provideSupportScoreEngine(api.appContext, ExitManager(), nativeReader) else null
    private val provided: NpTurnsEngine? = scoreEngine?.let { ScriptsModule.provideNpTurnsEngine(it) }
    private val recording = provided?.let { Recording(it) }

    /** The engine to give the reader, or null without the engine in the build. */
    val engine: NpTurnsEngine? get() = recording

    /**
     * Frees the process-wide engine slot. [finish] does it too; a suite wraps the case in `use` so a check that
     * throws before [finish] cannot leave the slot loaded (every later case would fail with `SLOT_BUSY`).
     */
    override fun close() {
        scoreEngine?.close()
    }

    /**
     * [expected] is the turns the banner shows, null without a banner; [required] whether the engine must answer;
     * [answer] what the engine-first reader finally returned, which tells a refused crop that Tesseract read
     * (`kotlin`) from one nobody read (`none`).
     */
    fun finish(expected: Int?, required: Boolean, report: JSONObject, answer: Int? = null): List<String> {
        val problems = mutableListOf<String>()
        val packaged = runCatching { api.appContext.assets.open(RustSupportScoreEngine.PIN_ASSET).close() }.isSuccess
        if (packaged != nativeReader) problems += "provideNativeReader() is $nativeReader but the model pin is ${if (packaged) "" else "not "}packaged"
        val recording = recording
        if (recording == null) {
            report.put("engine", "not in this build")
            return problems
        }
        try {
            if (provided === NoNpTurnsEngine) problems += "the NP change turns provider gave no engine on an engine build"
            // loadTime first: asking unavailableReason of an engine no crop reached would load it here.
            val state = if (recording.loadTime == null) "never loaded"
                else recording.unavailableReason?.let { "failed: $it" } ?: "loaded"
            if (state != "loaded") problems += "engine $state"
            report.put("engine", state)
            if (state == "loaded" && recording.reads.isEmpty()) problems += "the engine loaded but was asked no crop"
            report.put("engineReads", JSONArray(recording.reads.map { read ->
                JSONObject()
                    .put("turns", read.field.turnsOrNull ?: JSONObject.NULL)
                    .put("reason", (read.field as? EngineTurnsField.Unknown)?.reason?.name ?: JSONObject.NULL)
                    .put("text", read.text)
                    .put("confidence", read.confidence?.toDouble() ?: JSONObject.NULL)
                    .put("digitConfidence", read.digitConfidence?.toDouble() ?: JSONObject.NULL)
                    .put("detail", read.detail ?: JSONObject.NULL)
                    .put("answeredBy", when {
                        read.field.turnsOrNull != null -> "engine"
                        answer != null -> "kotlin"
                        else -> "none"
                    })
            }))
            for (read in recording.reads) {
                val turns = read.field.turnsOrNull ?: continue
                if (expected == null) problems += "the engine read $turns on a crop without a banner"
                else if (turns != expected) problems += "the engine read $turns, expected $expected"
            }
            if (required && recording.reads.none { it.field.turnsOrNull == expected }) {
                problems += "the engine did not read the banner's $expected"
            }
        } finally {
            close()
        }
        return problems
    }
}
