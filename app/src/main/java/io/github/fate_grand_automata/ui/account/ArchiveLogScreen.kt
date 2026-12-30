package io.github.fate_grand_automata.ui.account

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.OutsideLogDetail
import io.github.fate_grand_automata.capture.OutsideLogEntry
import io.github.fate_grand_automata.capture.archive.ArchiveLogs
import io.github.fate_grand_automata.capture.archive.ArchiveOwner
import io.github.fate_grand_automata.capture.archive.ArchiveRecord
import io.github.fate_grand_automata.capture.archive.ArchiveService
import io.github.fate_grand_automata.scripts.capture.OutsidePeriod
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.Heading
import io.github.fate_grand_automata.ui.log.BattleLogDetail
import java.text.DateFormat
import java.util.Date

@Composable
internal fun ArchiveLogScreen(
    service: ArchiveService,
    owner: ArchiveOwner,
    account: CaptureAccount,
    names: GameNameMap,
    warning: String?,
    close: () -> Unit,
) {
    var date by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var page by remember(date) { mutableStateOf<ArchiveLogs?>(null) }
    LaunchedEffect(date) { page = service.logs(owner, date) }
    val back = {
        when {
            selected != null -> selected = null
            date != null -> date = null
            else -> close()
        }
    }
    BackHandler(onBack = back)
    val logs = page
    val chosen = logs?.records?.firstOrNull { it.key == selected }
    if (chosen != null) {
        ArchiveLogDetail(chosen, account, names, back)
        return
    }
    CappedWidth {
        Column(Modifier.fillMaxSize()) {
            Heading(
                date?.let { stringResource(R.string.archive_log_date, it) } ?: stringResource(R.string.archive_logs),
                leading = {
                    IconButton(onClick = back) {
                        Icon(Icons.AutoMirrored.Default.ArrowBack, stringResource(R.string.navigate_back))
                    }
                },
            )
            warning?.let { Text(it, Modifier.padding(16.dp)) }
            if (logs == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                if (logs.damaged) Text(stringResource(R.string.archive_damaged), Modifier.padding(16.dp))
                if (!logs.damaged && logs.records.isEmpty() && logs.dates.isEmpty()) {
                    Text(stringResource(R.string.archive_logs_empty), Modifier.padding(16.dp))
                }
                LazyColumn(Modifier.weight(1f)) {
                    items(logs.dates, key = { it }) { day ->
                        ListItem(modifier = Modifier.clickable { date = day }) { Text(day) }
                        HorizontalDivider()
                    }
                    items(logs.records, key = { it.key }) { record ->
                        val title = if (record.run != null) {
                            R.string.battle_log_detail
                        } else {
                            R.string.capture_outside_title
                        }
                        ListItem(
                            supportingContent = {
                                Text(DateFormat.getDateTimeInstance().format(Date(record.stamp)))
                            },
                            modifier = Modifier.clickable { selected = record.key },
                        ) { Text(stringResource(title)) }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun ArchiveLogDetail(record: ArchiveRecord, account: CaptureAccount, names: GameNameMap, back: () -> Unit) {
    record.run?.let { run ->
        val entry = BattleLogEntry(
            id = record.key,
            endedAt = run.endedAt,
            configName = stringResource(R.string.archive_logs),
            reasonKey = "archive",
            reasonText = "—",
            timesRan = run.timesRan,
            runLimit = run.runLimit,
            timesRefilled = run.refills,
            refillLimit = run.refillLimit,
            ceDropCount = run.ceDrops,
            wipeWithdrawCount = run.wipes,
            turnLimitRetreatCount = run.retreats,
            totalTime = run.endedAt - run.startedAt,
            averageTimePerRun = run.averageTime,
            minTurnsPerRun = run.minTurns,
            averageTurnsPerRun = run.avgTurns,
            maxTurnsPerRun = run.maxTurns,
            materials = run.materials,
            bond = run.bond,
            refillEnabled = run.refillEnabled,
            gains = run.gains?.summarized(),
            accountId = account.id,
            accountName = account.displayName,
        )
        BattleLogDetail(entry, back, names) { run.gains?.battles?.takeIf { it.isNotEmpty() } }
    }
    record.outside?.let { outside ->
        val period = OutsidePeriod(
            account.id,
            outside.startedAt,
            outside.endedAt,
            outside.sources,
            outside.total,
            outside.fruitUsed,
            outside.logins,
        )
        val entry = OutsideLogEntry(
            record.key,
            account.id,
            account.displayName,
            outside.startedAt,
            outside.endedAt,
            period,
        )
        OutsideLogDetail(entry, back, names)
    }
}
