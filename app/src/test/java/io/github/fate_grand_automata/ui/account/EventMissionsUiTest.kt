package io.github.fate_grand_automata.ui.account

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.fate_grand_automata.capture.EventMissionEvent
import io.github.fate_grand_automata.capture.EventMissionIssue
import io.github.fate_grand_automata.capture.EventMissionOverview
import io.github.fate_grand_automata.scripts.event.EventMission
import io.github.fate_grand_automata.scripts.event.EventRoutePlan
import io.github.fate_grand_automata.scripts.event.LockedQuest
import io.github.fate_grand_automata.scripts.event.ManualMission
import io.github.fate_grand_automata.scripts.event.MissionGates
import io.github.fate_grand_automata.scripts.event.NoPhaseQuest
import io.github.fate_grand_automata.scripts.event.QuestRelease
import io.github.fate_grand_automata.scripts.event.WaitReason
import io.github.fate_grand_automata.scripts.event.WaitingMission
import io.github.fate_grand_automata.scripts.event.EventQuest
import io.github.fate_grand_automata.scripts.event.PartyNote
import io.github.fate_grand_automata.scripts.event.PartyNoteKind
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.RouteItem
import io.github.fate_grand_automata.scripts.weekly.RouteMission
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.screenshotRules
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val FAR = 4_000_000_000L

internal fun testQuest(id: Int, ap: Int = 20, spot: String = "spot$id", name: String = "quest$id") =
    RouteQuest(id, 1, 1, "c", spot, name, ap, "event", "repeatLast", enemyDataAvailable = true, spotId = id)

internal fun testMission(id: Int, partyNote: PartyNote? = null, target: Int = 3, manualReason: String? = null, gates: MissionGates = MissionGates()) =
    EventMission(
        id, "mission$id", id, 0, FAR, FAR, RouteMission(id, "mission$id", target, MissionKind.QuestClear), null, gates, partyNote, manualReason
    )

internal fun testPlan(
    items: List<RouteItem> = emptyList(),
    manual: List<ManualMission> = emptyList(),
    waiting: List<WaitingMission> = emptyList(),
    lockedQuests: List<LockedQuest> = emptyList(),
    noEnemyData: List<RouteQuest> = emptyList(),
    noPhases: List<NoPhaseQuest> = emptyList(),
    switchedOff: List<RouteQuest> = emptyList(),
    routed: List<EventMission> = emptyList(),
    remaining: Map<Int, Int> = emptyMap(),
    randomCount: Int = 0,
    doneCount: Int = 2,
    totalCount: Int = 10,
    usedJp: Boolean = false,
    noAccountState: Boolean = false,
    solverError: String? = null,
) = EventRoutePlan(
    items, items.sumOf { it.quest.ap.toLong() * it.count }, manual, waiting, emptyList(), emptyList(), lockedQuests, noEnemyData,
    noPhases, switchedOff, remaining, randomCount, doneCount, totalCount, usedJp, noAccountState, solverError, routed,
)

internal fun testEvent(id: Int = 1, name: String = "Event$id", endedAt: Long = FAR, plan: EventRoutePlan? = testPlan(), issue: EventMissionIssue? = null) =
    EventMissionEvent(id, name, 0, endedAt, plan, issue)

internal fun testOverview(
    vararg events: EventMissionEvent, snapshotTime: Long? = 1000, cacheOnly: Boolean = false, incomplete: Boolean = false, issue: EventMissionIssue? = null,
) = EventMissionOverview("KR", events.toList(), snapshotTime, cacheOnly, incomplete, issue)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "ko-w360dp-h2400dp-hdpi")
class EventMissionsUiTest {
    private val compose = createComposeRule()
    @get:Rule val rules = screenshotRules(compose)
    private val fixture by lazy { DashboardUiFixture() }
    private val recalcs = mutableListOf<Unit>()
    private val offs = mutableListOf<Triple<Int, Int, Boolean>>()

    private fun source(state: MutableStateFlow<EventMissionUiState>) =
        EventMissionsSource(state, { recalcs += Unit }, { e, q, off -> offs += Triple(e, q, off) })

    private fun show(
        state: EventMissionUiState, hasTable: Boolean = true, server: String = "KR", initialNav: Boolean = true,
    ) {
        val flow = MutableStateFlow(state)
        compose.setContent {
            FGATheme { CompositionLocalProvider(LocalNavigateBack provides {}) {
                AccountDashboardContent(
                    fixture.data.copy(hasEventMissions = hasTable), fixture.names, "Alias", {}, {}, server = server,
                    eventMissions = source(flow),
                )
            } }
        }
        if (initialNav && hasTable && server in setOf("KR", "JP")) openSection()
    }

    private fun openSection() {
        compose.onNodeWithTag("dashboard-nav:EventMissions").performClick()
        compose.waitForIdle()
    }

    private fun full(): EventMissionUiState {
        val q1 = testQuest(11, 20, "중심가", "프리 퀘스트")
        val q2 = testQuest(12, 30)
        val locked = EventQuest(testQuest(13), 0, FAR, listOf(QuestRelease("questClear", 99, 1)))
        return EventMissionUiState(
            testOverview(
                testEvent(
                    1, "테스트 이벤트", plan = testPlan(
                        items = listOf(RouteItem(q1, 5), RouteItem(q2, 2)),
                        manual = listOf(ManualMission(testMission(21, manualReason = "loot"), "loot")),
                        waiting = listOf(WaitingMission(testMission(31), listOf(WaitReason.Date(1893456000L), WaitReason.Missions(setOf(1, 2))))),
                        lockedQuests = listOf(LockedQuest(locked, listOf("quest 99 not cleared"))),
                        noEnemyData = listOf(testQuest(14)),
                        noPhases = listOf(NoPhaseQuest(15, "phaseless")),
                        routed = listOf(testMission(41, PartyNote(PartyNoteKind.Servant, setOf(1)))),
                        remaining = mapOf(21 to 4), randomCount = 7, usedJp = true, noAccountState = true,
                    )
                ),
                cacheOnly = true,
            )
        )
    }

