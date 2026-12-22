package io.github.fate_grand_automata.ui.battle_config_list

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.VerticalDivider
import io.github.fate_grand_automata.ui.battle_config_item.BattleConfigDestination
import io.github.fate_grand_automata.ui.battle_config_item.BattleConfigPane
import io.github.fate_grand_automata.ui.battle_config_item.BattleConfigScreenViewModel
import io.github.fate_grand_automata.ui.dialog.FgaDialog
import io.github.fate_grand_automata.ui.prefs.remember
import io.github.fate_grand_automata.util.simpleStringRes
import io.github.fate_grand_automata.util.stringRes
import io.github.fate_grand_automata.util.toggle
import java.text.DateFormat
import java.util.Date

internal class PaneCallbacks(
    val onCopied: (String) -> Unit,
    val onDeleted: () -> Unit,
    val onNameEdited: () -> Unit,
    val onServerChanged: () -> Unit,
)

@Composable
internal fun BattleConfigListScreen(
    vm: BattleConfigListViewModel = viewModel(),
    navigate: (String) -> Unit,
    navigateEditor: (String, BattleConfigDestination) -> Unit,
    pane: @Composable (id: String, subtitle: String, callbacks: PaneCallbacks) -> Unit = { id, subtitle, callbacks ->
        DefaultPane(id, subtitle, callbacks, navigateEditor)
    },
) {
    val selectionMode by vm.selectionMode.collectAsState()
    val selectedConfigs by vm.selectedConfigs.collectAsState()
    val search = rememberSaveable { mutableStateOf<String?>(null) }

    BackHandler(enabled = search.value != null && !selectionMode) { search.value = null }

    BackHandler(
        enabled = selectionMode,
        onBack = { vm.endSelection() },
    )

    val deleteConfirmDialog = FgaDialog()
    deleteConfirmDialog.build {
        title(stringResource(R.string.battle_config_list_delete_confirm_title))
        message(stringResource(R.string.battle_config_list_delete_confirm_message, selectedConfigs.size))

        buttons(
            onSubmit = { vm.deleteSelected() },
        )
    }

    val configs by vm.battleConfigItems.collectAsState(emptyList())
    val expandedFolders by vm.expandedFolders.collectAsState()
    val folderRevision by vm.folderRevision.collectAsState()
    val selectedId by vm.selectedId.collectAsState()
    val serverChip by vm.serverChip.collectAsState()
    val sort by vm.sort.collectAsState()
    val entries by vm.battleLogEntries.collectAsState(emptyList())

    val usage = remember(configs, entries, folderRevision) {
        configUsage(entries, configs.map { ConfigRef(it.id, it.name.get()) })
    }

    var showMoveDialog by remember { mutableStateOf(false) }
    if (showMoveDialog && selectionMode) {
        val existingFolders = remember(configs, folderRevision) {
            ConfigFolders.group(configs.map { FolderItem(it.id, it.name.get(), it.folder.get()) })
                .filterIsInstance<ConfigEntry.Folder>()
                .map { it.displayName }
        }
        MoveToFolderDialog(
            existingFolders = existingFolders,
            onDismiss = { showMoveDialog = false },
            onApply = {
                showMoveDialog = false
                vm.moveSelectedToFolder(it)
            },
        )
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val twoPane = isTwoPane(maxWidth)
        val createConfig = {
            search.value = null
            val id = vm.newConfig().id
            vm.select(id)
            if (twoPane) vm.setServerChip(null) else navigate(id)
        }

        BattleConfigListContent(
            configs = configs,
            search = search,
            selectionMode = selectionMode,
            selectedConfigs = selectedConfigs,
            expandedFolders = expandedFolders,
            folderRevision = folderRevision,
            twoPane = twoPane,
            usage = usage,
            sort = sort,
            serverChip = serverChip,
            selectedId = selectedId,
            action = {
                when (it) {
                    BattleConfigListAction.MoveToFolder -> showMoveDialog = true

                    is BattleConfigListAction.ToggleFolder -> vm.toggleFolder(it.key)

                    BattleConfigListAction.AddNew -> createConfig()

                    BattleConfigListAction.Delete -> deleteConfirmDialog.show()

                    is BattleConfigListAction.Edit -> {
                        vm.select(it.id)
                        navigate(it.id)
                    }

                    is BattleConfigListAction.Select -> vm.select(it.id)

                    is BattleConfigListAction.SetServerChip -> vm.setServerChip(it.key)

                    is BattleConfigListAction.SetSort -> vm.setSort(it.sort)

                    is BattleConfigListAction.ToggleSelected -> vm.toggleSelected(it.id)

                    is BattleConfigListAction.StartSelection -> vm.startSelection(it.id)

                    is BattleConfigListAction.RetainSelection -> vm.retainSelection(it.ids)
                }
            },
            editor = { id, order ->
                if (id == null) {
                    EmptyEditor(showMessage = search.value.isNullOrBlank(), onNew = createConfig)
                } else {
                    key(id) {
                        pane(
                            id,
                            usageText(usage[id]),
                            PaneCallbacks(
                                onCopied = { copyId ->
                                    search.value = null
                                    vm.select(copyId)
                                },
                                onDeleted = { vm.select(selectionAfterDelete(order, id)) },
                                onNameEdited = { vm.touch() },
                                onServerChanged = { vm.touch() },
                            ),
                        )
                    }
                }
            },
        )
    }
}

