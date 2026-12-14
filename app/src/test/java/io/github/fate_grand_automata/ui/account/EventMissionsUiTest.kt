package io.github.fate_grand_automata.ui.account

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.fate_grand_automata.capture.EventMissionEvent
import io.github.fate_grand_automata.capture.EventMissionIssue
import io.github.fate_grand_automata.capture.EventMissionOverview
import io.github.fate_grand_automata.capture.EventWalkthrough
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.WalkthroughView
import io.github.fate_grand_automata.prefs.core.key
import io.github.fate_grand_automata.prefs.core.walkthroughModeOf
import io.github.fate_grand_automata.prefs.core.walkthroughViewOf
import io.github.fate_grand_automata.scripts.event.EventMission
import io.github.fate_grand_automata.scripts.event.EventQuest
import io.github.fate_grand_automata.scripts.event.EventRoutePlan
import io.github.fate_grand_automata.scripts.event.LockedQuest
import io.github.fate_grand_automata.scripts.event.ManualMission
import io.github.fate_grand_automata.scripts.event.MissionGates
import io.github.fate_grand_automata.scripts.event.NoPhaseQuest
import io.github.fate_grand_automata.scripts.event.OneTimeQuest
import io.github.fate_grand_automata.scripts.event.PartyNote
import io.github.fate_grand_automata.scripts.event.PartyNoteKind
import io.github.fate_grand_automata.scripts.event.QuestRelease
import io.github.fate_grand_automata.scripts.event.StepNote
import io.github.fate_grand_automata.scripts.event.StepStatus
import io.github.fate_grand_automata.scripts.event.WaitReason
import io.github.fate_grand_automata.scripts.event.WaitingMission
import io.github.fate_grand_automata.scripts.event.WalkthroughCurrent
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.event.WalkthroughStep
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.RouteItem
import io.github.fate_grand_automata.scripts.weekly.RouteMission
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.SCREENSHOT_DIR
import io.github.fate_grand_automata.ui.screenshotRules
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val FAR = 4_000_000_000L

internal fun testQuest(id: Int, ap: Int = 20, spot: String = "spot$id", name: String = "quest$id") =
    RouteQuest(id, 1, 1, "c", spot, name, ap, "event", "repeatLast", enemyDataAvailable = true, spotId = id)

internal fun testMission(
    id: Int,
    partyNote: PartyNote? = null,
    target: Int = 3,
    manualReason: String? = null,
    gates: MissionGates = MissionGates(),
) = EventMission(
    id, "mission$id", id, 0, FAR, FAR,
    RouteMission(
        id,
        "mission$id",
        target,
        MissionKind.QuestClear,
    ),
    null, gates, partyNote, manualReason,
)

internal fun testPlan(
    items: List<RouteItem> = emptyList(),
    manual: List<ManualMission> = emptyList(),
    waiting: List<WaitingMission> = emptyList(),
    lockedQuests: List<LockedQuest> = emptyList(),
    noEnemyData: List<RouteQuest> = emptyList(),
    noPhases: List<NoPhaseQuest> = emptyList(),
    routed: List<EventMission> = emptyList(),
    remaining: Map<Int, Int> = emptyMap(),
    randomCount: Int = 0,
    doneCount: Int = 2,
    totalCount: Int = 10,
    usedJp: Boolean = false,
    noAccountState: Boolean = false,
    solverError: String? = null,
    done: List<EventMission> = emptyList(),
) = EventRoutePlan(
    items,
    items.sumOf {
        it.quest.ap.toLong() * it.count
    },
    manual, waiting, emptyList(), emptyList(), lockedQuests, noEnemyData,
    noPhases, remaining, randomCount, doneCount, totalCount, usedJp, noAccountState, solverError, routed, done,
)

internal fun testEvent(
    id: Int = 1,
    name: String = "Event$id",
    endedAt: Long = FAR,
    plan: EventRoutePlan? = testPlan(),
    issue: EventMissionIssue? = null,
    walkthrough: EventWalkthrough? = null,
) = EventMissionEvent(id, name, 0, endedAt, plan, issue, walkthrough)

