package io.github.fate_grand_automata.ui.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.ui.OnResume
import io.github.fate_grand_automata.ui.WhileScreenVisible
import io.github.fate_grand_automata.util.grouped
import java.text.DateFormat
import java.util.Date

@Composable
internal fun HomeRunningEventsBlock(
    modifier: Modifier = Modifier,
    onOpenEvent: ((server: String, eventId: Int) -> Unit)? = null,
    vm: HomeBlocksViewModel = viewModel(),
) = WhileScreenVisible {
    OnResume(vm::refresh)
    val state by vm.events.collectAsStateWithLifecycle()
    RunningEventsBlockContent(state, onOpenEvent, modifier)
}

@Composable
internal fun RunningEventsBlockContent(
    state: HomeEventsState?,
    onOpenEvent: ((server: String, eventId: Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val columns = state?.columns.orEmpty()
    if (state == null || columns.isEmpty()) return
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    HomeSection(stringResource(R.string.home_block_events_title), modifier) {
        Column {
            val idle = columns.filter { it.running.isEmpty() && it.next == null }
            if (idle.size >= 2) {
                Text(
                    stringResource(R.string.home_block_no_running_event) + idle.joinToString("") { " · ${it.server}" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(
                        vertical = HomeRowPadding,
                    ).testTag("home-events-none-all"),
                )
            }
            columns.filterNot { idle.size >= 2 && it in idle }.forEach { column ->
                Column(Modifier.fillMaxWidth().testTag("home-events-column:${column.server}")) {
                    EventColumnContent(column, state.nowSeconds, format, state.progress, onOpenEvent)
                }
            }
        }
    }
}

@Composable
private fun ServerLabel(server: String) {
    Text(
        " · $server",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun EventColumnContent(
    column: EventColumn,
    now: Long,
    format: DateFormat,
    progress: List<AccountEventProgress>,
    onOpenEvent: ((String, Int) -> Unit)?,
) {
    if (column.running.isEmpty()) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = HomeRowPadding).testTag("home-events-none:${column.server}"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.home_block_no_running_event),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ServerLabel(column.server)
        }
        column.next?.let { NextEventRow(column.server, it, format) }
    }
    column.running.forEach { event ->
        Column(
            Modifier.fillMaxWidth()
                .testTag("home-event:${column.server}:${event.id}")
                .let { base -> onOpenEvent?.let { open -> base.clickable { open(column.server, event.id) } } ?: base }
                .padding(vertical = HomeRowPadding),
        ) {
            Text(event.name, style = MaterialTheme.typography.bodyMedium)
            Text(
                timeLeftText(timeLeft(event.endedAt, now)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("home-event-left:${event.id}"),
            )
            EventProgressContent(column.server, event.id, eventProgressLine(column.server, event.id, progress))
            eventRouletteLine(column.server, event.id, progress)?.let {
                EventRouletteContent(column.server, event.id, it)
            }
        }
    }
}

@Composable
private fun EventProgressContent(server: String, eventId: Int, line: EventProgressLine) {
    when (line) {
        EventProgressLine.None, EventProgressLine.NoRecord -> Unit

        is EventProgressLine.Record -> Column(
            Modifier.fillMaxWidth().padding(top = 4.dp).testTag("home-event-progress:$server:$eventId"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (line.max != null) {
                        stringResource(R.string.home_event_points, line.points.grouped(), line.max.grouped())
                    } else {
                        stringResource(R.string.home_event_points_only, line.points.grouped())
                    },
                    Modifier.testTag("home-event-points:$server:$eventId"),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    softWrap = false,
                )
                if (line.accountName != null) {
                    Text(
                        line.accountName,
                        Modifier.weight(1f).testTag("home-event-account:$server:$eventId"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                line.percent?.let {
                    Text(
                        stringResource(R.string.home_event_percent, it),
                        Modifier.testTag("home-event-percent:$server:$eventId"),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            line.fraction?.let {
                LinearProgressIndicator(
                    progress = { it },
                    modifier = Modifier.fillMaxWidth().height(4.dp).testTag("home-event-bar:$server:$eventId"),
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            }
        }
    }
}

@Composable
private fun EventRouletteContent(server: String, eventId: Int, line: EventRouletteLine) {
    Row(
        Modifier.fillMaxWidth().padding(top = 4.dp).testTag("home-event-roulette:$server:$eventId"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(
                R.string.event_progress_box_total,
                line.box,
                line.drawn.toLong().grouped(),
                line.size.toLong().grouped(),
            ),
            Modifier.testTag("home-event-roulette-total:$server:$eventId"),
            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
            maxLines = 1,
            softWrap = false,
        )
        if (line.accountName != null) {
            Text(
                line.accountName,
                Modifier.weight(1f).testTag("home-event-roulette-account:$server:$eventId"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun NextEventRow(server: String, event: BasicEvent, format: DateFormat) {
    Column(Modifier.fillMaxWidth().padding(vertical = HomeRowPadding).testTag("home-next-event:$server")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.home_block_next_event),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ServerLabel(server)
        }
        Text(event.name, style = MaterialTheme.typography.bodyMedium)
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
