package io.github.fate_grand_automata.ui.battle_config_item

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.scripts.enums.CommandStartCombineMode
import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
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
class CommandStartGroupTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules = screenshotRules(composeRule)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun config(id: String, mode: CommandStartMode = CommandStartMode.CardCount) =
        BattleConfigCore(id, context).apply { commandStartMode.set(mode) }

    private val navigated = mutableListOf<BattleConfigDestination>()

    private fun renderGroup(config: BattleConfigCore) {
        RuntimeEnvironment.setQualifiers("w600dp-h4800dp-hdpi")
        composeRule.setContent {
            FGATheme(darkTheme = false) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    CommandStartGroup(config) { navigated += it }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun exists(tag: String) = composeRule.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun click(tag: String) {
        composeRule.onNodeWithTag(tag).performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun theFirstConditionStartsExpandedAndTheHeaderCollapsesIt() {
        renderGroup(config("group_collapse"))
        assertEquals(true, exists(conditionPositionTag(0, 1)))
        composeRule.onNodeWithTag(conditionHeaderTag(0)).assertIsDisplayed()
        click(conditionHeaderTag(0))
        assertEquals(false, exists(conditionPositionTag(0, 1)))
        click(conditionHeaderTag(0))
        assertEquals(true, exists(conditionPositionTag(0, 1)))
    }

    @Test
    fun theCollapsedHeaderShowsTheConditionBadgeAndTheTargetWithTheLines() {
        val config = config("group_summary").apply {
            commandStartSlots.slot(0).lines.set("B>=1;Q<=0")
            commandStartSlots.slot(0).colours.combineMode.set(CommandStartCombineMode.And)
            commandStartSlots.slot(0).servant.set(2)
        }
        renderGroup(config)
        click(conditionHeaderTag(0))
        composeRule.onNodeWithTag(conditionHeaderTag(0))
            .assertTextEquals("Condition 1", "Position 2 B 1 or more and Q 0 or fewer")
    }

    @Test
    fun eachConditionCardCarriesItsOwnNumberBadge() {
        renderGroup(config("group_badges"))
        click(CONDITION_ADD_TAG)
        composeRule.onNode(hasText("Condition 1") and hasTestTag(conditionHeaderTag(0))).assertExists()
        composeRule.onNode(hasText("Condition 2") and hasTestTag(conditionHeaderTag(1))).assertExists()
    }

    @Test
    fun theMoveCopyAndDeleteIconsSitInTheHeaderOnlyWhileTheCardIsExpanded() {
        renderGroup(config("group_actions").apply { commandStartSlots.add() })
        listOf("up", "down", "copy", "delete").forEach { action ->
            composeRule.onNode(
                hasTestTag(conditionActionTag(0, action)) and hasAnyAncestor(hasTestTag(conditionHeaderTag(0))),
            ).assertExists()
        }
        assertEquals(false, exists(conditionActionTag(1, "copy")))
        click(conditionHeaderTag(0))
        listOf("up", "down", "copy", "delete").forEach { action ->
            assertEquals(false, exists(conditionActionTag(0, action)))
        }
        click(conditionHeaderTag(1))
        assertEquals(true, exists(conditionActionTag(1, "copy")))
    }

    @Test
    fun theTargetRowHoldsTheLabelThePositionButtonsAndTheAndOrToggleOnOneLine() {
        val config = config("group_target_row")
        config.commandStartSlots.slot(0).lines.set("Any>=1;B>=1")
        renderGroup(config)
        composeRule.onNodeWithText("Target servant").assertIsDisplayed()
        val label = composeRule.onNodeWithText("Target servant").getBoundsInRoot()
        val last = composeRule.onNodeWithTag(conditionPositionTag(0, 3)).getBoundsInRoot()
        val toggle = composeRule.onNodeWithTag(combineTag(0, CommandStartCombineMode.And)).getBoundsInRoot()
        assertEquals(last.top.value, toggle.top.value, 12f)
        assertEquals(true, label.right <= last.left)
        assertEquals(true, last.right <= toggle.left)
    }

    @Test
    fun theAndOrToggleIsHiddenForASingleLine() {
        renderGroup(config("group_single_line"))
        assertEquals(false, exists(combineTag(0, CommandStartCombineMode.And)))
        assertEquals(false, exists(combineTag(0, CommandStartCombineMode.Or)))
    }

    @Test
    fun thePreCommandBoxAndTheOtherwiseHeaderAreShown() {
        renderGroup(config("group_no_steps"))
        composeRule.onNodeWithTag(PRE_COMMAND_TAG).assertIsDisplayed()
        composeRule.onNodeWithText("When no condition is met").assertIsDisplayed()
    }

    @Test
    fun addingAndDeletingConditionsChangesTheCardsAndTheStoredCount() {
        val config = config("group_add_delete")
        renderGroup(config)
        assertEquals(false, exists(conditionActionTag(0, "delete")))
        click(CONDITION_ADD_TAG)
        click(CONDITION_ADD_TAG)
        assertEquals(3, config.commandStartSlots.count)
        assertEquals(true, exists(conditionTag(2)))
        assertEquals(true, config.secondaryStartEnabledStored())
        click(conditionActionTag(2, "delete"))
        assertEquals(2, config.commandStartSlots.count)
        assertEquals(false, exists(conditionTag(2)))
    }

    @Test
    fun movingAConditionCarriesItsCommandAndLines() {
        val config = config("group_move")
        config.commandStartSlots.slot(0).profile.skillCommand.set("a")
        config.commandStartSlots.slot(0).lines.set("Any>=3")
        renderGroup(config)
        click(CONDITION_ADD_TAG)
        click(conditionActionTag(0, "down"))
        assertEquals("", config.commandStartSlots.slot(0).profile.skillCommand.get())
        assertEquals("a", config.commandStartSlots.slot(1).profile.skillCommand.get())
        assertEquals("Any>=3", config.commandStartSlots.slot(1).lines.get())
    }

    @Test
    fun copyingAppendsAnEqualCondition() {
        val config = config("group_copy")
        config.commandStartSlots.slot(0).lines.set("A>=2")
        renderGroup(config)
        click(conditionActionTag(0, "copy"))
        assertEquals(2, config.commandStartSlots.count)
        assertEquals("A>=2", config.commandStartSlots.slot(1).lines.get())
    }

    @Test
    fun aCopyOfAConditionWithAnUnsavedTargetKeepsTheTarget() {
        val config = config("group_copy_target")
        renderGroup(config)
        click(conditionActionTag(0, "copy"))
        assertEquals(1, config.commandStartSlots.slot(1).servant.get())
        assertEquals(1, config.commandStartSlots.conditions()[1].position)
    }

    @Test
    fun atLeastStopsAtOneAndAtMostReachesZero() {
        val config = config("group_steppers")
        config.commandStartSlots.slot(0).lines.set("Any>=1")
        renderGroup(config)
        composeRule.onNodeWithTag(lineMinusTag(0, 0)).assertIsNotEnabled()
        click(addLineTag(0))
        assertEquals("Any>=1;B>=1", config.commandStartSlots.slot(0).lines.get())
        click(lineDirectionTag(0, 1))
        composeRule.onNode(hasText("or fewer")).performClick()
        composeRule.waitForIdle()
        assertEquals("Any>=1;B<=1", config.commandStartSlots.slot(0).lines.get())
        click(lineMinusTag(0, 1))
        composeRule.onNodeWithTag(lineValueTag(0, 1)).assertTextEquals("0")
        composeRule.onNodeWithTag(lineMinusTag(0, 1)).assertIsNotEnabled()
        composeRule.onNodeWithTag(linePlusTag(0, 1)).assertIsEnabled()
    }

    @Test
    fun addingACardLineToAConditionWithNoSavedLinesShowsTheNewLineAtOnce() {
        val config = config("group_unsaved_lines")
        renderGroup(config)
        assertEquals(false, exists(lineKindTag(0, 1)))
        click(addLineTag(0))
        assertEquals(true, exists(lineKindTag(0, 1)))
    }

    @Test
    fun andOrAppearsOnlyWithTwoLinesAndEachKindAndDirectionIsUsedOnce() {
        val config = config("group_combine")
        config.commandStartSlots.slot(0).lines.set("Any>=2")
        renderGroup(config)
        assertEquals(false, exists(combineTag(0, CommandStartCombineMode.And)))
        click(addLineTag(0))
        assertEquals(true, exists(combineTag(0, CommandStartCombineMode.Or)))
        click(combineTag(0, CommandStartCombineMode.Or))
        assertEquals(CommandStartCombineMode.Or, config.commandStartSlots.slot(0).colours.combineMode.get())
        repeat(6) { click(addLineTag(0)) }
        assertEquals(8, config.commandStartSlots.slot(0).lines.get().split(';').size)
        composeRule.onNodeWithTag(addLineTag(0)).assertIsNotEnabled()
    }

    @Test
    fun theKindMenuOffersAKindAnotherLineAlreadyUsesWithTheSameDirection() {
        val config = config("group_free_kind")
        config.commandStartSlots.slot(0).lines.set("Q>=1;Any>=2")
        renderGroup(config)
        click(lineKindTag(0, 1))
        composeRule.onAllNodes(hasText("Q")).assertCountEquals(2)
        composeRule.onAllNodes(hasText("Q"))[1].performClick()
        composeRule.waitForIdle()
        assertEquals("Q>=1;Q>=2", config.commandStartSlots.slot(0).lines.get())
    }

    @Test
    fun theDirectionMenuOffersADirectionAnotherLineOfTheSameKindAlreadyUses() {
        val config = config("group_free_direction")
        config.commandStartSlots.slot(0).lines.set("B>=1;B<=3")
        renderGroup(config)
        click(lineDirectionTag(0, 1))
        composeRule.onAllNodes(hasText("or more")).assertCountEquals(2)
        composeRule.onAllNodes(hasText("or more"))[1].performClick()
        composeRule.waitForIdle()
        assertEquals("B>=1;B>=3", config.commandStartSlots.slot(0).lines.get())
    }

    @Test
    fun addingALineWithDuplicatesPresentSuggestsTheFirstUnusedPairAndStopsAtEight() {
        val config = config("group_add_duplicates")
        config.commandStartSlots.slot(0).lines.set("Any>=1;Any>=1;Any>=1;Any>=1;Any>=1;Any>=1;Any>=1")
        renderGroup(config)
        composeRule.onNodeWithTag(addLineTag(0)).assertIsEnabled()
        click(addLineTag(0))
        assertEquals(
            "Any>=1;Any>=1;Any>=1;Any>=1;Any>=1;Any>=1;Any>=1;B>=1",
            config.commandStartSlots.slot(0).lines.get(),
        )
        composeRule.onNodeWithTag(addLineTag(0)).assertIsNotEnabled()
    }

    @Test
    fun theAddButtonStaysEnabledBelowEightLinesEvenWhenEveryPairIsUsed() {
        val config = config("group_all_pairs")
        config.commandStartSlots.slot(0).lines.set("Any>=1;B>=1;A>=1;Q>=1;Any<=1;B<=1;A<=1")
        renderGroup(config)
        click(addLineTag(0))
        assertEquals(
            "Any>=1;B>=1;A>=1;Q>=1;Any<=1;B<=1;A<=1;Q<=0",
            config.commandStartSlots.slot(0).lines.get(),
        )
    }

    @Test
    fun theTargetPositionButtonsWriteTheServant() {
        val config = config("group_position")
        renderGroup(config)
        click(conditionPositionTag(0, 3))
        assertEquals(3, config.commandStartSlots.slot(0).servant.get())
    }

    @Test
    fun theSameServantCanBeTargetedByTwoConditionsWithoutAnError() {
        val config = config("group_duplicate")
        renderGroup(config)
        click(CONDITION_ADD_TAG)
        assertEquals(1, config.commandStartSlots.slot(0).servant.get())
        assertEquals(1, config.commandStartSlots.slot(1).servant.get())
        assertEquals(
            false,
            composeRule.onAllNodes(hasText("Choose a different", substring = true)).fetchSemanticsNodes().isNotEmpty(),
        )
    }

    @Test
    fun thePreCommandRowOpensTheSkillMakerForThePreCommand() {
        renderGroup(config("group_pre_command"))
        click(PRE_COMMAND_TAG)
        assertEquals(
            listOf<BattleConfigDestination>(BattleConfigDestination.SkillMaker(IBattleConfig.PRE_COMMAND_PROFILE)),
            navigated,
        )
    }

    private fun entryCount(card: String) = composeRule.onAllNodes(
        hasAnyAncestor(hasTestTag(card)) and hasText("Condition ", substring = true),
    ).fetchSemanticsNodes().size

    private fun renderScreen(config: BattleConfigCore) {
        RuntimeEnvironment.setQualifiers("w600dp-h4800dp-hdpi")
        composeRule.setContent {
            FGATheme(darkTheme = false) {
                BattleConfigContent(config, "", {}, {}, {}, {})
            }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun theCommandAndPriorityCardsGrowWithTheConditions() {
        val config = config("group_cards")
        repeat(3) { config.commandStartSlots.add() }
        renderScreen(config)
        assertEquals(4, entryCount(COMMANDS_CARD_TAG))
        assertEquals(4, entryCount(SUMMARY_CARD_TAG))
        config.commandStartSlots.delete(3)
        composeRule.waitForIdle()
        assertEquals(3, entryCount(COMMANDS_CARD_TAG))
        assertEquals(3, entryCount(SUMMARY_CARD_TAG))
    }

    @Test
    fun theCardCountModeTitlesNameTheConditionNumber() {
        val config = config("group_titles")
        config.commandStartSlots.add()
        renderScreen(config)
        listOf("Condition 1 commands", "Condition 2 commands").forEach {
            composeRule.onNode(hasAnyAncestor(hasTestTag(COMMANDS_CARD_TAG)) and hasText(it)).assertIsDisplayed()
        }
        listOf("Condition 1 card priority", "Condition 2 card priority").forEach {
            composeRule.onNode(hasAnyAncestor(hasTestTag(SUMMARY_CARD_TAG)) and hasText(it)).assertIsDisplayed()
        }
    }

    @Test
    fun basicModeKeepsTheSingleCommandAndPriorityEntries() {
        val config = config("group_basic", CommandStartMode.Basic)
        repeat(2) { config.commandStartSlots.add() }
        renderScreen(config)
        assertEquals(0, entryCount(COMMANDS_CARD_TAG))
        assertEquals(0, entryCount(SUMMARY_CARD_TAG))
        composeRule.onNode(
            hasAnyAncestor(hasTestTag(COMMANDS_CARD_TAG)) and hasText(context.getString(R.string.p_battle_config_cmd)),
        ).assertIsDisplayed()
    }

    private fun BattleConfigCore.secondaryStartEnabledStored() =
        sharedPrefs.getBoolean("secondary_start_enabled", false) &&
            sharedPrefs.getBoolean("tertiary_start_enabled", false)
}
