package io.github.fate_grand_automata.sensing

import io.github.fate_grand_automata.scripts.modules.EngineCandidate
import io.github.fate_grand_automata.scripts.modules.EngineWeekly
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyField
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyUnknownReason
import io.github.fate_grand_automata.scripts.modules.QuestPanelMatch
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
 * character confidences follow it, prefixed by their count, n or 0; then the characters' candidates (issue #803),
 * prefixed by their count, n or 0, [CANDIDATES] pairs of a code point ([EngineCandidate.BLANK],
 * [EngineCandidate.OTHER] or a character) and a probability per character. A text answer must carry them, each list
 * led by its character with that character's confidence, every probability finite, 0..1 and most probable first, the
 * three together not above 1 beyond [QuestPanelMatch.ENGINE_CANDIDATE_SUM_TOLERANCE]; any
 * other reply must carry none.
 */
object WeeklyWire {
    /** `FWK1`. */
    const val MAGIC = 0x46574B31
    const val HEADER_LEN = 9
    const val FLAGS_INDEX = 7
    private const val TEXT_LENGTH_INDEX = 8

    /** Candidates per character (Rust `CANDIDATES`). */
    const val CANDIDATES = EngineCandidate.PER_CHARACTER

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
        val candidatesIndex = countIndex + 1 + count
        if ((count != 0 && count != length) || reply.size < candidatesIndex + 1) {
            throw Malformed("$count character confidences for $length characters in ${reply.size} ints")
        }
        val charConfidences = (countIndex + 1 until candidatesIndex).map {
            confidence(reply[it]) ?: throw Malformed("character confidence bits ${reply[it]}")
        }
        val candidateCount = reply[candidatesIndex]
        if ((candidateCount != 0 && (candidateCount != length || count != length)) ||
            reply.size != candidatesIndex + 1 + candidateCount * CANDIDATES * 2
        ) {
            throw Malformed(
                "$candidateCount candidate lists for $length characters and $count confidences in ${reply.size} ints",
            )
        }
        val charCandidates = (0 until candidateCount).map { c ->
            (0 until CANDIDATES).map { k ->
                val at = candidatesIndex + 1 + (c * CANDIDATES + k) * 2
                val codePoint = reply[at]
                if (codePoint != EngineCandidate.BLANK && codePoint != EngineCandidate.OTHER &&
                    (codePoint !in 0..0x10FFFF || codePoint in 0xD800..0xDFFF)
                ) {
                    throw Malformed(
                        "candidate code point $codePoint",
                    )
                }
                val probability = Float.fromBits(reply[at + 1])
                if (!probability.isFinite() || probability !in 0f..1f) {
                    throw Malformed(
                        "candidate probability bits ${reply[at + 1]}",
                    )
                }
                EngineCandidate(codePoint, probability)
            }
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

            ScoreWire.STATUS_ERROR -> {
                // Rust sends an error with neither confidences nor candidates; anything else is not its layout.
                if (charConfidences.isNotEmpty() || charCandidates.isNotEmpty()) {
                    throw Malformed(
                        "an error reply with character data",
                    )
                }
                return EngineWeekly.unknown(EngineWeeklyUnknownReason.EngineError, text, duration)
            }

            else -> throw Malformed("status ${reply[1]}")
        }
        val value = reply[2]
        val reason = reply[3]
        val field = when {
            reason == ScoreWire.NO_REASON && kind.isAp() && value in AP_VALUES -> EngineWeeklyField.Ap(value)

            reason == ScoreWire.NO_REASON && !kind.isAp() && value == ScoreWire.NO_VALUE && text.isNotBlank() ->
                EngineWeeklyField.Text

            value == ScoreWire.NO_VALUE && reason in 1..REASONS.size -> EngineWeeklyField.Unknown(REASONS[reason - 1])

            else -> throw Malformed("value $value with reason $reason for $kind")
        }
        // An AP passed both confidence floors in Rust and a text always carries its text confidence, so an answer
        // never travels without them (a text's weakest character can be absent).
        if (field is EngineWeeklyField.Ap && (confidence(reply[4]) == null || confidence(reply[5]) == null)) {
            throw Malformed("an AP without its confidences")
        }
        if (field == EngineWeeklyField.Text && confidence(reply[4]) == null) {
            throw Malformed(
                "a text without its confidence",
            )
        }
        if (field == EngineWeeklyField.Text && charConfidences.size != length) {
            throw Malformed(
                "a text without its character confidences",
            )
        }
        if (field == EngineWeeklyField.Text && charCandidates.size != length) {
            throw Malformed(
                "a text without its character candidates",
            )
        }
        if (field != EngineWeeklyField.Text && charCandidates.isNotEmpty()) {
            throw Malformed(
                "candidates without a text answer",
            )
        }
        val codePoints = text.codePoints().toArray()
        for ((i, list) in charCandidates.withIndex()) {
            if (list.zipWithNext().any { (a, b) -> a.probability < b.probability }) {
                throw Malformed(
                    "candidates of character $i out of order",
                )
            }
            if (list.sumOf { it.probability.toDouble() } > 1.0 + QuestPanelMatch.ENGINE_CANDIDATE_SUM_TOLERANCE) {
                throw Malformed("candidates of character $i sum above 1")
            }
            if (list[0].codePoint != codePoints[i] || list[0].probability.toBits() != charConfidences[i].toBits()) {
                throw Malformed("candidates of character $i not led by that character and its confidence")
            }
        }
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
            charCandidates = charCandidates,
        )
    }

    /** NaN is "none" in the layout; weekly_wire.rs never sends an infinity, so one is treated as none too. */
    private fun confidence(bits: Int): Float? = Float.fromBits(bits).takeIf { it.isFinite() }
}
