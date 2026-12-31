package io.github.fate_grand_automata.ui.account

import io.github.fate_grand_automata.capture.archive.ArchiveBond
import io.github.fate_grand_automata.capture.archive.ArchiveDay
import io.github.fate_grand_automata.capture.archive.ArchiveDetail
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ArchiveReportSourceTest {
    private val day = ArchiveDay(
        "2026-12-30",
        100,
        mapOf("level" to 135L),
        mapOf(999L to 29L),
        mapOf(91L to 11L),
        mapOf(42L to ArchiveBond(111L, 3L)),
    )
    private val previous = day.copy(date = "2026-12-29", savedAt = 45, values = mapOf("level" to 134L))

    @Test fun aRefreshKeepsOneValuePerGameDayAndOnlyTheRequestedDetails() {
        val old = day.copy(savedAt = 99, values = mapOf("level" to 132L), items = null)
        val rows = listOf(previous, old)
        val item = ArchiveSelection(ArchiveDetail.Items, "2026-12-29", "2026-12-30").overlay(rows, day)
        assertEquals(2, item.size)
        assertEquals(135L, item.last().values["level"])
        assertEquals(29L, item.last().items?.get(999L))
        assertEquals(11L, item.last().coins?.get(91L))
        assertNull(item.last().bonds)
        val outside = ArchiveSelection(ArchiveDetail.Bonds, null, "2026-12-29").overlay(rows, day)
        assertNull(outside.last().bonds)
        assertNull(outside.last().items)
        assertNull(outside.last().coins)
        val bonds = ArchiveSelection(ArchiveDetail.Bonds, null, null).overlay(listOf(previous), day)
        assertEquals(111L, bonds.last().bonds?.get(42L)?.points)
        assertNull(bonds.last().items)
        assertNull(bonds.last().coins)
    }

    @Test fun theLiveDaySupportsSimultaneousItemCoinAndBondComparisons() {
        val selection = ArchiveSelection(ArchiveDetail.Both, previous.date, day.date)
        assertEquals(day, selection.overlay(emptyList(), day).single())
        val missing = day.copy(items = null, coins = null)
        assertEquals(day, selection.overlay(listOf(day), missing).single())
        val newer = missing.copy(savedAt = 101)
        assertEquals(newer, selection.overlay(listOf(day), newer).single())
    }

    @Test fun staleLiveValuesAndAbsentMeasurementsDoNotReplaceRecordedDetails() {
        val selection = ArchiveSelection(ArchiveDetail.Items, null, null)
        val original = listOf(day)
        assertEquals(original, selection.overlay(original, null))
        assertEquals(original, selection.overlay(original, day.copy(savedAt = 98, items = null)))
        assertEquals(day.items, selection.overlay(original, day.copy(items = null)).last().items)
        assertNull(selection.overlay(original, day.copy(savedAt = 105, items = null)).last().items)
        val summary = ArchiveSelection().overlay(emptyList(), day).single()
        assertNull(summary.bonds)
        assertNull(summary.items)
        assertEquals(day.values, summary.values)
    }
}