internal sealed class BattleConfigListAction {
    object Delete : BattleConfigListAction()
    object AddNew : BattleConfigListAction()
    object MoveToFolder : BattleConfigListAction()
    class ToggleFolder(val key: String) : BattleConfigListAction()
    class ToggleSelected(val id: String) : BattleConfigListAction()
    class StartSelection(val id: String) : BattleConfigListAction()
    class RetainSelection(val ids: Set<String>) : BattleConfigListAction()
    class Edit(val id: String) : BattleConfigListAction()
    class Select(val id: String) : BattleConfigListAction()
    class SetServerChip(val key: String?) : BattleConfigListAction()
    class SetSort(val sort: ConfigSort) : BattleConfigListAction()
}

internal const val CONFIG_GRID_TAG = "battle_config_grid"
internal const val FOLDER_BOX_TAG_PREFIX = "config-folder-box:"
internal const val CONFIG_ROW_TAG_PREFIX = "config-row:"
internal const val CHIP_TAG_PREFIX = "server-chip:"
internal const val CHIP_ALL_KEY = "all"
internal const val SORT_TAG_PREFIX = "sort:"
internal const val LIST_PANE_TAG = "list_pane"
internal const val EDITOR_PANE_TAG = "editor_pane"
internal const val NEW_CONFIG_TAG = "new_config"
internal const val SORT_BUTTON_TAG = "sort_button"
internal const val ACTION_MOVE_TAG = "action_move"
internal const val ACTION_DELETE_TAG = "action_delete"
const val CONFIG_CHECKBOX_TAG_PREFIX = "configCheckbox:"

private val ListPaneWidth = 320.dp
private val RowShape = RoundedCornerShape(10.dp)
private val FolderBoxShape = RoundedCornerShape(14.dp)

