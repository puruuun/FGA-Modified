package io.github.fate_grand_automata.ui.battle_config_list

import android.app.Application
import android.content.Context
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.battlelog.BattleLogRepository
import io.github.fate_grand_automata.prefs.PreferencesImpl
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.prefs.core.CompletedRunsHolder
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.battle_config_item.ServerChangeEffect
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [32], qualifiers = "w1020dp-h700dp")
class BattleConfigListScreenFlowTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules = screenshotRules(composeRule)

    private lateinit var context: Application
    private lateinit var prefsCore: PrefsCore
    private lateinit var prefs: PreferencesImpl
    private lateinit var vm: BattleConfigListViewModel

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val shared = context.getSharedPreferences("flow_prefs", Context.MODE_PRIVATE)
        shared.edit().clear().commit()
        prefsCore = PrefsCore(PrefMaker(shared), context)
        prefs = PreferencesImpl(prefsCore, CompletedRunsHolder())
        vm = BattleConfigListViewModel(
            prefsCore = prefsCore,
            prefs = prefs,
            battleLog = BattleLogRepository(File(context.cacheDir, "flow-battle-log")),
            listState = AutoSkillListState(
                AutoSkillListPrefsCore(PrefMaker(context.getSharedPreferences("flow_list", Context.MODE_PRIVATE))),
            ),
        )
    }

    private fun addConfig(id: String, name: String, server: GameServer? = null): BattleConfigCore {
        prefs.addBattleConfig(id)
        return prefsCore.forBattleConfig(id).apply {
            this.name.set(name)
            this.server.set(server?.let { BattleConfigCore.Server.Set(it) } ?: BattleConfigCore.Server.NotSet)
        }
    }

    private lateinit var back: OnBackPressedDispatcher

    private fun show(navigate: (String) -> Unit = {}) {
        composeRule.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            FGATheme {
                BattleConfigListScreen(
                    vm = vm,
                    navigate = navigate,
                    navigateEditor = { _, _ -> },
                    pane = { id, _, callbacks ->
                        val core = prefsCore.forBattleConfig(id)
                        ServerChangeEffect(core, callbacks.onServerChanged)
                        Column {
                            Text("editing:$id")
                            Button(
                                onClick = { core.server.set(BattleConfigCore.Server.Set(GameServer.Kr)) },
                                modifier = Modifier.testTag("pane-kr"),
                            ) { Text("to KR") }
                            Button(
                                onClick = {
                                    prefs.removeBattleConfig(id)
                                    callbacks.onDeleted()
                                },
                                modifier = Modifier.testTag("pane-delete"),
                            ) { Text("delete") }
                            Button(
                                onClick = {
                                    addConfig("copy-of-$id", "Copy")
                                    callbacks.onCopied("copy-of-$id")
                                },
                                modifier = Modifier.testTag("pane-copy"),
                            ) { Text("copy") }
                        }
                    },
                )
            }
        }
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithTag(CONFIG_GRID_TAG).fetchSemanticsNodes().isNotEmpty() &&
                composeRule.onAllNodesWithTag("$CONFIG_ROW_TAG_PREFIX" + "a").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun editing(id: String) = composeRule.onNodeWithText("editing:$id")

    @Test
    fun `deleting in the pane selects the next config then the previous one then the empty state`() {
        addConfig("a", "Alpha")
        addConfig("b", "Bravo")
        addConfig("c", "Charlie")
        show()

        composeRule.onNodeWithTag("$CONFIG_ROW_TAG_PREFIX" + "b").performClick()
        composeRule.waitForIdle()
        editing("b").assertIsDisplayed()

        composeRule.onNodeWithTag("pane-delete").performClick()
        composeRule.waitForIdle()
        editing("c").assertIsDisplayed()

        composeRule.onNodeWithTag("pane-delete").performClick()
        composeRule.waitForIdle()
        editing("a").assertIsDisplayed()

        composeRule.onNodeWithTag("pane-delete").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithText(context.getString(R.string.battle_config_list_new)).assertCountEquals(2)
        composeRule.onAllNodesWithTag("pane-delete").assertCountEquals(0)
    }

    @Test
    fun `copying in the pane selects the copy`() {
        addConfig("a", "Alpha")
        addConfig("b", "Bravo")
        show()

        composeRule.onNodeWithTag("pane-copy").performClick()
        composeRule.waitForIdle()

        editing("copy-of-a").assertIsDisplayed()
    }

    @Test
    fun `changing the server in the pane refreshes the chips and falls back to all`() {
        addConfig("a", "Alpha", GameServer.Jp.Original)
        addConfig("k", "Kay", GameServer.Kr)
        vm.setServerChip(GameServer.Jp.Original.serialize())
        show()

        composeRule.onNodeWithTag("$CHIP_TAG_PREFIX${GameServer.Jp.Original.serialize()}").assertIsSelected()
        editing("a").assertIsDisplayed()

        composeRule.onNodeWithTag("pane-kr").performClick()
        composeRule.waitForIdle()

        composeRule.onAllNodesWithTag("$CHIP_TAG_PREFIX${GameServer.Jp.Original.serialize()}").assertCountEquals(0)
        composeRule.onNodeWithText("KR 2").assertIsDisplayed()
        composeRule.onNodeWithTag("$CHIP_TAG_PREFIX$CHIP_ALL_KEY").assertIsSelected()
        composeRule.onNodeWithText("Kay").assertIsDisplayed()
    }

    private fun row(id: String) = composeRule.onNodeWithTag("$CONFIG_ROW_TAG_PREFIX$id")

    private fun search(text: String) {
        composeRule.onNodeWithContentDescription(context.getString(R.string.portrait_import_search)).performClick()
        composeRule.onNode(hasSetTextAction()).performTextReplacement(text)
    }

    @Test
    fun `deleting selected search results in the editor keeps only existing selections`() {
        addConfig("a", "Alpha")
        addConfig("b", "Bravo")
        addConfig("c", "Other")
        show()
        search("a")
        row("a").performTouchInput { longClick() }
        row("b").performClick()
        assertEquals(setOf("a", "b"), vm.selectedConfigs.value)
        composeRule.onNodeWithTag("pane-delete").performClick()
        composeRule.waitForIdle()
        assertEquals(setOf("b"), vm.selectedConfigs.value)
        editing("b").assertIsDisplayed()
        composeRule.onNodeWithTag("pane-delete").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ACTION_DELETE_TAG).assertDoesNotExist()
        assertEquals(emptySet<String>(), vm.selectedConfigs.value)
        assertEquals("c", prefs.battleConfigs.single().id)
    }

    @Test
    fun `editing the notes never leaves a hidden search result selected for deletion`() {
        val a = addConfig("a", "Alpha").apply { notes.set("주회") }
        val b = addConfig("b", "Bravo").apply { notes.set("주회") }
        show()
        search("주회")
        row("a").performTouchInput { longClick() }
        row("b").performClick()
        editing("a").assertIsDisplayed()
        assertEquals(setOf("a", "b"), vm.selectedConfigs.value)
        composeRule.runOnIdle { a.notes.set("완료") }
        row("a").assertDoesNotExist()
        editing("b").assertIsDisplayed()
        assertEquals(setOf("b"), vm.selectedConfigs.value)
        composeRule.runOnIdle { b.notes.set("완료") }
        composeRule.onNodeWithTag(ACTION_DELETE_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(ACTION_MOVE_TAG).assertDoesNotExist()
        assertEquals(emptySet<String>(), vm.selectedConfigs.value)
        assertEquals(2, prefs.battleConfigs.size)
    }

    @Test
    fun `copying a search result opens the new copy even when its name does not match`() {
        addConfig("a", "Alpha")
        show()
        search("Alpha")
        composeRule.onNodeWithTag("pane-copy").performClick()
        composeRule.onNode(hasSetTextAction()).assertDoesNotExist()
        editing("copy-of-a").assertIsDisplayed()
        assertEquals(2, prefs.battleConfigs.size)
    }

    @Test
    fun `search combines the server with names and live notes and restores collapsed folders`() {
        addConfig("a", "Alpha", GameServer.Kr)
        val b = addConfig("b", "Bravo", GameServer.Jp.Original).apply {
            notes.set("周回 ALPHA event")
            folder.set("イベント")
        }
        addConfig("c", "Charlie", GameServer.Jp.Original)
        show()
        row("b").assertDoesNotExist()
        search("  aLpHa  ")
        row("a").assertIsDisplayed()
        row("b").assertIsDisplayed()
        row("c").assertDoesNotExist()
        composeRule.onNodeWithTag(CHIP_TAG_PREFIX + GameServer.Jp.Original.serialize()).performClick()
        row("a").assertDoesNotExist()
        editing("b").assertIsDisplayed()
        composeRule.runOnIdle { b.notes.set("周回") }
        composeRule.onNodeWithText(context.getString(R.string.portrait_import_no_results)).assertIsDisplayed()
        composeRule.runOnIdle { b.name.set("Alpha JP") }
        row("b").assertIsDisplayed()
        composeRule.onNodeWithContentDescription(context.getString(R.string.portrait_import_close)).performClick()
        row("b").assertDoesNotExist()
        row("c").assertIsDisplayed()
        row("a").assertDoesNotExist()
        assertEquals(emptySet<String>(), vm.expandedFolders.value)
    }

    @Test
    @Config(qualifiers = "ko-w360dp-h740dp-hdpi")
    fun `back ends selection before closing search and the unfiltered list returns`() {
        addConfig("a", "사과", GameServer.Kr)
        addConfig("b", "꽃", GameServer.Jp.Original).notes.set("이벤트 주회")
        val opened = mutableListOf<String>()
        show { opened.add(it) }
        search("주회")
        row("a").assertDoesNotExist()
        row("b").performTouchInput { longClick() }
        composeRule.onNodeWithText("주회").assertIsNotEnabled()
        composeRule.onNodeWithTag(CHIP_TAG_PREFIX + CHIP_ALL_KEY).assertIsNotEnabled()
        composeRule.onNodeWithTag(CHIP_TAG_PREFIX + GameServer.Kr.serialize()).assertIsNotEnabled()
        assertEquals(setOf("b"), vm.selectedConfigs.value)
        composeRule.runOnIdle { back.onBackPressed() }
        composeRule.onNodeWithTag(ACTION_DELETE_TAG).assertDoesNotExist()
        row("a").assertDoesNotExist()
        row("b").performClick()
        assertEquals(listOf("b"), opened)
        composeRule.runOnIdle { back.onBackPressed() }
        composeRule.onNode(hasSetTextAction()).assertDoesNotExist()
        row("a").assertIsDisplayed()
        row("b").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "ja-w1020dp-h700dp")
    fun `a new config leaves empty search results and uses the existing editor`() {
        addConfig("a", "通常", GameServer.Jp.Original)
        show()
        search("イベント")
        composeRule.onNodeWithText(context.getString(R.string.portrait_import_no_results)).assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.battle_config_list_no_items)).assertDoesNotExist()
        composeRule.onNodeWithTag(NEW_CONFIG_TAG).performClick()
        composeRule.onNode(hasSetTextAction()).assertDoesNotExist()
        val created = prefs.battleConfigs.single { it.id != "a" }
        editing(created.id).assertIsDisplayed()
        assertEquals(2, prefs.battleConfigs.size)
    }

    @Test
    @Config(qualifiers = "ko-w800dp-h300dp-land-hdpi")
    fun `a landscape search can be closed without hitting the new config button`() {
        addConfig("a", "주회", GameServer.Kr)
        show()
        search("주회")
        val close = composeRule.onNodeWithContentDescription(context.getString(R.string.portrait_import_close))
        val create = composeRule.onNodeWithContentDescription("Create new config")
        val button = create.fetchSemanticsNode().boundsInRoot
        val dismiss = close.fetchSemanticsNode().boundsInRoot
        assertTrue("$dismiss $button", !button.overlaps(dismiss))
        close.performClick()
        assertEquals(1, prefs.battleConfigs.size)
    }
}
