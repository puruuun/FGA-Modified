package io.github.fate_grand_automata.scripts.supportSelection

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.locations.SupportScoreLayout
import io.github.fate_grand_automata.scripts.locations.SupportScreenLocations
import io.github.lib_automata.Pattern
import kotlin.time.Duration

interface SupportScoreEngine : AutoCloseable {
    val unavailableReason: String?

    val available: Boolean get() = unavailableReason == null

    val loadTime: Duration?

    fun read(field: Pattern): EngineScore

    override fun close() = Unit
}

object SupportScoreEngineField {
    const val WIDTH = 60
    const val HEIGHT = 30

    const val RECOGNISED_ROWS_END = 26

    fun cut(api: IFgoAutomataApi, bounds: SupportBounds, tag: String): Pattern = with(api) {
        SupportScoreLayout.numberRegion(bounds.region).getPattern(tag)
    }

    fun fits(field: Pattern) = field.width == WIDTH && field.height == HEIGHT

    fun recognisedEndY(bounds: SupportBounds): Int =
        bounds.region.y + SupportScoreLayout.SCORE_Y + RECOGNISED_ROWS_END * (SupportScoreLayout.SCORE_HEIGHT / HEIGHT)

    // #657, docs/agents/rust-native.md
    fun coveredByBottomBand(bounds: SupportBounds): Boolean =
        recognisedEndY(bounds) > SupportScreenLocations.BOTTOM_BAND_TOP_Y

    fun refusal(bounds: SupportBounds, field: Pattern): EngineFieldRefusal? = when {
        !fits(field) -> EngineFieldRefusal.CropSize
        coveredByBottomBand(bounds) -> EngineFieldRefusal.BottomBand
        else -> null
    }
}

enum class EngineFieldRefusal {
    CropSize,

    BottomBand,
}

object NoSupportScoreEngine : SupportScoreEngine {
    private const val REASON = "this build has no support-score engine"

    override val unavailableReason = REASON
    override val loadTime: Duration? = null

    override fun read(field: Pattern) = EngineScore.unknown(EngineUnknownReason.Unavailable, REASON)
}

enum class EngineUnknownReason {
    Blank,
    LowConfidence,
    Format,
    Range,
    Clipped,
    NotShown,
    CropSize,

    EngineError,

    Unavailable,
}

sealed interface EngineField {
    data class Value(val value: Int) : EngineField
    data class Unknown(val reason: EngineUnknownReason) : EngineField

    val valueOrNull: Int? get() = (this as? Value)?.value
}

enum class EngineDisplay { Ordinary, Compound, Unknown }

data class EngineScore(
    val classScore: EngineField,
    val grandScore: EngineField,
    val display: EngineDisplay,
    val text: String,
    val confidence: Float?,
    val minCharConfidence: Float?,
    val duration: Duration,
    val engineTime: Duration? = null,
    val detail: String? = null,
    val signCorrected: Boolean = false,
    val slashCorrected: Boolean = false,
) {
    companion object {
        fun unknown(reason: EngineUnknownReason, detail: String?, duration: Duration = Duration.ZERO) = EngineScore(
            classScore = EngineField.Unknown(reason),
            grandScore = EngineField.Unknown(reason),
            display = EngineDisplay.Unknown,
            text = "",
            confidence = null,
            minCharConfidence = null,
            duration = duration,
            detail = detail,
        )
    }
}
