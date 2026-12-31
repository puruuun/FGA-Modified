package io.github.fate_grand_automata.ui.account

import android.app.DatePickerDialog
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.GameDate
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.InventoryGroup
import io.github.fate_grand_automata.capture.archive.ArchiveDay
import io.github.fate_grand_automata.capture.archive.ArchiveDetail
import io.github.fate_grand_automata.util.grouped
import kotlinx.coroutines.launch
import java.util.GregorianCalendar

internal enum class ArchiveBand(val label: Int, val initial: String) {
    Account(R.string.dashboard_overview_account, "recovery"),
    Wallet(R.string.dashboard_overview_resources, "2"),
    Bond(R.string.archive_bond, "bond"),
    Inventory(R.string.dashboard_nav_items, "mats"),
}

@Composable
internal fun ArchiveContent(
    accounts: List<CaptureAccount>,
    account: CaptureAccount,
    days: List<ArchiveDay>,
    names: GameNameMap,
    loading: Boolean,
    onAccount: (String) -> Unit,
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
    onBack: () -> Unit,
    onDetail: (ArchiveDetail, String?, String?) -> Unit,
    notice: String? = null,
) {
    key(account.server, account.id) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 640.dp && maxWidth > maxHeight
            Column(Modifier.fillMaxSize()) {
                ArchiveHeader(wide, accounts, account, days, onAccount, onRefresh, onSettings, onBack)
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                notice?.let {
                    Text(
                        it,
                        Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (days.isEmpty()) {
                    if (!loading) {
                        Text(
                            stringResource(R.string.archive_empty),
                            Modifier.padding(16.dp).testTag("archive-empty"),
                        )
                    }
                } else {
                    ArchiveReport(wide, this@BoxWithConstraints.maxHeight, days, names, onDetail)
                }
            }
        }
    }
}

