package io.github.fate_grand_automata.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.DailyChange
import io.github.fate_grand_automata.capture.DailyChanges
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.ui.OnResume
import io.github.fate_grand_automata.ui.log.ResourceIcon
import io.github.fate_grand_automata.ui.log.resourceName
import io.github.fate_grand_automata.util.grouped
import kotlin.math.abs

internal const val CHANGES_NOTICE_TAG = "home-changes-notice"
internal const val CHANGES_BLOCK_TAG = "home-recent-changes"

internal fun changesAccountTag(id: String) = "home-changes-account:$id"

internal fun changesResourceTag(key: String) = "home-changes-resource:$key"

internal fun changesFruitTag(key: String) = "home-changes-fruit:$key"

internal fun changesServantTag(key: String) = "home-changes-servant:$key"

internal fun changesMarkTag(key: String) = "home-changes-mark:$key"

private val TEAPOT_KEY = "teapots"

private fun TextStyle.tabular() = copy(fontFeatureSettings = "tnum")

@Composable
internal fun HomeRecentChangesBlock(modifier: Modifier = Modifier, vm: HomeBlocksViewModel = viewModel()) {
    val accounts by vm.changeAccounts.collectAsState()
    if (accounts.isEmpty()) return
    val period by vm.period.collectAsState()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val current = accounts.firstOrNull { it.id == selected } ?: accounts.first()
    var resumes by rememberSaveable { mutableStateOf(0) }
    OnResume { resumes++ }
    val loaded by produceState<Pair<String, DailyChanges>?>(null, current.id, current.updatedAt, period, resumes) {
        value = current.id to vm.changes(current.id, period)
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
        pluralStringResource(R.plurals.home_changes_title, view.titleDays, view.titleDays),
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
        if (view.collecting) {
            Text(
                stringResource(R.string.home_changes_collecting),
                Modifier.testTag(CHANGES_NOTICE_TAG),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (view.hasValues()) {
            ChangesBody(view.changes, names)
        }
    }
}

@Composable
private fun ChangesBody(changes: DailyChanges, names: GameNameMap) {
    var needDivider = false
    if (changes.resources.isNotEmpty()) {
        Column {
            changes.resources.forEach { ResourceChangeRow(it, names) }
        }
        needDivider = true
    }
    if (changes.fruits.isNotEmpty()) {
        if (needDivider) Divider()
        Column {
            changes.fruits.chunked(2).forEach { pair ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = HomeRowPadding),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    pair.forEach { FruitChangeCell(it, names, Modifier.weight(1f)) }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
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

@Composable
private fun ResourceChangeRow(row: DailyChange, names: GameNameMap) {
    val id = row.key.toLongOrNull()
    val name = if (row.key == TEAPOT_KEY) {
        stringResource(R.string.dashboard_teapots)
    } else {
        id?.let { resourceName(2, it, names) } ?: row.key
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = HomeRowPadding).testTag(changesResourceTag(row.key)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val local = homeResourceIcon(row.key)
        Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
            if (local != null) {
                HomeResourceIcon(local, row.key, name)
            } else {
                id?.let { ResourceIcon(2, it, names) }
            }
        }
        Text(
            name,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            row.current?.grouped() ?: DASH,
            style = MaterialTheme.typography.bodyMedium.tabular(),
            textAlign = TextAlign.End,
        )
        ChangeMark(row.key, row.change, Modifier.size(width = 84.dp, height = 20.dp))
    }
}

@Composable
private fun FruitChangeCell(row: DailyChange, names: GameNameMap, modifier: Modifier = Modifier) {
    val id = row.key.toLongOrNull()
    val name = id?.let { resourceName(2, it, names) } ?: row.key
    Row(
        modifier.testTag(changesFruitTag(row.key)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val local = homeResourceIcon(row.key)
        var iconShown by remember(id) { mutableStateOf(local != null) }
        if (local != null) {
            HomeResourceIcon(local, row.key, name)
        } else {
            Box(Modifier.semantics { contentDescription = name }) {
                id?.let { ResourceIcon(2, it, names) { shown -> iconShown = shown } }
            }
        }
        if (!iconShown) {
            Text(
                name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            row.current?.grouped() ?: DASH,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium.tabular(),
            textAlign = TextAlign.End,
            maxLines = 1,
        )
        ChangeMark(row.key, row.change, Modifier.size(width = 60.dp, height = 20.dp))
    }
}

@Composable
private fun ServantChangeCell(row: DailyChange, modifier: Modifier = Modifier) {
    val label = when (row.key) {
        "owned" -> stringResource(R.string.dashboard_stat_owned)
        "star5Np" -> stringResource(R.string.dashboard_stat_star5_np)
        else -> stringResource(R.string.dashboard_stat_all_np)
    }
    Column(modifier.testTag(changesServantTag(row.key))) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(row.current?.grouped() ?: DASH, style = MaterialTheme.typography.bodyMedium.tabular())
        ChangeMark(row.key, row.change, Modifier.fillMaxWidth(), TextAlign.Start)
    }
}

@Composable
internal fun ChangeMark(key: String, change: Long?, modifier: Modifier = Modifier, align: TextAlign = TextAlign.End) {
    val marker = changeMarker(change)
    val amount = change?.let { abs(it).grouped() }.orEmpty()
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
