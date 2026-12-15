package io.github.fate_grand_automata.ui.more

import android.content.Context
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.settings.WEEKLY_ROUTE_SWITCH_TAG
import io.github.fate_grand_automata.ui.settings.battleGroup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "en-w360dp-h4000dp-hdpi")
class BattleGroupTest {
    private val composeRule = createComposeRule()

    @get:Rule val rules = screenshotRules(composeRule)
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test fun theBattleGroupNoLongerShowsTheMissionPopupControls() {
        val store = context.getSharedPreferences("battle-group-test", Context.MODE_PRIVATE)
        store.edit().clear().commit()
        val prefs = PrefsCore(PrefMaker(store), context)
        composeRule.setContent {
            FGATheme(darkTheme = false) {
                LazyColumn(modifier = Modifier.testTag("battle-group-list")) { battleGroup(prefs) }
            }
        }
        composeRule.onAllNodesWithText(context.getString(R.string.p_mission_popup_clear)).assertCountEquals(0)
        composeRule.onAllNodesWithTag("mission-popup-clear-seconds").assertCountEquals(0)
    }

    private fun weeklySwitch(useShizuku: Boolean): PrefsCore {
        val store = context.getSharedPreferences("battle-group-weekly-test", Context.MODE_PRIVATE)
        store.edit().clear().commit()
        val prefs = PrefsCore(PrefMaker(store), context)
        prefs.useShizuku.set(useShizuku)
        prefs.weeklyRouteFeatureEnabled.set(true)
        composeRule.setContent {
            FGATheme(darkTheme = false) {
                LazyColumn(modifier = Modifier.testTag("battle-group-list")) { battleGroup(prefs) }
            }
        }
        return prefs
    }

    @Test fun inShizukuModeTheWeeklySwitchShowsWhyAndATapKeepsItsStoredValue() {
        val prefs = weeklySwitch(useShizuku = true)
        composeRule.onAllNodesWithText(context.getString(R.string.p_weekly_route_shizuku_off)).assertCountEquals(1)
        composeRule.onNodeWithTag(WEEKLY_ROUTE_SWITCH_TAG).performClick()
        composeRule.waitForIdle()
        assertTrue(prefs.weeklyRouteFeatureEnabled.get())
    }

    @Test fun withoutShizukuTheWeeklySwitchHasNoReasonAndATapTurnsItOff() {
        val prefs = weeklySwitch(useShizuku = false)
        composeRule.onAllNodesWithText(context.getString(R.string.p_weekly_route_shizuku_off)).assertCountEquals(0)
        composeRule.onNodeWithTag(WEEKLY_ROUTE_SWITCH_TAG).performClick()
        composeRule.waitForIdle()
        assertFalse(prefs.weeklyRouteFeatureEnabled.get())
    }
}
