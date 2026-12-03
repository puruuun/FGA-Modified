package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.diagnostics.DiagnosticJson
import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.diagnostics.NoReaderDiagnostics
import io.github.fate_grand_automata.scripts.supportSelection.EngineSupportScoreReader
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.github.lib_automata.dagger.ScriptScope
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * The diagnostics records of the engine-first weekly route reads ([QuestPanelReader], [WeeklyVaultReader]): one per
 * crop the engine could answer, under [DIAGNOSTIC_READER], with the crop as `<stem>.png`. One instance per run, so
 * every panel of the run shares its limit. Nothing is built or copied while diagnostics are off.
 */
@ScriptScope
class WeeklyEngineRecorder @Inject constructor(
    api: IFgoAutomataApi,
    private val diagnostics: IReaderDiagnostics,
) : IFgoAutomataApi by api {
    companion object {
        const val DIAGNOSTIC_READER = "weekly-engine"

        // As the support readers: a run records at most this many crops.
        const val MAX_DIAGNOSTIC_CANDIDATES = EngineSupportScoreReader.MAX_DIAGNOSTIC_CANDIDATES

        /** For the readers' default arguments: records nothing. */
        fun off(api: IFgoAutomataApi) = WeeklyEngineRecorder(api, NoReaderDiagnostics)
    }

    private var recorded = 0

    val enabled: Boolean get() = diagnostics.enabled && recorded < MAX_DIAGNOSTIC_CANDIDATES

    /**
     * [engine] is the engine's answer, null when it was not asked ([engineUnavailable] says why); [tesseract] the
     * Tesseract reads when they ran; [value] the crop's answer (an AP, or the catalogue name), null without one, and
     * [answeredByEngine] whether the engine gave it; [rule] the catalogue rule that accepted the engine's name or spot
     * ([QuestPanelMatch.EngineRule.label]), null otherwise.
     */
    fun record(
        kind: WeeklyCrop,
        crop: Pattern?,
        engine: EngineWeekly?,
        engineUnavailable: String?,
        tesseract: List<OcrText>?,
        value: String?,
        answeredByEngine: Boolean,
        startedNanos: Long,
        rule: String? = null,
    ) {
        if (!enabled) return
        val json = DiagnosticJson.write(linkedMapOf(
            // 2 since issue #803: `rule` and the engine's character candidates.
            "schema" to 2,
            "reader" to "weeklyEngineFirst",
            "server" to prefs.gameServer.simple,
            "time" to SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(Date()),
            "run" to diagnostics.runId,
            "crop" to kind.name,
            "cropSize" to crop?.let { listOf(it.width, it.height) },
            "engineUnavailable" to engineUnavailable,
            "engine" to engine?.let {
                linkedMapOf(
                    "ap" to it.apOrNull,
                    "reason" to (it.field as? EngineWeeklyField.Unknown)?.reason?.name,
                    "text" to it.text,
                    "confidence" to it.confidence,
                    "weakest" to it.weakest,
                    "engineTimeUs" to it.engineTime?.inWholeMicroseconds,
                    "callTimeUs" to it.duration.inWholeMicroseconds,
                    "detail" to it.detail,
                    "charConfidences" to it.charConfidences.takeIf { c -> c.isNotEmpty() },
                    "candidates" to it.charCandidates.takeIf { c -> c.isNotEmpty() }?.map { step ->
                        step.map { c -> listOf(c.codePoint, c.probability) }
                    },
                )
            },
            "tesseract" to tesseract?.map { linkedMapOf("text" to it.text, "confidence" to it.confidence) },
            "answeredBy" to when {
                value == null -> "none"
                answeredByEngine -> "engine"
                else -> "kotlin"
            },
            "value" to value,
            "rule" to rule,
            "elapsedMs" to (System.nanoTime() - startedNanos) / 1_000_000,
        ))
        val stem = "${recorded + 1}-${kind.name}"
        diagnostics.record(DIAGNOSTIC_READER, stem, crop?.let { mapOf("" to it) }.orEmpty(), json)
        ++recorded
    }
}
