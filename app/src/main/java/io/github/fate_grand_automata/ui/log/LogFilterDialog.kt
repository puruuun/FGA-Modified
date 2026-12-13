package io.github.fate_grand_automata.ui.log

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.CaptureLogItem
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.prefs.core.LogRetentionPrefsCore
import io.github.fate_grand_automata.ui.PlayerNameText
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@Composable
internal fun timeFilterLabel(time: LogTimeFilter): String = stringResource(
    when (time) {
        LogTimeFilter.Today -> R.string.capture_log_today
        LogTimeFilter.Week -> R.string.capture_log_week
        LogTimeFilter.Month -> R.string.capture_log_month
        LogTimeFilter.All -> R.string.capture_log_all_time
        LogTimeFilter.Custom -> R.string.capture_log_custom_range
    },
)

@Composable
internal fun sourceFilterLabel(source: LogSourceFilter): String = stringResource(
    when (source) {
        LogSourceFilter.Script -> R.string.capture_source_script
        LogSourceFilter.GiftBox -> R.string.capture_source_gift_box
        LogSourceFilter.Shop -> R.string.capture_source_shop
        LogSourceFilter.Summon -> R.string.capture_source_summon
        LogSourceFilter.Lottery -> R.string.capture_source_lottery
        LogSourceFilter.Enhancement -> R.string.capture_source_enhancement
        LogSourceFilter.ApRecovery -> R.string.capture_source_ap_recovery
        LogSourceFilter.ManualQuest -> R.string.capture_source_manual_quest
        LogSourceFilter.Missions -> R.string.capture_source_missions
        LogSourceFilter.Login -> R.string.capture_source_login
        LogSourceFilter.Other -> R.string.capture_source_other
    },
)

@Composable
internal fun resourceLabel(key: String, names: GameNameMap): String =
    resourceName(key.substringBefore(':').toInt(), key.substringAfter(':').toLong(), names)

