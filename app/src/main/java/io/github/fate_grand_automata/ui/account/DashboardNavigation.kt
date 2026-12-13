package io.github.fate_grand_automata.ui.account

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.capture.DashboardAp
import io.github.fate_grand_automata.capture.DashboardData
import io.github.fate_grand_automata.capture.DashboardProgress
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.OutsideLogEntry
import io.github.fate_grand_automata.capture.dashboardAp
import io.github.fate_grand_automata.prefs.core.WalkthroughView
import io.github.fate_grand_automata.ui.PlayerNameText
import io.github.fate_grand_automata.ui.appendPlayerName
import io.github.fate_grand_automata.util.grouped
import kotlinx.coroutines.flow.flowOf

@StringRes
private fun DashboardSection.label() = when (this) {
    DashboardSection.Overview -> R.string.dashboard_nav_overview
    DashboardSection.EventMissions -> R.string.dashboard_nav_event_missions
    DashboardSection.Servants -> R.string.dashboard_nav_servants
    DashboardSection.Items -> R.string.dashboard_nav_items
    DashboardSection.Formations -> R.string.dashboard_nav_formations
    DashboardSection.Collection -> R.string.dashboard_nav_collection
    DashboardSection.PresentBox -> R.string.dashboard_nav_present_box
}

private val HEADER_PADDING = 24.dp

