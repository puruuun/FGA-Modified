package io.github.fate_grand_automata.sensing

import io.github.fate_grand_automata.scripts.modules.EngineCandidate
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyField
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyUnknownReason
import io.github.fate_grand_automata.scripts.modules.WeeklyCrop
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds

class WeeklyWireTest {
    companion object {
        /** weekly_wire.rs `golden_ap_reply`: 21. */
        val GOLDEN_WEEKLY_AP = intArrayOf(0x46574B31, 0, 21, 0, 0x3F400000, 0x3F000000, 1234, 0, 2, 50, 49, 2, 0x3F000000, 0x3F000000, 0)

        /**
         * weekly_wire.rs `golden_text_reply`: `赦免の城`, each character's candidates itself at 0.5, the blank at 0.25
         * and a class that is not one character at 0.125. Indices: 13 the confidence count, 18 the candidate count,
         * 19 + 6 x character + 2 x candidate its code point.
         */
        val GOLDEN_WEEKLY_TEXT = intArrayOf(0x46574B31, 0, -1, 0, 0x3F400000, 0x3F000000, 3, 0, 4, 0x8D66, 0x514D, 0x306E, 0x57CE,
            4, 0x3F000000, 0x3F000000, 0x3F000000, 0x3F000000, 4) +
            intArrayOf(0x8D66, 0x514D, 0x306E, 0x57CE).flatMap { listOf(it, 0x3F000000, -1, 0x3E800000, -2, 0x3E000000) }.toIntArray()

        /** weekly_wire.rs `golden_unknown_reply`: `05`, format. */
        val GOLDEN_WEEKLY_UNKNOWN = intArrayOf(0x46574B31, 0, -1, 3, 0x3F400000, 0x3F000000, 7, 0, 2, 48, 53, 2, 0x3F000000, 0x3F000000, 0)

        /**
         * An answer (an AP, or a text with no reason) carries confidences, one per character included, as Rust sends
         * it, and a text answer each character's candidates (itself at 0.99, the blank, a class that is not one
         * character); an unknown and an error carry none.
         */
        fun reply(value: Int, reason: Int, text: String = "", status: Int = 0, flags: Int = 0): IntArray {
            val answer = reason == 0 && status == 0
            val confidence = (if (answer) 0.99f else Float.NaN).toRawBits()
            val chars = if (answer && text.isNotEmpty()) intArrayOf(text.length) + IntArray(text.length) { confidence } else intArrayOf(0)
            val candidates = if (answer && text.isNotEmpty() && value == -1) {
                intArrayOf(text.length) + text.flatMap { listOf(it.code, confidence, -1, 0.006f.toRawBits(), -2, 0.004f.toRawBits()) }
            } else intArrayOf(0)
            return intArrayOf(WeeklyWire.MAGIC, status, value, reason, confidence, confidence, 0, flags, text.length) +
                text.map { it.code }.toIntArray() + chars + candidates
        }

        private fun IntArray.with(index: Int, value: Int) = copyOf().also { it[index] = value }
    }

    private fun isEngineError(reply: IntArray?, kind: WeeklyCrop) = assertEquals(
        EngineWeeklyField.Unknown(EngineWeeklyUnknownReason.EngineError),
        WeeklyWire.decode(reply, kind, 0.milliseconds).field,
        "${reply?.toList()} as $kind",
    )

    private val ap = listOf(WeeklyCrop.PanelAp, WeeklyCrop.VaultAp)
    private val text = listOf(WeeklyCrop.Name, WeeklyCrop.Spot, WeeklyCrop.KrName, WeeklyCrop.KrSpot, WeeklyCrop.VaultName, WeeklyCrop.KrVaultName)

    @Test fun `every crop kind is an AP kind or a text kind`() {
        assertEquals(WeeklyCrop.entries.toSet(), (ap + text).toSet())
        assertEquals(ap.size + text.size, WeeklyCrop.entries.size)
    }

