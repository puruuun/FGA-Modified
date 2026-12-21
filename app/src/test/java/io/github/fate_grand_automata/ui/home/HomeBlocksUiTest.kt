package io.github.fate_grand_automata.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.scripts.event.BasicEvent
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
    fun twoServersWithNoRunningAndNoNextEventShareOneLine() {
        show(HomeEventsState(listOf(EventColumn("KR", emptyList(), null), EventColumn("JP", emptyList(), null)), now))
        composeRule.onNodeWithTag("home-events-none-all").assertTextEquals("No running event · KR · JP")
        composeRule.onAllNodesWithTag("home-events-none:KR").assertCountEquals(0)
        composeRule.onAllNodesWithTag("home-events-none:JP").assertCountEquals(0)
        composeRule.onAllNodesWithTag("home-events-column:KR").assertCountEquals(0)
        composeRule.onAllNodesWithTag("home-events-column:JP").assertCountEquals(0)
    }

    @Test
    fun oneIdleServerNextToARunningOneKeepsItsOwnLine() {
        show(
            HomeEventsState(
                listOf(EventColumn("KR", listOf(event(1, now + 5000)), null), EventColumn("JP", emptyList(), null)),
                now,
            ),
        )
        composeRule.onAllNodesWithTag("home-events-none-all").assertCountEquals(0)
        composeRule.onNodeWithTag("home-events-none:JP").assertIsDisplayed()
        composeRule.onNodeWithTag("home-event:KR:1").assertIsDisplayed()
    }

    @Test
    fun aServerWithANextEventIsNotMergedIntoTheSharedLine() {
        val next = event(5, now + 9000, start = now + 100)
        show(HomeEventsState(listOf(EventColumn("KR", emptyList(), next), EventColumn("JP", emptyList(), null)), now))
        composeRule.onAllNodesWithTag("home-events-none-all").assertCountEquals(0)
        composeRule.onNodeWithTag("home-events-none:KR").assertIsDisplayed()
        composeRule.onNodeWithTag("home-next-event:KR").assertIsDisplayed()
        composeRule.onNodeWithTag("home-events-none:JP").assertIsDisplayed()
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
    fun aRunningEventShowsTitleThenTimeLeftBelowItWithNoDateLineAndNoServerLabel() {
        show(
            HomeEventsState(
                listOf(
                    EventColumn("KR", listOf(event(1, now + SECONDS_PER_DAY)), null),
                    EventColumn("JP", emptyList(), null),
                ),
                now,
            ),
        )
        composeRule.onNodeWithTag("home-event:KR:1", useUnmergedTree = true).assertIsDisplayed()
        val title = composeRule.onNodeWithText("Event 1", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val left = composeRule.onNodeWithTag("home-event-left:1", useUnmergedTree = true).fetchSemanticsNode()
            .boundsInRoot
        assertTrue(title.bottom <= left.top)
        assertTrue(left.left <= title.left + 1f)
        composeRule.onAllNodesWithText("~", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("· KR", substring = true).assertCountEquals(0)
        composeRule.onNodeWithTag("home-events-none:JP").assertIsDisplayed()
        composeRule.onAllNodesWithText("· JP", substring = true).assertCountEquals(1)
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
    fun recentRunsShowCompletedCountAndTheReasonExceptTheUserStop() {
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
        val state = recentRunsState(listOf(done, stopped))
        composeRule.setContent {
            FGATheme {
                RecentRunsBlockContent(state)
                TopScriptsBlockContent(state)
            }
        }
        composeRule.onNodeWithText("8 runs completed", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Stopped by user", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("1 session · 8 runs").assertIsDisplayed()
    }

    private fun showRuns(vararg entries: io.github.fate_grand_automata.battlelog.BattleLogEntry) {
        val state = recentRunsState(entries.toList())
        composeRule.setContent { FGATheme { RecentRunsBlockContent(state) } }
    }

    @Test
    fun aRunRowShowsCountAverageTurnsTimeAndApples() {
        showRuns(
            battleLogFixture("a").copy(
                timesRan = 12,
                averageTurnsPerRun = 3.46,
                totalTime = 3_725_000,
                timesRefilled = 2,
                gains = io.github.fate_grand_automata.scripts.capture.RunGains(
                    fruitUsed = mapOf(
                        100L to 3L,
                        101L to null,
                    ),
                ),
            ),
        )
        composeRule.onNodeWithTag(
            "home-recent-run-result:a",
        ).assertTextEquals("12 runs · avg 3.5 turns · 01:02:05 · Apples 3")
    }

    @Test
    fun aRunRowWithoutApplesShowsNoApplePart() {
        showRuns(
            battleLogFixture("b").copy(timesRan = 4, averageTurnsPerRun = 2.0, totalTime = 65_000, timesRefilled = 0),
        )
        composeRule.onNodeWithTag("home-recent-run-result:b").assertTextEquals("4 runs · avg 2.0 turns · 01:05")
    }

    @Test
    fun theRefillCountStandsInForApplesWhenNoFruitWasRecorded() {
        showRuns(
            battleLogFixture("c").copy(timesRan = 4, averageTurnsPerRun = 2.0, totalTime = 65_000, timesRefilled = 2),
        )
        composeRule.onNodeWithTag("home-recent-run-result:c").assertTextContains("Apples 2", substring = true)
    }

    @Test
    fun aRunRowWithNoRunsHidesTheAverageTurns() {
        showRuns(
            battleLogFixture("d").copy(timesRan = 0, averageTurnsPerRun = 0.0, totalTime = 5_000, timesRefilled = 0),
        )
        composeRule.onNodeWithTag("home-recent-run-result:d").assertTextEquals("0 runs · 00:05")
    }

    @Test
    fun theUserStopReasonIsHiddenAndOtherReasonsAreShown() {
        showRuns(
            battleLogFixture("e").copy(timesRan = 3, reasonKey = "abort", reasonText = "Script stopped by user"),
            battleLogFixture("f").copy(timesRan = 3, reasonKey = "ap_ran_out", reasonText = "AP ran out"),
        )
        composeRule.onNodeWithText("Script stopped by user", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("AP ran out", substring = true).assertIsDisplayed()
    }

    @Test
    fun mostRunScriptsHaveTheirOwnHeaderAndAreNotInsideTheRecentRunsBox() {
        val state = recentRunsState(listOf(battleLogFixture("one").copy(configName = "Farm", timesRan = 8)))
        composeRule.setContent {
            FGATheme {
                Column {
                    RecentRunsBlockContent(state)
                    TopScriptsBlockContent(state)
                }
            }
        }
        composeRule.onNodeWithText("Recent runs").assertIsDisplayed()
        composeRule.onNodeWithText("Most run scripts").assertIsDisplayed()
        composeRule.onNodeWithTag("home-top-scripts").assertIsDisplayed()
        composeRule.onNodeWithTag("home-recent-runs").assertIsDisplayed()
        val runs = composeRule.onNodeWithTag("home-recent-runs").fetchSemanticsNode().boundsInRoot
        val top = composeRule.onNodeWithTag("home-top-scripts").fetchSemanticsNode().boundsInRoot
        val header = composeRule.onNodeWithText("Most run scripts").fetchSemanticsNode().boundsInRoot
        assertTrue(runs.bottom <= header.top)
        assertTrue(header.bottom <= top.top)
    }

    @Test
    fun noEntriesHidesMostRunScripts() {
        composeRule.setContent { FGATheme { TopScriptsBlockContent(null) } }
        composeRule.onNodeWithText("Most run scripts").assertDoesNotExist()
    }

    @Test
    fun withoutAnOpenCallbackRunningEventsAreNotClickable() {
        composeRule.setContent {
            FGATheme {
                RunningEventsBlockContent(
                    HomeEventsState(listOf(EventColumn("KR", listOf(event(7, now + 5000)), null)), now),
                )
            }
        }
        composeRule.onNodeWithTag("home-event:KR:7").assertHasNoClickAction()
    }

    @Test
    fun theSectionHeadersShareOneBlackSemiBoldTitleSmallStyle() {
        val runs = recentRunsState(listOf(battleLogFixture("one").copy(configName = "Farm", timesRan = 8)))
        composeRule.setContent {
            FGATheme {
                Column {
                    RunningEventsBlockContent(
                        HomeEventsState(listOf(EventColumn("KR", listOf(event(7, now + 5000)), null)), now),
                    )
                    RecentRunsBlockContent(runs)
                    TopScriptsBlockContent(runs)
                }
            }
        }
        val styles = composeRule.onAllNodesWithTag(HOME_SECTION_TITLE_TAG).fetchSemanticsNodes().map { node ->
            val result = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(result)
            result.single().layoutInput.style
        }
        assertEquals(3, styles.size)
        assertEquals(1, styles.map { Triple(it.fontSize, it.fontWeight, it.color) }.toSet().size)
        assertEquals(androidx.compose.ui.text.font.FontWeight.SemiBold, styles.first().fontWeight)
    }
}
