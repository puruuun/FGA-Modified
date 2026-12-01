package io.github.fate_grand_automata.scripts.modules

import io.github.lib_automata.Pattern
import kotlin.time.Duration

/**
 * The Rust reader of a gold ember stack's count in the gift box (native/fga-sensing `readers::gift_count`).
 * [GiftCountReader] asks it first for each count crop and reads that crop with Tesseract exactly as before
 * whenever it gives no count (design 0026, D-1: one reader answers a crop, the two are never mixed). It is the
 * support-score engine's loaded model: the Rust implementation is the same object as the run's support score
 * engine, so it loads, fails and closes with it. Builds without the engine bind [NoGiftCountEngine].
 *
 * A port of its own, as the other engine readers have, so `scripts` code that reads the count depends on this
 * one read only, and each reader's fakes answer only what its read can.
 *
 * None of its members throws, short of errors that leave the virtual machine unusable. The first
 * [unavailableReason] or [readGiftCount] loads the engine, so neither may run on the main thread.
 */
interface GiftCountEngine {
    /** Why the engine cannot read, or null when it can. Loads the engine the first time. */
    val unavailableReason: String?

    /** How long the first load took, null before it ran. For the log. */
    val loadTime: Duration?

    /** [crop] is the gray 720p crop of the count region (150x50), as the app cuts it. */
    fun readGiftCount(crop: Pattern): EngineGiftCount
}

/** The binding of every build that has no engine. */
object NoGiftCountEngine : GiftCountEngine {
    private const val REASON = "this build has no gift box count engine"

    override val unavailableReason = REASON
    override val loadTime: Duration? = null

    override fun readGiftCount(crop: Pattern) = EngineGiftCount.unknown(EngineGiftUnknownReason.Unavailable, REASON)
}

/** Why the engine gave no count. The first six are the reader's own; the last two are the binding's. */
enum class EngineGiftUnknownReason {
    Blank,
    LowConfidence,
    Format,
    Range,
    CropSize,

    /** The count's ink runs into the right side of the crop, so a digit may be missing. */
    Truncated,

    /** The engine answered something malformed, or failed while reading. */
    EngineError,

    /** No engine: not in this build, not packaged, its model missing, or it did not load. */
    Unavailable,
}

/** A count (1..999) or the reason there is none; there is no number that stands for "unknown". */
sealed interface EngineGiftField {
    data class Count(val count: Int) : EngineGiftField
    data class Unknown(val reason: EngineGiftUnknownReason) : EngineGiftField

    val countOrNull: Int? get() = (this as? Count)?.count
}

/**
 * One read. [text], the confidences, [engineTime] and [detail] are for the log only. [duration] is the whole call
 * as the caller saw it; [engineTime] is the engine's own reading time, null when the engine did not read.
 * [acceptedAmongDigits] says the count passed the among-digits rule after the digit floor refused it.
 */
data class EngineGiftCount(
    val field: EngineGiftField,
    val text: String,
    val confidence: Float?,
    val digitConfidence: Float?,
    val duration: Duration,
    val engineTime: Duration? = null,
    /** For an [EngineGiftUnknownReason.EngineError] or [EngineGiftUnknownReason.Unavailable] read: what went wrong. */
    val detail: String? = null,
    val digitConfidenceAmongDigits: Float? = null,
    val acceptedAmongDigits: Boolean = false,
) {
    companion object {
        fun unknown(reason: EngineGiftUnknownReason, detail: String?, duration: Duration = Duration.ZERO) = EngineGiftCount(
            field = EngineGiftField.Unknown(reason),
            text = "",
            confidence = null,
            digitConfidence = null,
            duration = duration,
            detail = detail,
        )
    }
}
