package io.github.fate_grand_automata.ui.main

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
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

    @Test fun theFirstScreenIsTheForkMenuWithAutoSkillLogAndMoreOptions() {
        var destination: MainScreenDestinations? = null
        compose.setContent {
            FGATheme {
                MainScreenContent(
                    navigate = { destination = it },
                    overlayServiceStarted = false,
                    toggleOverlayService = {},
                    accessibilityServiceStarted = true,
                    toggleAccessibilityService = {},
                )
            }
        }

        val menu = listOf(
            R.string.p_battle_config to MainScreenDestinations.BattleConfigs,
            R.string.p_logs to MainScreenDestinations.Logs,
            R.string.p_more_options to MainScreenDestinations.MoreOptions,
        )
        for ((label, expected) in menu) {
            compose.onNodeWithText(context.getString(label)).assertIsDisplayed().performClick()
            assertEquals(expected, destination)
        }
    }

    @Test fun theFirstScreenHasNoUpstreamHomeChecklistOrScriptGuide() {
        compose.setContent {
            FGATheme {
                MainScreenContent(
                    navigate = {},
                    overlayServiceStarted = false,
                    toggleOverlayService = {},
                    accessibilityServiceStarted = false,
                    toggleAccessibilityService = {},
                )
            }
        }

        compose.onNodeWithText(context.getString(R.string.setup_title)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.home_scripts_title)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.nav_home)).assertDoesNotExist()
    }
}
