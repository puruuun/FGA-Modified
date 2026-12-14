package io.github.fate_grand_automata.ui.account

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.scripts.event.EventKind
import io.github.fate_grand_automata.scripts.event.MissionState
import io.github.fate_grand_automata.scripts.event.PastEventDetail
import io.github.fate_grand_automata.scripts.event.PastEventRow
import io.github.fate_grand_automata.scripts.event.PastMissions
import io.github.fate_grand_automata.scripts.event.PastQuest
import java.text.DateFormat
import java.util.Date

internal const val PAST_EVENTS_LIST_TAG = "past-events-list"
internal const val PAST_EVENTS_LOADING_TAG = "past-events-loading"
internal const val PAST_EVENTS_EMPTY_TAG = "past-events-empty"
internal const val PAST_EVENTS_RUNNING_TAG = "past-events-running"
internal const val PAST_EVENTS_RETRY_TAG = "past-events-retry"
internal const val PAST_EVENTS_DETAIL_TAG = "past-events-detail"
internal const val PAST_EVENTS_BACK_TAG = "past-events-back"
internal const val PAST_EVENTS_NO_MISSION_RECORDS_TAG = "past-events-no-mission-records"
internal const val PAST_EVENTS_MISSIONS_TOGGLE_TAG = "past-events-missions-toggle"

internal fun pastEventTag(id: Int) = "past-event:$id"

internal fun pastEventRecordedTag(id: Int) = "past-event-recorded:$id"

internal fun pastMissionTag(id: Int) = "past-mission:$id"

internal fun pastQuestTag(id: Int) = "past-quest:$id"

@Composable
internal fun DashboardPastEventsSection(source: PastEventsSource, openEventProgress: (Int) -> Unit) {
    var selected by rememberSaveable { mutableIntStateOf(0) }
    if (selected > 0) {
        BackHandler { selected = 0 }
        PastEventDetailPane(source, selected) { selected = 0 }
    } else {
        PastEventsListPane(source, onOpen = { selected = it }, openEventProgress = openEventProgress)
    }
}

@Composable
private fun RetryBlock(onRetry: () -> Unit, tag: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.event_progress_failed), color = MaterialTheme.colorScheme.error)
        OutlinedButton(onClick = onRetry, modifier = Modifier.testTag(tag)) {
            Text(stringResource(R.string.event_progress_retry))
        }
    }
}

