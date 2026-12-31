package io.github.fate_grand_automata.ui.script_management

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.FGASwitchColors
import io.github.fate_grand_automata.ui.Heading
import io.github.fate_grand_automata.ui.battle_config_list.ConfigEntry
import io.github.fate_grand_automata.ui.battle_config_list.ConfigFolders
import io.github.fate_grand_automata.ui.battle_config_list.FolderHeader
import io.github.fate_grand_automata.ui.battle_config_list.FolderItem
import io.github.fate_grand_automata.ui.battle_config_list.ServerBadge
import io.github.fate_grand_automata.ui.battle_config_list.ServerChip
import io.github.fate_grand_automata.ui.battle_config_list.effectiveServerChip
import io.github.fate_grand_automata.ui.battle_config_list.matchesServerChip
import io.github.fate_grand_automata.ui.battle_config_list.serverChips
import io.github.fate_grand_automata.ui.icon
import io.github.fate_grand_automata.ui.prefs.Preference
import io.github.fate_grand_automata.ui.prefs.PreferenceGroupHeader
import io.github.fate_grand_automata.ui.prefs.preferenceSummaryStyle
import io.github.fate_grand_automata.ui.settings.OriginalImportState
import io.github.fate_grand_automata.ui.settings.SettingsViewModel
import io.github.fate_grand_automata.util.OpenDocTreePersistable
import io.github.fate_grand_automata.util.migration.ImportCounts
import io.github.fate_grand_automata.util.migration.ImportPart
import io.github.fate_grand_automata.util.migration.ImportProblem
import io.github.fate_grand_automata.util.migration.ImportSelection
import io.github.fate_grand_automata.util.stringRes

internal const val GROWTH_IMPORT_TAG = "growth:import"
internal const val GROWTH_EXPORT_TAG = "growth:export"
internal const val SCRIPT_IMPORT_FILES_TAG = "script-mgmt:import-files"
internal const val SCRIPT_IMPORT_FOLDER_TAG = "script-mgmt:import-folder"
internal const val SCRIPT_IMPORT_IMAGES_TAG = "script-mgmt:import-images"
internal const val SCRIPT_OVERWRITE_TAG = "script-mgmt:overwrite"
internal const val SCRIPT_EXPORT_ALL_TAG = "script-mgmt:export-all"
internal const val SCRIPT_EXPORT_PICKED_TAG = "script-mgmt:export-picked"
internal const val PICKER_CHIP_TAG_PREFIX = "script-picker:chip:"
internal const val PICKER_ALL_KEY = "all"
internal const val PICKER_FOLDER_TAG_PREFIX = "script-picker:folder:"
internal const val PICKER_ROW_TAG_PREFIX = "script-picker:row:"
internal const val PICKER_SELECT_ALL_TAG = "script-picker:select-all"
internal const val PICKER_EXPORT_TAG = "script-picker:export"
internal const val PICKER_BACK_TAG = "script-picker:back"
internal const val ORIGINAL_IMPORT_DIALOG_TAG = "script-mgmt:original-dialog"

@Composable
fun ScriptManagementScreen(vm: ScriptManagementViewModel, settings: SettingsViewModel) {
    val context = LocalContext.current
    val configs by vm.configs.collectAsState(emptyList())
    val checked by vm.checked.collectAsState()
    val chip by vm.chip.collectAsState()
    val original by settings.originalImport.collectAsState()
    var picking by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(vm) {
        vm.messages.collect { snackbar.showSnackbar(it) }
    }

    val importFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        vm.importFiles(context, it)
    }
    val importFolder = rememberLauncherForActivityResult(OpenDocTreePersistable()) {
        if (it != null) runOriginalImport(settings, ImportSelection.Scripts, it)
    }
    val importImages = rememberLauncherForActivityResult(OpenDocTreePersistable()) {
        if (it != null) runOriginalImport(settings, ImportSelection.Images, it)
    }
    val exportAll = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        vm.exportAll(context, it)
    }
    val exportPicked = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        vm.exportChecked(context, it)
    }

    GrowthDialogs(vm.growth)
    BackHandler(enabled = picking) { picking = false }

    val showResult = original.busy || original.report != null || original.error
    if (showResult) {
        OriginalImportResultDialog(
            state = original,
            onDismiss = { resetOriginalImport(settings, original.overwriteImages) },
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (picking) {
            ScriptPickerContent(
                configs = configs,
                checked = checked,
                chip = chip,
                onChip = vm::setChip,
                onToggle = vm::toggleChecked,
                onToggleAll = vm::toggleAll,
                onExport = { exportPicked.launch(Uri.EMPTY) },
                onBack = { picking = false },
            )
        } else {
            ScriptManagementContent(
                destinationName = settings.storageProvider.rootDirName,
                overwriteImages = original.overwriteImages,
                busy = original.busy || vm.growth.prompt != null,
                onImportGrowth = { vm.growth.start(context, export = false) },
                onExportGrowth = { vm.growth.start(context, export = true) },
                onImportFiles = { importFiles.launch(arrayOf("application/json", "application/octet-stream")) },
                onImportFolder = { importFolder.launch(Uri.EMPTY) },
                onImportImages = { importImages.launch(Uri.EMPTY) },
                onOverwrite = settings::overwriteImportedImages,
                onExportAll = { exportAll.launch(Uri.EMPTY) },
                onExportPicked = {
                    vm.openPicker()
                    picking = true
                },
            )
        }
        SnackbarHost(snackbar, modifier = Modifier.align(Alignment.BottomCenter))
    }
}

