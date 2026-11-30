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
 * The diagnostics records of the engine-first skill level reads ([SkillLevelDigits], [SkillLevelPanelReader]):
 * one per crop, under [DIAGNOSTIC_READER], with the crop as `<stem>.png`. One instance per run, so the dialog
 * and the panel reads share the run's limit. Nothing is built or copied while diagnostics are off.
 */
@ScriptScope
class SkillLevelEngineRecorder @Inject constructor(
    api: IFgoAutomataApi,
    private val diagnostics: IReaderDiagnostics,
) : IFgoAutomataApi by api {
    companion object {
        const val DIAGNOSTIC_READER = "skill-level-engine"

        // As the support readers: a run records at most this many crops.
        const val MAX_DIAGNOSTIC_CANDIDATES = SupportScoreReader.MAX_DIAGNOSTIC_CANDIDATES

        /** For the readers' default arguments: records nothing. */
        fun off(api: IFgoAutomataApi) = SkillLevelEngineRecorder(api, NoReaderDiagnostics)
    }

    private var recorded = 0

    val enabled: Boolean get() = diagnostics.enabled && recorded < MAX_DIAGNOSTIC_CANDIDATES

    /**
     * [engine] is the engine's answer, null when it was not asked ([engineUnavailable] says why); [tesseract]
     * the Tesseract reads when they ran, [template] the "9" template fallback's answer when it ran; [value] the
     * crop's answer and [answeredByEngine] whether the engine gave it.
     */
    fun record(
        kind: SkillLevelCrop,
        region: Region,
        crop: Pattern?,
        engine: EngineSkillLevel?,
        engineUnavailable: String?,
        tesseract: List<OcrText>?,
        template: String?,
        value: Int?,
        answeredByEngine: Boolean,
        startedNanos: Long,
    ) {
        if (!enabled) return
        val json = DiagnosticJson.write(linkedMapOf(
            "schema" to 1,
            "reader" to "skillLevelEngineFirst",
            "server" to prefs.gameServer.simple,
            "time" to SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(Date()),
            "run" to diagnostics.runId,
            "crop" to kind.name,
            "region1440" to listOf(region.x, region.y, region.width, region.height),
            "cropSize" to crop?.let { listOf(it.width, it.height) },
            "engineUnavailable" to engineUnavailable,
            "engine" to engine?.let {
                linkedMapOf(
                    "level" to it.field.levelOrNull,
                    "reason" to (it.field as? EngineSkillField.Unknown)?.reason?.name,
                    "text" to it.text,
                    "confidence" to it.confidence,
                    "digitConfidence" to it.digitConfidence,
                    "digitConfidenceAmongDigits" to it.digitConfidenceAmongDigits,
                    "rule" to when {
                        it.field is EngineSkillField.Unknown -> null
                        it.acceptedAmongDigits -> "amongDigits"
                        else -> "floor"
                    },
                    "engineTimeUs" to it.engineTime?.inWholeMicroseconds,
                    "callTimeUs" to it.duration.inWholeMicroseconds,
                    "detail" to it.detail,
                )
            },
            "tesseract" to tesseract?.map { linkedMapOf("text" to it.text, "confidence" to it.confidence) },
            "template" to template,
            "answeredBy" to when {
                value == null -> "none"
                answeredByEngine -> "engine"
                else -> "kotlin"
            },
            "value" to value,
            "elapsedMs" to (System.nanoTime() - startedNanos) / 1_000_000,
        ))
        val stem = "${recorded + 1}-${kind.name}"
        diagnostics.record(DIAGNOSTIC_READER, stem, crop?.let { mapOf("" to it) }.orEmpty(), json)
        ++recorded
    }
}
