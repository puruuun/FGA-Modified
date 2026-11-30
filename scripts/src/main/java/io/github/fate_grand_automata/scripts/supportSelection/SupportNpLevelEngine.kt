package io.github.fate_grand_automata.scripts.supportSelection

import io.github.lib_automata.Pattern
import kotlin.time.Duration

/**
 * The Rust reader of the support NP level digit (native/fga-sensing `readers::np_level`).
 * [SupportNpLevelReader] asks it first on the suffix crop it cut after "Lv." and reads with
 * Tesseract as before whenever it gives no level (design 0026, D-1: one reader answers a row, the
 * two are never mixed). It is the support-score engine's loaded model: the Rust implementation is
 * the same object as the run's [SupportScoreEngine], so it loads, fails and closes with it. Builds
 * without the engine bind [NoSupportNpLevelEngine].
 *
 * None of its members throws, short of errors that leave the virtual machine unusable. The first
 * [unavailableReason] or [readNpLevel] loads the engine, so neither may run on the main thread.
 */
interface SupportNpLevelEngine {
    /** Why the engine cannot read, or null when it can. Loads the engine the first time. */
    val unavailableReason: String?

    /** How long the first load took, null before it ran. For the log. */
    val loadTime: Duration?

    /** [suffix] is the gray 720p crop the reader cut after "Lv.", the level digit included. */
    fun readNpLevel(suffix: Pattern): EngineNpLevel
}

/** The binding of every build that has no engine. */
object NoSupportNpLevelEngine : SupportNpLevelEngine {
    private const val REASON = "this build has no NP level engine"

    override val unavailableReason = REASON
    override val loadTime: Duration? = null

    override fun readNpLevel(suffix: Pattern) = EngineNpLevel.unknown(EngineNpUnknownReason.Unavailable, REASON)
}

/** Why the engine gave no level. The first five are the reader's own; the last two are the binding's. */
enum class EngineNpUnknownReason {
    Blank,
    LowConfidence,
    Format,
    Range,
    CropSize,

    /** The engine answered something malformed, or failed while reading. */
    EngineError,

    /** No engine: not in this build, not packaged, its model missing, or it did not load. */
    Unavailable,
}

/** A level 1..5 or the reason there is none; there is no number that stands for "unknown". */
sealed interface EngineNpField {
    data class Level(val level: Int) : EngineNpField
    data class Unknown(val reason: EngineNpUnknownReason) : EngineNpField

    val levelOrNull: Int? get() = (this as? Level)?.level
}

/**
 * One read. [text], the confidences, [engineTime] and [detail] are for the log only. [duration]
 * is the whole call as the caller saw it; [engineTime] is the engine's own reading time, null when
 * the engine did not read.
 */
data class EngineNpLevel(
    val field: EngineNpField,
    val text: String,
    val confidence: Float?,
    val digitConfidence: Float?,
    val duration: Duration,
    val engineTime: Duration? = null,
    /** For an [EngineNpUnknownReason.EngineError] or [EngineNpUnknownReason.Unavailable] read: what went wrong. */
    val detail: String? = null,
    /** The digit's confidence among the digit classes (native/fga-sensing `readers::among_digits`), for the log. */
    val digitConfidenceAmongDigits: Float? = null,
    /**
     * The engine accepted the value by the among-digits rule after its digit floor refused it (the floors alone accepted it
     * when false). For the log only: the value is the engine's answer either way.
     */
    val acceptedAmongDigits: Boolean = false,
) {
    companion object {
        fun unknown(reason: EngineNpUnknownReason, detail: String?, duration: Duration = Duration.ZERO) = EngineNpLevel(
            field = EngineNpField.Unknown(reason),
            text = "",
            confidence = null,
            digitConfidence = null,
            duration = duration,
            detail = detail,
        )
    }
}
