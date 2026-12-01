package io.github.fate_grand_automata.sensing

import io.github.fate_grand_automata.scripts.modules.EngineWeekly
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyField
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyUnknownReason
import io.github.fate_grand_automata.scripts.modules.WeeklyCrop
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/**
 * Reads the reply of `RustSensing.readWeekly`, laid out by native/fga-ffi/src/score_engine/weekly_wire.rs (its codes
 * are the `weekly_reason`, `weekly_layout` and `weekly_crop` lines of wire-codes.txt). Anything that does not fit
 * that layout exactly is [EngineWeeklyUnknownReason.EngineError], never an answer: a wrong magic (another reader's
 * reply included) or length, an unknown status or reason code, an AP outside 1..99 or on a text crop, a text answer
 * on an AP crop, a value with a reason, an answer without a finite confidence, a flag bit, text that is not valid
 * code points, or character confidences that are not one finite value per code point (a text answer must carry
 * them). The text is length-prefixed (index 8) and at most [ScoreWire.MAX_TEXT] code points, as every reply; the
 * character confidences follow it, prefixed by their count, n or 0.
 */
object WeeklyWire {
    /** `FWK1`. */
    const val MAGIC = 0x46574B31
    const val HEADER_LEN = 9
    const val FLAGS_INDEX = 7
    private const val TEXT_LENGTH_INDEX = 8

    /** The costs a panel can show, as the Rust reader's `AP_VALUES`. */
    val AP_VALUES = 1..99

    /** Rust's reason codes in order: 1 is Blank … 5 is CropSize. */
    val REASONS = listOf(
        EngineWeeklyUnknownReason.Blank,
        EngineWeeklyUnknownReason.LowConfidence,
        EngineWeeklyUnknownReason.Format,
        EngineWeeklyUnknownReason.Range,
        EngineWeeklyUnknownReason.CropSize,
    )

    private fun WeeklyCrop.isAp() = this == WeeklyCrop.PanelAp || this == WeeklyCrop.VaultAp

    private class Malformed(message: String) : Exception(message)

    /** [duration] is the caller's time for the whole call; Rust's own time goes into [EngineWeekly.engineTime]. */
    fun decode(reply: IntArray?, kind: WeeklyCrop, duration: Duration): EngineWeekly = try {
        parse(reply, kind, duration)
    } catch (e: Malformed) {
        EngineWeekly.unknown(EngineWeeklyUnknownReason.EngineError, "malformed engine reply: ${e.message}", duration)
    }

    private fun parse(reply: IntArray?, kind: WeeklyCrop, duration: Duration): EngineWeekly {
        if (reply == null) throw Malformed("no reply (JNI failure)")
        if (reply.size < HEADER_LEN) throw Malformed("${reply.size} ints, need at least $HEADER_LEN")
        if (reply[0] != MAGIC) throw Malformed("magic ${reply[0]}")
        val length = reply[TEXT_LENGTH_INDEX]
        if (length < 0 || length > ScoreWire.MAX_TEXT || reply.size < HEADER_LEN + length + 1) {
            throw Malformed("text length $length for ${reply.size} ints")
        }
        val countIndex = HEADER_LEN + length
        val count = reply[countIndex]
        if ((count != 0 && count != length) || reply.size != countIndex + 1 + count) {
            throw Malformed("$count character confidences for $length characters in ${reply.size} ints")
        }
        val charConfidences = (countIndex + 1 until reply.size).map {
            confidence(reply[it]) ?: throw Malformed("character confidence bits ${reply[it]}")
        }
        val text = buildString {
            for (i in HEADER_LEN until countIndex) {
                val codePoint = reply[i]
                if (codePoint !in 0..0x10FFFF || codePoint in 0xD800..0xDFFF) throw Malformed("code point $codePoint")
                appendCodePoint(codePoint)
            }
        }
        when (reply[1]) {
            ScoreWire.STATUS_READ -> Unit
            ScoreWire.STATUS_ERROR -> return EngineWeekly.unknown(EngineWeeklyUnknownReason.EngineError, text, duration)
            else -> throw Malformed("status ${reply[1]}")
        }
        val value = reply[2]
        val reason = reply[3]
        val field = when {
            reason == ScoreWire.NO_REASON && kind.isAp() && value in AP_VALUES -> EngineWeeklyField.Ap(value)
            reason == ScoreWire.NO_REASON && !kind.isAp() && value == ScoreWire.NO_VALUE && text.isNotBlank() -> EngineWeeklyField.Text
            value == ScoreWire.NO_VALUE && reason in 1..REASONS.size -> EngineWeeklyField.Unknown(REASONS[reason - 1])
            else -> throw Malformed("value $value with reason $reason for $kind")
        }
        // An AP passed both confidence floors in Rust and a text always carries its text confidence, so an answer
        // never travels without them (a text's weakest character can be absent).
        if (field is EngineWeeklyField.Ap && (confidence(reply[4]) == null || confidence(reply[5]) == null)) {
            throw Malformed("an AP without its confidences")
        }
        if (field == EngineWeeklyField.Text && confidence(reply[4]) == null) throw Malformed("a text without its confidence")
        if (field == EngineWeeklyField.Text && charConfidences.size != length) throw Malformed("a text without its character confidences")
        if (reply[6] < 0) throw Malformed("engine time ${reply[6]}")
        if (reply[FLAGS_INDEX] != 0) throw Malformed("flags ${reply[FLAGS_INDEX]}")
        return EngineWeekly(
            field = field,
            text = text,
            confidence = confidence(reply[4]),
            weakest = confidence(reply[5]),
            duration = duration,
            engineTime = reply[6].microseconds,
            charConfidences = charConfidences,
        )
    }

    /** NaN is "none" in the layout; weekly_wire.rs never sends an infinity, so one is treated as none too. */
    private fun confidence(bits: Int): Float? = Float.fromBits(bits).takeIf { it.isFinite() }
}
