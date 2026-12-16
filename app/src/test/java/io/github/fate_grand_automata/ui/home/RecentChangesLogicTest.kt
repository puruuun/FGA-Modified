package io.github.fate_grand_automata.ui.home

import io.github.fate_grand_automata.capture.DailyChange
import io.github.fate_grand_automata.capture.DailyChanges
import io.github.fate_grand_automata.capture.fruits
import io.github.fate_grand_automata.capture.resources
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecentChangesLogicTest {
    private fun changes(days: Int, base: String?, change: Long? = 5) = DailyChanges(
        days = days,
        baseDate = base,
        items = listOf(DailyChange("2", 100, change), DailyChange("100", 3, change)),
        servants = listOf(DailyChange("owned", 10, change)),
    )

    @Test
    fun aRiseIsUp() = assertEquals(ChangeMarker.Up, changeMarker(1))

    @Test
    fun aFallIsDown() = assertEquals(ChangeMarker.Down, changeMarker(-1))

    @Test
    fun zeroIsSame() = assertEquals(ChangeMarker.Same, changeMarker(0))

    @Test
    fun anUnknownChangeIsUnknown() = assertEquals(ChangeMarker.Unknown, changeMarker(null))

    @Test
    fun theTitleFollowsThePeriodWhenTheBaseRowIsThere() {
        val view = recentChangesView(7, changes(7, "2026-12-07"))
        assertEquals(7, view.titleDays)
        assertFalse(view.collecting)
        assertEquals(5L, view.changes.resources.single().change)
    }

    @Test
    fun theTitleShowsTheRecordedDaysWhenTheOlderRowIsMissing() {
        val view = recentChangesView(30, changes(12, "2026-12-02"))
        assertEquals(12, view.titleDays)
        assertFalse(view.collecting)
        assertEquals(5L, view.changes.fruits.single().change)
    }

    @Test
    fun whenTheOldestRowIsTodayTheTitleKeepsThePeriodAndChangesAreHidden() {
        val view = recentChangesView(7, changes(0, "2026-12-14", change = 0))
        assertEquals(7, view.titleDays)
        assertTrue(view.collecting)
        assertNull(view.changes.resources.single().change)
        assertNull(view.changes.fruits.single().change)
        assertNull(view.changes.servants.single().change)
        assertEquals(100L, view.changes.resources.single().current)
    }

    @Test
    fun theDefaultSelectionIsTodaysVisibleRowsInOrder() {
        assertEquals(listOf("2", "16", "4001", "1", "100", "101", "104", "102"), HOME_DEFAULT_ITEM_KEYS)
        assertEquals(HOME_DEFAULT_ITEM_KEYS, homeItemKeys(""))
    }

    @Test
    fun aStoredSelectionKeepsItsOrderAndAnEmptyOneStaysEmpty() {
        assertEquals(listOf("teapots", "2", "6001"), homeItemKeys("teapots,2,6001"))
        assertEquals(emptyList(), homeItemKeys("-"))
    }

    @Test
    fun theViewKeepsEverySelectedRowIncludingTheOnesHiddenByDefault() {
        val all = listOf("2", "teapots", "49", "3", "6001").map { DailyChange(it, 1, 1) }
        val view = recentChangesView(7, changes(7, "2026-12-07").copy(items = all))
        assertEquals(listOf("2", "teapots", "49", "3", "6001"), view.changes.items.map { it.key })
    }

    @Test
    fun withoutAnyRowThereAreNoValuesAndTheNoticeShows() {
        val view = recentChangesView(7, DailyChanges(7, null, emptyList(), emptyList()))
        assertTrue(view.collecting)
        assertEquals(7, view.titleDays)
        assertFalse(view.hasValues())
    }
}
