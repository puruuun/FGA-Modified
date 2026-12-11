package io.github.fate_grand_automata.ui.battle_config_item

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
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
@Config(sdk = [36], qualifiers = "w360dp-h640dp")
class CommandStartStunTargetPortraitTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules = screenshotRules(composeRule)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun pick(id: String, layoutLabel: Int, code: String) {
        val config = BattleConfigCore(id, context)
        composeRule.setContent {
            FGATheme(darkTheme = false) {
                Column { StunTargetPreference(config.commandStartStunTarget) }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.command_start_stun_target)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(layoutLabel)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("t$code").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(code, config.commandStartStunTarget.get())
    }

    @Test fun normalRightmostTargetIsReachable() = pick("stun_p_normal", R.string.skill_maker_enemy_layout_normal, "3")

    @Test fun sixTopRightIsReachable() = pick("stun_p_six_top", R.string.skill_maker_enemy_layout_six, "6")

    @Test fun sixBottomRightIsReachable() = pick("stun_p_six_bottom", R.string.skill_maker_enemy_layout_six, "9")

    @Test fun raidBossIsReachable() = pick("stun_p_raid_boss", R.string.skill_maker_enemy_layout_raid, "R")

    @Test fun raidMiddleRowRightIsReachable() = pick("stun_p_raid_c", R.string.skill_maker_enemy_layout_raid, "C")

    @Test fun raidLowerRowRightIsReachable() = pick("stun_p_raid_f", R.string.skill_maker_enemy_layout_raid, "F")
}
