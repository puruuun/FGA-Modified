package io.github.fate_grand_automata.ui.home

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.fate_grand_automata.capture.EventProgress
import io.github.fate_grand_automata.capture.RouletteLine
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
@Config(sdk = [36], qualifiers = "ko")
class RunningEventProgressUiTest {
    private val composeRule = createComposeRule()

    @get:Rule val rules = screenshotRules(composeRule)

    private val now = 1_000_000L
    private val event = BasicEvent(11, "Event 11", "eventQuest", now - 100, now + 3 * 86_400, listOf(1))

    private fun account(server: String, id: String, updated: Long, vararg events: EventProgress) =
        AccountEventProgress(server, id, "계정-$id", updated, events.toList())

    private fun points(points: Long, max: Long?) = EventProgress(11, "Event 11", points, max, now - 100, now + 1000)

    private fun show(progress: List<AccountEventProgress>, onOpen: (String, Int) -> Unit = { _, _ -> }) =
        composeRule.setContent {
            FGATheme {
                RunningEventsBlockContent(
                    HomeEventsState(listOf(EventColumn("KR", listOf(event), null)), now, progress),
                    onOpen,
                )
            }
        }

    @Test
    fun aRecordShowsPointsBarAndPercent() {
        show(listOf(account("KR", "a", 5, points(250, 1000))))
        composeRule.onNodeWithTag("home-event-progress:KR:11", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag(
            "home-event-points:KR:11",
            useUnmergedTree = true,
        ).assertTextContains("포인트 250 / 1,000", substring = true)
        composeRule.onNodeWithTag("home-event-bar:KR:11", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("home-event-percent:KR:11", useUnmergedTree = true).assertTextContains("25%")
        composeRule.onNodeWithTag("home-event-account:KR:11", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("home-event-no-record:KR:11", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun withoutAMaximumOnlyThePointsShowWithNoBarOrPercent() {
        show(listOf(account("KR", "a", 5, points(777, null))))
        composeRule.onNodeWithTag(
            "home-event-points:KR:11",
            useUnmergedTree = true,
        ).assertTextContains("포인트 777", substring = true)
        composeRule.onNodeWithTag("home-event-bar:KR:11", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("home-event-percent:KR:11", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun anAccountWithoutARecordRendersNoProgressLineAndNoNoRecordText() {
        show(listOf(account("KR", "a", 5)))
        composeRule.onNodeWithTag("home-event-no-record:KR:11", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("home-event-progress:KR:11", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("아직 기록 없음", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("home-event-left:11", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun noAccountOnTheServerShowsNoProgressLine() {
        show(listOf(account("JP", "j", 5, points(10, 100))))
        composeRule.onNodeWithTag("home-event-progress:KR:11", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("home-event-no-record:KR:11", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("home-event-left:11", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun logCollectionOffMeansNoAccountsAndNoLine() {
        show(emptyList())
        composeRule.onNodeWithTag("home-event-progress:KR:11", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("home-event-no-record:KR:11", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun severalAccountsUseTheNewestOneAndShowItsName() {
        show(
            listOf(
                account("KR", "old", 1, points(900, 1000)),
                account("KR", "new", 9, points(100, 1000)),
            ),
        )
        composeRule.onNodeWithTag(
            "home-event-points:KR:11",
            useUnmergedTree = true,
        ).assertTextContains("포인트 100 / 1,000", substring = true)
        composeRule.onNodeWithTag("home-event-account:KR:11", useUnmergedTree = true).assertTextContains("계정-new")
    }

    @Test
    fun theTimeLeftSitsOnItsOwnLineAboveTheBarAndTheRowStaysTappable() {
        val taps = mutableListOf<Pair<String, Int>>()
        show(listOf(account("KR", "a", 5, points(1, 2)))) { server, id -> taps += server to id }
        val row = composeRule.onNodeWithTag("home-event:KR:11").fetchSemanticsNode().boundsInRoot
        val left = composeRule.onNodeWithTag(
            "home-event-left:11",
            useUnmergedTree = true,
        ).fetchSemanticsNode().boundsInRoot
        val bar = composeRule.onNodeWithTag(
            "home-event-progress:KR:11",
            useUnmergedTree = true,
        ).fetchSemanticsNode().boundsInRoot
        assert(left.left < row.left + 40f * 4)
        assert(left.right < row.right - 40f * 4)
        assert(left.bottom <= bar.top)
        composeRule.onNodeWithTag("home-event:KR:11").performClick()
        assertEquals(listOf("KR" to 11), taps)
    }

    @Test
    fun aRouletteRecordShowsTheTotalProgressLineBelowTheTimeLeft() {
        show(listOf(AccountEventProgress("KR", "a", "계정-a", 5, emptyList(), listOf(RouletteLine(11, 2, 83, 300)))))
        composeRule.onNodeWithTag("home-event-roulette-total:KR:11", useUnmergedTree = true)
            .assertTextContains("총 진행 상황: 2회차 83 / 300회")
        composeRule.onNodeWithTag("home-event-progress:KR:11", useUnmergedTree = true).assertDoesNotExist()
        val left = composeRule.onNodeWithTag("home-event-left:11", useUnmergedTree = true).fetchSemanticsNode()
        val total = composeRule.onNodeWithTag("home-event-roulette:KR:11", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(total.boundsInRoot.top >= left.boundsInRoot.bottom)
    }

    @Test
    fun pointsShowBeforeTheRouletteLine() {
        show(
            listOf(
                AccountEventProgress(
                    "KR",
                    "a",
                    "계정-a",
                    5,
                    listOf(points(250, 1000)),
                    listOf(RouletteLine(11, 1, 55, 300)),
                ),
            ),
        )
        val point = composeRule.onNodeWithTag("home-event-progress:KR:11", useUnmergedTree = true).fetchSemanticsNode()
        val total = composeRule.onNodeWithTag("home-event-roulette:KR:11", useUnmergedTree = true).fetchSemanticsNode()
        assertTrue(total.boundsInRoot.top >= point.boundsInRoot.bottom)
    }

    @Test
    fun withoutARouletteRecordNoRouletteLineRenders() {
        show(listOf(account("KR", "a", 5, points(250, 1000))))
        composeRule.onNodeWithTag("home-event-roulette:KR:11", useUnmergedTree = true).assertDoesNotExist()
    }
}
