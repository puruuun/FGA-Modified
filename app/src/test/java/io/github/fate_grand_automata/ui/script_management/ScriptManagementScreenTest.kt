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
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isLessThan
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.archive.ArchiveOwner
import io.github.fate_grand_automata.capture.archive.GrowthReport
import io.github.fate_grand_automata.prefs.PreferencesImpl
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.prefs.core.CompletedRunsHolder
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.account.GrowthAccount
import io.github.fate_grand_automata.ui.more.AdditionalToolsContent
import io.github.fate_grand_automata.ui.screenshotRules
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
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
    fun `the tools row is named FGA data management and opens the screen`() {
        var opened = 0
        composeRule.setContent {
            FGATheme(darkTheme = false) {
                AdditionalToolsContent(emptyList(), {}, { opened++ }, {})
            }
        }

        composeRule.onNodeWithText("FGA 데이터 관리").assertIsDisplayed().performClick()

        assertThat(opened).isEqualTo(1)
    }

    @Test
    fun `script actions stay above separate account history actions`() {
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
                    onImportGrowth = { calls += "restore" },
                    onExportGrowth = { calls += "save" },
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
        val header = composeRule.onNodeWithText(context.getString(R.string.growth_data))
        header.performScrollTo().assertIsDisplayed()
        assertThat(composeRule.onNodeWithTag(SCRIPT_EXPORT_PICKED_TAG).getBoundsInRoot().top)
            .isLessThan(header.getBoundsInRoot().top)
        composeRule.onNodeWithTag(GROWTH_IMPORT_TAG).performScrollTo().assertIsDisplayed().performClick()
        composeRule.onNodeWithTag(GROWTH_EXPORT_TAG).performScrollTo().assertIsDisplayed().performClick()
        assertThat(calls).isEqualTo(listOf("files", "folder", "images", "all", "picked", "restore", "save"))
    }

    @Test
    @Config(qualifiers = "ko-w640dp-h360dp-mdpi")
    fun importConfirmationShowsTheSourceAndWaitsForConsent() {
        val owner = checkNotNull(ArchiveOwner.of("KR", "synthetic-01"))
        val proof = GrowthReport(1, owner, "이전 기기", "2025-01-01", "2026-12-31", 730, 65, 19, "a".repeat(64))
        val pending = CompletableDeferred<Boolean>()
        composeRule.setContent {
            FGATheme { GrowthDialog(GrowthPrompt.Confirm(proof, pending)) { pending.complete(false) } }
        }
        composeRule.onNodeWithText("이전 기기 · KR · " + owner.code.takeLast(6), substring = true)
            .performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("일별 기록 730일 · 주회 65건 · 주회 외 19건", substring = true).assertExists()
        assertThat(pending.isCompleted).isEqualTo(false)
        composeRule.onNode(hasClickAction() and hasText("성장 기록 불러오기")).assertIsDisplayed().performClick()
        assertThat(pending.isCompleted).isEqualTo(true)
        assertThat(runBlocking { pending.await() }).isEqualTo(true)
    }

    @Test
    @Config(qualifiers = "ja-w840dp-h360dp-mdpi")
    fun accountsWithTheSameNameCanBeChosenByTheirServerAndCode() {
        val rows = listOf("JP", "KR", "JP").mapIndexed { index, server ->
            GrowthAccount(checkNotNull(ArchiveOwner.of(server, "synthetic-$index")), "マスター", 123, 42)
        }
        val pending = CompletableDeferred<GrowthAccount?>()
        composeRule.setContent {
            FGATheme { GrowthDialog(GrowthPrompt.Choose(rows, pending)) { pending.complete(null) } }
        }
        composeRule.onNodeWithText("暗号化されていない", substring = true).performScrollTo().assertIsDisplayed()
        for (item in rows) {
            composeRule.onNodeWithText("マスター · ${item.server} · ${item.owner.code.takeLast(6)}")
                .performScrollTo().assertIsDisplayed()
        }
        val last = rows.last()
        composeRule.onNodeWithText("マスター · JP · ${last.owner.code.takeLast(6)}").performClick()
        assertThat(pending.isCompleted).isEqualTo(true)
        assertThat(runBlocking { pending.await() }).isEqualTo(last)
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
                    onImportGrowth = {},
                    onExportGrowth = {},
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