    @Test fun `the golden replies decode`() {
        for (kind in ap) {
            val read = WeeklyWire.decode(GOLDEN_WEEKLY_AP, kind, 5.milliseconds)
            assertEquals(EngineWeeklyField.Ap(21), read.field)
            assertEquals(21, read.apOrNull)
            assertEquals(0.75f, read.confidence)
            assertEquals(0.5f, read.weakest)
            assertEquals(1234.microseconds, read.engineTime)
            assertEquals(5.milliseconds, read.duration)
        }
        for (kind in text) {
            val read = WeeklyWire.decode(GOLDEN_WEEKLY_TEXT, kind, 0.milliseconds)
            assertEquals(EngineWeeklyField.Text, read.field)
            assertEquals("赦免の城", read.text)
            assertEquals(List(4) { 0.5f }, read.charConfidences)
            assertEquals("赦免の城".map { listOf(EngineCandidate(it.code, 0.5f), EngineCandidate(EngineCandidate.BLANK, 0.25f),
                EngineCandidate(EngineCandidate.OTHER, 0.125f)) }, read.charCandidates)
            assertNull(read.apOrNull)
        }
        for (kind in WeeklyCrop.entries) {
            val unknown = WeeklyWire.decode(GOLDEN_WEEKLY_UNKNOWN, kind, 0.milliseconds)
            assertEquals(EngineWeeklyField.Unknown(EngineWeeklyUnknownReason.Format), unknown.field)
            assertEquals("05", unknown.text)
        }
    }

    @Test fun `an answer decodes only for its kind`() {
        for (kind in ap) {
            isEngineError(GOLDEN_WEEKLY_TEXT, kind)
            isEngineError(reply(0, 0, "0"), kind)
            isEngineError(reply(100, 0, "100"), kind)
            assertEquals(EngineWeeklyField.Ap(99), WeeklyWire.decode(reply(99, 0, "99"), kind, 0.milliseconds).field)
        }
        for (kind in text) {
            isEngineError(GOLDEN_WEEKLY_AP, kind)
            isEngineError(reply(-1, 0, ""), kind)
            isEngineError(reply(-1, 0, "  "), kind)
        }
    }

    @Test fun `an error reply is an engine error with its message`() {
        val read = WeeklyWire.decode(reply(-1, 0, "not loaded", status = 1), WeeklyCrop.Name, 0.milliseconds)
        assertEquals(EngineWeeklyField.Unknown(EngineWeeklyUnknownReason.EngineError), read.field)
        assertEquals("not loaded", read.detail)
        // An error reply carries no character data; one that does is not Rust's layout (still an engine error).
        val withData = GOLDEN_WEEKLY_TEXT.copyOf().also { it[1] = 1 }
        val malformed = WeeklyWire.decode(withData, WeeklyCrop.Name, 0.milliseconds)
        assertEquals(EngineWeeklyField.Unknown(EngineWeeklyUnknownReason.EngineError), malformed.field)
        assertTrue(malformed.detail!!.startsWith("malformed engine reply: an error reply with character data"), malformed.detail)
    }

    @Test fun `anything off the layout is an engine error, never an answer`() {
        for (kind in WeeklyCrop.entries) {
            isEngineError(null, kind)
            isEngineError(IntArray(0), kind)
            isEngineError(GOLDEN_WEEKLY_UNKNOWN.copyOf(8), kind)
            isEngineError(GOLDEN_WEEKLY_UNKNOWN.copyOf().also { it[0] = BondWire.MAGIC }, kind)
            isEngineError(reply(5, 2, "5"), kind)
            isEngineError(reply(-1, 6), kind)
            isEngineError(reply(-1, 3, status = 2), kind)
            isEngineError(reply(-1, 3, flags = 1), kind)
            isEngineError(GOLDEN_WEEKLY_UNKNOWN.copyOf().also { it[6] = -1 }, kind)
            isEngineError(GOLDEN_WEEKLY_UNKNOWN.copyOf().also { it[8] = 5 }, kind)
            isEngineError(GOLDEN_WEEKLY_UNKNOWN + 0, kind)
            isEngineError(GOLDEN_WEEKLY_UNKNOWN.copyOf().also { it[9] = 0xD800 }, kind)
        }
    }

    @Test fun `character confidences are one finite value per character or none, and a text needs them`() {
        val noConfidences = GOLDEN_WEEKLY_TEXT.copyOf(15).also { it[13] = 0; it[14] = 0 }
        for (kind in text) {
            isEngineError(noConfidences, kind)
            isEngineError(GOLDEN_WEEKLY_TEXT.with(13, 3), kind)
            isEngineError(GOLDEN_WEEKLY_TEXT.with(15, Float.NaN.toRawBits()), kind)
            isEngineError(GOLDEN_WEEKLY_TEXT + 0x3F000000, kind)
            isEngineError(GOLDEN_WEEKLY_TEXT.copyOf(13), kind)
            isEngineError(GOLDEN_WEEKLY_TEXT.copyOf(18), kind)
        }
        val unknown = GOLDEN_WEEKLY_UNKNOWN.copyOf(13).also { it[11] = 0; it[12] = 0 }
        assertEquals(EngineWeeklyField.Unknown(EngineWeeklyUnknownReason.Format), WeeklyWire.decode(unknown, WeeklyCrop.Name, 0.milliseconds).field)
        assertEquals(emptyList(), WeeklyWire.decode(unknown, WeeklyCrop.Name, 0.milliseconds).charConfidences)
    }

