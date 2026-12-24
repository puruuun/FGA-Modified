package io.github.fate_grand_automata.ui.main

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.widget.Toast
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.Lazy
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.accessibility.TapperService
import io.github.fate_grand_automata.accessibility.hasReconnectPermission
import io.github.fate_grand_automata.accessibility.takeFastReconnect
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.runner.ScriptRunnerService
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.fate_grand_automata.shizuku.ShizukuConnection
import io.github.fate_grand_automata.shizuku.isShizukuReady
import io.github.fate_grand_automata.update.UpdateCoordinator
import io.github.fate_grand_automata.util.StorageProvider
import io.github.fate_grand_automata.util.SupportImageExtractor
import io.github.fate_grand_automata.widget.WidgetLaunchRequests
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject

@HiltViewModel
class MainScreenViewModel @Inject constructor(
    val prefsCore: PrefsCore,
    val prefs: IPreferences,
    val storageProvider: StorageProvider,
    val updates: UpdateCoordinator,
    private val shizuku: Lazy<ShizukuConnection>,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {

    internal val checkConnection get() =
        !prefsCore.useShizuku.get() && (Build.VERSION.SDK_INT >= 35 || hasReconnectPermission(context))

    private var fastRequest: Job? = null

    internal fun tryFastReconnect() {
        if (!checkConnection || hasReconnectPermission(context) || !prefsCore.fastTapperReconnect.get() || fastRequest?.isActive == true ||
            Process.myUserHandle() != UserHandle.getUserHandleForUid(0) || !takeFastReconnect()
        ) return
        fastRequest = viewModelScope.launch(Dispatchers.IO) {
            if (TapperService.serviceStarted.value || !runCatching { isShizukuReady() }.getOrDefault(false)) return@launch
            val connection = shizuku.get()
            try {
                connection.call {
                    !TapperService.serviceStarted.value && checkConnection && prefsCore.fastTapperReconnect.get() &&
                        it.reconnectTapper()
                }
            } catch (e: Exception) {
                Timber.w(e, "Shizuku unavailable, waiting for Android accessibility")
            } finally {
                if (!prefsCore.useShizuku.get()) connection.disconnect()
            }
        }
    }

    val widgetRequests = WidgetLaunchRequests(context)

    init {
        // init the perServerConfigs
        viewModelScope.launch(Dispatchers.IO) {
            GameServers.values.filterNot {
                it.betterFgo
            }.forEach { server ->
                prefs.addPerServerConfigPref(server)
            }
        }
        // Updates can ship new default support images
        viewModelScope.launch(Dispatchers.IO) {
            val extractor = SupportImageExtractor(context, storageProvider)
            if (storageProvider.areSupportImagesOutdated) {
                extractSupportImages(context, extractor)
            }
        }
    }

    private suspend fun extractSupportImages(context: Context, extractor: SupportImageExtractor) {
        try {
            extractor.extract()
            Timber.i("Extracted support images after app update")
        } catch (e: Exception) {
            val msg = context.getString(R.string.support_imgs_extract_failed)
            Timber.e(e, msg)

            withContext(Dispatchers.Main) {
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Activity context is needed since we can't show AlertDialog with Application context.
    fun ensureRootDir(context: Context, pickDirectory: () -> Unit): Boolean {
        val dirRoot = prefsCore.dirRoot.get()

        if (dirRoot.isBlank()) {
            AlertDialog.Builder(context)
                .setTitle(R.string.p_choose_folder_title)
                .setMessage(R.string.p_choose_folder_message)
                .setPositiveButton(R.string.p_choose_folder_action) { _, _ ->
                    pickDirectory()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()

            return false
        }

        val docFile = DocumentFile.fromTreeUri(context, dirRoot.toUri())

        if (docFile?.exists() != true) {
            AlertDialog.Builder(context)
                .setTitle(R.string.p_choose_folder_not_exist_title)
                .setMessage(R.string.p_choose_folder_not_exist_message)
                .setPositiveButton(R.string.p_choose_folder_action) { _, _ ->
                    pickDirectory()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()

            return false
        }

        return true
    }

    fun onStartMediaProjectionResult(context: Context, intent: Intent?) {
        if (intent == null) {
            Timber.i("MediaProjection cancelled by user")
            ScriptRunnerService.stopService(context)
        } else {
            ScriptRunnerService.startService(context)
            ScriptRunnerService.mediaProjectionToken = intent
        }
    }
}
