package io.github.fate_grand_automata.ui.battle_config_list

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.ui.battle_config_item.BattleConfigContent
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class AutoSkillScreenshotTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules = screenshotRules(composeRule)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val configs by lazy {
        listOf(
            Triple("Farm AP20", GameServer.Kr, ""),
            Triple("Event lottery", GameServer.Jp.Original, "Events"),
            Triple("Grail run", GameServer.Jp.Original, "Events"),
            Triple("Dailies", GameServer.Kr, ""),
            Triple("90", GameServer.Jp.Original, ""),
        ).mapIndexed { i, (name, server, folder) ->
            BattleConfigCore("autoskill_shot_$i", context).apply {
                this.name.set(name)
                this.server.set(BattleConfigCore.Server.Set(server))
                this.folder.set(folder)
            }
        }
    }

    private val usage by lazy {
        configUsage(
            listOf(
                battleLogFixture("r1").copy(configId = configs[0].id, endedAt = 1_793_750_400_000),
                battleLogFixture("r2").copy(configId = configs[1].id, endedAt = 1_793_750_000_000),
            ),
            configs.map { ConfigRef(it.id, it.name.get()) },
        )
    }

    private fun shot(widthDp: Int, heightDp: Int, dark: Boolean = false) =
        composeRule.shoot("auto_skill_screen", "tab", widthDp, heightDp, dark = dark) {
            BattleConfigListContent(
                configs = configs,
                selectionMode = false,
                selectedConfigs = emptySet(),
                expandedFolders = setOf("events"),
                folderRevision = 0,
                usage = usage,
                selectedId = configs[0].id,
                action = {},
                editor = { id, _ ->
                    BattleConfigContent(
                        config = configs.first { it.id == id },
                        maxSkillText = "",
                        onExport = {},
                        onCopy = {},
                        onDelete = {},
                        navigate = {},
                        paneMode = true,
                        paneSubtitle = "Last run 12/14/26, 9:00 AM · 2 of the last 100",
                    )
                },
            )
        }

    @Test
    fun phone() = shot(360, 800)

    @Test
    fun tablet1020() = shot(1020, 700)

    @Test
    fun phoneDark() = shot(360, 800, dark = true)

    @Test
    fun tablet1020Dark() = shot(1020, 700, dark = true)

    private fun editorShot(dark: Boolean) = composeRule.shoot("auto_skill_screen", "editor", 360, 1500, dark = dark) {
        BattleConfigContent(
            config = configs.first(),
            maxSkillText = "",
            onExport = {},
            onCopy = {},
            onDelete = {},
            navigate = {},
            paneMode = true,
            paneSubtitle = "Last run 12/14/26, 9:00 AM · 2 of the last 100",
        )
    }

    @Test
    fun editorPhone() = editorShot(dark = false)

    @Test
    fun editorPhoneDark() = editorShot(dark = true)
}
