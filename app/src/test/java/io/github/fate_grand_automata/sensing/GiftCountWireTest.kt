package io.github.fate_grand_automata.sensing

import io.github.fate_grand_automata.repoInput
import io.github.fate_grand_automata.scripts.modules.EngineGiftField
import io.github.fate_grand_automata.scripts.modules.EngineGiftUnknownReason
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds

class GiftCountWireTest {
    companion object {
        /** gift_wire.rs `golden_count_reply`: `x5`. */
        val GOLDEN_GIFT_COUNT = intArrayOf(0x46474331, 0, 5, 0, 0x3F400000, 0x3F000000, 1234, 0, 0x3F800000, 2, 120, 53)

        /** gift_wire.rs `golden_unknown_reply`: `x0`, range. */
        val GOLDEN_GIFT_UNKNOWN = intArrayOf(0x46474331, 0, -1, 4, 0x3F400000, 0x3F000000, 7, 0, 0x3F800000, 2, 120, 48)

        /** gift_wire.rs `golden_among_digits_reply`: `x4`, accepted by the among-digits rule. */
        val GOLDEN_GIFT_AMONG_DIGITS = intArrayOf(0x46474331, 0, 4, 0, 0x3F400000, 0x3F000000, 9, 1, 0x3F800000, 2, 120, 52)

        fun reply(count: Int, reason: Int, text: String = "", status: Int = 0, flags: Int = 0): IntArray =
            intArrayOf(GiftCountWire.MAGIC, status, count, reason, Float.NaN.toRawBits(), Float.NaN.toRawBits(), 0, flags,
                Float.NaN.toRawBits(), text.length) + text.map { it.code }.toIntArray()
    }

    private fun isEngineError(reply: IntArray?) =
        assertEquals(EngineGiftField.Unknown(EngineGiftUnknownReason.EngineError), GiftCountWire.decode(reply, 0.milliseconds).field, reply?.toList().toString())

    @Test fun `the golden count reply decodes`() {
        val read = GiftCountWire.decode(GOLDEN_GIFT_COUNT, 2.milliseconds)
        assertEquals(EngineGiftField.Count(5), read.field)
        assertEquals("x5", read.text)
        assertEquals(0.75f, read.confidence)
        assertEquals(0.5f, read.digitConfidence)
        assertEquals(1234.microseconds, read.engineTime)
        assertEquals(2.milliseconds, read.duration)
        assertNull(read.detail)
        assertEquals(1f, read.digitConfidenceAmongDigits)
        assertEquals(false, read.acceptedAmongDigits)
    }

    @Test fun `every count of one to three digits decodes and nothing else does`() {
        for (count in listOf(1, 9, 10, 100, 999)) {
            assertEquals(EngineGiftField.Count(count), GiftCountWire.decode(reply(count, 0, "x$count"), 0.milliseconds).field)
        }
        for (count in listOf(0, 1000, -2, Int.MAX_VALUE)) isEngineError(reply(count, 0, "x$count"))
    }

    @Test fun `the among-digits flag rides only on a count with its confidence`() {
        val read = GiftCountWire.decode(GOLDEN_GIFT_AMONG_DIGITS, 0.milliseconds)
        assertEquals(EngineGiftField.Count(4), read.field)
        assertEquals(true, read.acceptedAmongDigits)
        assertEquals(1f, read.digitConfidenceAmongDigits)
        for (bits in listOf(Float.NaN, Float.POSITIVE_INFINITY).map { it.toRawBits() }) {
            isEngineError(GOLDEN_GIFT_AMONG_DIGITS.copyOf().also { it[8] = bits })
        }
        isEngineError(GOLDEN_GIFT_UNKNOWN.copyOf().also { it[GiftCountWire.FLAGS_INDEX] = GiftCountWire.FLAG_AMONG_DIGITS })
        for (flags in listOf(2, 3, -1, Int.MIN_VALUE)) {
            isEngineError(GOLDEN_GIFT_COUNT.copyOf().also { it[GiftCountWire.FLAGS_INDEX] = flags })
        }
    }

    @Test fun `truncated is a reason of its own and never a count`() {
        val read = GiftCountWire.decode(reply(-1, 6, "x1"), 0.milliseconds)
        assertEquals(EngineGiftField.Unknown(EngineGiftUnknownReason.Truncated), read.field)
        assertEquals(null, read.field.countOrNull)
    }

    @Test fun `the golden unknown reply decodes as range with its text`() {
        val read = GiftCountWire.decode(GOLDEN_GIFT_UNKNOWN, 0.milliseconds)
        assertEquals(EngineGiftField.Unknown(EngineGiftUnknownReason.Range), read.field)
        assertEquals("x0", read.text)
    }

    @Test fun `an error reply is an engine error with its message`() {
        val read = GiftCountWire.decode(reply(-1, 0, "not loaded", status = 1), 0.milliseconds)
        assertEquals(EngineGiftField.Unknown(EngineGiftUnknownReason.EngineError), read.field)
        assertEquals("not loaded", read.detail)
    }

