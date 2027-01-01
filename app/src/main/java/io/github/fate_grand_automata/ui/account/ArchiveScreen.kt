package io.github.fate_grand_automata.ui.account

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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalDensity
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.GameDate
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.InventoryGroup
import io.github.fate_grand_automata.capture.archive.ArchiveDay
import io.github.fate_grand_automata.capture.archive.ArchiveDetail
import io.github.fate_grand_automata.util.grouped
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal enum class ArchiveBand(val label: Int, val initial: String) {
    Account(R.string.dashboard_overview_account, "bond"),
    Wallet(R.string.dashboard_overview_resources, "2"),
    Bond(R.string.archive_bond, "bond"),
    Inventory(R.string.dashboard_nav_items, "mats"),
}

@Composable
internal fun ArchiveContent(
    accounts: List<GrowthAccount>,
    account: GrowthAccount,
    days: List<ArchiveDay>,
    names: GameNameMap,
    loading: Boolean,
    onAccount: (String) -> Unit,
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
    onBack: () -> Unit,
    onDetail: (ArchiveDetail, String?, String?) -> Unit,
    notice: String? = null,
    missingBondDates: List<String> = emptyList(),
) {
    key(account.key) {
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
                    ArchiveReport(wide, this@BoxWithConstraints.maxHeight, days, names, missingBondDates, onDetail)
                }
            }
        }
    }
}

