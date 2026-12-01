package io.github.fate_grand_automata.scripts.modules

import io.github.lib_automata.Pattern
import kotlin.time.Duration

/**
 * The crops the Rust bond reader reads (native/fga-sensing `readers::bond::Crop`), with the code the engine's
 * request names them by (`bond_crop` in wire-codes.txt). Each is cut by
 * [io.github.fate_grand_automata.scripts.locations.BondLocations] at one size, listed in
 * native/fga-sensing/src/readers/bond/crop-size.txt.
 */
enum class BondCrop(val code: Int) {
    /** A result column's gain line, `gainText(index)`. */
    Gain(0),

    /** The level-up popup's reached level, `reachedLevel(arrow)`. */
    Level(1),
}

/**
 * The Rust reader of the bond screen's crops. [BondReader] asks it first for each gain column and for the
 * level-up popup's level, and reads that crop with Tesseract exactly as before whenever it gives no value
 * (design 0026, D-1: one reader answers a crop, the two are never mixed). Every guard after the read stays: an
 * engine value is checked by the column base cross-check and the two-frame agreement like a Tesseract value. It is
 * the support-score engine's loaded model: the Rust implementation is the same object as the run's support score
 * engine, so it loads, fails and closes with it. Builds without the engine bind [NoBondEngine].
 *
 * None of its members throws, short of errors that leave the virtual machine unusable. The first
 * [unavailableReason] or [readBond] loads the engine, so neither may run on the main thread.
 */
interface BondEngine {
    /** Why the engine cannot read, or null when it can. Loads the engine the first time. */
    val unavailableReason: String?

    /** How long the first load took, null before it ran. For the log. */
    val loadTime: Duration?

    /** [crop] is the gray 720p crop of [kind], as the app cuts it. */
    fun readBond(crop: Pattern, kind: BondCrop): EngineBond
}

/** The binding of every build that has no engine. */
object NoBondEngine : BondEngine {
    private const val REASON = "this build has no bond engine"

    override val unavailableReason = REASON
    override val loadTime: Duration? = null

    override fun readBond(crop: Pattern, kind: BondCrop) = EngineBond.unknown(EngineBondUnknownReason.Unavailable, REASON)
}

/** Why the engine gave no value. The first six are the reader's own; the last two are the binding's. */
enum class EngineBondUnknownReason {
    Blank,
    LowConfidence,
    Format,
    Range,
    CropSize,

    /** A gain's ink runs into a side of the crop, or a level's ink starts at its left edge, so a digit may be missing. */
    Truncated,

    /** The engine answered something malformed, or failed while reading. */
    EngineError,

    /** No engine: not in this build, not packaged, its model missing, or it did not load. */
    Unavailable,
}

/** A gain, a level or the reason there is none; there is no number that stands for "unknown". */
sealed interface EngineBondField {
    data class Gain(val base: Int, val bonus: Int) : EngineBondField
    data class Level(val level: Int) : EngineBondField
    data class Unknown(val reason: EngineBondUnknownReason) : EngineBondField
}

/**
 * One read. [text], the confidences, [engineTime] and [detail] are for the log only, except that [BondReader]
 * keeps [text] and [confidence] as the column's evidence for the base cross-check. [duration] is the whole call as
 * the caller saw it; [engineTime] is the engine's own reading time, null when the engine did not read.
 */
data class EngineBond(
    val field: EngineBondField,
    val text: String,
    val confidence: Float?,
    val digitConfidence: Float?,
    val duration: Duration,
    val engineTime: Duration? = null,
    /** For an [EngineBondUnknownReason.EngineError] or [EngineBondUnknownReason.Unavailable] read: what went wrong. */
    val detail: String? = null,
    /** The weakest digit's confidence among the digit classes (native/fga-sensing `readers::among_digits`), for the log. */
    val digitConfidenceAmongDigits: Float? = null,
    /**
     * The engine accepted the value by the among-digits rule after its digit floor refused it (the floors alone accepted it
     * when false). For the log only: the value is the engine's answer either way.
     */
    val acceptedAmongDigits: Boolean = false,
) {
    companion object {
        fun unknown(reason: EngineBondUnknownReason, detail: String?, duration: Duration = Duration.ZERO) = EngineBond(
            field = EngineBondField.Unknown(reason),
            text = "",
            confidence = null,
            digitConfidence = null,
            duration = duration,
            detail = detail,
        )
    }
}
