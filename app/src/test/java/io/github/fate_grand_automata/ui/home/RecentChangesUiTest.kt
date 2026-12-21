package io.github.fate_grand_automata.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.capture.DailyChange
import io.github.fate_grand_automata.capture.DailyChanges
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en")
class RecentChangesUiTest {
    private val composeRule = createComposeRule()

    @get:Rule val rules = screenshotRules(composeRule)

    private val accounts = listOf(ChangesAccount("a", "Master A", 1), ChangesAccount("b", "Master B", 1))

    private fun changes(stone: Long) = DailyChanges(
        days = 7,
        baseDate = "2026-12-07",
        items = listOf(
            DailyChange("2", stone, 30),
            DailyChange("16", 50, -5),
            DailyChange("4001", 3, 0),
            DailyChange("1", 5000, null),
            DailyChange("100", 12, 2),
            DailyChange("101", 5, 0),
            DailyChange("104", 7, -1),
        ),
        servants = listOf(
            DailyChange("allNp", 900, 4),
            DailyChange("bondSum", 2840, 12),
            DailyChange("itemTotal", 3200, -7),
        ),
    )

    private val empty = DailyChanges(7, null, emptyList(), emptyList())

    private fun show(
        accounts: List<ChangesAccount>,
        period: Int = 7,
        onSelect: (String) -> Unit = {},
        names: GameNameMap = GameNameMap(),
        width: Int? = null,
        changes: (String) -> DailyChanges?,
    ) = composeRule.also {
        width?.let { org.robolectric.RuntimeEnvironment.setQualifiers("en-w${it}dp-h900dp") }
    }.setContent {
        FGATheme {
            var selected by remember { mutableStateOf(accounts.firstOrNull()?.id.orEmpty()) }
            RecentChangesBlockContent(
                accounts = accounts,
                selectedId = selected,
                onSelect = {
                    selected = it
                    onSelect(it)
                },
                period = period,
                changes = changes(selected),
                names = names,
            )
        }
    }

    @Test
    fun theBlockIsHiddenWithoutCaptureAccounts() {
        show(emptyList()) { changes(1000) }
        composeRule.onNodeWithTag(CHANGES_BLOCK_TAG).assertDoesNotExist()
        composeRule.onNodeWithText("Recent changes").assertDoesNotExist()
    }

    @Test
    fun theBlockWaitsForTheChanges() {
        show(accounts.take(1)) { null }
        composeRule.onNodeWithTag(CHANGES_BLOCK_TAG).assertDoesNotExist()
    }

    @Test
    fun withoutRowsTheBlockShowsOnlyTheTitle() {
        show(accounts.take(1)) { empty }
        composeRule.onNodeWithText("Recent changes").assertIsDisplayed()
        composeRule.onNodeWithText("Records are building up. Changes will appear from the next game day.")
            .assertDoesNotExist()
    }

    @Test
    fun withRowsTheTitleIsRecentChanges() {
        show(accounts.take(1)) { changes(1000) }
        composeRule.onNodeWithText("Recent changes").assertIsDisplayed()
    }

    @Test
    fun theTitleCarriesNoDayCount() {
        show(accounts.take(1), period = 30) { changes(1000).copy(days = 9) }
        composeRule.onNodeWithText("Recent changes").assertIsDisplayed()
        composeRule.onNodeWithText("Changes in the last 9 days").assertDoesNotExist()
    }

    @Test
    fun oneAccountShowsNoChips() {
        show(accounts.take(1)) { changes(1000) }
        composeRule.onNodeWithTag(changesAccountTag("a")).assertDoesNotExist()
    }

    @Test
    fun theChipsSwitchBetweenAccountsWithoutMergingTheirValues() {
        val picked = mutableListOf<String>()
        show(accounts, onSelect = { picked += it }, changes = { id -> changes(if (id == "a") 1111 else 2222) })
        composeRule.onNodeWithText("1,111").assertIsDisplayed()
        composeRule.onNodeWithTag(changesAccountTag("b")).performClick()
        composeRule.onNodeWithText("2,222").assertIsDisplayed()
        composeRule.onNodeWithText("1,111").assertDoesNotExist()
        assertEquals(listOf("b"), picked)
    }

