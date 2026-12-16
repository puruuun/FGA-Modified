package io.github.fate_grand_automata.ui.home

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompactCountTest {
    private val samples = listOf(0L, 9_999L, 10_000L, 12_345_678L, 2_130_000_000L)

    private fun all(language: String) = samples.map { compactCount(it, language) }

    @Test
    fun koreanUsesManAndEok() {
        assertEquals(listOf("0", "9,999", "1만", "1,234만", "21.3억"), all("ko"))
    }

    @Test
    fun japaneseUsesManAndOku() {
        assertEquals(listOf("0", "9,999", "1万", "1,234万", "21.3億"), all("ja"))
    }

    @Test
    fun englishUsesKMAndB() {
        assertEquals(listOf("0", "9,999", "10K", "12.3M", "2.13B"), all("en"))
        assertEquals("999K", compactCount(999_999, "en"))
        assertEquals("1M", compactCount(1_000_000, "en"))
        assertEquals("123M", compactCount(123_456_789, "en"))
    }

    @Test
    fun anUnknownLanguageFallsBackToEnglishUnits() {
        assertEquals("12.3M", compactCount(12_345_678, "de"))
    }

    @Test
    fun eokDropsAZeroDecimalAndTruncatesTheRest() {
        assertEquals("20억", compactCount(2_000_000_000, "ko"))
        assertEquals("1.2억", compactCount(129_999_999, "ko"))
        assertEquals("9,999만", compactCount(99_999_999, "ko"))
    }

    @Test
    fun negativeValuesKeepTheirSign() {
        assertEquals("-1,234만", compactCount(-12_345_678, "ko"))
        assertEquals("-9,999", compactCount(-9_999, "en"))
    }

    @Test
    fun quickPointsAndHugeCountsUseCompactUnitsOthersDoNot() {
        assertTrue(usesCompactUnits("1", 5))
        assertTrue(usesCompactUnits("6001", 100_000_000))
        assertTrue(usesCompactUnits("6001", -100_000_000))
        assertFalse(usesCompactUnits("6001", 99_999_999))
        assertFalse(usesCompactUnits("2", null))
    }
}
