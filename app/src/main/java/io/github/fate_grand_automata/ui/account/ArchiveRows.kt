package io.github.fate_grand_automata.ui.account

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.KeyboardDoubleArrowUp
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.RemoveCircleOutline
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.unit.sp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.InventoryGroup
import io.github.fate_grand_automata.capture.isBondCapped
import io.github.fate_grand_automata.ui.log.ResourceIcon
import io.github.fate_grand_automata.ui.log.resourceName

private val accountKeys = listOf(
    "bond", "level", "fp", "exp", "ap", "recovery", "questClears", "quartzSpent", "owned", "star5", "np",
)
private val walletKeys = RESOURCE_ORDER + FRUIT_ORDER.map { it.toString() } + listOf("apples", "free", "paid")

internal data class ArchiveItem(val key: String, val label: String, val group: InventoryGroup)

private fun iconId(key: String): Long? = when {
    key.startsWith("c") -> key.drop(1).toLongOrNull()?.let { it * 100 + 1 }
    key.startsWith("i") -> key.drop(1).toLongOrNull()
    key == "apples" -> 100L
    key == "free" || key == "paid" -> 2L
    else -> key.toLongOrNull()
}

internal fun isBondMetric(key: String) =
    key == "bond" || key == "rankSum" || key.startsWith("b:") || key.startsWith("r:") ||
        (key.startsWith("s") && key.drop(1).toLongOrNull() != null)

internal class ArchivePicks(val keys: List<String>, val comparing: Boolean, val select: (String, Boolean) -> Unit)

@Composable
private fun Modifier.metric(
    key: String,
    picks: ArchivePicks,
    tag: String,
    active: Boolean = key in picks.keys,
): Modifier {
    val focus = LocalFocusManager.current
    fun select(start: Boolean) {
        focus.clearFocus()
        picks.select(key, start)
    }
    return background(
        if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
        MaterialTheme.shapes.small,
    ).testTag(tag).semantics {
        selected = active
    }.combinedClickable(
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

@Composable private fun archiveClassName(cls: String): String = when (cls) {
    ExtraGroup.I.archiveKey -> stringResource(R.string.archive_extra_one)
    ExtraGroup.II.archiveKey -> stringResource(R.string.archive_extra_two)
    else -> dashboardClass(cls)
}

@Composable internal fun archiveLabel(key: String, names: GameNameMap): String {
    val label = when (key) {
        "level" -> R.string.dashboard_level
        "fp" -> R.string.dashboard_friend_points
        "exp" -> R.string.archive_exp
        "questClears" -> R.string.archive_quest_clears
        "quartzSpent" -> R.string.archive_quartz_spent
        "ap" -> R.string.archive_ap
        "recovery" -> R.string.archive_recovery
        "owned" -> R.string.archive_owned
        "star5" -> R.string.archive_star5
        "np" -> R.string.archive_np
        "apples" -> R.string.archive_apples
        "bond" -> R.string.archive_bond_overall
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
        key.startsWith("r:") -> archiveClassName(key.drop(2)) + " " + stringResource(R.string.archive_total_rank)

        key.startsWith("b:") -> archiveClassName(key.drop(2)) + " " +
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
    } else if (key == "bond") {
        Box(Modifier.size(20.dp).padding(2.dp).background(MaterialTheme.colorScheme.primary, CutCornerShape(50)))
    } else if (key.startsWith("s") && key.drop(1).toLongOrNull() != null) {
        val servant = key.drop(1).toLong()
        val icon = names.servantData[servant]?.icon
        if (!icon.isNullOrBlank()) AtlasIcon("servants", servant, icon, 24.dp)
    } else {
        val icon = when (key) {
            "level", "exp" -> Icons.Default.KeyboardDoubleArrowUp
            "fp" -> Icons.Default.Groups
            "ap" -> Icons.Default.Schedule
            "recovery" -> ImageVector.vectorResource(R.drawable.ic_apple)
            "questClears" -> Icons.Default.Flag
            "quartzSpent" -> Icons.Default.AutoAwesome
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
    expanded: Boolean? = null,
    showIcon: Boolean = true,
    tag: String = "archive-metric-$key",
) {
    val active = when {
        key in picks.keys -> true
        picks.comparing -> false
        key == "bond" -> "rankSum" in picks.keys
        key.startsWith("b:") -> "r:" + key.drop(2) in picks.keys
        else -> false
    }
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).metric(key, picks, tag, active)
            .heightIn(min = 48.dp).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (expanded != null) {
            Icon(
                if (expanded) Icons.Default.RemoveCircleOutline else Icons.Default.AddCircleOutline,
                null,
                Modifier.size(18.dp),
                tint = if (expanded) colors.primary else colors.onSurfaceVariant,
            )
        } else if (showIcon) {
            ArchiveIcon(key, names)
        }
        Column(Modifier.weight(1.40f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (active || expanded != null) FontWeight.Medium else FontWeight.Normal,
            )
            if (note != null) ArchiveCaption(note)
        }
        Text(
            data.end(key).formatted(),
            Modifier.weight(1.04f),
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(
                minFontSize = 8.sp,
                maxFontSize = MaterialTheme.typography.bodySmall.fontSize,
            ),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.End,
        )
        ArchiveDelta(data.delta(key), Modifier.weight(1.12f))
    }
}

@Composable private fun ArchiveHeading(label: String, period: Int) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Text(
            label,
            Modifier.weight(1.6f),
            style = MaterialTheme.typography.labelMedium,
        )
        Text(
            stringResource(R.string.archive_end_value),
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.End,
        )
        Text(
            when (period) {
                0 -> stringResource(R.string.archive_delta_all)
                -1 -> stringResource(R.string.archive_delta)
                else -> stringResource(R.string.archive_delta_days, period)
            },
            Modifier.weight(1f),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.End,
        )
    }
    HorizontalDivider()
}

