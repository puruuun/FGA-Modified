package io.github.fate_grand_automata.ui.more

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class UpdateSettingsScreenTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store = context.getSharedPreferences("update-settings-test", Context.MODE_PRIVATE)
    private val prefs = PrefsCore(PrefMaker(store), context)

    @Test fun theThreeSwitchesAppearInOrderAndKeepTheExistingCheckKey() {
        store.edit().putBoolean("check_for_updates", false).commit()
        compose.setContent { UpdateSettingsScreen(prefs, sdk = 34) }
        val top = listOf("update-check", "update-automatically", "update-mobile-data").map {
            compose.onNodeWithTag(it).fetchSemanticsNode().boundsInRoot.top
        }
        assertEquals(top.sorted(), top)
        assertTrue(prefs.updateAutomatically.get())
        assertFalse(prefs.updateOnMobileData.get())
        compose.onNodeWithTag("update-check").performClick()
        compose.waitForIdle()
        assertTrue(store.getBoolean("check_for_updates", false))
    }

    @Test fun android7And8ShowOnlyTheCheckSwitch() {
        compose.setContent { UpdateSettingsScreen(prefs, sdk = 27) }
        compose.onNodeWithTag("update-check").assertExists()
        compose.onNodeWithTag("update-automatically").assertDoesNotExist()
        compose.onNodeWithTag("update-mobile-data").assertDoesNotExist()
    }
}
