package io.github.fate_grand_automata.ui.account

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Route
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.EventMissionEvent
import io.github.fate_grand_automata.capture.EventMissionIssue
import io.github.fate_grand_automata.capture.EventMissionOverview
import io.github.fate_grand_automata.capture.EventWalkthrough
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.prefs.core.WalkthroughView
import io.github.fate_grand_automata.scripts.event.EventRoutePlan
import io.github.fate_grand_automata.scripts.event.PartyNote
import io.github.fate_grand_automata.scripts.event.PartyNoteKind
import io.github.fate_grand_automata.scripts.event.StepNote
import io.github.fate_grand_automata.scripts.event.StepStatus
import io.github.fate_grand_automata.scripts.event.WaitReason
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.event.WalkthroughStep
import io.github.fate_grand_automata.scripts.weekly.RouteItem
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal fun eventDateTime(
    epochSeconds: Long,
    locale: Locale = Locale.getDefault(),
    timeZone: TimeZone = TimeZone.getDefault(),
): String = SimpleDateFormat("MM-dd HH:mm", locale).apply { this.timeZone = timeZone }.format(Date(epochSeconds * 1000))

private fun TextStyle.tnum() = copy(fontFeatureSettings = "tnum")

private val QUEST_LOCK = Regex("quest (\\d+) not cleared")
private val MISSION_LOCK = Regex("mission (\\d+) not achieved")

@Composable
private fun lockReasonText(reason: String): String {
    QUEST_LOCK.matchEntire(reason)?.let {
        return stringResource(R.string.event_missions_lock_quest, it.groupValues[1].toLong())
    }
    MISSION_LOCK.matchEntire(reason)?.let {
        return stringResource(R.string.event_missions_lock_mission, it.groupValues[1].toLong())
    }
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
    },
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
    Text(
        text,
        Modifier.testTag(tag),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
    )
}

