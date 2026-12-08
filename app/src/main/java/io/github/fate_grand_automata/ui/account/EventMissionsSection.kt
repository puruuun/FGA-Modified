package io.github.fate_grand_automata.ui.account

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.EventMissionEvent
import io.github.fate_grand_automata.capture.EventMissionIssue
import io.github.fate_grand_automata.capture.EventMissionOverview
import io.github.fate_grand_automata.scripts.event.EventRoutePlan
import io.github.fate_grand_automata.scripts.event.WaitReason
import io.github.fate_grand_automata.scripts.weekly.RouteItem
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import io.github.fate_grand_automata.util.grouped
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal data class EventMissionLine(val eventId: Int, val name: String, val done: Int, val total: Int)

internal fun eventMissionLines(state: EventMissionUiState, now: Long): List<EventMissionLine> =
    state.overview?.events.orEmpty().filter { it.endedAt > now && it.plan != null }
        .map { EventMissionLine(it.eventId, it.name, it.plan!!.doneCount, it.plan.totalCount) }

internal fun eventDateTime(epochSeconds: Long, locale: Locale = Locale.getDefault(), timeZone: TimeZone = TimeZone.getDefault()): String =
    SimpleDateFormat("MM-dd HH:mm", locale).apply { this.timeZone = timeZone }.format(Date(epochSeconds * 1000))

private fun TextStyle.tnum() = copy(fontFeatureSettings = "tnum")

private val QUEST_LOCK = Regex("quest (\\d+) not cleared")
private val MISSION_LOCK = Regex("mission (\\d+) not achieved")

@Composable
private fun lockReasonText(reason: String): String {
    QUEST_LOCK.matchEntire(reason)?.let { return stringResource(R.string.event_missions_lock_quest, it.groupValues[1].toLong()) }
    MISSION_LOCK.matchEntire(reason)?.let { return stringResource(R.string.event_missions_lock_mission, it.groupValues[1].toLong()) }
    return stringResource(R.string.event_missions_lock_story)
}

@Composable
private fun manualReasonText(reason: String): String = when {
    reason == "loot" -> stringResource(R.string.event_missions_reason_loot)
    reason == "mission count" -> stringResource(R.string.event_missions_reason_count)
    reason == "no open quest counts for it" -> stringResource(R.string.event_missions_reason_no_quest)
    reason.startsWith("target over") -> stringResource(R.string.event_missions_reason_large)
    else -> stringResource(R.string.event_missions_reason_other)
}

@Composable
private fun waitReasonText(reason: WaitReason): String = when (reason) {
    is WaitReason.Date -> stringResource(R.string.event_missions_wait_date, eventDateTime(reason.openAt))
    is WaitReason.Missions -> stringResource(R.string.event_missions_wait_missions, reason.ids.size)
    is WaitReason.Quests -> stringResource(R.string.event_missions_wait_quests, reason.ids.size)
    is WaitReason.Gate -> stringResource(R.string.event_missions_wait_gate)
}

@Composable
private fun issueText(issue: EventMissionIssue): String = stringResource(
    when (issue) {
        EventMissionIssue.ListMissing -> R.string.event_missions_issue_list
        EventMissionIssue.DataMissing -> R.string.event_missions_issue_data
        EventMissionIssue.TooManyQuests -> R.string.event_missions_issue_many
        EventMissionIssue.Failed -> R.string.event_missions_issue_failed
    }
)

@Composable
private fun asOfText(snapshotTime: Long, now: Long): String {
    val age = relativeAge(now, snapshotTime)
    return when (age.unit) {
        AgeUnit.JustNow -> stringResource(R.string.event_missions_as_of_just_now)
        AgeUnit.Minutes -> pluralStringResource(R.plurals.event_missions_as_of_minutes, age.amount, age.amount)
        AgeUnit.Hours -> pluralStringResource(R.plurals.event_missions_as_of_hours, age.amount, age.amount)
        AgeUnit.Days -> pluralStringResource(R.plurals.event_missions_as_of_days, age.amount, age.amount)
    }
}

