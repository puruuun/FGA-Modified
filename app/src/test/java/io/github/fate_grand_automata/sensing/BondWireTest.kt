package io.github.fate_grand_automata.sensing

import io.github.fate_grand_automata.scripts.modules.BondCrop
import io.github.fate_grand_automata.scripts.modules.EngineBondField
import io.github.fate_grand_automata.scripts.modules.EngineBondUnknownReason
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds

class BondWireTest {
    companion object {
        val GOLDEN_BOND_GAIN =
            intArrayOf(0x46424431, 0, 1830, 1976, 0, 0x3F400000, 0x3F000000, 1234, 0, 0x3F800000, 14) +
                "+1,830(+1,976)".map { it.code }.toIntArray()

        val GOLDEN_BOND_LEVEL =
            intArrayOf(0x46424431, 0, 12, -1, 0, 0x3F400000, 0x3F000000, 3, 0, 0x3F800000, 2, 49, 50)

        val GOLDEN_BOND_UNKNOWN =
            intArrayOf(0x46424431, 0, -1, -1, 3, 0x3F400000, 0x3F000000, 7, 0, 0x3F800000, 3, 43, 50, 53)

        val GOLDEN_BOND_AMONG_DIGITS =
            intArrayOf(0x46424431, 0, 7, -1, 0, 0x3F400000, 0x3F000000, 9, 1, 0x3F800000, 1, 55)

        fun reply(first: Int, second: Int, reason: Int, text: String = "", status: Int = 0, flags: Int = 0): IntArray {
            val confidence = (if (first == -1) Float.NaN else 0.99f).toRawBits()
            return intArrayOf(
                BondWire.MAGIC, status, first, second, reason, confidence, confidence, 0, flags, confidence,
                text.length,
            ) + text.map { it.code }.toIntArray()
        }
    }

    private fun isEngineError(reply: IntArray?, kind: BondCrop) = assertEquals(
        EngineBondField.Unknown(EngineBondUnknownReason.EngineError),
        BondWire.decode(reply, kind, 0.milliseconds).field,
        "${reply?.toList()} as $kind",
    )

    @Test fun `the golden replies decode`() {
        val gain = BondWire.decode(GOLDEN_BOND_GAIN, BondCrop.Gain, 5.milliseconds)
        assertEquals(EngineBondField.Gain(1830, 1976), gain.field)
        assertEquals("+1,830(+1,976)", gain.text)
        assertEquals(0.75f, gain.confidence)
        assertEquals(0.5f, gain.digitConfidence)
        assertEquals(1234.microseconds, gain.engineTime)
        assertEquals(5.milliseconds, gain.duration)
        assertEquals(1f, gain.digitConfidenceAmongDigits)
        assertEquals(false, gain.acceptedAmongDigits)
        assertEquals(
            EngineBondField.Level(12),
            BondWire.decode(GOLDEN_BOND_LEVEL, BondCrop.Level, 0.milliseconds).field,
        )
        val among = BondWire.decode(GOLDEN_BOND_AMONG_DIGITS, BondCrop.Level, 0.milliseconds)
        assertEquals(EngineBondField.Level(7), among.field)
        assertEquals(true, among.acceptedAmongDigits)
        assertEquals(1f, among.digitConfidenceAmongDigits)
        assertEquals(0.5f, among.digitConfidence)
        for (kind in BondCrop.entries) {
            val unknown = BondWire.decode(GOLDEN_BOND_UNKNOWN, kind, 0.milliseconds)
            assertEquals(EngineBondField.Unknown(EngineBondUnknownReason.Format), unknown.field)
            assertEquals("+25", unknown.text)
        }
    }

    @Test fun `values decode only for their kind`() {
        assertEquals(EngineBondField.Gain(0, 0), BondWire.decode(reply(0, 0, 0), BondCrop.Gain, 0.milliseconds).field)
        assertEquals(
            EngineBondField.Gain(Int.MAX_VALUE, 1),
            BondWire.decode(reply(Int.MAX_VALUE, 1, 0), BondCrop.Gain, 0.milliseconds).field,
        )
        for (level in listOf(2, 10, 99)) {
            assertEquals(
                EngineBondField.Level(level),
                BondWire.decode(reply(level, -1, 0), BondCrop.Level, 0.milliseconds).field,
            )
        }
        isEngineError(GOLDEN_BOND_GAIN, BondCrop.Level)
        isEngineError(GOLDEN_BOND_LEVEL, BondCrop.Gain)
        isEngineError(reply(0, -1, 0), BondCrop.Level)
        isEngineError(reply(100, -1, 0), BondCrop.Level)
        isEngineError(reply(12, 3, 0), BondCrop.Level)
        isEngineError(reply(-5, 3, 0), BondCrop.Gain)
        isEngineError(reply(5, -3, 0), BondCrop.Gain)
    }

