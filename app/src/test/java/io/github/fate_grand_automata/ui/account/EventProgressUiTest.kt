package io.github.fate_grand_automata.ui.account

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.sampleCaptureSummary
import io.github.fate_grand_automata.scripts.event.UserBoxGachaEntry
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.screenshotRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "ko-w360dp-h1200dp-hdpi")
class EventProgressUiTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    private val retries = mutableListOf<Unit>()
    private val picked = mutableListOf<Int>()
    private val selected = mutableListOf<String>()

    private val accounts = listOf(
        CaptureAccount("a1", "마스터1", sampleCaptureSummary, 100, "JP"),
        CaptureAccount("a2", "마스터2", sampleCaptureSummary, 100, "JP"),
    )

    @Composable
    private fun Screen(
        running: RunningListState = RunningListState.Loading,
        pickedId: Int = 0,
        info: EventInfoState = EventInfoState.Loading,
        accountList: List<CaptureAccount> = accounts,
        missionSource: EventMissionsSource? = null,
        onBackToList: (() -> Unit)? = { picked += 0 },
    ) {
        FGATheme {
            CompositionLocalProvider(LocalNavigateBack provides {}) {
                EventProgressContent(
                    accounts = accountList,
                    selectedId = accountList.firstOrNull()?.id,
                    onSelect = { selected += it },
                    running = running,
                    pickedId = pickedId,
                    onPick = { picked += it },
                    onBackToList = onBackToList,
                    info = info,
                    onRetry = { retries += Unit },
                    missionSource = missionSource,
                )
            }
        }
    }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { content() }
        compose.waitForIdle()
    }

    @Test
    fun theTabListsTheRunningEventsAndPickingOneOpensIt() {
        show {
            Screen(
                running = RunningListState.Ready(
                    listOf(EventProgressFixture.running80639, EventProgressFixture.running80586),
                    false,
                ),
            )
        }
        compose.onNodeWithTag(eventProgressEventTag(80586)).assertIsDisplayed()
        compose.onNodeWithTag(eventProgressEventTag(80639)).performClick()
        assertEquals(listOf(80639), picked)
    }

    @Test
    fun theAccountChipsSelectTheAccount() {
        show { Screen(running = RunningListState.Ready(emptyList(), false)) }
        compose.onNodeWithTag(eventProgressAccountTag("a2")).performClick()
        assertEquals(listOf("a2"), selected)
    }

    @Test
    fun noRunningEventsShowsTheImageAndTheTextBelowTheAccountChips() {
        show { Screen(running = RunningListState.Ready(emptyList(), false)) }
        compose.onNodeWithTag("event-missions-empty-image").assertIsDisplayed()
        compose.onNodeWithTag("event-missions-none").assertIsDisplayed()
            .assertTextEquals("진행 중인 이벤트가 없습니다.")
        compose.onNodeWithTag(EVENT_PROGRESS_ACCOUNTS_TAG).assertIsDisplayed()
        val image = compose.onNodeWithTag("event-missions-empty-image").fetchSemanticsNode().boundsInRoot
        val text = compose.onNodeWithTag("event-missions-none").fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertEquals(160f * compose.density.density, image.width, 1f)
        assertEquals(root.center.x, image.center.x, 1f)
        assertEquals(root.center.x, text.center.x, 1f)
        assertTrue(image.bottom <= text.top)
    }

    @Test
    fun noAccountsMeansNoChipRow() {
        show { Screen(running = RunningListState.Ready(emptyList(), false), accountList = emptyList()) }
        compose.onNodeWithTag(EVENT_PROGRESS_ACCOUNTS_TAG).assertDoesNotExist()
    }

    @Test
    fun aFailedListShowsTheMessageAndRetryCallsBack() {
        show { Screen(running = RunningListState.Failed) }
        compose.onNodeWithTag(EVENT_PROGRESS_RETRY_TAG).performClick()
        assertEquals(1, retries.size)
    }

    @Test
    fun aFailedDetailShowsTheMessageAndRetryCallsBack() {
        show { Screen(pickedId = 80639, info = EventInfoState.Failed) }
        compose.onNodeWithTag(EVENT_PROGRESS_RETRY_TAG).performClick()
        assertEquals(1, retries.size)
    }

    @Test
    fun pointsShowCurrentStepsAndTheNextReward() {
        val detail = EventProgressFixture.detail(80639)
        val first = detail.rewards.first()
        show {
            Screen(
                pickedId = 80639,
                info = EventProgressFixture.ready(
                    detail,
                    EventProgressFixture.pointAccount(detail, first.point + 1),
                ),
            )
        }
        compose.onNodeWithTag("event-progress-point-current:${first.groupId}").assertIsDisplayed()
        compose.onNodeWithTag("event-progress-point-steps:${first.groupId}").assertTextContains("1 /", substring = true)
        compose.onNodeWithTag("event-progress-point-next:${first.groupId}").assertIsDisplayed()
        compose.onNodeWithTag(EVENT_PROGRESS_ROULETTE_TAG).assertDoesNotExist()
    }

    @Test
    fun pointsWithoutAnAccountShowOnlyTheStepTotals() {
        val detail = EventProgressFixture.detail(80639)
        show { Screen(pickedId = 80639, info = EventProgressFixture.ready(detail, null), accountList = emptyList()) }
        compose.onNodeWithTag("event-progress-point-total:${detail.rewards.first().groupId}").assertIsDisplayed()
        compose.onNodeWithTag("event-progress-point-current:${detail.rewards.first().groupId}").assertDoesNotExist()
    }

    @Test
    fun aReachedFinalStepSaysAllRewardsAreReached() {
        val detail = EventProgressFixture.detail(80639)
        val last = detail.rewards.maxOf { it.point }
        show {
            Screen(
                pickedId = 80639,
                info = EventProgressFixture.ready(detail, EventProgressFixture.pointAccount(detail, last)),
            )
        }
        compose.onNodeWithTag("event-progress-point-done:${detail.rewards.first().groupId}").assertIsDisplayed()
    }

    @Test
    fun rouletteShowsCoinsSpinsAndTheUnconfirmedBoxLine() {
        val detail = EventProgressFixture.detail(80586)
        val lottery = detail.lotteries.first()
        show {
            Screen(
                pickedId = 80586,
                info = EventProgressFixture.ready(
                    detail,
                    EventProgressFixture.lotteryAccount(
                        detail,
                        lottery.costAmount * 7L + 1,
                    ),
                ),
            )
        }
        compose.onNodeWithTag("event-progress-spins:${lottery.id}").assertTextContains("7", substring = true)
        compose.onNodeWithTag(EVENT_PROGRESS_BOX_TAG).assertIsDisplayed()
        compose.onNodeWithTag(EVENT_PROGRESS_POINTS_TAG).assertDoesNotExist()
    }

    @Test
    fun rouletteWithABoxRowShowsTheBoxLinesAndNotTheOldOnes() {
        val detail = EventProgressFixture.detail(80586)
        val lottery = detail.lotteries.first()
        val row = UserBoxGachaEntry(lottery.id, 1, 33, 0)
        show {
            Screen(
                pickedId = 80586,
                info = EventProgressFixture.ready(
                    detail,
                    EventProgressFixture.lotteryAccount(detail, lottery.costAmount * 22L, row),
                ),
            )
        }
        compose.onNodeWithTag("event-progress-box-current:${lottery.id}").assertTextEquals("지금 상자: 1회차")
        compose.onNodeWithTag("event-progress-box-drawn:${lottery.id}").assertTextEquals("33 / 300회")
        compose.onNodeWithTag("event-progress-box-left:${lottery.id}").assertTextEquals("이 상자 남은 상품: 267개")
        compose.onNodeWithTag("event-progress-spins:${lottery.id}").assertTextContains("22", substring = true)
        compose.onNodeWithTag("event-progress-box-total:${lottery.id}")
            .assertTextEquals("총 진행 상황: 1회차 55 / 300회")
        compose.onNodeWithTag("event-progress-rounds:${lottery.id}").assertDoesNotExist()
        compose.onNodeWithTag("event-progress-box-size:${lottery.id}").assertDoesNotExist()
        compose.onNodeWithTag(EVENT_PROGRESS_BOX_TAG).assertDoesNotExist()
    }

    @Test
    fun rouletteShowsTheBoxesThatTheTicketsCover() {
        val detail = EventProgressFixture.detail(80586)
        val lottery = detail.lotteries.first()
        show {
            Screen(
                pickedId = 80586,
                info = EventProgressFixture.ready(detail, EventProgressFixture.lotteryAccount(detail, 4321)),
            )
        }
        compose.onNodeWithTag("event-progress-rounds:${lottery.id}").assertTextEquals("돌릴 수 있는 회차: 7회차 + 60회")
        compose.onNodeWithTag("event-progress-box-size:${lottery.id}").assertTextEquals("1회차 300회")
    }

    @Test
    fun rouletteWithAWholeNumberOfBoxesShowsNoRemainder() {
        val detail = EventProgressFixture.detail(80586)
        val lottery = detail.lotteries.first()
        show {
            Screen(
                pickedId = 80586,
                info = EventProgressFixture.ready(detail, EventProgressFixture.lotteryAccount(detail, 1200)),
            )
        }
        compose.onNodeWithTag("event-progress-rounds:${lottery.id}").assertTextEquals("돌릴 수 있는 회차: 2회차")
    }

    @Test
    fun rouletteWithoutAnAccountShowsTheBoxSizeButNoRounds() {
        val detail = EventProgressFixture.detail(80586)
        val lottery = detail.lotteries.first()
        show { Screen(pickedId = 80586, info = EventProgressFixture.ready(detail, null)) }
        compose.onNodeWithTag("event-progress-rounds:${lottery.id}").assertDoesNotExist()
        compose.onNodeWithTag("event-progress-box-size:${lottery.id}").assertTextEquals("1회차 300회")
    }

    @Test
    fun theBackArrowReturnsToTheListWhenTheEventWasPickedFromIt() {
        var back = 0
        val detail = EventProgressFixture.detail(80586)
        show { Screen(pickedId = 80586, info = EventProgressFixture.ready(detail, null), onBackToList = { back++ }) }
        compose.onNodeWithContentDescription("뒤로").performClick()
        assertEquals(1, back)
    }

    @Test
    fun withoutAListToReturnToTheBackArrowLeavesTheScreen() {
        var left = 0
        val detail = EventProgressFixture.detail(80586)
        compose.setContent {
            FGATheme {
                CompositionLocalProvider(LocalNavigateBack provides { left++ }) {
                    EventProgressContent(
                        accounts = accounts,
                        selectedId = "a1",
                        onSelect = {},
                        running = RunningListState.Ready(listOf(EventProgressFixture.running80586), false),
                        pickedId = 80586,
                        onPick = {},
                        onBackToList = null,
                        info = EventProgressFixture.ready(detail, null),
                        onRetry = {},
                        missionSource = null,
                    )
                }
            }
        }
        compose.onNodeWithContentDescription("뒤로").performClick()
        assertEquals(1, left)
    }

    @Test
    fun aLoneRunningEventOpensWithoutTheList() {
        val one = RunningListState.Ready(listOf(EventProgressFixture.running80586), false)
        assertEquals(80586, activeEventId(0, one))
        assertEquals(false, canGoBackToList(true, 0, one))
        assertEquals(false, canGoBackToList(true, 80586, one))
    }

    @Test
    fun severalRunningEventsShowTheListAndOfferTheWayBack() {
        val two = RunningListState.Ready(
            listOf(EventProgressFixture.running80639, EventProgressFixture.running80586),
            false,
        )
        assertEquals(0, activeEventId(0, two))
        assertEquals(80639, activeEventId(80639, two))
        assertEquals(true, canGoBackToList(true, 80639, two))
        assertEquals(false, canGoBackToList(false, 80639, two))
    }

    @Test
    fun rouletteWithoutAnAccountHidesHeldCoinsAndSpins() {
        val detail = EventProgressFixture.detail(80586)
        show { Screen(pickedId = 80586, info = EventProgressFixture.ready(detail, null)) }
        compose.onNodeWithTag("event-progress-spins:${detail.lotteries.first().id}").assertDoesNotExist()
        compose.onNodeWithTag(EVENT_PROGRESS_BOX_TAG).assertIsDisplayed()
    }

    @Test
    fun aNoneOfTheThreeEventShowsOneLineAndThePeriod() {
        val detail = EventProgressFixture.detail(80520)
        show {
            Screen(
                running = RunningListState.Ready(listOf(EventProgressFixture.running80520), false),
                pickedId = 80520,
                info = EventProgressFixture.ready(detail, null),
            )
        }
        compose.onNodeWithTag(EVENT_PROGRESS_UNKNOWN_TAG).assertIsDisplayed()
        compose.onNodeWithTag(EVENT_PROGRESS_HEADER_TAG).assertIsDisplayed()
        compose.onNodeWithTag(EVENT_PROGRESS_POINTS_TAG).assertDoesNotExist()
        compose.onNodeWithTag(EVENT_PROGRESS_ROULETTE_TAG).assertDoesNotExist()
    }

    @Test
    fun missionEventsShowThePointCardAndTheWalkthroughPane() {
        val detail = EventProgressFixture.missionAndPoint
        val source = EventMissionsSource(
            MutableStateFlow(
                EventMissionUiState(
                    overview = testOverview(testEvent(id = detail.id, name = detail.name), server = "JP"),
                ),
            ),
            {},
        )
        show {
            Screen(
                pickedId = detail.id,
                info = EventProgressFixture.ready(detail, EventProgressFixture.pointAccount(detail, 120)),
                missionSource = source,
            )
        }
        compose.onNodeWithTag(EVENT_PROGRESS_POINTS_TAG).assertIsDisplayed()
        compose.onNodeWithTag(EVENT_PROGRESS_MISSIONS_TAG).assertIsDisplayed()
    }

    @Test
    fun theWalkthroughPaneKeepsOnlyTheChosenEvent() {
        val source = EventMissionsSource(
            MutableStateFlow(
                EventMissionUiState(
                    overview = testOverview(testEvent(id = 7), testEvent(id = 8), server = "JP"),
                ),
            ),
            {},
        )
        val state = runBlocking { source.forEvent(7).state.first() }
        assertEquals(listOf(7), state.overview?.events?.map { it.eventId })
    }

    @Test
    fun theAccountForAHomeEventIsTheOnlyOneOfThatServerElseTheFirst() {
        val kr = CaptureAccount("k", "k", sampleCaptureSummary, 1, "KR")
        val jp1 = CaptureAccount("j1", "j1", sampleCaptureSummary, 1, "JP")
        val jp2 = CaptureAccount("j2", "j2", sampleCaptureSummary, 1, "JP")
        assertEquals("j1", accountForEvent("JP", listOf(kr, jp1))?.id)
        assertEquals("j1", accountForEvent("JP", listOf(kr, jp1, jp2))?.id)
        assertEquals("k", accountForEvent("KR", listOf(jp2, kr, jp1))?.id)
        assertNull(accountForEvent("KR", listOf(jp1)))
    }
}