    private fun description(tag: String) = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        .config[SemanticsProperties.ContentDescription].single()

    @Test
    fun theMarkersTellRiseFallAndNoChangeApart() {
        show(accounts.take(1)) { changes(1000) }
        composeRule.onNodeWithTag(changesMarkTag("2"), useUnmergedTree = true).assertIsDisplayed()
        assertEquals("Up 30", description(changesMarkTag("2")))
        assertEquals("Down 5", description(changesMarkTag("16")))
        assertEquals("No change", description(changesMarkTag("4001")))
        assertEquals("Change unknown", description(changesMarkTag("1")))
        assertEquals("Down 1", description(changesMarkTag("104")))
        assertEquals("Up 4", description(changesMarkTag("allNp")))
        assertEquals("Down 7", description(changesMarkTag("itemTotal")))
        composeRule.onNodeWithTag(changesMarkTag("2"), useUnmergedTree = true).assertTextContains("▲ 30")
        composeRule.onNodeWithTag(changesMarkTag("16"), useUnmergedTree = true).assertTextContains("▼ 5")
        composeRule.onNodeWithTag(changesMarkTag("4001"), useUnmergedTree = true).assertTextContains("–")
    }

    private fun bounds(key: String) = composeRule.onNodeWithTag(changesItemTag(key)).fetchSemanticsNode().boundsInRoot

    private val keys = listOf("2", "16", "4001", "1", "100", "101", "104")

    private fun assertRows(perRow: Int) {
        assertTrue(keys.size > perRow)
        keys.forEach { composeRule.onNodeWithTag(changesItemTag(it)).assertExists() }
        keys.chunked(perRow).forEach { row ->
            row.zipWithNext().forEach { (a, b) ->
                assertEquals(bounds(a).top, bounds(b).top, 0.5f)
                assertTrue(bounds(a).left < bounds(b).left)
            }
        }
        keys.chunked(perRow).map { bounds(it.first()).top }.zipWithNext().forEach { (a, b) -> assertTrue(a < b) }
        assertEquals(bounds(keys[0]).left, bounds(keys[perRow]).left, 0.5f)
    }

    private fun cellsInTheFirstRow() = keys.count { bounds(it).top == bounds(keys[0]).top }

    @Test
    fun theItemsAreFourCellsPerRowInTheGivenOrderAtFourFortyDp() {
        show(accounts.take(1), width = 440) { changes(1000) }
        assertRows(4)
    }

    @Test
    fun theItemsAreThreeCellsPerRowOnAPhoneWidth() {
        show(accounts.take(1), width = 360) { changes(1000) }
        assertRows(3)
    }

    @Test
    fun theItemsAreTwoCellsPerRowOnANarrowBlock() {
        show(accounts.take(1), width = 280) { changes(1000) }
        assertRows(2)
    }

    @Test
    fun aWideBlockPutsAllTheItemsInOneRow() {
        show(accounts.take(1), width = 1280) { changes(1000) }
        assertEquals(keys.size, cellsInTheFirstRow())
    }

    @Test
    fun theColumnCountGrowsWithTheWidthInStepsOfAHundredAndEightDp() {
        assertEquals(2, changeColumns(100.dp))
        assertEquals(2, changeColumns(216.dp))
        assertEquals(2, changeColumns(315.dp))
        assertEquals(3, changeColumns(316.dp))
        assertEquals(3, changeColumns(324.dp))
        assertEquals(4, changeColumns(432.dp))
        assertEquals(5, changeColumns(540.dp))
        assertEquals(11, changeColumns(1248.dp))
    }

