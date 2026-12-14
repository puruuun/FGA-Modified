package io.github.fate_grand_automata.ui.home

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HomeBlocksUiTest {
    private val composeRule = createComposeRule()

    @get:Rule val rules = screenshotRules(composeRule)

    private val now = 1_000_000L

    private fun event(id: Int, end: Long, start: Long = now - 100) =
        BasicEvent(id, "Event $id", "eventQuest", start, end, listOf(1))

    private fun show(state: HomeEventsState?, onOpen: (String, Int) -> Unit = { _, _ -> }) = composeRule.setContent {
        FGATheme { RunningEventsBlockContent(state, onOpen) }
    }

    @Test
    fun tappingARunningEventReportsServerAndId() {
        val taps = mutableListOf<Pair<String, Int>>()
        show(
            HomeEventsState(
                listOf(
                    EventColumn("KR", listOf(event(11, now + 5000)), null),
                    EventColumn("JP", listOf(event(22, now + 5000), event(23, now + 5000)), null),
                ),
                now,
            ),
        ) { server, id -> taps += server to id }
        composeRule.onNodeWithTag("home-event:JP:23").performClick()
        composeRule.onNodeWithTag("home-event:KR:11").performClick()
        assertEquals(listOf("JP" to 23, "KR" to 11), taps)
    }

    @Test
    fun nextEventRowCannotBeTapped() {
        var taps = 0
        show(HomeEventsState(listOf(EventColumn("KR", emptyList(), event(5, now + 9000, start = now + 100))), now)) {
                _,
                _,
            ->
            taps++
        }
        composeRule.onNodeWithTag("home-events-none:KR").assertIsDisplayed()
        composeRule.onNodeWithTag("home-next-event:KR").assertIsDisplayed()
        composeRule.onNodeWithTag("home-next-event:KR").assertHasNoClickAction().performClick()
        assertEquals(0, taps)
    }

    @Test
    fun runningEventShowsTimeLeft() {
        show(
            HomeEventsState(
                listOf(
                    EventColumn(
                        "KR",
                        listOf(
                            event(1, now + 2 * SECONDS_PER_DAY + 4 * SECONDS_PER_HOUR),
                            event(2, now + SECONDS_PER_DAY),
                            event(3, now + SECONDS_PER_HOUR - 1),
                        ),
                        null,
                    ),
                ),
                now,
            ),
        )
        composeRule.onNodeWithTag("home-event-left:1", useUnmergedTree = true).assertTextEquals("2 days 4 hours left")
        composeRule.onNodeWithTag("home-event-left:2", useUnmergedTree = true).assertTextEquals("1 day left")
        composeRule.onNodeWithTag("home-event-left:3", useUnmergedTree = true).assertTextEquals("Less than 1 hour left")
    }

    @Test
    fun noColumnsHidesTheBlock() {
        show(HomeEventsState(emptyList(), now))
        composeRule.onAllNodesWithTag("home-events-column:KR").assertCountEquals(0)
        composeRule.onAllNodesWithTag("home-events-column:JP").assertCountEquals(0)
        composeRule.onNodeWithText("Running events").assertDoesNotExist()
    }

    @Test
    fun noStateHidesTheBlock() {
        show(null)
        composeRule.onNodeWithText("Running events").assertDoesNotExist()
    }

    @Test
    fun noEntriesHidesRecentRuns() {
        composeRule.setContent { FGATheme { RecentRunsBlockContent(null) } }
        composeRule.onNodeWithText("Recent runs").assertDoesNotExist()
        composeRule.onAllNodesWithTag("home-recent-runs").assertCountEquals(0)
    }

    @Test
    fun recentRunsShowCompletedCountAndStopReason() {
        val done = battleLogFixture(
            "done",
        ).copy(configName = "Farm", endedAt = 3_000_000, timesRan = 8, reasonKey = LIMIT_RUNS_KEY)
        val stopped = battleLogFixture(
            "stopped",
        ).copy(
            configName = "Daily",
            endedAt = 2_000_000,
            timesRan = 3,
            reasonKey = "abort",
            reasonText = "Stopped by user",
        )
        composeRule.setContent { FGATheme { RecentRunsBlockContent(recentRunsState(listOf(done, stopped))) } }
        composeRule.onNodeWithText("8 runs completed", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Stopped by user", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("1 session · 8 runs").assertIsDisplayed()
    }
}