private fun runOriginalImport(settings: SettingsViewModel, selection: ImportSelection, uri: Uri) {
    val overwrite = settings.originalImport.value.overwriteImages
    resetOriginalImport(settings, overwrite)
    settings.selectImportMode(selection)
    settings.selectImportFolder(selection.scripts, uri)
    settings.importOriginalData()
}

private fun resetOriginalImport(settings: SettingsViewModel, overwrite: Boolean) {
    settings.clearOriginalImport()
    settings.overwriteImportedImages(overwrite)
}

@Composable
internal fun ScriptManagementContent(
    destinationName: String?,
    overwriteImages: Boolean,
    busy: Boolean = false,
    onImportFiles: () -> Unit,
    onImportFolder: () -> Unit,
    onImportImages: () -> Unit,
    onOverwrite: (Boolean) -> Unit,
    onExportAll: () -> Unit,
    onExportPicked: () -> Unit,
    onImportGrowth: () -> Unit,
    onExportGrowth: () -> Unit,
) {
    CappedWidth {
        Column(modifier = Modifier.fillMaxSize()) {
            Heading(stringResource(R.string.script_management_title))
            Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                PreferenceGroupHeader(stringResource(R.string.script_management_section_import))
                Preference(
                    title = stringResource(R.string.script_management_import_files),
                    summary = stringResource(R.string.script_management_import_files_summary),
                    icon = icon(Icons.Default.FileDownload),
                    enabled = !busy,
                    onClick = onImportFiles,
                    modifier = Modifier.testTag(SCRIPT_IMPORT_FILES_TAG),
                )
                Preference(
                    title = stringResource(R.string.script_management_import_folder),
                    summary = stringResource(R.string.script_management_import_folder_summary),
                    icon = icon(Icons.Default.Folder),
                    enabled = !busy,
                    onClick = onImportFolder,
                    modifier = Modifier.testTag(SCRIPT_IMPORT_FOLDER_TAG),
                )
                Preference(
                    title = stringResource(R.string.script_management_import_images),
                    summary = stringResource(R.string.script_management_import_images_summary),
                    icon = icon(Icons.Default.Image),
                    enabled = !busy && destinationName != null,
                    onClick = onImportImages,
                    modifier = Modifier.testTag(SCRIPT_IMPORT_IMAGES_TAG),
                )
                Preference(
                    title = stringResource(R.string.original_import_overwrite),
                    summary = if (destinationName == null) {
                        stringResource(R.string.original_import_need_destination)
                    } else {
                        stringResource(R.string.original_import_destination, destinationName)
                    },
                    enabled = !busy,
                    onClick = { onOverwrite(!overwriteImages) },
                    modifier = Modifier.testTag(SCRIPT_OVERWRITE_TAG),
                    trailing = {
                        Switch(
                            checked = overwriteImages,
                            onCheckedChange = onOverwrite,
                            enabled = !busy,
                            colors = FGASwitchColors(),
                        )
                    },
                )
                Text(
                    stringResource(R.string.script_management_import_footer),
                    style = preferenceSummaryStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )

                PreferenceGroupHeader(stringResource(R.string.script_management_section_export))
                Preference(
                    title = stringResource(R.string.battle_config_list_export_all),
                    summary = stringResource(R.string.script_management_export_all_summary),
                    icon = icon(Icons.Default.FileUpload),
                    onClick = onExportAll,
                    modifier = Modifier.testTag(SCRIPT_EXPORT_ALL_TAG),
                )
                Preference(
                    title = stringResource(R.string.script_management_export_picked),
                    summary = stringResource(R.string.script_management_export_picked_summary),
                    icon = icon(Icons.Default.Checklist),
                    onClick = onExportPicked,
                    modifier = Modifier.testTag(SCRIPT_EXPORT_PICKED_TAG),
                )

                PreferenceGroupHeader(stringResource(R.string.growth_data))
                Preference(
                    title = stringResource(R.string.growth_import),
                    summary = stringResource(R.string.growth_import_help),
                    icon = icon(Icons.Default.FileDownload),
                    enabled = !busy,
                    onClick = onImportGrowth,
                    modifier = Modifier.testTag(GROWTH_IMPORT_TAG),
                )
                Preference(
                    title = stringResource(R.string.growth_export),
                    summary = stringResource(R.string.growth_export_help),
                    icon = icon(Icons.Default.FileUpload),
                    enabled = !busy,
                    onClick = onExportGrowth,
                    modifier = Modifier.testTag(GROWTH_EXPORT_TAG),
                )
            }
        }
    }
}

