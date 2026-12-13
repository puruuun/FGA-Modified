package io.github.fate_grand_automata.sensing

import io.github.fate_grand_automata.repoInput
import io.github.fate_grand_automata.scripts.modules.EngineSkillField
import io.github.fate_grand_automata.scripts.modules.EngineSkillUnknownReason
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds

class SkillLevelWireTest {
    companion object {
        val GOLDEN_SKILL_PANEL = intArrayOf(
            0x46534C31,
            0,
            10,
            0,
            0x3F400000,
            0x3F000000,
            1234,
            0,
            0x3F800000,
            8,
            76,
            118,
            46,
            49,
            48,
            47,
            49,
            48
        )

        val GOLDEN_SKILL_ZERO = intArrayOf(0x46534C31, 0, 0, 0, 0x3F400000, 0x3F000000, 3, 0, 0x3F800000, 1, 48)

        val GOLDEN_SKILL_UNKNOWN = intArrayOf(0x46534C31, 0, -1, 3, 0x3F400000, 0x3F000000, 7, 0, 0x3F800000, 2, 48, 53)

        val GOLDEN_SKILL_AMONG_DIGITS = intArrayOf(0x46534C31, 0, 7, 0, 0x3F400000, 0x3F000000, 9, 1, 0x3F800000, 1, 55)

        fun reply(level: Int, reason: Int, text: String = "", status: Int = 0, flags: Int = 0): IntArray =
            intArrayOf(
                SkillLevelWire.MAGIC,
                status,
                level,
                reason,
                Float.NaN.toRawBits(),
                Float.NaN.toRawBits(),
                0,
                flags,
                Float.NaN.toRawBits(), text.length) + text.map { it.code }.toIntArray()
    }

    private fun isEngineError(reply: IntArray?, kind: SkillLevelCrop = SkillLevelCrop.SkillPanel) = assertEquals(
        EngineSkillField.Unknown(EngineSkillUnknownReason.EngineError),
        SkillLevelWire.decode(reply, kind, 0.milliseconds).field,
        "${reply?.toList()} as $kind",
    )

    @Test fun `the golden replies decode`() {
        val panel = SkillLevelWire.decode(GOLDEN_SKILL_PANEL, SkillLevelCrop.SkillPanel, 2.milliseconds)
        assertEquals(EngineSkillField.Level(10), panel.field)
        assertEquals("Lv.10/10", panel.text)
        assertEquals(0.75f, panel.confidence)
        assertEquals(0.5f, panel.digitConfidence)
        assertEquals(1234.microseconds, panel.engineTime)
        assertNull(panel.detail)
        assertEquals(1f, panel.digitConfidenceAmongDigits)
        assertEquals(false, panel.acceptedAmongDigits)
        for (kind in listOf(SkillLevelCrop.SkillCurrent, SkillLevelCrop.AppendCurrent)) {
            assertEquals(
                EngineSkillField.Level(0),
                SkillLevelWire.decode(GOLDEN_SKILL_ZERO, kind, 0.milliseconds).field,
                "$kind"
            )
        }
        val unknown = SkillLevelWire.decode(GOLDEN_SKILL_UNKNOWN, SkillLevelCrop.SkillNext, 0.milliseconds)
        assertEquals(EngineSkillField.Unknown(EngineSkillUnknownReason.Format), unknown.field)
        assertEquals("05", unknown.text)
    }

    @Test fun `the among-digits flag rides only on a level with its confidence`() {
        for (kind in SkillLevelCrop.entries.filter { 7 in SkillLevelWire.levels(it) }) {
            val read = SkillLevelWire.decode(GOLDEN_SKILL_AMONG_DIGITS, kind, 0.milliseconds)
            assertEquals(EngineSkillField.Level(7), read.field, "$kind")
            assertEquals(true, read.acceptedAmongDigits, "$kind")
            assertEquals(1f, read.digitConfidenceAmongDigits, "$kind")
        }
        for (bits in listOf(Float.NaN, Float.POSITIVE_INFINITY).map { it.toRawBits() }) {
            isEngineError(GOLDEN_SKILL_AMONG_DIGITS.copyOf().also { it[8] = bits }, SkillLevelCrop.SkillCurrent)
        }
        isEngineError(
            GOLDEN_SKILL_UNKNOWN.copyOf().also { it[SkillLevelWire.FLAGS_INDEX] = SkillLevelWire.FLAG_AMONG_DIGITS }
        )
        for (flags in listOf(2, 3, -1, Int.MIN_VALUE)) {
            isEngineError(GOLDEN_SKILL_PANEL.copyOf().also { it[SkillLevelWire.FLAGS_INDEX] = flags })
        }
    }