@Composable
private fun KindTags(kinds: List<EventKind>?) {
    val tags = kinds.orEmpty()
    if (tags.isEmpty()) return
    val labels = tags.map {
        stringResource(
            when (it) {
                EventKind.Mission -> R.string.event_kind_mission
                EventKind.Point -> R.string.event_kind_point
                EventKind.Lottery -> R.string.event_kind_lottery
            },
        )
    }
    Text(
        labels.joinToString(" · "),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

private val dateFormat: DateFormat get() = DateFormat.getDateInstance(DateFormat.MEDIUM)

private fun dateOf(epochSeconds: Long): String = dateFormat.format(Date(epochSeconds * 1000))

@Composable
private fun PastEventsListPane(source: PastEventsSource, onOpen: (Int) -> Unit, openEventProgress: (Int) -> Unit) {
    val state by remember(source) { source.list }.collectAsStateWithLifecycle(PastEventsListState.Loading)
    Column(Modifier.fillMaxWidth().testTag(PAST_EVENTS_LIST_TAG), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.dashboard_nav_past_events), style = MaterialTheme.typography.titleMedium)
        when (val s = state) {
            PastEventsListState.Loading -> Text(
                stringResource(R.string.event_missions_loading),
                Modifier.testTag(PAST_EVENTS_LOADING_TAG),
            )

            PastEventsListState.Failed -> RetryBlock(source.retry, PAST_EVENTS_RETRY_TAG)

            is PastEventsListState.Ready -> {
                if (s.cacheOnly) {
                    Text(
                        stringResource(R.string.event_missions_notice_cache),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (s.running.isNotEmpty()) {
                    Card(
                        Modifier.fillMaxWidth().testTag(PAST_EVENTS_RUNNING_TAG).clickable {
                            openEventProgress(s.running.singleOrNull()?.id ?: 0)
                        },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Text(
                            stringResource(R.string.past_events_running, s.running.size),
                            Modifier.padding(12.dp),
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                if (s.rows.isEmpty() && s.running.isEmpty()) {
                    Text(stringResource(R.string.past_events_empty), Modifier.testTag(PAST_EVENTS_EMPTY_TAG))
                }
                s.rows.forEach { row -> PastEventRowCard(row, onOpen) }
            }
        }
    }
}

@Composable
internal fun PastEventRowCard(row: PastEventRow, onOpen: (Int) -> Unit) {
    Card(
        Modifier.fillMaxWidth().testTag(pastEventTag(row.eventId)).clickable { onOpen(row.eventId) },
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Text(
                stringResource(R.string.home_block_period, dateOf(row.startedAt), dateOf(row.endedAt)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            row.joinedAt?.takeIf { it <= row.endedAt }?.let { recorded ->
                Text(
                    stringResource(R.string.past_events_recorded, dateOf(recorded)),
                    Modifier.testTag(pastEventRecordedTag(row.eventId)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            KindTags(row.kinds)
        }
    }
}

@Composable
private fun PastEventDetailPane(source: PastEventsSource, eventId: Int, onBack: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    val state by produceState<PastEventDetailState>(PastEventDetailState.Loading, source, eventId, attempt) {
        value = PastEventDetailState.Loading
        value = source.detail(eventId)
    }
    Column(Modifier.fillMaxWidth().testTag(PAST_EVENTS_DETAIL_TAG), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = onBack, modifier = Modifier.testTag(PAST_EVENTS_BACK_TAG)) {
            Text(stringResource(R.string.event_progress_back_to_list))
        }
        when (val s = state) {
            PastEventDetailState.Loading -> Text(
                stringResource(R.string.event_missions_loading),
                Modifier.testTag(PAST_EVENTS_LOADING_TAG),
            )

            is PastEventDetailState.Failed -> {
                if (s.scriptRunning) {
                    Text(
                        stringResource(R.string.event_missions_notice_cache),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                RetryBlock({ attempt++ }, PAST_EVENTS_RETRY_TAG)
            }

            is PastEventDetailState.Ready -> PastEventDetailContent(s.detail, s.questsIncomplete)
        }
    }
}

@Composable
internal fun PastEventDetailContent(detail: PastEventDetail, questsIncomplete: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(detail.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        KindTags(detail.kinds)
        detail.missions?.let { PastMissionsBlock(it) }
        detail.points?.forEach { group ->
            Column(Modifier.testTag("past-points:${group.groupId}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (group.name.isNotBlank()) Text(group.name, style = MaterialTheme.typography.labelLarge)
                val points = group.points
                val achieved = group.achievedSteps
                if (points != null && achieved != null) {
                    Text(
                        stringResource(
                            R.string.past_events_points,
                            formatCount(points),
                            achieved,
                            group.totalSteps,
                        ),
                    )
                    LinearProgressIndicator(
                        progress = {
                            if (group.lastPoint > 0) (points.toFloat() / group.lastPoint).coerceIn(0f, 1f) else 0f
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        detail.raid?.let {
            Text(
                stringResource(R.string.past_events_raid, formatCount(it.total), it.byDay.size),
                Modifier.testTag("past-raid"),
            )
        }
        QuestsBlock(R.string.past_events_quests_free, detail.quests.free)
        QuestsBlock(R.string.past_events_quests_other, detail.quests.others)
        if (questsIncomplete) {
            Text(
                stringResource(R.string.past_events_quests_incomplete),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun PastMissionsBlock(missions: PastMissions) {
    if (missions.noRecords) {
        Text(
            stringResource(R.string.past_events_no_mission_records),
            Modifier.testTag(PAST_EVENTS_NO_MISSION_RECORDS_TAG),
        )
        return
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.event_missions_done, missions.completed, missions.total),
            Modifier.testTag("past-missions-count"),
            fontWeight = FontWeight.Bold,
        )
        OutlinedButton(onClick = {
            expanded = !expanded
        }, modifier = Modifier.testTag(PAST_EVENTS_MISSIONS_TOGGLE_TAG)) {
            Text(
                stringResource(
                    if (expanded) R.string.past_events_missions_hide else R.string.past_events_missions_show,
                ),
            )
        }
        if (expanded) {
            missions.rows.forEach { mission ->
                Row(
                    Modifier.fillMaxWidth().testTag(pastMissionTag(mission.id)),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(mission.name, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    val date = mission.updatedAt?.let(::dateOf).orEmpty()
                    Text(
                        when (mission.state) {
                            MissionState.Received -> stringResource(R.string.past_events_mission_received, date)
                            MissionState.Achieved -> stringResource(R.string.past_events_mission_achieved, date)
                            MissionState.Incomplete -> stringResource(R.string.past_events_mission_incomplete)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuestsBlock(titleRes: Int, quests: List<PastQuest>) {
    if (quests.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(titleRes), style = MaterialTheme.typography.labelLarge)
        quests.forEach { quest ->
            Row(Modifier.fillMaxWidth().testTag(pastQuestTag(quest.questId))) {
                Text(
                    if (quest.spot.isBlank()) quest.name else "${quest.name} (${quest.spot})",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    stringResource(R.string.walkthrough_count, quest.clears),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
