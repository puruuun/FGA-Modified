package io.github.fate_grand_automata.sensing

import io.github.fate_grand_automata.scripts.modules.EngineNpTurns
import io.github.fate_grand_automata.scripts.modules.EngineTurnsField
import io.github.fate_grand_automata.scripts.modules.EngineTurnsUnknownReason
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/**
 * Reads the reply of `RustSensing.readNpTurns`, laid out by native/fga-ffi/src/score_engine/turns_wire.rs
 * (its codes are the `turns_reason` and `turns_layout` lines of wire-codes.txt). Anything that does not fit
 * that layout exactly is [EngineTurnsUnknownReason.EngineError], never a number: a wrong magic (a score, NP
 * level or skill level reply included) or length, an unknown status or reason code, turns outside 1..9,
 * turns with a reason, an unknown without one, a flag bit, or text that is not valid code points.
 */
object NpTurnsWire {
    /** `FNT1`. */
    const val MAGIC = 0x464E5431
    const val HEADER_LEN = 9
    const val FLAGS_INDEX = 7
    private const val TEXT_LENGTH_INDEX = 8

    /** The turns a banner can show, as the Rust reader's `TURNS`. */
    val TURNS = 1..9

    /** Rust's reason codes in order: 1 is Blank … 5 is CropSize. */
    val REASONS = listOf(
        EngineTurnsUnknownReason.Blank,
        EngineTurnsUnknownReason.LowConfidence,
        EngineTurnsUnknownReason.Format,
        EngineTurnsUnknownReason.Range,
        EngineTurnsUnknownReason.CropSize,
    )

    private class Malformed(message: String) : Exception(message)

    /** [duration] is the caller's time for the whole call; Rust's own time goes into [EngineNpTurns.engineTime]. */
    fun decode(reply: IntArray?, duration: Duration): EngineNpTurns = try {
        parse(reply, duration)
    } catch (e: Malformed) {
        EngineNpTurns.unknown(EngineTurnsUnknownReason.EngineError, "malformed engine reply: ${e.message}", duration)
    }

    private fun parse(reply: IntArray?, duration: Duration): EngineNpTurns {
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
            ScoreWire.STATUS_ERROR -> return EngineNpTurns.unknown(EngineTurnsUnknownReason.EngineError, text, duration)
            else -> throw Malformed("status ${reply[1]}")
        }
        val turns = reply[2]
        val reason = reply[3]
        val field = when {
            reason == ScoreWire.NO_REASON && turns in TURNS -> EngineTurnsField.Turns(turns)
            turns == ScoreWire.NO_VALUE && reason in 1..REASONS.size -> EngineTurnsField.Unknown(REASONS[reason - 1])
            else -> throw Malformed("turns $turns with reason $reason")
        }
        if (reply[6] < 0) throw Malformed("engine time ${reply[6]}")
        if (reply[FLAGS_INDEX] != 0) throw Malformed("flags ${reply[FLAGS_INDEX]}")
        return EngineNpTurns(
            field = field,
            text = text,
            confidence = confidence(reply[4]),
            digitConfidence = confidence(reply[5]),
            duration = duration,
            engineTime = reply[6].microseconds,
        )
    }

    /** NaN is "none" in the layout; turns_wire.rs never sends an infinity, so one is treated as none too. */
    private fun confidence(bits: Int): Float? = Float.fromBits(bits).takeIf { it.isFinite() }
}
