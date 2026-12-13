package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.di.script.ScriptsModule
import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.modules.BondCrop
import io.github.fate_grand_automata.scripts.modules.BondEngine
import io.github.fate_grand_automata.scripts.modules.EngineBond
import io.github.fate_grand_automata.scripts.modules.EngineBondField
import io.github.fate_grand_automata.scripts.modules.NoBondEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.fate_grand_automata.sensing.RustSupportScoreEngine
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Pattern
import org.json.JSONArray
import org.json.JSONObject

internal class BondEngineCase(private val api: FixtureApi) {
    private class Recording(private val inner: BondEngine) : BondEngine by inner {
        val reads = mutableListOf<Pair<BondCrop, EngineBond>>()
        override fun readBond(crop: Pattern, kind: BondCrop): EngineBond =
            inner.readBond(crop, kind).also { reads += kind to it }
    }

    private val nativeReader = ScriptsModule.provideNativeReader()
    private val scoreEngine: SupportScoreEngine? =
        if (nativeReader) ScriptsModule.provideSupportScoreEngine(api.appContext, ExitManager(), nativeReader) else null
    private val provided: BondEngine? = scoreEngine?.let { ScriptsModule.provideBondEngine(it) }
    private val recording = provided?.let { Recording(it) }

    val engine: BondEngine? get() = recording

    private var closed = false

    fun close() {
        if (closed) return
        closed = true
        scoreEngine?.close()
    }

    private fun shown(field: EngineBondField): String? = when (field) {
        is EngineBondField.Gain -> "[${field.base},${field.bonus}]"
        is EngineBondField.Level -> "${field.level}"
        is EngineBondField.Unknown -> null
    }

    fun finish(expected: List<String?>, required: Set<Int>, accepted: List<Boolean>, report: JSONObject): List<String> {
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
            if (provided === NoBondEngine) problems += "the bond provider gave no engine on an engine build"
            val state = if (recording.loadTime == null) {
                "never loaded"
            } else {
                recording.unavailableReason?.let { "failed: $it" } ?: "loaded"
            }
            if (state.startsWith("failed") ||
                (state != "loaded" && (recording.reads.isNotEmpty() || required.isNotEmpty()))
            ) {
                problems += "engine $state"
            }
            report.put("engine", state)
            report.put(
                "engineReads",
                JSONArray(
                    recording.reads.mapIndexed { index, (kind, read) ->
                        JSONObject().put("crop", kind.name)
                            .put("value", shown(read.field) ?: JSONObject.NULL)
                            .put("reason", (read.field as? EngineBondField.Unknown)?.reason?.name ?: JSONObject.NULL)
                            .put("text", read.text)
                            .put("confidence", read.confidence?.toDouble() ?: JSONObject.NULL)
                            .put("digitConfidence", read.digitConfidence?.toDouble() ?: JSONObject.NULL)
                            .put(
                                "digitConfidenceAmongDigits",
                                read.digitConfidenceAmongDigits?.toDouble() ?: JSONObject.NULL,
                            )
                            .put("acceptedAmongDigits", read.acceptedAmongDigits)
                            .put("detail", read.detail ?: JSONObject.NULL)
                            .put(
                                "answeredBy",
                                if (shown(read.field) != null &&
                                    accepted.getOrNull(index) == true
                                ) {
                                    "engine"
                                } else {
                                    "none"
                                },
                            )
                    },
                ),
            )
            recording.reads.forEachIndexed { index, (kind, read) ->
                val value = shown(read.field) ?: return@forEachIndexed
                val want = expected.getOrNull(index)
                if (want != null && value != want) {
                    problems +=
                        "the engine read $kind ${index + 1} as $value, expected $want"
                }
            }
            for (index in required) {
                val read = recording.reads.getOrNull(index)?.second
                if (read == null ||
                    shown(read.field) != expected.getOrNull(index) ||
                    accepted.getOrNull(index) != true
                ) {
                    problems += "the engine did not read crop ${index + 1} (${expected.getOrNull(index)})"
                }
            }
        } finally {
            close()
        }
        return problems
    }

    companion object {
        const val NOT_IN_BUILD =
            "the OCR engine is not in this build (run.py --native); the bond screen is read by the engine only (issue #811)"
    }
}
