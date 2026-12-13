package io.github.fate_grand_automata.sensing

import io.github.fate_grand_automata.scripts.modules.EngineTurnsField
import io.github.fate_grand_automata.scripts.modules.EngineTurnsUnknownReason
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds

class NpTurnsWireTest {
    companion object {
        val GOLDEN_TURNS = intArrayOf(0x464E5431, 0, 3, 0, 0x3F400000, 0x3F000000, 1234, 0, 1, 51)

        val GOLDEN_TURNS_UNKNOWN = intArrayOf(0x464E5431, 0, -1, 3, 0x3F400000, 0x3F000000, 7, 0, 2, 49, 50)

        fun reply(turns: Int, reason: Int, text: String = "", status: Int = 0, flags: Int = 0): IntArray =
            intArrayOf(
                NpTurnsWire.MAGIC,
                status,
                turns,
                reason,
                Float.NaN.toRawBits(),
                Float.NaN.toRawBits(),
                0,
                flags,
                text.length
            ) +
                text.map { it.code }.toIntArray()
    }

    private fun isEngineError(reply: IntArray?) = assertEquals(
        EngineTurnsField.Unknown(EngineTurnsUnknownReason.EngineError),
        NpTurnsWire.decode(reply, 0.milliseconds).field,
        "${reply?.toList()}",
    )

    @Test fun `the golden replies decode`() {
        val read = NpTurnsWire.decode(GOLDEN_TURNS, 5.milliseconds)
        assertEquals(EngineTurnsField.Turns(3), read.field)
        assertEquals("3", read.text)
        assertEquals(0.75f, read.confidence)
        assertEquals(0.5f, read.digitConfidence)
        assertEquals(1234.microseconds, read.engineTime)
        assertEquals(5.milliseconds, read.duration)
        val unknown = NpTurnsWire.decode(GOLDEN_TURNS_UNKNOWN, 0.milliseconds)
        assertEquals(EngineTurnsField.Unknown(EngineTurnsUnknownReason.Format), unknown.field)
        assertEquals("12", unknown.text)
    }

    @Test fun `every turn from one to nine is a value`() {
        for (turns in 1..9) assertEquals(
            EngineTurnsField.Turns(turns),
            NpTurnsWire.decode(reply(turns, 0), 0.milliseconds).field
        )
    }

    @Test fun `an error reply is an engine error with its message`() {
        val read = NpTurnsWire.decode(reply(-1, 0, "not loaded", status = 1), 0.milliseconds)
        assertEquals(EngineTurnsField.Unknown(EngineTurnsUnknownReason.EngineError), read.field)
        assertEquals("not loaded", read.detail)
    }

    @Test fun `anything off the layout is an engine error, never a number`() {
        isEngineError(null)
        isEngineError(IntArray(0))
        isEngineError(GOLDEN_TURNS.copyOf(8))
        isEngineError(GOLDEN_TURNS.copyOf().also { it[0] = SkillLevelWire.MAGIC })
        isEngineError(reply(0, 0))
        isEngineError(reply(10, 0))
        isEngineError(reply(3, 4))
        isEngineError(reply(-1, 0))
        isEngineError(reply(-1, 6))
        isEngineError(reply(-1, 3, status = 2))
        isEngineError(reply(3, 0, flags = 1))
        isEngineError(GOLDEN_TURNS.copyOf().also { it[6] = -1 })
        isEngineError(GOLDEN_TURNS.copyOf().also { it[8] = 5 })
        isEngineError(GOLDEN_TURNS + 0)
        isEngineError(GOLDEN_TURNS.copyOf().also { it[9] = 0xD800 })
    }

    @Test fun `the other readers' replies are engine errors for this parser`() {
        for (other in listOf(
            ScoreWireTest.GOLDEN_COMPOUND,
            NpLevelWireTest.GOLDEN_NP_LEVEL,
            SkillLevelWireTest.GOLDEN_SKILL_PANEL,
            SkillLevelWireTest.GOLDEN_SKILL_ZERO,
        )) {
            val read = NpTurnsWire.decode(other, 0.milliseconds)
            assertEquals(
                EngineTurnsField.Unknown(EngineTurnsUnknownReason.EngineError),
                read.field,
                "${other.toList()}"
            )
            assertTrue(read.detail!!.startsWith("malformed engine reply: magic"), read.detail)
        }
    }

