package io.github.fate_grand_automata.scripts.supportSelection

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.diagnostics.DiagnosticJson
import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.diagnostics.NoReaderDiagnostics
import io.github.fate_grand_automata.scripts.locations.SupportScreenLocations
import io.github.fate_grand_automata.scripts.modules.EngineUnavailableException
import io.github.fate_grand_automata.scripts.modules.failure
import io.github.lib_automata.Pattern
import io.github.lib_automata.dagger.ScriptScope
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

/**
 * Design 0026, D-1: the engine's answer when it decides every condition the caller asked for,
 * otherwise null, and the row is not matched.
 *
 * An ordinary display with a class value is the definite "no Grand score":
 * [SupportScoreSelection.matches] rejects it under a Grand condition.
 */
object EngineScoreCompleteness {
    fun answer(score: EngineScore, checkClass: Boolean, checkGrand: Boolean): SupportScores? {
        if (!checkClass && !checkGrand) return null
        val classValue = score.classScore.valueOrNull
        val grandValue = score.grandScore.valueOrNull
        if (checkClass && classValue == null) return null
        if (checkGrand) {
            when (score.display) {
                EngineDisplay.Compound -> if (grandValue == null) return null

                EngineDisplay.Ordinary ->
                    if (classValue == null ||
                        score.grandScore != EngineField.Unknown(EngineUnknownReason.NotShown)
                    ) {
                        return null
                    }

                EngineDisplay.Unknown -> return null
            }
        }
        return when (score.display) {
            EngineDisplay.Ordinary -> SupportScores(classValue, null, SupportScoreDisplay.Ordinary)
            EngineDisplay.Compound -> SupportScores(classValue, grandValue, SupportScoreDisplay.Compound)
            EngineDisplay.Unknown -> SupportScores(classValue, grandValue, SupportScoreDisplay.Unknown)
        }
    }
}

/**
 * The support selection's score reader: the Rust engine alone (issue #811 step 3a; owner, 2026-12-02).
 * Like every reader it reads only within the caller's snapshot.
 *
 * - A row the engine cannot decide (a refusal of the reader, a field of another size, a field the
 *   bottom band can cover) is answered with no values and [SupportScores.unknownReason], so the
 *   selection does not match it and goes on with the next row.
 * - An engine that cannot read ([SupportScoreEngine.unavailableReason], or a read that answers
 *   [EngineUnknownReason.Unavailable] or [EngineUnknownReason.EngineError], whether or not the
 *   engine survives it) ends the run: [read] throws [EngineUnavailableException], which the
 *   support selection turns into its stop before any support is chosen. A missed row only costs a
 *   refresh, but a run that goes on without the engine never matches a row and refreshes the list
 *   to its limit and then falls back to another selection mode.
 *
 * [SupportScoreEngine.unavailableReason] is asked once per row. The engine keeps a failed load and
 * its close as its final state, so after the first row this costs one uncontended lock; the first
 * ask loads the engine, on the script thread.
 *
 * With diagnostics on, each row gets a record under [DIAGNOSTIC_READER], written before a stop.
 */
