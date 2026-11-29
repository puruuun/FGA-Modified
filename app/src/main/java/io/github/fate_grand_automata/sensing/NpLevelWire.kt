package io.github.fate_grand_automata.sensing

import io.github.fate_grand_automata.scripts.supportSelection.EngineNpField
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpLevel
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpUnknownReason
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/**
 * Reads the reply of `RustSensing.readNpLevel`, laid out by native/fga-ffi/src/score_engine/np_wire.rs
 * (the table there; its codes are the `np_reason` and `np_layout` lines of wire-codes.txt). Anything
 * that does not fit that layout exactly is [EngineNpUnknownReason.EngineError], never a level: a
 * wrong magic (a score reply included) or length, an unknown status or reason code, a level outside
 * 1..5, a level with a reason, an unknown level without one, a flag bit, or text that is not valid
 * code points.
 */
object NpLevelWire {
    /** `FNL1`. */
    const val MAGIC = 0x464E4C31
    const val HEADER_LEN = 9
    const val FLAGS_INDEX = 7
    private const val TEXT_LENGTH_INDEX = 8
    const val MAX_LEVEL = 5

    /** Rust's reason codes in order: 1 is Blank … 5 is CropSize. */
    val REASONS = listOf(
        EngineNpUnknownReason.Blank,
        EngineNpUnknownReason.LowConfidence,
        EngineNpUnknownReason.Format,
        EngineNpUnknownReason.Range,
        EngineNpUnknownReason.CropSize,
    )

    private class Malformed(message: String) : Exception(message)

    /** [duration] is the caller's time for the whole call; Rust's own time goes into [EngineNpLevel.engineTime]. */
    fun decode(reply: IntArray?, duration: Duration): EngineNpLevel = try {
        parse(reply, duration)
    } catch (e: Malformed) {
        EngineNpLevel.unknown(EngineNpUnknownReason.EngineError, "malformed engine reply: ${e.message}", duration)
    }

    private fun parse(reply: IntArray?, duration: Duration): EngineNpLevel {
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
            ScoreWire.STATUS_ERROR -> return EngineNpLevel.unknown(EngineNpUnknownReason.EngineError, text, duration)
            else -> throw Malformed("status ${reply[1]}")
        }
        val level = reply[2]
        val reason = reply[3]
        val field = when {
            reason == ScoreWire.NO_REASON && level in 1..MAX_LEVEL -> EngineNpField.Level(level)
            level == ScoreWire.NO_VALUE && reason in 1..REASONS.size -> EngineNpField.Unknown(REASONS[reason - 1])
            else -> throw Malformed("level $level with reason $reason")
        }
        if (reply[6] < 0) throw Malformed("engine time ${reply[6]}")
        if (reply[FLAGS_INDEX] != 0) throw Malformed("flags ${reply[FLAGS_INDEX]}")
        return EngineNpLevel(
            field = field,
            text = text,
            confidence = confidence(reply[4]),
            digitConfidence = confidence(reply[5]),
            duration = duration,
            engineTime = reply[6].microseconds,
        )
    }

    /** NaN is "none" in the layout; np_wire.rs never sends an infinity, so one is treated as none too. */
    private fun confidence(bits: Int): Float? = Float.fromBits(bits).takeIf { it.isFinite() }
}
