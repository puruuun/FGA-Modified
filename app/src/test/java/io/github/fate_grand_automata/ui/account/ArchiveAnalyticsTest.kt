package io.github.fate_grand_automata.ui.account

import io.github.fate_grand_automata.capture.AtlasBasic
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.InventoryGroup
import io.github.fate_grand_automata.capture.archive.ArchiveBond
import io.github.fate_grand_automata.capture.archive.ArchiveDay
import io.github.fate_grand_automata.capture.archive.fruitRecovery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArchiveAnalyticsTest {
    @Test fun aCalendarYearBoundaryIncludesTheYearOnBothEndsAndReusesBuckets() {
        val range = ArchiveWindow(listOf(day("2025-12-31", 2), day("2026-12-31", 4)), null, null)
        assertEquals("2025.12.31", range.label(range.from))
        assertEquals("2026.12.31", range.label(range.to))
        assertEquals(13, range.slots(Interval.Month).size)
        org.junit.Assert.assertSame(range.slots(Interval.Month), range.slots(Interval.Month))
        assertEquals("12.31", ArchiveWindow(listOf(day("2026-12-31", 2)), null, null).label(range.to))
    }

    @Test fun appleRatesUseRecordedCapAndRespectUnknowns() {
        assertEquals(286L, fruitRecovery(100, 2, 143))
        assertEquals(144L, fruitRecovery(101, 2, 143))
        assertEquals(80L, fruitRecovery(104, 2, null))
        assertEquals(20L, fruitRecovery(102, 2, null))
        assertEquals(0L, fruitRecovery(101, 0, null))
        assertNull(fruitRecovery(100, 2, null))
        assertNull(fruitRecovery(102, null, 150))
        assertNull(fruitRecovery(101, -1, 150))
        assertNull(fruitRecovery(102, Long.MAX_VALUE, 150))
    }
    private fun day(date: String, count: Long?) = ArchiveDay(
        date,
        0,
        emptyMap(),
        count?.let {
            if (it ==
                0L
            ) {
                emptyMap()
            } else {
                mapOf(99L to it)
            }
        },
    )
    private val days =
        listOf(
            day("2024-02-28", 6),
            day("2024-02-29", 0),
            day("2024-03-02", 7),
            day("2024-03-03", 7),
            day("2024-03-04", null),
        )
    private val window = ArchiveWindow(days, "2024-02-29", "2024-03-04")

    @Test fun missingTableAndCalendarGapDifferFromKnownZero() {
        val stock = window.series("i99", Interval.Day, false)
        assertEquals(listOf(0L, null, 7L, 7L, null), stock)
        assertEquals(listOf(-6L, null, null, 0L, null), window.series("i99", Interval.Day, true))
        assertNull(window.delta("i99"))
        assertEquals("2024-02-28", window.baseline)
    }

    @Test fun calendarGroupsEndSundayOrMonthEndAndUsePriorDay() {
        assertEquals(listOf(1L, null), window.series("i99", Interval.Week, true))
        assertEquals(listOf(-6L, null), window.series("i99", Interval.Month, true))
        assertNull(ArchiveWindow(days.take(1), null, null).delta("i99"))
        assertEquals(1L, ArchiveWindow(days.dropLast(1), null, null).delta("i99"))
    }

    @Test fun classTotalsRespectFirstSightingsAndGapsInKnownMembers() {
        val first = 1L to ArchiveBond(10, 3, "saber")
        val second = 2L to ArchiveBond(5, 1, "saber")
        val other = 3L to ArchiveBond(20, 2, "caster")
        val rows = listOf(
            days[0].copy(bonds = mapOf(first, other)),
            days[1].copy(bonds = mapOf(first, second, other)),
            day("2024-03-01", null).copy(bonds = mapOf(first, other)),
            days[2].copy(bonds = mapOf(first, second, other)),
        )
        val data = ArchiveWindow(rows, null, null)
        assertEquals(listOf(10L, 15L, null, 15L), data.series("b:saber", Interval.Day, false))
        assertEquals(listOf(3L, 4L, null, 4L), data.series("r:saber", Interval.Day, false))
        assertEquals(listOf(null, 5L, null, null), data.series("b:saber", Interval.Day, true))
        assertEquals(listOf(null, 5L, null, 5L), data.series("s2", Interval.Day, false))
        assertEquals(List(4) { 20L }, data.series("b:caster", Interval.Day, false))
    }

    @Test fun servantAndCoinUseSeparateIdentities() {
        val d = days.first().copy(
            coins = mapOf(1L to 30L),
            bonds = mapOf(
                1L to ArchiveBond(10, 3, "saber"),
                2L to ArchiveBond(null, 1, "saber"),
            ),
        )
        val data = ArchiveWindow(listOf(d), null, null, GameNameMap())
        assertEquals(30L, data.end("c1"))
        assertEquals(10L, data.end("s1"))
        assertNull(data.end("s3"))
        assertEquals(4L, data.end("r:saber"))
        assertNull(data.end("b:saber"))
    }

    @Test fun categoryIndexIncludesSpentEventItemsAndSeparateServantCoins() {
        val names = GameNameMap(
            itemData = mapOf(
                6999L to AtlasBasic(6999, type = "skillLvUp"),
                6001L to AtlasBasic(6001, type = "skillLvUp"),
                6510L to AtlasBasic(6510, type = "skillLvUp"),
                7003L to AtlasBasic(7003, type = "tdLvUp"),
                98019L to AtlasBasic(98019, type = "eventItem"),
            ),
        )
        val first = days.first().copy(
            items = names.itemData.keys.associateWith {
                3L
            } + (987L to 4L),
            coins = mapOf(12345L to 2L),
        )
        val last = days.last().copy(items = emptyMap(), coins = emptyMap())
        val data = ArchiveWindow(listOf(first, last), null, null, names)
        assertEquals(InventoryGroup.entries.toSet(), data.groups.keys)
        assertEquals(listOf("c12345"), data.groups[InventoryGroup.Coins])
        assertEquals(listOf("i98019"), data.groups[InventoryGroup.Event])
        assertEquals(-3L, data.delta("i98019"))
        assertEquals(-2L, data.delta("c12345"))
    }
}
