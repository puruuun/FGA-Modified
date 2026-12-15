package io.github.fate_grand_automata.ui.script_management

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import io.github.fate_grand_automata.prefs.PreferencesImpl
import io.github.fate_grand_automata.prefs.core.CompletedRunsHolder
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class ScriptManagementViewModelTest {
    private lateinit var context: Application
    private lateinit var prefsCore: PrefsCore
    private lateinit var prefs: PreferencesImpl

    private class RecordingTransfer(prefs: PreferencesImpl) : ScriptTransfer(prefs) {
        val exported = mutableListOf<List<String>>()
        override suspend fun exportAsync(dirUri: Uri, context: Context, configs: List<IBattleConfig>) =
            ImportExportResult(0, configs.size).also { exported += configs.map { it.id } }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val shared = context.getSharedPreferences("script_mgmt_vm", Context.MODE_PRIVATE)
        shared.edit().clear().commit()
        prefsCore = PrefsCore(PrefMaker(shared), context)
        prefs = PreferencesImpl(prefsCore, CompletedRunsHolder())
        listOf("a", "b", "c").forEach { prefs.addBattleConfig(it).name = "Config $it" }
    }

    @Test
    fun `picker export sends exactly the checked ids`() = runBlocking {
        val transfer = RecordingTransfer(prefs)
        val vm = ScriptManagementViewModel(prefsCore, transfer)
        vm.toggleChecked("a")
        vm.toggleChecked("c")

        val result = vm.exportCheckedAsync(context, Uri.parse("content://test/dir"))

        assertThat(result?.successCount).isEqualTo(2)
        assertThat(transfer.exported.single()).containsExactly("a", "c")
    }

    @Test
    fun `picker export does nothing when nothing is checked`() = runBlocking {
        val transfer = RecordingTransfer(prefs)
        val vm = ScriptManagementViewModel(prefsCore, transfer)
        vm.toggleChecked("b")
        vm.toggleChecked("b")

        val result = vm.exportCheckedAsync(context, Uri.parse("content://test/dir"))

        assertThat(result).isNull()
        assertThat(transfer.exported).isEmpty()
    }

    @Test
    fun `toggling a checked id unchecks it`() {
        val vm = ScriptManagementViewModel(prefsCore, RecordingTransfer(prefs))
        vm.toggleChecked("a")
        vm.toggleChecked("b")
        vm.toggleChecked("a")

        assertThat(vm.checked.value).isEqualTo(setOf("b"))
    }

    @Test
    fun `select all checks the visible ids and a second toggle clears only them`() {
        val vm = ScriptManagementViewModel(prefsCore, RecordingTransfer(prefs))
        vm.toggleChecked("c")

        vm.toggleAll(listOf("a", "b"))
        assertThat(vm.checked.value).isEqualTo(setOf("a", "b", "c"))

        vm.toggleAll(listOf("a", "b"))
        assertThat(vm.checked.value).isEqualTo(setOf("c"))
    }

    @Test
    fun `select all with nothing visible changes nothing`() {
        assertThat(toggleVisible(setOf("a"), emptyList())).isEqualTo(setOf("a"))
    }

    @Test
    fun `opening the picker clears the checks and the chip`() {
        val vm = ScriptManagementViewModel(prefsCore, RecordingTransfer(prefs))
        vm.toggleChecked("a")
        vm.setChip("kr")

        vm.openPicker()

        assertThat(vm.checked.value).isEmpty()
        assertThat(vm.chip.value).isNull()
    }

    @Test
    fun `checks survive a chip change`() {
        val vm = ScriptManagementViewModel(prefsCore, RecordingTransfer(prefs))
        vm.toggleChecked("a")
        vm.toggleChecked("c")

        vm.setChip("kr")
        vm.setChip(null)

        assertThat(vm.checked.value).isEqualTo(setOf("a", "c"))
    }

    @Test
    fun `a stale id is never exported as a default config`() {
        val transfer = ScriptTransfer(prefs)

        val configs = transfer.configsById(listOf("a", "gone", "c"))

        assertThat(configs.map { it.id }).containsExactly("a", "c")
        assertThat(prefs.battleConfigs.map { it.id }.toSet()).isEqualTo(setOf("a", "b", "c"))
    }
}