    @Test fun `a level outside the crop's range is an engine error, never a level`() {
        isEngineError(GOLDEN_SKILL_ZERO, SkillLevelCrop.SkillNext)
        isEngineError(GOLDEN_SKILL_ZERO, SkillLevelCrop.AppendNext)
        isEngineError(GOLDEN_SKILL_ZERO, SkillLevelCrop.SkillPanel)
        isEngineError(GOLDEN_SKILL_PANEL, SkillLevelCrop.SkillCurrent)
        isEngineError(GOLDEN_SKILL_PANEL, SkillLevelCrop.AppendCurrent)
        isEngineError(reply(11, 0), SkillLevelCrop.SkillNext)
    }

    @Test fun `an error reply is an engine error with its message`() {
        val read =
            SkillLevelWire.decode(reply(-1, 0, "not loaded", status = 1), SkillLevelCrop.SkillNext, 0.milliseconds)
        assertEquals(EngineSkillField.Unknown(EngineSkillUnknownReason.EngineError), read.field)
        assertEquals("not loaded", read.detail)
    }

    @Test fun `an NP change turns reply is an engine error for the skill level parser`() {
        for (reply in listOf(
            NpTurnsWireTest.GOLDEN_TURNS,
            NpTurnsWireTest.GOLDEN_TURNS_UNKNOWN,
            NpTurnsWireTest.reply(-1, 5)
        )) {
            for (kind in SkillLevelCrop.entries) {
                val read = SkillLevelWire.decode(reply, kind, 0.milliseconds)
                assertEquals(
                    EngineSkillField.Unknown(EngineSkillUnknownReason.EngineError),
                    read.field,
                    "${reply.toList()} as $kind"
                )
                assertEquals(true, read.detail?.startsWith("malformed engine reply: magic"), read.detail)
            }
        }
    }

    @Test fun `a bond reply is an engine error for the skill level parser`() {
        for (reply in listOf(
            BondWireTest.GOLDEN_BOND_GAIN,
            BondWireTest.GOLDEN_BOND_LEVEL,
            BondWireTest.GOLDEN_BOND_UNKNOWN
        )) {
            for (kind in SkillLevelCrop.entries) {
                val read = SkillLevelWire.decode(reply, kind, 0.milliseconds)
                assertEquals(
                    EngineSkillField.Unknown(EngineSkillUnknownReason.EngineError),
                    read.field,
                    "${reply.toList()} as $kind"
                )
                assertEquals(true, read.detail?.startsWith("malformed engine reply: magic"), read.detail)
            }
        }
    }

    @Test fun `a weekly route reply is an engine error for the skill level parser`() {
        for (reply in listOf(
            WeeklyWireTest.GOLDEN_WEEKLY_AP,
            WeeklyWireTest.GOLDEN_WEEKLY_TEXT,
            WeeklyWireTest.GOLDEN_WEEKLY_UNKNOWN
        )) {
            for (kind in SkillLevelCrop.entries) {
                val read = SkillLevelWire.decode(reply, kind, 0.milliseconds)
                assertEquals(
                    EngineSkillField.Unknown(EngineSkillUnknownReason.EngineError),
                    read.field,
                    "${reply.toList()} as $kind"
                )
                assertEquals(true, read.detail?.startsWith("malformed engine reply: magic"), read.detail)
            }
        }
    }

