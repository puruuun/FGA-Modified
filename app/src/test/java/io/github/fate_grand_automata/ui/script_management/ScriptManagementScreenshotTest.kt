package io.github.fate_grand_automata.ui.script_management

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.prefs.PreferencesImpl
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.prefs.core.CompletedRunsHolder
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.enums.GameServer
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
class ScriptManagementScreenshotTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules = screenshotRules(composeRule)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun viewModel(): ScriptManagementViewModel {
        val shared = context.getSharedPreferences("script_mgmt_shot", Context.MODE_PRIVATE)
        shared.edit().clear().commit()
        val prefsCore = PrefsCore(PrefMaker(shared), context)
        val prefs = PreferencesImpl(prefsCore, CompletedRunsHolder())
        listOf(
            Triple("Farm AP20", GameServer.Kr, ""),
            Triple("Event lottery", GameServer.Jp.Original, "Events"),
            Triple("Grail run", GameServer.Jp.Original, "Events"),
            Triple("Dailies", GameServer.Kr, ""),
            Triple("90", GameServer.Jp.Original, ""),
        ).forEachIndexed { i, (name, server, folder) ->
            prefs.addBattleConfig("shot_$i")
            prefsCore.forBattleConfig("shot_$i").apply {
                this.name.set(name)
                this.server.set(BattleConfigCore.Server.Set(server))
                this.folder.set(folder)
            }
        }
        return ScriptManagementViewModel(prefsCore, ScriptTransfer(prefs))
    }

    private fun screen(widthDp: Int, heightDp: Int, language: String = "ko") = composeRule.shoot(
        "script_management",
        "screen",
        widthDp,
        heightDp,
        locale = language,
    ) {
        ScriptManagementContent(
            destinationName = "FGA",
            overwriteImages = false,
            onImportFiles = {},
            onImportFolder = {},
            onImportImages = {},
            onOverwrite = {},
            onExportAll = {},
            onExportPicked = {},
            onImportGrowth = {},
            onExportGrowth = {},
        )
    }

    private fun picker(widthDp: Int, heightDp: Int) {
        val vm = viewModel()
        vm.toggleChecked("shot_0")
        vm.toggleChecked("shot_2")
        composeRule.shoot("script_management", "picker", widthDp, heightDp, locale = "ko") {
            val configs by vm.configs.collectAsState(emptyList())
            val checked by vm.checked.collectAsState()
            val chip by vm.chip.collectAsState()
            ScriptPickerContent(
                configs = configs,
                checked = checked,
                chip = chip,
                onChip = vm::setChip,
                onToggle = vm::toggleChecked,
                onToggleAll = vm::toggleAll,
                onExport = {},
                onBack = {},
            )
        }
    }

    @Test
    fun screenPhone() = screen(360, 800)

    @Test fun transferKo() = screen(390, 970, "ko")

    @Test fun transferJa() = screen(390, 990, "ja")

    @Test fun transferEn() = screen(390, 970, "en")

    @Test
    fun screenTablet1020() = screen(1020, 700)

    @Test
    fun pickerPhone() = picker(360, 800)

    @Test
    fun pickerTablet1020() = picker(1020, 700)
}
