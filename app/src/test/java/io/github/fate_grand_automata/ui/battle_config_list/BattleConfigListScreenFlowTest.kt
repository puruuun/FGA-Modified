package io.github.fate_grand_automata.ui.battle_config_list

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

    private fun show() {
        composeRule.setContent {
            FGATheme {
                BattleConfigListScreen(
                    vm = vm,
                    navigate = {},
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
}
