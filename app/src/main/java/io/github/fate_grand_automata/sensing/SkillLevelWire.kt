package io.github.fate_grand_automata.sensing

import io.github.fate_grand_automata.scripts.modules.EngineSkillField
import io.github.fate_grand_automata.scripts.modules.EngineSkillLevel
import io.github.fate_grand_automata.scripts.modules.EngineSkillUnknownReason
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/**
 * Reads the reply of `RustSensing.readSkillLevel`, laid out by native/fga-ffi/src/score_engine/skill_wire.rs
 * (its codes are the `skill_reason`, `skill_layout` and `skill_crop` lines of wire-codes.txt). Anything
 * that does not fit that layout exactly is [EngineSkillUnknownReason.EngineError], never a level: a wrong
 * magic (a score or NP level reply included) or length, an unknown status or reason code, a level outside
 * the crop's range, a level with a reason, an unknown level without one, a flag bit, or text that is not
 * valid code points.
 */
object SkillLevelWire {
    /** `FSL1`. */
    const val MAGIC = 0x46534C31
    const val HEADER_LEN = 9
    const val FLAGS_INDEX = 7
    private const val TEXT_LENGTH_INDEX = 8

    /** Rust's reason codes in order: 1 is Blank … 5 is CropSize. */
    val REASONS = listOf(
        EngineSkillUnknownReason.Blank,
        EngineSkillUnknownReason.LowConfidence,
        EngineSkillUnknownReason.Format,
        EngineSkillUnknownReason.Range,
        EngineSkillUnknownReason.CropSize,
    )

    /** The levels a crop can show, as the Rust reader's `Crop::levels`: a current level may be 0. */
    fun levels(kind: SkillLevelCrop): IntRange = when (kind) {
        SkillLevelCrop.SkillCurrent, SkillLevelCrop.AppendCurrent -> 0..9
        SkillLevelCrop.SkillNext, SkillLevelCrop.AppendNext, SkillLevelCrop.SkillPanel -> 1..10
    }

    private class Malformed(message: String) : Exception(message)

    /** [duration] is the caller's time for the whole call; Rust's own time goes into [EngineSkillLevel.engineTime]. */
    fun decode(reply: IntArray?, kind: SkillLevelCrop, duration: Duration): EngineSkillLevel = try {
        parse(reply, kind, duration)
    } catch (e: Malformed) {
        EngineSkillLevel.unknown(EngineSkillUnknownReason.EngineError, "malformed engine reply: ${e.message}", duration)
    }

    private fun parse(reply: IntArray?, kind: SkillLevelCrop, duration: Duration): EngineSkillLevel {
        if (reply == null) throw Malformed("no reply (JNI failure)")
        if (reply.size < HEADER_LEN) throw Malformed("${reply.size} ints, need at least $HEADER_LEN")
        if (reply[0] != MAGIC) throw Malformed("magic ${reply[0]}")
        val length = reply[TEXT_LENGTH_INDEX]
        if (length < 0 || length > ScoreWire.MAX_TEXT || reply.size != HEADER_LEN + length) {
            throw Malformed("text length $length for ${reply.size} ints")
        }
        val text = buildString {
            for (i in HEADER_LEN until reply.size) {
                val codePoint = reply[i]
                if (codePoint !in 0..0x10FFFF || codePoint in 0xD800..0xDFFF) throw Malformed("code point $codePoint")
                appendCodePoint(codePoint)
            }
        }
        when (reply[1]) {
            ScoreWire.STATUS_READ -> Unit
            ScoreWire.STATUS_ERROR -> return EngineSkillLevel.unknown(EngineSkillUnknownReason.EngineError, text, duration)
            else -> throw Malformed("status ${reply[1]}")
        }
        val level = reply[2]
        val reason = reply[3]
        val field = when {
            reason == ScoreWire.NO_REASON && level in levels(kind) -> EngineSkillField.Level(level)
            level == ScoreWire.NO_VALUE && reason in 1..REASONS.size -> EngineSkillField.Unknown(REASONS[reason - 1])
            else -> throw Malformed("level $level with reason $reason for $kind")
        }
        if (reply[6] < 0) throw Malformed("engine time ${reply[6]}")
        if (reply[FLAGS_INDEX] != 0) throw Malformed("flags ${reply[FLAGS_INDEX]}")
        return EngineSkillLevel(
            field = field,
            text = text,
            confidence = confidence(reply[4]),
            digitConfidence = confidence(reply[5]),
            duration = duration,
            engineTime = reply[6].microseconds,
        )
    }

    /** NaN is "none" in the layout; skill_wire.rs never sends an infinity, so one is treated as none too. */
    private fun confidence(bits: Int): Float? = Float.fromBits(bits).takeIf { it.isFinite() }
}
