package io.github.fate_grand_automata.ui.script_management

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import io.github.fate_grand_automata.prefs.BattleConfigFile
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.OutputStream
import java.util.UUID
import javax.inject.Inject

data class ImportExportResult(val failureCount: Int, val total: Int = failureCount) {
    val successCount get() = total - failureCount
}

open class ScriptTransfer @Inject constructor(private val prefs: IPreferences) {
    fun newConfig(): IBattleConfig = prefs.addBattleConfig(UUID.randomUUID().toString())

    open fun allConfigs(): List<IBattleConfig> = prefs.battleConfigs

    open fun configsById(ids: Collection<String>): List<IBattleConfig> {
        val known = prefs.battleConfigs.map { it.id }.toSet()
        return ids.filter { it in known }.map { prefs.forBattleConfig(it) }
    }

    open suspend fun exportAsync(dirUri: Uri, context: Context, configs: List<IBattleConfig>): ImportExportResult =
        withContext(Dispatchers.IO) {
            val resolver = context.contentResolver
            val dir = DocumentFile.fromTreeUri(context, dirUri)

            exportConfigs(
                configs = configs,
                createFile = { filename -> dir?.createFile("*/*", filename)?.uri },
                openOutputStream = { uri -> resolver.openOutputStream(uri) },
            )
        }

    fun exportConfigs(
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

        return ImportExportResult(failed, configs.size)
    }

    suspend fun importAsync(uris: List<Uri>, context: Context): ImportExportResult {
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

        return ImportExportResult(failed, uris.size)
    }
}
