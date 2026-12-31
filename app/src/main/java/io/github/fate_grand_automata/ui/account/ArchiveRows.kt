package io.github.fate_grand_automata.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.KeyboardDoubleArrowUp
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.InventoryGroup
import io.github.fate_grand_automata.ui.log.ResourceIcon
import io.github.fate_grand_automata.ui.log.resourceName

private val accountKeys = listOf("level", "fp", "exp", "ap", "recovery", "owned", "star5", "np")
private val walletKeys = RESOURCE_ORDER + FRUIT_ORDER.map { it.toString() } + listOf("apples", "free", "paid")

internal data class ArchiveItem(val key: String, val label: String, val group: InventoryGroup)

private fun iconId(key: String): Long? = when {
    key.startsWith("c") -> key.drop(1).toLongOrNull()?.let { it * 100 + 1 }
    key.startsWith("i") -> key.drop(1).toLongOrNull()
    key == "apples" -> 100L
    key == "free" || key == "paid" -> 2L
    else -> key.toLongOrNull()
}

internal fun isBondMetric(key: String) = key == "bond" || key == "rankSum" || key.startsWith("b:") ||
    (key.startsWith("s") && key.drop(1).toLongOrNull() != null)

internal class ArchivePicks(val keys: List<String>, val comparing: Boolean, val select: (String, Boolean) -> Unit)

@Composable private fun Modifier.metric(key: String, picks: ArchivePicks): Modifier {
    val active = key in picks.keys
    val canSelect = active || picks.keys.size < 3
    val focus = LocalFocusManager.current
    fun select(start: Boolean) {
        focus.clearFocus()
        picks.select(key, start)
    }
    return background(
        if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        MaterialTheme.shapes.small,
    ).testTag("archive-metric-$key").semantics {
        selected = active
    }.combinedClickable(
        enabled = canSelect,
        onLongClickLabel = if (picks.comparing) null else stringResource(R.string.archive_start_comparison),
        onLongClick = if (picks.comparing) null else ({ select(true) }),
        onClick = { select(false) },
    )
}

private fun itemLabel(key: String, names: GameNameMap, coin: String): String {
    val id = checkNotNull(iconId(key))
    val label = names.items[id] ?: names.itemData[id]?.name
    if (label != null) return label
    if (key.startsWith("c")) {
        val servant = key.drop(1).toLong()
        return String.format(coin, names.servants[servant] ?: names.servantData[servant]?.name ?: "#$servant")
    }
    return "#$id"
}

@Composable internal fun archiveCatalog(data: ArchiveWindow, names: GameNameMap): List<ArchiveItem> {
    val coin = stringResource(R.string.archive_coin)
    return remember(data, coin, names) {
        InventoryGroup.entries.flatMap { group ->
            data.groups[group].orEmpty().map { key -> ArchiveItem(key, itemLabel(key, names, coin), group) }
        }
    }
}

@Composable internal fun archiveLabel(key: String, names: GameNameMap): String {
    val label = when (key) {
        "level" -> R.string.dashboard_level
        "fp" -> R.string.dashboard_friend_points
        "exp" -> R.string.archive_exp
        "ap" -> R.string.archive_ap
        "recovery" -> R.string.archive_recovery
        "owned" -> R.string.archive_owned
        "star5" -> R.string.archive_star5
        "np" -> R.string.archive_np
        "apples" -> R.string.archive_apples
        "bond" -> R.string.archive_total_points
        "rankSum" -> R.string.archive_total_rank
        "mats" -> R.string.archive_mats
        "free" -> R.string.archive_free
        "paid" -> R.string.archive_paid
        TEAPOT_ROW -> R.string.dashboard_teapots
        else -> null
    }
    if (label != null) return stringResource(label)
    val id = key.drop(1).toLongOrNull()
    return when {
        key.startsWith("b:") || key.startsWith("r:") -> dashboardClass(key.drop(2)) + " " +
            stringResource(R.string.dashboard_total)

        key.startsWith("s") && id != null -> names.servants[id] ?: names.servantData[id]?.name ?: "#$id"

        key.startsWith("i") || key.startsWith("c") -> itemLabel(key, names, stringResource(R.string.archive_coin))

        else -> resourceName(2, key.toLong(), names)
    }
}

