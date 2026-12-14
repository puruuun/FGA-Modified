package io.github.fate_grand_automata.ui.more

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.DailyChange
import io.github.fate_grand_automata.capture.DailyChanges
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.prefs.core.RecentChangePrefsCore
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.home.ChangesAccount
import io.github.fate_grand_automata.ui.home.RecentChangesBlockContent
import io.github.fate_grand_automata.ui.prefs.remember
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.util.AutomataApplication
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "en-w360dp-h800dp-hdpi")
class HomeSettingsUiTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val app get() = ApplicationProvider.getApplicationContext<Application>() as AutomataApplication

    @Before
    fun resetBefore() = app.prefsCore.recentChange.periodDays.resetToDefault()

    @After
    fun resetAfter() = app.prefsCore.recentChange.periodDays.resetToDefault()

    private fun harness() {
        compose.setContent {
            FGATheme {
                CompositionLocalProvider(LocalNavigateBack provides {}) {
                    var onSettings by remember { mutableStateOf(false) }
                    val period by app.prefsCore.recentChange.periodDays.remember()
                    Column {
                        Box(Modifier.weight(1f)) {
                            if (onSettings) {
                                HomeSettingsScreen(app.prefsCore)
                            } else {
                                MoreOptionsContent(
                                    prefs = app.prefsCore,
                                    storageSummary = "",
                                    extractSummary = "",
                                    extractSupportImages = {},
                                    goToFineTune = {},
                                    goToAddedFeatureTuning = {},
                                    goToLicense = {},
                                    goToWeeklySettings = {},
                                    goToHomeSettings = { onSettings = true },
                                    pickDirectory = {},
                                )
                            }
                        }
                        val days = RecentChangePrefsCore.normalize(period)
                        RecentChangesBlockContent(
                            accounts = listOf(ChangesAccount("a", "A", 1)),
                            selectedId = "a",
                            onSelect = {},
                            period = days,
                            changes = DailyChanges(
                                days,
                                "2026-12-01",
                                listOf(DailyChange("2", 1, 1)),
                                emptyList(),
                                emptyList(),
                            ),
                            names = GameNameMap(),
                        )
                    }
                }
            }
        }
    }

    private fun openSettings() {
        harness()
        compose.onNodeWithText(app.getString(R.string.p_advanced)).performClick()
        compose.onNodeWithTag("more-tab:Advanced")
            .performScrollToNode(hasText(app.getString(R.string.home_settings_title)))
    }

    @Test
    fun theRowSitsBeforeTheLicenseRowAndShowsTheCurrentPeriod() {
        openSettings()
        compose.onNodeWithText(app.getString(R.string.home_settings_title)).assertIsDisplayed()
        compose.onNodeWithText("Recent changes period: 7 days").assertIsDisplayed()
        compose.onNodeWithTag("more-tab:Advanced").performScrollToNode(hasText(app.getString(R.string.p_license)))
        val row = compose.onNodeWithText(app.getString(R.string.home_settings_title)).fetchSemanticsNode().boundsInRoot
        val license = compose.onNodeWithText(app.getString(R.string.p_license)).fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue(row.bottom <= license.top)
    }

    @Test
    fun theRowOpensTheSettingsScreenWithSevenDaysSelected() {
        openSettings()
        compose.onNodeWithText(app.getString(R.string.home_settings_title)).performClick()
        compose.onNodeWithTag(homeSettingsPeriodTag(7)).assertIsSelected()
        compose.onNodeWithTag(homeSettingsPeriodTag(1)).assertExists()
        compose.onNodeWithTag(homeSettingsPeriodTag(30)).assertExists()
    }

    @Test
    fun changingTheRadioChangesTheBlockTitleAndTheStoredPeriod() {
        openSettings()
        compose.onNodeWithText(app.getString(R.string.home_settings_title)).performClick()
        compose.onNodeWithText("Changes in the last 7 days").assertIsDisplayed()
        compose.onNodeWithTag(homeSettingsPeriodTag(30)).performClick()
        compose.onNodeWithTag(homeSettingsPeriodTag(30)).assertIsSelected()
        compose.onNodeWithText("Changes in the last 30 days").assertIsDisplayed()
        org.junit.Assert.assertEquals(30, app.prefsCore.recentChange.periodDays.get())
        compose.onNodeWithTag(homeSettingsPeriodTag(1)).performClick()
        compose.onNodeWithText("Changes in the last 1 day").assertIsDisplayed()
    }
}
