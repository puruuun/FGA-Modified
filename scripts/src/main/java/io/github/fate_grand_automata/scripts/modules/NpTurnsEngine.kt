package io.github.fate_grand_automata.scripts.modules

import io.github.lib_automata.Pattern
import kotlin.time.Duration

/**
 * The Rust reader of the NP type change banner's remaining-turns digit (native/fga-sensing
 * `readers::np_turns`). [NpCardTypeReader.readChangeTurns] asks it first and reads the crop with
 * Tesseract exactly as before whenever it gives no number (design 0026, D-1: one reader answers a
 * crop, the two are never mixed). It is the support-score engine's loaded model: the Rust
 * implementation is the same object as the run's support score engine, so it loads, fails and
 * closes with it. Builds without the engine bind [NoNpTurnsEngine].
 *
 * A port of its own, as the NP level and skill level readers have, so `scripts` code that reads
 * the banner depends on this one read only, and each reader's fakes answer only what its read can.
 *
 * None of its members throws, short of errors that leave the virtual machine unusable. The first
 * [unavailableReason] or [readNpTurns] loads the engine, so neither may run on the main thread.
 */
interface NpTurnsEngine {
    /** Why the engine cannot read, or null when it can. Loads the engine the first time. */
    val unavailableReason: String?

    /** How long the first load took, null before it ran. For the log. */
    val loadTime: Duration?

    /** [crop] is the gray 720p crop of `servantNpChangeTurnsRegion`, as the app cuts it. */
    fun readNpTurns(crop: Pattern): EngineNpTurns
}

/** The binding of every build that has no engine. */
object NoNpTurnsEngine : NpTurnsEngine {
    private const val REASON = "this build has no NP change turns engine"

    override val unavailableReason = REASON
    override val loadTime: Duration? = null

    override fun readNpTurns(crop: Pattern) = EngineNpTurns.unknown(EngineTurnsUnknownReason.Unavailable, REASON)
}

/** Why the engine gave no number. The first five are the reader's own; the last two are the binding's. */
enum class EngineTurnsUnknownReason {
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

/** A number of turns (1..9) or the reason there is none; there is no number that stands for "unknown". */
sealed interface EngineTurnsField {
    data class Turns(val turns: Int) : EngineTurnsField
    data class Unknown(val reason: EngineTurnsUnknownReason) : EngineTurnsField

    val turnsOrNull: Int? get() = (this as? Turns)?.turns
}

/**
 * One read. [text], the confidences, [engineTime] and [detail] are for the log only. [duration]
 * is the whole call as the caller saw it; [engineTime] is the engine's own reading time, null when
 * the engine did not read.
 */
data class EngineNpTurns(
    val field: EngineTurnsField,
    val text: String,
    val confidence: Float?,
    val digitConfidence: Float?,
    val duration: Duration,
    val engineTime: Duration? = null,
    /** For an [EngineTurnsUnknownReason.EngineError] or [EngineTurnsUnknownReason.Unavailable] read: what went wrong. */
    val detail: String? = null,
) {
    companion object {
        fun unknown(reason: EngineTurnsUnknownReason, detail: String?, duration: Duration = Duration.ZERO) = EngineNpTurns(
            field = EngineTurnsField.Unknown(reason),
            text = "",
            confidence = null,
            digitConfidence = null,
            duration = duration,
            detail = detail,
        )
    }
}
