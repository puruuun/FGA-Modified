package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.di.script.ScriptsModule
import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.modules.EngineSkillField
import io.github.fate_grand_automata.scripts.modules.EngineSkillLevel
import io.github.fate_grand_automata.scripts.modules.NoSkillLevelEngine
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import io.github.fate_grand_automata.scripts.modules.SkillLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.fate_grand_automata.sensing.RustSupportScoreEngine
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Pattern
import org.json.JSONArray
import org.json.JSONObject

/**
 * The skill level engine case of the `skillLevel` (levels view) and `skillLevelPanel` suites: the engines come from
 * the same `@Provides` methods Hilt calls for a script run ([ScriptsModule.provideNativeReader],
 * [ScriptsModule.provideSupportScoreEngine] with the app's context, [ScriptsModule.provideSkillLevelEngine]), never
 * from [RustSupportScoreEngine.forApp]. The suite reads with the engine-first readers on [engine], which records every
 * engine answer. After it the case checks, on an engine build: the flag provider matches the model the APK
 * packages, the provider gave an engine, the engine loaded and did not fail, no engine answer is a wrong level, and
 * each crop kind in [required] was answered by the engine itself with its expected level. Without the engine in the
 * build it reports `not in this build` and checks nothing. The engine is closed at the end, as `RunEngines` does:
 * [finish] closes it, and a suite wraps the case in `use` so a check that throws before [finish] still frees the
 * process-wide engine slot (a leaked slot makes every later case fail with `SLOT_BUSY`).
 */
internal class SkillEngineCase(private val api: FixtureApi) : AutoCloseable {
    private class Recording(private val inner: SkillLevelEngine) : SkillLevelEngine by inner {
        val reads = mutableListOf<Pair<SkillLevelCrop, EngineSkillLevel>>()
        override fun readSkillLevel(crop: Pattern, kind: SkillLevelCrop): EngineSkillLevel =
            inner.readSkillLevel(crop, kind).also { reads += kind to it }
    }

    private val nativeReader = ScriptsModule.provideNativeReader()
    private val scoreEngine: SupportScoreEngine? =
        if (nativeReader) ScriptsModule.provideSupportScoreEngine(api.appContext, ExitManager(), nativeReader) else null
    private val provided: SkillLevelEngine? = scoreEngine?.let { ScriptsModule.provideSkillLevelEngine(it) }
    private val recording = provided?.let { Recording(it) }

    /** The engine to give the readers, or null without the engine in the build. */
    val engine: SkillLevelEngine? get() = recording

    /** Closing twice is harmless; the score engine's own close is idempotent. */
    override fun close() {
        scoreEngine?.close()
    }

    /**
     * [expected] is the level each crop kind shows; [required] the kinds the engine must answer itself; [answers] what
     * the engine-first reader finally returned per kind, which tells a refused crop that Tesseract read (`kotlin`)
     * from one nobody read (`none`).
     */
    fun finish(
        expected: Map<SkillLevelCrop, Int>,
        required: Set<SkillLevelCrop>,
        report: JSONObject,
        answers: Map<SkillLevelCrop, Int?> = emptyMap(),
    ): List<String> {
        val problems = mutableListOf<String>()
        val packaged = runCatching { api.appContext.assets.open(RustSupportScoreEngine.PIN_ASSET).close() }.isSuccess
        if (packaged != nativeReader) problems += "provideNativeReader() is $nativeReader but the model pin is ${if (packaged) "" else "not "}packaged"
        val recording = recording
        if (recording == null) {
            report.put("engine", "not in this build")
            return problems
        }
        try {
            if (provided === NoSkillLevelEngine) problems += "the skill level provider gave no engine on an engine build"
            // loadTime first: asking unavailableReason of an engine no crop reached would load it here.
            val state = if (recording.loadTime == null) "never loaded"
                else recording.unavailableReason?.let { "failed: $it" } ?: "loaded"
            if (state != "loaded") problems += "engine $state"
            report.put("engine", state)
            report.put("engineReads", JSONArray(recording.reads.map { (kind, read) ->
                JSONObject().put("crop", kind.name)
                    .put("level", read.field.levelOrNull ?: JSONObject.NULL)
                    .put("reason", (read.field as? EngineSkillField.Unknown)?.reason?.name ?: JSONObject.NULL)
                    .put("text", read.text)
                    .put("confidence", read.confidence?.toDouble() ?: JSONObject.NULL)
                    .put("digitConfidence", read.digitConfidence?.toDouble() ?: JSONObject.NULL)
                    .put("digitConfidenceAmongDigits", read.digitConfidenceAmongDigits?.toDouble() ?: JSONObject.NULL)
                    .put("acceptedAmongDigits", read.acceptedAmongDigits)
                    .put("detail", read.detail ?: JSONObject.NULL)
                    .put("answeredBy", when {
                        read.field.levelOrNull != null -> "engine"
                        answers[kind] != null -> "kotlin"
                        else -> "none"
                    })
            }))
            for ((kind, read) in recording.reads) {
                val level = read.field.levelOrNull ?: continue
                if (expected[kind] != null && level != expected[kind]) problems += "the engine read $kind as $level, expected ${expected[kind]}"
            }
            for (kind in required) {
                if (recording.reads.none { (k, read) -> k == kind && read.field.levelOrNull == expected[kind] }) {
                    problems += "the engine did not read $kind"
                }
            }
        } finally {
            close()
        }
        return problems
    }
}