    @Test fun `anything off the layout is an engine error, never a level`() {
        isEngineError(null)
        isEngineError(IntArray(0))
        isEngineError(GOLDEN_SKILL_PANEL.copyOf(9))
        isEngineError(ScoreWireTest.GOLDEN_COMPOUND)
        isEngineError(NpLevelWireTest.GOLDEN_NP_LEVEL)
        isEngineError(GOLDEN_SKILL_PANEL.copyOf().also { it[0] = NpLevelWire.MAGIC })
        isEngineError(reply(5, 4))
        isEngineError(reply(-1, 0))
        isEngineError(reply(-1, 6))
        isEngineError(reply(-1, 3, status = 2))
        isEngineError(reply(5, 0, flags = 1))
        isEngineError(GOLDEN_SKILL_PANEL.copyOf().also { it[6] = -1 })
        isEngineError(GOLDEN_SKILL_PANEL.copyOf().also { it[9] = 5 })
        isEngineError(GOLDEN_SKILL_PANEL + 0)
        isEngineError(GOLDEN_SKILL_PANEL.copyOf().also { it[10] = 0xD800 })
    }

    @Test fun `infinite confidences count as absent`() {
        val read = SkillLevelWire.decode(
            GOLDEN_SKILL_PANEL.copyOf().also {
                it[4] = Float.POSITIVE_INFINITY.toRawBits()
                it[5] = Float.NEGATIVE_INFINITY.toRawBits()
            },
            SkillLevelCrop.SkillPanel,
            0.milliseconds,
        )
        assertNull(read.confidence)
        assertNull(read.digitConfidence)
    }

    // native/fga-ffi/src/score_engine/wire-codes.txt
    @Test fun `codes match the table shared with skill_wire_rs`() {
        val table = repoInput("fga.scoreWireCodes").readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.trim().split(' ', limit = 3) }
        fun camel(name: String) = name.split('_').joinToString("") { part -> part.replaceFirstChar { it.uppercase() } }
        val reasons = table.filter { it[0] == "skill_reason" }
        assertEquals(SkillLevelWire.REASONS.size, reasons.size)
        val readerReasons = EngineSkillUnknownReason.entries.toSet() - setOf(
            EngineSkillUnknownReason.EngineError,
            EngineSkillUnknownReason.Unavailable
        )
        assertEquals(readerReasons, SkillLevelWire.REASONS.toSet())
        for ((_, name, code) in reasons) {
            val reason = EngineSkillUnknownReason.valueOf(camel(name))
            assertEquals(reason, SkillLevelWire.REASONS[code.toInt() - 1], name)
            assertEquals(
                EngineSkillField.Unknown(reason),
                SkillLevelWire.decode(reply(-1, code.toInt()), SkillLevelCrop.SkillNext, 0.milliseconds).field,
                name
            )
        }
        val crops = table.filter { it[0] == "skill_crop" }.associate { camel(it[1]) to it[2].toInt() }
        assertEquals(SkillLevelCrop.entries.associate { it.name to it.code }, crops)
        fun number(text: String) =
            if (text.startsWith("0x")) text.removePrefix("0x").toLong(16).toInt() else text.toInt()
        val layout = table.filter { it[0] == "skill_layout" }.associate { it[1] to number(it[2]) }
        assertEquals(
            mapOf(
                "magic" to SkillLevelWire.MAGIC,
                "header_len" to SkillLevelWire.HEADER_LEN,
                "flags_index" to SkillLevelWire.FLAGS_INDEX
            ),
            layout,
        )
        val flags = table.filter { it[0] == "skill_flag" }.associate { it[1] to number(it[2]) }
        assertEquals(mapOf("among_digits" to SkillLevelWire.FLAG_AMONG_DIGITS), flags)
        assertEquals(SkillLevelWire.MAGIC, GOLDEN_SKILL_PANEL[0])
    }

    @Test fun `a gift box count reply is an engine error for the skill level parser`() {
        for (reply in listOf(
            GiftCountWireTest.GOLDEN_GIFT_COUNT,
            GiftCountWireTest.GOLDEN_GIFT_AMONG_DIGITS,
            GiftCountWireTest.GOLDEN_GIFT_UNKNOWN
        )) {
            for (kind in SkillLevelCrop.entries) {
                val read = SkillLevelWire.decode(reply, kind, 0.milliseconds)
                assertEquals(
                    EngineSkillField.Unknown(EngineSkillUnknownReason.EngineError),
                    read.field,
                    "${reply.toList()} as $kind"
                )
                assertEquals(true, read.detail?.startsWith("malformed engine reply: magic"), read.detail)
            }
        }
    }
}
