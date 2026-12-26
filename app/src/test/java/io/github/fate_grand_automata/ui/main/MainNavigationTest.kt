package io.github.fate_grand_automata.ui.main

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.VectorIcon
import io.github.fate_grand_automata.ui.more.ToolsContent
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
class MainNavigationTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun layout(currentTab: TopLevelDestination?, onSelect: (TopLevelDestination) -> Unit = {}) {
        compose.setContent {
            FGATheme {
                MainTabLayout(currentTab, wideNavigation(), onSelect) { modifier ->
                    Box(modifier.fillMaxSize()) { Text("content") }
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun theTabsAreHomeAutoSkillLogToolsAndOptions() {
        assertEquals(
            listOf(Route.Home, Route.BattleConfigList, Route.Logs, Route.Tools, Route.MoreOptions),
            TopLevelDestination.entries.map { it.route },
        )
        assertEquals(
            listOf(
                R.string.nav_home,
                R.string.p_battle_config,
                R.string.p_logs,
                R.string.nav_tools,
                R.string.nav_options,
            ),
            TopLevelDestination.entries.map { it.label },
        )
    }

    @Test fun theTabIconsAreHouseSwordsHistoryPuzzleAndSettings() {
        fun vector(tab: TopLevelDestination) = (tab.icon as VectorIcon.Vector).vector
        assertEquals(Icons.Default.Home, vector(TopLevelDestination.Home))
        assertEquals(R.drawable.ic_swords, (TopLevelDestination.BattleConfigs.icon as VectorIcon.Drawable).res)
        assertEquals(Icons.Default.History, vector(TopLevelDestination.Logs))
        assertEquals(Icons.Default.Extension, vector(TopLevelDestination.Tools))
        assertEquals(Icons.Default.Settings, vector(TopLevelDestination.Options))
    }

    @Test fun theLabelsShowInTheBarInOrder() {
        layout(TopLevelDestination.Home)
        val lefts = TopLevelDestination.entries.map {
            compose.onNodeWithText(context.getString(it.label)).fetchSemanticsNode().boundsInRoot.left
        }
        assertEquals(lefts.sorted(), lefts)
        compose.onNodeWithTag(mainTabTag(TopLevelDestination.Home)).assertIsSelected()
    }

    @Test fun theBottomBarStaysShortAndTheContentShowsAboveIt() {
        layout(TopLevelDestination.Home)
        val bar = compose.onNodeWithTag(MAIN_NAVIGATION_BAR_TAG).fetchSemanticsNode().boundsInRoot
        val content = compose.onNodeWithText("content").fetchSemanticsNode().boundsInRoot
        val density = compose.density.density
        assertTrue("bar=$bar", bar.height / density <= 100f)
        assertTrue("content=$content bar=$bar", content.height > 0f && content.bottom <= bar.top)
        compose.onNodeWithText("content").assertIsDisplayed()
    }

    @Test fun aNarrowScreenGetsTheBottomBar() {
        layout(TopLevelDestination.Home)
        compose.onNodeWithTag(MAIN_NAVIGATION_BAR_TAG).assertExists()
        compose.onNodeWithTag(MAIN_NAVIGATION_RAIL_TAG).assertDoesNotExist()
        val bar = compose.onNodeWithTag(MAIN_NAVIGATION_BAR_TAG).fetchSemanticsNode().boundsInRoot
        val content = compose.onNodeWithText("content").fetchSemanticsNode().boundsInRoot
        assertTrue(content.bottom <= bar.top)
    }

    @Test
    @Config(qualifiers = "en-w599dp-h800dp-hdpi")
    fun justBelowSixHundredDpStillGetsTheBar() {
        layout(TopLevelDestination.Tools)
        compose.onNodeWithTag(MAIN_NAVIGATION_BAR_TAG).assertExists()
        compose.onNodeWithTag(MAIN_NAVIGATION_RAIL_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en-w1280dp-h800dp-hdpi")
    fun aWideScreenGetsTheLeftRail() {
        layout(TopLevelDestination.Logs)
        compose.onNodeWithTag(MAIN_NAVIGATION_RAIL_TAG).assertExists()
        compose.onNodeWithTag(MAIN_NAVIGATION_BAR_TAG).assertDoesNotExist()
        val rail = compose.onNodeWithTag(MAIN_NAVIGATION_RAIL_TAG).fetchSemanticsNode().boundsInRoot
        val content = compose.onNodeWithText("content").fetchSemanticsNode().boundsInRoot
        assertTrue(rail.right <= content.left)
        compose.onNodeWithTag(mainTabTag(TopLevelDestination.Logs)).assertIsSelected()
    }

    @Test
    @Config(qualifiers = "ko-w800dp-h300dp-hdpi")
    fun aShortRailScrollsToOptionsWithoutMovingTheContent() {
        var selected: TopLevelDestination? = null
        layout(TopLevelDestination.Home) { selected = it }
        val content = compose.onNodeWithText("content")
        val before = content.fetchSemanticsNode().boundsInRoot
        val options = compose.onNodeWithTag(mainTabTag(TopLevelDestination.Options))
        val minHeight = 48f * compose.density.density
        compose.mainClock.advanceTimeBy(250)
        val clipped = options.fetchSemanticsNode().boundsInRoot
        assertTrue("before: $clipped", clipped.height < minHeight)
        compose.onNodeWithTag(MAIN_NAVIGATION_RAIL_TAG).performTouchInput { swipeUp() }
        compose.waitForIdle()
        val visible = options.fetchSemanticsNode().boundsInRoot
        assertTrue("after: $visible", visible.height >= minHeight)
        assertTrue(railLabel(TopLevelDestination.Options).height > 0f)
        options.performTouchInput { click() }
        compose.waitForIdle()
        assertEquals(TopLevelDestination.Options, selected)
        assertEquals(before, content.fetchSemanticsNode().boundsInRoot)
    }

    @Test
    @Config(qualifiers = "ko-w1280dp-h800dp-hdpi")
    fun aRailThatFitsDoesNotMoveWhenSwiped() {
        layout(TopLevelDestination.Home)
        val home = compose.onNodeWithTag(mainTabTag(TopLevelDestination.Home))
        val before = home.fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag(MAIN_NAVIGATION_RAIL_TAG).performTouchInput { swipeUp() }
        assertEquals(before, home.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithTag(mainTabTag(TopLevelDestination.Options)).assertIsDisplayed()
    }

    @Test fun aSubScreenShowsNeitherBarNorRail() {
        listOf(Route.AccountDashboard("1"), Route.FriendManager(), Route.EventProgress(), Route.GainsTracker).forEach {
            assertEquals(null, TopLevelDestination.of(it))
        }
        layout(TopLevelDestination.of(Route.AccountDashboard("1")))
        compose.onNodeWithTag(MAIN_NAVIGATION_BAR_TAG).assertDoesNotExist()
        compose.onNodeWithTag(MAIN_NAVIGATION_RAIL_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "en-w1280dp-h800dp-hdpi")
    fun aSubScreenOnAWideScreenShowsNoRail() {
        layout(null)
        compose.onNodeWithTag(MAIN_NAVIGATION_RAIL_TAG).assertDoesNotExist()
    }

    @Test fun selectingATabKeepsHomeAtTheBottom() {
        val stack = mutableListOf<NavKey>(Route.Home, Route.AccountDashboard("1"))
        selectTab(stack, TopLevelDestination.Logs)
        assertEquals(listOf(Route.Home, Route.Logs), stack)
        selectTab(stack, TopLevelDestination.Tools)
        assertEquals(listOf(Route.Home, Route.Tools), stack)
        stack.add(Route.EventProgress())
        selectTab(stack, TopLevelDestination.Home)
        assertEquals(listOf<NavKey>(Route.Home), stack)
    }

    @Test fun theSelectedTabSurvivesRecreation() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            FGATheme {
                val backStack = rememberMainBackStack(Route.Home)
                MainTabLayout(
                    TopLevelDestination.of(backStack.lastOrNull() as? Route),
                    false,
                    { selectTab(backStack, it) },
                ) {}
            }
        }
        compose.onNodeWithTag(mainTabTag(TopLevelDestination.Tools)).performClick()
        compose.onNodeWithTag(mainTabTag(TopLevelDestination.Tools)).assertIsSelected()
        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithTag(mainTabTag(TopLevelDestination.Tools)).assertIsSelected()
    }

    @Test fun theFloatingButtonsShowOnHomeAndNotOnTheOtherTabs() {
        val prefs = PrefsCore(PrefMaker(context.getSharedPreferences("tabs-test", Context.MODE_PRIVATE)), context)
        val stack = mutableStateListOf<NavKey>(Route.Home)
        compose.setContent {
            FGATheme {
                val tab = TopLevelDestination.of(stack.lastOrNull() as? Route)
                MainTabLayout(tab, false, { selectTab(stack, it) }) { modifier ->
                    Box(modifier) {
                        when (tab) {
                            TopLevelDestination.Home -> MainScreenContent(
                                {},
                                false,
                                {},
                                ControlStatus(ControlMode.Accessibility, true),
                                {},
                            )

                            TopLevelDestination.Tools -> ToolsContent(prefs = prefs, openWalkthrough = {})

                            else -> Text(tab?.name.orEmpty())
                        }
                    }
                }
            }
        }
        val start = context.getString(R.string.start_service)
        compose.onNodeWithText(start, useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(HOME_BUTTONS_TAG).assertExists()
        listOf(
            TopLevelDestination.BattleConfigs,
            TopLevelDestination.Logs,
            TopLevelDestination.Tools,
            TopLevelDestination.Options,
        ).forEach {
            compose.onNodeWithTag(mainTabTag(it)).performClick()
            compose.waitForIdle()
            compose.onNodeWithText(start, useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag(HOME_BUTTONS_TAG).assertDoesNotExist()
        }
        compose.onNodeWithTag(mainTabTag(TopLevelDestination.Home)).performClick()
        compose.onNodeWithText(start, useUnmergedTree = true).assertExists()
    }

    @Test
    @Config(qualifiers = "en-w1280dp-h800dp-hdpi")
    fun theRailItemsKeepTheirTagsAndSelectingWorks() {
        val selected = mutableStateOf(TopLevelDestination.Home)
        compose.setContent {
            FGATheme { MainNavigationRail(selected.value) { selected.value = it } }
        }
        TopLevelDestination.entries.forEach { compose.onNodeWithTag(mainTabTag(it)).assertExists() }
        compose.onNodeWithTag(mainTabTag(TopLevelDestination.Home)).assertIsSelected()
        compose.onNodeWithTag(mainTabTag(TopLevelDestination.Tools)).performClick()
        compose.onNodeWithTag(mainTabTag(TopLevelDestination.Tools)).assertIsSelected()
        compose.onNodeWithTag(mainTabTag(TopLevelDestination.Home)).assertIsNotSelected()
        compose.onNodeWithTag(mainTabTag(TopLevelDestination.Tools))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
    }

    @Test
    @Config(qualifiers = "en-w1280dp-h800dp-hdpi")
    fun theRailIconAndItsLabelAreTwoDpApart() {
        railLayout()
        val density = compose.density.density
        TopLevelDestination.entries.forEach {
            val icon = compose.onNodeWithTag(
                mainTabIconTag(it),
                useUnmergedTree = true,
            ).fetchSemanticsNode().boundsInRoot
            val label = railLabel(it)
            assertEquals(2f, (label.top - icon.bottom) / density, 0.01f)
            assertEquals(56f, icon.width / density, 0.01f)
            assertEquals(32f, icon.height / density, 0.01f)
        }
    }

    @Test
    @Config(qualifiers = "en-w1280dp-h800dp-hdpi")
    fun theRailItemsAreTwentyDpApart() {
        railLayout()
        val density = compose.density.density
        TopLevelDestination.entries.zipWithNext().forEach { (a, b) ->
            val label = railLabel(a)
            val icon = compose.onNodeWithTag(
                mainTabIconTag(b),
                useUnmergedTree = true,
            ).fetchSemanticsNode().boundsInRoot
            assertEquals(20f, (icon.top - label.bottom) / density, 0.01f)
        }
    }

    @Test
    @Config(qualifiers = "en-w1280dp-h800dp-hdpi")
    fun everyRailItemIsAtLeastFortyEightDpTall() {
        railLayout()
        val density = compose.density.density
        TopLevelDestination.entries.forEach {
            val item = compose.onNodeWithTag(mainTabTag(it)).fetchSemanticsNode().boundsInRoot
            assertTrue(item.height / density >= 48f)
        }
    }

    @Test
    @Config(qualifiers = "en-w1280dp-h800dp-hdpi")
    fun onlyTheSelectedRailItemShowsTheLeftBar() {
        railLayout()
        TopLevelDestination.entries.forEach {
            val bar = compose.onNodeWithTag(mainTabBarTag(it), useUnmergedTree = true)
            if (it == TopLevelDestination.Logs) bar.assertExists() else bar.assertDoesNotExist()
        }
        val bar = compose.onNodeWithTag(mainTabBarTag(TopLevelDestination.Logs), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val rail = compose.onNodeWithTag(MAIN_NAVIGATION_RAIL_TAG).fetchSemanticsNode().boundsInRoot
        val density = compose.density.density
        assertEquals(4f, bar.width / density, 0.01f)
        assertEquals(rail.left, bar.left, 1f)
        val icon = compose.onNodeWithTag(mainTabIconTag(TopLevelDestination.Logs), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val label = railLabel(TopLevelDestination.Logs)
        assertEquals(icon.top, bar.top, 1f)
        assertEquals(label.bottom, bar.bottom, 1f)
    }

    @Test
    @Config(qualifiers = "en-w1280dp-h800dp-hdpi")
    fun theRailBarIsAStraightStripAtTheItemLeftEdgeNotClippedByTheItemCorners() {
        var primary = Color.Unspecified
        compose.setContent {
            FGATheme {
                primary = MaterialTheme.colorScheme.primary
                MainNavigationRail(TopLevelDestination.Logs) {}
            }
        }
        compose.waitForIdle()
        val item = compose.onNodeWithTag(mainTabTag(TopLevelDestination.Logs)).fetchSemanticsNode().boundsInRoot
        val bar = compose.onNodeWithTag(mainTabBarTag(TopLevelDestination.Logs), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals(item.left, bar.left, 0.5f)
        assertEquals(item.top, bar.top, 0.5f)
        assertEquals(item.bottom, bar.bottom, 0.5f)
        val pixels = compose.onNodeWithTag(mainTabBarTag(TopLevelDestination.Logs), useUnmergedTree = true)
            .captureToImage().toPixelMap()
        val expected = primary.toArgb()
        for (y in 0 until pixels.height) {
            assertEquals("row $y", expected, pixels[0, y].toArgb())
            assertEquals("row $y", expected, pixels[1, y].toArgb())
        }
    }

    @Test
    @Config(qualifiers = "en-w1280dp-h800dp-hdpi")
    fun theBarMovesWithTheSelection() {
        val selected = mutableStateOf(TopLevelDestination.Home)
        compose.setContent { FGATheme { MainNavigationRail(selected.value) { selected.value = it } } }
        compose.onNodeWithTag(mainTabBarTag(TopLevelDestination.Home), useUnmergedTree = true).assertExists()
        compose.onNodeWithTag(mainTabTag(TopLevelDestination.Options)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(mainTabBarTag(TopLevelDestination.Home), useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag(mainTabBarTag(TopLevelDestination.Options), useUnmergedTree = true).assertExists()
    }

    @Test
    @Config(qualifiers = "en-w1280dp-h800dp-hdpi")
    fun theSelectedLabelIsPrimaryAndSemiBoldAndTheOthersAreOnSurfaceVariant() {
        var primary = Color.Unspecified
        var muted = Color.Unspecified
        compose.setContent {
            FGATheme {
                primary = MaterialTheme.colorScheme.primary
                muted = MaterialTheme.colorScheme.onSurfaceVariant
                MainNavigationRail(TopLevelDestination.Logs) {}
            }
        }
        compose.waitForIdle()
        TopLevelDestination.entries.forEach {
            val node = compose.onNodeWithText(context.getString(it.label), useUnmergedTree = true).fetchSemanticsNode()
            val results = mutableListOf<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            val style = results.single().layoutInput.style
            if (it == TopLevelDestination.Logs) {
                assertEquals(primary, style.color)
                assertEquals(FontWeight.SemiBold, style.fontWeight)
            } else {
                assertEquals(muted, style.color)
                assertTrue(style.fontWeight != FontWeight.SemiBold)
            }
        }
    }

    @Test
    @Config(qualifiers = "en-w1280dp-h800dp-hdpi")
    fun noPillIsDrawnBehindTheIcons() {
        railLayout()
        fun corner(tab: TopLevelDestination): Int {
            val image = compose.onNodeWithTag(mainTabIconTag(tab), useUnmergedTree = true).captureToImage()
            return image.toPixelMap()[1, 1].toArgb()
        }
        val unselected = corner(TopLevelDestination.Home)
        assertEquals(unselected, corner(TopLevelDestination.Logs))
    }

    @Test fun unselectedRailIconsAreOutlinedWhereAnOutlinedFormExists() {
        fun vector(icon: VectorIcon) = (icon as VectorIcon.Vector).vector
        assertEquals(Icons.Outlined.Home, vector(TopLevelDestination.Home.unselectedIcon))
        assertEquals(Icons.Outlined.History, vector(TopLevelDestination.Logs.unselectedIcon))
        assertEquals(Icons.Outlined.Extension, vector(TopLevelDestination.Tools.unselectedIcon))
        assertEquals(Icons.Outlined.Settings, vector(TopLevelDestination.Options.unselectedIcon))
        assertEquals(TopLevelDestination.BattleConfigs.icon, TopLevelDestination.BattleConfigs.unselectedIcon)
    }

    @Test fun onlyTheSelectedBottomBarItemShowsTheBarBelowItsLabel() {
        layout(TopLevelDestination.Logs)
        val density = compose.density.density
        TopLevelDestination.entries.forEach {
            val bar = compose.onNodeWithTag(mainTabBarTag(it), useUnmergedTree = true)
            if (it != TopLevelDestination.Logs) {
                bar.assertDoesNotExist()
                return@forEach
            }
            val bounds = bar.fetchSemanticsNode().boundsInRoot
            val item = compose.onNodeWithTag(mainTabTag(it)).fetchSemanticsNode().boundsInRoot
            assertEquals(32f, bounds.width / density, 0.01f)
            assertEquals(3f, bounds.height / density, 0.5f)
            assertEquals(item.center.x, bounds.center.x, 1f)
            assertTrue(bounds.top >= railLabel(it).bottom)
        }
    }

    @Test fun theBottomBarBarIsFourDpBelowTheLastLineOfOneAndTwoLineLabels() {
        val density = compose.density.density
        compose.setContent {
            FGATheme {
                Row(Modifier.width(72.dp).height(80.dp)) {
                    BarItem(TopLevelDestination.Home, "Home", true, {}, Modifier.weight(1f))
                }
            }
        }
        compose.waitForIdle()
        fun gap(): Float {
            val label = compose.onNodeWithText(labelText, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val bar = compose.onNodeWithTag(mainTabBarTag(TopLevelDestination.Home), useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            return (bar.top - label.bottom) / density
        }
        assertEquals(4f, gap(), 0.01f)
    }

    @Test fun aTwoLineBottomBarLabelGetsTheBarFourDpBelowItsSecondLine() {
        val density = compose.density.density
        val long = "Very long label text"
        compose.setContent {
            FGATheme {
                Row(Modifier.width(72.dp).height(80.dp)) {
                    BarItem(TopLevelDestination.Home, long, true, {}, Modifier.weight(1f))
                }
            }
        }
        compose.waitForIdle()
        val label = compose.onNodeWithText(long, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val bar = compose.onNodeWithTag(mainTabBarTag(TopLevelDestination.Home), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertEquals(4f, (bar.top - label.bottom) / density, 0.01f)
        val lineHeight = 16f
        assertEquals(2f * lineHeight, label.height / density, 1f)
    }

    @Test fun bottomBarIconsStayAlignedWhateverTheLabelLength() {
        compose.setContent {
            FGATheme {
                Row(Modifier.width(144.dp).height(80.dp)) {
                    BarItem(TopLevelDestination.Home, "Home", false, {}, Modifier.weight(1f))
                    BarItem(TopLevelDestination.Logs, "Very long label text", false, {}, Modifier.weight(1f))
                }
            }
        }
        compose.waitForIdle()
        fun top(tab: TopLevelDestination) =
            compose.onNodeWithTag(mainTabIconTag(tab), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        assertEquals(top(TopLevelDestination.Home), top(TopLevelDestination.Logs), 0.5f)
    }

    @Test fun theBottomBarSelectedLabelIsPrimaryAndNoPillIsDrawn() {
        var primary = Color.Unspecified
        compose.setContent {
            FGATheme {
                primary = MaterialTheme.colorScheme.primary
                MainNavigationBar(TopLevelDestination.Logs) {}
            }
        }
        compose.waitForIdle()
        val label = compose.onNodeWithText(context.getString(TopLevelDestination.Logs.label), useUnmergedTree = true)
            .fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        label.config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
        assertEquals(primary, results.single().layoutInput.style.color)
        fun corner(tab: TopLevelDestination) = compose.onNodeWithTag(mainTabIconTag(tab), useUnmergedTree = true)
            .captureToImage().toPixelMap()[1, 1].toArgb()
        assertEquals(corner(TopLevelDestination.Home), corner(TopLevelDestination.Logs))
    }

    private val labelText = "Home"

    private fun railLayout() {
        compose.setContent { FGATheme { MainNavigationRail(TopLevelDestination.Logs) {} } }
        compose.waitForIdle()
    }

    private fun railLabel(destination: TopLevelDestination) =
        compose.onNodeWithText(context.getString(destination.label), useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
}
