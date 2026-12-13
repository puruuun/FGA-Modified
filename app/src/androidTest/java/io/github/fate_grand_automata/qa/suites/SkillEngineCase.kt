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

// #811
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

    val engine: SkillLevelEngine? get() = recording

    override fun close() {
        scoreEngine?.close()
    }

    fun finish(expected: Map<SkillLevelCrop, Int>, required: Set<SkillLevelCrop>, report: JSONObject): List<String> {
        val problems = mutableListOf<String>()
        val packaged = runCatching { api.appContext.assets.open(RustSupportScoreEngine.PIN_ASSET).close() }.isSuccess
        if (packaged != nativeReader) {
            problems +=
                "provideNativeReader() is $nativeReader but the model pin is ${if (packaged) "" else "not "}packaged"
        }
        val recording = recording
        if (recording == null) {
            report.put("engine", "not in this build")
            return problems
        }
        try {
            if (provided === NoSkillLevelEngine) {
                problems +=
                    "the skill level provider gave no engine on an engine build"
            }
            val state = if (recording.loadTime == null) {
                "never loaded"
            } else {
                recording.unavailableReason?.let { "failed: $it" } ?: "loaded"
            }
            if (state != "loaded") problems += "engine $state"
            report.put("engine", state)
            if (state == "loaded" && recording.reads.isEmpty()) problems += "the engine loaded but was asked no crop"
            report.put(
                "engineReads",
                JSONArray(
                    recording.reads.map { (kind, read) ->
                        JSONObject().put("crop", kind.name)
                            .put("level", read.field.levelOrNull ?: JSONObject.NULL)
                            .put("reason", (read.field as? EngineSkillField.Unknown)?.reason?.name ?: JSONObject.NULL)
                            .put("text", read.text)
                            .put("confidence", read.confidence?.toDouble() ?: JSONObject.NULL)
                            .put("digitConfidence", read.digitConfidence?.toDouble() ?: JSONObject.NULL)
                            .put(
                                "digitConfidenceAmongDigits",
                                read.digitConfidenceAmongDigits?.toDouble() ?: JSONObject.NULL,
                            )
                            .put("acceptedAmongDigits", read.acceptedAmongDigits)
                            .put("detail", read.detail ?: JSONObject.NULL)
                            .put("answeredBy", if (read.field.levelOrNull != null) "engine" else "none")
                    },
                ),
            )
            for ((kind, read) in recording.reads) {
                val level = read.field.levelOrNull ?: continue
                if (expected[kind] != null && level != expected[kind]) {
                    problems +=
                        "the engine read $kind as $level, expected ${expected[kind]}"
                }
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

    companion object {
        const val NOT_IN_BUILD =
            "the OCR engine is not in this build (run.py --native); skill levels are read by the engine only (issue #811)"
    }
}
