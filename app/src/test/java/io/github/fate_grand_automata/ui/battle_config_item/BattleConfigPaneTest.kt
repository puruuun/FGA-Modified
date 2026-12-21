package io.github.fate_grand_automata.ui.battle_config_item

import android.app.Application
import android.content.Context
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThan
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.battle_config_list.ConfigRef
import io.github.fate_grand_automata.ui.battle_config_list.configUsage
import io.github.fate_grand_automata.ui.battle_config_list.usageText
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [32], qualifiers = "w700dp-h800dp")
class BattleConfigPaneTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules = screenshotRules(composeRule)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun config(name: String = "Pane config") = BattleConfigCore("pane_test", context).apply {
        this.name.set(name)
    }

    private fun renderPane(config: BattleConfigCore, subtitle: String? = null, edited: () -> Unit = {}) {
        composeRule.setContent {
            FGATheme {
                BattleConfigContent(
                    config = config,
                    maxSkillText = "",
                    onExport = {},
                    onCopy = {},
                    onDelete = {},
                    navigate = {},
                    paneMode = true,
                    onNameEdited = edited,
                    paneSubtitle = subtitle,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun str(id: Int) = context.getString(id)

    @Test
    fun `the pane title is the config name and the heading is gone`() {
        renderPane(config("Farm AP20"))

        composeRule.onNodeWithTag(PANE_TITLE_TAG).assertIsDisplayed()
        composeRule.onNodeWithText("Farm AP20").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.battle_config_edit)).assertDoesNotExist()
    }

    @Test
    fun `the menu button sits at the right edge of the pane even with a short name`() {
        renderPane(config("Hi"))

        val root = composeRule.onRoot().getBoundsInRoot()
        val menu = composeRule.onNodeWithContentDescription(str(R.string.p_more_options)).getBoundsInRoot()

        assertThat(root.right - menu.right).isLessThan(8.1.dp)
    }

    @Test
    fun `the pane has no name card and only the add memo row sits under the name`() {
        renderPane(config())

        composeRule.onNodeWithText(str(R.string.p_battle_config_notes)).assertDoesNotExist()
        composeRule.onNodeWithTag(NOTES_TAG).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.battle_config_notes_hint)).assertIsDisplayed()
        composeRule.onNodeWithTag(NOTES_FIELD_TAG).assertDoesNotExist()
    }

    @Test
    fun `the add memo row opens a multi line field`() {
        renderPane(config())

        composeRule.onNodeWithTag(NOTES_TAG).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(NOTES_FIELD_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(NOTES_SAVE_TAG).assertIsDisplayed()
        composeRule.onNodeWithText(str(android.R.string.cancel)).assertIsDisplayed()
    }

    @Test
    fun `saving a memo trims it and stores it in the config`() {
        val config = config()
        renderPane(config)

        composeRule.onNodeWithTag(NOTES_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NOTES_FIELD_TAG).performTextReplacement("  first line\nsecond line  ")
        composeRule.onNodeWithTag(NOTES_SAVE_TAG).performClick()
        composeRule.waitForIdle()

        assertThat(config.notes.get()).isEqualTo("first line\nsecond line")
        composeRule.onNodeWithTag(NOTES_FIELD_TAG).assertDoesNotExist()
        composeRule.onNodeWithText("first line\nsecond line").assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.battle_config_notes_hint)).assertDoesNotExist()
    }

    @Test
    fun `cancelling the memo edit leaves the stored memo as it was`() {
        val config = config().apply { notes.set("kept memo") }
        renderPane(config)

        composeRule.onNodeWithContentDescription(str(R.string.p_battle_config_notes)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NOTES_FIELD_TAG).performTextReplacement("discarded")
        composeRule.onNodeWithText(str(android.R.string.cancel)).performClick()
        composeRule.waitForIdle()

        assertThat(config.notes.get()).isEqualTo("kept memo")
        composeRule.onNodeWithText("kept memo").assertIsDisplayed()
    }

    @Test
    fun `a stored memo shows in a box with an edit button instead of the add row`() {
        renderPane(config().apply { notes.set("stored memo") })

        composeRule.onNodeWithText("stored memo").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(str(R.string.p_battle_config_notes)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.battle_config_notes_hint)).assertDoesNotExist()
    }

    @Test
    fun `the pencil turns the title into a name field and the check saves the new name`() {
        val config = config()
        val edited = mutableListOf<Unit>()
        renderPane(config, edited = { edited += Unit })

        composeRule.onNodeWithTag(PANE_EDIT_NAME_TAG).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(NAME_FIELD_TAG).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.p_battle_config_notes)).assertDoesNotExist()
        composeRule.onNodeWithText(str(android.R.string.ok)).assertDoesNotExist()

        composeRule.onNodeWithTag(NAME_FIELD_TAG).performTextReplacement("Renamed")
        composeRule.onNodeWithTag(NAME_SAVE_TAG).performClick()
        composeRule.waitForIdle()

        assertThat(config.name.get()).isEqualTo("Renamed")
        assertThat(edited.size).isEqualTo(1)
        composeRule.onNodeWithTag(NAME_FIELD_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(PANE_TITLE_TAG).assertTextEquals("Renamed")
    }

    @Test
    fun `done on the keyboard saves the name`() {
        val config = config()
        val edited = mutableListOf<Unit>()
        renderPane(config, edited = { edited += Unit })

        composeRule.onNodeWithTag(PANE_EDIT_NAME_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NAME_FIELD_TAG).performTextReplacement("By keyboard")
        composeRule.onNodeWithTag(NAME_FIELD_TAG).performImeAction()
        composeRule.waitForIdle()

        assertThat(config.name.get()).isEqualTo("By keyboard")
        assertThat(edited.size).isEqualTo(1)
        composeRule.onNodeWithTag(NAME_FIELD_TAG).assertDoesNotExist()
    }

    @Test
    fun `cancel leaves the name as it was`() {
        val config = config("Kept")
        val edited = mutableListOf<Unit>()
        renderPane(config, edited = { edited += Unit })

        composeRule.onNodeWithTag(PANE_EDIT_NAME_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NAME_FIELD_TAG).performTextReplacement("Discarded")
        composeRule.onNodeWithTag(NAME_CANCEL_TAG).performClick()
        composeRule.waitForIdle()

        assertThat(config.name.get()).isEqualTo("Kept")
        assertThat(edited.size).isEqualTo(0)
        composeRule.onNodeWithTag(PANE_TITLE_TAG).assertTextEquals("Kept")
    }

    @Test
    fun `a blank name cannot be saved`() {
        val config = config("Kept")
        val edited = mutableListOf<Unit>()
        renderPane(config, edited = { edited += Unit })

        composeRule.onNodeWithTag(PANE_EDIT_NAME_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(NAME_FIELD_TAG).performTextReplacement("   ")
        composeRule.onNodeWithTag(NAME_SAVE_TAG).assertIsNotEnabled()
        composeRule.onNodeWithTag(NAME_FIELD_TAG).performImeAction()
        composeRule.waitForIdle()

        assertThat(config.name.get()).isEqualTo("Kept")
        assertThat(edited.size).isEqualTo(0)
        composeRule.onNodeWithTag(NAME_FIELD_TAG).assertIsDisplayed()
    }

    @Test
    fun `the menu holds export copy and delete and nothing else`() {
        renderPane(config())

        composeRule.onNodeWithContentDescription(str(R.string.p_more_options)).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(str(R.string.battle_config_item_export)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.battle_config_item_copy)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.battle_config_item_delete)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.battle_config_item_edit_name)).assertDoesNotExist()
    }

    @Test
    fun `the subtitle shows the usage text`() {
        renderPane(config(), subtitle = "usage line")

        composeRule.onNodeWithTag(PANE_SUBTITLE_TAG).assertIsDisplayed()
        composeRule.onNodeWithText("usage line", substring = true).assertIsDisplayed()
    }

    @Test
    fun `usage text says there is no record or shows the last run and the window count`() {
        val configs = listOf(ConfigRef("x", "Farm"))
        val usage = configUsage(
            listOf(
                battleLogFixture(
                    "r1",
                ).copy(configId = "x", endedAt = 1_793_750_400_000, reasonText = "8 runs completed"),
                battleLogFixture("r2").copy(configId = "x", endedAt = 1_793_750_300_000),
            ),
            configs,
        )

        composeRule.setContent {
            FGATheme {
                Text(usageText(null))
                Text(usageText(usage["x"]))
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(str(R.string.battle_config_pane_no_record)).assertIsDisplayed()
        composeRule.onNodeWithText("8 runs completed", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("2 of the last 100", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    fun `the narrow editor keeps the heading and a name card without notes`() {
        val config = config("Narrow config")
        composeRule.setContent {
            FGATheme {
                BattleConfigContent(
                    config = config,
                    maxSkillText = "",
                    onExport = {},
                    onCopy = {},
                    onDelete = {},
                    navigate = {},
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText(str(R.string.battle_config_edit)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.p_battle_config_name)).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.p_battle_config_notes)).assertDoesNotExist()
        composeRule.onNodeWithText("Narrow config").assertIsDisplayed()
        composeRule.onNodeWithTag(PANE_EDIT_NAME_TAG).assertIsDisplayed()
        composeRule.onNodeWithText(str(R.string.battle_config_item_edit_name)).assertDoesNotExist()
    }
}
