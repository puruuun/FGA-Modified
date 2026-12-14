package io.github.fate_grand_automata.ui.adaptive

import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.os.LocaleListCompat
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.main.MainTabLayout
import io.github.fate_grand_automata.ui.main.TopLevelDestination
import io.github.fate_grand_automata.ui.main.mainTabTag
import io.github.fate_grand_automata.ui.prefs.LanguagePref
import io.github.fate_grand_automata.ui.prefs.initializeApplicationLanguage
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.After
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
class LogEntryTest {
    private val composeRule = createComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @get:Rule
    val rules = screenshotRules(composeRule)

    @After
    fun resetLocale() {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
    }

    @Test
    fun theTabsOfferLogsBetweenAutoSkillAndTools() {
        var selected: TopLevelDestination? = null
        composeRule.setContent {
            FGATheme(darkTheme = false) {
                MainTabLayout(TopLevelDestination.Home, wide = false, onSelectTab = { selected = it }) {}
            }
        }
        val battle = composeRule.onNodeWithTag(mainTabTag(TopLevelDestination.BattleConfigs))
        val logs = composeRule.onNodeWithTag(mainTabTag(TopLevelDestination.Logs))
        val tools = composeRule.onNodeWithTag(mainTabTag(TopLevelDestination.Tools))
        assertTrue(battle.fetchSemanticsNode().boundsInRoot.right <= logs.fetchSemanticsNode().boundsInRoot.left)
        assertTrue(logs.fetchSemanticsNode().boundsInRoot.right <= tools.fetchSemanticsNode().boundsInRoot.left)
        composeRule.onNodeWithText(context.getString(R.string.p_logs)).assertIsDisplayed()
        logs.performClick()
        assertEquals(TopLevelDestination.Logs, selected)
    }

    @Test
    fun advancedLanguageChoiceStillSetsApplicationLocale() {
        val fixture = CappedScreenFixture(context)
        composeRule.setContent {
            FGATheme(darkTheme = false) { fixture.Render(CappedScreen.MoreOptions) }
        }
        composeRule.onNodeWithText(context.getString(R.string.p_advanced)).performClick()
        val language = composeRule.onNodeWithText(context.getString(R.string.p_app_language))
        language.assertIsDisplayed()
        val tuning = composeRule.onNodeWithText(context.getString(R.string.added_tuning_title))
        tuning.assertIsDisplayed()
        assertTrue(language.fetchSemanticsNode().boundsInRoot.bottom <= tuning.fetchSemanticsNode().boundsInRoot.top)
        language.performClick()
        composeRule.onNodeWithText(context.getString(R.string.language_ko)).performClick()
        composeRule.runOnIdle {
            assertEquals("ko", AppCompatDelegate.getApplicationLocales().toLanguageTags())
            initializeApplicationLanguage()
            assertEquals("ko", LanguagePref().get())
        }
    }

    @Test
    fun logsShowsEmptyState() {
        val fixture = CappedScreenFixture(context)
        var wentBack = false
        composeRule.setContent {
            FGATheme(darkTheme = false) {
                CompositionLocalProvider(LocalNavigateBack provides { wentBack = true }) {
                    fixture.Render(CappedScreen.Logs)
                }
            }
        }
        composeRule.onNodeWithText(context.getString(R.string.p_logs)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.battle_log_empty)).assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.navigate_back))
            .assertIsDisplayed().performClick()
        assertTrue(wentBack)
    }
}