@Composable
private fun ArchiveHeader(
    wide: Boolean,
    accounts: List<GrowthAccount>,
    account: GrowthAccount,
    days: List<ArchiveDay>,
    onAccount: (String) -> Unit,
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
    onBack: () -> Unit,
) {
    val profile: @Composable RowScope.() -> Unit = {
        var expanded by remember { mutableStateOf(false) }
        val multi = accounts.size > 1
        val level = "Lv " + (days.lastOrNull()?.values?.get("level") ?: account.level ?: "—")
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
            ArchiveCaption(account.server)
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
                            val duplicate = accounts.any {
                                it.owner != a.owner && it.server == a.server &&
                                    it.displayName == a.displayName
                            }
                            val suffix = if (duplicate) " · " + a.owner.code.takeLast(6) else ""
                            ArchiveCaption("Lv " + (a.level ?: "—") + " · " + a.server + suffix)
                        }
                    }, onClick = {
                        expanded = false
                        onAccount(a.key)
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
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Normal)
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
    missingBondDates: List<String>,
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
    val needsBondDetails = remember(data, missingBondDates) {
        val end = GameDate.ofEpochDay(data.to)
        missingBondDates.any { it in data.baseline..end }
    }
    val needsBonds = band == ArchiveBand.Bond ||
        (needsBondDetails && (band == ArchiveBand.Account || chosen.any(::isBondMetric))) ||
        chosen.any { it != "bond" && it != "rankSum" && isBondMetric(it) }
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
    var expandedExtra by rememberSaveable { mutableStateOf<String?>(null) }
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
            if (name.startsWith("extra:")) {
                expandedExtra = if (!comparing && !start && expandedExtra == name) null else name
                expandedClass = null
            } else {
                expandedExtra = extraGroupOf(name)?.archiveKey
                expandedClass = if (!comparing && !start && expandedClass == name) null else name
            }
        }
        metric = value
        when {
            comparing && value in chosen -> chosen = chosen - value
            comparing -> chosen = chosen + value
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
                        expandedExtra = null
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
            val showBonds =
                !comparing &&
                    (metric == "bond" || metric == "rankSum" || metric.startsWith("b:") || metric.startsWith("r:"))
            if (showBonds) {
                BondLedger(
                    data,
                    ArchivePicks(selection, false) { key, start ->
                        metric = key
                        if (start) chosen = listOf(key)
                    },
                    metric,
                )
            }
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
                showBondLedger = showBonds,
                onRemove = if (comparing) { key -> chosen = chosen - key } else null,
                onDaily = { interval = Interval.Day },
                onChanges = { changes = it },
            )
        }
    }
    val catalog = if (band == ArchiveBand.Inventory) archiveCatalog(data, names) else emptyList()
    val list: LazyListScope.() -> Unit = {
        archiveRows(
            data, names, band, period, picks, expandedClass, expandedExtra, catalog, folder, search,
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
    val start = GameDate.ofEpochDay(data.from)
    val end = GameDate.ofEpochDay(data.to)
    var showPeriod by rememberSaveable { mutableStateOf(false) }
    val periods = listOf(7, 30, 90, 0, -1).associateWith {
        when (it) {
            -1 -> stringResource(R.string.archive_custom)
            0 -> stringResource(R.string.capture_class_all)
            else -> archiveDays(it.toLong())
        }
    }
    if (showPeriod) {
        ArchivePeriodDialog(
            checkNotNull(GameDate.epochDay(days.first().date)),
            checkNotNull(GameDate.epochDay(days.last().date)),
            data.from,
            data.to,
            period,
            periods,
            onDismiss = { showPeriod = false },
        ) { size, first, last ->
            if (size < 0) onCustom(GameDate.ofEpochDay(first), GameDate.ofEpochDay(last)) else onPeriod(size)
            showPeriod = false
        }
    }
    val intervals = mapOf(
        Interval.Day to stringResource(R.string.archive_day),
        Interval.Week to stringResource(R.string.archive_week),
        Interval.Month to stringResource(R.string.archive_month),
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        ArchiveMenu(period, periods, "period") { if (it == -1) showPeriod = true else onPeriod(it) }
        val finish = if (start.take(4) == end.take(4)) end.takeLast(5) else end
        Text(
            ("$start – $finish").replace('-', '.'),
            Modifier.weight(1f).testTag("archive-range-open").clickable {
                showPeriod = true
            },
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall,
        )
        ArchiveMenu(interval, intervals, "interval", onInterval)
    }
}

@Composable
private fun ArchivePeriodDialog(
    minimum: Long,
    maximum: Long,
    first: Long,
    last: Long,
    period: Int,
    options: Map<Int, String>,
    onDismiss: () -> Unit,
    onApply: (Int, Long, Long) -> Unit,
) {
    var from by rememberSaveable(minimum, maximum) { mutableStateOf(first) }
    var to by rememberSaveable(minimum, maximum) { mutableStateOf(last) }
    var preset by rememberSaveable(minimum, maximum) { mutableStateOf(period) }
    val colors = MaterialTheme.colorScheme
    fun day(epoch: Long) = GameDate.ofEpochDay(epoch).replace('-', '.')
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).widthIn(max = 500.dp).fillMaxWidth(),
            shape = MaterialTheme.shapes.extraLarge,
            color = colors.surface,
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.archive_custom),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        archiveDays(to - from + 1),
                        color = colors.primary,
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for ((length, text) in options) {
                            if (length < 0) continue
                            ArchiveButton(
                                text,
                                preset == length,
                                "range-$length",
                                Modifier,
                                horizontalPadding = 14.dp,
                            ) {
                                preset = length
                                to = maximum
                                from = if (length == 0) minimum else maxOf(minimum, maximum - length + 1)
                            }
                        }
                    }
                    val start: @Composable () -> Unit = {
                        ArchiveDayControl(
                            stringResource(R.string.archive_start),
                            "start",
                            day(from),
                            from > minimum,
                            from < to,
                        ) {
                            from = (from + it).coerceIn(minimum, to)
                            preset = -1
                        }
                    }
                    val end: @Composable () -> Unit = {
                        ArchiveDayControl(
                            stringResource(R.string.archive_end),
                            "end",
                            day(to),
                            to > from,
                            to < maximum,
                        ) {
                            to = (to + it).coerceIn(from, maximum)
                            preset = -1
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        if (maxWidth >= 388.dp && LocalDensity.current.fontScale <= 1.2f) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Box(Modifier.weight(1f)) { start() }
                                Box(Modifier.weight(1f)) { end() }
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                start()
                                end()
                            }
                        }
                    }
                    if (maximum > minimum) {
                        val span = (maximum - minimum).toInt()
                        RangeSlider(
                            value = (from - minimum).toFloat()..(to - minimum).toFloat(),
                            onValueChange = { bounds ->
                                from = (minimum + bounds.start.roundToInt()).coerceIn(minimum, maximum)
                                to = (minimum + bounds.endInclusive.roundToInt()).coerceIn(from, maximum)
                                preset = -1
                            },
                            valueRange = 0f..span.toFloat(),
                            steps = if (span <= 31) span - 1 else 0,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("archive-range-slider"),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            ArchiveCaption(day(minimum))
                            ArchiveCaption(day(maximum))
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag("archive-range-cancel")) {
                        Text(stringResource(android.R.string.cancel))
                    }
                    Button(onClick = {
                        onApply(preset, from, to)
                    }, modifier = Modifier.testTag("archive-range-apply")) {
                        Text(stringResource(R.string.capture_log_apply))
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchiveDayControl(
    title: String,
    tag: String,
    date: String,
    previous: Boolean,
    next: Boolean,
    onStep: (Int) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ArchiveCaption(title)
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ onStep(-1) }, Modifier.size(40.dp).testTag("archive-$tag-back"), enabled = previous) {
                    Icon(Icons.AutoMirrored.Default.KeyboardArrowLeft, title + " −1")
                }
                Text(
                    date,
                    Modifier.weight(1f).testTag("archive-$tag-date"),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyMedium,
                )
                IconButton({ onStep(1) }, Modifier.size(40.dp).testTag("archive-$tag-forward"), enabled = next) {
                    Icon(Icons.AutoMirrored.Default.KeyboardArrowRight, title + " +1")
                }
            }
        }
    }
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
