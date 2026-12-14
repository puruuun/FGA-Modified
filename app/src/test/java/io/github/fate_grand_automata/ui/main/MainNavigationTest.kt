package io.github.fate_grand_automata.ui.main

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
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

    @Test fun theTabIconsAreHouseSwordsHistoryWrenchAndSettings() {
        fun vector(tab: TopLevelDestination) = (tab.icon as VectorIcon.Vector).vector
        assertEquals(Icons.Default.Home, vector(TopLevelDestination.Home))
        assertEquals(R.drawable.ic_swords, (TopLevelDestination.BattleConfigs.icon as VectorIcon.Drawable).res)
        assertEquals(Icons.Default.History, vector(TopLevelDestination.Logs))
        assertEquals(Icons.Default.Build, vector(TopLevelDestination.Tools))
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

    @Test fun aSubScreenShowsNeitherBarNorRail() {
        listOf(Route.AccountDashboard("1"), Route.FriendManager(), Route.EventWalkthrough, Route.GainsTracker).forEach {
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
        stack.add(Route.EventWalkthrough)
        selectTab(stack, TopLevelDestination.Home)
        assertEquals(listOf<NavKey>(Route.Home), stack)
    }

    @Test fun theSelectedTabSurvivesRecreation() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            FGATheme {
                val backStack = rememberNavBackStack(Route.Home)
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
                            TopLevelDestination.Home -> MainScreenContent({}, false, {}, true, {})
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
}
