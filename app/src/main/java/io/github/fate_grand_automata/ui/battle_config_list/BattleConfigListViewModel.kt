package io.github.fate_grand_automata.ui.battle_config_list

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.battlelog.BattleLogRepository
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.fate_grand_automata.util.toggle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

@HiltViewModel
class BattleConfigListViewModel @Inject constructor(
    private val prefsCore: PrefsCore,
    val prefs: IPreferences,
    battleLog: BattleLogRepository,
    private val listState: AutoSkillListState,
) : ViewModel() {
    val battleLogEntries: Flow<List<BattleLogEntry>> = battleLog.entries

    val selectedId: StateFlow<String?> get() = listState.selectedId
    val serverChip: StateFlow<String?> get() = listState.serverChip
    internal val sort: StateFlow<ConfigSort> get() = listState.sort

    fun select(id: String?) = listState.select(id)

    internal fun setServerChip(key: String?) = listState.setServerChip(key)

    internal fun setSort(sort: ConfigSort) = listState.setSort(sort)

    fun touch() {
        _folderRevision.value++
    }

    private val _expandedFolders = MutableStateFlow(emptySet<String>())
    val expandedFolders: StateFlow<Set<String>> = _expandedFolders

    private val _folderRevision = MutableStateFlow(0)
    val folderRevision: StateFlow<Int> = _folderRevision

    fun toggleFolder(key: String) {
        _expandedFolders.value = _expandedFolders.value.toggle(key)
    }

    fun moveSelectedToFolder(folder: String) {
        selectedConfigs.value.forEach {
            prefsCore.forBattleConfig(it).folder.set(folder)
        }
        val key = ConfigFolders.key(folder)
        if (key.isNotEmpty()) {
            _expandedFolders.value = _expandedFolders.value + key
        }
        _folderRevision.value++
        endSelection()
    }

    val battleConfigItems = prefsCore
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

    private val _selectedConfigs = MutableStateFlow(emptySet<String>())
    val selectedConfigs: StateFlow<Set<String>> = _selectedConfigs

    fun toggleSelected(id: String) {
        _selectedConfigs.value = selectedConfigs.value.toggle(id)

        if (selectedConfigs.value.isEmpty()) {
            endSelection()
        }
    }

    private val _selectionMode = MutableStateFlow(false)
    val selectionMode: StateFlow<Boolean> = _selectionMode

    init {
        viewModelScope.launch {
            prefsCore.battleConfigList.asFlow().collect(::retainSelection)
        }
    }

    private fun retainSelection(ids: Set<String>) {
        val remaining = selectedConfigs.value.intersect(ids)
        _selectedConfigs.value = remaining
        if (remaining.isEmpty()) endSelection()
    }

    fun startSelection(id: String) {
        _selectedConfigs.value = setOf(id)
        _selectionMode.value = true
    }

    fun endSelection() {
        _selectionMode.value = false
    }

    fun newConfig(): IBattleConfig = prefs.addBattleConfig(UUID.randomUUID().toString())

    fun deleteSelected() {
        selectedConfigs.value.forEach {
            prefs.removeBattleConfig(it)
        }

        endSelection()
    }
}
