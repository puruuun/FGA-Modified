package io.github.fate_grand_automata.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.ui.OnResume
import java.text.DateFormat
import java.util.Date

@Composable
internal fun HomeRunningEventsBlock(
    modifier: Modifier = Modifier,
    onOpenEvent: (server: String, eventId: Int) -> Unit = { _, _ -> },
    vm: HomeBlocksViewModel = viewModel(),
) {
    OnResume(vm::refresh)
    val state by vm.events.collectAsState()
    RunningEventsBlockContent(state, onOpenEvent, modifier)
}

@Composable
internal fun RunningEventsBlockContent(
    state: HomeEventsState?,
    onOpenEvent: (server: String, eventId: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val columns = state?.columns.orEmpty()
    if (state == null || columns.isEmpty()) return
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.home_block_events_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            columns.forEach { column ->
                Card(
                    Modifier.weight(1f).testTag("home-events-column:${column.server}"),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    EventColumnContent(column, state.nowSeconds, format, onOpenEvent)
                }
            }
            if (columns.size == 1) {
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun EventColumnContent(
    column: EventColumn,
    now: Long,
    format: DateFormat,
    onOpenEvent: (String, Int) -> Unit,
) {
    Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (column.running.isEmpty()) {
            Text(
                stringResource(R.string.home_block_no_running_event),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("home-events-none:${column.server}"),
            )
            column.next?.let { NextEventRow(column.server, it, format) }
        }
        column.running.forEach { event ->
            Column(
                Modifier.fillMaxWidth()
                    .testTag("home-event:${column.server}:${event.id}")
                    .clickable { onOpenEvent(column.server, event.id) },
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(event.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(
                    stringResource(
                        R.string.home_block_period,
                        format.format(Date(event.startedAt * 1000)),
                        format.format(Date(event.endedAt * 1000)),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    timeLeftText(timeLeft(event.endedAt, now)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("home-event-left:${event.id}"),
                )
            }
        }
    }
}

@Composable
private fun NextEventRow(server: String, event: BasicEvent, format: DateFormat) {
    Column(
        Modifier.fillMaxWidth().testTag("home-next-event:$server"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            stringResource(R.string.home_block_next_event),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(event.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        Text(
            stringResource(R.string.home_block_next_event_starts, format.format(Date(event.startedAt * 1000))),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun timeLeftText(left: TimeLeft): String {
    if (left.underOneHour) return stringResource(R.string.home_block_time_left_under_hour)
    val parts = buildList {
        if (left.days > 0) add(pluralStringResource(R.plurals.home_block_days, left.days, left.days))
        if (left.hours > 0) add(pluralStringResource(R.plurals.home_block_hours, left.hours, left.hours))
    }
    return stringResource(R.string.home_block_time_left, parts.joinToString(" "))
}
