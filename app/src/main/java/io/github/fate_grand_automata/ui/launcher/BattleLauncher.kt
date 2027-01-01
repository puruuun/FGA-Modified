package io.github.fate_grand_automata.ui.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.SupportFilterServer
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.RefillResourceEnum
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.fate_grand_automata.ui.Stepper
import io.github.fate_grand_automata.ui.battle_config_list.ConfigEntry
import io.github.fate_grand_automata.ui.battle_config_list.ConfigFolders
import io.github.fate_grand_automata.ui.battle_config_list.FolderItem
import io.github.fate_grand_automata.ui.scrollbar
import io.github.fate_grand_automata.util.stringRes

fun eligibleBattleConfigs(prefs: IPreferences): List<IBattleConfig> = prefs.battleConfigs
    .filter {
        when (it.server) {
            // always show if no server is set
            null -> true

            // ignore betterFgo for En and Jp
            is GameServer.En -> prefs.gameServer is GameServer.En

            is GameServer.Jp -> prefs.gameServer is GameServer.Jp

            GameServer.Cn, GameServer.Kr, GameServer.Tw -> it.server == prefs.gameServer
        }
    }

@Composable
fun battleLauncher(
    prefs: IPreferences,
    modifier: Modifier = Modifier,
    prefsCore: io.github.fate_grand_automata.prefs.core.PrefsCore,
    showLimits: Boolean = true,
    filterServer: SupportFilterServer? = null,
    sidePanel: (@Composable (Modifier, String?) -> Unit)? = null,
): ScriptLauncherResponseBuilder {
    val captureRunningAtOpen = remember { io.github.fate_grand_automata.capture.CaptureTracker.running.value }
    val configs = remember { eligibleBattleConfigs(prefs) }
    val configNames = remember(configs) { configs.map { it.name } }

    val configFolders = remember(configs) { configs.map { prefsCore.forBattleConfig(it.id).folder.get() } }
    val folderEntries = remember(configs) {
        ConfigFolders.group(configs.indices.map { FolderItem(configs[it].id, configNames[it], configFolders[it]) })
    }

    var selectedConfigId by remember {
        mutableStateOf(prefs.selectedBattleConfig.id.takeIf { id -> configs.any { it.id == id } })
    }
    fun follow(id: String?) {
        if (filterServer != null && id != null) prefsCore.applyBattleFilter(filterServer, id)
    }
    LaunchedEffect(filterServer) { follow(selectedConfigId) }
    var expandedFolders by remember {
        mutableStateOf(
            folderEntries.filterIsInstance<ConfigEntry.Folder>()
                .filter { folder -> folder.items.any { it.id == selectedConfigId } }
                .map { it.key }
                .toSet(),
        )
    }
    val visibleRows = remember(folderEntries, expandedFolders) {
        buildList {
            folderEntries.forEach { entry ->
                when (entry) {
                    is ConfigEntry.Folder -> {
                        val expanded = entry.key in expandedFolders
                        add(LauncherRow.FolderHeader(entry, expanded))
                        if (expanded) {
                            entry.items.forEachIndexed { index, item ->
                                add(
                                    LauncherRow.Config(
                                        item = item,
                                        folderKey = entry.key,
                                        isLastInFolder = index == entry.items.lastIndex,
                                    ),
                                )
                            }
                        }
                    }

                    is ConfigEntry.Unfiled -> add(LauncherRow.Config(entry.item))
                }
            }
        }
    }

    val perServerConfigPref by remember {
        mutableStateOf(
            prefs.getPerServerConfigPref(prefs.gameServer),
        )
    }

    var refillResources by remember { mutableStateOf(perServerConfigPref.resources.toSet()) }

    val hideSQInAPResources by remember { mutableStateOf(prefs.hideSQInAPResources) }
    if (hideSQInAPResources) {
        refillResources = refillResources.minus(RefillResourceEnum.SQ)
    }

    // TODO remove
    if (refillResources.size > 1) {
        refillResources = setOf(refillResources.first())
    }

    val availableRefills = RefillResourceEnum.entries
        .filterNot { it == RefillResourceEnum.SQ && hideSQInAPResources }

    var copperApple by remember { mutableIntStateOf(perServerConfigPref.copperApple) }
    var blueApple by remember { mutableIntStateOf(perServerConfigPref.blueApple) }
    var silverApple by remember { mutableIntStateOf(perServerConfigPref.silverApple) }
    var goldApple by remember { mutableIntStateOf(perServerConfigPref.goldApple) }
    var rainbowApple by remember { mutableIntStateOf(perServerConfigPref.rainbowApple) }

    val refillCount by remember {
        mutableStateOf(
            derivedStateOf {
                when {
                    RefillResourceEnum.Copper in refillResources -> copperApple
                    RefillResourceEnum.Bronze in refillResources -> blueApple
                    RefillResourceEnum.Silver in refillResources -> silverApple
                    RefillResourceEnum.Gold in refillResources -> goldApple
                    RefillResourceEnum.SQ in refillResources -> rainbowApple
                    else -> 0
                }
            },
        )
    }

    var shouldLimitRuns by remember { mutableStateOf(perServerConfigPref.shouldLimitRuns) }
    var limitRuns by remember { mutableIntStateOf(perServerConfigPref.limitRuns) }
    var shouldLimitMats by remember { mutableStateOf(perServerConfigPref.shouldLimitMats) }
    var limitMats by remember { mutableIntStateOf(perServerConfigPref.limitMats) }
    var shouldLimitCEs by remember { mutableStateOf(perServerConfigPref.shouldLimitCEs) }
    var limitCEs by remember { mutableIntStateOf(perServerConfigPref.limitCEs) }
    var waitApRegen by remember { mutableStateOf(perServerConfigPref.waitForAPRegen) }
    var useStormPod by remember { mutableStateOf(perServerConfigPref.useStormPod) }
    var useTeapot by remember { mutableStateOf(perServerConfigPref.useTeapot) }
    val ignoreQuestItemUsage = remember { prefs.ignoreQuestItemUsage }
    val questItemsSupported = remember { prefs.gameServer is GameServer.Jp || prefs.gameServer is GameServer.Kr }
    val questItemsEnabled = !ignoreQuestItemUsage && questItemsSupported

    data class BondDraft(val track: Boolean, val stop: Boolean, val ignored: Set<Int>)
    val bondDrafts = remember { androidx.compose.runtime.mutableStateMapOf<String, BondDraft>() }
    val selected = configs.firstOrNull { it.id == selectedConfigId }
    val bondCore = remember(selected?.id) { selected?.let { prefsCore.forBattleConfig(it.id).bond } }
    val bond = selected?.let { config ->
        bondDrafts[config.id] ?: bondCore!!.let {
            BondDraft(it.track.get(), it.stopOnMax.get(), it.ignoredCharacters.get())
        }
    }
    fun changeBond(value: BondDraft) {
        selected?.let { bondDrafts[it.id] = value }
    }

    var resetAllButton by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            perServerConfigPref.shouldLimitRuns = shouldLimitRuns
            perServerConfigPref.limitRuns = limitRuns
            perServerConfigPref.shouldLimitMats = shouldLimitMats
            perServerConfigPref.limitMats = limitMats
            perServerConfigPref.shouldLimitCEs = shouldLimitCEs
            perServerConfigPref.limitCEs = limitCEs
            perServerConfigPref.copperApple = copperApple
            perServerConfigPref.blueApple = blueApple
            perServerConfigPref.silverApple = silverApple
            perServerConfigPref.goldApple = goldApple
            perServerConfigPref.rainbowApple = rainbowApple
            perServerConfigPref.waitForAPRegen = waitApRegen
            perServerConfigPref.useStormPod = useStormPod
            perServerConfigPref.useTeapot = useTeapot
            if (refillResources.isNotEmpty()) {
                perServerConfigPref.selectedApple = refillResources.first()
            }
            perServerConfigPref.updateResources(refillResources)

            configs.firstOrNull { it.id == selectedConfigId }?.let {
                prefs.selectedBattleConfig = it
            }

            prefs.resetCompletedRuns()
        }
    }

    LaunchedEffect(shouldLimitRuns, limitRuns, shouldLimitMats, limitMats, shouldLimitCEs, limitCEs) {
        resetAllButton = shouldLimitRuns || limitRuns > 1 ||
            shouldLimitMats || limitMats > 1 ||
            shouldLimitCEs || limitCEs > 1
    }

    Row(
        modifier = modifier
            .padding(start = 5.dp, end = 5.dp, top = 5.dp),
    ) {
        if (configs.isNotEmpty()) {
            // Scrolling the selected config into view
            val configListState = rememberLazyListState()
            LaunchedEffect(true) {
                val index = visibleRows.indexOfFirst { it is LauncherRow.Config && it.item.id == selectedConfigId }
                if (index != -1) {
                    configListState.scrollToItem(index)
                }
            }

            val folderBoxBgColor = MaterialTheme.colorScheme.surface
            val folderBoxBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.8f)
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .testTag(LAUNCHER_CONFIG_LIST_TAG)
                    .scrollbar(
                        state = configListState,
                        hiddenAlpha = 0.3f,
                        horizontal = false,
                        thickness = LauncherScrollbarThickness,
                        knobColor = MaterialTheme.colorScheme.secondary,
                    ),
                contentPadding = PaddingValues(end = LauncherScrollbarThickness + LauncherScrollbarGap),
                state = configListState,
            ) {
                items(visibleRows, key = { it.key }) { row ->
                    when (row) {
                        is LauncherRow.FolderHeader -> {
                            val heldName = if (!row.expanded) {
                                row.folder.items.firstOrNull { it.id == selectedConfigId }?.name
                            } else {
                                null
                            }
                            LauncherFolderRow(
                                name = row.folder.displayName,
                                expanded = row.expanded,
                                selectedName = heldName,
                                onClick = {
                                    expandedFolders = if (row.expanded) {
                                        expandedFolders - row.folder.key
                                    } else {
                                        expandedFolders + row.folder.key
                                    }
                                },
                                modifier = Modifier
                                    .testTag("$LAUNCHER_FOLDER_BOX_TAG_PREFIX${row.folder.key}")
                                    .folderBoxSegment(
                                        isTop = true,
                                        isBottom = !row.expanded || row.folder.items.isEmpty(),
                                        bgColor = folderBoxBgColor,
                                        borderColor = folderBoxBorderColor,
                                    ),
                            )
                        }

                        is LauncherRow.Config -> BattleConfigItem(
                            name = row.item.name,
                            isSelected = selectedConfigId == row.item.id,
                            onSelected = {
                                if (selectedConfigId != row.item.id) {
                                    selectedConfigId = row.item.id
                                    follow(row.item.id)
                                }
                            },
                            modifier = if (row.folderKey != null) {
                                Modifier
                                    .testTag("$LAUNCHER_FOLDER_BOX_ITEM_TAG_PREFIX${row.folderKey}")
                                    .folderBoxSegment(
                                        isTop = false,
                                        isBottom = row.isLastInFolder,
                                        bgColor = folderBoxBgColor,
                                        borderColor = folderBoxBorderColor,
                                    )
                            } else {
                                Modifier
                            },
                        )
                    }
                }
            }
        } else {
            Text(
                stringResource(R.string.battle_config_list_no_items),
                modifier = Modifier
                    .weight(1f)
                    .padding(16.dp),
            )
        }

        LauncherColumnDivider()

        val mainConfigState = rememberLazyListState()
        LazyColumn(
            modifier = Modifier
                .weight(1.5f)
                .testTag(LAUNCHER_SETTINGS_LIST_TAG)
                .scrollbar(
                    state = mainConfigState,
                    hiddenAlpha = 0.3f,
                    horizontal = false,
                    thickness = LauncherScrollbarThickness,
                    knobColor = MaterialTheme.colorScheme.secondary,
                    // needs to be adjusted when adding new items
                    fixedKnobRatio = 0.55f,
                )
                .padding(start = 5.dp),
            contentPadding = PaddingValues(end = LauncherScrollbarThickness + LauncherScrollbarGap),
            state = mainConfigState,
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.p_refill),
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    BattleStepper(
                        value = refillCount.value,
                        onValueChange = { value ->
                            when {
                                RefillResourceEnum.Copper in refillResources -> copperApple = value
                                RefillResourceEnum.Bronze in refillResources -> blueApple = value
                                RefillResourceEnum.Silver in refillResources -> silverApple = value
                                RefillResourceEnum.Gold in refillResources -> goldApple = value
                                RefillResourceEnum.SQ in refillResources -> rainbowApple = value
                            }
                        },
                        valueRange = 0..999,
                        enabled = refillResources.isNotEmpty(),
                    )
                }
            }

            item {
                LazyRow(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(availableRefills) {
                        it.RefillResource(
                            isSelected = it in refillResources,
                            toggle = {
                                // TODO change back to refillResources.toggle()

                                // if the tapped resource is the only one in the list, disable it. otherwise only select the tapped resource
                                refillResources = if (it in refillResources) emptySet() else setOf(it)
                            },
                        )
                    }
                }
            }

            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clickable { waitApRegen = !waitApRegen },
                ) {
                    Checkbox(
                        checked = waitApRegen,
                        onCheckedChange = { waitApRegen = it },
                        modifier = Modifier
                            .alpha(if (waitApRegen) 1f else 0.7f)
                            .padding(end = 5.dp),
                    )

                    Text(
                        stringResource(R.string.p_wait_ap_regen_text),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
            }

            if (!ignoreQuestItemUsage) {
                item {
                    Text(
                        stringResource(R.string.p_quest_item_usage),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                    Row(modifier = Modifier.fillMaxWidth()) {
                        QuestItemCheckbox(
                            useStormPod,
                            questItemsEnabled,
                            stringResource(R.string.p_use_storm_pod),
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                        ) { useStormPod = it }
                        QuestItemCheckbox(
                            useTeapot,
                            questItemsEnabled,
                            stringResource(R.string.p_use_teapot),
                            modifier = Modifier.weight(1f),
                            maxLines = 2,
                        ) { useTeapot = it }
                    }
                    if (!questItemsSupported) {
                        Text(
                            stringResource(R.string.p_quest_item_usage_servers),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(start = 8.dp, end = 8.dp),
                        )
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                }
            }

            item {
                if (prefs.bondTrackingFeatureEnabled && bond != null) {
                    Text(
                        stringResource(R.string.p_bond),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                    if (!captureRunningAtOpen) {
                        QuestItemCheckbox(bond.track, true, stringResource(R.string.p_bond_track)) {
                            changeBond(bond.copy(track = it))
                        }
                    }
                    QuestItemCheckbox(bond.stop, true, stringResource(R.string.p_bond_stop)) {
                        changeBond(bond.copy(stop = it))
                    }
                    if (bond.stop) {
                        Text(
                            stringResource(R.string.p_bond_ignore_characters),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(start = 8.dp, top = 8.dp),
                        )
                        Row(Modifier.padding(top = 8.dp)) {
                            for (slot in 1..5) {
                                androidx.compose.foundation.layout.Column(
                                    Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .toggleable(
                                            value = slot in bond.ignored,
                                            role = Role.Checkbox,
                                            onValueChange = { checked ->
                                                changeBond(
                                                    bond.copy(
                                                        ignored = if (checked) {
                                                            bond.ignored + slot
                                                        } else {
                                                            bond.ignored -
                                                                slot
                                                        },
                                                    ),
                                                )
                                            },
                                        )
                                        .testTag("$LAUNCHER_BOND_IGNORE_TAG_PREFIX$slot"),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(
                                        stringResource(R.string.p_bond_position, slot),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    Checkbox(
                                        checked = slot in bond.ignored,
                                        onCheckedChange = null,
                                        modifier = Modifier.testTag("$LAUNCHER_BOND_IGNORE_BOX_TAG_PREFIX$slot"),
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                }
            }

            if (showLimits) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.p_limit).uppercase(),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 8.dp),
                        )
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            FilledTonalButton(
                                enabled = resetAllButton,
                                onClick = {
                                    shouldLimitRuns = false
                                    limitRuns = 1
                                    shouldLimitCEs = false
                                    limitCEs = 1
                                    shouldLimitMats = false
                                    limitMats = 1
                                },
                                contentPadding = LauncherCompactButtonPadding,
                                modifier = Modifier
                                    .height(LauncherCompactButtonHeight)
                                    .testTag(LAUNCHER_RESET_ALL_TAG),
                            ) {
                                LauncherCompactButtonLabel(stringResource(R.string.reset_all).uppercase())
                            }
                        }
                    }
                }

                item {
                    LimitItem(
                        shouldLimit = shouldLimitRuns,
                        onShouldLimitChange = { shouldLimitRuns = it },
                        text = stringResource(R.string.p_runs),
                        count = limitRuns,
                        onCountChange = { limitRuns = it },
                    )
                }

                item {
                    LimitItem(
                        shouldLimit = shouldLimitMats,
                        onShouldLimitChange = { shouldLimitMats = it },
                        text = stringResource(R.string.p_mats),
                        count = limitMats,
                        onCountChange = { limitMats = it },
                    )
                }

                item {
                    LimitItem(
                        shouldLimit = shouldLimitCEs,
                        onShouldLimitChange = { shouldLimitCEs = it },
                        text = stringResource(R.string.p_ces),
                        count = limitCEs,
                        onCountChange = { limitCEs = it },
                    )
                }
            }
        }

        if (sidePanel != null) {
            LauncherColumnDivider()
            sidePanel(Modifier.weight(1f), selectedConfigId)
        }
    }

    return ScriptLauncherResponseBuilder(
        canBuild = { selectedConfigId != null },
        build = {
            selected?.let { prefs.selectedBattleConfig = it }
            bond?.let { draft ->
                bondCore!!.track.set(draft.track)
                bondCore.stopOnMax.set(draft.stop)
                bondCore.ignoredCharacters.set(draft.ignored)
            }
            perServerConfigPref.useStormPod = useStormPod
            perServerConfigPref.useTeapot = useTeapot
            ScriptLauncherResponse.Battle
        },
    )
}

