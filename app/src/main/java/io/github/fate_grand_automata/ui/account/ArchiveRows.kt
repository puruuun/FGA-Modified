package io.github.fate_grand_automata.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.KeyboardDoubleArrowUp
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.InventoryGroup
import io.github.fate_grand_automata.ui.log.ResourceIcon
import io.github.fate_grand_automata.ui.log.resourceName

private val accountKeys = listOf("level", "fp", "exp", "ap", "recovery", "owned", "star5", "np")
private val walletKeys = RESOURCE_ORDER + FRUIT_ORDER.map { it.toString() } + "apples"

internal data class ArchiveItem(val key: String, val label: String, val group: InventoryGroup?)

private fun iconId(key: String): Long? = when {
    key.startsWith("c") -> key.drop(1).toLongOrNull()?.let { it * 100 + 1 }
    key.startsWith("i") -> key.drop(1).toLongOrNull()
    key == "recovery" || key == "apples" -> 100L
    key == "fp" -> 4L
    else -> key.toLongOrNull()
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
    val currency = (walletKeys.dropLast(1) + listOf("free", "paid")).map {
        ArchiveItem(it, archiveLabel(it, names), null)
    }
    val coin = stringResource(R.string.archive_coin)
    return remember(data, coin, currency) {
        currency + InventoryGroup.entries.flatMap { group ->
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
    val id = iconId(key)
    if (id != null) {
        Box(Modifier.size(22.dp)) { ResourceIcon(2, id, names) }
    } else if (key.startsWith("s") && key.drop(1).toLongOrNull() != null) {
        val servant = key.drop(1).toLong()
        AtlasIcon("servants", servant, names.servantData[servant]?.icon, 24.dp)
    } else {
        val icon = when (key) {
            "level", "exp" -> Icons.Default.KeyboardDoubleArrowUp
            "ap" -> Icons.Default.Schedule
            "owned", "mats" -> Icons.Default.Inventory2
            "star5", "np" -> Icons.Default.Layers
            TEAPOT_ROW -> Icons.Default.LocalCafe
            else -> Icons.Default.FavoriteBorder
        }
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
    }
}

@Composable private fun ArchiveRow(
    data: ArchiveWindow,
    names: GameNameMap,
    key: String,
    metric: String,
    onPick: (String) -> Unit,
    label: String = archiveLabel(key, names),
    note: String? = null,
) {
    val active = key == metric
    Row(
        Modifier.fillMaxWidth()
            .background(
                if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                MaterialTheme.shapes.small,
            )
            .testTag("archive-metric-$key").semantics { selected = active }.clickable { onPick(key) }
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

@Composable internal fun BondLedger(data: ArchiveWindow, metric: String, onPick: (String) -> Unit) {
    ArchiveCaption(
        stringResource(R.string.archive_all_servants, data.end("owned").formatted()),
        Modifier.padding(vertical = 5.dp),
    )
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow, MaterialTheme.shapes.medium),
    ) {
        listOf("rankSum", "bond").forEach { key ->
            Column(
                Modifier.weight(if (key == "bond") 1.5f else 1f).testTag("archive-metric-$key")
                    .semantics { selected = metric == key }.clickable { onPick(key) }.padding(8.dp),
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
    metric: String,
    catalog: List<ArchiveItem>,
    pick: (String) -> Unit,
) {
    when (band) {
        ArchiveBand.Account, ArchiveBand.Wallet -> {
            item { ArchiveHeading(stringResource(band.label)) }
            items(if (band == ArchiveBand.Account) accountKeys else walletKeys) { key ->
                val note = if (key == "2") {
                    stringResource(
                        R.string.capture_stone_split,
                        data.end("free").formatted(),
                        data.end("paid").formatted(),
                    )
                } else {
                    null
                }
                ArchiveRow(data, names, key, metric, pick, note = note)
            }
        }

        ArchiveBand.Bond -> item { BondRows(data, names, metric, pick) }

        ArchiveBand.Inventory -> item { InventoryRows(data, names, catalog, metric, pick) }
    }
}

@Composable private fun BondRows(data: ArchiveWindow, names: GameNameMap, metric: String, pick: (String) -> Unit) {
    var school by rememberSaveable {
        val initial = when {
            metric.startsWith("b:") -> metric.drop(2)
            metric.startsWith("s") -> data.classes.entries.find { metric.drop(1).toLong() in it.value }?.key
            else -> null
        }
        mutableStateOf(initial.orEmpty())
    }
    val active = school.takeIf { it in data.classes }.orEmpty()
    val classes =
        mapOf("" to stringResource(R.string.archive_all_classes)) + data.classes.keys.associateWith {
            dashboardClass(it)
        }
    fun select(cls: String) {
        school = cls
        pick(if (cls.isEmpty()) "bond" else "b:$cls")
    }
    Column {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (active.isNotEmpty()) {
                TextButton(onClick = { select("") }) { Text("‹ " + stringResource(R.string.archive_all_classes)) }
            }
            ArchiveMenu(active, classes, "classes", ::select)
        }
        ArchiveHeading(stringResource(R.string.archive_bond))
        if (data.classes.isEmpty()) ArchiveCaption(stringResource(R.string.archive_gap))
        val visible = if (active.isEmpty()) data.classes.keys.toList() else listOf(active)
        ArchivePage(visible, active) { cls ->
            ArchiveRow(
                data,
                names,
                "b:$cls",
                metric,
                { if (active.isEmpty()) select(cls) else pick(it) },
                if (active.isEmpty()) "› " + dashboardClass(cls) else archiveLabel("b:$cls", names),
                "Lv " + data.end("r:$cls").formatted() + "   " + mark(data.delta("r:$cls")),
            )
        }
        if (active.isNotEmpty()) {
            ArchivePage(data.classes[active].orEmpty(), active) { id ->
                ArchiveRow(data, names, "s$id", metric, pick, note = rankLine(data, "l$id"))
            }
        }
    }
}

internal fun rankLine(data: ArchiveWindow, key: String): String {
    val from = data.start(key)
    val to = data.end(key)
    return "Lv " + if (from == to) to.formatted() else from.formatted() + " → " + to.formatted()
}

@Composable private fun <T> ArchivePage(values: List<T>, filter: String, row: @Composable (T) -> Unit) {
    var current by rememberSaveable(filter) { mutableStateOf(0) }
    val last = ((values.size - 1) / 8).coerceAtLeast(0)
    val page = current.coerceIn(0, last)
    values.drop(page * 8).take(8).forEach { row(it) }
    if (last >
        0
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton({ current = page - 1 }, enabled = page > 0) { Text(stringResource(R.string.archive_previous)) }
            Text("${page + 1} / ${last + 1}")
            TextButton({ current = page + 1 }, enabled = page < last) { Text(stringResource(R.string.archive_next)) }
        }
    }
}

@Composable private fun InventoryRows(
    data: ArchiveWindow,
    names: GameNameMap,
    catalog: List<ArchiveItem>,
    metric: String,
    pick: (String) -> Unit,
) {
    Column {
        ArchiveRow(data, names, "mats", metric, pick)
        ArchiveFilter(catalog.filter { it.group != null }, false) { items, filter ->
            ArchiveHeading(stringResource(R.string.dashboard_nav_items))
            ArchivePage(items, filter) { ArchiveRow(data, names, it.key, metric, pick, it.label) }
        }
    }
}

@Composable private fun ArchiveFilter(
    items: List<ArchiveItem>,
    wallet: Boolean,
    content: @Composable (List<ArchiveItem>, String) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf("") }
    val options = mapOf("" to stringResource(R.string.capture_class_all)) +
        InventoryGroup.entries.associate { it.name to stringResource(it.label()) } +
        if (wallet) mapOf("wallet" to stringResource(R.string.dashboard_overview_resources)) else emptyMap()
    OutlinedTextField(
        query,
        { query = it },
        Modifier.fillMaxWidth().testTag("archive-search"),
        singleLine = true,
        label = { Text(stringResource(R.string.dashboard_items_search_open)) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton({
                    query = ""
                }) { Icon(Icons.Default.Close, stringResource(R.string.dashboard_items_search_clear)) }
            }
        },
    )
    val matches = remember(items, query, group) {
        items.filter {
            (group.isEmpty() || (it.group?.name ?: "wallet") == group) &&
                (
                    matchesItemQuery(
                        it.label.replace(" ", ""),
                        query.replace(" ", ""),
                    ) || iconId(it.key)?.toString() == query
                    )
        }
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ArchiveMenu(group, options, "group") { group = it }
        ArchiveCaption(matches.size.toString())
    }
    if (!wallet && group.isEmpty() && query.isBlank()) {
        InventoryGroup.entries.forEach { kind ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 42.dp).testTag("archive-folder-" + kind.name).clickable {
                    group =
                        kind.name
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(kind.label()), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                ArchiveCaption(matches.count { it.group == kind }.toString() + "   ›")
            }
            HorizontalDivider()
        }
    } else {
        if (matches.isEmpty()) ArchiveCaption(stringResource(R.string.dashboard_items_no_match))
        content(matches, group + query)
    }
}

