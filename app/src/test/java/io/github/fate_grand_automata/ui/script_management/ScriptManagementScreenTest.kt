package io.github.fate_grand_automata.ui.script_management

import android.app.Application
import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThan
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.PreferencesImpl
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.prefs.core.CompletedRunsHolder
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.more.AdditionalToolsContent
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [32], qualifiers = "en-w360dp-h800dp-hdpi")
class ScriptManagementScreenTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules = screenshotRules(composeRule)

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var prefsCore: PrefsCore
    private lateinit var vm: ScriptManagementViewModel

    @Before
    fun setUp() {
        val shared = context.getSharedPreferences("script_mgmt_ui", Context.MODE_PRIVATE)
        shared.edit().clear().commit()
        prefsCore = PrefsCore(PrefMaker(shared), context)
        val prefs = PreferencesImpl(prefsCore, CompletedRunsHolder())
        vm = ScriptManagementViewModel(prefsCore, ScriptTransfer(prefs))
        listOf(
            Triple("kr-1", "Farm AP20", GameServer.Kr to ""),
            Triple("jp-1", "Event lottery", GameServer.Jp.Original to "Events"),
            Triple("jp-2", "Grail run", GameServer.Jp.Original to "Events"),
            Triple("jp-3", "Dailies", GameServer.Jp.Original to ""),
        ).forEach { (id, name, serverAndFolder) ->
            prefs.addBattleConfig(id)
            prefsCore.forBattleConfig(id).apply {
                this.name.set(name)
                this.server.set(BattleConfigCore.Server.Set(serverAndFolder.first))
                this.folder.set(serverAndFolder.second)
            }
        }
    }

    private fun showPicker() {
        composeRule.setContent {
            FGATheme(darkTheme = false) {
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
        composeRule.waitForIdle()
    }

    private fun exportLabel(count: Int) = context.getString(R.string.script_management_export_count, count)

    @Test
    @Config(qualifiers = "ko-w360dp-h800dp-hdpi")
    fun `the tools row is named FGA script management and opens the screen`() {
        var opened = 0
        composeRule.setContent {
            FGATheme(darkTheme = false) {
                AdditionalToolsContent(emptyList(), {}, { opened++ }, {})
            }
        }

        composeRule.onNodeWithText("FGA 스크립트 관리").assertIsDisplayed().performClick()

        assertThat(opened).isEqualTo(1)
    }

    @Test
    fun `the screen has three import rows and two export rows in two sections`() {
        val calls = mutableListOf<String>()
        composeRule.setContent {
            FGATheme(darkTheme = false) {
                ScriptManagementContent(
                    destinationName = "FGA",
                    overwriteImages = false,
                    onImportFiles = { calls += "files" },
                    onImportFolder = { calls += "folder" },
                    onImportImages = { calls += "images" },
                    onOverwrite = {},
                    onExportAll = { calls += "all" },
                    onExportPicked = { calls += "picked" },
                )
            }
        }

        val importHeader = composeRule.onNodeWithText(context.getString(R.string.script_management_section_import))
        val exportHeader = composeRule.onNodeWithText(context.getString(R.string.script_management_section_export))
        val tags = listOf(
            SCRIPT_IMPORT_FILES_TAG,
            SCRIPT_IMPORT_FOLDER_TAG,
            SCRIPT_IMPORT_IMAGES_TAG,
            SCRIPT_EXPORT_ALL_TAG,
            SCRIPT_EXPORT_PICKED_TAG,
        )
        tags.forEach { composeRule.onNodeWithTag(it).assertIsDisplayed().performClick() }

        assertThat(calls).isEqualTo(listOf("files", "folder", "images", "all", "picked"))
        val exportTop = exportHeader.getBoundsInRoot().top
        assertThat(importHeader.getBoundsInRoot().top).isLessThan(exportTop)
        assertThat(composeRule.onNodeWithTag(SCRIPT_IMPORT_IMAGES_TAG).getBoundsInRoot().top).isLessThan(exportTop)
        assertThat(composeRule.onNodeWithTag(SCRIPT_EXPORT_ALL_TAG).getBoundsInRoot().top).isLessThan(
            composeRule.onNodeWithTag(SCRIPT_EXPORT_PICKED_TAG).getBoundsInRoot().top,
        )
        composeRule.onNodeWithText(context.getString(R.string.script_management_import_footer)).assertIsDisplayed()
    }

    @Test
    fun `image import is disabled until the storage folder is set`() {
        composeRule.setContent {
            FGATheme(darkTheme = false) {
                ScriptManagementContent(
                    destinationName = null,
                    overwriteImages = false,
                    onImportFiles = {},
                    onImportFolder = {},
                    onImportImages = {},
                    onOverwrite = {},
                    onExportAll = {},
                    onExportPicked = {},
                )
            }
        }

        composeRule.onNodeWithTag(SCRIPT_IMPORT_IMAGES_TAG).assertIsNotEnabled()
        composeRule.onNodeWithTag(SCRIPT_IMPORT_FILES_TAG).assertIsEnabled()
        composeRule.onNodeWithText(context.getString(R.string.original_import_need_destination)).assertIsDisplayed()
    }

    @Test
    fun `the picker shows server chips and folder headers`() {
        showPicker()

        composeRule.onNodeWithTag("${PICKER_CHIP_TAG_PREFIX}$PICKER_ALL_KEY").assertIsDisplayed()
        composeRule.onNodeWithTag("${PICKER_CHIP_TAG_PREFIX}${GameServer.Kr.serialize()}").assertIsDisplayed()
        composeRule.onNodeWithTag("${PICKER_CHIP_TAG_PREFIX}${GameServer.Jp.Original.serialize()}").assertIsDisplayed()
        composeRule.onNodeWithTag("${PICKER_FOLDER_TAG_PREFIX}events").assertIsDisplayed()
        composeRule.onAllNodesWithTag("${PICKER_FOLDER_TAG_PREFIX}unfiled").assertCountEquals(0)
        composeRule.onNodeWithTag("${PICKER_ROW_TAG_PREFIX}kr-1").assertIsDisplayed()
    }

    @Test
    fun `picker rows of a folder sit inside its box and unfiled rows do not`() {
        showPicker()

        val box = composeRule.onNodeWithTag("${PICKER_FOLDER_TAG_PREFIX}events").getBoundsInRoot()
        listOf("jp-1", "jp-2").forEach {
            val row = composeRule.onNodeWithTag("${PICKER_ROW_TAG_PREFIX}$it").getBoundsInRoot()
            org.junit.Assert.assertTrue(
                "$it $row in $box",
                row.left >= box.left && row.right <= box.right && row.top >= box.top && row.bottom <= box.bottom,
            )
        }
        listOf("kr-1", "jp-3").forEach {
            val row = composeRule.onNodeWithTag("${PICKER_ROW_TAG_PREFIX}$it").getBoundsInRoot()
            org.junit.Assert.assertTrue("$it $row outside $box", row.top >= box.bottom || row.bottom <= box.top)
        }
    }

    @Test
    fun `every picker row is exactly forty eight dp tall`() {
        showPicker()

        listOf("kr-1", "jp-1").forEach {
            val bounds = composeRule.onNodeWithTag("${PICKER_ROW_TAG_PREFIX}$it").getBoundsInRoot()
            org.junit.Assert.assertEquals(it, 48f, (bounds.bottom - bounds.top).value, 0.5f)
        }
    }

    @Test
    fun `a server chip filters the picker rows`() {
        showPicker()

        composeRule.onNodeWithTag("${PICKER_CHIP_TAG_PREFIX}${GameServer.Kr.serialize()}").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("${PICKER_ROW_TAG_PREFIX}kr-1").assertIsDisplayed()
        composeRule.onAllNodesWithTag("${PICKER_ROW_TAG_PREFIX}jp-1").assertCountEquals(0)
        composeRule.onAllNodesWithTag("${PICKER_ROW_TAG_PREFIX}jp-3").assertCountEquals(0)
    }

    @Test
    fun `the export button counts the checked scripts and is disabled at zero`() {
        showPicker()

        composeRule.onNodeWithTag(PICKER_EXPORT_TAG).assertIsNotEnabled()
        composeRule.onNodeWithText(exportLabel(0)).assertIsDisplayed()

        composeRule.onNodeWithTag("${PICKER_ROW_TAG_PREFIX}kr-1").performClick()
        composeRule.onNodeWithTag("${PICKER_ROW_TAG_PREFIX}jp-2").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(PICKER_EXPORT_TAG).assertIsEnabled()
        composeRule.onNodeWithText(exportLabel(2)).assertIsDisplayed()

        composeRule.onNodeWithTag("${PICKER_ROW_TAG_PREFIX}kr-1").performClick()
        composeRule.onNodeWithTag("${PICKER_ROW_TAG_PREFIX}jp-2").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag(PICKER_EXPORT_TAG).assertIsNotEnabled()
    }

    @Test
    fun `select all checks every visible script and a second tap clears them`() {
        showPicker()

        composeRule.onNodeWithTag(PICKER_SELECT_ALL_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(exportLabel(4)).assertIsDisplayed()

        composeRule.onNodeWithTag(PICKER_SELECT_ALL_TAG).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(exportLabel(0)).assertIsDisplayed()
    }

    @Test
    fun `select all under a chip checks only that server`() {
        showPicker()

        composeRule.onNodeWithTag("${PICKER_CHIP_TAG_PREFIX}${GameServer.Jp.Original.serialize()}").performClick()
        composeRule.onNodeWithTag(PICKER_SELECT_ALL_TAG).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText(exportLabel(3)).assertIsDisplayed()
        assertThat(vm.checked.value).isEqualTo(setOf("jp-1", "jp-2", "jp-3"))
    }
}