@Composable
private fun ArchiveHeader(
    wide: Boolean,
    accounts: List<CaptureAccount>,
    account: CaptureAccount,
    days: List<ArchiveDay>,
    onAccount: (String) -> Unit,
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
    onBack: () -> Unit,
) {
    val profile: @Composable RowScope.() -> Unit = {
        var expanded by remember { mutableStateOf(false) }
        val multi = accounts.size > 1
        val level = "Lv " + (days.lastOrNull()?.values?.get("level") ?: account.summary.level)
        val identity: @Composable RowScope.() -> Unit = {
            Text(
                account.displayName,
                Modifier.weight(1f, false),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleMedium,
            )
            if (multi) Icon(Icons.Default.ArrowDropDown, null, Modifier.size(20.dp))
        }
        val details: @Composable RowScope.() -> Unit = {
            ArchiveCaption(level, Modifier.padding(end = 8.dp))
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Text(
                    account.server,
                    Modifier.padding(horizontal = 8.dp, vertical = 1.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        Box(Modifier.weight(1f).padding(end = 8.dp)) {
            val open = if (multi) Modifier.testTag("archive-account").clickable { expanded = true } else Modifier
            if (wide) {
                Row(open.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                    identity()
                    Spacer(Modifier.width(12.dp))
                    details()
                }
            } else {
                Column(open) {
                    Row(verticalAlignment = Alignment.CenterVertically, content = identity)
                    Row(verticalAlignment = Alignment.CenterVertically, content = details)
                }
            }
            DropdownMenu(expanded, { expanded = false }) {
                accounts.forEach { a ->
                    DropdownMenuItem(text = {
                        Column {
                            Text(a.displayName)
                            ArchiveCaption("Lv " + a.summary.level + " · " + a.server)
                        }
                    }, onClick = {
                        expanded = false
                        onAccount(a.id)
                    })
                }
            }
        }
        val login = days.lastOrNull()?.values?.get("login")
        HeaderCount(stringResource(R.string.dashboard_login_total), login?.let { archiveDays(it) }.orDash())
        Spacer(Modifier.width(if (wide) 22.dp else 12.dp))
        HeaderCount(stringResource(R.string.archive_recorded), archiveDays(days.size.toLong()))
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (wide) 58.dp else 48.dp).padding(end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onBack, Modifier.size(40.dp)) {
            Icon(Icons.AutoMirrored.Default.ArrowBack, stringResource(R.string.navigate_back))
        }
        Text(
            stringResource(R.string.archive_title),
            if (wide) Modifier.padding(start = 6.dp, end = 24.dp) else Modifier.weight(1f),
            style = if (wide) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge,
        )
        if (wide) {
            profile()
            Spacer(Modifier.width(12.dp))
        }
        IconButton(onRefresh, Modifier.size(40.dp)) {
            Icon(Icons.Default.Refresh, stringResource(R.string.archive_refresh))
        }
        IconButton(onSettings, Modifier.size(40.dp)) {
            Icon(Icons.Default.Settings, stringResource(R.string.archive_storage))
        }
    }
    if (!wide) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = profile,
        )
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun HeaderCount(label: String, value: String) {
    Column(horizontalAlignment = Alignment.End) {
        ArchiveCaption(label)
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun archiveDays(value: Long) =
    pluralStringResource(R.plurals.dashboard_login_days, value.toInt(), value.grouped())

@Composable
private fun ArchiveReport(
    wide: Boolean,
    height: Dp,
    days: List<ArchiveDay>,
    names: GameNameMap,
    onDetail: (ArchiveDetail, String?, String?) -> Unit,
) {
    var band by rememberSaveable { mutableStateOf(ArchiveBand.Account) }
    var metric by rememberSaveable { mutableStateOf(band.initial) }
    var period by rememberSaveable { mutableStateOf(30) }
    var interval by rememberSaveable { mutableStateOf(Interval.Day) }
    var changes by rememberSaveable { mutableStateOf(false) }
    var custom by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var chosen by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val data = remember(days, names, period, custom) {
        val end = checkNotNull(GameDate.epochDay(days.last().date))
        val from = when (period) {
            -1 -> custom.first()
            0 -> null
            else -> GameDate.ofEpochDay(end - period + 1)
        }
        ArchiveWindow(days, from, custom.lastOrNull().takeIf { period == -1 }, names)
    }
    val needsItems = band == ArchiveBand.Inventory || chosen.any { it.startsWith("i") || it.startsWith("c") }
    val needsBonds = band == ArchiveBand.Bond || chosen.any(::isBondMetric)
    val part = when {
        needsItems && needsBonds -> ArchiveDetail.Both
        needsItems -> ArchiveDetail.Items
        needsBonds -> ArchiveDetail.Bonds
        else -> ArchiveDetail.Summary
    }
    LaunchedEffect(part, data.baseline, data.to, period) {
        onDetail(
            part,
            if (period == 0) null else data.baseline,
            if (period == 0) null else GameDate.ofEpochDay(data.to),
        )
    }
    var expandedClass by rememberSaveable { mutableStateOf<String?>(null) }
    var folder by rememberSaveable { mutableStateOf<InventoryGroup?>(null) }
    var search by rememberSaveable { mutableStateOf<String?>(null) }
    val state = rememberLazyListState()
    val scope = rememberCoroutineScope()
    fun top() {
        scope.launch { state.scrollToItem(0) }
    }
    val comparing = chosen.isNotEmpty()
    val selection = chosen.ifEmpty { listOf(metric) }
    val picks = ArchivePicks(selection, comparing) { value, start ->
        val isClass = value.startsWith("b:")
        if (isClass) {
            val name = value.drop(2)
            expandedClass = if (!comparing && !start && expandedClass == name) null else name
        }
        metric = value
        when {
            comparing && value in chosen -> chosen = chosen - value
            comparing && chosen.size < 3 -> chosen = chosen + value
            start && !comparing -> chosen = listOf(value)
            !wide && !isClass && !comparing -> top()
        }
    }
    val tabs: @Composable () -> Unit = {
        val target = remember { BringIntoViewRequester() }
        LaunchedEffect(band, wide) { target.bringIntoView() }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("archive-bands")
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ArchiveBand.entries.forEach { b ->
                ArchiveButton(
                    stringResource(b.label),
                    band == b,
                    b.name,
                    if (band == b) Modifier.bringIntoViewRequester(target) else Modifier,
                    horizontalPadding = 24.dp,
                ) {
                    if (band != b) {
                        band = b
                        metric = b.initial
                        expandedClass = null
                        folder = null
                        search = null
                        state.requestScrollToItem(0)
                    }
                }
            }
        }
        if (comparing) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.archive_compare_count, chosen.size),
                    Modifier.weight(1f).padding(start = 4.dp),
                    style = MaterialTheme.typography.labelLarge,
                )
                if (!wide) {
                    TextButton(::top, Modifier.testTag("archive-show-chart")) {
                        Text(stringResource(R.string.archive_show_chart))
                    }
                }
                TextButton({ chosen = emptyList() }, Modifier.testTag("archive-exit-comparison")) {
                    Text(stringResource(R.string.archive_exit_comparison))
                }
            }
        }
    }
    val chart: @Composable () -> Unit = {
        Column {
            ArchiveDates(data, days, period, interval, { period = it }, { interval = it }) { a, b ->
                custom = listOf(a, b)
                period = -1
            }
            val showBonds = band == ArchiveBand.Bond
            if (showBonds) BondLedger(data, picks)
            val chartHeight = if (wide) {
                val controls = when {
                    showBonds -> 380.dp
                    !changes && selection.singleOrNull() == "recovery" -> 370.dp
                    else -> 265.dp
                }
                (height - controls - (if (comparing) 48.dp else 0.dp)).coerceIn(112.dp, 300.dp)
            } else if (height > 1000.dp) {
                235.dp
            } else {
                160.dp
            }
            ArchiveChart(
                data, names, selection, interval, changes, chartHeight,
                onRemove = if (comparing) { key -> chosen = chosen - key } else null,
                onDaily = { interval = Interval.Day },
                onChanges = { changes = it },
            )
        }
    }
    val catalog = if (band == ArchiveBand.Inventory) archiveCatalog(data, names) else emptyList()
    val list: LazyListScope.() -> Unit = {
        archiveRows(
            data, names, band, picks, expandedClass, catalog, folder, search,
            onFolder = {
                folder = it
                search = null
                state.requestScrollToItem(if (wide) 0 else 1)
            },
            onSearch = {
                search = it
                state.requestScrollToItem(if (wide) 0 else 1)
            },
        )
    }
    if (wide) {
        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier.widthIn(min = 300.dp).fillMaxWidth(.34f)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(horizontal = 10.dp).fillMaxHeight(),
            ) {
                tabs()
                LazyColumn(Modifier.weight(1f).testTag("archive-list"), state, content = list)
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) { chart() }
        }
    } else {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            tabs()
            LazyColumn(Modifier.weight(1f).testTag("archive-list"), state) {
                item("chart") { chart() }
                list()
            }
        }
    }
}