    @Test
    fun theCountAndChangeStartRightAfterTheIconSideInsteadOfTheCellEdge() {
        show(accounts.take(1), width = 1280) { changes(1000) }
        val cell = bounds("2")
        val count = composeRule.onNodeWithText("1,000", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val mark = composeRule.onNodeWithTag(
            changesMarkTag("2"),
            useUnmergedTree = true,
        ).fetchSemanticsNode().boundsInRoot
        assertEquals(count.left, mark.left, 0.5f)
        assertTrue(count.right < cell.left + cell.width * 0.6f)
    }

    @Test
    fun anOddLastCellKeepsTheColumnWidth() {
        show(accounts.take(1), width = 440) { changes(1000) }
        assertEquals(bounds("100").width, bounds("104").width, 0.5f)
        assertEquals(bounds("100").left, bounds("2").left, 0.5f)
    }

    @Test
    fun servantsStayAtTheBottomAndBelowTheItems() {
        show(accounts.take(1)) { changes(1000) }
        listOf("allNp", "bondSum", "itemTotal").forEach {
            composeRule.onNodeWithTag(changesServantTag(it)).assertExists()
        }
        composeRule.onNodeWithText("Total bond level").assertIsDisplayed()
        composeRule.onNodeWithText("Items").assertIsDisplayed()
        composeRule.onNodeWithTag(changesServantTag("owned")).assertDoesNotExist()
        composeRule.onNodeWithTag(changesServantTag("star5Np")).assertDoesNotExist()
        val servants = composeRule.onNodeWithTag(changesServantTag("allNp")).fetchSemanticsNode().boundsInRoot
        assertTrue(servants.top >= bounds("104").bottom)
    }

    @Test
    fun aCellWithoutAnIconShowsTheItemNameAndALongPressShowsItAgain() {
        val names = GameNameMap(items = mapOf(6001L to "Gem of Saber"))
        val data = DailyChanges(7, "2026-12-07", listOf(DailyChange("6001", 4, 1)), emptyList())
        show(accounts.take(1), names = names) { data }
        composeRule.onAllNodesWithText("Gem of Saber").assertCountEquals(1)
        composeRule.onNodeWithTag(changesItemTag("6001")).performTouchInput { longClick() }
        composeRule.waitUntil(3_000) { composeRule.onAllNodesWithText("Gem of Saber").fetchSemanticsNodes().size == 2 }
    }

    @Test
    fun theTeapotCellUsesTheTeapotName() {
        val data =
            DailyChanges(7, "2026-12-07", listOf(DailyChange("teapots", 120, 4)), emptyList(), teapotIcon = 94065901)
        show(accounts.take(1)) { data }
        composeRule.onNodeWithText("Teapots").assertIsDisplayed()
    }

    @Test
    fun quickPointsAndHugeCountsUseCompactUnitsForTheCountAndTheChange() {
        val data = DailyChanges(
            7,
            "2026-12-07",
            listOf(
                DailyChange("1", 123_456_789, 4_000_000),
                DailyChange("6001", 250_000_000, -12_345_678),
                DailyChange("6002", 5_000_000, 20_000),
            ),
            emptyList(),
        )
        show(accounts.take(1)) { data }
        composeRule.onNodeWithTag(changesItemTag("1")).assertTextContains("123M", substring = true)
        composeRule.onNodeWithTag(changesMarkTag("1"), useUnmergedTree = true).assertTextContains("▲ 4M")
        composeRule.onNodeWithTag(changesItemTag("6001")).assertTextContains("250M", substring = true)
        composeRule.onNodeWithTag(changesMarkTag("6001"), useUnmergedTree = true).assertTextContains("▼ 12.3M")
        composeRule.onNodeWithTag(changesItemTag("6002")).assertTextContains("5,000,000", substring = true)
        composeRule.onNodeWithTag(changesMarkTag("6002"), useUnmergedTree = true).assertTextContains("▲ 20,000")
    }

    @Test
    fun noRowOfTheOldLayoutIsLeftAndNoHandDrawnIconsExist() {
        show(accounts.take(1)) { changes(1000) }
        composeRule.onNodeWithTag("home-changes-resource:2").assertDoesNotExist()
        composeRule.onNodeWithTag("home-changes-icon:2", useUnmergedTree = true).assertDoesNotExist()
    }
}
