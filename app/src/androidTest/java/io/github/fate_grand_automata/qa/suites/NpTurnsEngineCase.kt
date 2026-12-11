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

    val engine: NpTurnsEngine? get() = recording

    override fun close() {
        scoreEngine?.close()
    }

    fun finish(expected: Int?, required: Boolean, report: JSONObject): List<String> {
        val problems = mutableListOf<String>()
        val packaged = runCatching { api.appContext.assets.open(RustSupportScoreEngine.PIN_ASSET).close() }.isSuccess
        if (packaged !=
            nativeReader
        ) {
            problems +=
                "provideNativeReader() is $nativeReader but the model pin is ${if (packaged) "" else "not "}packaged"
        }
        val recording = recording
        if (recording == null) {
            report.put("engine", "not in this build")
            return problems
        }
        try {
            if (provided ===
                NoNpTurnsEngine
            ) {
                problems += "the NP change turns provider gave no engine on an engine build"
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
                    recording.reads.map { read ->
                        JSONObject()
                            .put("turns", read.field.turnsOrNull ?: JSONObject.NULL)
                            .put("reason", (read.field as? EngineTurnsField.Unknown)?.reason?.name ?: JSONObject.NULL)
                            .put("text", read.text)
                            .put("confidence", read.confidence?.toDouble() ?: JSONObject.NULL)
                            .put("digitConfidence", read.digitConfidence?.toDouble() ?: JSONObject.NULL)
                            .put("detail", read.detail ?: JSONObject.NULL)
                            .put("answeredBy", if (read.field.turnsOrNull != null) "engine" else "none")
                    },
                ),
            )
            for (read in recording.reads) {
                val turns = read.field.turnsOrNull ?: continue
                if (expected == null) {
                    problems += "the engine read $turns on a crop without a banner"
                } else if (turns != expected) {
                    problems += "the engine read $turns, expected $expected"
                }
            }
            if (required && recording.reads.none { it.field.turnsOrNull == expected }) {
                problems += "the engine did not read the banner's $expected"
            }
        } finally {
            close()
        }
        return problems
    }

    companion object {
        const val NOT_IN_BUILD =
            "the OCR engine is not in this build (run.py --native); NP change turns are read by the engine only (issue #811)"
    }
}
