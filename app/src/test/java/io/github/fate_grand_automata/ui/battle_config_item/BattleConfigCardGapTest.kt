package io.github.fate_grand_automata.ui.battle_config_item

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.ui.FGATheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "ko-w360dp-h1400dp-hdpi")
class BattleConfigCardGapTest {
    private val compose = createComposeRule()

    @get:Rule val rules = io.github.fate_grand_automata.ui.screenshotRules(compose)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun bounds(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun assertSixteenDpGaps(paneMode: Boolean) {
        val config = BattleConfigCore("card_gap_$paneMode", context)
        compose.setContent {
            FGATheme { BattleConfigContent(config, "", {}, {}, {}, {}, paneMode = paneMode) }
        }
        compose.waitForIdle()
        val density = compose.density.density
        val commands = bounds(COMMANDS_CARD_TAG)
        val settings = bounds(SETTINGS_CARD_TAG)
        val summary = bounds(SUMMARY_CARD_TAG)
        val support = bounds(SUPPORT_CARD_TAG)
        val found = "commands=$commands settings=$settings summary=$summary support=$support"
        assertEquals(found, 16f, (settings.top - commands.bottom) / density, 0.5f)
        assertEquals(found, 16f, (summary.top - settings.bottom) / density, 0.5f)
        assertEquals(found, 16f, (support.top - summary.bottom) / density, 0.5f)
    }

    @Test fun theEditorCardsAreSixteenDpApart() = assertSixteenDpGaps(paneMode = false)

    @Test fun theEditorCardsAreSixteenDpApartInThePane() = assertSixteenDpGaps(paneMode = true)
}