@Composable private fun ArchiveIcon(key: String, names: GameNameMap) {
    val id = if (key == TEAPOT_ROW) {
        remember(names) {
            names.itemData.values.asSequence()
                .filter { it.type == "friendshipUpItem" && !names.itemIcons[it.id].isNullOrBlank() }
                .minOfOrNull { it.id }
        }
    } else {
        iconId(key)
    }
    if (id != null) {
        Box(Modifier.size(22.dp)) { ResourceIcon(2, id, names) }
    } else if (key.startsWith("s") && key.drop(1).toLongOrNull() != null) {
        val servant = key.drop(1).toLong()
        AtlasIcon("servants", servant, names.servantData[servant]?.icon, 24.dp)
    } else {
        val icon = when (key) {
            "level", "exp" -> Icons.Default.KeyboardDoubleArrowUp
            "fp" -> Icons.Default.Groups
            "ap" -> Icons.Default.Schedule
            "recovery" -> ImageVector.vectorResource(R.drawable.ic_apple)
            "owned", "mats" -> Icons.Default.Inventory2
            "star5", "np" -> Icons.Default.Layers
            else -> return
        }
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable private fun ArchiveRow(
    data: ArchiveWindow,
    names: GameNameMap,
    key: String,
    picks: ArchivePicks,
    label: String = archiveLabel(key, names),
    note: String? = null,
) {
    val active = key in picks.keys
    Row(
        Modifier.fillMaxWidth().padding(vertical = 1.dp).metric(key, picks)
            .heightIn(min = 44.dp).padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ArchiveIcon(key, names)
        Column(Modifier.weight(1.45f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            )
            if (note != null) ArchiveCaption(note)
        }
        Text(
            data.end(key).formatted(),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.End,
        )
        ArchiveDelta(data.delta(key), Modifier.weight(.95f))
    }
}

@Composable private fun ArchiveHeading(label: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Text(
            label,
            Modifier.weight(1.6f),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            stringResource(R.string.archive_end_value),
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.End,
        )
        Text(
            stringResource(R.string.archive_delta),
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.End,
        )
    }
    HorizontalDivider()
}

@Composable internal fun BondLedger(data: ArchiveWindow, picks: ArchivePicks) {
    ArchiveCaption(
        stringResource(R.string.archive_all_servants, data.end("owned").formatted()),
        Modifier.padding(vertical = 5.dp),
    )
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.medium),
    ) {
        listOf("rankSum", "bond").forEach { key ->
            Column(
                Modifier.weight(if (key == "bond") 1.5f else 1f).metric(key, picks).padding(8.dp),
            ) {
                ArchiveCaption(
                    stringResource(
                        if (key ==
                            "bond"
                        ) {
                            R.string.archive_total_points
                        } else {
                            R.string.archive_total_rank
                        },
                    ),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        data.end(key).formatted(),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    ArchiveDelta(data.delta(key))
                }
            }
        }
    }
}

