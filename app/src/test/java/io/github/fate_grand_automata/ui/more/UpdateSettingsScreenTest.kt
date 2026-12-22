package io.github.fate_grand_automata.ui.more

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.update.FakeEnv
import io.github.fate_grand_automata.update.MemoryStore
import io.github.fate_grand_automata.update.TestScopes
import io.github.fate_grand_automata.update.testCoordinator
import org.junit.After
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
    private val env = FakeEnv()
    private val updates = testCoordinator(MemoryStore(), env)

    @After fun clean() {
        TestScopes.cancelAll()
        env.dir.deleteRecursively()
    }

    @Test fun theCheckNowRowShowsTheInstalledVersionAndTheLatestResultOnEveryAndroidVersion() {
        env.json = io.github.fate_grand_automata.update.TestRelease.json(version = "1.8.6")
        compose.setContent { UpdateSettingsScreen(prefs, updates, sdk = 27, installedVersion = "1.8.6") }
        compose.onNodeWithText(
            context.getString(io.github.fate_grand_automata.R.string.p_update_check_now_summary, "1.8.6"),
        )
            .assertExists()
        compose.onNodeWithTag("update-check-now").performClick()
        compose.waitForIdle()
        assertEquals(1, env.calls)
        compose.onNodeWithText(
            context.getString(io.github.fate_grand_automata.R.string.p_update_check_now_latest, "1.8.6"),
        )
            .assertExists()
    }

    @Test fun checkNowIsDisabledDuringARequest() {
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        env.beforeResponse = { release.await() }
        compose.setContent { UpdateSettingsScreen(prefs, updates, sdk = 32) }
        try {
            compose.onNodeWithTag("update-check-now").performClick().assertIsNotEnabled()
        } finally {
            release.complete(Unit)
        }
    }

    @Test fun theLastSwitchIsReachableOnShortScreens() {
        compose.setContent {
            Box(Modifier.height(180.dp)) {
                UpdateSettingsScreen(prefs, updates, sdk = 34)
            }
        }
        compose.onNodeWithTag("update-mobile-data").performScrollTo().assertIsDisplayed()
    }

    @Test fun theThreeSwitchesAppearInOrderAndKeepTheExistingCheckKey() {
        store.edit().putBoolean("check_for_updates", false).commit()
        compose.setContent { UpdateSettingsScreen(prefs, updates, sdk = 34) }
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
        compose.setContent { UpdateSettingsScreen(prefs, updates, sdk = 27) }
        compose.onNodeWithTag("update-check").assertExists()
        compose.onNodeWithTag("update-automatically").assertDoesNotExist()
        compose.onNodeWithTag("update-mobile-data").assertDoesNotExist()
    }
}