@ScriptScope
class EngineSupportScoreReader @Inject constructor(
    private val api: IFgoAutomataApi,
    private val engine: SupportScoreEngine,
    private val diagnostics: IReaderDiagnostics = NoReaderDiagnostics,
) : ISupportScoreReader {
    companion object {
        const val DIAGNOSTIC_READER = "support-score-engine"
        const val FIELD_TAG = "support_score_engine_field"

        /** Diagnostics stop recording after this many candidates in one run. */
        const val MAX_DIAGNOSTIC_CANDIDATES = 500
    }

    private sealed interface Outcome {
        data class Unavailable(val reason: String) : Outcome
        data class Failed(val score: EngineScore, val reason: String) : Outcome
        data class FieldSize(val width: Int, val height: Int) : Outcome
        data class BottomBand(val recognisedEndY: Int) : Outcome
        data class Incomplete(val score: EngineScore) : Outcome
        data class Answered(val score: EngineScore) : Outcome
    }

    private var diagnosticCandidates = 0

    override fun read(
        bounds: SupportBounds,
        checkClass: Boolean,
        checkGrand: Boolean,
        screen: Int,
        row: Int,
    ): SupportScores {
        if (!checkClass && !checkGrand) return SupportScores()
        val record = diagnostics.enabled && diagnosticCandidates < MAX_DIAGNOSTIC_CANDIDATES
        val started = if (record) System.nanoTime() else 0L

        val why = engine.unavailableReason
        if (why != null) {
            if (record) {
                record(
                    bounds, checkClass, checkGrand, screen, row,
                    Outcome.Unavailable(
                        why,
                    ),
                    null, null, started,
                )
            }
            throw EngineUnavailableException(why)
        }

        return SupportScoreEngineField.cut(api, bounds, FIELD_TAG).use { field ->
            val outcome: Outcome = when (SupportScoreEngineField.refusal(bounds, field)) {
                EngineFieldRefusal.CropSize -> Outcome.FieldSize(field.width, field.height)

                EngineFieldRefusal.BottomBand -> Outcome.BottomBand(SupportScoreEngineField.recognisedEndY(bounds))

                null -> {
                    val score = engine.read(field)
                    val failure = score.failure()
                    when {
                        failure != null -> Outcome.Failed(score, failure)
                        EngineScoreCompleteness.answer(score, checkClass, checkGrand) != null -> Outcome.Answered(score)
                        else -> Outcome.Incomplete(score)
                    }
                }
            }
            if (outcome is Outcome.Failed) {
                if (record) record(bounds, checkClass, checkGrand, screen, row, outcome, null, field, started)
                throw EngineUnavailableException(outcome.reason)
            }
            val scores =
                (outcome as? Outcome.Answered)?.let { EngineScoreCompleteness.answer(it.score, checkClass, checkGrand) }
                    ?: SupportScores(unknownReason = unknownReason(outcome))
            if (record) record(bounds, checkClass, checkGrand, screen, row, outcome, scores, field, started)
            scores
        }
    }

    /**
     * The selection log's reason for a row the engine did not decide: `crop_size WxH`,
     * `bottom_band recognisedEndY1440=Y bandTopY1440=Y`, or `engine class=C grand=G display=D`
     * with each field's value or the engine's reason for it.
     */
    private fun unknownReason(outcome: Outcome): String = when (outcome) {
        is Outcome.FieldSize -> "crop_size ${outcome.width}x${outcome.height}"

        is Outcome.BottomBand ->
            "bottom_band recognisedEndY1440=${outcome.recognisedEndY} bandTopY1440=${SupportScreenLocations.BOTTOM_BAND_TOP_Y}"

        is Outcome.Incomplete ->
            "engine class=${outcome.score.classScore.describe()} grand=${outcome.score.grandScore.describe()} display=${outcome.score.display.name}"

        is Outcome.Answered, is Outcome.Unavailable, is Outcome.Failed -> error("no unknown reason for $outcome")
    }

    private fun record(
        bounds: SupportBounds,
        checkClass: Boolean,
        checkGrand: Boolean,
        screen: Int,
        row: Int,
        outcome: Outcome,
        scores: SupportScores?,
        field: Pattern?,
        started: Long,
    ) {
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        val engineScore = when (outcome) {
            is Outcome.Answered -> outcome.score
            is Outcome.Incomplete -> outcome.score
            is Outcome.Failed -> outcome.score
            else -> null
        }
        val unknown: Map<String, Any?>? = when (outcome) {
            is Outcome.Answered -> null

            is Outcome.Unavailable -> linkedMapOf("why" to "unavailable", "detail" to outcome.reason)

            is Outcome.Failed -> linkedMapOf("why" to "engineFailure", "detail" to outcome.reason)

            is Outcome.FieldSize -> linkedMapOf("why" to "fieldSize", "size" to listOf(outcome.width, outcome.height))

            is Outcome.BottomBand -> linkedMapOf(
                "why" to "bottomBand",
                "recognisedEndY1440" to outcome.recognisedEndY,
                "bandTopY1440" to SupportScreenLocations.BOTTOM_BAND_TOP_Y,
            )

            is Outcome.Incomplete -> linkedMapOf(
                "why" to "incomplete",
                "class" to outcome.score.classScore.describe(),
                "grand" to outcome.score.grandScore.describe(),
                "display" to outcome.score.display.name,
                "detail" to outcome.score.detail,
            )
        }
        val json = DiagnosticJson.write(
            linkedMapOf(
                "schema" to 2,
                "reader" to "supportScoreEngine",
                "server" to api.prefs.gameServer.simple,
                "time" to SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(Date()),
                "run" to diagnostics.runId,
                "screen" to screen,
                "row" to row,
                "rowY1440" to bounds.region.y,
                "checkClass" to checkClass,
                "checkGrand" to checkGrand,
                "answeredBy" to if (outcome is Outcome.Answered) "engine" else "none",
                "unknown" to unknown,
                "stopsRun" to (outcome is Outcome.Unavailable || outcome is Outcome.Failed),
                "engine" to engineScore?.let {
                    linkedMapOf(
                        "class" to it.classScore.describe(),
                        "grand" to it.grandScore.describe(),
                        "display" to it.display.name,
                        "text" to it.text,
                        "confidence" to it.confidence,
                        "minCharConfidence" to it.minCharConfidence,
                        "signCorrected" to it.signCorrected,
                        "slashCorrected" to it.slashCorrected,
                        "engineTimeUs" to it.engineTime?.inWholeMicroseconds,
                        "callTimeUs" to it.duration.inWholeMicroseconds,
                        "detail" to it.detail,
                    )
                },
                "engineLoadMs" to engine.loadTime?.inWholeMilliseconds,
                "result" to scores?.let {
                    linkedMapOf(
                        "class" to it.classScore,
                        "grand" to it.grandScore,
                        "display" to it.display.name,
                        "unknownReason" to it.unknownReason,
                    )
                },
                "matched" to (scores?.let { SupportScoreSelection.matches(it, checkClass, checkGrand) } ?: false),
                "elapsedMs" to elapsedMs,
            ),
        )
        // The engine's crop goes with every record the engine read, so a refused row can be looked at too.
        val images = if (engineScore != null && field != null) mapOf("" to field) else emptyMap()
        diagnostics.record(DIAGNOSTIC_READER, "$screen-$row", images, json)
        ++diagnosticCandidates
    }

    private fun EngineField.describe(): Any = when (this) {
        is EngineField.Value -> value
        is EngineField.Unknown -> reason.name
    }
}
