package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.diagnostics.DiagnosticJson
import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.diagnostics.NoReaderDiagnostics
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreReader
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.dagger.ScriptScope
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * The diagnostics records of the engine-first bond reads ([BondReader]): one per gain column crop and per
 * level-up popup crop, under [DIAGNOSTIC_READER], with the crop as `<stem>.png`. One instance per run, so every
 * frame of the run shares its limit. Nothing is built or copied while diagnostics are off.
 */
@ScriptScope
class BondEngineRecorder @Inject constructor(
    api: IFgoAutomataApi,
    private val diagnostics: IReaderDiagnostics,
) : IFgoAutomataApi by api {
    companion object {
        const val DIAGNOSTIC_READER = "bond-engine"

        // As the support readers: a run records at most this many crops.
        const val MAX_DIAGNOSTIC_CANDIDATES = SupportScoreReader.MAX_DIAGNOSTIC_CANDIDATES

        /** For the readers' default arguments: records nothing. */
        fun off(api: IFgoAutomataApi) = BondEngineRecorder(api, NoReaderDiagnostics)
    }

    private var recorded = 0

    val enabled: Boolean get() = diagnostics.enabled && recorded < MAX_DIAGNOSTIC_CANDIDATES

    /**
     * [column] is the result column (0..4), null for the level popup; [engine] the engine's answer, null when it was
     * not asked ([engineUnavailable] says why); [tesseract] the Tesseract reads when they ran; [value] the crop's
     * answer as the log writes it, null without one, and [answeredByEngine] whether the engine gave it.
     */
    fun record(
        kind: BondCrop,
        column: Int?,
        region: Region,
        crop: Pattern?,
        engine: EngineBond?,
        engineUnavailable: String?,
        tesseract: List<OcrText>?,
        value: String?,
        answeredByEngine: Boolean,
        startedNanos: Long,
    ) {
        if (!enabled) return
        val json = DiagnosticJson.write(linkedMapOf(
            "schema" to 1,
            "reader" to "bondEngineFirst",
            "server" to prefs.gameServer.simple,
            "time" to SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(Date()),
            "run" to diagnostics.runId,
            "crop" to kind.name,
            "column" to column,
            "region1440" to listOf(region.x, region.y, region.width, region.height),
            "cropSize" to crop?.let { listOf(it.width, it.height) },
            "engineUnavailable" to engineUnavailable,
            "engine" to engine?.let {
                val field = it.field
                linkedMapOf(
                    "base" to (field as? EngineBondField.Gain)?.base,
                    "bonus" to (field as? EngineBondField.Gain)?.bonus,
                    "level" to (field as? EngineBondField.Level)?.level,
                    "reason" to (field as? EngineBondField.Unknown)?.reason?.name,
                    "text" to it.text,
                    "confidence" to it.confidence,
                    "digitConfidence" to it.digitConfidence,
                    "digitConfidenceAmongDigits" to it.digitConfidenceAmongDigits,
                    "rule" to when {
                        it.field is EngineBondField.Unknown -> null
                        it.acceptedAmongDigits -> "amongDigits"
                        else -> "floor"
                    },
                    "engineTimeUs" to it.engineTime?.inWholeMicroseconds,
                    "callTimeUs" to it.duration.inWholeMicroseconds,
                    "detail" to it.detail,
                )
            },
            "tesseract" to tesseract?.map { linkedMapOf("text" to it.text, "confidence" to it.confidence) },
            "answeredBy" to when {
                value == null -> "none"
                answeredByEngine -> "engine"
                else -> "kotlin"
            },
            "value" to value,
            "elapsedMs" to (System.nanoTime() - startedNanos) / 1_000_000,
        ))
        val stem = "${recorded + 1}-${column?.let { "c${it + 1}" } ?: "level"}"
        diagnostics.record(DIAGNOSTIC_READER, stem, crop?.let { mapOf("" to it) }.orEmpty(), json)
        ++recorded
    }
}