    private fun tag(t: String) = compose.onNodeWithTag(t)

    @Test fun theSectionIsListedForKrWithTheTable() {
        show(full())
        tag("dashboard-nav:EventMissions").assertExists()
        tag("event-missions-section").assertExists()
    }

    @Test fun theSectionIsHiddenWithoutTheTable() {
        show(full(), hasTable = false)
        tag("dashboard-nav:EventMissions").assertDoesNotExist()
    }

    @Test fun theSectionIsHiddenForAServerOtherThanKrAndJp() {
        show(full(), server = "NA")
        tag("dashboard-nav:EventMissions").assertDoesNotExist()
    }

    @Test fun theSectionIsListedForJp() {
        show(full(), server = "JP")
        tag("dashboard-nav:EventMissions").assertExists()
    }

    @Test fun theOverviewLineJumpsToTheSection() {
        show(full(), initialNav = false)
        tag("overview-event-mission:1").assertExists().assertTextContains("테스트 이벤트 · 미션 2 / 10 완료")
        tag("event-missions-section").assertDoesNotExist()
        tag("overview-event-mission:1").performClick()
        compose.waitForIdle()
        tag("event-missions-section").assertExists()
    }

    @Test fun routeRowsTotalApAndHeaderRenderFromAFixedResult() {
        show(full())
        tag("event-mission-route:1").assertExists()
        tag("event-mission-done:1").assertTextEquals("미션 2 / 10 완료")
        tag("event-mission-row:11").assertExists()
        tag("event-mission-row:12").assertExists()
        tag("event-mission-count:11").assertTextEquals("20 AP × 5회")
        tag("event-mission-count:12").assertTextEquals("30 AP × 2회")
        tag("event-mission-total:1").assertTextEquals("합계 160 AP")
        tag("event-mission-as-of:1").assertTextContains("일 전 기준", substring = true)
    }

    @Test fun noticesAreShown() {
        show(full())
        tag("event-mission-notice-no-state:1").assertExists()
        tag("event-mission-notice-jp:1").assertExists()
        tag("event-missions-notice-cache").assertExists()
        tag("event-mission-random:1").assertExists()
        tag("event-mission-party:41").assertTextContains("편성 필요", substring = true)
    }

    @Test fun manualWaitingAndLockedListsOpenWithTheirReasons() {
        show(full())
        tag("event-mission-manual:21").assertDoesNotExist()
        tag("event-mission-manual-list:1-header").performClick()
        tag("event-mission-manual:21").assertExists().assertTextContains("4 / 3 남음", substring = true)
        tag("event-mission-manual:21").assertTextContains("드롭 수집", substring = true)
        tag("event-mission-waiting-list:1-header").performClick()
        tag("event-mission-waiting:31").assertExists().assertTextContains("다른 미션 2개 달성 필요", substring = true)
        tag("event-mission-locked-list:1-header").performClick()
        tag("event-mission-locked:13").assertExists().assertTextContains("퀘스트 99 클리어 필요", substring = true)
        tag("event-mission-no-enemy-list:1-header").performClick()
        tag("event-mission-no-enemy:14").assertExists()
        tag("event-mission-no-phase:15").assertExists()
    }

    @Test fun switchingAQuestOffAsksForARecalculation() {
        show(full())
        tag("event-mission-switch:11").performClick()
        assertEquals(listOf(Triple(1, 11, true)), offs)
    }

    @Test fun aLeftOutQuestCanBeSwitchedBackOn() {
        val state = EventMissionUiState(testOverview(testEvent(1, plan = testPlan(switchedOff = listOf(testQuest(11))))))
        show(state)
        tag("event-mission-switch:11").performClick()
        assertEquals(listOf(Triple(1, 11, false)), offs)
    }

    @Test fun recalculateIsDisabledWhileLoadingAndCallsBackOtherwise() {
        show(full().copy(loading = true))
        tag("event-missions-recalculate").assertIsNotEnabled()
    }

    @Test fun recalculateCallsBack() {
        show(full())
        tag("event-missions-recalculate").assertIsEnabled().performClick()
        assertEquals(1, recalcs.size)
    }

    @Test fun withoutAMissionEventTheSectionSaysSo() {
        show(EventMissionUiState(testOverview()))
        tag("event-missions-none").assertExists()
    }

    @Test fun anEndedEventIsHidden() {
        show(EventMissionUiState(testOverview(testEvent(1, endedAt = 1), testEvent(2, name = "Live"))))
        tag("event-mission-route:1").assertDoesNotExist()
        tag("event-mission-route:2").assertExists()
    }

    @Test fun anEventWithAnIssueShowsTheIssueAndNoRoute() {
        show(EventMissionUiState(testOverview(testEvent(1, plan = null, issue = EventMissionIssue.DataMissing))))
        tag("event-mission-issue:1").assertExists()
        tag("event-mission-total:1").assertDoesNotExist()
    }

    @Test fun solverErrorIsShown() {
        show(EventMissionUiState(testOverview(testEvent(1, plan = testPlan(solverError = "limit")))))
        tag("event-mission-solver-error:1").assertExists()
    }
}
