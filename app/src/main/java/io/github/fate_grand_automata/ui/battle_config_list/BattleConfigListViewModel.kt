package io.github.fate_grand_automata.ui.battle_config_list

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.battlelog.BattleLogRepository
import io.github.fate_grand_automata.prefs.BattleConfigFile
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.fate_grand_automata.util.toggle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.OutputStream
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

    fun setFolder(id: String, folder: String) {
        prefsCore.forBattleConfig(id).folder.set(folder)
        val key = ConfigFolders.key(folder)
        if (key.isNotEmpty()) {
            _expandedFolders.value = _expandedFolders.value + key
        }
        touch()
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
                        // sort by null, NA, JP, CN, TW, KR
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

    fun startSelection(id: String) {
        _selectedConfigs.value = setOf(id)
        _selectionMode.value = true
    }

    fun endSelection() {
        _selectionMode.value = false
    }

    private fun configsToExport() = if (selectionMode.value) {
        selectedConfigs.value.map { prefs.forBattleConfig(it) }
    } else {
        prefs.battleConfigs
    }

    fun newConfig(): IBattleConfig {
        val guid = UUID.randomUUID().toString()

        return prefs.addBattleConfig(guid)
    }

    data class ImportExportResult(val failureCount: Int)

    internal suspend fun exportAsync(dirUri: Uri, context: Context): ImportExportResult = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val dir = DocumentFile.fromTreeUri(context, dirUri)

        exportConfigs(
            configs = configsToExport(),
            createFile = { filename -> dir?.createFile("*/*", filename)?.uri },
            openOutputStream = { uri -> resolver.openOutputStream(uri) },
        )
    }

    internal fun exportConfigs(
        configs: List<IBattleConfig>,
        createFile: (filename: String) -> Uri?,
        openOutputStream: (Uri) -> OutputStream?,
    ): ImportExportResult {
        var failed = 0

        configs.forEach { battleConfig ->
            try {
                val json = BattleConfigFile.encode(battleConfig.export())
                val uri = createFile("${battleConfig.name}.fga")
                val wrote = uri?.let { targetUri ->
                    openOutputStream(targetUri)?.use { outStream ->
                        outStream.writer().use { it.write(json) }
                        true
                    }
                } ?: false
                if (!wrote) {
                    ++failed
                }
            } catch (e: Exception) {
                Timber.e(e, "Failed to export")
                ++failed
            }
        }

        return ImportExportResult(failed)
    }

    fun exportBattleConfigs(context: Context, dirUri: Uri?) {
        if (dirUri != null) {
            viewModelScope.launch {
                val result = exportAsync(dirUri, context)

                if (result.failureCount > 0) {
                    val msg = context.getString(R.string.battle_config_list_export_failed, result.failureCount)
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    internal suspend fun importAsync(uris: List<Uri>, context: Context): ImportExportResult {
        var failed = 0

        withContext(Dispatchers.IO) {
            uris.forEach { uri ->
                try {
                    val json = context.contentResolver.openInputStream(uri)?.use { inStream ->
                        inStream.reader().readText()
                    }

                    if (json != null) {
                        val decoded = BattleConfigFile.decode(json)
                        val created = newConfig()
                        try {
                            created.import(decoded)
                        } catch (e: Exception) {
                            prefs.removeBattleConfig(created.id)
                            throw e
                        }
                    }
                } catch (e: Exception) {
                    ++failed
                    Timber.e(e, "Import Failed")
                }
            }
        }

        return ImportExportResult(failed)
    }

    fun importBattleConfigs(context: Context, uris: List<Uri>) {
        viewModelScope.launch {
            val result = importAsync(uris, context)

            if (result.failureCount > 0) {
                val msg = context.getString(R.string.battle_config_list_import_failed, result.failureCount)
                Toast.makeText(context, msg, Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }

    fun deleteSelected() {
        selectedConfigs.value.forEach {
            prefs.removeBattleConfig(it)
        }

        endSelection()
    }
}