@Composable
internal fun ScriptPickerContent(
    configs: List<BattleConfigCore>,
    checked: Set<String>,
    chip: String?,
    onChip: (String?) -> Unit,
    onToggle: (String) -> Unit,
    onToggleAll: (List<String>) -> Unit,
    onExport: () -> Unit,
    onBack: () -> Unit,
) {
    val chips = remember(configs) { serverChips(configs.map { it.server.get().asGameServer() }) }
    val activeChip = effectiveServerChip(chip, chips)
    val visible = remember(configs, activeChip) {
        configs.filter { matchesServerChip(activeChip, it.server.get().asGameServer()) }
    }
    val byId = remember(visible) { visible.associateBy { it.id } }
    val grouped = remember(visible) {
        ConfigFolders.group(visible.map { FolderItem(it.id, it.name.get(), it.folder.get()) })
    }
    val visibleIds = remember(grouped) {
        grouped.flatMap {
            when (it) {
                is ConfigEntry.Folder -> it.items.map { item -> item.id }
                is ConfigEntry.Unfiled -> listOf(it.item.id)
            }
        }
    }
    val allChecked = visibleIds.isNotEmpty() && checked.containsAll(visibleIds)

    CappedWidth {
        Column(modifier = Modifier.fillMaxSize()) {
            Heading(
                stringResource(R.string.script_management_export_picked),
                leading = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag(PICKER_BACK_TAG)) {
                        Icon(
                            Icons.AutoMirrored.Default.ArrowBack,
                            contentDescription = stringResource(R.string.navigate_back),
                        )
                    }
                },
            )
            if (chips.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                ) {
                    ServerChip(
                        label = stringResource(R.string.battle_config_list_chip_all, configs.size),
                        selected = activeChip == null,
                        tag = "$PICKER_CHIP_TAG_PREFIX$PICKER_ALL_KEY",
                        onClick = { onChip(null) },
                    )
                    chips.forEach { entry ->
                        val key = entry.server.serialize()
                        ServerChip(
                            label = stringResource(entry.server.stringRes) + " " + entry.count,
                            selected = activeChip == key,
                            tag = "$PICKER_CHIP_TAG_PREFIX$key",
                            onClick = { onChip(key) },
                        )
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = allChecked,
                        enabled = visibleIds.isNotEmpty(),
                        role = Role.Checkbox,
                        onValueChange = { onToggleAll(visibleIds) },
                    )
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .testTag(PICKER_SELECT_ALL_TAG),
            ) {
                Checkbox(checked = allChecked, onCheckedChange = null, enabled = visibleIds.isNotEmpty())
                Text(
                    stringResource(R.string.script_management_select_all),
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (visible.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.battle_config_list_no_items),
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                grouped.forEach { entry ->
                    when (entry) {
                        is ConfigEntry.Folder -> {
                            item(key = "folder:${entry.key}") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 2.dp)
                                        .testTag("$PICKER_FOLDER_TAG_PREFIX${entry.key}")
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                        .padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    FolderHeader(entry.displayName, entry.items.size, true, 0, null)
                                    entry.items.forEach { item ->
                                        byId[item.id]?.let {
                                            PickerRow(it, it.id in checked, onToggle, inFolder = true)
                                        }
                                    }
                                }
                            }
                        }

                        is ConfigEntry.Unfiled -> {
                            item(key = entry.item.id) {
                                byId[entry.item.id]?.let { PickerRow(it, it.id in checked, onToggle) }
                            }
                        }
                    }
                }
            }
            Button(
                onClick = onExport,
                enabled = checked.isNotEmpty(),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .testTag(PICKER_EXPORT_TAG),
            ) {
                Text(stringResource(R.string.script_management_export_count, checked.size))
            }
        }
    }
}