@Composable
private fun LauncherColumnDivider() {
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .padding(horizontal = 5.dp)
            .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f))
            .width(1.dp),
    ) { }
}

internal val LauncherCompactButtonHeight = 32.dp
internal val LauncherCompactButtonPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)

@Composable
internal fun LauncherCompactButtonLabel(
    text: String,
    textAlign: TextAlign = TextAlign.Center,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) = Text(
    text = text,
    style = MaterialTheme.typography.labelSmall,
    textAlign = textAlign,
    maxLines = maxLines,
    overflow = overflow,
)

internal const val LAUNCHER_RESET_ALL_TAG = "launcher-reset-all"
internal const val LAUNCHER_BOND_IGNORE_TAG_PREFIX = "launcher-bond-ignore:"
internal const val LAUNCHER_BOND_IGNORE_BOX_TAG_PREFIX = "launcher-bond-ignore-box:"
internal const val LAUNCHER_CONFIG_LIST_TAG = "launcher-config-list"
internal const val LAUNCHER_SETTINGS_LIST_TAG = "launcher-settings-list"
internal const val LAUNCHER_FOLDER_BOX_TAG_PREFIX = "launcher-folder-box:"
internal const val LAUNCHER_FOLDER_BOX_ITEM_TAG_PREFIX = "launcher-folder-box-item:"