@Composable internal fun BondLedger(data: ArchiveWindow, picks: ArchivePicks, metric: String) {
    val group = metric.substringAfter(':', "")
    val rankKey = if (group.isEmpty()) "rankSum" else "r:$group"
    val pointKey = if (group.isEmpty()) "bond" else "b:$group"
    val colors = MaterialTheme.colorScheme
    ArchiveCaption(
        if (group.isEmpty()) {
            stringResource(
                R.string.archive_all_servants,
                data.end("owned").formatted(),
            )
        } else {
            archiveClassName(group)
        },
        Modifier.padding(top = 4.dp, bottom = 8.dp),
    )
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        listOf(rankKey, pointKey).forEach { key ->
            val selected = key in picks.keys
            val shape = MaterialTheme.shapes.small
            Column(
                Modifier.weight(if (key == pointKey) 1.35f else 1f)
                    .border(1.dp, if (selected) colors.primaryContainer else colors.outlineVariant, shape)
                    .metric(key, picks, "archive-ledger-$key").padding(horizontal = 12.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    stringResource(if (key == pointKey) R.string.archive_total_points else R.string.archive_total_rank),
                    color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Normal,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        data.end(key).formatted(),
                        color = if (selected) colors.onPrimaryContainer else colors.onSurface,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Normal,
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
    period: Int,
    picks: ArchivePicks,
    expandedClass: String?,
    expandedExtra: String?,
    catalog: List<ArchiveItem>,
    folder: InventoryGroup?,
    search: String?,
    onFolder: (InventoryGroup?) -> Unit,
    onSearch: (String?) -> Unit,
) {
    when (band) {
        ArchiveBand.Account, ArchiveBand.Wallet -> {
            item { ArchiveHeading(stringResource(band.label), period) }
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
            item { ArchiveHeading(stringResource(R.string.archive_bond), period) }
            item("all-bonds") {
                ArchiveRow(
                    data,
                    names,
                    "bond",
                    picks,
                    note = "Lv " + data.end("rankSum").formatted() + "   " + mark(data.delta("rankSum")),
                    showIcon = false,
                    tag = "archive-total-bond",
                )
                HorizontalDivider(Modifier.padding(vertical = 3.dp), color = MaterialTheme.colorScheme.outlineVariant)
            }
            if (data.classes.isEmpty()) item { ArchiveCaption(stringResource(R.string.archive_gap)) }
            fun groupRow(cls: String, open: Boolean, depth: Int) {
                item("b:$cls") {
                    Box(Modifier.padding(start = (depth * 18).dp)) {
                        ArchiveRow(
                            data,
                            names,
                            "b:$cls",
                            picks,
                            archiveClassName(cls),
                            "Lv " + data.end("r:$cls").formatted() + "   " + mark(data.delta("r:$cls")),
                            expanded = open,
                        )
                    }
                }
            }
            fun classRows(cls: String, depth: Int) {
                val members = data.classes.getValue(cls)
                groupRow(cls, expandedClass == cls, depth)
                if (expandedClass == cls) {
                    items(members, key = { "s$it" }) { id ->
                        val rail = MaterialTheme.colorScheme.primary.copy(alpha = .36f)
                        val last = id == members.lastOrNull()
                        Box(
                            Modifier.fillMaxWidth().padding(start = (depth * 18).dp).drawBehind {
                                val x = 17.dp.toPx()
                                val y = size.height / 2
                                drawLine(rail, Offset(x, 0f), Offset(x, if (last) y else size.height), 1.dp.toPx())
                                drawLine(rail, Offset(x, y), Offset(28.dp.toPx(), y), 1.dp.toPx())
                            }.padding(start = 30.dp),
                        ) {
                            ArchiveRow(data, names, "s$id", picks, note = rankLine(data, id))
                        }
                    }
                }
            }
            data.classGroups[null].orEmpty().forEach { classRows(it, 0) }
            for (extra in ExtraGroup.entries) {
                val classes = data.classGroups[extra] ?: continue
                val open = expandedExtra == extra.archiveKey
                groupRow(extra.archiveKey, open, 0)
                if (open) classes.forEach { classRows(it, 1) }
            }
        }

        ArchiveBand.Inventory -> {
            stickyHeader("inventory") {
                Column(Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)) {
                    ArchiveHeading(stringResource(R.string.dashboard_nav_items), period)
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
                        Modifier.fillMaxWidth().heightIn(min = 50.dp).testTag("archive-folder-" + kind.name)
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

internal fun rankLine(data: ArchiveWindow, id: Long): String {
    val level = data.levelAtEnd(id)?.takeIf { it >= 0 } ?: return "Lv —"
    val exceed = data.exceedAtEnd(id) ?: return "Lv $level"
    return if (isBondCapped(id, level, exceed)) "Lv $level MAX" else "Lv $level → ${level + 1}"
}