@Composable
private fun Notice(text: String, tag: String) {
    Text(text, Modifier.testTag(tag), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun DashboardEventMissionsSection(
    state: EventMissionUiState, now: Long, onRecalculate: () -> Unit, onSetOff: (eventId: Int, questId: Int, off: Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag("event-missions-section"), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        val overview = state.overview
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.dashboard_nav_event_missions), Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
            )
            Button(onClick = onRecalculate, enabled = !state.loading, modifier = Modifier.testTag("event-missions-recalculate")) {
                Text(stringResource(R.string.event_missions_recalculate))
            }
        }
        if (overview == null) {
            Text(stringResource(R.string.event_missions_loading), Modifier.testTag("event-missions-loading"), style = MaterialTheme.typography.bodyMedium)
        } else {
            val events = overview.events.filter { it.endedAt > now }
            if (overview.cacheOnly) Notice(stringResource(R.string.event_missions_notice_cache), "event-missions-notice-cache")
            if (overview.incomplete) Notice(stringResource(R.string.event_missions_notice_incomplete), "event-missions-notice-incomplete")
            overview.issue?.let { Notice(issueText(it), "event-missions-issue") }
            if (events.isEmpty() && overview.issue == null) {
                Text(stringResource(R.string.event_missions_none), Modifier.testTag("event-missions-none"), style = MaterialTheme.typography.bodyMedium)
            }
            events.forEach { EventBlock(it, overview, state, now, onSetOff) }
        }
    }
}