private val LauncherScrollbarThickness = 4.dp
private val LauncherScrollbarGap = 4.dp
private val LauncherFolderBoxCornerRadius = 12.dp
private val LauncherFolderBoxBorderWidth = 1.dp
private val LauncherFolderBoxHorizontalPadding = 4.dp
private val LauncherFolderBoxVerticalGap = 2.dp

private sealed class LauncherRow(val key: String) {
    class FolderHeader(val folder: ConfigEntry.Folder, val expanded: Boolean) : LauncherRow("folder:${folder.key}")
    class Config(val item: FolderItem, val folderKey: String? = null, val isLastInFolder: Boolean = false) :
        LauncherRow(item.id)
}

private fun Modifier.folderBoxSegment(isTop: Boolean, isBottom: Boolean, bgColor: Color, borderColor: Color): Modifier =
    this
        .fillMaxWidth()
        .padding(
            top = if (isTop) LauncherFolderBoxVerticalGap else 0.dp,
            bottom = if (isBottom) LauncherFolderBoxVerticalGap else 0.dp,
        )
        .drawBehind {
            val width = size.width
            val height = size.height
            if (width <= 0f || height <= 0f) return@drawBehind

            val strokeWidth = LauncherFolderBoxBorderWidth.toPx()
            val half = strokeWidth / 2f
            val maxRadius = minOf(
                LauncherFolderBoxCornerRadius.toPx(),
                width / 2f,
                if (isTop && isBottom) height / 2f else height,
            )
            val topRadius = if (isTop) CornerRadius(maxRadius, maxRadius) else CornerRadius.Zero
            val bottomRadius = if (isBottom) CornerRadius(maxRadius, maxRadius) else CornerRadius.Zero

            val fillPath = Path().apply {
                addRoundRect(
                    RoundRect(
                        left = 0f,
                        top = 0f,
                        right = width,
                        bottom = height,
                        topLeftCornerRadius = topRadius,
                        topRightCornerRadius = topRadius,
                        bottomRightCornerRadius = bottomRadius,
                        bottomLeftCornerRadius = bottomRadius,
                    ),
                )
            }
            drawPath(fillPath, color = bgColor)

            val left = half
            val right = width - half
            val top = half
            val bottom = height - half
            val innerRadius = (maxRadius - half).coerceAtLeast(0f)

            when {
                isTop && isBottom -> {
                    val borderPath = Path().apply {
                        addRoundRect(
                            RoundRect(
                                left = left,
                                top = top,
                                right = right,
                                bottom = bottom,
                                cornerRadius = CornerRadius(innerRadius, innerRadius),
                            ),
                        )
                    }
                    drawPath(borderPath, color = borderColor, style = Stroke(width = strokeWidth))
                }

                isTop -> {
                    val borderPath = Path().apply {
                        moveTo(left, height)
                        lineTo(left, top + innerRadius)
                        if (innerRadius > 0f) {
                            arcTo(
                                rect = Rect(left, top, left + 2f * innerRadius, top + 2f * innerRadius),
                                startAngleDegrees = 180f,
                                sweepAngleDegrees = 90f,
                                forceMoveTo = false,
                            )
                        } else {
                            lineTo(left, top)
                        }
                        lineTo(right - innerRadius, top)
                        if (innerRadius > 0f) {
                            arcTo(
                                rect = Rect(right - 2f * innerRadius, top, right, top + 2f * innerRadius),
                                startAngleDegrees = 270f,
                                sweepAngleDegrees = 90f,
                                forceMoveTo = false,
                            )
                        } else {
                            lineTo(right, top)
                        }
                        lineTo(right, height)
                    }
                    drawPath(borderPath, color = borderColor, style = Stroke(width = strokeWidth))
                }

                isBottom -> {
                    val borderPath = Path().apply {
                        moveTo(left, 0f)
                        lineTo(left, bottom - innerRadius)
                        if (innerRadius > 0f) {
                            arcTo(
                                rect = Rect(left, bottom - 2f * innerRadius, left + 2f * innerRadius, bottom),
                                startAngleDegrees = 180f,
                                sweepAngleDegrees = -90f,
                                forceMoveTo = false,
                            )
                        } else {
                            lineTo(left, bottom)
                        }
                        lineTo(right - innerRadius, bottom)
                        if (innerRadius > 0f) {
                            arcTo(
                                rect = Rect(right - 2f * innerRadius, bottom - 2f * innerRadius, right, bottom),
                                startAngleDegrees = 90f,
                                sweepAngleDegrees = -90f,
                                forceMoveTo = false,
                            )
                        } else {
                            lineTo(right, bottom)
                        }
                        lineTo(right, 0f)
                    }
                    drawPath(borderPath, color = borderColor, style = Stroke(width = strokeWidth))
                }

                else -> {
                    drawLine(
                        color = borderColor,
                        start = Offset(left, 0f),
                        end = Offset(left, height),
                        strokeWidth = strokeWidth,
                    )
                    drawLine(
                        color = borderColor,
                        start = Offset(right, 0f),
                        end = Offset(right, height),
                        strokeWidth = strokeWidth,
                    )
                }
            }
        }
        .padding(horizontal = LauncherFolderBoxHorizontalPadding)