    @Test fun `an error reply is an engine error with its message`() {
        val read = BondWire.decode(reply(-1, -1, 0, "not loaded", status = 1), BondCrop.Gain, 0.milliseconds)
        assertEquals(EngineBondField.Unknown(EngineBondUnknownReason.EngineError), read.field)
        assertEquals("not loaded", read.detail)
    }

    @Test fun `anything off the layout is an engine error, never a value`() {
        for (kind in BondCrop.entries) {
            isEngineError(null, kind)
            isEngineError(IntArray(0), kind)
            isEngineError(GOLDEN_BOND_UNKNOWN.copyOf(10), kind)
            isEngineError(GOLDEN_BOND_UNKNOWN.copyOf().also { it[0] = NpTurnsWire.MAGIC }, kind)
            isEngineError(reply(5, 3, 2), kind)
            isEngineError(reply(-1, -1, 0), kind)
            isEngineError(reply(-1, -1, 7), kind)
            isEngineError(reply(-1, 3, 3), kind)
            isEngineError(reply(-1, -1, 3, status = 2), kind)
            isEngineError(reply(-1, -1, 3, flags = 1), kind)
            isEngineError(GOLDEN_BOND_UNKNOWN.copyOf().also { it[7] = -1 }, kind)
            isEngineError(GOLDEN_BOND_UNKNOWN.copyOf().also { it[10] = 5 }, kind)
            isEngineError(GOLDEN_BOND_UNKNOWN + 0, kind)
            isEngineError(GOLDEN_BOND_UNKNOWN.copyOf().also { it[11] = 0xD800 }, kind)
        }
    }

    @Test fun `the other readers' replies are engine errors for this parser`() {
        for (other in listOf(
            ScoreWireTest.GOLDEN_COMPOUND,
            NpLevelWireTest.GOLDEN_NP_LEVEL,
            SkillLevelWireTest.GOLDEN_SKILL_PANEL,
            SkillLevelWireTest.GOLDEN_SKILL_ZERO,
            NpTurnsWireTest.GOLDEN_TURNS,
            NpTurnsWireTest.GOLDEN_TURNS_UNKNOWN,
        )) {
            for (kind in BondCrop.entries) {
                val read = BondWire.decode(other, kind, 0.milliseconds)
                assertEquals(
                    EngineBondField.Unknown(EngineBondUnknownReason.EngineError),
                    read.field,
                    "${other.toList()}",
                )
                assertTrue(read.detail!!.startsWith("malformed engine reply: magic"), read.detail)
            }
        }
    }

    @Test fun `a weekly route reply is an engine error for this parser`() {
        for (reply in listOf(
            WeeklyWireTest.GOLDEN_WEEKLY_AP,
            WeeklyWireTest.GOLDEN_WEEKLY_TEXT,
            WeeklyWireTest.GOLDEN_WEEKLY_UNKNOWN,
        )) {
            for (kind in BondCrop.entries) {
                val read = BondWire.decode(reply, kind, 0.milliseconds)
                assertEquals(
                    EngineBondField.Unknown(EngineBondUnknownReason.EngineError),
                    read.field,
                    "${reply.toList()}",
                )
                assertTrue(read.detail!!.startsWith("malformed engine reply: "), read.detail)
            }
        }
    }

