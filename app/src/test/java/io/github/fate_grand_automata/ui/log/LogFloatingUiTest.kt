package io.github.fate_grand_automata.ui.log

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.espresso.Espresso
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "en-w360dp-h800dp-hdpi")
class LogFloatingUiTest {
    private val rule = createComposeRule()

    @get:Rule val rules = screenshotRules(rule)
    private val a = battleLogFixture("a").copy(endedAt = 3)
    private val b = battleLogFixture("b").copy(endedAt = 2)
    private val c = battleLogFixture("c").copy(endedAt = 1)

    private fun show(
        entries: List<io.github.fate_grand_automata.battlelog.BattleLogEntry> = listOf(a, b, c),
        deleted: MutableList<String> = mutableListOf(),
        onClear: () -> Unit = {},
    ) = rule.setContent {
        FGATheme(darkTheme = false) { LogScreenContent(entries, deleted::add, onClear) }
    }

    @Test fun thereIsNoHeadingAndNoDeleteButton() {
        show()
        rule.onNodeWithText("Log").assertDoesNotExist()
        rule.onNodeWithText("Delete").assertDoesNotExist()
        rule.onAllNodesWithContentDescription("Delete").assertCountEquals(0)
        rule.onNodeWithTag("log-card:a").assertIsDisplayed()
    }

    @Test fun theFilterButtonOpensTheDialog() {
        show()
        rule.onNodeWithTag("log-filter-reset").assertDoesNotExist()
        rule.onNodeWithTag("log-filter-button").performClick()
        rule.onNodeWithTag("log-filter-reset").assertIsDisplayed()
    }

    @Test fun theDotShowsOnlyWhileAFilterIsActiveAndNoSummaryTextAppears() {
        show()
        rule.onNodeWithTag("log-filter-active", useUnmergedTree = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Filter logs").assertExists()
        rule.onNodeWithTag("log-filter-button").performClick()
        rule.onNodeWithText("Today").performScrollTo().performClick()
        rule.onNodeWithText("Apply").performClick()
        rule.onNodeWithTag("log-filter-active", useUnmergedTree = true).assertExists()
        rule.onNodeWithContentDescription("Filter logs (filter on)").assertExists()
        rule.onNodeWithTag("log-filter-summary").assertDoesNotExist()
        rule.onNode(androidx.compose.ui.test.hasText("Today")).assertDoesNotExist()
    }

    @Test fun longPressEntersDeleteModeWithThatRowSelected() {
        show()
        rule.onNodeWithTag("log-delete-bar").assertDoesNotExist()
        rule.longPressCard("log-card:b")
        rule.onNodeWithTag("log-delete-bar").assertIsDisplayed()
        rule.onNodeWithTag("log-card:b").assertIsSelected()
        rule.onNodeWithTag("log-card:a").assertIsNotSelected()
        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rule.onNodeWithTag("log-filter-button").assertDoesNotExist()
        rule.onNodeWithText("Delete selected").assertIsEnabled()
    }

    @Test fun tapTogglesRowsInDeleteModeInsteadOfOpeningThem() {
        show()
        rule.longPressCard("log-card:b")
        rule.onNodeWithTag("log-card:a").performClick()
        rule.onNodeWithTag("log-card:a").assertIsSelected()
        rule.onNodeWithText("2 selected").assertIsDisplayed()
        rule.onNodeWithTag("log-card:b").performClick()
        rule.onNodeWithTag("log-card:b").assertIsNotSelected()
        rule.onNodeWithText("Delete selected").assertIsEnabled()
        rule.onNodeWithTag("log-card:a").performClick()
        rule.onNodeWithText("0 selected").assertIsDisplayed()
        rule.onNodeWithText("Delete selected").assertIsNotEnabled()
        rule.onNodeWithText("Battle detail").assertDoesNotExist()
    }

    @Test fun deleteSelectedRemovesOnlyTheSelectedRowsAfterConfirmation() {
        val deleted = mutableListOf<String>()
        show(deleted = deleted)
        rule.longPressCard("log-card:a")
        rule.onNodeWithTag("log-card:c").performClick()
        rule.onNodeWithText("Delete selected").performClick()
        assertTrue(deleted.isEmpty())
        rule.onNodeWithText("Delete 2 selected records?").assertIsDisplayed()
        rule.onNode(
            androidx.compose.ui.test.hasText("Delete") and androidx.compose.ui.test.hasClickAction(),
        ).performClick()
        assertEquals(setOf("a", "c"), deleted.toSet())
        rule.onNodeWithTag("log-delete-bar").assertDoesNotExist()
        rule.onNodeWithTag("log-filter-button").assertIsDisplayed()
    }

    @Test fun deleteAllAsksFirstThenClears() {
        var clears = 0
        show(onClear = { clears++ })
        rule.longPressCard("log-card:a")
        rule.onNodeWithText("Delete all").performClick()
        rule.onNodeWithText("Delete all records?").assertIsDisplayed()
        rule.onAllNodesWithText("Cancel").onLast().performClick()
        assertEquals(0, clears)
        rule.onNodeWithText("Delete all").performClick()
        rule.onNode(
            androidx.compose.ui.test.hasText("Delete") and androidx.compose.ui.test.hasClickAction(),
        ).performClick()
        assertEquals(1, clears)
        rule.onNodeWithTag("log-delete-bar").assertDoesNotExist()
    }

    @Test fun cancelButtonAndBackLeaveDeleteMode() {
        show()
        rule.longPressCard("log-card:a")
        rule.onNodeWithTag("log-delete-cancel").performClick()
        rule.onNodeWithTag("log-delete-bar").assertDoesNotExist()
        rule.onNodeWithTag("log-card:a").assertIsNotSelected()
        rule.longPressCard("log-card:a")
        rule.onNodeWithTag("log-delete-bar").assertIsDisplayed()
        rule.runOnUiThread { Espresso.pressBack() }
        rule.waitForIdle()
        rule.onNodeWithTag("log-delete-bar").assertDoesNotExist()
        rule.onNodeWithTag("log-filter-button").assertIsDisplayed()
    }

    @Test fun theLastEntryScrollsClearOfTheFloatingButton() {
        val many = (0 until 20).map { battleLogFixture("e%02d".format(it)).copy(endedAt = (100 - it).toLong()) }
        show(entries = many)
        rule.onNodeWithTag("log-list").performScrollToIndex(19)
        rule.waitForIdle()
        val last = rule.onNodeWithTag("log-card:e19").fetchSemanticsNode().boundsInRoot
        val button = rule.onNodeWithTag("log-filter-button").fetchSemanticsNode().boundsInRoot
        assertTrue("last ${last.bottom} button ${button.top}", last.bottom <= button.top)
    }
}
