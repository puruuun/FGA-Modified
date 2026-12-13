package io.github.fate_grand_automata.ui.battle_config_item

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.BattleConfigFile
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class CommandStartStunUiTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules = screenshotRules(composeRule)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun config(id: String, mode: CommandStartMode = CommandStartMode.CardCount) =
        BattleConfigCore(id, context).apply { commandStartMode.set(mode) }

    private fun renderGroup(config: BattleConfigCore) {
        RuntimeEnvironment.setQualifiers("w600dp-h2400dp-hdpi")
        composeRule.setContent {
            FGATheme(darkTheme = false) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    CommandStartGroup(config)
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun shown(text: String) =
        composeRule.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun defaultsAreOffWithNoTarget() {
        val config = config("stun_defaults")
        assertFalse(config.commandStartStunEnabled.get())
        assertEquals("", config.commandStartStunTarget.get())
    }

    @Test
    fun switchIsHiddenInBasicModeAndShownInCardCountMode() {
        val title = context.getString(R.string.command_start_stun_title)
        renderGroup(config("stun_basic", CommandStartMode.Basic))
        assertFalse(shown(title))
    }

    @Test
    fun switchIsShownInCardCountMode() {
        renderGroup(config("stun_card_count"))
        composeRule.onNodeWithText(context.getString(R.string.command_start_stun_title)).assertIsDisplayed()
    }

    @Test
    fun targetRowAppearsOnlyWhileTheSwitchIsOn() {
        val target = context.getString(R.string.command_start_stun_target)
        val config = config("stun_target_row")
        renderGroup(config)
        assertFalse(shown(target))

        config.commandStartStunEnabled.set(true)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(target).assertIsDisplayed()

        config.commandStartStunEnabled.set(false)
        composeRule.waitForIdle()
        assertFalse(shown(target))
    }

    @Test
    fun skipStepperAppearsOnlyWhileTheSwitchIsOnAndShowsThePref() {
        val title = context.getString(R.string.command_start_stun_skip)
        val config = config("stun_skip")
        renderGroup(config)
        assertFalse(shown(title))

        config.commandStartStunEnabled.set(true)
        composeRule.waitForIdle()
        composeRule.onNodeWithText(title).assertIsDisplayed()
        composeRule.onNodeWithText("#1").assertIsDisplayed()
        assertEquals(1, config.commandStartStunSkip.get())

        config.commandStartStunSkip.set(4)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("#4").assertIsDisplayed()
    }

    @Test
    fun targetRowShowsNoneByDefaultAndTheCodeWhenSet() {
        val none = context.getString(R.string.command_start_stun_target_none)
        val config = config("stun_summary").apply { commandStartStunEnabled.set(true) }
        renderGroup(config)
        composeRule.onNodeWithText(none).assertIsDisplayed()
        config.commandStartStunTarget.set("5")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("t5").assertIsDisplayed()
    }

    @Test
    fun pickingAnEnemyOnTheTargetScreenStoresItsCode() {
        val config = config("stun_pick").apply { commandStartStunEnabled.set(true) }
        renderGroup(config)
        composeRule.onNodeWithText(context.getString(R.string.command_start_stun_target)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.skill_maker_enemy_dialog_title)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.skill_maker_enemy_layout_six)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("t5").performClick()
        composeRule.waitForIdle()
        assertEquals("5", config.commandStartStunTarget.get())
        assertFalse(shown(context.getString(R.string.skill_maker_enemy_dialog_title)))
    }

    @Test
    fun noneButtonClearsTheTargetAndCancelKeepsIt() {
        val config = config("stun_clear").apply {
            commandStartStunEnabled.set(true)
            commandStartStunTarget.set("5")
        }
        renderGroup(config)
        val title = context.getString(R.string.command_start_stun_target)
        composeRule.onNodeWithText(title).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(android.R.string.cancel)).performClick()
        composeRule.waitForIdle()
        assertEquals("5", config.commandStartStunTarget.get())
        assertFalse(shown(context.getString(R.string.skill_maker_enemy_dialog_title)))

        composeRule.onNodeWithText(title).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(context.getString(R.string.command_start_stun_target_none)).performClick()
        composeRule.waitForIdle()
        assertEquals("", config.commandStartStunTarget.get())
        assertFalse(shown(context.getString(R.string.skill_maker_enemy_dialog_title)))
    }

    @Test
    fun togglingTheSwitchWritesThePref() {
        val config = config("stun_toggle")
        renderGroup(config)
        composeRule.onNodeWithText(context.getString(R.string.command_start_stun_title)).performClick()
        composeRule.waitForIdle()
        assertTrue(config.commandStartStunEnabled.get())
        composeRule.onNodeWithText(context.getString(R.string.command_start_stun_title)).performClick()
        composeRule.waitForIdle()
        assertFalse(config.commandStartStunEnabled.get())
    }

    @Test
    fun storedValuesSurviveTurningTheModeOff() {
        val config = config("stun_keep").apply {
            commandStartStunEnabled.set(true)
            commandStartStunTarget.set("R")
        }
        config.commandStartMode.set(CommandStartMode.Basic)
        assertTrue(config.commandStartStunEnabled.get())
        assertEquals("R", config.commandStartStunTarget.get())
    }

    @Test
    fun stunSettingsSurviveExportAndImport() {
        val source = config("stun_source").apply {
            commandStartStunEnabled.set(true)
            commandStartStunTarget.set("5")
            commandStartStunSkip.set(4)
        }
        val copy = config("stun_copy")
        copy.import(BattleConfigFile.decode(BattleConfigFile.encode(source.export())))
        assertTrue(copy.commandStartStunEnabled.get())
        assertEquals("5", copy.commandStartStunTarget.get())
        assertEquals(4, copy.commandStartStunSkip.get())
    }
}