@Composable
private fun PickerRow(
    core: BattleConfigCore,
    isChecked: Boolean,
    onToggle: (String) -> Unit,
    inFolder: Boolean = false,
) {
    val shape = RoundedCornerShape(10.dp)
    val name = core.name.get()
    val server = core.server.get().asGameServer()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("$PICKER_ROW_TAG_PREFIX${core.id}")
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(
                when {
                    isChecked -> MaterialTheme.colorScheme.primaryContainer
                    inFolder -> MaterialTheme.colorScheme.surfaceContainerLowest
                    else -> MaterialTheme.colorScheme.surfaceContainer
                },
            )
            .then(if (isChecked) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, shape) else Modifier)
            .toggleable(value = isChecked, role = Role.Checkbox, onValueChange = { onToggle(core.id) })
            .padding(horizontal = 12.dp),
    ) {
        Checkbox(checked = isChecked, onCheckedChange = null)
        Text(
            name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 12.dp),
        )
        if (server != null) ServerBadge(server)
    }
}

@Composable
internal fun OriginalImportResultDialog(state: OriginalImportState, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = !state.busy, dismissOnClickOutside = !state.busy),
        modifier = Modifier.testTag(ORIGINAL_IMPORT_DIALOG_TAG),
        title = {
            Text(
                stringResource(
                    if (state.selection.scripts) {
                        R.string.script_management_import_folder
                    } else {
                        R.string.script_management_import_images
                    },
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val report = state.report
                if (report != null) {
                    if (state.selection.scripts) ImportCountSummary(ImportPart.Scripts, report.scripts)
                    if (state.selection.images) ImportCountSummary(ImportPart.Images, report.images)
                    Text(stringResource(R.string.original_import_skipped), style = MaterialTheme.typography.bodySmall)
                    report.issues.forEach { issue ->
                        val reason = stringResource(
                            when (issue.problem) {
                                ImportProblem.Folder -> R.string.original_import_error_folder
                                ImportProblem.NoFiles -> R.string.original_import_error_empty
                                ImportProblem.InvalidScript -> R.string.original_import_error_script
                                ImportProblem.UnsupportedCommand -> R.string.original_import_error_command
                                ImportProblem.ReadWrite -> R.string.original_import_error_file
                                ImportProblem.OverlappingFolders -> R.string.original_import_error_overlap
                            },
                        )
                        Text(
                            "${stringResource(issue.part.label)}${issue.path.takeIf {
                                it.isNotEmpty()
                            }?.let { ": $it" } ?: ""}\n$reason",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (report.issueCount > report.issues.size) {
                        Text(
                            stringResource(
                                R.string.original_import_more_errors,
                                report.issueCount - report.issues.size,
                            ),
                        )
                    }
                }
                if (state.busy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    val progress = state.progress
                    Text(
                        if (progress == null) {
                            stringResource(R.string.original_import_loading)
                        } else {
                            stringResource(
                                R.string.original_import_progress,
                                stringResource(progress.part.label),
                                progress.completed,
                                progress.total,
                            )
                        },
                    )
                }
                if (state.error) {
                    Text(
                        stringResource(R.string.original_import_error_file),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            if (!state.busy) {
                TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) }
            }
        },
    )
}

@Composable
private fun ImportCountSummary(part: ImportPart, counts: ImportCounts) {
    Column {
        Text(stringResource(part.label), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.original_import_counts, counts.imported, counts.skipped, counts.failed))
    }
}

private val ImportPart.label
    get() = when (this) {
        ImportPart.Scripts -> R.string.original_import_scripts
        ImportPart.Images -> R.string.original_import_images
    }
