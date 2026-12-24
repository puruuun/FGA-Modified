package io.github.fate_grand_automata.ui.main

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.CaptureMainState
import io.github.fate_grand_automata.capture.mainProfiles
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.home.EventColumn
import io.github.fate_grand_automata.ui.home.HomeEventsState
import io.github.fate_grand_automata.ui.home.RecentRunsBlockContent
import io.github.fate_grand_automata.ui.home.RunningEventsBlockContent
import io.github.fate_grand_automata.ui.home.recentRunsState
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
class ForkFirstScreenTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private var destination: MainScreenDestinations? = null
    private var overlayToggles = 0
    private var accessibilityToggles = 0
    private var captureToggles = 0

    private fun home(
        capture: CaptureMainState = CaptureMainState(),
        accessibility: Boolean = true,
        overlay: Boolean = false,
        configured: Boolean = false,
        reconnecting: Boolean = false,
        events: @androidx.compose.runtime.Composable () -> Unit = {},
        recentRuns: @androidx.compose.runtime.Composable () -> Unit = {},
        topScripts: @androidx.compose.runtime.Composable () -> Unit = {},
        recentChanges: @androidx.compose.runtime.Composable () -> Unit = {},
    ) {
        compose.setContent {
            FGATheme {
                MainScreenContent(
                    navigate = { destination = it },
                    overlayServiceStarted = overlay,
                    toggleOverlayService = { overlayToggles++ },
                    accessibilityServiceStarted = accessibility,
                    configured = configured,
                    reconnecting = reconnecting,
                    toggleAccessibilityService = { accessibilityToggles++ },
                    capture = capture,
                    toggleCapture = { captureToggles++ },
                    events = events,
                    recentRuns = recentRuns,
                    topScripts = topScripts,
                    recentChanges = recentChanges,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    @Test
    @Config(qualifiers = "en-w840dp-h800dp-hdpi")
    fun theBuildLabelFollowsTheAppNameAndTheAccessibilityStatusStaysOnTheRight() {
        home()
        compose.onNodeWithTag(HOME_TITLE_TAG).assertIsDisplayed()
            .assertTextEquals(context.getString(R.string.app_name))
        val title = bounds(HOME_TITLE_TAG)
        val badge = bounds("buildBadge")
        val status = bounds("accessibilityStatus")
        val bounds = "title=$title badge=$badge status=$status"
        assertEquals(bounds, 8 * density(), badge.left - title.right, 1f)
        assertTrue(bounds, badge.right <= status.left)
        assertTrue(bounds, badge.top < title.bottom && title.top < badge.bottom)
        assertTrue(bounds, status.top < title.bottom && title.top < status.bottom)
    }

    @Test fun onANarrowPhoneTheBuildLabelStaysBesideTheNameAndTheStatusWrapsBelow() {
        home()
        compose.onNodeWithTag(HOME_TITLE_TAG).assertIsDisplayed()
            .assertTextEquals(context.getString(R.string.app_name))
        val title = bounds(HOME_TITLE_TAG)
        val badge = bounds("buildBadge")
        val status = bounds("accessibilityStatus")
        val bounds = "title=$title badge=$badge status=$status"
        assertEquals(bounds, 8 * density(), badge.left - title.right, 1f)
        assertTrue(bounds, title.bottom <= status.top)
        assertTrue(bounds, badge.bottom <= status.top)
        assertTrue(bounds, status.right <= compose.onRoot().fetchSemanticsNode().boundsInRoot.right)
    }

    private fun textStyle(tag: String): androidx.compose.ui.text.TextStyle {
        val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        val node = compose.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        val target = if (node.config.contains(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)) {
            node
        } else {
            node.children.first()
        }
        target.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        return results.single().layoutInput.style
    }

    @Test fun theBuildLabelUsesTheSameTextStyleAsTheAppNameAndHasNoBox() {
        home()
        val title = textStyle(HOME_TITLE_TAG)
        val build = textStyle("buildBadge")
        assertEquals(title.fontSize, build.fontSize)
        assertEquals(title.fontWeight, build.fontWeight)
        assertEquals(title.color, build.color)
        assertEquals(title.fontFamily, build.fontFamily)
        assertEquals(title.lineHeight, build.lineHeight)
        assertEquals(title.letterSpacing, build.letterSpacing)
        val label = bounds("buildBadge")
        assertEquals(
            compose.onNodeWithTag("buildBadge").fetchSemanticsNode().children.first().boundsInRoot.width,
            label.width,
            1f,
        )
    }

    @Test fun theAppNameAndTheBuildLabelUseTheSameStyleAsTheAccessibilityChipText() {
        home()
        val chip = textStyle("accessibilityStatus")
        listOf(textStyle(HOME_TITLE_TAG), textStyle("buildBadge")).forEach {
            assertEquals(chip.fontSize, it.fontSize)
            assertEquals(chip.fontWeight, it.fontWeight)
            assertEquals(chip.lineHeight, it.lineHeight)
            assertEquals(chip.letterSpacing, it.letterSpacing)
            assertEquals(chip.fontFamily, it.fontFamily)
        }
    }

    @Test
    @Config(qualifiers = "en-w840dp-h800dp-hdpi")
    fun theTitleTheBuildLabelAndTheChipShareOneCentreLine() {
        home()
        val centres = listOf(HOME_TITLE_TAG, "buildBadge", "accessibilityStatus").map { bounds(it).center.y }
        centres.forEach { assertEquals(centres.toString(), centres[0], it, 1.5f) }
    }

    @Test fun theHomeHasNoMenuCardChecklistOrScriptGuide() {
        home()
        listOf(
            R.string.p_battle_config,
            R.string.p_logs,
            R.string.p_more_options,
            R.string.setup_title,
            R.string.home_scripts_title,
        ).forEach { compose.onNodeWithText(context.getString(it)).assertDoesNotExist() }
    }

    @Test fun theAccountRowIsHiddenWithoutAnAccount() {
        home()
        compose.onNodeWithTag(HOME_ACCOUNTS_TAG).assertDoesNotExist()
        compose.onNodeWithText("마스터 1").assertDoesNotExist()
    }

    @Test fun theAccountRowFollowsTheHeaderAndOpensTheDashboard() {
        home(CaptureMainState(profiles = mainProfiles(2)))
        compose.onNodeWithTag(HOME_ACCOUNTS_TAG).assertIsDisplayed()
        compose.onNodeWithText("마스터 1").assertIsDisplayed().performClick()
        assertEquals(MainScreenDestinations.AccountDashboard("sample-1"), destination)
        assertTrue(
            bounds(HOME_TITLE_TAG).bottom <= compose.onNodeWithText("마스터 1").fetchSemanticsNode().boundsInRoot.top,
        )
    }

    @Test fun theBadgeOpensReleasesAndConnectedAccessibilityCannotBeDisabledByATap() {
        home(accessibility = true)
        compose.onNodeWithTag("buildBadge").performClick()
        assertEquals(MainScreenDestinations.Releases, destination)
        compose.onNodeWithTag("accessibilityStatus").assertIsNotEnabled()
        assertEquals(0, accessibilityToggles)
    }

    @Test fun authorizedServiceWaitsForARealConnection() {
        home(accessibility = false, configured = true, reconnecting = true)
        compose.onNodeWithText(context.getString(R.string.accessibility_status_connecting)).assertIsDisplayed()
        compose.onNodeWithTag("accessibilityStatus").assertIsNotEnabled()
    }

    @Test fun disconnectedServiceIsNotReportedAsDisabled() {
        home(accessibility = false, configured = true)
        compose.onNodeWithText(context.getString(R.string.accessibility_status_disconnected)).assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.accessibility_status_disabled)).assertDoesNotExist()
    }

    @Test fun accessibilityCannotBeTurnedOffWhileTheOverlayRuns() {
        home(accessibility = true, overlay = true)
        compose.onNodeWithTag("accessibilityStatus").assertIsNotEnabled()
    }

    @Test fun accessibilityCanBeTurnedOnWhileTheOverlayRuns() {
        home(accessibility = false, overlay = true)
        compose.onNodeWithTag("accessibilityStatus").assertIsEnabled().performClick()
        assertEquals(1, accessibilityToggles)
    }

    @Test fun theStartButtonsCallTheirToggles() {
        home(CaptureMainState(showButton = true))
        compose.onNodeWithText(context.getString(R.string.start_service), useUnmergedTree = true).performClick()
        assertEquals(1, overlayToggles)
        assertEquals(0, captureToggles)
        compose.onNodeWithText(context.getString(R.string.capture_main_start)).performClick()
        assertEquals(1, captureToggles)
        assertEquals(1, overlayToggles)
        assertEquals(0, accessibilityToggles)
        assertEquals(null, destination)
    }

    @Test fun theStopButtonsCallTheSameToggles() {
        home(CaptureMainState(showButton = true, running = true), overlay = true)
        compose.onNodeWithText(context.getString(R.string.stop_service), useUnmergedTree = true).performClick()
        compose.onNodeWithText(context.getString(R.string.capture_main_stop)).performClick()
        assertEquals(1, overlayToggles)
        assertEquals(1, captureToggles)
        assertEquals(0, accessibilityToggles)
        assertEquals(null, destination)
    }

    @Test fun theCaptureButtonIsHiddenWhenLogCollectionCannotRun() {
        home(CaptureMainState(showButton = false))
        compose.onNodeWithText(context.getString(R.string.capture_main_start)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.start_service), useUnmergedTree = true).assertIsDisplayed()
    }

    @Test fun theButtonsFloatAtTheBottomRightInTheirOrderWithoutAStrip() {
        home(CaptureMainState(showButton = true))
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val list = bounds(HOME_LIST_TAG)
        val buttons = bounds(HOME_BUTTONS_TAG)
        val capture = compose.onNodeWithText(context.getString(R.string.capture_main_start))
            .fetchSemanticsNode().boundsInRoot
        val service = compose.onNodeWithText(context.getString(R.string.start_service), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val found = "root=$root list=$list buttons=$buttons capture=$capture service=$service"
        assertEquals(found, root.bottom, list.bottom, 1f)
        assertEquals(found, root.bottom, buttons.bottom, 1f)
        assertEquals(found, root.right, buttons.right, 1f)
        assertTrue(found, buttons.top > list.top)
        assertTrue(found, capture.right <= service.left || capture.bottom <= service.top)
    }

    @Test fun theLastBlockScrollsClearOfTheButtons() {
        home(
            CaptureMainState(showButton = true, profiles = mainProfiles(1)),
            recentChanges = {
                Column {
                    Spacer(Modifier.height(1500.dp))
                    Text("last block", Modifier.padding(16.dp).testTag("last-block"))
                }
            },
        )
        repeat(10) { compose.onNodeWithTag(HOME_LIST_TAG).performTouchInput { swipeUp() } }
        compose.waitForIdle()
        val last = bounds("last-block")
        val buttons = bounds(HOME_BUTTONS_TAG)
        val service = compose.onNodeWithText(context.getString(R.string.start_service), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue(last.bottom <= buttons.top)
        assertTrue(bounds(HOME_LIST_TAG).bottom - last.bottom >= service.height)
    }

    @Test fun theBlockPlacesComeAfterTheAccountsInOrder() {
        home(
            CaptureMainState(profiles = mainProfiles(1)),
            events = { Box(Modifier.fillMaxWidth().height(40.dp).testTag("events")) },
            recentRuns = { Box(Modifier.fillMaxWidth().height(40.dp).testTag("recent-runs")) },
            topScripts = { Box(Modifier.fillMaxWidth().height(40.dp).testTag("top-scripts")) },
            recentChanges = { Box(Modifier.fillMaxWidth().height(40.dp).testTag("recent-changes")) },
        )
        val account = compose.onNodeWithText("마스터 1").fetchSemanticsNode().boundsInRoot
        val order = "account=$account events=${bounds(
            "events",
        )} runs=${bounds("recent-runs")} top=${bounds("top-scripts")} changes=${bounds("recent-changes")}"
        assertTrue(order, account.bottom <= bounds("events").top)
        assertTrue(order, bounds("events").bottom <= bounds("recent-runs").top)
        assertTrue(order, bounds("recent-runs").bottom <= bounds("top-scripts").top)
        assertTrue(order, bounds("top-scripts").bottom <= bounds("recent-changes").top)
    }

    private fun assertAccountsFirstAfterTheHeader() {
        homeWithBlocks()
        val title = bounds(HOME_TITLE_TAG)
        val status = bounds("accessibilityStatus")
        val accounts = bounds(HOME_ACCOUNTS_TAG)
        val list = bounds(HOME_LIST_TAG)
        val found = "title=$title status=$status accounts=$accounts list=$list"
        assertTrue(found, accounts.top >= maxOf(title.bottom, status.bottom))
        slots().forEach { assertTrue("$it $found", accounts.bottom <= bounds(it).top) }
        assertEquals(found, list.left, accounts.left, 1f)
        assertEquals(found, list.right, accounts.right, 1f)
    }

    @Test fun theAccountRowIsTheFirstBlockAfterTheHeaderOnAPhone() = assertAccountsFirstAfterTheHeader()

    @Test
    @Config(qualifiers = "en-w1020dp-h700dp-hdpi")
    fun theAccountRowIsTheFirstBlockAfterTheHeaderAndSpansTheFullWidthAtTabletLandscape() =
        assertAccountsFirstAfterTheHeader()

    @Test
    @Config(qualifiers = "en-w1020dp-h700dp-hdpi")
    fun tappingAnAccountOpensItsDashboardAtTabletLandscape() {
        homeWithBlocks()
        compose.onNodeWithText("마스터 1").performClick()
        assertEquals(MainScreenDestinations.AccountDashboard("sample-1"), destination)
    }

    private fun slots() = listOf("events", "recent-runs", "top-scripts", "recent-changes")

    private fun homeWithBlocks(present: Set<String> = slots().toSet(), heights: Map<String, Int> = emptyMap()) {
        fun slot(tag: String): @androidx.compose.runtime.Composable () -> Unit = {
            if (tag in present) Box(Modifier.fillMaxWidth().height((heights[tag] ?: 40).dp).testTag(tag))
        }
        home(
            CaptureMainState(profiles = mainProfiles(1)),
            events = slot("events"),
            recentRuns = slot("recent-runs"),
            topScripts = slot("top-scripts"),
            recentChanges = slot("recent-changes"),
        )
    }

    private fun density() = context.resources.displayMetrics.density

    private fun found(present: Collection<String> = slots()) = present.joinToString { "$it=${bounds(it)}" }

    @Test
    @Config(qualifiers = "en-w839dp-h800dp-hdpi")
    fun justBelowEightHundredFortyDpTheBlocksStayInOneColumn() {
        homeWithBlocks()
        assertEquals(bounds("events").left, bounds("recent-changes").left, 1f)
        assertTrue(bounds("events").bottom <= bounds("recent-runs").top)
        assertTrue(bounds("top-scripts").bottom <= bounds("recent-changes").top)
    }

    @Test
    @Config(qualifiers = "en-w840dp-h800dp-hdpi")
    fun atEightHundredFortyDpTheBlocksGoToTwoColumns() {
        homeWithBlocks()
        assertTrue(found(), bounds("events").right <= bounds("recent-changes").left)
        assertTrue(found(), bounds("recent-runs").right <= bounds("recent-changes").left)
    }

    @Test
    @Config(qualifiers = "en-w959dp-h800dp-hdpi")
    fun justBelowNineHundredSixtyDpThereAreTwoColumns() {
        homeWithBlocks()
        assertEquals(found(), bounds("events").left, bounds("recent-runs").left, 1f)
        assertTrue(found(), bounds("recent-runs").right <= bounds("recent-changes").left)
    }

    @Test
    @Config(qualifiers = "en-w960dp-h800dp-hdpi")
    fun atNineHundredSixtyDpThereAreThreeColumns() {
        homeWithBlocks()
        assertTrue(found(), bounds("events").right <= bounds("recent-runs").left)
        assertTrue(found(), bounds("recent-runs").right <= bounds("recent-changes").left)
    }

    @Test
    @Config(qualifiers = "en-w900dp-h800dp-hdpi")
    fun inTwoColumnsTheEventsAndRecentRunsStackInTheLeftColumn() {
        homeWithBlocks()
        assertEquals(found(), bounds("events").left, bounds("recent-runs").left, 1f)
        assertEquals(found(), bounds("events").bottom, bounds("recent-runs").top, 1f)
        assertEquals(found(), bounds("events").top, bounds("recent-changes").top, 1f)
    }

    @Test
    @Config(qualifiers = "en-w900dp-h800dp-hdpi")
    fun inTwoColumnsTheTopScriptsGoUnderTheShorterRightColumn() {
        homeWithBlocks()
        assertEquals(found(), bounds("recent-changes").left, bounds("top-scripts").left, 1f)
        assertEquals(found(), bounds("recent-changes").bottom, bounds("top-scripts").top, 1f)
    }

    @Test
    @Config(qualifiers = "en-w900dp-h800dp-hdpi")
    fun inTwoColumnsTheTopScriptsGoUnderTheShorterLeftColumnWhenTheChangesAreTall() {
        homeWithBlocks(heights = mapOf("recent-changes" to 400))
        assertEquals(found(), bounds("events").left, bounds("top-scripts").left, 1f)
        assertEquals(found(), bounds("recent-runs").bottom, bounds("top-scripts").top, 1f)
    }

    @Test
    @Config(qualifiers = "en-w900dp-h800dp-hdpi")
    fun inTwoColumnsATallRightBlockLeavesNoGapUnderTheEvents() {
        homeWithBlocks(heights = mapOf("recent-changes" to 400))
        assertTrue(found(), bounds("recent-changes").height > 2 * bounds("events").height)
        assertEquals(found(), bounds("events").bottom, bounds("recent-runs").top, 1f)
    }

    @Test
    @Config(qualifiers = "en-w900dp-h800dp-hdpi")
    fun inTwoColumnsWithoutRecentChangesTheLeftBlocksSpanTheFullWidth() {
        val present = slots() - "recent-changes"
        homeWithBlocks(present.toSet())
        val list = bounds(HOME_LIST_TAG)
        present.forEach {
            assertEquals(found(present), list.left + 16 * density(), bounds(it).left, 1f)
            assertEquals(found(present), list.right - 16 * density(), bounds(it).right, 1f)
        }
    }

    @Test
    @Config(qualifiers = "en-w900dp-h800dp-hdpi")
    fun inTwoColumnsWithoutAnyLeftBlockRecentChangesSpansTheFullWidth() {
        homeWithBlocks(setOf("recent-changes"))
        val list = bounds(HOME_LIST_TAG)
        assertEquals(list.left + 16 * density(), bounds("recent-changes").left, 1f)
        assertEquals(list.right - 16 * density(), bounds("recent-changes").right, 1f)
    }

    @Test
    @Config(qualifiers = "en-w1020dp-h700dp-hdpi")
    fun inThreeColumnsTheFirstThreeBlocksSitSideBySideInOrderAtTheSameTop() {
        homeWithBlocks()
        assertTrue(found(), bounds("events").right <= bounds("recent-runs").left)
        assertTrue(found(), bounds("recent-runs").right <= bounds("recent-changes").left)
        assertEquals(found(), bounds("events").top, bounds("recent-runs").top, 1f)
        assertEquals(found(), bounds("events").top, bounds("recent-changes").top, 1f)
        val account = compose.onNodeWithText("마스터 1").fetchSemanticsNode().boundsInRoot
        assertTrue(found(), account.bottom <= bounds("events").top)
    }

    @Test
    @Config(qualifiers = "en-w1020dp-h700dp-hdpi")
    fun inThreeColumnsTheTopScriptsGoUnderTheShortestColumn() {
        homeWithBlocks(heights = mapOf("events" to 80, "recent-runs" to 40, "recent-changes" to 60))
        assertEquals(found(), bounds("recent-runs").left, bounds("top-scripts").left, 1f)
        assertEquals(found(), bounds("recent-runs").bottom, bounds("top-scripts").top, 1f)
    }

    @Test
    @Config(qualifiers = "en-w1020dp-h700dp-hdpi")
    fun inThreeColumnsTheTopScriptsFollowTheShortestColumnWhenAnotherIsShortest() {
        homeWithBlocks(heights = mapOf("events" to 80, "recent-runs" to 60, "recent-changes" to 40))
        assertEquals(found(), bounds("recent-changes").left, bounds("top-scripts").left, 1f)
        assertEquals(found(), bounds("recent-changes").bottom, bounds("top-scripts").top, 1f)
    }

    @Test
    @Config(qualifiers = "en-w1020dp-h700dp-hdpi")
    fun inThreeColumnsATallBlockLeavesNoGapUnderTheOthers() {
        homeWithBlocks(heights = mapOf("recent-changes" to 400))
        assertTrue(found(), bounds("recent-changes").height > 2 * bounds("events").height)
        assertEquals(found(), bounds("events").bottom, bounds("top-scripts").top, 1f)
    }

    @Test
    @Config(qualifiers = "en-w1020dp-h700dp-hdpi")
    fun inThreeColumnsAMissingBlockLetsTheOthersUseItsColumn() {
        val present = slots() - "recent-runs"
        homeWithBlocks(present.toSet())
        assertEquals(found(present), bounds("events").top, bounds("recent-changes").top, 1f)
        assertEquals(found(present), bounds("events").top, bounds("top-scripts").top, 1f)
        assertTrue(found(present), bounds("events").right <= bounds("recent-changes").left)
        assertTrue(found(present), bounds("recent-changes").right <= bounds("top-scripts").left)
    }

    @Test
    @Config(qualifiers = "en-w1020dp-h700dp-hdpi")
    fun inThreeColumnsWithOnlyRecentChangesItTakesTheFirstColumn() {
        homeWithBlocks(setOf("recent-changes"))
        val list = bounds(HOME_LIST_TAG)
        assertEquals(list.left + 16 * density(), bounds("recent-changes").left, 1f)
    }

    @Test fun inOneColumnTheBlocksStartAtTheSixteenDpEdge() {
        homeWithBlocks()
        slots().forEach { assertEquals(16 * density(), bounds(it).left, 1f) }
    }

    @Test fun theRealEventsBlockComesBeforeTheRecentRunsBlock() {
        val event = BasicEvent(1, "Event", "eventQuest", 0, 200_000, listOf(1))
        home(
            CaptureMainState(profiles = mainProfiles(1)),
            events = {
                RunningEventsBlockContent(HomeEventsState(listOf(EventColumn("KR", listOf(event), null)), 100_000), {
                        _,
                        _,
                    ->
                })
            },
            recentRuns = { RecentRunsBlockContent(recentRunsState(listOf(battleLogFixture("a")))) },
        )
        val account = compose.onNodeWithText("마스터 1").fetchSemanticsNode().boundsInRoot
        val events = bounds("home-events-column:KR")
        val runs = bounds("home-recent-runs")
        assertTrue(account.bottom <= events.top)
        assertTrue(events.bottom <= runs.top)
    }
}
