package io.github.fate_grand_automata.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.DailyChange
import io.github.fate_grand_automata.capture.DailyChanges
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.ui.OnResume
import io.github.fate_grand_automata.ui.WhileScreenVisible
import io.github.fate_grand_automata.ui.account.TEAPOT_ROW
import io.github.fate_grand_automata.ui.log.ResourceIcon
import io.github.fate_grand_automata.ui.log.resourceName
import io.github.fate_grand_automata.util.grouped
import kotlin.math.abs

internal const val CHANGES_BLOCK_TAG = "home-recent-changes"

internal fun changesAccountTag(id: String) = "home-changes-account:$id"

internal fun changesItemTag(key: String) = "home-changes-item:$key"

internal fun changesServantTag(key: String) = "home-changes-servant:$key"

internal fun changesMarkTag(key: String) = "home-changes-mark:$key"

private fun TextStyle.tabular() = copy(fontFeatureSettings = "tnum")

@Composable
internal fun HomeRecentChangesBlock(modifier: Modifier = Modifier, vm: HomeBlocksViewModel = viewModel()) =
    WhileScreenVisible {
        val accounts by vm.changeAccounts.collectAsStateWithLifecycle()
        if (accounts.isEmpty()) return@WhileScreenVisible
        val period by vm.period.collectAsStateWithLifecycle()
        var selected by rememberSaveable { mutableStateOf<String?>(null) }
        val current = accounts.firstOrNull { it.id == selected } ?: accounts.first()
        var resumes by rememberSaveable { mutableStateOf(0) }
        OnResume { resumes++ }
        val keys by vm.keys.collectAsStateWithLifecycle()
        val loaded by produceState<Pair<String, DailyChanges>?>(
            null,
            current.id,
            current.updatedAt,
            period,
            resumes,
            keys,
        ) {
            value = current.id to vm.changes(current.id, period, keys)
        }
        val names by produceState(GameNameMap()) { value = vm.itemNames() }
        val changes = loaded?.takeIf { it.first == current.id }?.second
        RecentChangesBlockContent(
            accounts = accounts,
            selectedId = current.id,
            onSelect = { selected = it },
            period = period,
            changes = changes,
            names = names,
            modifier = modifier,
        )
    }

@Composable
internal fun RecentChangesBlockContent(
    accounts: List<ChangesAccount>,
    selectedId: String,
    onSelect: (String) -> Unit,
    period: Int,
    changes: DailyChanges?,
    names: GameNameMap,
    modifier: Modifier = Modifier,
) {
    if (accounts.isEmpty() || changes == null) return
    val view = recentChangesView(period, changes)
    HomeSection(
        stringResource(R.string.home_changes_title),
        modifier.testTag(CHANGES_BLOCK_TAG),
    ) {
        if (accounts.size >= 2) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                accounts.forEach { account ->
                    FilterChip(
                        selected = account.id == selectedId,
                        onClick = { onSelect(account.id) },
                        label = { Text(account.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier.testTag(changesAccountTag(account.id)),
                    )
                }
            }
        }
        if (view.hasValues()) {
            ChangesBody(view.changes, names)
        }
    }
}

