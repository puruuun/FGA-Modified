package io.github.fate_grand_automata.sensing

import io.github.fate_grand_automata.repoInput
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpField
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpUnknownReason
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds

class NpLevelWireTest {
    companion object {
        /** np_wire.rs `golden_level_reply`. */
        val GOLDEN_NP_LEVEL = intArrayOf(0x464E4C31, 0, 5, 0, 0x3F400000, 0x3F000000, 1234, 0, 0x3F800000, 4, 76, 118, 46, 53)

        /** np_wire.rs `golden_unknown_reply`. */
        val GOLDEN_NP_UNKNOWN = intArrayOf(0x464E4C31, 0, -1, 4, 0x3F400000, 0x3F000000, 7, 0, 0x3F800000, 4, 76, 86, 46, 54)

        /** np_wire.rs `golden_among_digits_reply`: `Lv.4`, accepted by the among-digits rule. */
        val GOLDEN_NP_AMONG_DIGITS = intArrayOf(0x464E4C31, 0, 4, 0, 0x3F400000, 0x3F000000, 9, 1, 0x3F800000, 4, 76, 118, 46, 52)

        fun reply(level: Int, reason: Int, text: String = "", status: Int = 0, flags: Int = 0): IntArray =
            intArrayOf(NpLevelWire.MAGIC, status, level, reason, Float.NaN.toRawBits(), Float.NaN.toRawBits(), 0, flags,
                Float.NaN.toRawBits(), text.length) + text.map { it.code }.toIntArray()
    }

    private fun isEngineError(reply: IntArray?) =
        assertEquals(EngineNpField.Unknown(EngineNpUnknownReason.EngineError), NpLevelWire.decode(reply, 0.milliseconds).field, reply?.toList().toString())

    @Test fun `the golden level reply decodes`() {
        val read = NpLevelWire.decode(GOLDEN_NP_LEVEL, 2.milliseconds)
        assertEquals(EngineNpField.Level(5), read.field)
        assertEquals("Lv.5", read.text)
        assertEquals(0.75f, read.confidence)
        assertEquals(0.5f, read.digitConfidence)
        assertEquals(1234.microseconds, read.engineTime)
        assertEquals(2.milliseconds, read.duration)
        assertNull(read.detail)
        assertEquals(1f, read.digitConfidenceAmongDigits)
        assertEquals(false, read.acceptedAmongDigits)
    }

    @Test fun `the among-digits flag rides only on a level with its confidence`() {
        val read = NpLevelWire.decode(GOLDEN_NP_AMONG_DIGITS, 0.milliseconds)
        assertEquals(EngineNpField.Level(4), read.field)
        assertEquals(true, read.acceptedAmongDigits)
        assertEquals(1f, read.digitConfidenceAmongDigits)
        for (bits in listOf(Float.NaN, Float.POSITIVE_INFINITY).map { it.toRawBits() }) {
            isEngineError(GOLDEN_NP_AMONG_DIGITS.copyOf().also { it[8] = bits })
        }
        isEngineError(GOLDEN_NP_UNKNOWN.copyOf().also { it[NpLevelWire.FLAGS_INDEX] = NpLevelWire.FLAG_AMONG_DIGITS })
        for (flags in listOf(2, 3, -1, Int.MIN_VALUE)) {
            isEngineError(GOLDEN_NP_LEVEL.copyOf().also { it[NpLevelWire.FLAGS_INDEX] = flags })
        }
    }

    @Test fun `the golden unknown reply decodes as range with its text`() {
        val read = NpLevelWire.decode(GOLDEN_NP_UNKNOWN, 0.milliseconds)
        assertEquals(EngineNpField.Unknown(EngineNpUnknownReason.Range), read.field)
        assertEquals("LV.6", read.text)
    }

    @Test fun `an error reply is an engine error with its message`() {
        val read = NpLevelWire.decode(reply(-1, 0, "not loaded", status = 1), 0.milliseconds)
        assertEquals(EngineNpField.Unknown(EngineNpUnknownReason.EngineError), read.field)
        assertEquals("not loaded", read.detail)
    }

    @Test fun `anything off the layout is an engine error, never a level`() {
        isEngineError(null)
        isEngineError(IntArray(0))
        isEngineError(GOLDEN_NP_LEVEL.copyOf(9))
        // A score reply is not an NP level reply.
        isEngineError(ScoreWireTest.GOLDEN_COMPOUND)
        isEngineError(GOLDEN_NP_LEVEL.copyOf().also { it[0] = ScoreWire.MAGIC })
        isEngineError(reply(0, 0))
        isEngineError(reply(6, 0))
        isEngineError(reply(5, 4))
        isEngineError(reply(-1, 0))
        isEngineError(reply(-1, 6))
        isEngineError(reply(-1, 3, status = 2))
        // The among-digits flag without the confidence it is sent with.
        isEngineError(reply(5, 0, flags = 1))
        isEngineError(GOLDEN_NP_LEVEL.copyOf().also { it[6] = -1 })
        isEngineError(GOLDEN_NP_LEVEL.copyOf().also { it[9] = 5 })
        isEngineError(GOLDEN_NP_LEVEL + 0)
        isEngineError(GOLDEN_NP_LEVEL.copyOf().also { it[10] = 0xD800 })
    }