@Composable
internal fun BattleConfigListContent(
    configs: List<BattleConfigCore>,
    selectionMode: Boolean,
    selectedConfigs: Set<String>,
    expandedFolders: Set<String>,
    folderRevision: Int,
    action: (BattleConfigListAction) -> Unit,
    twoPane: Boolean? = null,
    usage: Map<String, ConfigUsage> = emptyMap(),
    sort: ConfigSort = ConfigSort.Name,
    serverChip: String? = null,
    selectedId: String? = null,
    search: MutableState<String?> = rememberSaveable { mutableStateOf(null) },
    editor: @Composable (selectedId: String?, order: List<String>) -> Unit = { _, _ -> },
) {
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    BoxWithConstraints {
        val wide = twoPane ?: isTwoPane(maxWidth)

        val chips = remember(configs, folderRevision) {
            serverChips(configs.map { it.server.get().asGameServer() })
        }
        val chip = effectiveServerChip(serverChip, chips)
        val serverConfigs = remember(configs, chip, folderRevision) {
            configs.filter { matchesServerChip(chip, it.server.get().asGameServer()) }
        }
        val query = search.value.orEmpty().trim()
        val filtered = if (query.isEmpty()) {
            serverConfigs
        } else {
            serverConfigs.filter { config ->
                key(config) {
                    val name by config.name.remember()
                    val notes by config.notes.remember()
                    name.contains(query, ignoreCase = true) || notes.contains(query, ignoreCase = true)
                }
            }
        }
        val grouped = remember(filtered, sort, usage, folderRevision) {
            ConfigFolders.group(
                filtered.map { FolderItem(it.id, it.name.get(), it.folder.get()) },
                sortComparator(sort, usage),
            )
        }
        val order = remember(grouped) { displayOrder(grouped) }
        if (selectionMode && search.value != null && configs.isNotEmpty()) {
            val visible = remember(order) { order.toSet() }
            if (!visible.containsAll(selectedConfigs)) {
                SideEffect { action(BattleConfigListAction.RetainSelection(visible)) }
            }
        }
        val effective = if (wide) effectiveSelection(selectedId, order) else null

        CappedWidth {
            Column(modifier = Modifier.fillMaxSize()) {
                if (wide) {
                    Row(modifier = Modifier.weight(1f)) {
                        ListPane(
                            configs = filtered,
                            search = search,
                            grouped = grouped,
                            chips = chips,
                            totalCount = configs.size,
                            chip = chip,
                            sort = sort,
                            wide = true,
                            selectionMode = selectionMode,
                            selectedConfigs = selectedConfigs,
                            selectedId = effective,
                            expandedFolders = expandedFolders,
                            action = action,
                            modifier = Modifier
                                .width(ListPaneWidth)
                                .fillMaxHeight(),
                        )
                        VerticalDivider(modifier = Modifier.fillMaxHeight())
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .testTag(EDITOR_PANE_TAG),
                        ) {
                            editor(effective, order)
                        }
                    }
                } else {
                    ListPane(
                        configs = filtered,
                        search = search,
                        grouped = grouped,
                        chips = chips,
                        totalCount = configs.size,
                        chip = chip,
                        sort = sort,
                        wide = false,
                        selectionMode = selectionMode,
                        selectedConfigs = selectedConfigs,
                        selectedId = null,
                        expandedFolders = expandedFolders,
                        action = action,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (!wide) {
            Box(
                modifier = Modifier
                    .align(if (isLandscape) Alignment.TopEnd else Alignment.BottomEnd)
                    .padding(16.dp),
            ) {
                val enterAnimation = if (isLandscape) {
                    slideInHorizontally(initialOffsetX = { it / 2 })
                } else {
                    slideInVertically(initialOffsetY = { it / 2 })
                }

                val exitAnimation = if (isLandscape) {
                    slideOutHorizontally(targetOffsetX = { it * 2 })
                } else {
                    slideOutVertically(targetOffsetY = { it * 2 })
                }

                AnimatedVisibility(
                    !selectionMode,
                    enter = enterAnimation,
                    exit = exitAnimation,
                ) {
                    FloatingActionButton(
                        onClick = { action(BattleConfigListAction.AddNew) },
                        modifier = Modifier
                            .scale(if (isLandscape) 0.7f else 1f),
                    ) {
                        Icon(
                            Icons.Default.Add,
                            contentDescription = "Create new config",
                            modifier = Modifier
                                .size(40.dp)
                                .padding(7.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ActionIcon(
    icon: ImageVector,
    label: String,
    tag: String,
    tint: Color = LocalContentColor.current,
    onClick: () -> Unit,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(onClick = onClick, modifier = Modifier.testTag(tag)) {
            Icon(icon, contentDescription = label, tint = tint)
        }
    }
}

@Composable
private fun ActionRow(selectionMode: Boolean, action: (BattleConfigListAction) -> Unit) {
    if (!selectionMode) return
    Row(verticalAlignment = Alignment.CenterVertically) {
        ActionIcon(
            Icons.Default.Folder,
            stringResource(R.string.battle_config_folder_move),
            ACTION_MOVE_TAG,
        ) { action(BattleConfigListAction.MoveToFolder) }
        ActionIcon(
            Icons.Default.Delete,
            stringResource(R.string.battle_config_list_delete),
            ACTION_DELETE_TAG,
            tint = MaterialTheme.colorScheme.error,
        ) { action(BattleConfigListAction.Delete) }
    }
}

@Composable
private fun DefaultPane(
    id: String,
    subtitle: String,
    callbacks: PaneCallbacks,
    navigateEditor: (String, BattleConfigDestination) -> Unit,
) {
    val itemVm = hiltViewModel<BattleConfigScreenViewModel, BattleConfigScreenViewModel.Factory>(
        key = "pane:$id",
        creationCallback = { it.create(id) },
    )
    BattleConfigPane(
        vm = itemVm,
        onCopied = callbacks.onCopied,
        onDeleted = callbacks.onDeleted,
        onNameEdited = callbacks.onNameEdited,
        onServerChanged = callbacks.onServerChanged,
        paneSubtitle = subtitle,
        navigate = { navigateEditor(id, it) },
    )
}

@Composable
internal fun usageText(usage: ConfigUsage?): String {
    val last = usage?.lastRun ?: return stringResource(R.string.battle_config_pane_no_record)
    val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(last.endedAt))
    return stringResource(R.string.battle_config_pane_usage, time, usage.windowSessions)
}

@Composable
private fun EmptyEditor(showMessage: Boolean, onNew: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (showMessage) Text(stringResource(R.string.battle_config_list_no_items))
        Button(onClick = onNew, modifier = Modifier.padding(top = 16.dp)) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
            Text(stringResource(R.string.battle_config_list_new))
        }
    }
}

@Composable
private fun ListPane(
    configs: List<BattleConfigCore>,
    grouped: List<ConfigEntry>,
    search: MutableState<String?>,
    chips: List<ServerChipCount>,
    totalCount: Int,
    chip: String?,
    sort: ConfigSort,
    wide: Boolean,
    selectionMode: Boolean,
    selectedConfigs: Set<String>,
    selectedId: String?,
    expandedFolders: Set<String>,
    action: (BattleConfigListAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val byId = remember(configs) { configs.associateBy { it.id } }
    val query = search.value.orEmpty().trim()
    val searching = query.isNotEmpty()
    var collapsed by remember(query, chip) { mutableStateOf(emptySet<String>()) }
    val listState = rememberLazyListState()
    val resultsState = rememberLazyListState()
    LaunchedEffect(query, chip) {
        if (searching) resultsState.scrollToItem(0)
    }

    Column(modifier = modifier.testTag(LIST_PANE_TAG)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp, top = 8.dp),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
            ) {
                if (chips.isNotEmpty()) {
                    ServerChip(
                        label = stringResource(R.string.battle_config_list_chip_all, totalCount),
                        selected = chip == null,
                        tag = "$CHIP_TAG_PREFIX$CHIP_ALL_KEY",
                        enabled = !selectionMode || search.value == null,
                        onClick = { action(BattleConfigListAction.SetServerChip(null)) },
                    )
                    chips.forEach { entry ->
                        val key = entry.server.serialize()
                        ServerChip(
                            label = stringResource(entry.server.stringRes) + " " + entry.count,
                            selected = chip == key,
                            tag = "$CHIP_TAG_PREFIX$key",
                            enabled = !selectionMode || search.value == null,
                            onClick = { action(BattleConfigListAction.SetServerChip(key)) },
                        )
                    }
                }
            }
            ActionRow(selectionMode, action)
        }

        val text = search.value
        if (text == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SortButton(sort, action)
                if (!selectionMode) {
                    ActionIcon(Icons.Default.Search, stringResource(R.string.portrait_import_search), "config_search") {
                        search.value = ""
                    }
                }
            }
        } else {
            val buttonAtTop = !wide && LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
            ConfigSearchField(
                text,
                enabled = !selectionMode,
                onChange = { search.value = it },
                modifier = Modifier.padding(end = if (buttonAtTop) 64.dp else 0.dp),
            )
        }

        LazyColumn(
            state = if (searching) resultsState else listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag(CONFIG_GRID_TAG),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (configs.isEmpty()) {
                item {
                    val message = if (searching) {
                        R.string.portrait_import_no_results
                    } else {
                        R.string.battle_config_list_no_items
                    }
                    Text(
                        stringResource(message),
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }
            }

            grouped.forEach { entry ->
                when (entry) {
                    is ConfigEntry.Folder -> item(key = "folder:${entry.key}") {
                        val expanded = if (searching) entry.key !in collapsed else entry.key in expandedFolders
                        val selectedCount = if (selectionMode && !expanded) {
                            entry.items.count { it.id in selectedConfigs }
                        } else {
                            0
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 2.dp)
                                .testTag("$FOLDER_BOX_TAG_PREFIX${entry.key}")
                                .clip(FolderBoxShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FolderHeader(
                                name = entry.displayName,
                                count = entry.items.size,
                                expanded = expanded,
                                selectedCount = selectedCount,
                                onClick = {
                                    if (searching) {
                                        collapsed = collapsed.toggle(entry.key)
                                    } else {
                                        action(BattleConfigListAction.ToggleFolder(entry.key))
                                    }
                                },
                            )
                            if (expanded) {
                                entry.items.mapNotNull { byId[it.id] }.forEach { core ->
                                    ConfigRow(
                                        core,
                                        wide,
                                        selectionMode,
                                        selectedConfigs,
                                        selectedId,
                                        action,
                                        inFolder = true,
                                    )
                                }
                            }
                        }
                    }

                    is ConfigEntry.Unfiled -> item(key = entry.item.id) {
                        byId[entry.item.id]?.let {
                            ConfigRow(it, wide, selectionMode, selectedConfigs, selectedId, action)
                        }
                    }
                }
            }
        }

        if (wide) {
            Button(
                onClick = { action(BattleConfigListAction.AddNew) },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
                    .testTag(NEW_CONFIG_TAG),
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                Text(stringResource(R.string.battle_config_list_new))
            }
        }
    }
}

internal const val CONFIG_NOTES_TAG_PREFIX = "config-notes:"

@Composable
private fun ConfigRow(
    core: BattleConfigCore,
    wide: Boolean,
    selectionMode: Boolean,
    selectedConfigs: Set<String>,
    selectedId: String?,
    action: (BattleConfigListAction) -> Unit,
    inFolder: Boolean = false,
) {
    val name by core.name.remember()
    val notes by core.notes.remember()
    val server = core.server.get().asGameServer()
    val checked = selectionMode && core.id in selectedConfigs
    val highlighted = checked || (!selectionMode && wide && core.id == selectedId)

    val onClick = {
        when {
            selectionMode -> action(BattleConfigListAction.ToggleSelected(core.id))
            wide -> action(BattleConfigListAction.Select(core.id))
            else -> action(BattleConfigListAction.Edit(core.id))
        }
    }
    val onLongClick = {
        if (!selectionMode) {
            action(BattleConfigListAction.StartSelection(core.id))
        }
    }
    val longClickState = rememberUpdatedState(onLongClick)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("$CONFIG_ROW_TAG_PREFIX${core.id}")
            .heightIn(min = 48.dp)
            .clip(RowShape)
            .background(
                when {
                    highlighted -> MaterialTheme.colorScheme.primaryContainer
                    inFolder -> MaterialTheme.colorScheme.surfaceContainerLowest
                    else -> MaterialTheme.colorScheme.surfaceContainer
                },
            )
            .then(
                if (highlighted) {
                    Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, RowShape)
                } else {
                    Modifier
                },
            )
            .combinedClickable(
                onClick = { onClick() },
                onLongClick = { longClickState.value.invoke() },
            )
            .padding(horizontal = 12.dp),
    ) {
        if (selectionMode) {
            Checkbox(
                checked = checked,
                onCheckedChange = { onClick() },
                modifier = Modifier
                    .padding(end = 4.dp)
                    .semantics { contentDescription = name }
                    .testTag("$CONFIG_CHECKBOX_TAG_PREFIX$name"),
            )
        }

        Column(modifier = Modifier.weight(1f).padding(vertical = if (notes.isBlank()) 0.dp else 6.dp)) {
            Text(
                name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (highlighted) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            if (notes.isNotBlank()) {
                Text(
                    notes.lineSequence().first { it.isNotBlank() }.trim(),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (highlighted) {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.testTag("$CONFIG_NOTES_TAG_PREFIX${core.id}"),
                )
            }
        }

        if (server != null) {
            ServerBadge(server)
        }
    }
}

@Composable
internal fun ServerBadge(server: GameServer) {
    Text(
        stringResource(server.simpleStringRes),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .padding(start = 8.dp)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

@Composable
internal fun ServerChip(label: String, selected: Boolean, tag: String, enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .height(28.dp)
            .clip(shape)
            .then(
                if (selected) {
                    Modifier.background(MaterialTheme.colorScheme.primary)
                } else {
                    Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                },
            )
            .selectable(selected = selected, enabled = enabled, onClick = onClick, role = Role.RadioButton)
            .padding(horizontal = 10.dp)
            .testTag(tag),
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
        )
    }
}

@Composable
private fun ConfigSearchField(text: String, enabled: Boolean, onChange: (String?) -> Unit, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    OutlinedTextField(
        value = text,
        onValueChange = onChange,
        enabled = enabled,
        singleLine = true,
        placeholder = { Text(stringResource(R.string.battle_config_list_search_hint)) },
        trailingIcon = {
            IconButton(enabled = enabled, onClick = { onChange(null) }) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.portrait_import_close))
            }
        },
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).focusRequester(focus),
    )
    LaunchedEffect(focus) {
        if (enabled) focus.requestFocus()
    }
}

@Composable
private fun SortButton(sort: ConfigSort, action: (BattleConfigListAction) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val options = listOf(
        ConfigSort.Name to R.string.battle_config_list_sort_name,
        ConfigSort.Recent to R.string.battle_config_list_sort_recent,
        ConfigSort.Frequent to R.string.battle_config_list_sort_frequent,
    )
    val current = options.first { it.first == sort }.second

    Box(modifier = Modifier.padding(start = 12.dp, top = 4.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable { expanded = true }
                .padding(horizontal = 4.dp, vertical = 6.dp)
                .testTag(SORT_BUTTON_TAG),
        ) {
            Icon(
                Icons.AutoMirrored.Filled.Sort,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Text(
                stringResource(current),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Icon(
                Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }

        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (option, label) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    trailingIcon = if (option == sort) {
                        { Icon(Icons.Default.Check, contentDescription = null) }
                    } else {
                        null
                    },
                    onClick = {
                        expanded = false
                        action(BattleConfigListAction.SetSort(option))
                    },
                    modifier = Modifier.testTag("$SORT_TAG_PREFIX${option.key}"),
                )
            }
        }
    }
}
