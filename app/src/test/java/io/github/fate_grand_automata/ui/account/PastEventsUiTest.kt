package io.github.fate_grand_automata.ui.account

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.fate_grand_automata.capture.DashboardData
import io.github.fate_grand_automata.capture.EventInfoLoaders
import io.github.fate_grand_automata.capture.EventInfoRawTables
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.RecordsKey
import io.github.fate_grand_automata.capture.chaldea.ChaldeaSyncManager
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.scripts.event.PastEventRow
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "ko-w360dp-h1200dp-hdpi")
class PastEventsUiTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    @get:Rule val tmp = TemporaryFolder()

    private fun show(source: PastEventsSource, open: (Int) -> Unit = {}) {
        compose.setContent { FGATheme { DashboardPastEventsSection(source, open) } }
        compose.waitForIdle()
    }

    private fun waitFor(tag: String) =
        compose.waitUntil(10_000) { compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun theListIsShownWithoutDownloadingAnyEventOrWarFile() {
        val fake = PastEventsFixture.source()
        show(PastEventsFixture.sourceOf(PastEventsFixture.loader(tmp.newFolder(), fake)))
        waitFor(pastEventTag(5))
        compose.onNodeWithTag(pastEventTag(5)).assertIsDisplayed()
        assertEquals(PastEventsFixture.LIST_PATHS, fake.requests.toList())
    }

    private fun showRow(joinedAt: Long) {
        val row = PastEventRow(5, "five", 1000L, 2000L, joinedAt, null)
        compose.setContent { FGATheme { PastEventRowCard(row) {} } }
        compose.waitForIdle()
    }

    @Test
    fun theRecordDateLineShowsWithTheRecordedLabelWhenNotAfterTheEnd() {
        showRow(1500L)
        compose.onNodeWithTag(pastEventRecordedTag(5), useUnmergedTree = true).assertExists()
        compose.onNodeWithText("기록", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun theRecordDateLineIsAbsentWhenTheRecordDateIsAfterTheEnd() {
        showRow(2001L)
        compose.onNodeWithTag(pastEventRecordedTag(5), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun openingARowDownloadsExactlyThatEventAndItsWarFiles() {
        val fake = PastEventsFixture.source()
        show(PastEventsFixture.sourceOf(PastEventsFixture.loader(tmp.newFolder(), fake)))
        waitFor(pastEventTag(5))
        compose.onNodeWithTag(pastEventTag(5)).performClick()
        waitFor("past-missions-count")
        assertEquals(PastEventsFixture.LIST_PATHS + PastEventsFixture.DETAIL_PATHS, fake.requests.toList())
    }

    @Test
    fun nothingIsDownloadedWhileAScriptRunsAndTheRetryShowsAfterwards() {
        val fake = PastEventsFixture.source()
        val loader = PastEventsFixture.loader(tmp.newFolder(), fake) { ChaldeaSyncManager.isScriptRunning }
        ChaldeaSyncManager.onScriptStart()
        try {
            show(PastEventsFixture.sourceOf(loader))
            waitFor(PAST_EVENTS_RETRY_TAG)
            assertEquals(emptyList<String>(), fake.requests.toList())
        } finally {
            ChaldeaSyncManager.onScriptEnd()
        }
        compose.onNodeWithTag(PAST_EVENTS_RETRY_TAG).performClick()
        waitFor(pastEventTag(5))
        assertEquals(PastEventsFixture.LIST_PATHS, fake.requests.toList())
    }

    @Test
    fun theDefaultLoaderWiringBlocksDownloadsWhileAScriptRuns() {
        val fake = PastEventsFixture.source()
        val loader = EventInfoLoaders.create(tmp.newFolder(), fake)
        ChaldeaSyncManager.onScriptStart()
        try {
            show(PastEventsFixture.sourceOf(loader))
            waitFor(PAST_EVENTS_RETRY_TAG)
            assertEquals(emptyList<String>(), fake.requests.toList())
        } finally {
            ChaldeaSyncManager.onScriptEnd()
        }
    }

    @Test
    fun openingARowDuringAScriptDownloadsNothing() {
        val fake = PastEventsFixture.source()
        var running = false
        val loader = PastEventsFixture.loader(tmp.newFolder(), fake) { running }
        show(PastEventsFixture.sourceOf(loader))
        waitFor(pastEventTag(5))
        fake.requests.clear()
        running = true
        compose.onNodeWithTag(pastEventTag(5)).performClick()
        waitFor(PAST_EVENTS_RETRY_TAG)
        assertEquals(emptyList<String>(), fake.requests.toList())
    }

    @Test
    fun theDetailShowsMissionCountsExpandableStatesPointsAndQuests() {
        show(PastEventsFixture.sourceOf(PastEventsFixture.loader(tmp.newFolder(), PastEventsFixture.source())))
        waitFor(pastEventTag(5))
        compose.onNodeWithTag(pastEventTag(5)).performClick()
        waitFor("past-missions-count")
        compose.onNodeWithTag(pastMissionTag(5001)).assertDoesNotExist()
        compose.onNodeWithTag(PAST_EVENTS_MISSIONS_TOGGLE_TAG).performClick()
        compose.onNodeWithTag(pastMissionTag(5001)).assertIsDisplayed()
        compose.onNodeWithTag(pastMissionTag(5003)).assertIsDisplayed()
        compose.onNodeWithTag("past-points:0").assertIsDisplayed()
        compose.onNodeWithTag(pastQuestTag(101)).assertIsDisplayed()
    }

    @Test
    fun anOldEventWithoutMissionRecordsSaysSoAndKeepsTheQuests() {
        val fake = PastEventsFixture.source()
        val raw = PastEventsFixture.raw()
        val noMissions = EventInfoRawTables(
            raw.events,
            raw.points,
            null,
            null,
            raw.quests,
            null,
            1,
        )
        val source = pastEventsSource(
            PastEventsFixture.loader(tmp.newFolder(), fake),
            flowOf(RecordsKey(1, "JP")),
            { noMissions },
            { 3000 },
        )
        show(source)
        waitFor(pastEventTag(5))
        compose.onNodeWithTag(pastEventTag(5)).performClick()
        waitFor(PAST_EVENTS_NO_MISSION_RECORDS_TAG)
        compose.onNodeWithTag(pastQuestTag(101)).assertIsDisplayed()
    }

    @Test
    fun aRunningEventIsOneRowThatOpensTheProgressScreenAndIsNotInTheList() {
        val running = BasicEvent(5, "five", "eventQuest", 1000, 4_000_000_000L, listOf(11, 12))
        val source = PastEventsSource(
            flowOf(PastEventsListState.Ready(emptyList(), listOf(running), false)),
            { PastEventDetailState.Loading },
            {},
        )
        val opened = mutableListOf<Int>()
        show(source) { opened += it }
        compose.onNodeWithTag(PAST_EVENTS_RUNNING_TAG).performClick()
        assertEquals(listOf(5), opened)
        assertTrue(compose.onAllNodesWithTag(pastEventTag(5)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun theLoaderListLeavesTheRunningEventOutOfTheRowsAndReturnsItSeparately() {
        val fake = PastEventsFixture.source()
        fake.bodies[PastEventsFixture.LIST_PATH] =
            """[{"id":5,"name":"five","type":"eventQuest","startedAt":1000,"endedAt":5000,"warIds":[11,12]}]"""
        val source = PastEventsFixture.sourceOf(PastEventsFixture.loader(tmp.newFolder(), fake))
        show(source)
        waitFor(PAST_EVENTS_RUNNING_TAG)
        assertTrue(compose.onAllNodesWithTag(pastEventTag(5)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun aRowWithoutARecordTimeInsideThePeriodShowsNoDate() {
        show(PastEventsFixture.sourceOf(PastEventsFixture.loader(tmp.newFolder(), PastEventsFixture.source())))
        waitFor(pastEventTag(5))
        compose.onNodeWithTag(pastEventTag(5)).assertIsDisplayed()
        compose.onNodeWithTag(pastEventRecordedTag(5), useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun aRowWithAPointTimeInsideThePeriodShowsTheRecordedDate() {
        val raw = PastEventsFixture.raw()
        val dated = EventInfoRawTables(
            raw.events,
            """[{"eventId":5,"groupId":0,"value":150,"createdAt":1500,"updatedAt":1900}]""",
            null,
            raw.missions,
            raw.quests,
            null,
            1,
        )
        val source = pastEventsSource(
            PastEventsFixture.loader(tmp.newFolder(), PastEventsFixture.source()),
            flowOf(RecordsKey(1, "JP")),
            { dated },
            { 3000 },
        )
        show(source)
        waitFor(pastEventTag(5))
        compose.onNodeWithTag(pastEventRecordedTag(5), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(pastEventRecordedTag(5), useUnmergedTree = true)
            .assertTextContains("기록", substring = true)
    }

    private val emptyData = DashboardData(
        profile = emptyMap(),
        snapshotTime = 0,
        lastUpdateTime = 0,
        game = null,
        resources = emptyMap(),
        freePaid = null,
        storage = null,
        servants = null,
        inventory = null,
        equips = null,
    )

    private fun showCollection(source: PastEventsSource?) {
        compose.setContent {
            FGATheme {
                androidx.compose.foundation.layout.Column {
                    DashboardCollectionSection(emptyData, GameNameMap(), null, source) {}
                }
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun theCollectionSectionHasAPastEventsButtonThatOpensTheListAndBackReturns() {
        val source = PastEventsFixture.sourceOf(PastEventsFixture.loader(tmp.newFolder(), PastEventsFixture.source()))
        showCollection(source)
        compose.onNodeWithTag(PAST_EVENTS_BUTTON_TAG).assertIsDisplayed()
        compose.onNodeWithText("지난 이벤트").assertIsDisplayed()
        compose.onNodeWithTag(PAST_EVENTS_BUTTON_TAG).performClick()
        waitFor(pastEventTag(5))
        compose.onNodeWithTag(pastEventTag(5)).assertIsDisplayed()
        compose.onNodeWithTag(PAST_EVENTS_BUTTON_TAG).assertDoesNotExist()
        androidx.test.espresso.Espresso.pressBack()
        compose.waitForIdle()
        compose.onNodeWithTag(PAST_EVENTS_BUTTON_TAG).assertIsDisplayed()
    }

    @Test
    fun withoutAPastEventsSourceTheCollectionSectionHasNoButton() {
        showCollection(null)
        compose.onNodeWithTag(PAST_EVENTS_BUTTON_TAG).assertDoesNotExist()
    }
}