    @Test fun `a skill level reply is an engine error for the NP level parser`() {
        for (reply in listOf(SkillLevelWireTest.GOLDEN_SKILL_PANEL, SkillLevelWireTest.GOLDEN_SKILL_ZERO, SkillLevelWireTest.GOLDEN_SKILL_UNKNOWN)) {
            val read = NpLevelWire.decode(reply, 0.milliseconds)
            assertEquals(EngineNpField.Unknown(EngineNpUnknownReason.EngineError), read.field, "${reply.toList()}")
            assertEquals(true, read.detail?.startsWith("malformed engine reply: magic"), read.detail)
        }
    }

    @Test fun `an NP change turns reply is an engine error for the NP level parser`() {
        // A crop-size unknown has no text: 9 ints, shorter than this header, and still named by its magic.
        for (reply in listOf(NpTurnsWireTest.GOLDEN_TURNS, NpTurnsWireTest.GOLDEN_TURNS_UNKNOWN, NpTurnsWireTest.reply(-1, 5))) {
            val read = NpLevelWire.decode(reply, 0.milliseconds)
            assertEquals(EngineNpField.Unknown(EngineNpUnknownReason.EngineError), read.field, "${reply.toList()}")
            assertEquals(true, read.detail?.startsWith("malformed engine reply: magic"), read.detail)
        }
    }

    @Test fun `a bond reply is an engine error for the NP level parser`() {
        for (reply in listOf(BondWireTest.GOLDEN_BOND_GAIN, BondWireTest.GOLDEN_BOND_LEVEL, BondWireTest.GOLDEN_BOND_UNKNOWN)) {
            val read = NpLevelWire.decode(reply, 0.milliseconds)
            assertEquals(EngineNpField.Unknown(EngineNpUnknownReason.EngineError), read.field, "${reply.toList()}")
            assertEquals(true, read.detail?.startsWith("malformed engine reply: magic"), read.detail)
        }
    }

    @Test fun `a weekly route reply is an engine error for the NP level parser`() {
        for (reply in listOf(WeeklyWireTest.GOLDEN_WEEKLY_AP, WeeklyWireTest.GOLDEN_WEEKLY_TEXT, WeeklyWireTest.GOLDEN_WEEKLY_UNKNOWN)) {
            val read = NpLevelWire.decode(reply, 0.milliseconds)
            assertEquals(EngineNpField.Unknown(EngineNpUnknownReason.EngineError), read.field, "${reply.toList()}")
            assertEquals(true, read.detail?.startsWith("malformed engine reply: magic"), read.detail)
        }
    }

    @Test fun `infinite confidences count as absent`() {
        val read = NpLevelWire.decode(
            GOLDEN_NP_LEVEL.copyOf().also {
                it[4] = Float.POSITIVE_INFINITY.toRawBits()
                it[5] = Float.NEGATIVE_INFINITY.toRawBits()
            },
            0.milliseconds,
        )
        assertNull(read.confidence)
        assertNull(read.digitConfidence)
    }

    /** native/fga-ffi/src/score_engine/wire-codes.txt (kinds np_reason, np_layout and np_flag), which np_wire.rs's test reads too. */
    @Test fun `codes match the table shared with np_wire_rs`() {
        val table = repoInput("fga.scoreWireCodes").readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.trim().split(' ', limit = 3) }
        fun camel(name: String) = name.split('_').joinToString("") { part -> part.replaceFirstChar { it.uppercase() } }
        val reasons = table.filter { it[0] == "np_reason" }
        assertEquals(NpLevelWire.REASONS.size, reasons.size)
        val readerReasons = EngineNpUnknownReason.entries.toSet() - setOf(EngineNpUnknownReason.EngineError, EngineNpUnknownReason.Unavailable)
        assertEquals(readerReasons, NpLevelWire.REASONS.toSet())
        for ((_, name, code) in reasons) {
            val reason = EngineNpUnknownReason.valueOf(camel(name))
            assertEquals(reason, NpLevelWire.REASONS[code.toInt() - 1], name)
            assertEquals(EngineNpField.Unknown(reason), NpLevelWire.decode(reply(-1, code.toInt()), 0.milliseconds).field, name)
        }
        fun number(text: String) = if (text.startsWith("0x")) text.removePrefix("0x").toLong(16).toInt() else text.toInt()
        val layout = table.filter { it[0] == "np_layout" }.associate { it[1] to number(it[2]) }
        assertEquals(
            mapOf("magic" to NpLevelWire.MAGIC, "header_len" to NpLevelWire.HEADER_LEN, "flags_index" to NpLevelWire.FLAGS_INDEX),
            layout,
        )
        val flags = table.filter { it[0] == "np_flag" }.associate { it[1] to number(it[2]) }
        assertEquals(mapOf("among_digits" to NpLevelWire.FLAG_AMONG_DIGITS), flags)
        assertEquals(NpLevelWire.MAGIC, GOLDEN_NP_LEVEL[0])
    }

    @Test fun `a gift box count reply is an engine error for the NP level parser`() {
        for (reply in listOf(GiftCountWireTest.GOLDEN_GIFT_COUNT, GiftCountWireTest.GOLDEN_GIFT_AMONG_DIGITS, GiftCountWireTest.GOLDEN_GIFT_UNKNOWN)) {
            val read = NpLevelWire.decode(reply, 0.milliseconds)
            assertEquals(EngineNpField.Unknown(EngineNpUnknownReason.EngineError), read.field, "${reply.toList()}")
            assertEquals(true, read.detail?.startsWith("malformed engine reply: magic"), read.detail)
        }
    }
}
