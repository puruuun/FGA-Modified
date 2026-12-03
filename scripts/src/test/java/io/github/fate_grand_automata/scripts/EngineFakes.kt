package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.supportSelection.EngineDisplay
import io.github.fate_grand_automata.scripts.supportSelection.EngineField
import io.github.fate_grand_automata.scripts.supportSelection.EngineScore
import io.github.fate_grand_automata.scripts.supportSelection.EngineUnknownReason
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.lib_automata.Pattern
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds

/**
 * Answers in the shapes the real engine sends: fga-sensing's `decide` with `RangePolicy::Joint`
 * through ScoreWire. An ordinary read has a class value and a Grand `NotShown`; a compound read has
 * both values; every rule that refuses a read (size, blank, confidence, format, a joint range
 * failure, clipping) makes both fields unknown with the same reason and the display unknown; an
 * ordinary number out of range is class `Range` with Grand `NotShown`; the binding's own failures
 * are `EngineError` or `Unavailable` on both fields with a detail.
 */
object EngineAnswers {
    fun ordinary(classScore: Int) = EngineScore(
        EngineField.Value(classScore), EngineField.Unknown(EngineUnknownReason.NotShown), EngineDisplay.Ordinary,
        "+$classScore", 0.99f, 0.97f, 31.milliseconds, 25_000.microseconds,
    )

    fun compound(classScore: Int, grandScore: Int) = EngineScore(
        EngineField.Value(classScore), EngineField.Value(grandScore), EngineDisplay.Compound,
        "+$classScore/+$grandScore", 0.98f, 0.95f, 33.milliseconds, 27_000.microseconds,
    )

    /**
     * One of the reader's refusals: Blank, LowConfidence, Format, Range (joint), Clipped, CropSize.
     * A blank read has an empty text and so no character confidence. A crop of another size is
     * refused before the model runs (wire.rs `encode_unknown`): no text, no confidences and an
     * engine time of 0, which ScoreWire decodes as zero, not as none.
     */
    fun refused(reason: EngineUnknownReason, text: String = "+6") = when (reason) {
        EngineUnknownReason.CropSize -> EngineScore(
            EngineField.Unknown(reason), EngineField.Unknown(reason), EngineDisplay.Unknown,
            "", null, null, 1.milliseconds, Duration.ZERO,
        )
        EngineUnknownReason.Blank -> EngineScore(
            EngineField.Unknown(reason), EngineField.Unknown(reason), EngineDisplay.Unknown,
            "", 0.0f, null, 30.milliseconds, 24_000.microseconds,
        )
        else -> EngineScore(
            EngineField.Unknown(reason), EngineField.Unknown(reason), EngineDisplay.Unknown,
            text, 0.5f, 0.4f, 30.milliseconds, 24_000.microseconds,
        )
    }

    val REFUSALS = listOf(
        EngineUnknownReason.Blank, EngineUnknownReason.LowConfidence, EngineUnknownReason.Format,
        EngineUnknownReason.Range, EngineUnknownReason.Clipped, EngineUnknownReason.CropSize,
    )

    fun ordinaryOutOfRange() = EngineScore(
        EngineField.Unknown(EngineUnknownReason.Range), EngineField.Unknown(EngineUnknownReason.NotShown),
        EngineDisplay.Unknown, "+63", 0.99f, 0.97f, 31.milliseconds, 25_000.microseconds,
    )

    fun engineError(detail: String = "malformed engine reply: magic 0") =
        EngineScore.unknown(EngineUnknownReason.EngineError, detail, 1.milliseconds)

    fun unavailable(detail: String = "the engine was closed at the end of the run") =
        EngineScore.unknown(EngineUnknownReason.Unavailable, detail)
}

/**
 * An engine whose availability and answers a test scripts; it counts what the reader asks. As the real engine, an
 * engine error ends it for the run, except the one a crop without gray pixels gives, which is that crop's own.
 */
class FakeSupportScoreEngine(
    var reason: String? = null,
    override val loadTime: Duration? = 120.milliseconds,
    private val answer: (Pattern) -> EngineScore = { EngineAnswers.engineError() },
) : SupportScoreEngine {
    var reasonAsks = 0
    val reads = mutableListOf<Pattern>()

    override val unavailableReason: String?
        get() {
            reasonAsks++
            return reason
        }

    override fun read(field: Pattern): EngineScore {
        reads += field
        // The real engine answers a read after a failed load or a close the same way.
        reason?.let { return EngineAnswers.unavailable(it) }
        return answer(field).also {
            if (it.classScore == EngineField.Unknown(EngineUnknownReason.EngineError) && it.detail != NOT_GRAY) {
                reason = reasonAfterEngineError(it.detail)
            }
        }
    }

    companion object {
        /** RustSupportScoreEngine's detail for a field whose pattern has no gray pixels. */
        const val NOT_GRAY = "the score field is not a grayscale image"
    }
}

/**
 * `RustSupportScoreEngine.timedOut(call, 10.seconds)`: the detail of a read that did not answer within its deadline,
 * and the reason the engine gives from then on (issue #673).
 */
fun engineTimedOut(call: String) =
    "the engine did not answer $call within 10s and is not used again; FGA must be restarted before the engine can be used again"

/** The reason the real engine gives after an engine error with [detail]: a read past its deadline keeps its own text. */
fun reasonAfterEngineError(detail: String?) =
    if (detail != null && detail.startsWith("the engine did not answer ")) detail
    else "the engine failed in a read and is not used again in this run: $detail"