    @Test fun `anything off the layout is an engine error, never a count`() {
        isEngineError(null)
        isEngineError(IntArray(0))
        isEngineError(GOLDEN_GIFT_COUNT.copyOf(9))
        isEngineError(ScoreWireTest.GOLDEN_COMPOUND)
        isEngineError(GOLDEN_GIFT_COUNT.copyOf().also { it[0] = ScoreWire.MAGIC })
        isEngineError(reply(0, 0))
        isEngineError(reply(1000, 0))
        isEngineError(reply(5, 4))
        isEngineError(reply(-1, 0))
        isEngineError(reply(-1, 7))
        isEngineError(reply(-1, 3, status = 2))
        isEngineError(reply(5, 0, flags = 1))
        isEngineError(GOLDEN_GIFT_COUNT.copyOf().also { it[6] = -1 })
        isEngineError(GOLDEN_GIFT_COUNT.copyOf().also { it[9] = 5 })
        isEngineError(GOLDEN_GIFT_COUNT + 0)
        isEngineError(GOLDEN_GIFT_COUNT.copyOf().also { it[10] = 0xD800 })
    }

    @Test fun `every other reader's reply is an engine error for this parser`() {
        val others = listOf(
            ScoreWireTest.GOLDEN_COMPOUND,
            NpLevelWireTest.GOLDEN_NP_LEVEL,
            NpLevelWireTest.GOLDEN_NP_UNKNOWN,
            SkillLevelWireTest.GOLDEN_SKILL_PANEL,
            SkillLevelWireTest.GOLDEN_SKILL_ZERO,
            SkillLevelWireTest.GOLDEN_SKILL_UNKNOWN,
            NpTurnsWireTest.GOLDEN_TURNS,
            NpTurnsWireTest.GOLDEN_TURNS_UNKNOWN,
            NpTurnsWireTest.reply(-1, 5),
            BondWireTest.GOLDEN_BOND_GAIN,
            BondWireTest.GOLDEN_BOND_LEVEL,
            BondWireTest.GOLDEN_BOND_UNKNOWN,
            WeeklyWireTest.GOLDEN_WEEKLY_AP,
            WeeklyWireTest.GOLDEN_WEEKLY_TEXT,
            WeeklyWireTest.GOLDEN_WEEKLY_UNKNOWN,
            // The KR name and spot answers are the same `FWK1` layout under the KR crop kinds.
            WeeklyWireTest.reply(-1, 0, "가가"),
        )
        for (other in others) {
            val read = GiftCountWire.decode(other, 0.milliseconds)
            assertEquals(EngineGiftField.Unknown(EngineGiftUnknownReason.EngineError), read.field, "${other.toList()}")
            assertEquals(true, read.detail?.startsWith("malformed engine reply: magic"), read.detail)
        }
    }

    @Test fun `infinite confidences count as absent`() {
        val read = GiftCountWire.decode(
            GOLDEN_GIFT_COUNT.copyOf().also {
                it[4] = Float.POSITIVE_INFINITY.toRawBits()
                it[5] = Float.NEGATIVE_INFINITY.toRawBits()
            },
            0.milliseconds,
        )
        assertNull(read.confidence)
        assertNull(read.digitConfidence)
    }

    /** native/fga-ffi/src/score_engine/wire-codes.txt (kinds gift_reason, gift_layout and gift_flag), which gift_wire.rs's test reads too. */
    @Test fun `codes match the table shared with gift_wire_rs`() {
        val table = repoInput("fga.scoreWireCodes").readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.trim().split(' ', limit = 3) }
        fun camel(name: String) = name.split('_').joinToString("") { part -> part.replaceFirstChar { it.uppercase() } }
        val reasons = table.filter { it[0] == "gift_reason" }
        assertEquals(GiftCountWire.REASONS.size, reasons.size)
        val readerReasons = EngineGiftUnknownReason.entries.toSet() - setOf(EngineGiftUnknownReason.EngineError, EngineGiftUnknownReason.Unavailable)
        assertEquals(readerReasons, GiftCountWire.REASONS.toSet())
        for ((_, name, code) in reasons) {
            val reason = EngineGiftUnknownReason.valueOf(camel(name))
            assertEquals(reason, GiftCountWire.REASONS[code.toInt() - 1], name)
            assertEquals(EngineGiftField.Unknown(reason), GiftCountWire.decode(reply(-1, code.toInt()), 0.milliseconds).field, name)
        }
        fun number(text: String) = if (text.startsWith("0x")) text.removePrefix("0x").toLong(16).toInt() else text.toInt()
        val layout = table.filter { it[0] == "gift_layout" }.associate { it[1] to number(it[2]) }
        assertEquals(
            mapOf("magic" to GiftCountWire.MAGIC, "header_len" to GiftCountWire.HEADER_LEN, "flags_index" to GiftCountWire.FLAGS_INDEX),
            layout,
        )
        val flags = table.filter { it[0] == "gift_flag" }.associate { it[1] to number(it[2]) }
        assertEquals(mapOf("among_digits" to GiftCountWire.FLAG_AMONG_DIGITS), flags)
        assertEquals(GiftCountWire.MAGIC, GOLDEN_GIFT_COUNT[0])
    }
}