    @Test fun `a value without a finite confidence is an engine error, an unknown's count as absent`() {
        for (bits in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).map { it.toRawBits() }) {
            for (index in listOf(5, 6)) {
                isEngineError(GOLDEN_BOND_LEVEL.copyOf().also { it[index] = bits }, BondCrop.Level)
                isEngineError(GOLDEN_BOND_GAIN.copyOf().also { it[index] = bits }, BondCrop.Gain)
            }
        }
        val unknown = GOLDEN_BOND_UNKNOWN.copyOf().also {
            it[5] = Float.POSITIVE_INFINITY.toRawBits()
            it[6] = Float.NEGATIVE_INFINITY.toRawBits()
        }
        val read = BondWire.decode(unknown, BondCrop.Gain, 0.milliseconds)
        assertEquals(EngineBondField.Unknown(EngineBondUnknownReason.Format), read.field)
        assertNull(read.confidence)
        assertNull(read.digitConfidence)
    }

    @Test fun `the among-digits flag rides only on a value with its confidence`() {
        val gain = BondWire.decode(reply(25, 6, 0, flags = BondWire.FLAG_AMONG_DIGITS), BondCrop.Gain, 0.milliseconds)
        assertEquals(EngineBondField.Gain(25, 6), gain.field)
        assertEquals(true, gain.acceptedAmongDigits)
        for (bits in listOf(Float.NaN, Float.POSITIVE_INFINITY).map { it.toRawBits() }) {
            isEngineError(GOLDEN_BOND_AMONG_DIGITS.copyOf().also { it[9] = bits }, BondCrop.Level)
        }
        isEngineError(
            GOLDEN_BOND_UNKNOWN.copyOf().also {
                it[BondWire.FLAGS_INDEX] = BondWire.FLAG_AMONG_DIGITS
            },
            BondCrop.Gain,
        )
        for (flags in listOf(2, 3, -1, Int.MIN_VALUE)) {
            isEngineError(reply(25, 6, 0, flags = flags), BondCrop.Gain)
        }
        val plain = BondWire.decode(
            GOLDEN_BOND_LEVEL.copyOf().also {
                it[9] = Float.NaN.toRawBits()
            },
            BondCrop.Level,
            0.milliseconds,
        )
        assertEquals(EngineBondField.Level(12), plain.field)
        assertNull(plain.digitConfidenceAmongDigits)
    }

    @Test fun `a level of 1 is an engine error, never a level`() {
        isEngineError(reply(1, -1, 0, "1"), BondCrop.Level)
    }

    // native/fga-ffi/src/score_engine/wire-codes.txt
    @Test fun `codes match the table shared with bond_wire_rs`() {
        val table = File(System.getProperty("fga.scoreWireCodes")!!).readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.trim().split(' ', limit = 3) }
        fun camel(name: String) = name.split('_').joinToString("") { part -> part.replaceFirstChar { it.uppercase() } }
        val reasons = table.filter { it[0] == "bond_reason" }
        assertEquals(BondWire.REASONS.size, reasons.size)
        val readerReasons = EngineBondUnknownReason.entries.toSet() -
            setOf(EngineBondUnknownReason.EngineError, EngineBondUnknownReason.Unavailable)
        assertEquals(readerReasons, BondWire.REASONS.toSet())
        for ((_, name, code) in reasons) {
            val reason = EngineBondUnknownReason.valueOf(camel(name))
            assertEquals(reason, BondWire.REASONS[code.toInt() - 1], name)
            assertEquals(
                EngineBondField.Unknown(reason),
                BondWire.decode(reply(-1, -1, code.toInt()), BondCrop.Gain, 0.milliseconds).field,
                name,
            )
        }
        val crops = table.filter { it[0] == "bond_crop" }.associate { camel(it[1]) to it[2].toInt() }
        assertEquals(BondCrop.entries.associate { it.name to it.code }, crops)
        fun number(text: String) =
            if (text.startsWith("0x")) text.removePrefix("0x").toLong(16).toInt() else text.toInt()
        val layout = table.filter { it[0] == "bond_layout" }.associate { it[1] to number(it[2]) }
        assertEquals(
            mapOf(
                "magic" to BondWire.MAGIC,
                "header_len" to BondWire.HEADER_LEN,
                "flags_index" to BondWire.FLAGS_INDEX,
            ),
            layout,
        )
        val flags = table.filter { it[0] == "bond_flag" }.associate { it[1] to number(it[2]) }
        assertEquals(mapOf("among_digits" to BondWire.FLAG_AMONG_DIGITS), flags)
    }

    @Test fun `a gift box count reply is an engine error for this parser`() {
        for (reply in listOf(
            GiftCountWireTest.GOLDEN_GIFT_COUNT,
            GiftCountWireTest.GOLDEN_GIFT_AMONG_DIGITS,
            GiftCountWireTest.GOLDEN_GIFT_UNKNOWN,
        )) {
            for (kind in BondCrop.entries) {
                val read = BondWire.decode(reply, kind, 0.milliseconds)
                assertEquals(
                    EngineBondField.Unknown(EngineBondUnknownReason.EngineError),
                    read.field,
                    "${reply.toList()}",
                )
                assertTrue(read.detail!!.startsWith("malformed engine reply: magic"), read.detail)
            }
        }
    }
}
