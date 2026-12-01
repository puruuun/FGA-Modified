package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.di.script.ScriptsModule
import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.modules.EngineGiftCount
import io.github.fate_grand_automata.scripts.modules.EngineGiftField
import io.github.fate_grand_automata.scripts.modules.GiftCountEngine
import io.github.fate_grand_automata.scripts.modules.NoGiftCountEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.fate_grand_automata.sensing.RustSupportScoreEngine
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Pattern
import org.json.JSONArray
import org.json.JSONObject

/**
 * The gift box count engine case of the `giftBox` suite: the engines come from the same `@Provides` methods Hilt
 * calls for a script run ([ScriptsModule.provideNativeReader], [ScriptsModule.provideSupportScoreEngine] with the
 * app's context, [ScriptsModule.provideGiftCountEngine]), never from [RustSupportScoreEngine.forApp]. The case reads
 * the count crop with the engine-first reader on [engine], which records every engine answer. [finish] then checks,
 * on an engine build: the flag provider matches the model the APK packages, the provider gave an engine, the engine
 * loaded and did not fail (a load that was tried and failed is a problem in every case), no engine answer is a wrong
 * count, a crop without a count got no count from the engine, and a crop marked `engineRequired` was answered by the
 * engine itself with its count. Without the engine in the build it reports `not in this build` and checks nothing.
 * The engine is closed on every path, as `RunEngines` does.
 */
internal class GiftCountEngineCase(private val api: FixtureApi) : AutoCloseable {
    private class Recording(private val inner: GiftCountEngine) : GiftCountEngine by inner {
        val reads = mutableListOf<EngineGiftCount>()
        override fun readGiftCount(crop: Pattern): EngineGiftCount = inner.readGiftCount(crop).also { reads += it }
    }

    private val nativeReader = ScriptsModule.provideNativeReader()
    private val scoreEngine: SupportScoreEngine? =
        if (nativeReader) ScriptsModule.provideSupportScoreEngine(api.appContext, ExitManager(), nativeReader) else null
    private val provided: GiftCountEngine? = scoreEngine?.let { ScriptsModule.provideGiftCountEngine(it) }
    private val recording = provided?.let { Recording(it) }

    /** The engine to give the reader, or null without the engine in the build. */
    val engine: GiftCountEngine? get() = recording

    /**
     * Frees the process-wide engine slot. [finish] does it too; a suite wraps the case in `use` so a check that
     * throws before [finish] cannot leave the slot loaded (every later case would fail with `SLOT_BUSY`).
     */
    override fun close() {
        scoreEngine?.close()
    }

    /**
     * [expected] is the count the crop shows, null when it shows none; [required] whether the engine must answer;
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
            if (provided === NoGiftCountEngine) problems += "the gift box count provider gave no engine on an engine build"
            // loadTime first: asking unavailableReason of an engine no crop reached would load it here.
            val state = if (recording.loadTime == null) "never loaded"
                else recording.unavailableReason?.let { "failed: $it" } ?: "loaded"
            if (state != "loaded") problems += "engine $state"
            report.put("engine", state)
            if (state == "loaded" && recording.reads.isEmpty()) problems += "the engine loaded but was asked no crop"
            report.put("engineReads", JSONArray(recording.reads.map { read ->
                JSONObject()
                    .put("count", read.field.countOrNull ?: JSONObject.NULL)
                    .put("reason", (read.field as? EngineGiftField.Unknown)?.reason?.name ?: JSONObject.NULL)
                    .put("text", read.text)
                    .put("confidence", read.confidence?.toDouble() ?: JSONObject.NULL)
                    .put("digitConfidence", read.digitConfidence?.toDouble() ?: JSONObject.NULL)
                    .put("digitConfidenceAmongDigits", read.digitConfidenceAmongDigits?.toDouble() ?: JSONObject.NULL)
                    .put("acceptedAmongDigits", read.acceptedAmongDigits)
                    .put("detail", read.detail ?: JSONObject.NULL)
                    .put("answeredBy", when {
                        read.field.countOrNull != null -> "engine"
                        answer != null -> "kotlin"
                        else -> "none"
                    })
            }))
            for (read in recording.reads) {
                val count = read.field.countOrNull ?: continue
                if (expected == null) problems += "the engine read $count on a crop without a count"
                else if (count != expected) problems += "the engine read $count, expected $expected"
            }
            if (required && recording.reads.none { it.field.countOrNull == expected }) {
                problems += "the engine did not read the count $expected"
            }
        } finally {
            close()
        }
        return problems
    }
}
