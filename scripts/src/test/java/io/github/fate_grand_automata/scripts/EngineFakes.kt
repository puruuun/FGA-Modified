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

object EngineAnswers {
    fun ordinary(classScore: Int) = EngineScore(
        EngineField.Value(classScore),
        EngineField.Unknown(EngineUnknownReason.NotShown),
        EngineDisplay.Ordinary,
        "+$classScore",
        0.99f,
        0.97f,
        31.milliseconds,
        25_000.microseconds,
    )

    fun compound(classScore: Int, grandScore: Int) = EngineScore(
        EngineField.Value(classScore),
        EngineField.Value(grandScore),
        EngineDisplay.Compound,
        "+$classScore/+$grandScore",
        0.98f,
        0.95f,
        33.milliseconds,
        27_000.microseconds,
    )

    fun refused(reason: EngineUnknownReason, text: String = "+6") = when (reason) {
        EngineUnknownReason.CropSize -> EngineScore(
            EngineField.Unknown(reason),
            EngineField.Unknown(reason),
            EngineDisplay.Unknown,
            "",
            null,
            null,
            1.milliseconds,
            Duration.ZERO,
        )

        EngineUnknownReason.Blank -> EngineScore(
            EngineField.Unknown(reason),
            EngineField.Unknown(reason),
            EngineDisplay.Unknown,
            "",
            0.0f,
            null,
            30.milliseconds,
            24_000.microseconds,
        )

        else -> EngineScore(
            EngineField.Unknown(reason),
            EngineField.Unknown(reason),
            EngineDisplay.Unknown,
            text,
            0.5f,
            0.4f,
            30.milliseconds,
            24_000.microseconds,
        )
    }

    val REFUSALS = listOf(
        EngineUnknownReason.Blank,
        EngineUnknownReason.LowConfidence,
        EngineUnknownReason.Format,
        EngineUnknownReason.Range,
        EngineUnknownReason.Clipped,
        EngineUnknownReason.CropSize,
    )

    fun ordinaryOutOfRange() = EngineScore(
        EngineField.Unknown(EngineUnknownReason.Range),
        EngineField.Unknown(EngineUnknownReason.NotShown),
        EngineDisplay.Unknown,
        "+63",
        0.99f,
        0.97f,
        31.milliseconds,
        25_000.microseconds,
    )

    fun engineError(detail: String = "malformed engine reply: magic 0") =
        EngineScore.unknown(EngineUnknownReason.EngineError, detail, 1.milliseconds)

    fun unavailable(detail: String = "the engine was closed at the end of the run") =
        EngineScore.unknown(EngineUnknownReason.Unavailable, detail)
}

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
        reason?.let { return EngineAnswers.unavailable(it) }
        return answer(field).also {
            if (it.classScore == EngineField.Unknown(EngineUnknownReason.EngineError) && it.detail != NOT_GRAY) {
                reason = reasonAfterEngineError(it.detail)
            }
        }
    }

    companion object {
        const val NOT_GRAY = "the score field is not a grayscale image"
    }
}

// #673
fun engineTimedOut(call: String) =
    "the engine did not answer $call within 10s and is not used again; FGA must be restarted before the engine can be used again"

fun reasonAfterEngineError(detail: String?) = if (detail != null && detail.startsWith("the engine did not answer ")) {
    detail
} else {
    "the engine failed in a read and is not used again in this run: $detail"
}