@Composable
private fun LauncherFolderRow(
    name: String,
    expanded: Boolean,
    selectedName: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .padding(3.dp)
            .clickable(onClick = onClick)
            .padding(8.dp, 3.dp)
            .fillMaxWidth(),
    ) {
        Icon(
            if (expanded) Icons.Default.FolderOpen else Icons.Default.Folder,
            contentDescription = null,
            modifier = Modifier.padding(end = 8.dp).size(18.dp),
            tint = MaterialTheme.colorScheme.secondary,
        )
        Text(
            if (selectedName != null) "$name · $selectedName" else name,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
            color = if (selectedName != null) MaterialTheme.colorScheme.primary else Color.Unspecified,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(
            if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.secondary,
        )
    }
}

@Composable
internal fun QuestItemCheckbox(
    checked: Boolean,
    enabled: Boolean,
    text: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    maxLines: Int = Int.MAX_VALUE,
    checkboxModifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    onChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.clickable(enabled = enabled) { onChange(!checked) },
    ) {
        Checkbox(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onChange,
            modifier = checkboxModifier.padding(end = 5.dp),
        )
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = fontWeight,
            modifier = Modifier.alpha(if (enabled) 1f else 0.5f),
            maxLines = maxLines,
            overflow = if (maxLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BattleStepper(value: Int, onValueChange: (Int) -> Unit, valueRange: IntRange, enabled: Boolean) {
    val outline = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (enabled) 1f else 0.55f)
    Box(
        Modifier.drawBehind {
            val inset = 1.dp.toPx()
            val top = minOf(7.dp.toPx(), size.height * 0.15f)
            drawRoundRect(
                color = outline,
                topLeft = Offset(inset, top),
                size = Size((size.width - 2 * inset).coerceAtLeast(0f), size.height - 2 * top),
                cornerRadius = CornerRadius(size.height / 2),
                style = Stroke(1.dp.toPx()),
            )
        },
    ) {
        Stepper(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            enabled = enabled,
        )
    }
}

@Composable
fun LimitItem(
    shouldLimit: Boolean,
    onShouldLimitChange: (Boolean) -> Unit,
    text: String,
    count: Int,
    onCountChange: (Int) -> Unit,
    valueRange: IntRange = 1..999,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .clickable { onShouldLimitChange(!shouldLimit) },
        ) {
            Checkbox(
                checked = shouldLimit,
                onCheckedChange = onShouldLimitChange,
                modifier = Modifier
                    .alpha(if (shouldLimit) 1f else 0.7f),
            )

            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        BattleStepper(
            value = count,
            onValueChange = onCountChange,
            valueRange = valueRange,
            enabled = shouldLimit,
        )
    }
}