@Composable
private fun EventBlock(
    event: EventMissionEvent, overview: EventMissionOverview, state: EventMissionUiState, now: Long,
    onSetOff: (Int, Int, Boolean) -> Unit,
) {
    Column(Modifier.fillMaxWidth().testTag("event-mission-route:${event.eventId}"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OverviewTitle(event.name)
        Column(Modifier.testTag("event-mission-header:${event.eventId}"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.event_missions_ends, eventDateTime(event.endedAt)), style = MaterialTheme.typography.bodyMedium)
            event.plan?.let {
                Text(
                    stringResource(R.string.event_missions_done, it.doneCount, it.totalCount), Modifier.testTag("event-mission-done:${event.eventId}"),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            overview.snapshotTime?.let {
                Text(asOfText(it, now), Modifier.testTag("event-mission-as-of:${event.eventId}"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (event.plan?.noAccountState == true) Notice(stringResource(R.string.event_missions_notice_no_state), "event-mission-notice-no-state:${event.eventId}")
            if (event.plan?.usedJp == true) Notice(stringResource(R.string.event_missions_notice_jp), "event-mission-notice-jp:${event.eventId}")
        }
        event.issue?.let { Notice(issueText(it), "event-mission-issue:${event.eventId}") }
        event.plan?.let { PlanBody(event.eventId, it, state.loading, onSetOff) }
    }
}

@Composable
private fun PlanBody(eventId: Int, plan: EventRoutePlan, loading: Boolean, onSetOff: (Int, Int, Boolean) -> Unit) {
    Text(stringResource(R.string.event_missions_route), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    if (plan.items.isEmpty()) {
        Text(stringResource(R.string.event_missions_route_empty), Modifier.testTag("event-mission-route-empty:$eventId"), style = MaterialTheme.typography.bodyMedium)
    }
    plan.items.forEach { QuestRow(eventId, it.quest, it.count, true, onSetOff) }
    if (plan.items.isNotEmpty()) {
        Text(
            stringResource(R.string.event_missions_total_ap, plan.totalAp.grouped()), Modifier.testTag("event-mission-total:$eventId"),
            style = MaterialTheme.typography.titleSmall,
        )
    }
    plan.solverError?.let { Notice(stringResource(R.string.event_missions_solver_error, it), "event-mission-solver-error:$eventId") }
    val party = plan.routed.filter { it.partyNote != null }
    party.forEach {
        Text(
            "${it.name} · ${stringResource(R.string.event_missions_party_note)}", Modifier.testTag("event-mission-party:${it.id}"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (plan.switchedOff.isNotEmpty()) {
        Text(stringResource(R.string.event_missions_left_out), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        plan.switchedOff.forEach { QuestRow(eventId, it, 0, false, onSetOff) }
    }
    if (plan.manual.isNotEmpty()) {
        Collapsible("event-mission-manual-list:$eventId", stringResource(R.string.event_missions_manual), plan.manual.size) {
            plan.manual.forEach {
                val left = plan.remaining[it.mission.id] ?: it.mission.route.target
                Column(Modifier.fillMaxWidth().testTag("event-mission-manual:${it.mission.id}").semantics(mergeDescendants = true) {}) {
                    Text(it.mission.name, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "${stringResource(R.string.event_missions_remaining, left, it.mission.route.target)} · ${manualReasonText(it.reason)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    if (plan.waiting.isNotEmpty()) {
        Collapsible("event-mission-waiting-list:$eventId", stringResource(R.string.event_missions_waiting), plan.waiting.size) {
            plan.waiting.forEach { w ->
                val reasons = w.reasons.map { waitReasonText(it) }.joinToString(" · ")
                Column(Modifier.fillMaxWidth().testTag("event-mission-waiting:${w.mission.id}").semantics(mergeDescendants = true) {}) {
                    Text(w.mission.name, style = MaterialTheme.typography.bodyMedium)
                    Text(reasons, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (plan.lockedQuests.isNotEmpty()) {
        Collapsible("event-mission-locked-list:$eventId", stringResource(R.string.event_missions_locked), plan.lockedQuests.size) {
            plan.lockedQuests.forEach { l ->
                val reasons = l.reasons.map { lockReasonText(it) }.joinToString(" · ")
                Column(Modifier.fillMaxWidth().testTag("event-mission-locked:${l.quest.quest.id}").semantics(mergeDescendants = true) {}) {
                    Text("${l.quest.quest.spot} · ${l.quest.quest.name}", style = MaterialTheme.typography.bodyMedium)
                    Text(reasons, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (plan.noEnemyData.isNotEmpty() || plan.noPhases.isNotEmpty()) {
        Collapsible("event-mission-no-enemy-list:$eventId", stringResource(R.string.event_missions_no_enemy), plan.noEnemyData.size + plan.noPhases.size) {
            plan.noEnemyData.forEach { q ->
                Text("${q.spot} · ${q.name}", Modifier.testTag("event-mission-no-enemy:${q.id}"), style = MaterialTheme.typography.bodyMedium)
            }
            plan.noPhases.forEach { q ->
                Column(Modifier.testTag("event-mission-no-phase:${q.id}").semantics(mergeDescendants = true) {}) {
                    Text(q.name, style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.event_missions_no_phase), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (plan.randomCount > 0) {
        Text(
            stringResource(R.string.event_missions_random, plan.randomCount), Modifier.testTag("event-mission-random:$eventId"),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun QuestRow(eventId: Int, quest: RouteQuest, count: Int, on: Boolean, onSetOff: (Int, Int, Boolean) -> Unit) {
    val description = stringResource(R.string.event_missions_use_quest, quest.name)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("event-mission-row:${quest.id}"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(quest.spot, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(quest.name, style = MaterialTheme.typography.bodyMedium)
        }
        if (on) Text(
            stringResource(R.string.event_missions_ap_count, quest.ap, count), Modifier.testTag("event-mission-count:${quest.id}"),
            style = MaterialTheme.typography.bodyMedium.tnum(),
        ) else Text("${quest.ap} AP", style = MaterialTheme.typography.bodyMedium.tnum())
        Switch(
            checked = on, onCheckedChange = { onSetOff(eventId, quest.id, !it) },
            modifier = Modifier.testTag("event-mission-switch:${quest.id}").semantics { contentDescription = description },
        )
    }
}

@Composable
private fun Collapsible(tag: String, title: String, count: Int, content: @Composable () -> Unit) {
    var open by rememberSaveable(tag) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "$title ($count)", Modifier.fillMaxWidth().heightIn(min = 40.dp).clickable { open = !open }.padding(vertical = 8.dp).testTag("$tag-header"),
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        )
        if (open) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
internal fun OverviewEventMissions(lines: List<EventMissionLine>, open: () -> Unit) {
    lines.forEach { line ->
        Text(
            stringResource(R.string.event_missions_overview_line, line.name, line.done, line.total),
            Modifier.fillMaxWidth().heightIn(min = 36.dp).clickable(onClick = open).padding(vertical = 6.dp).testTag("overview-event-mission:${line.eventId}"),
            style = MaterialTheme.typography.bodyMedium.tnum(),
        )
    }
}
