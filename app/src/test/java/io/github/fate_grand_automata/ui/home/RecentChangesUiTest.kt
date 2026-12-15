package io.github.fate_grand_automata.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.fate_grand_automata.capture.DailyChange
import io.github.fate_grand_automata.capture.DailyChanges
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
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
        resources = listOf(
            DailyChange("2", stone, 30),
            DailyChange("16", 50, -5),
            DailyChange("4001", 3, 0),
            DailyChange("teapots", 120, null),
            DailyChange("49", 80, 1),
            DailyChange("3", 900, 2),
            DailyChange("18", 40, 3),
            DailyChange("103", 15, 4),
            DailyChange("1", 5000, null),
        ),
        fruits = listOf(DailyChange("100", 12, 2), DailyChange("101", 5, 0), DailyChange("104", 7, -1)),
        servants = listOf(DailyChange("owned", 300, 1), DailyChange("star5Np", 200, 4), DailyChange("allNp", 900, 0)),
    )

    private val empty = DailyChanges(7, null, emptyList(), emptyList(), emptyList())

    private fun show(
        accounts: List<ChangesAccount>,
        period: Int = 7,
        onSelect: (String) -> Unit = {},
        changes: (String) -> DailyChanges?,
    ) = composeRule.setContent {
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
                names = GameNameMap(),
            )
        }
    }

    @Test
    fun theHomeResourcesAndApplesUseTheAppDrawnIcons() {
        show(accounts) { changes(1000) }
        listOf("2", "16", "4001", "100", "101", "104").forEach {
            composeRule.onNodeWithTag(changesIconTag(it), useUnmergedTree = true).assertExists()
        }
        composeRule.onNodeWithTag(changesIconTag("teapots"), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun theAppDrawnIconsCoverQuartzFragmentsTicketQpAndEachAppleColour() {
        listOf("2", "16", "4001", "1").forEach { assertEquals(null, homeResourceIcon(it)!!.tint) }
        assertEquals(GoldAppleTint, homeResourceIcon("100")!!.tint)
        assertEquals(SilverAppleTint, homeResourceIcon("101")!!.tint)
        assertEquals(BronzeAppleTint, homeResourceIcon("102")!!.tint)
        assertEquals(BlueAppleTint, homeResourceIcon("104")!!.tint)
        assertEquals(null, homeResourceIcon("teapots"))
        assertEquals(null, homeResourceIcon("6999"))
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

    private fun description(tag: String) = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
        .config[SemanticsProperties.ContentDescription].single()

    @Test
    fun theMarkersTellRiseFallAndNoChangeApart() {
        show(accounts.take(1)) { changes(1000) }
        composeRule.onNodeWithTag(changesMarkTag("2")).assertIsDisplayed()
        assertEquals("Up 30", description(changesMarkTag("2")))
        assertEquals("Down 5", description(changesMarkTag("16")))
        assertEquals("No change", description(changesMarkTag("4001")))
        assertEquals("Change unknown", description(changesMarkTag("1")))
        assertEquals("Down 1", description(changesMarkTag("104")))
        assertEquals("Up 4", description(changesMarkTag("star5Np")))
        composeRule.onNodeWithTag(changesMarkTag("2")).assertTextContains("▲ 30")
        composeRule.onNodeWithTag(changesMarkTag("16")).assertTextContains("▼ 5")
        composeRule.onNodeWithTag(changesMarkTag("4001")).assertTextContains("–")
    }

    @Test
    fun theFiveHiddenResourcesAreNotShownAndTheRestKeepTheirOrder() {
        show(accounts.take(1)) { changes(1000) }
        listOf("teapots", "49", "3", "18", "103").forEach {
            composeRule.onNodeWithTag(changesResourceTag(it)).assertDoesNotExist()
        }
        val tops = listOf("2", "16", "4001", "1").map {
            composeRule.onNodeWithTag(changesResourceTag(it)).fetchSemanticsNode().boundsInRoot.top
        }
        assertEquals(tops.sorted(), tops)
    }

    @Test
    fun resourcesFruitsAndServantsAreAllShown() {
        show(accounts.take(1)) { changes(1000) }
        listOf("2", "16", "4001", "1").forEach {
            composeRule.onNodeWithTag(changesResourceTag(it)).assertExists()
        }
        listOf("100", "101", "104").forEach { composeRule.onNodeWithTag(changesFruitTag(it)).assertExists() }
        listOf("owned", "star5Np", "allNp").forEach { composeRule.onNodeWithTag(changesServantTag(it)).assertExists() }
    }
}
