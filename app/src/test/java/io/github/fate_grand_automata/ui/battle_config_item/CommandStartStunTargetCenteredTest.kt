package io.github.fate_grand_automata.ui.battle_config_item

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.skill_maker.ENEMY_LAYOUT_SWITCH_TAG
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

abstract class CommandStartStunTargetCenteredBase {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules = screenshotRules(composeRule)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    protected fun check(id: String, layoutLabel: Int) {
        val config = BattleConfigCore(id, context)
        var density = 1f
        composeRule.setContent {
            density = LocalDensity.current.density
            FGATheme(darkTheme = false) {
                Column { StunTargetPreference(config.commandStartStunTarget) }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.command_start_stun_target)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(layoutLabel)).performClick()
        composeRule.waitForIdle()

        val switch = composeRule.onNodeWithTag(ENEMY_LAYOUT_SWITCH_TAG).fetchSemanticsNode().boundsInWindow
        val actions = composeRule.onNodeWithTag(STUN_DIALOG_ACTIONS_TAG).fetchSemanticsNode().boundsInWindow
        val surfaceNode = composeRule.onNodeWithTag(STUN_DIALOG_SURFACE_TAG).fetchSemanticsNode()

        val gapDp = (actions.top - switch.bottom) / density
        assertTrue("gap between layout switch and actions was $gapDp dp", gapDp <= 32f)
        val slackDp =
            (surfaceNode.root!!.semanticsOwner.rootSemanticsNode.size.height - surfaceNode.size.height) / density
        assertTrue("dialog window is taller than its surface by $slackDp dp", slackDp <= 8f)
    }

    @Test fun normalIsCentered() = check(
        "stun_c_normal_${this::class.simpleName}",
        R.string.skill_maker_enemy_layout_normal,
    )

    @Test fun sixIsCentered() = check("stun_c_six_${this::class.simpleName}", R.string.skill_maker_enemy_layout_six)

    @Test fun raidIsCentered() = check("stun_c_raid_${this::class.simpleName}", R.string.skill_maker_enemy_layout_raid)
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w1280dp-h800dp")
class CommandStartStunTargetCenteredTabletTest : CommandStartStunTargetCenteredBase()

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h640dp")
class CommandStartStunTargetCenteredPortraitTest : CommandStartStunTargetCenteredBase()