    @Test fun `a bond reply is an engine error for this parser`() {
        for (reply in listOf(
            BondWireTest.GOLDEN_BOND_GAIN,
            BondWireTest.GOLDEN_BOND_LEVEL,
            BondWireTest.GOLDEN_BOND_UNKNOWN
        )) {
            val read = NpTurnsWire.decode(reply, 0.milliseconds)
            assertEquals(
                EngineTurnsField.Unknown(EngineTurnsUnknownReason.EngineError),
                read.field,
                "${reply.toList()}"
            )
            assertTrue(read.detail!!.startsWith("malformed engine reply: magic"), read.detail)
        }
    }

    @Test fun `a weekly route reply is an engine error for this parser`() {
        for (reply in listOf(
            WeeklyWireTest.GOLDEN_WEEKLY_AP,
            WeeklyWireTest.GOLDEN_WEEKLY_TEXT,
            WeeklyWireTest.GOLDEN_WEEKLY_UNKNOWN
        )) {
            val read = NpTurnsWire.decode(reply, 0.milliseconds)
            assertEquals(
                EngineTurnsField.Unknown(EngineTurnsUnknownReason.EngineError),
                read.field,
                "${reply.toList()}"
            )
            assertTrue(read.detail!!.startsWith("malformed engine reply: magic"), read.detail)
        }
    }

    @Test fun `infinite confidences count as absent`() {
        val reply = GOLDEN_TURNS.copyOf().also {
            it[4] = Float.POSITIVE_INFINITY.toRawBits()
            it[5] = Float.NEGATIVE_INFINITY.toRawBits()
        }
        val read = NpTurnsWire.decode(reply, 0.milliseconds)
        assertEquals(EngineTurnsField.Turns(3), read.field)
        assertNull(read.confidence)
        assertNull(read.digitConfidence)
    }

    // native/fga-ffi/src/score_engine/wire-codes.txt
    @Test fun `codes match the table shared with turns_wire_rs`() {
        val table = File(System.getProperty("fga.scoreWireCodes")!!).readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.trim().split(' ', limit = 3) }
        fun camel(name: String) = name.split('_').joinToString("") { part -> part.replaceFirstChar { it.uppercase() } }
        val reasons = table.filter { it[0] == "turns_reason" }
        assertEquals(NpTurnsWire.REASONS.size, reasons.size)
        val readerReasons = EngineTurnsUnknownReason.entries.toSet() -
            setOf(EngineTurnsUnknownReason.EngineError, EngineTurnsUnknownReason.Unavailable)
        assertEquals(readerReasons, NpTurnsWire.REASONS.toSet())
        for ((_, name, code) in reasons) {
            val reason = EngineTurnsUnknownReason.valueOf(camel(name))
            assertEquals(reason, NpTurnsWire.REASONS[code.toInt() - 1], name)
            assertEquals(
                EngineTurnsField.Unknown(reason),
                NpTurnsWire.decode(reply(-1, code.toInt()), 0.milliseconds).field,
                name
            )
        }
        fun number(text: String) =
            if (text.startsWith("0x")) text.removePrefix("0x").toLong(16).toInt() else text.toInt()
        val layout = table.filter { it[0] == "turns_layout" }.associate { it[1] to number(it[2]) }
        assertEquals(
            mapOf(
                "magic" to NpTurnsWire.MAGIC,
                "header_len" to NpTurnsWire.HEADER_LEN,
                "flags_index" to NpTurnsWire.FLAGS_INDEX
            ),
            layout,
        )
    }

    @Test fun `a gift box count reply is an engine error for this parser`() {
        for (reply in listOf(
            GiftCountWireTest.GOLDEN_GIFT_COUNT,
            GiftCountWireTest.GOLDEN_GIFT_AMONG_DIGITS,
            GiftCountWireTest.GOLDEN_GIFT_UNKNOWN
        )) {
            val read = NpTurnsWire.decode(reply, 0.milliseconds)
            assertEquals(
                EngineTurnsField.Unknown(EngineTurnsUnknownReason.EngineError),
                read.field,
                "${reply.toList()}"
            )
            assertTrue(read.detail!!.startsWith("malformed engine reply: magic"), read.detail)
        }
    }
}
