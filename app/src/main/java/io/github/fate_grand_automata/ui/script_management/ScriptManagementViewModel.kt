package io.github.fate_grand_automata.ui.script_management

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.enums.GameServers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ScriptManagementViewModel @Inject constructor(
    private val prefsCore: PrefsCore,
    private val transfer: ScriptTransfer,
) : ViewModel() {
    internal val growth = GrowthController(prefsCore, viewModelScope)

    val configs: Flow<List<BattleConfigCore>> = prefsCore
        .battleConfigList
        .asFlow()
        .map { list ->
            list
                .map { key -> prefsCore.forBattleConfig(key) }
                .sortedWith(
                    compareBy<BattleConfigCore, Int?>((nullsFirst())) {
                        it.server.get().asGameServer()?.let { server ->
                            GameServers.values.indexOf(server)
                        }
                    }.thenBy(String.CASE_INSENSITIVE_ORDER) {
                        it.name.get()
                    },
                )
        }

    private val _checked = MutableStateFlow(emptySet<String>())
    val checked: StateFlow<Set<String>> = _checked

    private val _chip = MutableStateFlow<String?>(null)
    val chip: StateFlow<String?> = _chip

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    fun setChip(key: String?) {
        _chip.value = key
    }

    fun toggleChecked(id: String) {
        _checked.value = _checked.value.let { if (id in it) it - id else it + id }
    }

    fun toggleAll(visibleIds: List<String>) {
        _checked.value = toggleVisible(_checked.value, visibleIds)
    }

    fun openPicker() {
        _checked.value = emptySet()
        _chip.value = null
    }

    fun importFiles(context: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val result = transfer.importAsync(uris, context)
            _messages.emit(
                if (result.failureCount > 0) {
                    context.getString(R.string.battle_config_list_import_failed, result.failureCount)
                } else {
                    context.getString(R.string.script_management_import_done, result.successCount)
                },
            )
        }
    }

    fun exportAll(context: Context, dirUri: Uri?) {
        if (dirUri == null) return
        report(context) { transfer.exportAsync(dirUri, context, transfer.allConfigs()) }
    }

    fun exportChecked(context: Context, dirUri: Uri?) {
        if (dirUri == null) return
        report(context) { exportCheckedAsync(context, dirUri) }
    }

    internal suspend fun exportCheckedAsync(context: Context, dirUri: Uri): ImportExportResult? {
        val ids = _checked.value.toList()
        if (ids.isEmpty()) return null
        return transfer.exportAsync(dirUri, context, transfer.configsById(ids))
    }

    private fun report(context: Context, run: suspend () -> ImportExportResult?) {
        viewModelScope.launch {
            val result = run() ?: return@launch
            _messages.emit(
                if (result.failureCount > 0) {
                    context.getString(R.string.battle_config_list_export_failed, result.failureCount)
                } else {
                    context.getString(R.string.script_management_export_done, result.successCount)
                },
            )
        }
    }
}

internal fun toggleVisible(checked: Set<String>, visibleIds: List<String>): Set<String> = if (visibleIds.isNotEmpty() &&
    checked.containsAll(visibleIds)
) {
    checked - visibleIds.toSet()
} else {
    checked + visibleIds
}
