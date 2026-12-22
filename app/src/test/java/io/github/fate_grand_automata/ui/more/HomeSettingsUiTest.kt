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
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.DailyChange
import io.github.fate_grand_automata.capture.DailyChanges
import io.github.fate_grand_automata.capture.DashboardItem
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.InventoryGroup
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
    fun resetBefore() = resetPrefs()

    @After
    fun resetAfter() = resetPrefs()

    private fun resetPrefs() {
        app.prefsCore.recentChange.periodDays.resetToDefault()
        app.prefsCore.recentChange.items.resetToDefault()
        app.prefsCore.recentChange.eventServer.resetToDefault()
    }

    private val pickerData = ItemPickerData(
        pickerGroups(
            listOf(
                listOf(
                    DashboardItem(6001, 3, InventoryGroup.Gems),
                    DashboardItem(7001, 1, InventoryGroup.Pieces),
                    DashboardItem(94000001, 9, InventoryGroup.Coins),
                ),
            ),
        ),
        GameNameMap(items = mapOf(6001L to "Gem of Saber", 7001L to "Saber Piece")),
    )

    private fun harness() {
        compose.setContent {
            FGATheme {
                CompositionLocalProvider(LocalNavigateBack provides {}) {
                    var onSettings by remember { mutableStateOf(false) }
                    val period by app.prefsCore.recentChange.periodDays.remember()
                    Column {
                        Box(Modifier.weight(1f)) {
                            if (onSettings) {
                                HomeSettingsContent(app.prefsCore, pickerData)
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
    fun theRowSitsBeforeTheLicenseRowAndHasNoSummary() {
        openSettings()
        compose.onNodeWithText(app.getString(R.string.home_settings_title)).assertIsDisplayed()
        compose.onNodeWithText("Recent changes period: 7 days").assertDoesNotExist()
        compose.onNodeWithText("Recent changes period", substring = true).assertDoesNotExist()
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
    fun changingTheRadioChangesTheStoredPeriod() {
        openSettings()
        compose.onNodeWithText(app.getString(R.string.home_settings_title)).performClick()
        compose.onNodeWithTag(homeSettingsPeriodTag(30)).performClick()
        compose.onNodeWithTag(homeSettingsPeriodTag(30)).assertIsSelected()
        org.junit.Assert.assertEquals(30, app.prefsCore.recentChange.periodDays.get())
        compose.onNodeWithTag(homeSettingsPeriodTag(1)).performClick()
        compose.onNodeWithTag(homeSettingsPeriodTag(1)).assertIsSelected()
        org.junit.Assert.assertEquals(1, app.prefsCore.recentChange.periodDays.get())
    }

    private fun openSettingsScreen() {
        openSettings()
        compose.onNodeWithText(app.getString(R.string.home_settings_title)).performClick()
    }

    private fun openPicker() {
        openSettingsScreen()
        compose.onNodeWithTag(HOME_SETTINGS_ITEMS_TAG).performClick()
        compose.onNodeWithTag("home-items-picker").assertIsDisplayed()
    }

    private fun scrollTo(key: String) {
        compose.onNodeWithTag("home-items-list").performScrollToNode(hasTestTag("home-item-option:$key"))
    }

    private fun stored() = app.prefsCore.recentChange.items.get()

    @Test
    fun theItemsRowShowsTheDefaultCountAndTheDefaultSelectionIsChecked() {
        openSettingsScreen()
        compose.onNodeWithTag(HOME_SETTINGS_ITEMS_TAG).assertIsDisplayed()
        compose.onNodeWithText("8 items").assertIsDisplayed()
        compose.onNodeWithTag(HOME_SETTINGS_ITEMS_TAG).performClick()
        listOf("2", "16", "4001", "1", "100", "101", "104", "102").forEach {
            scrollTo(it)
            compose.onNodeWithTag("home-item-option:$it").assertIsOn()
        }
        listOf("teapots", "49", "3", "18", "103").forEach {
            scrollTo(it)
            compose.onNodeWithTag("home-item-option:$it").assertIsOff()
        }
    }

    @Test
    fun thePickerListsTheDashboardGroupsAndLeavesOutServantCoins() {
        openPicker()
        scrollTo("6001")
        compose.onNodeWithText("Gem of Saber").assertIsDisplayed()
        scrollTo("7001")
        compose.onNodeWithTag("home-item-option:7001").assertIsDisplayed()
        compose.onNodeWithTag("home-item-option:94000001").assertDoesNotExist()
    }

    @Test
    fun checkingAppendsInOrderAndUncheckingRemoves() {
        openPicker()
        scrollTo("6001")
        compose.onNodeWithTag("home-item-option:6001").performClick()
        scrollTo("teapots")
        compose.onNodeWithTag("home-item-option:teapots").performClick()
        org.junit.Assert.assertEquals("2,16,4001,1,100,101,104,102,6001,teapots", stored())
        scrollTo("2")
        compose.onNodeWithTag("home-item-option:2").performClick()
        org.junit.Assert.assertEquals("16,4001,1,100,101,104,102,6001,teapots", stored())
        compose.onNodeWithTag("home-item-option:2").assertIsOff()
    }

    @Test
    fun resetGoesBackToTheDefaultSelection() {
        openPicker()
        scrollTo("6001")
        compose.onNodeWithTag("home-item-option:6001").performClick()
        org.junit.Assert.assertNotEquals("", stored())
        compose.onNodeWithTag("home-items-reset").performClick()
        org.junit.Assert.assertEquals("", stored())
        scrollTo("6001")
        compose.onNodeWithTag("home-item-option:6001").assertIsOff()
        compose.onNodeWithTag("home-items-close").performClick()
        compose.onNodeWithTag("home-items-picker").assertDoesNotExist()
        compose.onNodeWithText("8 items").assertIsDisplayed()
    }

    @Test
    fun theEventServerDefaultsToKrAndEachChoiceIsStored() {
        openSettingsScreen()
        compose.onNodeWithTag(homeSettingsServerTag("KR")).performScrollTo().assertIsSelected()
        compose.onNodeWithTag(homeSettingsServerTag("JP")).performScrollTo().performClick()
        compose.onNodeWithTag(homeSettingsServerTag("JP")).assertIsSelected()
        org.junit.Assert.assertEquals("JP", app.prefsCore.recentChange.eventServer.get())
        compose.onNodeWithTag(homeSettingsServerTag("BOTH")).performScrollTo().performClick()
        org.junit.Assert.assertEquals("BOTH", app.prefsCore.recentChange.eventServer.get())
        compose.onNodeWithTag(homeSettingsServerTag("BOTH")).assertIsSelected()
    }
}
