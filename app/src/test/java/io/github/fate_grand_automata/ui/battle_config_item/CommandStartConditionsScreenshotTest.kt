package io.github.fate_grand_automata.ui.battle_config_item

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class CommandStartConditionsScreenshotTest(private val widthDp: Int) {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules = screenshotRules(composeRule)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun fourConditions() {
        val config = BattleConfigCore("conditions_shot_$widthDp", context).apply {
            name.set("Sample farming config")
            commandStartMode.set(CommandStartMode.CardCount)
            commandStartPreCommandSample()
            repeat(3) { commandStartSlots.add() }
            commandStartSlots.slot(0).lines.set("B>=2")
            commandStartSlots.slot(1).lines.set("B>=1;Q>=1")
            commandStartSlots.slot(1).servant.set(1)
            commandStartSlots.slot(2).lines.set("Any<=0")
            commandStartSlots.slot(2).servant.set(3)
            commandStartSlots.slot(3).lines.set("A>=2;A<=3")
        }
        composeRule.shoot(
            folder = "command-start-conditions",
            name = "four_conditions",
            widthDp = widthDp,
            heightDp = 2600,
            locale = "ko",
        ) {
            BattleConfigContent(config, "", {}, {}, {}, {})
        }
    }

    private fun BattleConfigCore.commandStartPreCommandSample() = commandStartSlots.preCommand.set("a1,b2")

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}dp")
        fun params(): List<Array<Any?>> = listOf(360, 840).map { arrayOf<Any?>(it) }
    }
}