internal fun testOverview(
    vararg events: EventMissionEvent,
    lastUpdateTime: Long? = 1000,
    cacheOnly: Boolean = false,
    incomplete: Boolean = false,
    issue: EventMissionIssue? = null,
    server: String = "KR",
) = EventMissionOverview(server, events.toList(), lastUpdateTime, cacheOnly, incomplete, issue)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "ko-w1280dp-h2400dp-hdpi")
class EventMissionsUiTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val fixture by lazy { DashboardUiFixture() }
    private val recalcs = mutableListOf<Unit>()
    private val modes = mutableListOf<WalkthroughMode>()
    private val views = mutableListOf<WalkthroughView>()

    private fun source(state: MutableStateFlow<EventMissionUiState>, view: WalkthroughView = WalkthroughView.Chart) =
        EventMissionsSource(state, { recalcs += Unit }, MutableStateFlow(view), { modes += it }, { views += it })

    private fun show(
        state: EventMissionUiState,
        view: WalkthroughView = WalkthroughView.Chart,
        source: EventMissionsSource? = null,
    ) {
        val flow = MutableStateFlow(state)
        compose.setContent {
            FGATheme {
                CompositionLocalProvider(LocalNavigateBack provides {}) {
                    EventWalkthroughContent(
                        emptyList(),
                        null,
                        {},
                        source ?: source(flow, view),
                        fixture.names,
                    )
                }
            }
        }
        compose.waitForIdle()
    }

    private val noteQuest = testQuest(50, 40, "중심가", "90++ 퀘스트").copy(recommendLv = "90++")
    private val midQuest = testQuest(51, 40, "중심가", "90 퀘스트").copy(recommendLv = "90")
    private val lowQuest = testQuest(52, 40, "중심가", "50 퀘스트").copy(recommendLv = "50")
    private fun story(id: Int, name: String) = OneTimeQuest(id, name, "main", "s", 0, 0, 0, emptyList(), emptyList())

    private fun chart() = listOf(
        WalkthroughStep.StoryClear(listOf(story(1, "1절"), story(2, "2절 (1/2)")), emptyList()),
        WalkthroughStep.FirstClears(listOf(midQuest, lowQuest)),
        WalkthroughStep.FreeRuns(
            listOf(RouteItem(midQuest, 4), RouteItem(lowQuest, 2)),
            listOf(testMission(41)),
            listOf(StepNote.Party(PartyNote(PartyNoteKind.Servant, setOf(1)))),
        ),
        WalkthroughStep.Opens(1893456000L),
        WalkthroughStep.StoryClear(listOf(story(3, "3절")), listOf(StepNote.CheckCondition("commonRelease"))),
        WalkthroughStep.AfterStory(
            listOf(RouteItem(noteQuest, 9), RouteItem(midQuest, 3), RouteItem(lowQuest, 1)),
            listOf(story(9, "보너스")),
            emptyList(),
        ),
        WalkthroughStep.Ex(noteQuest, listOf(lowQuest), listOf(100)),
    )

    private fun current(unverified: List<RouteQuest> = emptyList()) = WalkthroughCurrent(
        listOf(
            WalkthroughStep.StoryClear(listOf(story(1, "1절")), emptyList()),
            WalkthroughStep.FreeRuns(listOf(RouteItem(midQuest, 4)), listOf(testMission(41)), emptyList()),
        ),
        listOf(RouteItem(noteQuest, 6), RouteItem(lowQuest, 2)),
        null,
        unverified,
    )

    private fun walkthrough(
        status: List<StepStatus>? =
            listOf(
                StepStatus.Passed,
                StepStatus.Passed,
                StepStatus.Now,
                StepStatus.Ahead,
                StepStatus.Ahead,
                StepStatus.Ahead,
                StepStatus.Ahead,
            ),
        chart: List<WalkthroughStep>? = chart(),
        current: WalkthroughCurrent = current(listOf(midQuest)),
    ) = EventWalkthrough(current, chart, status, null)

    private fun full(server: String = "KR", wt: EventWalkthrough? = walkthrough()): EventMissionUiState {
        val q1 = testQuest(11, 20, "중심가", "프리 퀘스트")
        val locked = EventQuest(testQuest(13), 0, FAR, listOf(QuestRelease("questClear", 99, 1)))
        return EventMissionUiState(
            testOverview(
                testEvent(
                    1,
                    "테스트 이벤트",
                    plan = testPlan(
                        items = listOf(RouteItem(q1, 5)),
                        manual = listOf(ManualMission(testMission(21, manualReason = "loot"), "loot")),
                        waiting = listOf(
                            WaitingMission(
                                testMission(31),
                                listOf(WaitReason.Date(1893456000L), WaitReason.Missions(setOf(1, 2))),
                            ),
                        ),
                        lockedQuests = listOf(LockedQuest(locked, listOf("quest 99 not cleared"))),
                        noEnemyData = listOf(testQuest(14)),
                        noPhases = listOf(NoPhaseQuest(15, "phaseless")),
                        routed = listOf(
                            testMission(41, PartyNote(PartyNoteKind.Servant, setOf(1))),
                            testMission(42),
                            testMission(43, PartyNote(PartyNoteKind.Servant, setOf(999, 1))),
                            testMission(44, PartyNote(PartyNoteKind.Class, setOf(1, 77))),
                            testMission(45, PartyNote(PartyNoteKind.Class, setOf(9, 33))),
                        ),
                        done = listOf(testMission(61), testMission(62)),
                        remaining = mapOf(
                            21 to 4,
                            41 to 1,
                            42 to 3,
                            43 to 3,
                            44 to 3,
                            45 to 3,
                        ),
                        randomCount = 7, usedJp = true, noAccountState = true,
                    ),
                    walkthrough = wt,
                ),
                cacheOnly = true,
                server = server,
            ),
        )
    }

    private fun tag(t: String) = compose.onNodeWithTag(t)
    private fun badge(t: String) = compose.onNodeWithTag(t, useUnmergedTree = true)

    private fun top(t: String) = tag(t).fetchSemanticsNode().boundsInRoot.top
    private fun left(t: String) = tag(t).fetchSemanticsNode().boundsInRoot.left

    @Test fun theDashboardHasNoWalkthroughTabOrOverviewLineEvenWithTheMissionTable() {
        compose.setContent {
            FGATheme {
                CompositionLocalProvider(LocalNavigateBack provides {}) {
                    AccountDashboardContent(
                        fixture.data.copy(hasEventMissions = true),
                        fixture.names,
                        "Alias",
                        {},
                        {},
                        server = "KR",
                    )
                }
            }
        }
        compose.waitForIdle()
        tag("dashboard-nav:Overview").assertExists()
        tag("dashboard-nav:EventMissions").assertDoesNotExist()
        compose.onAllNodesWithText("워크스루", substring = true).assertCountEquals(0)
        tag("overview-event-mission:1").assertDoesNotExist()
        tag("event-missions-section").assertDoesNotExist()
    }

    @Test fun theWalkthroughScreenShowsTheSectionUnderItsTitle() {
        show(full())
        assertTrue(compose.onAllNodesWithText("워크스루").fetchSemanticsNodes().isNotEmpty())
        tag("event-missions-section").assertExists()
    }

    @Test
    @Config(qualifiers = "ko-w1280dp-h800dp-hdpi")
    fun twoColumnsOnAWidePane() {
        show(full())
        assertTrue(left("walkthrough-missions-column") < left("walkthrough-main-column"))
        assertEquals(top("walkthrough-missions-column"), top("walkthrough-main-column"), 1f)
        val missions = tag("walkthrough-missions-column").fetchSemanticsNode().boundsInRoot
        val main = tag("walkthrough-main-column").fetchSemanticsNode().boundsInRoot
        assertTrue(main.width > missions.width)
    }

    @Test
    @Config(qualifiers = "ko-w600dp-h2400dp-hdpi")
    fun twoColumnsFromSixHundredDp() {
        show(full())
        assertTrue(left("walkthrough-missions-column") < left("walkthrough-main-column"))
    }

    @Test
    @Config(qualifiers = "ko-w599dp-h2400dp-hdpi")
    fun oneColumnBelowSixHundredDpHasTwoTabsAndStartsOnTheWalkthrough() {
        show(full())
        tag("walkthrough-tab:walkthrough").assertIsSelected().assertTextContains("워크스루")
        tag("walkthrough-tab:missions").assertIsNotSelected().assertTextContains("미션 2/10")
        tag("walkthrough-main-column").assertExists()
        tag("walkthrough-missions-column").assertDoesNotExist()
        tag("walkthrough-step:0").assertExists()
    }

    @Test
    @Config(qualifiers = "ko-w360dp-h2400dp-hdpi")
    fun tappingTheMissionTabShowsTheMissionCardsAndHidesTheTimeline() {
        show(full())
        tag("walkthrough-tab:missions").performClick()
        tag("walkthrough-tab:missions").assertIsSelected()
        tag("walkthrough-tab:walkthrough").assertIsNotSelected()
        tag("walkthrough-mission-card").assertExists()
        tag("walkthrough-mission:42").assertExists()
        tag("walkthrough-main-column").assertDoesNotExist()
        tag("walkthrough-chart:1").assertDoesNotExist()
        tag("walkthrough-tab:walkthrough").performClick()
        tag("walkthrough-chart:1").assertExists()
        tag("walkthrough-mission-card").assertDoesNotExist()
    }

    @Test
    fun theWideLayoutHasTheMissionCardBesideTheTimelineWithoutTabs() {
        show(full())
        tag("walkthrough-tabs").assertDoesNotExist()
        tag("walkthrough-mission-card").assertExists()
        tag("walkthrough-main-title").assertTextEquals("워크스루")
        tag("walkthrough-missions-title").assertTextEquals("미션")
        tag("walkthrough-missions-title-count").assertTextEquals("2 / 10 완료")
        assertTrue(left("walkthrough-mission-card") < left("walkthrough-chart:1"))
        assertEquals(top("walkthrough-mission-card"), top("walkthrough-chart:1"), 60f)
    }

    @Test
    fun theCurrentStepHasTheHighlightDotAndFinishedStepsShowACheck() {
        show(full())
        tag("walkthrough-now:c2").assertTextEquals("지금")
        tag("walkthrough-dot:c2").assertTextEquals("3")
        tag("walkthrough-dot:c0").assertTextEquals("\u2713")
        tag("walkthrough-dot:c1").assertTextEquals("\u2713")
        tag("walkthrough-dot:c3").assertTextEquals("4")
        tag("walkthrough-dot:c6").assertTextEquals("7")
        assertTrue(left("walkthrough-dot:c2") < left("walkthrough-quest:c2:51"))
    }

    @Test
    fun theCurrentViewKeepsItsSectionsWithoutDots() {
        show(full(), WalkthroughView.Current)
        tag("walkthrough-main-title").assertTextEquals("워크스루")
        tag("walkthrough-current:1").assertExists()
        tag("walkthrough-dot:n0").assertDoesNotExist()
        tag("walkthrough-chart:1").assertDoesNotExist()
    }

    @Test fun theBadgesMarkProgressAndManualChecks() {
        show(full())
        badge("walkthrough-mission-progress:42").assertTextEquals("진행 0/3")
        badge("walkthrough-mission-manual-badge:21").assertTextEquals("직접 확인")
        badge("walkthrough-mission-manual-badge:41").assertTextEquals("직접 확인")
        badge("walkthrough-mission-manual-badge:44").assertExists()
        badge("walkthrough-mission-manual-badge:42").assertDoesNotExist()
        badge("walkthrough-mission-progress:21").assertDoesNotExist()
        badge("walkthrough-mission-progress:41").assertDoesNotExist()
    }

    @Test fun thereAreNoQuestSwitchesAndNoLeftOutList() {
        show(full())
        compose.onAllNodes(isToggleable()).assertCountEquals(0)
        compose.onAllNodesWithText("제외한 퀘스트").assertCountEquals(0)
    }

    @Test fun krShowsTheViewSelectorAndJpDoesNot() {
        show(full())
        tag("walkthrough-view").assertExists()
        tag("walkthrough-view:Chart").assertIsSelected()
        tag("walkthrough-chart:1").assertExists()
    }

    @Test fun jpHasNoViewSelectorAndShowsTheCurrentStep() {
        show(full("JP", walkthrough(status = null, chart = null)))
        tag("walkthrough-mode").assertExists()
        tag("walkthrough-view").assertDoesNotExist()
        tag("walkthrough-current:1").assertExists()
        tag("walkthrough-chart:1").assertDoesNotExist()
    }

    @Test fun theCurrentViewShowsTheNextStoryAndTheRemainingMissions() {
        show(full(), view = WalkthroughView.Current)
        tag("walkthrough-chart:1").assertDoesNotExist()
        tag("walkthrough-current:1").assertExists()
        tag("walkthrough-current-step:0").assertExists()
        tag("walkthrough-quest:rest:50").assertExists()
        tag("walkthrough-count:rest:50").assertTextEquals("6회")
        assertTrue(top("walkthrough-quest:rest:50") < top("walkthrough-quest:rest:52"))
    }

    @Test fun anUnverifiedQuestInTheCurrentStepIsMarked() {
        show(full(), view = WalkthroughView.Current)
        tag("walkthrough-unverified:n1:51").assertTextEquals("조건 확인 필요")
        tag("walkthrough-unverified:rest:50").assertDoesNotExist()
    }

    @Test fun noQuestIsMarkedWhenNothingIsUnverified() {
        show(full(wt = walkthrough(current = current())), view = WalkthroughView.Current)
        compose.onAllNodesWithText("조건 확인 필요").assertCountEquals(0)
    }

    @Test fun modeSelectorCallsBack() {
        show(full())
        tag("walkthrough-mode:TopFirst").assertIsSelected()
        tag("walkthrough-mode:Stepwise").performClick()
        assertEquals(listOf(WalkthroughMode.Stepwise), modes)
    }

    @Test fun modeAndViewSelectorsWriteThePreference() {
        val context = fixture.context
        val sp = context.getSharedPreferences("walkthrough_ui", android.content.Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        val prefs = PrefsCore(PrefMaker(sp), context)
        val flow = MutableStateFlow(full().copy(mode = WalkthroughMode.TopFirst))
        val src = EventMissionsSource(
            flow,
            {},
            prefs.walkthroughView.asFlow().map(::walkthroughViewOf),
            { prefs.walkthroughMode.set(it.key()) },
            { prefs.walkthroughView.set(it.key()) },
        )
        show(flow.value, source = src)
        tag("walkthrough-mode:Stepwise").performClick()
        compose.waitForIdle()
        assertEquals("step", prefs.walkthroughMode.get())
        assertEquals(WalkthroughMode.Stepwise, walkthroughModeOf(prefs.walkthroughMode.get()))
        tag("walkthrough-view:Current").performClick()
        compose.waitForIdle()
        assertEquals("current", prefs.walkthroughView.get())
        tag("walkthrough-current:1").assertExists()
    }

    @Test fun viewSelectorCallsBack() {
        show(full())
        tag("walkthrough-view:Current").performClick()
        assertEquals(listOf(WalkthroughView.Current), views)
    }

    @Test fun theNowRowIsMarkedAndPassedRowsAreDimmed() {
        show(full())
        tag("walkthrough-now:c2").assertExists()
        tag("walkthrough-now:c0").assertDoesNotExist()
        tag("walkthrough-now:c3").assertDoesNotExist()
        val passed = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "지남")
        tag("walkthrough-step:0").assert(passed)
        tag("walkthrough-step:1").assert(passed)
        tag("walkthrough-step:2").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        tag("walkthrough-step:3").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test fun afterStoryQuestsAreListedHighestLevelFirst() {
        show(full())
        tag("walkthrough-quest:c5:50").assertExists()
        assertTrue(top("walkthrough-quest:c5:50") < top("walkthrough-quest:c5:51"))
        assertTrue(top("walkthrough-quest:c5:51") < top("walkthrough-quest:c5:52"))
        tag("walkthrough-count:c5:50").assertTextEquals("9회")
        tag("walkthrough-extra:c5").assertExists()
    }

    @Test fun chartStepsRenderTheirContent() {
        show(full())
        tag("walkthrough-quest:c1:51").assertExists()
        tag("walkthrough-count:c2:51").assertTextEquals("4회")
        tag("walkthrough-note:c2:0").assertTextContains("편성 필요")
        tag("walkthrough-note:c4:0").assertTextEquals("조건 확인 필요")
        tag("walkthrough-ex-farm:c6").assertExists()
        tag("walkthrough-ex-high:c6").assertExists()
    }

    @Test fun aStoppedChartShowsALocalizedLineAndNoEnglishReason() {
        val wt = walkthrough(
            status = listOf(StepStatus.Now),
            chart = listOf(
                WalkthroughStep.Stopped(
                    "blocked before 7 by missions [3]",
                    story(7, "7절"),
                    listOf(testMission(3), testMission(4)),
                ),
            ),
        )
        show(full(wt = wt))
        tag("walkthrough-stopped:c0").assertTextEquals("여기서 계산을 멈췄습니다: 7절 앞, 남은 미션 mission3, mission4")
        compose.onAllNodesWithText("blocked before", substring = true).assertCountEquals(0)
    }

    @Test fun aStoppedChartFallsBackToNumbersForEmptyNames() {
        val unnamed = testMission(3).let { it.copy(name = "") }
        val wt = walkthrough(
            status = listOf(StepStatus.Now),
            chart = listOf(WalkthroughStep.Stopped("blocked", story(94097607, ""), listOf(unnamed, testMission(4)))),
        )
        show(full(wt = wt))
        tag("walkthrough-stopped:c0").assertTextEquals("여기서 계산을 멈췄습니다: 94097607 앞, 남은 미션 미션 3, mission4")
    }

    @Test fun aMergedFirstClearShowsTheIncludingText() {
        val wt = walkthrough(
            status = listOf(StepStatus.Now),
            chart = listOf(
                WalkthroughStep.FreeRuns(
                    listOf(RouteItem(midQuest, 3), RouteItem(lowQuest, 2)),
                    listOf(testMission(41)),
                    emptyList(),
                    setOf(midQuest.id),
                ),
            ),
        )
        show(full(wt = wt))
        tag("walkthrough-count:c0:${midQuest.id}").assertTextEquals("3회 (첫 클리어 포함)")
        tag("walkthrough-count:c0:${lowQuest.id}").assertTextEquals("2회")
    }

    @Test fun aScriptedBattleNoteIsShown() {
        val wt = walkthrough(
            status = listOf(StepStatus.Now),
            chart = listOf(WalkthroughStep.StoryClear(listOf(story(1, "1절")), listOf(StepNote.ScriptedBattle))),
        )
        show(full(wt = wt))
        tag("walkthrough-note:c0:0").assertTextEquals("내구전·조건 종료 전투: 잡은 수만큼 덜 돌아도 됩니다")
    }

    @Test fun aStoppedChartWithoutDetailShowsThePlainLine() {
        val wt = walkthrough(status = listOf(StepStatus.Now), chart = listOf(WalkthroughStep.Stopped("step limit")))
        show(full(wt = wt))
        tag("walkthrough-stopped:c0").assertTextEquals("여기서 계산을 멈췄습니다")
        compose.onAllNodesWithText("step limit", substring = true).assertCountEquals(0)
    }

    @Test fun theExStepNamesTheMissionsThatOpenTheHighDifficultyQuest() {
        val wt = walkthrough().copy(missionNames = mapOf(100 to "고난이도 미션"))
        show(full(wt = wt))
        tag("walkthrough-ex-missions:c6").assertTextContains("고난이도 미션", substring = true)
    }

    @Test fun theExStepFallsBackToTheMissionNumber() {
        show(full())
        tag("walkthrough-ex-missions:c6").assertTextContains("미션 100", substring = true)
    }

    private fun heightOf(t: String) = tag(t).fetchSemanticsNode().size.height

    @Test
    @Config(qualifiers = "ko-w640dp-h360dp-hdpi")
    fun aShortWidePaneScrollsTheWholeSection() {
        show(full())
        assertTrue(left("walkthrough-missions-column") < left("walkthrough-main-column"))
        val min = with(compose.density) { 200.dp.toPx() }
        assertTrue(heightOf("walkthrough-main-column") >= min)
        assertTrue(heightOf("walkthrough-main-column") > heightOf("event-missions-section"))
        tag("event-missions-recalculate").performScrollTo().assertIsDisplayed()
        tag("walkthrough-step:0").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "ko-w1280dp-h800dp-hdpi")
    fun aTallWidePaneKeepsTheColumnsScrollingSeparately() {
        show(full())
        assertTrue(heightOf("walkthrough-main-column") <= heightOf("event-missions-section"))
        assertTrue(heightOf("walkthrough-missions-column") <= heightOf("event-missions-section"))
        assertEquals(heightOf("walkthrough-main-column"), heightOf("walkthrough-missions-column"))
    }

    @Test fun theMissionColumnShowsProgress() {
        show(full())
        tag("walkthrough-missions-title").assertTextEquals("미션")
        badge("walkthrough-mission-progress:42").assertTextEquals("진행 0/3")
        tag("event-mission-done:1").assertTextEquals("미션 2 / 10 완료")
    }

    @Test fun aPartyMissionIsInTheCheckGroupWithItsServantAndProgress() {
        show(full())
        tag("walkthrough-mission:41").assertDoesNotExist()
        tag("event-mission-party:41").assertExists().assertTextContains("mission41", substring = true)
        tag("event-mission-party:41").assertTextContains("샘플 서번트 1 편성 · 2 / 3", substring = true)
    }

    @Test fun severalPartyServantsAreJoinedAndAMissingNameFallsBackToItsNumber() {
        show(full())
        tag("event-mission-party:43").assertTextContains("샘플 서번트 1 / 서번트 #999 편성 · 0 / 3", substring = true)
    }

    @Test fun aPartyClassUsesTheClassNameAndAnUnknownClassItsNumber() {
        show(full())
        tag("event-mission-party:44").assertTextContains("세이버 / 클래스 #77 편성 · 0 / 3", substring = true)
    }

    @Test fun aPartyClassAboveSevenUsesItsExistingClassName() {
        show(full())
        tag("event-mission-party:45").assertTextContains("룰러 / 비스트 편성 · 0 / 3", substring = true)
    }

    @Test fun theMissionGroupsComeInOrderAndStartExpandedOrCollapsed() {
        show(full())
        val titles =
            listOf(
                "walkthrough-missions-title",
                "event-mission-party:41",
                "event-mission-cleared-list:1",
                "event-mission-waiting-list:1",
            )
        titles.zipWithNext().forEach { (a, b) -> assertTrue("$a above $b", top(a) < top(b)) }
        assertTrue(top("walkthrough-mission:42") < top("event-mission-party:41"))
        assertTrue(top("event-mission-manual:21") > top("event-mission-party:44"))
        assertTrue(top("event-mission-manual:21") < top("event-mission-cleared-list:1"))
        tag("event-mission-manual:21").assertExists()
        tag("event-mission-cleared:61").assertDoesNotExist()
        tag("event-mission-waiting:31").assertDoesNotExist()
        tag("event-mission-cleared-list:1-header").assertTextEquals("클리어한 미션 (2)")
    }

    @Test fun theClearedGroupListsTheDoneMissionsWhenOpened() {
        show(full())
        tag("event-mission-cleared-list:1-header").performClick()
        tag("event-mission-cleared:61").assertExists().assertTextEquals("mission61")
        tag("event-mission-cleared:62").assertExists()
    }

    @Test fun theClearedAndCheckGroupsAreHiddenWhenEmpty() {
        show(EventMissionUiState(testOverview(testEvent(1, plan = testPlan(routed = listOf(testMission(42)))))))
        badge("walkthrough-mission-manual-badge:42").assertDoesNotExist()
        tag("event-mission-cleared-list:1").assertDoesNotExist()
        tag("walkthrough-mission:42").assertExists()
    }

    @Test fun theCheckGroupShowsForManualMissionsAlone() {
        show(
            EventMissionUiState(
                testOverview(
                    testEvent(
                        1,
                        plan = testPlan(manual = listOf(ManualMission(testMission(21, manualReason = "loot"), "loot"))),
                    ),
                ),
            ),
        )
        badge("walkthrough-mission-manual-badge:21").assertExists()
        tag("event-mission-manual:21").assertExists()
    }

    @Test fun theCheckGroupShowsForPartyMissionsAlone() {
        show(
            EventMissionUiState(
                testOverview(
                    testEvent(
                        1,
                        plan = testPlan(routed = listOf(testMission(41, PartyNote(PartyNoteKind.Servant, setOf(1))))),
                    ),
                ),
            ),
        )
        badge("walkthrough-mission-manual-badge:41").assertExists()
    }

    @Test fun anEmptyProgressGroupSaysSo() {
        show(
            EventMissionUiState(
                testOverview(
                    testEvent(
                        1,
                        plan = testPlan(routed = listOf(testMission(41, PartyNote(PartyNoteKind.Servant, setOf(1))))),
                    ),
                ),
            ),
        )
        tag("walkthrough-missions-empty:1").assertExists()
        tag("event-mission-party:41").assertExists()
    }

    @Test fun noticesAreShown() {
        show(full())
        tag("event-mission-notice-no-state:1").assertExists()
        tag("event-mission-notice-jp:1").assertDoesNotExist()
        tag("event-missions-notice-cache").assertExists()
        tag("event-mission-random:1").assertExists()
        tag("event-mission-as-of:1").assertTextContains("일 전 기준", substring = true)
    }

    @Test fun manualWaitingAndLockedListsOpenWithTheirReasons() {
        show(full())
        tag("event-mission-manual:21").assertExists().assertTextContains("4 / 3 남음", substring = true)
        tag("event-mission-manual:21").assertTextContains("드롭 수집", substring = true)
        tag("event-mission-waiting-list:1-header").performClick()
        tag("event-mission-waiting:31").assertExists().assertTextContains("다른 미션 2개 달성 필요", substring = true)
        tag("event-mission-locked-list:1-header").performScrollTo().performClick()
        tag("event-mission-locked:13").assertExists().assertTextContains("퀘스트 99 클리어 필요", substring = true)
        tag("event-mission-no-enemy-list:1-header").performScrollTo().performClick()
        tag("event-mission-no-enemy:14").assertExists()
        tag("event-mission-no-phase:15").assertExists()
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

    @Test fun withoutAMissionEventTheSectionShowsTheImageAndTheTextOnly() {
        show(EventMissionUiState(testOverview()))
        tag("event-missions-none").assertExists().assertTextEquals("진행 중인 이벤트가 없습니다.")
        tag("event-missions-empty-image").assertExists()
        tag("walkthrough-selectors").assertDoesNotExist()
        tag("walkthrough-mode").assertDoesNotExist()
        tag("walkthrough-view").assertDoesNotExist()
        tag("event-missions-recalculate").assertDoesNotExist()
    }

    @Test fun anEndedEventOnlyShowsTheEmptyState() {
        show(EventMissionUiState(testOverview(testEvent(1, endedAt = 1))))
        tag("event-missions-empty-image").assertExists()
        tag("event-missions-recalculate").assertDoesNotExist()
    }

    @Test fun aLoadFailureWithoutEventsKeepsTheNoticeAndRecalculate() {
        show(EventMissionUiState(testOverview(issue = EventMissionIssue.Failed)))
        tag("event-missions-issue").assertExists()
        tag("event-missions-recalculate").assertExists().assertIsEnabled()
        tag("event-missions-empty-image").assertDoesNotExist()
        tag("walkthrough-selectors").assertDoesNotExist()
    }

    @Test fun whileLoadingTheSectionShowsTheLoadingTextAndNoSelectors() {
        show(EventMissionUiState(loading = true))
        tag("event-missions-loading").assertExists()
        tag("walkthrough-selectors").assertDoesNotExist()
        tag("event-missions-empty-image").assertDoesNotExist()
    }

    @Test fun theHeaderControlsAreCompact() {
        show(full())
        val max = with(compose.density) { 33.dp.toPx() }
        assertTrue(heightOf("walkthrough-mode") <= max)
        assertTrue(heightOf("walkthrough-view") <= max)
        assertTrue(heightOf("event-missions-recalculate") <= with(compose.density) { 49.dp.toPx() })
    }

    @Test fun anEndedEventIsHidden() {
        show(EventMissionUiState(testOverview(testEvent(1, endedAt = 1), testEvent(2, name = "Live"))))
        tag("event-mission-route:1").assertDoesNotExist()
        tag("event-mission-route:2").assertExists()
    }

    @Test fun anEventWithAnIssueShowsTheIssueAndNoChart() {
        show(EventMissionUiState(testOverview(testEvent(1, plan = null, issue = EventMissionIssue.DataMissing))))
        tag("event-mission-issue:1").assertExists()
        tag("walkthrough-chart:1").assertDoesNotExist()
    }

    @Test fun aWalkthroughIssueIsShownAndTheCurrentStepStaysVisible() {
        val wt = EventWalkthrough(current(), null, null, EventMissionIssue.TooManyQuests)
        show(full(wt = wt))
        tag("event-mission-walkthrough-issue:1").assertExists()
        tag("walkthrough-current:1").assertExists()
    }

    @Test fun solverErrorIsShown() {
        show(EventMissionUiState(testOverview(testEvent(1, plan = testPlan(solverError = "limit")))))
        tag("event-mission-solver-error:1").assertExists()
    }

    @Test
    @Config(qualifiers = "ko-w1280dp-h800dp-hdpi")
    fun screenshotChartWide() {
        show(full())
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("$SCREENSHOT_DIR/walkthrough/Chart_1280x800dp.png")
    }

    @Test
    @Config(qualifiers = "ko-w800dp-h1280dp-hdpi")
    fun screenshotCurrentTall() {
        show(full(), view = WalkthroughView.Current)
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("$SCREENSHOT_DIR/walkthrough/Current_800x1280dp.png")
    }

    @Test
    @Config(qualifiers = "ko-w360dp-h800dp-hdpi")
    fun screenshotPhoneWalkthroughTab() {
        show(full())
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("$SCREENSHOT_DIR/walkthrough/Phone_Walkthrough_360x800dp.png")
    }

    @Test
    @Config(qualifiers = "ko-w360dp-h800dp-hdpi")
    fun screenshotPhoneMissionTab() {
        show(full())
        tag("walkthrough-tab:missions").performClick()
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("$SCREENSHOT_DIR/walkthrough/Phone_Missions_360x800dp.png")
    }
}