@Composable
private fun ChangesBody(changes: DailyChanges, names: GameNameMap) {
    var needDivider = false
    if (changes.items.isNotEmpty()) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = changeColumns(maxWidth)
            Column {
                changes.items.chunked(columns).forEach { group ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = HomeRowPadding),
                        horizontalArrangement = Arrangement.spacedBy(CELL_GAP),
                    ) {
                        group.forEach { ItemChangeCell(it, names, changes.teapotIcon, Modifier.weight(1f)) }
                        repeat(columns - group.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        needDivider = true
    }
    if (changes.servants.isNotEmpty()) {
        if (needDivider) Divider()
        Row(
            Modifier.fillMaxWidth().padding(vertical = HomeRowPadding),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            changes.servants.forEach { ServantChangeCell(it, Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Divider() {
    HorizontalDivider(Modifier.padding(vertical = 2.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItemChangeCell(row: DailyChange, names: GameNameMap, teapotIcon: Long?, modifier: Modifier = Modifier) {
    val teapot = row.key == TEAPOT_ROW
    val id = if (teapot) teapotIcon else row.key.toLongOrNull()
    val name = if (teapot) {
        stringResource(R.string.dashboard_teapots)
    } else {
        id?.let { resourceName(2, it, names) } ?: row.key
    }
    val language = LocalConfiguration.current.locales[0].language
    val compact = usesCompactUnits(row.key, row.current)
    var iconShown by remember(id) { mutableStateOf(false) }
    Box(modifier) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
            tooltip = { PlainTooltip { Text(name) } },
            state = rememberTooltipState(),
            modifier = Modifier.fillMaxWidth().testTag(changesItemTag(row.key)),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.semantics { contentDescription = name }) {
                    id?.let { ResourceIcon(2, it, names) { shown -> iconShown = shown } }
                }
                if (!iconShown) {
                    Text(
                        name,
                        Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.Start) {
                    Text(
                        row.current?.let { if (compact) compactCount(it, language) else it.grouped() } ?: DASH,
                        style = MaterialTheme.typography.bodyMedium.tabular(),
                        textAlign = TextAlign.Start,
                        maxLines = 1,
                    )
                    ChangeMark(row.key, row.change, Modifier, TextAlign.Start, compact = compact, language = language)
                }
            }
        }
    }
}

@Composable
private fun ServantChangeCell(row: DailyChange, modifier: Modifier = Modifier) {
    val label = when (row.key) {
        "bondSum" -> stringResource(R.string.home_stat_bond_sum)
        "itemTotal" -> stringResource(R.string.home_stat_item_total)
        else -> stringResource(R.string.dashboard_stat_all_np)
    }
    Column(modifier.testTag(changesServantTag(row.key))) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(row.current?.grouped() ?: DASH, style = MaterialTheme.typography.bodyMedium.tabular())
        ChangeMark(row.key, row.change, Modifier.fillMaxWidth(), TextAlign.Start)
    }
}

@Composable
internal fun ChangeMark(
    key: String,
    change: Long?,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.End,
    compact: Boolean = false,
    language: String = "",
) {
    val marker = changeMarker(change)
    val amount = change?.let {
        abs(it).let { value -> if (compact) compactCount(value, language) else value.grouped() }
    }
        .orEmpty()
    val description = when (marker) {
        ChangeMarker.Up -> stringResource(R.string.home_change_up, amount)
        ChangeMarker.Down -> stringResource(R.string.home_change_down, amount)
        ChangeMarker.Same -> stringResource(R.string.home_change_none)
        ChangeMarker.Unknown -> stringResource(R.string.home_change_unknown)
    }
    val text = when (marker) {
        ChangeMarker.Up -> "▲ $amount"
        ChangeMarker.Down -> "▼ $amount"
        ChangeMarker.Same, ChangeMarker.Unknown -> DASH
    }
    Text(
        text,
        modifier.testTag(changesMarkTag(key)).semantics { contentDescription = description },
        style = MaterialTheme.typography.bodyMedium.tabular(),
        color = changeColor(marker),
        textAlign = align,
        maxLines = 1,
    )
}

@Composable
internal fun changeColor(marker: ChangeMarker): Color = when (marker) {
    ChangeMarker.Up -> if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) RiseDark else RiseLight
    ChangeMarker.Down -> MaterialTheme.colorScheme.error
    ChangeMarker.Same, ChangeMarker.Unknown -> MaterialTheme.colorScheme.onSurfaceVariant
}

private val RiseLight = Color(0xFF1B5E2A)
private val RiseDark = Color(0xFF81C995)
private const val DASH = "–"
private val CELL_GAP = 8.dp

internal const val CHANGE_COLUMNS_NARROW = 2
internal val CHANGE_CELL_MIN_WIDTH = 100.dp

internal fun changeColumns(width: Dp): Int =
    ((width + CELL_GAP) / (CHANGE_CELL_MIN_WIDTH + CELL_GAP)).toInt().coerceAtLeast(CHANGE_COLUMNS_NARROW)