    @Test fun `a text answer needs its characters' candidates, led by each character, and nothing else carries any`() {
        val first = 19
        fun candidate(character: Int, k: Int) = first + 6 * character + 2 * k
        for (kind in text) {
            // None, or not one list per character.
            isEngineError(GOLDEN_WEEKLY_TEXT.copyOf(19).also { it[18] = 0 }, kind)
            isEngineError(GOLDEN_WEEKLY_TEXT.with(18, 3).copyOf(first + 18), kind)
            isEngineError(GOLDEN_WEEKLY_TEXT.copyOf(GOLDEN_WEEKLY_TEXT.size - 1), kind)
            isEngineError(GOLDEN_WEEKLY_TEXT + 0, kind)
            // Not led by its character with that character's confidence.
            isEngineError(GOLDEN_WEEKLY_TEXT.with(candidate(2, 0), 0x57CE), kind)
            isEngineError(GOLDEN_WEEKLY_TEXT.with(candidate(1, 0), EngineCandidate.BLANK), kind)
            isEngineError(GOLDEN_WEEKLY_TEXT.with(candidate(0, 0) + 1, 0.6f.toRawBits()), kind)
            // Out of order, or a probability that is not one.
            isEngineError(GOLDEN_WEEKLY_TEXT.with(candidate(3, 1) + 1, 0.1f.toRawBits()).with(candidate(3, 2) + 1, 0.2f.toRawBits()), kind)
            for (bits in listOf(Float.NaN, Float.POSITIVE_INFINITY, -0.01f, 1.01f).map { it.toRawBits() }) {
                isEngineError(GOLDEN_WEEKLY_TEXT.with(candidate(1, 2) + 1, bits), kind)
            }
            // Three that sum above 1 are not a distribution's (rounding aside).
            isEngineError(GOLDEN_WEEKLY_TEXT.with(candidate(2, 1) + 1, 0x3F000000).with(candidate(2, 2) + 1, 0x3E000000), kind)
            val rounding = WeeklyWire.decode(GOLDEN_WEEKLY_TEXT.with(candidate(2, 1) + 1, 0.2504f.toRawBits())
                .with(candidate(2, 2) + 1, 0.2504f.toRawBits()), kind, 0.milliseconds)
            assertEquals(EngineWeeklyField.Text, rounding.field)
            // A code point that is neither a character nor one of the two markers.
            for (code in listOf(-3, 0xD800, 0x110000)) isEngineError(GOLDEN_WEEKLY_TEXT.with(candidate(0, 1), code), kind)
            // A tie and an ordinary character as a later candidate are fine.
            val tie = WeeklyWire.decode(GOLDEN_WEEKLY_TEXT.with(candidate(0, 2) + 1, 0x3E800000).with(candidate(0, 2), '淚'.code),
                kind, 0.milliseconds)
            assertEquals(EngineCandidate('淚'.code, 0.25f), tie.charCandidates[0][2])
        }
        // An AP or an unknown with candidates.
        val apWithCandidates = GOLDEN_WEEKLY_AP.copyOf(GOLDEN_WEEKLY_AP.size - 1) + intArrayOf(2) +
            listOf('2'.code, '1'.code).flatMap { listOf(it, 0x3F000000, -1, 0x3E800000, -2, 0x3E000000) }
        for (kind in ap) isEngineError(apWithCandidates, kind)
        val unknownWithCandidates = GOLDEN_WEEKLY_UNKNOWN.copyOf(GOLDEN_WEEKLY_UNKNOWN.size - 1) + intArrayOf(2) +
            listOf('0'.code, '5'.code).flatMap { listOf(it, 0x3F000000, -1, 0x3E800000, -2, 0x3E000000) }
        for (kind in WeeklyCrop.entries) isEngineError(unknownWithCandidates, kind)
        assertEquals(emptyList(), WeeklyWire.decode(GOLDEN_WEEKLY_AP, WeeklyCrop.PanelAp, 0.milliseconds).charCandidates)
    }

    @Test fun `the other readers' replies are engine errors for this parser`() {
        for (other in listOf(
            ScoreWireTest.GOLDEN_COMPOUND,
            NpLevelWireTest.GOLDEN_NP_LEVEL,
            SkillLevelWireTest.GOLDEN_SKILL_PANEL,
            NpTurnsWireTest.GOLDEN_TURNS,
            BondWireTest.GOLDEN_BOND_GAIN,
            BondWireTest.GOLDEN_BOND_LEVEL,
            // The replies with the among-digits flag set.
            BondWireTest.GOLDEN_BOND_AMONG_DIGITS,
            NpLevelWireTest.GOLDEN_NP_AMONG_DIGITS,
            SkillLevelWireTest.GOLDEN_SKILL_AMONG_DIGITS,
        )) {
            for (kind in WeeklyCrop.entries) {
                val read = WeeklyWire.decode(other, kind, 0.milliseconds)
                assertEquals(EngineWeeklyField.Unknown(EngineWeeklyUnknownReason.EngineError), read.field, "${other.toList()}")
                assertTrue(read.detail!!.startsWith("malformed engine reply: magic"), read.detail)
            }
        }
    }