internal fun LazyListScope.archiveRows(
    data: ArchiveWindow,
    names: GameNameMap,
    band: ArchiveBand,
    picks: ArchivePicks,
    expandedClass: String?,
    catalog: List<ArchiveItem>,
    folder: InventoryGroup?,
    search: String?,
    onFolder: (InventoryGroup?) -> Unit,
    onSearch: (String?) -> Unit,
) {
    when (band) {
        ArchiveBand.Account, ArchiveBand.Wallet -> {
            item { ArchiveHeading(stringResource(band.label)) }
            items(if (band == ArchiveBand.Account) accountKeys else walletKeys, key = { it }) { key ->
                val note = if (key == "2") {
                    stringResource(
                        R.string.capture_stone_split,
                        data.end("free").formatted(),
                        data.end("paid").formatted(),
                    )
                } else {
                    null
                }
                ArchiveRow(data, names, key, picks, note = note)
            }
        }

        ArchiveBand.Bond -> {
            item { ArchiveHeading(stringResource(R.string.archive_bond)) }
            if (data.classes.isEmpty()) item { ArchiveCaption(stringResource(R.string.archive_gap)) }
            data.classes.forEach { (cls, members) ->
                item("b:$cls") {
                    ArchiveRow(
                        data,
                        names,
                        "b:$cls",
                        picks,
                        dashboardClass(cls),
                        "Lv " + data.end("r:$cls").formatted() + "   " + mark(data.delta("r:$cls")),
                    )
                }
                if (expandedClass == cls) {
                    items(members, key = { "s$it" }) { id ->
                        Box(Modifier.padding(start = 12.dp)) {
                            ArchiveRow(data, names, "s$id", picks, note = rankLine(data, "l$id"))
                        }
                    }
                }
            }
        }

        ArchiveBand.Inventory -> {
            stickyHeader("inventory") {
                Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) { ArchiveRow(data, names, "mats", picks) }
                        if (search == null) {
                            IconButton({ onSearch("") }, Modifier.testTag("archive-search-open").size(40.dp)) {
                                Icon(Icons.Default.Search, stringResource(R.string.dashboard_items_search_open))
                            }
                        }
                    }
                    if (folder != null) {
                        Row(
                            Modifier.fillMaxWidth().testTag("archive-folders").clickable { onFolder(null) }
                                .heightIn(min = 40.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.AutoMirrored.Default.ArrowBack,
                                stringResource(R.string.navigate_back),
                                Modifier.size(20.dp),
                            )
                            Text(
                                stringResource(folder.label()),
                                Modifier.padding(start = 6.dp),
                                style = MaterialTheme.typography.labelLarge,
                            )
                        }
                    }
                    if (search != null) ArchiveSearch(search, onSearch)
                }
            }
            val query = search.orEmpty().replace(" ", "")
            if (folder == null && query.isBlank()) {
                items(InventoryGroup.entries, key = { it.name }) { kind ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("archive-folder-" + kind.name)
                            .clickable { onFolder(kind) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(kind.label()),
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        ArchiveCaption(data.groups[kind].orEmpty().size.toString())
                    }
                    HorizontalDivider()
                }
            } else {
                val matches = catalog.filter {
                    (folder == null || it.group == folder) && (
                        query.isBlank() ||
                            matchesItemQuery(it.label.replace(" ", ""), query) || iconId(it.key)?.toString() == query
                        )
                }
                if (matches.isEmpty()) {
                    item { ArchiveCaption(stringResource(R.string.dashboard_items_no_match)) }
                } else {
                    item { ArchiveHeading(stringResource(R.string.dashboard_nav_items)) }
                    items(matches, key = { it.key }) {
                        ArchiveRow(data, names, it.key, picks, it.label)
                    }
                }
            }
        }
    }
}

@Composable private fun ArchiveSearch(query: String, onSearch: (String?) -> Unit) {
    val requester = remember { FocusRequester() }
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp)
            .background(colors.surfaceContainerHigh, MaterialTheme.shapes.small).padding(start = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Default.Search, null, Modifier.size(18.dp))
        BasicTextField(
            query, onSearch, Modifier.weight(1f).testTag("archive-search").focusRequester(requester),
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { input ->
                Box {
                    if (query.isEmpty()) ArchiveCaption(stringResource(R.string.dashboard_items_search_open))
                    input()
                }
            },
        )
        IconButton({ onSearch(null) }, Modifier.testTag("archive-search-close").size(40.dp)) {
            Icon(Icons.Default.Close, stringResource(R.string.home_items_close))
        }
    }
    LaunchedEffect(Unit) { requester.requestFocus() }
}

internal fun rankLine(data: ArchiveWindow, key: String): String {
    val from = data.start(key)
    val to = data.end(key)
    return "Lv " + if (from == to) to.formatted() else from.formatted() + " → " + to.formatted()
}
