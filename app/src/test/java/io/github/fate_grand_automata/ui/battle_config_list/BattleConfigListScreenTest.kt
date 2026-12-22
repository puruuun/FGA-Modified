package io.github.fate_grand_automata.ui.battle_config_list

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isLessThan
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [32], qualifiers = "w1020dp-h700dp")
class BattleConfigListScreenTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules = screenshotRules(composeRule)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun makeConfig(
        id: String,
        name: String,
        folder: String = "",
        server: GameServer? = null,
        notes: String = "",
    ): BattleConfigCore = BattleConfigCore(id, context).apply {
        this.name.set(name)
        this.notes.set(notes)
        this.folder.set(folder)
        this.server.set(server?.let { BattleConfigCore.Server.Set(it) } ?: BattleConfigCore.Server.NotSet)
    }

    private class Harness {
        var selectionMode by mutableStateOf(false)
        var selected by mutableStateOf(emptySet<String>())
        var expanded by mutableStateOf(emptySet<String>())
        var selectedId by mutableStateOf<String?>(null)
        var chip by mutableStateOf<String?>(null)
        var sort by mutableStateOf(ConfigSort.Name)
        val edited = mutableListOf<String>()
        val added = mutableListOf<Unit>()
    }

    private fun render(
        configs: List<BattleConfigCore>,
        harness: Harness = Harness(),
        usage: Map<String, ConfigUsage> = emptyMap(),
    ): Harness {
        composeRule.setContent {
            FGATheme {
                BattleConfigListContent(
                    configs = configs,
                    selectionMode = harness.selectionMode,
                    selectedConfigs = harness.selected,
                    expandedFolders = harness.expanded,
                    folderRevision = 0,
                    usage = usage,
                    sort = harness.sort,
                    serverChip = harness.chip,
                    selectedId = harness.selectedId,
                    action = { action ->
                        when (action) {
                            is BattleConfigListAction.Edit -> harness.edited += action.id

                            is BattleConfigListAction.Select -> harness.selectedId = action.id

                            is BattleConfigListAction.SetServerChip -> harness.chip = action.key

                            is BattleConfigListAction.SetSort -> harness.sort = action.sort

                            BattleConfigListAction.AddNew -> harness.added += Unit

                            is BattleConfigListAction.StartSelection -> {
                                harness.selectionMode = true
                                harness.selected = setOf(action.id)
                            }

                            is BattleConfigListAction.ToggleSelected -> {
                                val next = harness.selected.let {
                                    if (action.id in it) it - action.id else it + action.id
                                }
                                harness.selected = next
                                if (next.isEmpty()) harness.selectionMode = false
                            }

                            is BattleConfigListAction.ToggleFolder -> harness.expanded = harness.expanded.let {
                                if (action.key in it) it - action.key else it + action.key
                            }

                            else -> {}
                        }
                    },
                    editor = { id, _ ->
                        Box(Modifier.testTag("editor")) { Text("editing:$id") }
                    },
                )
            }
        }
        composeRule.waitForIdle()
        return harness
    }

    private fun rowTop(id: String) = composeRule.onNodeWithTag("$CONFIG_ROW_TAG_PREFIX$id").getBoundsInRoot().top

    @Test
    fun `1020dp shows the list pane and the editor pane side by side`() {
        render(listOf(makeConfig("a", "Alpha"), makeConfig("b", "Beta")))

        val list = composeRule.onNodeWithTag(LIST_PANE_TAG).getBoundsInRoot()
        val editor = composeRule.onNodeWithTag(EDITOR_PANE_TAG).getBoundsInRoot()

        assertThat(list.width).isEqualTo(320.dp)
        assertThat(list.right).isLessThan(editor.left + 1.dp)
        composeRule.onNodeWithTag(NEW_CONFIG_TAG).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    fun `a phone width shows only the list`() {
        render(listOf(makeConfig("a", "Alpha")))

        composeRule.onAllNodesWithTag(EDITOR_PANE_TAG).assertCountEquals(0)
        composeRule.onAllNodesWithTag(NEW_CONFIG_TAG).assertCountEquals(0)
        composeRule.onNodeWithTag(LIST_PANE_TAG).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w839dp-h700dp")
    fun `839dp is still one pane`() {
        render(listOf(makeConfig("a", "Alpha")))

        composeRule.onAllNodesWithTag(EDITOR_PANE_TAG).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w840dp-h700dp")
    fun `840dp is two panes`() {
        render(listOf(makeConfig("a", "Alpha")))

        composeRule.onNodeWithTag(EDITOR_PANE_TAG).assertIsDisplayed()
    }

    @Test
    fun `the first config in the list is shown in the editor until another is selected`() {
        val harness = render(listOf(makeConfig("a", "Alpha"), makeConfig("b", "Beta")))

        composeRule.onNodeWithText("editing:a").assertIsDisplayed()

        composeRule.onNodeWithText("Beta").performClick()
        composeRule.waitForIdle()

        assertThat(harness.selectedId).isEqualTo("b")
        composeRule.onNodeWithText("editing:b").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    fun `a tap on a phone opens the full screen editor`() {
        val harness = render(listOf(makeConfig("a", "Alpha"), makeConfig("b", "Beta")))

        composeRule.onNodeWithText("Beta").performClick()

        assertThat(harness.edited).isEqualTo(listOf("b"))
        assertThat(harness.selectedId).isEqualTo(null)
    }

    @Test
    fun `chips show the counts and filter the list by server`() {
        val configs = listOf(
            makeConfig("k1", "KrOne", server = GameServer.Kr),
            makeConfig("j1", "JpOne", server = GameServer.Jp.Original),
            makeConfig("j2", "JpTwo", server = GameServer.Jp.Original),
            makeConfig("n1", "NoServer"),
        )
        val harness = render(configs)

        composeRule.onNodeWithText(context.getString(R.string.battle_config_list_chip_all, 4)).assertIsDisplayed()
        composeRule.onNodeWithText("JP 2").assertIsDisplayed()
        composeRule.onNodeWithText("KR 1").assertIsDisplayed()

        composeRule.onNodeWithTag("$CHIP_TAG_PREFIX${GameServer.Kr.serialize()}").performClick()
        composeRule.waitForIdle()

        assertThat(harness.chip).isEqualTo(GameServer.Kr.serialize())
        composeRule.onNodeWithText("KrOne").assertIsDisplayed()
        composeRule.onNodeWithText("JpOne").assertDoesNotExist()
        composeRule.onNodeWithText("NoServer").assertDoesNotExist()
        composeRule.onNodeWithText("editing:k1").assertIsDisplayed()

        composeRule.onNodeWithTag("$CHIP_TAG_PREFIX$CHIP_ALL_KEY").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("NoServer").assertIsDisplayed()
    }

    @Test
    fun `no chips are shown when no config has a server`() {
        render(listOf(makeConfig("a", "Alpha")))

        composeRule.onAllNodesWithTag("$CHIP_TAG_PREFIX$CHIP_ALL_KEY").assertCountEquals(0)
    }

    @Test
    fun `the default sort is by name and the dropdown changes the order`() {
        val configs = listOf(makeConfig("c", "Charlie"), makeConfig("a", "Alpha"), makeConfig("b", "Bravo"))
        val usage = configUsage(
            listOf(
                io.github.fate_grand_automata.battlelog.battleLogFixture("r1").copy(configId = "c", endedAt = 100),
            ),
            configs.map { ConfigRef(it.id, it.name.get()) },
        )
        val harness = render(configs, usage = usage)

        composeRule.onNodeWithTag(SORT_BUTTON_TAG).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.battle_config_list_sort_name)).assertIsDisplayed()
        assertThat(rowTop("a")).isLessThan(rowTop("b"))
        assertThat(rowTop("b")).isLessThan(rowTop("c"))

        composeRule.onNodeWithTag(SORT_BUTTON_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("$SORT_TAG_PREFIX${ConfigSort.Frequent.key}").assertIsDisplayed()
        composeRule.onNodeWithTag("$SORT_TAG_PREFIX${ConfigSort.Recent.key}").performClick()
        composeRule.waitForIdle()

        assertThat(harness.sort).isEqualTo(ConfigSort.Recent)
        assertThat(rowTop("c")).isLessThan(rowTop("a"))
        assertThat(rowTop("a")).isLessThan(rowTop("b"))
        composeRule.onNodeWithText(context.getString(R.string.battle_config_list_sort_recent)).assertIsDisplayed()
    }

    @Test
    fun `the selected chip is marked selected and the others are not`() {
        render(
            listOf(makeConfig("k1", "KrOne", server = GameServer.Kr)),
            Harness().apply {
                chip =
                    GameServer.Kr.serialize()
            },
        )

        composeRule.onNodeWithTag("$CHIP_TAG_PREFIX${GameServer.Kr.serialize()}").assertIsSelected()
        composeRule.onNodeWithTag("$CHIP_TAG_PREFIX$CHIP_ALL_KEY").assertIsNotSelected()
    }

    @Test
    fun `a folder header reads name and count and the unfiled configs follow the folders with no header`() {
        render(listOf(makeConfig("f1", "InFolder", folder = "Farm"), makeConfig("u1", "Loose")))

        composeRule.onNodeWithText("Farm · 1").assertIsDisplayed()
        composeRule.onNodeWithText("Loose").assertIsDisplayed()
        composeRule.onAllNodesWithText("No folder", substring = true).assertCountEquals(0)
        composeRule.onAllNodesWithText("폴더 없음", substring = true).assertCountEquals(0)
        assertThat(rowTop("u1")).isGreaterThan(
            composeRule.onNodeWithTag("${FOLDER_BOX_TAG_PREFIX}farm").getBoundsInRoot().bottom,
        )
    }

    @Test
    fun `rows of an open folder sit inside its box and unfiled rows do not`() {
        render(
            listOf(makeConfig("f1", "InFolder", folder = "Farm"), makeConfig("u1", "Loose")),
            Harness().apply { expanded = setOf("farm") },
        )

        val box = composeRule.onNodeWithTag("${FOLDER_BOX_TAG_PREFIX}farm").getBoundsInRoot()
        val inside = composeRule.onNodeWithTag("${CONFIG_ROW_TAG_PREFIX}f1").getBoundsInRoot()
        val loose = composeRule.onNodeWithTag("${CONFIG_ROW_TAG_PREFIX}u1").getBoundsInRoot()
        assertThat(inside.top >= box.top && inside.bottom <= box.bottom).isEqualTo(true)
        assertThat(loose.top >= box.bottom).isEqualTo(true)
    }

    @Test
    fun `a config row is at least forty eight dp tall`() {
        render(listOf(makeConfig("a", "Alpha")))

        val height = composeRule.onNodeWithTag("${CONFIG_ROW_TAG_PREFIX}a").getBoundsInRoot().height
        assertThat(height >= 48.dp).isEqualTo(true)
    }

    @Test
    fun `a config row keeps its height and text position when selection mode starts`() {
        val harness = render(listOf(makeConfig("a", "Alpha"), makeConfig("b", "Beta")))
        val row = composeRule.onNodeWithTag("${CONFIG_ROW_TAG_PREFIX}a")
        val before = row.getBoundsInRoot()
        val textBefore = composeRule.onNodeWithText("Alpha").getBoundsInRoot()

        harness.selectionMode = true
        harness.selected = setOf("a")
        composeRule.waitForIdle()

        val after = row.getBoundsInRoot()
        val textAfter = composeRule.onNodeWithText("Alpha").getBoundsInRoot()
        assertThat(after.height).isEqualTo(before.height)
        assertThat(textAfter.top - after.top).isEqualTo(textBefore.top - before.top)
    }

    @Test
    fun `a collapsed folder hides its configs and a tap opens it`() {
        render(listOf(makeConfig("f1", "FolderConfig", folder = "Farm"), makeConfig("u1", "SoloConfig")))

        composeRule.onNodeWithText("FolderConfig").assertDoesNotExist()
        composeRule.onNodeWithTag("${FOLDER_BOX_TAG_PREFIX}farm").assertIsDisplayed()

        composeRule.onNodeWithText("Farm", substring = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("FolderConfig").assertIsDisplayed()

        composeRule.onNodeWithText("Farm", substring = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("FolderConfig").assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `long press starts multi select and the move to folder action appears`() {
        val harness = render(
            listOf(
                makeConfig("f1", "FolderOne", folder = "Farm"),
                makeConfig("f2", "FolderTwo", folder = "Farm"),
            ),
            Harness().apply { expanded = setOf("farm") },
        )

        composeRule.onNodeWithText("FolderOne").performTouchInput { longClick() }
        composeRule.waitForIdle()

        composeRule.onNodeWithContentDescription(context.getString(R.string.battle_config_folder_move))
            .assertIsDisplayed()
        assertThat(harness.selected).isEqualTo(setOf("f1"))

        composeRule.onNodeWithText("FolderTwo").performClick()
        composeRule.waitForIdle()
        assertThat(harness.selected).isEqualTo(setOf("f1", "f2"))

        composeRule.onNodeWithText("FolderOne").performClick()
        composeRule.waitForIdle()
        assertThat(harness.selected).isEqualTo(setOf("f2"))
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = "w400dp-h800dp")
    fun `long press multi select works on a phone too`() {
        val harness = render(listOf(makeConfig("a", "Alpha"), makeConfig("b", "Beta")))

        composeRule.onNodeWithText("Alpha").performTouchInput { longClick() }
        composeRule.waitForIdle()

        assertThat(harness.selected).isEqualTo(setOf("a"))
        composeRule.onNodeWithContentDescription(context.getString(R.string.battle_config_folder_move))
            .assertIsDisplayed()
    }

    @Test
    fun `there is no heading and the chips head the list pane`() {
        render(listOf(makeConfig("a", "Alpha", server = GameServer.Kr)))

        composeRule.onNodeWithText(context.getString(R.string.p_battle_config)).assertDoesNotExist()
        val list = composeRule.onNodeWithTag(LIST_PANE_TAG).getBoundsInRoot()
        val chip = composeRule.onNodeWithTag("$CHIP_TAG_PREFIX$CHIP_ALL_KEY").getBoundsInRoot()

        assertThat(list.top).isLessThan(chip.top)
    }

    @Test
    fun `the list has no import or export icons outside selection mode`() {
        composeRule.setContent {
            FGATheme {
                BattleConfigListContent(
                    configs = listOf(makeConfig("a", "Alpha")),
                    selectionMode = false,
                    selectedConfigs = emptySet(),
                    expandedFolders = emptySet(),
                    folderRevision = 0,
                    action = {},
                )
            }
        }

        composeRule.onAllNodesWithContentDescription(context.getString(R.string.battle_config_list_export_all))
            .assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription(context.getString(R.string.battle_config_item_export))
            .assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription("Import").assertCountEquals(0)
        composeRule.onAllNodesWithTag(ACTION_MOVE_TAG).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "w400dp-h800dp")
    fun `selection mode shows only move and delete in the first row on a phone`() {
        val actions = mutableListOf<BattleConfigListAction>()
        composeRule.setContent {
            FGATheme {
                BattleConfigListContent(
                    configs = listOf(makeConfig("a", "Alpha")),
                    selectionMode = true,
                    selectedConfigs = setOf("a"),
                    expandedFolders = emptySet(),
                    folderRevision = 0,
                    action = { actions += it },
                )
            }
        }

        composeRule.onNodeWithContentDescription(context.getString(R.string.battle_config_folder_move)).performClick()
        composeRule.onNodeWithContentDescription(context.getString(R.string.battle_config_list_delete)).performClick()
        composeRule.onAllNodesWithContentDescription(context.getString(R.string.battle_config_item_export))
            .assertCountEquals(0)
        composeRule.onAllNodesWithContentDescription(context.getString(R.string.battle_config_list_export_all))
            .assertCountEquals(0)

        assertThat(actions.map { it::class }).isEqualTo(
            listOf(
                BattleConfigListAction.MoveToFolder::class,
                BattleConfigListAction.Delete::class,
            ),
        )
    }

    @Test
    fun `new config button reports AddNew`() {
        val harness = render(listOf(makeConfig("a", "Alpha")))

        composeRule.onNodeWithTag(NEW_CONFIG_TAG).performClick()

        assertThat(harness.added.size).isEqualTo(1)
    }

    @Test
    fun `rows carry a server badge`() {
        render(listOf(makeConfig("k1", "KrOne", server = GameServer.Kr)))

        composeRule.onNode(hasTestTag("$CONFIG_ROW_TAG_PREFIX" + "k1")).assertIsDisplayed()
        composeRule.onNodeWithText("KR", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `a memo shows its first non blank line under the name`() {
        render(listOf(makeConfig("a", "Alpha", notes = "\n  first line  \nsecond line")))

        composeRule.onNodeWithTag("$CONFIG_NOTES_TAG_PREFIX" + "a", useUnmergedTree = true).assertIsDisplayed()
            .assertTextEquals("first line")
        composeRule.onNodeWithText("second line", useUnmergedTree = true).assertDoesNotExist()
        val name = composeRule.onNodeWithText("Alpha", useUnmergedTree = true).getBoundsInRoot()
        val note = composeRule.onNodeWithTag("$CONFIG_NOTES_TAG_PREFIX" + "a", useUnmergedTree = true).getBoundsInRoot()
        assertThat(note.top >= name.bottom).isEqualTo(true)
    }

    @Test
    fun `a blank memo shows nothing under the name`() {
        render(listOf(makeConfig("a", "Alpha", notes = "   \n  "), makeConfig("b", "Beta")))

        composeRule.onNodeWithTag("$CONFIG_NOTES_TAG_PREFIX" + "a", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("$CONFIG_NOTES_TAG_PREFIX" + "b", useUnmergedTree = true).assertDoesNotExist()
    }
}