@Composable
private fun ArchiveDates(
    data: ArchiveWindow,
    days: List<ArchiveDay>,
    period: Int,
    interval: Interval,
    onPeriod: (Int) -> Unit,
    onInterval: (Interval) -> Unit,
    onCustom: (String, String) -> Unit,
) {
    val context = LocalContext.current
    val start = GameDate.ofEpochDay(data.from)
    val end = GameDate.ofEpochDay(data.to)
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    pending?.let { first ->
        DisposableEffect(first, context) {
            val initial = if (first.isEmpty()) start else maxOf(first, end)
            val (y, m, d) = initial.split('-').map(String::toInt)
            val dialog = DatePickerDialog(context, { _, year, month, day ->
                val date = "$year-" + (month + 1).toString().padStart(2, '0') + "-" + day.toString().padStart(2, '0')
                if (first.isEmpty()) {
                    pending = date
                } else {
                    pending = null
                    onCustom(first, date)
                }
            }, y, m - 1, d)
            dialog.setTitle(if (first.isEmpty()) R.string.archive_start else R.string.archive_end)
            dialog.setOnCancelListener { pending = null }
            dialog.datePicker.minDate = localDate(first.ifEmpty { days.first().date })
            dialog.datePicker.maxDate = localDate(days.last().date)
            dialog.show()
            onDispose { dialog.dismiss() }
        }
    }
    val periods = listOf(7, 30, 90, 0, -1).associateWith {
        when (it) {
            -1 -> stringResource(R.string.archive_custom)
            0 -> stringResource(R.string.capture_class_all)
            else -> archiveDays(it.toLong())
        }
    }
    val intervals = mapOf(
        Interval.Day to stringResource(R.string.archive_day),
        Interval.Week to stringResource(R.string.archive_week),
        Interval.Month to stringResource(R.string.archive_month),
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ArchiveMenu(period, periods, "period") { if (it == -1) pending = "" else onPeriod(it) }
        val finish = if (start.take(4) == end.take(4)) end.takeLast(5) else end
        Text(
            ("$start – $finish").replace('-', '.'),
            Modifier.weight(1f).clickable {
                pending = ""
            },
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall,
        )
        ArchiveMenu(interval, intervals, "interval", onInterval)
    }
}