private val TWO_COLUMN_WIDTH = 600.dp
private val PANE_PADDING = 32.dp
private val SEPARATE_MIN_HEIGHT = 480.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DashboardEventMissionsSection(
    state: EventMissionUiState,
    now: Long,
    view: WalkthroughView,
    onRecalculate: () -> Unit,
    onMode: (WalkthroughMode) -> Unit,
    onView: (WalkthroughView) -> Unit,
    names: GameNameMap = GameNameMap(),
) {
    val overview = state.overview
    val events = overview?.events.orEmpty().filter { it.endedAt > now }
    val krView = overview?.server == "KR"
    val noEvent = overview != null && events.isEmpty() && overview.issue == null
    BoxWithConstraints(Modifier.fillMaxSize().testTag("event-missions-section")) {
        val twoColumns = maxWidth + PANE_PADDING >= TWO_COLUMN_WIDTH
        val paneHeight = maxHeight
        val separate = twoColumns && events.size == 1 && paneHeight >= SEPARATE_MIN_HEIGHT
        Column(
            Modifier.fillMaxSize().then(if (separate) Modifier else Modifier.verticalScroll(rememberScrollState())),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.dashboard_nav_event_missions),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (!noEvent) {
                    OutlinedButton(
                        onClick = onRecalculate,
                        enabled = !state.loading,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier.height(32.dp).testTag("event-missions-recalculate"),
                    ) {
                        Text(
                            stringResource(R.string.event_missions_recalculate),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                }
            }
            if (events.isNotEmpty()) {
                FlowRow(
                    Modifier.fillMaxWidth().testTag("walkthrough-selectors"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ModeSelector(state.mode, onMode)
                    if (krView) ViewSelector(view, onView)
                }
            }
            if (overview == null) {
                Text(
                    stringResource(R.string.event_missions_loading),
                    Modifier.testTag("event-missions-loading"),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                if (overview.cacheOnly) {
                    Notice(
                        stringResource(R.string.event_missions_notice_cache),
                        "event-missions-notice-cache",
                    )
                }
                if (overview.incomplete) {
                    Notice(
                        stringResource(R.string.event_missions_notice_incomplete),
                        "event-missions-notice-incomplete",
                    )
                }
                overview.issue?.let { Notice(issueText(it), "event-missions-issue") }
                if (noEvent) {
                    NoRunningEventState(
                        Modifier.fillMaxWidth().heightIn(min = (paneHeight - 96.dp).coerceAtLeast(0.dp)),
                    )
                }
                events.forEach {
                    EventBlock(
                        it,
                        overview.lastUpdateTime,
                        now,
                        if (krView) view else WalkthroughView.Current,
                        twoColumns,
                        separate,
                        names,
                        Modifier.then(if (separate) Modifier.weight(1f) else Modifier),
                    )
                }
            }
        }
    }
}

@Composable
internal fun NoRunningEventState(modifier: Modifier = Modifier) {
    Column(
        modifier.testTag("event-missions-empty"),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painterResource(R.drawable.walkthrough_no_event),
            contentDescription = null,
            modifier = Modifier.width(160.dp).testTag("event-missions-empty-image"),
            contentScale = ContentScale.Fit,
        )
        Text(
            stringResource(R.string.event_missions_none),
            Modifier.testTag("event-missions-none"),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ModeSelector(mode: WalkthroughMode, onMode: (WalkthroughMode) -> Unit) {
    val items = listOf(
        WalkthroughMode.TopFirst to R.string.walkthrough_mode_top,
        WalkthroughMode.Stepwise to R.string.walkthrough_mode_step,
    )
    SingleChoiceSegmentedButtonRow(Modifier.height(32.dp).testTag("walkthrough-mode")) {
        items.forEachIndexed { index, (m, label) ->
            SegmentedButton(
                selected = mode == m,
                onClick = {
                    onMode(m)
                },
                shape = SegmentedButtonDefaults.itemShape(index, items.size),
                modifier = Modifier.fillMaxHeight().widthIn(min = 92.dp).testTag("walkthrough-mode:${m.name}"),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                icon = {
                },
            ) {
                Text(
                    stringResource(label),
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun ViewSelector(view: WalkthroughView, onView: (WalkthroughView) -> Unit) {
    val items = listOf(
        WalkthroughView.Chart to R.string.walkthrough_view_chart,
        WalkthroughView.Current to R.string.walkthrough_view_current,
    )
    SingleChoiceSegmentedButtonRow(Modifier.height(32.dp).testTag("walkthrough-view")) {
        items.forEachIndexed { index, (v, label) ->
            SegmentedButton(
                selected = view == v,
                onClick = {
                    onView(v)
                },
                shape = SegmentedButtonDefaults.itemShape(index, items.size),
                modifier = Modifier.fillMaxHeight().widthIn(min = 92.dp).testTag("walkthrough-view:${v.name}"),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                icon = {
                },
            ) {
                Text(
                    stringResource(label),
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}

@Composable
private fun EventBlock(
    event: EventMissionEvent,
    lastUpdateTime: Long?,
    now: Long,
    view: WalkthroughView,
    twoColumns: Boolean,
    separate: Boolean,
    names: GameNameMap,
    modifier: Modifier,
) {
    Column(
        modifier.fillMaxWidth().testTag("event-mission-route:${event.eventId}"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OverviewTitle(event.name)
        Column(
            Modifier.testTag("event-mission-header:${event.eventId}"),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                stringResource(R.string.event_missions_ends, eventDateTime(event.endedAt)),
                style = MaterialTheme.typography.bodyMedium,
            )
            event.plan?.let {
                Text(
                    stringResource(R.string.event_missions_done, it.doneCount, it.totalCount),
                    Modifier.testTag("event-mission-done:${event.eventId}"),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            lastUpdateTime?.let {
                Text(
                    asOfText(it, now),
                    Modifier.testTag("event-mission-as-of:${event.eventId}"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (event.plan?.noAccountState ==
                true
            ) {
                Notice(
                    stringResource(R.string.event_missions_notice_no_state),
                    "event-mission-notice-no-state:${event.eventId}",
                )
            }
        }
        event.issue?.let { Notice(issueText(it), "event-mission-issue:${event.eventId}") }
        val plan = event.plan ?: return@Column
        val wt = event.walkthrough
        wt?.issue?.let { Notice(issueText(it), "event-mission-walkthrough-issue:${event.eventId}") }
        val missionColumn = @Composable { m: Modifier ->
            Column(m.testTag("walkthrough-missions-column"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MissionCard(event.eventId, plan, names)
            }
        }
        val mainColumn = @Composable { m: Modifier, header: Boolean ->
            Column(m.testTag("walkthrough-main-column"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (header) {
                    SectionHeader(
                        Icons.Filled.Route,
                        stringResource(R.string.walkthrough_title),
                        null,
                        "walkthrough-main-title",
                    )
                }
                MainColumn(event.eventId, plan, wt, view)
            }
        }
        if (twoColumns) {
            Row(
                Modifier.fillMaxWidth().then(if (separate) Modifier.weight(1f) else Modifier),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val scroll = if (separate) Modifier.fillMaxHeight().verticalScroll(rememberScrollState()) else Modifier
                missionColumn(Modifier.weight(0.4f).then(scroll))
                mainColumn(Modifier.weight(0.6f).then(scroll), true)
            }
        } else {
            var tab by rememberSaveable("walkthrough-tab:${event.eventId}") { mutableStateOf(0) }
            PrimaryTabRow(selectedTabIndex = tab, Modifier.testTag("walkthrough-tabs")) {
                Tab(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    modifier = Modifier.testTag("walkthrough-tab:walkthrough"),
                    text = { Text(stringResource(R.string.walkthrough_title), maxLines = 1) },
                )
                Tab(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    modifier = Modifier.testTag("walkthrough-tab:missions"),
                    text = {
                        Text(
                            stringResource(R.string.walkthrough_tab_missions, plan.doneCount, plan.totalCount),
                            maxLines = 1,
                        )
                    },
                )
            }
            if (tab == 0) mainColumn(Modifier.fillMaxWidth(), false) else missionColumn(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun SectionHeader(icon: ImageVector, title: String, count: String?, tag: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Text(
            title,
            Modifier.testTag(tag),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.primary,
        )
        if (count != null) {
            Text(
                count,
                Modifier.testTag("$tag-count"),
                style = MaterialTheme.typography.bodySmall.tnum(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MissionBadge(text: String, container: Color, content: Color, tag: String) {
    Text(
        text,
        Modifier.testTag(tag).background(container, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall.tnum(),
        color = content,
        maxLines = 1,
    )
}

@Composable
private fun ManualBadge(id: Int) {
    MissionBadge(
        stringResource(R.string.walkthrough_badge_manual),
        MaterialTheme.colorScheme.tertiaryContainer,
        MaterialTheme.colorScheme.onTertiaryContainer,
        "walkthrough-mission-manual-badge:$id",
    )
}

@Composable
private fun MissionItem(tag: String, name: String, subtitle: String?, badge: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().testTag(tag)
            .background(MaterialTheme.colorScheme.surfaceContainerLowest, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            badge()
        }
        if (subtitle != null) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall.tnum(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun classLabelRes(id: Int): Int? = when (id) {
    1 -> R.string.p_support_class_saber
    2 -> R.string.p_support_class_archer
    3 -> R.string.p_support_class_lancer
    4 -> R.string.p_support_class_rider
    5 -> R.string.p_support_class_caster
    6 -> R.string.p_support_class_assassin
    7 -> R.string.p_support_class_berserker
    8 -> R.string.portrait_class_shielder
    9 -> R.string.portrait_class_ruler
    10 -> R.string.portrait_class_alterego
    11 -> R.string.portrait_class_avenger
    23 -> R.string.portrait_class_mooncancer
    25 -> R.string.portrait_class_foreigner
    28 -> R.string.portrait_class_pretender
    33 -> R.string.portrait_class_beast
    else -> null
}

@Composable
private fun partyWho(note: PartyNote, names: GameNameMap): String = note.ids.sorted().map { id ->
    when (note.kind) {
        PartyNoteKind.Servant -> (names.servants[id.toLong()] ?: names.servantData[id.toLong()]?.name)?.takeIf {
            it.isNotBlank()
        }
            ?: stringResource(R.string.event_missions_party_servant_number, id)

        PartyNoteKind.Class -> classLabelRes(id)?.let { stringResource(it) }
            ?: stringResource(R.string.event_missions_party_class_number, id)
    }
}.joinToString(" / ")

@Composable
private fun MissionCard(eventId: Int, plan: EventRoutePlan, names: GameNameMap) {
    val inProgress = plan.routed.filter { it.partyNote == null }
    val party = plan.routed.filter { it.partyNote != null }
    Column(
        Modifier.fillMaxWidth().testTag("walkthrough-mission-card")
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SectionHeader(
            Icons.Filled.Checklist,
            stringResource(R.string.walkthrough_missions_title),
            stringResource(R.string.walkthrough_missions_count, plan.doneCount, plan.totalCount),
            "walkthrough-missions-title",
        )
        if (inProgress.isEmpty()) {
            Text(
                stringResource(R.string.walkthrough_missions_none),
                Modifier.testTag("walkthrough-missions-empty:$eventId"),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        inProgress.forEach { m ->
            val left = plan.remaining[m.id] ?: m.route.target
            MissionItem("walkthrough-mission:${m.id}", m.name, null) {
                MissionBadge(
                    stringResource(
                        R.string.walkthrough_badge_progress,
                        (m.route.target - left).coerceAtLeast(0),
                        m.route.target,
                    ),
                    MaterialTheme.colorScheme.secondaryContainer,
                    MaterialTheme.colorScheme.onSecondaryContainer,
                    "walkthrough-mission-progress:${m.id}",
                )
            }
        }
        plan.solverError?.let {
            Notice(stringResource(R.string.event_missions_solver_error, it), "event-mission-solver-error:$eventId")
        }
        party.forEach { m ->
            val left = plan.remaining[m.id] ?: m.route.target
            MissionItem(
                "event-mission-party:${m.id}",
                m.name,
                stringResource(
                    R.string.event_missions_party_line,
                    partyWho(m.partyNote!!, names),
                    (m.route.target - left).coerceAtLeast(0),
                    m.route.target,
                ),
            ) { ManualBadge(m.id) }
        }
        plan.manual.forEach {
            val left = plan.remaining[it.mission.id] ?: it.mission.route.target
            MissionItem(
                "event-mission-manual:${it.mission.id}",
                it.mission.name,
                "${stringResource(
                    R.string.event_missions_remaining,
                    left,
                    it.mission.route.target,
                )} · ${manualReasonText(it.reason)}",
            ) { ManualBadge(it.mission.id) }
        }
        if (plan.done.isNotEmpty()) {
            Collapsible(
                "event-mission-cleared-list:$eventId",
                stringResource(R.string.event_missions_cleared),
                plan.done.size,
            ) {
                plan.done.forEach { m ->
                    Text(
                        m.name,
                        Modifier.fillMaxWidth().testTag("event-mission-cleared:${m.id}"),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        if (plan.waiting.isNotEmpty()) {
            Collapsible(
                "event-mission-waiting-list:$eventId",
                stringResource(R.string.event_missions_waiting),
                plan.waiting.size,
            ) {
                plan.waiting.forEach { w ->
                    val reasons = w.reasons.map { waitReasonText(it) }.joinToString(" · ")
                    Column(
                        Modifier.fillMaxWidth().testTag(
                            "event-mission-waiting:${w.mission.id}",
                        ).semantics(mergeDescendants = true) {
                        },
                    ) {
                        Text(w.mission.name, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            reasons,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        if (plan.randomCount > 0) {
            Text(
                stringResource(R.string.event_missions_random, plan.randomCount),
                Modifier.testTag("event-mission-random:$eventId"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MainColumn(eventId: Int, plan: EventRoutePlan, wt: EventWalkthrough?, view: WalkthroughView) {
    val chart = wt?.chart
    if (wt != null && view == WalkthroughView.Chart && chart != null) {
        val status = wt.status.orEmpty()
        val now = status.indexOf(StepStatus.Now)
        val requester = remember { BringIntoViewRequester() }
        var shown by rememberSaveable("walkthrough-scrolled:$eventId") { mutableStateOf(false) }
        LaunchedEffect(now) {
            if (!shown && now > 0) {
                shown = true
                runCatching { requester.bringIntoView() }
            }
        }
        Column(
            Modifier.fillMaxWidth().testTag("walkthrough-chart:$eventId"),
        ) {
            chart.forEachIndexed { i, step ->
                val st = status.getOrNull(i)
                StepRow(
                    "c$i",
                    step,
                    st,
                    i + 1,
                    emptySet(),
                    wt.missionNames,
                    Modifier.then(
                        if (st ==
                            StepStatus.Now
                        ) {
                            Modifier.bringIntoViewRequester(requester)
                        } else {
                            Modifier
                        },
                    ).testTag("walkthrough-step:$i"),
                    last = i == chart.lastIndex,
                )
            }
        }
    } else if (wt != null) {
        CurrentBody(eventId, wt)
    } else {
        Text(
            stringResource(R.string.event_missions_route_empty),
            Modifier.testTag("event-mission-route-empty:$eventId"),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
    ExtraLists(eventId, plan)
}

@Composable
private fun CurrentBody(eventId: Int, wt: EventWalkthrough) {
    val current = wt.current
    val unverified = current.unverified.map { it.id }.toSet()
    Column(
        Modifier.fillMaxWidth().testTag("walkthrough-current:$eventId"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val ex = current.ex
        if (ex != null) {
            BlockTitle(stringResource(R.string.walkthrough_after_story))
            if (current.remaining.isEmpty()) {
                Text(
                    stringResource(R.string.event_missions_route_empty),
                    Modifier.testTag("walkthrough-current-empty"),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            QuestLines("after", current.remaining, unverified, merged = current.remainingFirstClearIds)
            StepRow("ex", ex, null, null, unverified, wt.missionNames, Modifier.testTag("walkthrough-current-ex"))
        } else {
            BlockTitle(stringResource(R.string.walkthrough_next_story))
            current.untilNextStory.forEachIndexed { i, step ->
                StepRow(
                    "n$i",
                    step,
                    null,
                    null,
                    unverified,
                    wt.missionNames,
                    Modifier.testTag("walkthrough-current-step:$i"),
                )
            }
            BlockTitle(stringResource(R.string.walkthrough_remaining_missions))
            if (current.remaining.isEmpty()) {
                Text(
                    stringResource(R.string.event_missions_route_empty),
                    Modifier.testTag("walkthrough-current-empty"),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            QuestLines("rest", current.remaining, unverified)
        }
    }
}

@Composable
private fun BlockTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun ExtraLists(eventId: Int, plan: EventRoutePlan) {
    if (plan.lockedQuests.isNotEmpty()) {
        Collapsible(
            "event-mission-locked-list:$eventId",
            stringResource(R.string.event_missions_locked),
            plan.lockedQuests.size,
        ) {
            plan.lockedQuests.forEach { l ->
                val reasons = l.reasons.map { lockReasonText(it) }.joinToString(" · ")
                Column(
                    Modifier.fillMaxWidth().testTag(
                        "event-mission-locked:${l.quest.quest.id}",
                    ).semantics(mergeDescendants = true) {
                    },
                ) {
                    Text("${l.quest.quest.spot} · ${l.quest.quest.name}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        reasons,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    if (plan.noEnemyData.isNotEmpty() || plan.noPhases.isNotEmpty()) {
        Collapsible(
            "event-mission-no-enemy-list:$eventId",
            stringResource(R.string.event_missions_no_enemy),
            plan.noEnemyData.size + plan.noPhases.size,
        ) {
            plan.noEnemyData.forEach { q ->
                Text(
                    "${q.spot} · ${q.name}",
                    Modifier.testTag("event-mission-no-enemy:${q.id}"),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            plan.noPhases.forEach { q ->
                Column(Modifier.testTag("event-mission-no-phase:${q.id}").semantics(mergeDescendants = true) {}) {
                    Text(q.name, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.event_missions_no_phase),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun StepRow(
    key: String,
    step: WalkthroughStep,
    status: StepStatus?,
    number: Int?,
    unverified: Set<Int>,
    names: Map<Int, String>,
    modifier: Modifier,
    last: Boolean = true,
) {
    val passedText = stringResource(R.string.walkthrough_step_passed)
    val dim = status == StepStatus.Passed
    val now = status == StepStatus.Now
    val scheme = MaterialTheme.colorScheme
    val body = @Composable {
        if (now) {
            Text(
                stringResource(R.string.walkthrough_now),
                Modifier.testTag("walkthrough-now:$key"),
                style = MaterialTheme.typography.labelMedium,
                color = scheme.primary,
            )
        }
        StepBody(key, step, unverified, names)
    }
    if (number == null) {
        Row(
            modifier.fillMaxWidth().alpha(if (dim) 0.5f else 1f)
                .then(
                    if (now) {
                        Modifier.background(scheme.primaryContainer, RoundedCornerShape(10.dp)).padding(6.dp)
                    } else {
                        Modifier
                    },
                )
                .semantics { if (dim) stateDescription = passedText },
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) { body() }
        }
        return
    }
    Row(
        modifier.fillMaxWidth().height(IntrinsicSize.Min).alpha(if (dim) 0.5f else 1f)
            .semantics { if (dim) stateDescription = passedText },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.width(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(20.dp)
                    .background(
                        if (now) scheme.primary else scheme.surfaceContainerHigh,
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    if (dim) "\u2713" else number.toString(),
                    Modifier.testTag("walkthrough-dot:$key"),
                    style = MaterialTheme.typography.labelSmall.tnum(),
                    color = if (now) scheme.onPrimary else scheme.onSurface,
                )
            }
            if (!last) {
                Box(Modifier.width(2.dp).weight(1f).background(scheme.outlineVariant))
            }
        }
        Column(
            Modifier.weight(1f).padding(bottom = if (last) 0.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Column(
                Modifier.fillMaxWidth().then(
                    if (now) {
                        Modifier.background(scheme.primaryContainer, RoundedCornerShape(10.dp)).padding(8.dp)
                    } else {
                        Modifier
                    },
                ),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) { body() }
        }
    }
}

@Composable
private fun StepBody(key: String, step: WalkthroughStep, unverified: Set<Int>, names: Map<Int, String>) {
    when (step) {
        is WalkthroughStep.StoryClear -> {
            StepTitle(stringResource(R.string.walkthrough_story, step.quests.joinToString(", ") { it.name }))
            Notes(key, step.notes)
        }

        is WalkthroughStep.FirstClears -> {
            StepTitle(stringResource(R.string.walkthrough_first_clears))
            QuestLines(key, step.quests.map { RouteItem(it, 1) }, unverified, showCount = false)
        }

        is WalkthroughStep.FreeRuns -> {
            StepTitle(stringResource(R.string.walkthrough_free_runs))
            QuestLines(key, step.items, unverified, merged = step.firstClearIds)
            Notes(key, step.notes)
        }

        is WalkthroughStep.Opens -> StepTitle(stringResource(R.string.walkthrough_opens, eventDateTime(step.at)))

        is WalkthroughStep.AfterStory -> {
            StepTitle(stringResource(R.string.walkthrough_after_story))
            QuestLines(key, step.items, unverified, merged = step.firstClearIds)
            if (step.extraQuests.isNotEmpty()) {
                Text(
                    stringResource(R.string.walkthrough_extra_quests, step.extraQuests.joinToString(", ") { it.name }),
                    Modifier.testTag("walkthrough-extra:$key"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Notes(key, step.notes)
        }

        is WalkthroughStep.Ex -> {
            StepTitle(stringResource(R.string.walkthrough_ex))
            step.farm?.let {
                Text(
                    stringResource(R.string.walkthrough_ex_farm, it.name),
                    Modifier.testTag("walkthrough-ex-farm:$key"),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (step.highDifficulty.isNotEmpty()) {
                Text(
                    stringResource(R.string.walkthrough_ex_high, step.highDifficulty.joinToString(", ") { it.name }),
                    Modifier.testTag("walkthrough-ex-high:$key"),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (step.highDifficultyMissions.isNotEmpty()) {
                val labels = step.highDifficultyMissions.map { id ->
                    names[id]?.takeIf { it.isNotBlank() } ?: stringResource(R.string.walkthrough_mission_number, id)
                }
                val shown = labels.joinToString(", ")
                Text(
                    stringResource(R.string.walkthrough_ex_missions, shown),
                    Modifier.testTag("walkthrough-ex-missions:$key"),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (step.raidCount > 0) {
                Text(
                    stringResource(R.string.walkthrough_ex_raids, step.raidCount),
                    Modifier.testTag("walkthrough-ex-raids:$key"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        is WalkthroughStep.Stopped -> {
            val before = step.beforeQuest
            val labels = step.missions.map { m ->
                m.name.takeIf { it.isNotBlank() } ?: stringResource(R.string.walkthrough_mission_number, m.id)
            }
            val text = if (before != null && step.missions.isNotEmpty()) {
                stringResource(
                    R.string.walkthrough_stopped_before,
                    before.name.ifBlank {
                        before.id.toString()
                    },
                    labels.joinToString(", "),
                )
            } else {
                stringResource(R.string.walkthrough_stopped)
            }
            Text(
                text,
                Modifier.testTag("walkthrough-stopped:$key"),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun StepTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall)
}

@Composable
private fun QuestLines(
    key: String,
    items: List<RouteItem>,
    unverified: Set<Int>,
    showCount: Boolean = true,
    merged: Set<Int> = emptySet(),
) {
    items.forEach { item ->
        val quest = item.quest
        Row(
            Modifier.fillMaxWidth().heightIn(min = 40.dp).testTag("walkthrough-quest:$key:${quest.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "${quest.spot} · ${quest.ap} AP",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(quest.name, style = MaterialTheme.typography.bodyMedium)
                if (quest.id in unverified) {
                    Text(
                        stringResource(R.string.walkthrough_check_condition),
                        Modifier.testTag("walkthrough-unverified:$key:${quest.id}"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            if (showCount) {
                Text(
                    stringResource(
                        if (quest.id in
                            merged
                        ) {
                            R.string.walkthrough_count_first_clear
                        } else {
                            R.string.walkthrough_count
                        },
                        item.count,
                    ),
                    Modifier.testTag("walkthrough-count:$key:${quest.id}"),
                    style = MaterialTheme.typography.bodyMedium.tnum(),
                )
            }
        }
    }
}

@Composable
private fun Notes(key: String, notes: List<StepNote>) {
    notes.forEachIndexed { i, note ->
        val text = when (note) {
            is StepNote.Party -> stringResource(R.string.event_missions_party_note)

            is StepNote.TrainingOpens -> stringResource(
                R.string.walkthrough_training_opens,
                note.missions.joinToString(", ") {
                    it.name
                },
            )

            is StepNote.CheckYourself -> stringResource(R.string.walkthrough_check_yourself, note.mission.name)

            is StepNote.CheckCondition -> stringResource(R.string.walkthrough_check_condition)

            StepNote.ScriptedBattle -> stringResource(R.string.walkthrough_scripted_battle)
        }
        Text(
            text,
            Modifier.testTag("walkthrough-note:$key:$i"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Collapsible(tag: String, title: String, count: Int, content: @Composable () -> Unit) {
    var open by rememberSaveable(tag) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag(tag), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "$title ($count)",
            Modifier.fillMaxWidth().heightIn(min = 40.dp).clickable {
                open = !open
            }.padding(vertical = 8.dp).testTag("$tag-header"),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        if (open) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}