@Composable
internal fun DashboardNavigation(
    data: DashboardData,
    names: GameNameMap,
    displayName: String?,
    battle: BattleLogEntry?,
    outside: OutsideLogEntry?,
    initialSection: Int,
    friendCount: Int?,
    server: String,
    now: Long,
    wide: Boolean,
    openLogs: () -> Unit,
    progress: DashboardProgress = DashboardProgress(),
    questRecords: QuestRecordsSource? = null,
    shopRecords: ShopRecordsSource? = null,
    eventMissions: EventMissionsSource? = null,
) {
    val sections = remember(data, server) { dashboardSections(data, server) }
    val missionFlow = remember(eventMissions, DashboardSection.EventMissions in sections) {
        if (DashboardSection.EventMissions in sections && eventMissions != null) {
            eventMissions.state
        } else {
            flowOf(
                EventMissionUiState(),
            )
        }
    }
    val missionState by missionFlow.collectAsStateWithLifecycle(EventMissionUiState(loading = true))
    val viewFlow = remember(eventMissions) { eventMissions?.view ?: flowOf(WalkthroughView.Chart) }
    val walkthroughView by viewFlow.collectAsStateWithLifecycle(WalkthroughView.Chart)
    var chosen by rememberSaveable { mutableStateOf(sectionOfBlock(initialSection).name) }
    val selected = resolveSection(
        DashboardSection.entries.firstOrNull { it.name == chosen } ?: DashboardSection.Overview,
        sections,
    )
    LaunchedEffect(selected) { chosen = selected.name }
    val target = remember { BringIntoViewRequester() }
    val onSelect: (DashboardSection) -> Unit = { chosen = it.name }
    CompositionLocalProvider(LocalDashboardTarget provides DashboardTarget(initialSection, target)) {
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.width(240.dp).fillMaxHeight().testTag("dashboard-nav-pane"),
                ) {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AccountHeader(
                            data,
                            displayName,
                            server,
                            now,
                            wide = true,
                            Modifier.padding(start = HEADER_PADDING, end = HEADER_PADDING, top = 4.dp),
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Column {
                            sections.forEach { section ->
                                RailItem(
                                    stringResource(section.label()),
                                    section == selected,
                                    { onSelect(section) },
                                    section.name,
                                )
                            }
                        }
                    }
                }
                SectionPane(
                    selected,
                    data,
                    names,
                    battle,
                    outside,
                    friendCount,
                    now,
                    true,
                    openLogs,
                    target,
                    initialSection,
                    progress,
                    questRecords,
                    shopRecords,
                    missionState,
                    walkthroughView,
                    eventMissions,
                    onSelect,
                    Modifier.weight(1f),
                )
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                AccountHeader(
                    data,
                    displayName,
                    server,
                    now,
                    wide = false,
                    Modifier.padding(horizontal = HEADER_PADDING, vertical = 8.dp),
                )
                PrimaryScrollableTabRow(
                    selectedTabIndex = sections.indexOf(selected).coerceAtLeast(0),
                    edgePadding = 8.dp,
                ) {
                    sections.forEach { section ->
                        Tab(
                            selected = section == selected,
                            onClick = { onSelect(section) },
                            modifier = Modifier.testTag("dashboard-nav:${section.name}"),
                            text = { Text(stringResource(section.label()), maxLines = 1) },
                        )
                    }
                }
                SectionPane(
                    selected,
                    data,
                    names,
                    battle,
                    outside,
                    friendCount,
                    now,
                    false,
                    openLogs,
                    target,
                    initialSection,
                    progress,
                    questRecords,
                    shopRecords,
                    missionState,
                    walkthroughView,
                    eventMissions,
                    onSelect,
                    Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun RailItem(label: String, selected: Boolean, onClick: () -> Unit, name: String) {
    Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Min).heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick).testTag("dashboard-nav:$name"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selected) {
            Box(
                Modifier.width(3.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary).testTag(
                    "dashboard-nav-bar:$name",
                ),
            )
        } else {
            Spacer(Modifier.width(3.dp))
        }
        Text(
            label,
            Modifier.padding(start = HEADER_PADDING - 3.dp, end = HEADER_PADDING),
            style =
            MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SectionPane(
    selected: DashboardSection,
    data: DashboardData,
    names: GameNameMap,
    battle: BattleLogEntry?,
    outside: OutsideLogEntry?,
    friendCount: Int?,
    now: Long,
    wide: Boolean,
    openLogs: () ->
    Unit,
    target: BringIntoViewRequester,
    initialSection: Int,
    progress: DashboardProgress,
    questRecords: QuestRecordsSource?,
    shopRecords: ShopRecordsSource?,
    missionState: EventMissionUiState,
    walkthroughView: WalkthroughView,
    eventMissions: EventMissionsSource?,
    onSelect: (DashboardSection) -> Unit,
    modifier: Modifier,
) {
    key(selected) {
        Column(
            modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).testTag("dashboard-page")
                .then(
                    if (selected == DashboardSection.Servants ||
                        selected == DashboardSection.EventMissions
                    ) {
                        Modifier
                    } else {
                        Modifier.verticalScroll(
                            rememberScrollState(),
                        )
                    },
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            when (selected) {
                DashboardSection.Overview -> DashboardOverview(
                    data, names, friendCount, battle, outside, now, wide, openLogs, progress,
                    eventMissionLines(missionState, now), { onSelect(DashboardSection.EventMissions) },
                )

                DashboardSection.EventMissions -> DashboardEventMissionsSection(
                    missionState,
                    now,
                    walkthroughView,
                    { eventMissions?.recalculate?.invoke() },
                    { eventMissions?.setMode?.invoke(it) },
                    { eventMissions?.setView?.invoke(it) },
                    names,
                )

                DashboardSection.Servants -> DashboardServantsSection(data)

                DashboardSection.Items -> data.inventory?.let { DashboardItemsSection(it, names) }

                DashboardSection.Formations -> DashboardFormationsSection(data, names)

                DashboardSection.Collection -> DashboardCollectionSection(data, names, questRecords)

                DashboardSection.PresentBox -> {
                    data.presentBox?.let { DashboardPresentBoxSection(it, names) }
                    if (data.hasShopRecords && shopRecords != null) ShopRecordsBlock(shopRecords)
                }
            }
        }
        if (sectionOfBlock(initialSection) == selected && isBlockAddressable(initialSection)) {
            LaunchedEffect(initialSection) {
                withFrameNanos { }
                runCatching { target.bringIntoView() }
            }
        }
    }
}

private val NAME_MAX_WIDE = 20.sp
private val NAME_MAX_NARROW = 18.sp
private val NAME_MIN = 12.sp

@Composable
private fun AccountHeader(
    data: DashboardData,
    displayName: String?,
    server: String,
    now: Long,
    wide: Boolean,
    modifier: Modifier = Modifier,
) {
    val profile = data.profile
    val nameBackground = if (wide) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface
    val name = listOfNotNull(displayName, profile["name"]).distinct().takeIf { it.isNotEmpty() }?.let { names ->
        buildAnnotatedString {
            names.forEachIndexed { index, each ->
                if (index > 0) append(" · ")
                appendPlayerName(each, nameBackground)
            }
        }
    }
    val ap = dashboardAp(data.game, now)
    val updated = @Composable {
        val age = relativeAge(now, data.lastUpdateTime)
        val ageText = when (age.unit) {
            AgeUnit.JustNow -> stringResource(R.string.dashboard_updated_just_now)
            AgeUnit.Minutes -> pluralStringResource(R.plurals.dashboard_updated_minutes, age.amount, age.amount)
            AgeUnit.Hours -> pluralStringResource(R.plurals.dashboard_updated_hours, age.amount, age.amount)
            AgeUnit.Days -> pluralStringResource(R.plurals.dashboard_updated_days, age.amount, age.amount)
        }
        val absolute = "${stringResource(R.string.dashboard_updated)}: ${date(data.lastUpdateTime)}"
        Text(
            ageText,
            Modifier.semantics { contentDescription = absolute }.testTag("dashboard-updated"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    val nameLine = @Composable { nameModifier: Modifier ->
        name?.let {
            PlayerNameText(
                it,
                nameModifier.testTag("header-name"),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                autoSize = TextAutoSize.StepBased(
                    minFontSize = NAME_MIN,
                    maxFontSize = if (wide) NAME_MAX_WIDE else NAME_MAX_NARROW,
                ),
            )
        }
    }
    val levelLine = @Composable {
        Row(
            Modifier.testTag("header-level"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            profile["lv"]?.let {
                Text(
                    stringResource(R.string.dashboard_level_short, it),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Text(
                    server,
                    Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
    if (wide) {
        Column(
            modifier.fillMaxWidth().testTag("dashboard-account-header"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            nameLine(Modifier.fillMaxWidth())
            levelLine()
            // owner 2026-11-23
            if (ap != null) {
                HorizontalDivider(Modifier.testTag("header-divider"), color = MaterialTheme.colorScheme.outlineVariant)
                HeaderAp(ap, now)
            }
            updated()
        }
    } else {
        Row(
            modifier.fillMaxWidth().testTag("dashboard-account-header"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (ap != null) Box(Modifier.testTag("header-ap")) { ApRing(ap, 56.dp, 5.dp) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                nameLine(Modifier.fillMaxWidth())
                levelLine()
                if (ap != null) {
                    val summary = listOfNotNull(
                        "AP ${ap.current.grouped()} / ${ap.max.grouped()}",
                        apFullText(ap, now),
                    ).joinToString(" · ")
                    Text(
                        summary,
                        Modifier.testTag("header-ap-detail"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                updated()
            }
        }
    }
}

@Composable
private fun apFullText(ap: DashboardAp, now: Long): String = if (ap.recoverAt <= now) {
    stringResource(R.string.capture_ap_full)
} else {
    stringResource(
        R.string.dashboard_ap_full_at,
        clock(ap.recoverAt),
    )
}

internal fun apFraction(current: Long, max: Long): Float =
    if (max > 0) (current.toFloat() / max).coerceIn(0f, 1f) else 0f

// owner 2026-11-24
@Composable
private fun HeaderAp(ap: DashboardAp, now: Long) {
    val onVariant = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().testTag("header-ap"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(
                ap.current.grouped(),
                Modifier.alignByBaseline().testTag("header-ap-current"),
                maxLines =
                1,
                softWrap = false,
                style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"),
            )
            Text(
                "/ ${ap.max.grouped()} AP",
                Modifier.alignByBaseline().padding(start = 4.dp).testTag("header-ap-max"),
                maxLines =
                1,
                softWrap = false,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = onVariant,
            )
        }
        val fraction = apFraction(ap.current, ap.max)
        val description = "AP ${ap.current.grouped()} / ${ap.max.grouped()}"
        SegmentedBar(
            listOf(fraction to MaterialTheme.colorScheme.primary),
            Modifier.testTag("header-ap-bar").clearAndSetSemantics {
                contentDescription = description
                progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
            },
        )
        Row(
            Modifier.testTag("header-ap-detail"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (ap.recoverAt <= now) {
                Text(
                    stringResource(R.string.capture_ap_full),
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.titleSmall,
                )
            } else {
                Text(
                    stringResource(R.string.capture_ap_full),
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.bodySmall,
                    color = onVariant,
                )
                Text(
                    clock(ap.recoverAt),
                    maxLines = 1,
                    softWrap = false,
                    style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
private fun ApRing(ap: DashboardAp, size: Dp, stroke: Dp) {
    val track = MaterialTheme.colorScheme.surfaceVariant
    val progress = MaterialTheme.colorScheme.primary
    val fraction = apFraction(ap.current, ap.max)
    val description = "AP ${ap.current.grouped()} / ${ap.max.grouped()}"
    Box(
        Modifier.size(size).testTag(
            "header-ap-ring",
        ).clearAndSetSemantics { contentDescription = description }.drawBehind {
            val width = stroke.toPx()
            val inset = width / 2
            val arc = Size(this.size.width - width, this.size.height - width)
            val style = Stroke(width, cap = StrokeCap.Round)
            drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = style)
            if (fraction > 0f) drawArc(progress, -90f, 360f * fraction, false, Offset(inset, inset), arc, style = style)
        },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                ap.current.grouped(),
                Modifier.testTag("header-ap-current"),
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            )
        }
    }
}