private fun localDate(date: String): Long {
    val (y, m, d) = date.split('-').map(String::toInt)
    return GregorianCalendar(y, m - 1, d).timeInMillis
}

@Composable internal fun <T> ArchiveMenu(value: T, options: Map<T, String>, tag: String, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.heightIn(min = 40.dp).testTag("archive-$tag").clickable {
                open = true
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tag ==
                "period"
            ) {
                Icon(
                    Icons.Default.CalendarMonth,
                    null,
                    Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                options[value].orDash(),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp))
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { (k, v) ->
                DropdownMenuItem(text = { Text(v) }, modifier = Modifier.testTag("archive-$tag-$k"), onClick = {
                    open = false
                    onSelect(k)
                })
            }
        }
    }
}

@Composable internal fun RowScope.ArchiveButton(
    label: String,
    active: Boolean,
    tag: String,
    modifier: Modifier = Modifier.weight(1f),
    horizontalPadding: Dp = 0.dp,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        color = if (active) colors.primaryContainer else Color.Transparent,
        shape = MaterialTheme.shapes.small,
        border = if (active) null else BorderStroke(1.dp, colors.outlineVariant),
    ) {
        Box(
            Modifier.fillMaxWidth().heightIn(min = 36.dp).testTag("archive-$tag").semantics {
                selected = active
            }.clickable(onClick = onClick).padding(horizontal = horizontalPadding),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
            )
        }
    }
}

@Composable internal fun ArchiveCaption(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
internal fun String?.orDash() = this ?: "—"
internal fun Long?.formatted() = this?.grouped().orDash()

internal val ArchiveReportIcon by lazy {
    ImageVector.Builder("Archive", 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = addPathNodes(
            "M5.5 2A1.5 1.5 0 0 0 4 3.5v17A1.5 1.5 0 0 0 5.5 22h13a1.5 1.5 0 0 0 1.5-1.5V8l-6-6H5.5Z" +
                "M13 3.5V9h5.5L13 3.5ZM7 18v-4h2.25v4H7Zm3.875 0v-8h2.25v8h-2.25Zm3.875 0v-6H17v6h-2.25Z",
        ),
        pathFillType = PathFillType.EvenOdd,
        fill = SolidColor(Color.Black),
    ).build()
}
