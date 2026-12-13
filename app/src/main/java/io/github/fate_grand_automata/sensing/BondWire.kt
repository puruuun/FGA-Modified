package io.github.fate_grand_automata.sensing

import io.github.fate_grand_automata.scripts.modules.BondCrop
import io.github.fate_grand_automata.scripts.modules.EngineBond
import io.github.fate_grand_automata.scripts.modules.EngineBondField
import io.github.fate_grand_automata.scripts.modules.EngineBondUnknownReason
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/**
 * Reads the reply of `RustSensing.readBond`, laid out by native/fga-ffi/src/score_engine/bond_wire.rs (its codes
 * are the `bond_reason`, `bond_layout`, `bond_flag` and `bond_crop` lines of wire-codes.txt). Anything that does not
 * fit that layout exactly is [EngineBondUnknownReason.EngineError], never a value: a wrong magic (another reader's
 * reply included) or length, an unknown status or reason code, a value that does not fit the crop kind (a gain side
 * below 0, a level outside 2..99, a bonus on a level), a value with a reason or without a finite confidence,
 * an unknown without a reason, a flag bit other than [FLAG_AMONG_DIGITS], that flag on an unknown or without its
 * confidence, or text that is not valid code points.
 */
object BondWire {
    /** `FBD1`. */
    const val MAGIC = 0x46424431
    const val HEADER_LEN = 11
    const val FLAGS_INDEX = 8

    /** bond_wire.rs `FLAG_AMONG_DIGITS`: the engine accepted the value by the among-digits rule after its digit floor refused it. */
    const val FLAG_AMONG_DIGITS = 1
    private const val AMONG_DIGITS_INDEX = 9
    private const val TEXT_LENGTH_INDEX = 10

    /** The levels the engine answers, as the Rust reader's `LEVELS` (a `1` is unknown: a 10 to 19 cut on the right reads as one). */
    val LEVELS = 2..99

    /** Rust's reason codes in order: 1 is Blank … 6 is Truncated. */
    val REASONS = listOf(
        EngineBondUnknownReason.Blank,
        EngineBondUnknownReason.LowConfidence,
        EngineBondUnknownReason.Format,
        EngineBondUnknownReason.Range,
        EngineBondUnknownReason.CropSize,
        EngineBondUnknownReason.Truncated,
    )

    private class Malformed(message: String) : Exception(message)

    /** [duration] is the caller's time for the whole call; Rust's own time goes into [EngineBond.engineTime]. */
    fun decode(reply: IntArray?, kind: BondCrop, duration: Duration): EngineBond = try {
        parse(reply, kind, duration)
    } catch (e: Malformed) {
        EngineBond.unknown(EngineBondUnknownReason.EngineError, "malformed engine reply: ${e.message}", duration)
    }

    private fun parse(reply: IntArray?, kind: BondCrop, duration: Duration): EngineBond {
        if (reply == null) throw Malformed("no reply (JNI failure)")
        // The magic first: another reader's reply can be shorter than this header and must be named as such.
        if (reply.isEmpty()) throw Malformed("0 ints, need at least $HEADER_LEN")
        if (reply[0] != MAGIC) throw Malformed("magic ${reply[0]}")
        if (reply.size < HEADER_LEN) throw Malformed("${reply.size} ints, need at least $HEADER_LEN")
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
            ScoreWire.STATUS_ERROR -> return EngineBond.unknown(EngineBondUnknownReason.EngineError, text, duration)
            else -> throw Malformed("status ${reply[1]}")
        }
        val first = reply[2]
        val second = reply[3]
        val reason = reply[4]
        val field = when {
            reason == ScoreWire.NO_REASON && kind == BondCrop.Gain && first >= 0 && second >= 0 ->
                EngineBondField.Gain(first, second)

            reason == ScoreWire.NO_REASON &&
                kind == BondCrop.Level &&
                first in LEVELS &&
                second == ScoreWire.NO_VALUE ->
                EngineBondField.Level(first)

            first == ScoreWire.NO_VALUE && second == ScoreWire.NO_VALUE && reason in 1..REASONS.size ->
                EngineBondField.Unknown(REASONS[reason - 1])

            else -> throw Malformed("values $first, $second with reason $reason for $kind")
        }
        // A value passed both confidence floors in Rust, so it always travels with both confidences.
        if (field !is EngineBondField.Unknown && (confidence(reply[5]) == null || confidence(reply[6]) == null)) {
            throw Malformed("a value without its confidences")
        }
        if (reply[7] < 0) throw Malformed("engine time ${reply[7]}")
        val flags = reply[FLAGS_INDEX]
        if (flags and FLAG_AMONG_DIGITS.inv() != 0) throw Malformed("flags $flags")
        val amongDigits = flags and FLAG_AMONG_DIGITS != 0
        // Rust sets the flag only on a value it accepted by the rule, and that value always has its confidence.
        if (amongDigits && (field is EngineBondField.Unknown || confidence(reply[AMONG_DIGITS_INDEX]) == null)) {
            throw Malformed("the among-digits flag on $field without its confidence")
        }
        return EngineBond(
            field = field,
            text = text,
            confidence = confidence(reply[5]),
            digitConfidence = confidence(reply[6]),
            duration = duration,
            engineTime = reply[7].microseconds,
            digitConfidenceAmongDigits = confidence(reply[AMONG_DIGITS_INDEX]),
            acceptedAmongDigits = amongDigits,
        )
    }

    /** NaN is "none" in the layout; bond_wire.rs never sends an infinity, so one is treated as none too. */
    private fun confidence(bits: Int): Float? = Float.fromBits(bits).takeIf { it.isFinite() }
}