    @Test fun `an answer without a finite confidence is an engine error, an unknown's count as absent`() {
        for (bits in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY).map { it.toRawBits() }) {
            for (index in listOf(4, 5)) isEngineError(GOLDEN_WEEKLY_AP.copyOf().also { it[index] = bits }, WeeklyCrop.PanelAp)
            isEngineError(GOLDEN_WEEKLY_TEXT.copyOf().also { it[4] = bits }, WeeklyCrop.Name)
            val noWeakest = WeeklyWire.decode(GOLDEN_WEEKLY_TEXT.copyOf().also { it[5] = bits }, WeeklyCrop.Spot, 0.milliseconds)
            assertEquals(EngineWeeklyField.Text, noWeakest.field)
            assertNull(noWeakest.weakest)
        }
        val unknown = GOLDEN_WEEKLY_UNKNOWN.copyOf().also {
            it[4] = Float.POSITIVE_INFINITY.toRawBits()
            it[5] = Float.NEGATIVE_INFINITY.toRawBits()
        }
        val read = WeeklyWire.decode(unknown, WeeklyCrop.PanelAp, 0.milliseconds)
        assertEquals(EngineWeeklyField.Unknown(EngineWeeklyUnknownReason.Format), read.field)
        assertNull(read.confidence)
        assertNull(read.weakest)
    }

    /**
     * native/fga-ffi/src/score_engine/wire-codes.txt (kinds weekly_reason, weekly_layout, weekly_crop, weekly_candidate),
     * which weekly_wire.rs's test reads too.
     */
    @Test fun `codes match the table shared with weekly_wire_rs`() {
        val table = File(System.getProperty("fga.scoreWireCodes")!!).readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.trim().split(' ', limit = 3) }
        fun camel(name: String) = name.split('_').joinToString("") { part -> part.replaceFirstChar { it.uppercase() } }
        val reasons = table.filter { it[0] == "weekly_reason" }
        assertEquals(WeeklyWire.REASONS.size, reasons.size)
        val readerReasons = EngineWeeklyUnknownReason.entries.toSet() -
            setOf(EngineWeeklyUnknownReason.EngineError, EngineWeeklyUnknownReason.Unavailable)
        assertEquals(readerReasons, WeeklyWire.REASONS.toSet())
        for ((_, name, code) in reasons) {
            val reason = EngineWeeklyUnknownReason.valueOf(camel(name))
            assertEquals(reason, WeeklyWire.REASONS[code.toInt() - 1], name)
            assertEquals(EngineWeeklyField.Unknown(reason), WeeklyWire.decode(reply(-1, code.toInt()), WeeklyCrop.Name, 0.milliseconds).field, name)
        }
        val crops = table.filter { it[0] == "weekly_crop" }.associate { camel(it[1]) to it[2].toInt() }
        assertEquals(WeeklyCrop.entries.associate { it.name to it.code }, crops)
        fun number(text: String) = if (text.startsWith("0x")) text.removePrefix("0x").toLong(16).toInt() else text.toInt()
        val layout = table.filter { it[0] == "weekly_layout" }.associate { it[1] to number(it[2]) }
        assertEquals(
            mapOf("magic" to WeeklyWire.MAGIC, "header_len" to WeeklyWire.HEADER_LEN, "flags_index" to WeeklyWire.FLAGS_INDEX,
                "candidates" to WeeklyWire.CANDIDATES),
            layout,
        )
        val candidates = table.filter { it[0] == "weekly_candidate" }.associate { it[1] to it[2].toInt() }
        assertEquals(mapOf("blank" to EngineCandidate.BLANK, "other" to EngineCandidate.OTHER), candidates)
    }

    @Test fun `a gift box count reply is an engine error for this parser`() {
        for (reply in listOf(GiftCountWireTest.GOLDEN_GIFT_COUNT, GiftCountWireTest.GOLDEN_GIFT_AMONG_DIGITS, GiftCountWireTest.GOLDEN_GIFT_UNKNOWN)) {
            for (kind in WeeklyCrop.entries) isEngineError(reply, kind)
        }
    }
}