internal fun customRangeLabel(start: Long?, end: Long?, locale: Locale = Locale.getDefault()): String {
    if (start == null || end == null) return ""
    val format = DateFormat.getDateInstance(DateFormat.SHORT, locale)
    return listOf(start, end).joinToString(" – ") { format.format(Date(pickerDateInZone(it, TimeZone.getDefault()))) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LogFilterDialog(
    time: LogTimeFilter,
    resources: Set<String>,
    start: Long?,
    end: Long?,
    retention: Int,
    battleCount: Int,
    outsideCount: Int,
    entries: List<CaptureLogItem>,
    names: GameNameMap,
    profile: String?,
    onDismiss: () -> Unit,
    onApply: (LogTimeFilter, Set<String>, Long?, Long?, Int, String?, LogSourceFilter?) -> Unit,
    source: LogSourceFilter? = null,
    dayView: Boolean = false,
    onViewApply: (Boolean) -> Unit = {},
) {
    var draftTime by rememberSaveable { mutableStateOf(time) }
    var draftResources by rememberSaveable(stateSaver = LogResourceSetSaver) { mutableStateOf(resources) }
    var draftProfile by rememberSaveable { mutableStateOf(profile) }
    var draftDayView by rememberSaveable { mutableStateOf(dayView) }
    var draftSource by rememberSaveable { mutableStateOf(source) }
    var draftStart by rememberSaveable { mutableStateOf(start) }
    var draftEnd by rememberSaveable { mutableStateOf(end) }
    var draftRetention by rememberSaveable { mutableStateOf(retention) }
    var query by rememberSaveable { mutableStateOf("") }
    var picker by rememberSaveable { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    val profiles = logProfiles(entries)
    val hasNoProfile = hasLogWithoutProfile(entries)
    val activeProfile = availableLogProfile(draftProfile, profiles, hasNoProfile)
    val availableResources = logResources(
        filterCaptureLogs(
            entries,
            draftTime,
            emptySet(),
            System.currentTimeMillis(),
            customStart = draftStart,
            customEnd = draftEnd,
            profile = activeProfile,
            source = draftSource,
        ),
    )
    val activeResources = availableLogResources(draftResources, availableResources)
    val d = LogFilterState.DEFAULT
    val atDefaults = draftTime == d.time && draftStart == d.start && draftEnd == d.end && activeProfile == d.profile &&
        draftSource == d.source && activeResources == d.resources && query.isEmpty()
    val reset = {
        draftTime = d.time
        draftResources = d.resources
        draftProfile = d.profile
        draftSource = d.source
        draftStart = d.start
        draftEnd = d.end
        query = ""
    }
    val apply = {
        onViewApply(draftDayView)
        onApply(
            draftTime,
            activeResources,
            draftStart,
            draftEnd,
            draftRetention,
            activeProfile,
            draftSource,
        )
    }
    val screen = LocalConfiguration.current
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.width(minOf(screen.screenWidthDp * 0.9f, 900f).dp)
            .heightIn(max = (screen.screenHeightDp * 0.9f).dp).testTag("log-filter-dialog"),
        title = { Text(stringResource(R.string.capture_log_filter)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.capture_log_view), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = !draftDayView,
                        onClick = { draftDayView = false },
                        modifier = Modifier.testTag("log-view-record"),
                        label = {
                            Text(stringResource(R.string.capture_log_view_record))
                        },
                    )
                    FilterChip(
                        selected = draftDayView,
                        onClick = { draftDayView = true },
                        modifier = Modifier.testTag("log-view-day"),
                        label = {
                            Text(stringResource(R.string.capture_log_view_day))
                        },
                    )
                }
                Text(stringResource(R.string.capture_log_date), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    LogTimeFilter.entries.forEach { value ->
                        FilterChip(selected = draftTime == value, onClick = {
                            if (value == LogTimeFilter.Custom) picker = true else draftTime = value
                        }, modifier = Modifier.testTag("log-filter-time:$value"), label = {
                            Text(timeFilterLabel(value))
                        })
                    }
                }
                if (draftTime == LogTimeFilter.Custom) {
                    Text(
                        customRangeLabel(draftStart, draftEnd),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Text(stringResource(R.string.capture_log_profile), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = activeProfile == null,
                        onClick = { draftProfile = null },
                        modifier = Modifier.testTag("log-filter-profile:all"),
                        label = { Text(stringResource(R.string.capture_log_all_profiles)) },
                    )
                    profiles.forEach { (id, name) ->
                        FilterChip(
                            selected = activeProfile == id,
                            onClick = { draftProfile = id },
                            modifier = Modifier.testTag("log-filter-profile:$id"),
                            label = {
                                PlayerNameText(
                                    name,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    background = if (activeProfile == id) {
                                        MaterialTheme.colorScheme.secondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                )
                            },
                        )
                    }
                    if (hasNoProfile) {
                        FilterChip(
                            selected = activeProfile == NO_LOG_PROFILE,
                            onClick = { draftProfile = NO_LOG_PROFILE },
                            modifier = Modifier.testTag("log-filter-profile:none"),
                            label = { Text(stringResource(R.string.capture_log_no_profile)) },
                        )
                    }
                }
                Text(stringResource(R.string.capture_log_source), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = draftSource == null,
                        onClick = { draftSource = null },
                        modifier = Modifier.testTag("log-filter-source:all"),
                        label = { Text(stringResource(R.string.capture_log_all_sources)) },
                    )
                    LogSourceFilter.entries.forEach { value ->
                        FilterChip(
                            selected = draftSource == value,
                            onClick = { draftSource = value },
                            modifier = Modifier.testTag("log-filter-source:$value"),
                            label = { Text(sourceFilterLabel(value)) },
                        )
                    }
                }
                Text(stringResource(R.string.capture_log_resource), style = MaterialTheme.typography.titleSmall)
                val labels = availableResources.map { it to resourceLabel(it, names) }.sortedBy { it.second }
                OutlinedTextField(
                    query,
                    { query = it },
                    Modifier.fillMaxWidth().testTag("log-filter-search"),
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.capture_log_resource_search)) },
                )
                val shown = labels.filter { (key, label) ->
                    key in activeResources || label.contains(query.trim(), ignoreCase = true)
                }
                Column(
                    Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState()).testTag(
                        "log-filter-resources",
                    ),
                ) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilterChip(
                            selected = activeResources.isEmpty(),
                            onClick = { draftResources = emptySet() },
                            modifier = Modifier.testTag("log-filter-resource:all"),
                            label = { Text(stringResource(R.string.capture_log_all_resources)) },
                        )
                        shown.forEach { (key, label) ->
                            FilterChip(
                                selected = key in activeResources,
                                onClick = {
                                    draftResources =
                                        if (key in activeResources) activeResources - key else activeResources + key
                                },
                                modifier = Modifier.testTag("log-filter-resource:$key"),
                                label = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        ResourceIcon(
                                            key.substringBefore(':').toInt(),
                                            key.substringAfter(':').toLong(),
                                            names,
                                        )
                                        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                },
                            )
                        }
                    }
                }
                Text(stringResource(R.string.capture_log_retention), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    LogRetentionPrefsCore.choices.forEach { limit ->
                        FilterChip(
                            selected = draftRetention == limit,
                            onClick = { draftRetention = limit },
                            label = { Text("$limit") },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (draftRetention < retention && (battleCount > draftRetention || outsideCount > draftRetention)) {
                    confirm =
                        true
                } else {
                    apply()
                }
            }) { Text(stringResource(R.string.capture_log_apply)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = reset, enabled = !atDefaults, modifier = Modifier.testTag("log-filter-reset")) {
                    Text(stringResource(R.string.capture_log_reset_filters))
                }
                TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
            }
        },
    )
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.capture_log_retention)) },
            text = { Text(stringResource(R.string.capture_log_retention_confirm, draftRetention)) },
            confirmButton = { TextButton(onClick = apply) { Text(stringResource(R.string.capture_log_apply)) } },
            dismissButton = {
                TextButton(onClick = { confirm = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
    if (picker) {
        val state = rememberDateRangePickerState(
            initialSelectedStartDateMillis = draftStart,
            initialSelectedEndDateMillis = draftEnd,
        )
        BasicAlertDialog(
            onDismissRequest = { picker = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.width(
                minOf(600, maxOf(360, screen.screenWidthDp - 32), screen.screenWidthDp).dp,
            ).testTag("log-date-range-dialog"),
        ) {
            Surface(
                shape = DatePickerDefaults.shape,
                tonalElevation = DatePickerDefaults.TonalElevation,
                color = DatePickerDefaults.colors().containerColor,
            ) {
                Column {
                    DateRangePicker(
                        state,
                        Modifier.fillMaxWidth()
                            .heightIn(max = (screen.screenHeightDp * 0.7f).coerceAtMost(500f).dp)
                            .testTag("log-date-range-picker"),
                        headline = {
                            Text(
                                customRangeLabel(
                                    state.selectedStartDateMillis,
                                    state.selectedEndDateMillis,
                                    screen.locales[0],
                                )
                                    .ifEmpty { stringResource(R.string.capture_log_custom_range) },
                                Modifier.padding(horizontal = 16.dp).testTag("log-date-range-headline"),
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        showModeToggle = true,
                    )
                    Row(Modifier.align(Alignment.End).padding(end = 8.dp, bottom = 8.dp)) {
                        TextButton(onClick = { picker = false }) { Text(stringResource(android.R.string.cancel)) }
                        TextButton(
                            enabled = state.selectedStartDateMillis != null && state.selectedEndDateMillis != null,
                            onClick = {
                                draftStart = state.selectedStartDateMillis
                                draftEnd = state.selectedEndDateMillis
                                draftTime = LogTimeFilter.Custom
                                picker = false
                            },
                        ) { Text(stringResource(android.R.string.ok)) }
                    }
                }
            }
        }
    }
}