@Composable
fun BattleConfigItem(name: String, isSelected: Boolean, onSelected: () -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(8.dp)
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .padding(3.dp)
            .clip(shape)
            .then(
                if (isSelected) {
                    Modifier.background(colors.secondaryContainer)
                        .border(1.dp, colors.primary.copy(alpha = 0.28f), shape)
                } else {
                    Modifier
                },
            )
            .semantics { selected = isSelected }
            .clickable(onClick = onSelected)
            .padding(11.dp, 3.dp)
            .fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            name,
            modifier = Modifier.weight(1f),
            fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal,
            color = if (isSelected) colors.onSecondaryContainer else colors.onSurface,
        )
        if (isSelected) {
            Icon(Icons.Default.Check, contentDescription = null, tint = colors.primary, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
fun RefillResourceEnum.RefillResource(isSelected: Boolean, toggle: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .padding(vertical = 3.dp)
            .padding(end = 6.dp)
            .border(
                width = 1.dp,
                brush = SolidColor(if (isSelected) MaterialTheme.colorScheme.primary else Color.Transparent),
                shape = CircleShape,
            )
            .clip(CircleShape)
            .clickable(onClick = toggle)
            .padding(5.dp, 3.dp),
    ) {
        Text(
            stringResource(stringRes),
            style = MaterialTheme.typography.labelSmall,
            color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Unspecified,
        )
    }
}