@Composable internal fun ArchiveComparison(
    data: ArchiveWindow,
    names: GameNameMap,
    catalog: List<ArchiveItem>,
    selection: List<String>,
    onPick: (List<String>) -> Unit,
) {
    var dialog by rememberSaveable { mutableStateOf(false) }
    Column {
        TextButton({
            dialog = true
        }, Modifier.testTag("archive-picker")) { Text(stringResource(R.string.archive_pick, selection.size)) }
        selection.forEachIndexed { index, key ->
            Column(Modifier.testTag("archive-picked-$key").fillMaxWidth().padding(vertical = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        symbol(index) + " " + archiveLabel(key, names),
                        Modifier.weight(1f),
                        color = seriesColor(index),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    ArchiveDelta(data.delta(key))
                }
                ArchiveCaption(data.start(key).formatted() + " → " + data.end(key).formatted())
            }
        }
    }
    if (dialog) {
        var draft by rememberSaveable { mutableStateOf(selection) }
        AlertDialog(
            onDismissRequest = { dialog = false },
            confirmButton = {
                TextButton({
                    onPick(draft)
                    dialog = false
                }, Modifier.testTag("archive-apply"), enabled = draft.isNotEmpty()) {
                    Text(stringResource(R.string.capture_log_apply))
                }
            },
            dismissButton = { TextButton({ dialog = false }) { Text(stringResource(android.R.string.cancel)) } },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.archive_pick, draft.size), Modifier.weight(1f))
                        TextButton({
                            draft = emptyList()
                        }, Modifier.testTag("archive-clear")) { Text(stringResource(R.string.archive_clear)) }
                    }
                    draft.forEach { key ->
                        Text(
                            "×  " + archiveLabel(key, names),
                            Modifier.fillMaxWidth().clickable {
                                draft = draft - key
                            }.padding(vertical = 5.dp),
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    ArchiveFilter(catalog, true) { filtered, filter ->
                        ArchivePage(filtered, filter) { item ->
                            val checked = item.key in draft
                            val enabled = checked || draft.size < 3
                            Row(
                                Modifier.fillMaxWidth().heightIn(
                                    min = 40.dp,
                                ).testTag("archive-choice-" + item.key).toggleable(
                                    value = checked,
                                    enabled = enabled,
                                    role = Role.Checkbox,
                                    onValueChange = { draft = if (it) draft + item.key else draft - item.key },
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Checkbox(checked, null, enabled = enabled)
                                Text(item.label, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            },
        )
    }
}
