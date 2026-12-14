package io.github.fate_grand_automata.ui.more

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.captureFeaturesAvailable
import io.github.fate_grand_automata.scripts.capture.PlayerName
import io.github.fate_grand_automata.ui.icon
import io.github.fate_grand_automata.ui.prefs.Preference
import io.github.fate_grand_automata.ui.rememberChaldeaAccountExport
import io.github.fate_grand_automata.ui.settings.SettingsViewModel

@Composable
fun AdditionalTools(vm: SettingsViewModel = viewModel(), openScriptManagement: () -> Unit = {}) {
    val context = LocalContext.current
    val accounts by CaptureTracker.accounts.collectAsStateWithLifecycle()
    LaunchedEffect(context) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { CaptureTracker.init(context) }
    }
    val export = rememberChaldeaAccountExport()
    PortraitImportHost(vm.portraitController, vm.storageProvider, onDirectoryPicked = vm::pickedDirectory)
    val captureEnabled by vm.prefsCore.captureTrackerEnabled.asFlow().collectAsStateWithLifecycle(
        initialValue = vm.prefsCore.captureTrackerEnabled.get(),
    )
    AdditionalToolsContent(accounts, vm::openPortraitImport, openScriptManagement, export, captureEnabled)
}

@Composable
internal fun AdditionalToolsContent(
    accounts: List<CaptureAccount>,
    importPortraits: () -> Unit,
    openScriptManagement: () -> Unit,
    exportAccount: (String) -> Unit,
    captureEnabled: Boolean = true,
) {
    var choosingAccount by rememberSaveable { mutableStateOf(false) }
    val canExport = captureFeaturesAvailable(captureEnabled, Build.VERSION.SDK_INT) && accounts.isNotEmpty()
    Column {
        Preference(
            title = stringResource(R.string.portrait_import_title),
            summary = stringResource(R.string.portrait_import_summary),
            icon = icon(Icons.Default.Image),
            onClick = importPortraits,
        )
        Preference(
            title = stringResource(R.string.script_management_title),
            summary = stringResource(R.string.script_management_summary),
            icon = icon(R.drawable.ic_folder_edit),
            onClick = openScriptManagement,
        )
        if (canExport) {
            Preference(
                title = stringResource(R.string.tools_chaldea_export),
                icon = icon(Icons.Default.FileUpload),
                onClick = { if (accounts.size == 1) exportAccount(accounts.single().id) else choosingAccount = true },
            )
        }
    }
    if (choosingAccount && canExport) {
        AlertDialog(
            onDismissRequest = { choosingAccount = false },
            title = { Text(stringResource(R.string.tools_choose_account)) },
            text = {
                LazyColumn {
                    items(accounts, key = { it.id }) { account ->
                        Preference(
                            title = PlayerName.plain(account.displayName),
                            onClick = {
                                choosingAccount = false
                                exportAccount(account.id)
                            },
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { choosingAccount = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}
