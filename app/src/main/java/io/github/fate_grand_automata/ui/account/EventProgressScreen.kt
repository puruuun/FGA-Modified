package io.github.fate_grand_automata.ui.account

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.captureFeaturesAvailable
import io.github.fate_grand_automata.prefs.core.WalkthroughView
import io.github.fate_grand_automata.scripts.capture.PlayerName
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.scripts.event.BoxProgress
import io.github.fate_grand_automata.scripts.event.EventKind
import io.github.fate_grand_automata.scripts.event.LotteryProgress
import io.github.fate_grand_automata.scripts.event.PointGroupProgress
import io.github.fate_grand_automata.scripts.event.RewardGift
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.Heading
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.WhileScreenVisible
import io.github.fate_grand_automata.ui.home.timeLeft
import io.github.fate_grand_automata.ui.home.timeLeftText
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import java.text.DateFormat
import java.util.Date
import java.util.Locale

internal const val EVENT_PROGRESS_ACCOUNTS_TAG = "event-progress-accounts"
internal const val EVENT_PROGRESS_HEADER_TAG = "event-progress-header"
internal const val EVENT_PROGRESS_RETRY_TAG = "event-progress-retry"
internal const val EVENT_PROGRESS_UNKNOWN_TAG = "event-progress-unknown"
internal const val EVENT_PROGRESS_LOADING_TAG = "event-progress-loading"
internal const val EVENT_PROGRESS_POINTS_TAG = "event-progress-points"
internal const val EVENT_PROGRESS_ROULETTE_TAG = "event-progress-roulette"
internal const val EVENT_PROGRESS_BOX_TAG = "event-progress-box"
internal const val EVENT_PROGRESS_MISSIONS_TAG = "event-progress-missions"

internal fun eventProgressAccountTag(id: String) = "event-progress-account:$id"

internal fun eventProgressEventTag(id: Int) = "event-progress-event:$id"

internal fun pointGroupTag(groupId: Int) = "event-progress-point-group:$groupId"

internal fun lotteryTag(id: Int) = "event-progress-lottery:$id"

@Composable
fun EventProgressScreen(
    eventId: Int = 0,
    userId: String? = null,
    vm: EventInfoViewModel = hiltViewModel(),
    walkthroughVm: EventWalkthroughViewModel = hiltViewModel(),
) = WhileScreenVisible {
    val all by vm.accounts.collectAsStateWithLifecycle()
    val captureEnabled by vm.prefs.captureTrackerEnabled.asFlow()
        .collectAsStateWithLifecycle(initialValue = vm.prefs.captureTrackerEnabled.get())
    val accounts = walkthroughAccounts(all, captureFeaturesAvailable(captureEnabled, Build.VERSION.SDK_INT))
    var selected by rememberSaveable { mutableStateOf(userId) }
    val language = LocalConfiguration.current.locales[0].language
    val target = walkthroughTarget(accounts, selected, language)
    var pickedId by rememberSaveable { mutableIntStateOf(eventId) }
    var pickedServer by rememberSaveable { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val account = accounts.firstOrNull { (target as? WalkthroughTarget.Account)?.id == it.id }

    val running by produceState<RunningListState>(RunningListState.Loading, target.server, attempt) {
        value = RunningListState.Loading
        value = vm.running(target.server)
    }
    val chosenId = pickedId.takeIf { it > 0 && (pickedServer == null || pickedServer == target.server) } ?: 0
    val activeId = activeEventId(chosenId, running)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val info by produceState<EventInfoState>(
        EventInfoState.Loading,
        target,
        activeId,
        attempt,
        account?.lastUpdateTime,
    ) {
        value = EventInfoState.Loading
        if (activeId > 0) {
            value = vm.event(target, activeId) { accountTarget ->
                walkthroughVm.firstMissionInfo(accountTarget, lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
            }
        }
    }
    val names by remember(walkthroughVm, target) { walkthroughVm.names(target) }
        .collectAsStateWithLifecycle(GameNameMap())
    val hasMissions = (info as? EventInfoState.Ready)?.detail?.kinds?.contains(EventKind.Mission) == true
    val missionSource = if (hasMissions) {
        remember(walkthroughVm, target, activeId) { walkthroughVm.source(target).forEvent(activeId) }
    } else {
        null
    }

    EventProgressContent(
        accounts = accounts,
        selectedId = (target as? WalkthroughTarget.Account)?.id,
        onSelect = {
            selected = it
            pickedId = 0
        },
        running = running,
        pickedId = activeId,
        onPick = {
            pickedId = it
            pickedServer = target.server
        },
        onBackToList = if (canGoBackToList(eventId == 0, chosenId, running)) {
            { pickedId = 0 }
        } else {
            null
        },
        info = info,
        onRetry = { attempt++ },
        missionSource = missionSource,
        names = names,
    )
}

internal fun activeEventId(chosenId: Int, running: RunningListState): Int =
    if (chosenId > 0) chosenId else (running as? RunningListState.Ready)?.events?.singleOrNull()?.id ?: 0

internal fun canGoBackToList(openedFromList: Boolean, chosenId: Int, running: RunningListState): Boolean =
    openedFromList && chosenId > 0 && (running as? RunningListState.Ready)?.events?.singleOrNull() == null

internal fun EventMissionsSource.forEvent(eventId: Int) = EventMissionsSource(
    state.map { s ->
        val overview = s.overview
        if (overview == null) {
            s
        } else {
            s.copy(overview = overview.copy(events = overview.events.filter { it.eventId == eventId }))
        }
    },
    recalculate,
    view,
    setMode,
    setView,
)

@Composable
internal fun EventProgressContent(
    accounts: List<CaptureAccount>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    running: RunningListState,
    pickedId: Int,
    onPick: (Int) -> Unit,
    onBackToList: (() -> Unit)?,
    info: EventInfoState,
    onRetry: () -> Unit,
    missionSource: EventMissionsSource?,
    names: GameNameMap = GameNameMap(),
) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis() / 1000
            delay(60_000)
        }
    }
    val backToList = onBackToList.takeIf { pickedId > 0 }
    backToList?.let { BackHandler(onBack = it) }

    CappedWidth {
        Column(Modifier.fillMaxSize()) {
            CompositionLocalProvider(LocalNavigateBack provides (backToList ?: LocalNavigateBack.current)) {
                Heading(stringResource(R.string.tools_event_walkthrough))
            }

            if (accounts.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth().testTag(EVENT_PROGRESS_ACCOUNTS_TAG),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(accounts, key = { it.id }) { account ->
                        FilterChip(
                            selected = account.id == selectedId,
                            onClick = { onSelect(account.id) },
                            label = { Text("${PlayerName.plain(account.displayName)} · ${account.server}") },
                            modifier = Modifier.testTag(eventProgressAccountTag(account.id)),
                        )
                    }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (pickedId == 0) {
                    EventPicker(running, now, onPick, onRetry)
                } else {
                    EventBody(
                        running = running,
                        eventId = pickedId,
                        info = info,
                        now = now,
                        onRetry = onRetry,
                        missionSource = missionSource,
                        names = names,
                    )
                }
            }
        }
    }
}

@Composable
private fun EventPicker(running: RunningListState, now: Long, onPick: (Int) -> Unit, onRetry: () -> Unit) {
    if (running is RunningListState.Ready && running.events.isEmpty()) {
        NoRunningEventState(Modifier.fillMaxSize().padding(16.dp))
        return
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.event_progress_pick), style = MaterialTheme.typography.titleMedium)
        when (running) {
            RunningListState.Loading -> Text(
                stringResource(R.string.event_missions_loading),
                Modifier.testTag(EVENT_PROGRESS_LOADING_TAG),
            )

            RunningListState.Failed -> FailedBlock(onRetry)

            is RunningListState.Ready -> running.events.forEach { event ->
                Card(
                    Modifier.fillMaxWidth().testTag(eventProgressEventTag(event.id)).clickable { onPick(event.id) },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    EventHeaderText(event.name, event, now, Modifier.padding(12.dp))
                }
            }
        }
    }
}

@Composable
private fun EventHeaderText(name: String, event: BasicEvent?, now: Long, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        if (event != null) {
            val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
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
            )
        }
    }
}

@Composable
private fun FailedBlock(onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("event-progress-failed")) {
        Text(stringResource(R.string.event_progress_failed), color = MaterialTheme.colorScheme.error)
        OutlinedButton(onClick = onRetry, modifier = Modifier.testTag(EVENT_PROGRESS_RETRY_TAG)) {
            Text(stringResource(R.string.event_progress_retry))
        }
    }
}

@Composable
private fun EventBody(
    running: RunningListState,
    eventId: Int,
    info: EventInfoState,
    now: Long,
    onRetry: () -> Unit,
    missionSource: EventMissionsSource?,
    names: GameNameMap,
) {
    val event = (running as? RunningListState.Ready)?.events?.firstOrNull { it.id == eventId }
    val ready = info as? EventInfoState.Ready
    val hasMissions = ready != null && EventKind.Mission in ready.detail.kinds && missionSource != null
    val headerName = ready?.detail?.name ?: event?.name.orEmpty()

    @Composable
    fun Cards() {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.testTag(EVENT_PROGRESS_HEADER_TAG), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                EventHeaderText(headerName, event, now)
            }
            when (info) {
                EventInfoState.Loading -> Text(
                    stringResource(R.string.event_missions_loading),
                    Modifier.testTag(EVENT_PROGRESS_LOADING_TAG),
                )

                EventInfoState.Failed -> FailedBlock(onRetry)

                is EventInfoState.Ready -> {
                    if (info.detail.kinds.isEmpty()) {
                        Text(
                            stringResource(R.string.event_progress_unknown_kind),
                            Modifier.testTag(EVENT_PROGRESS_UNKNOWN_TAG),
                        )
                    }
                    if (EventKind.Point in info.detail.kinds) {
                        PointsCard(info.progress.points, info.hasAccount, names)
                    }
                    if (EventKind.Lottery in info.detail.kinds) {
                        RouletteCard(info.progress.lotteries, info.hasAccount, names)
                    }
                }
            }
        }
    }

    if (hasMissions && missionSource != null) {
        Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Cards()
            Box(Modifier.weight(1f).fillMaxWidth().testTag(EVENT_PROGRESS_MISSIONS_TAG)) {
                MissionPane(missionSource, names)
            }
        }
    } else {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) { Cards() }
    }
}

@Composable
private fun MissionPane(source: EventMissionsSource, names: GameNameMap) {
    val state by remember(source) { source.state }.collectAsStateWithLifecycle(EventMissionUiState(loading = true))
    val view by remember(source) { source.view }.collectAsStateWithLifecycle(WalkthroughView.Chart)
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis() / 1000
            delay(60_000)
        }
    }
    DashboardEventMissionsSection(
        state,
        now,
        view,
        source.recalculate,
        source.setMode,
        source.setView,
        names,
    )
}

internal fun formatCount(value: Long): String = String.format(Locale.getDefault(), "%,d", value)

internal fun giftName(gift: RewardGift, names: GameNameMap): String {
    val label = when (gift.type) {
        "item" -> names.items[gift.objectId] ?: "#${gift.objectId}"
        "servant", "svt" -> names.servants[gift.objectId] ?: "#${gift.objectId}"
        "equip" -> names.equips[gift.objectId] ?: "#${gift.objectId}"
        else -> gift.type
    }
    return "$label ×${formatCount(gift.num)}"
}

@Composable
private fun SectionCard(title: String, tag: String, content: @Composable () -> Unit) {
    Card(
        Modifier.fillMaxWidth().testTag(tag),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun PointsCard(groups: List<PointGroupProgress>, hasAccount: Boolean, names: GameNameMap) {
    SectionCard(stringResource(R.string.event_progress_point_title), EVENT_PROGRESS_POINTS_TAG) {
        groups.forEach { group -> PointGroupRow(group, hasAccount, names) }
        if (!hasAccount) {
            Text(
                stringResource(R.string.event_progress_point_no_account),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PointGroupRow(group: PointGroupProgress, hasAccount: Boolean, names: GameNameMap) {
    Column(Modifier.testTag(pointGroupTag(group.groupId)), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (group.name.isNotBlank()) {
            Text(group.name, style = MaterialTheme.typography.labelLarge)
        }
        val points = group.points
        val achieved = group.achievedSteps
        if (hasAccount && points != null && achieved != null) {
            Text(
                stringResource(
                    R.string.event_progress_point_current,
                    formatCount(points),
                    formatCount(group.lastPoint),
                ),
                Modifier.testTag("event-progress-point-current:${group.groupId}"),
            )
            LinearProgressIndicator(
                progress = { if (group.lastPoint > 0) (points.toFloat() / group.lastPoint).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth(),
            )
            Text(
                stringResource(R.string.event_progress_point_steps, achieved, group.totalSteps),
                Modifier.testTag("event-progress-point-steps:${group.groupId}"),
                style = MaterialTheme.typography.bodySmall,
            )
            val next = group.nextReward
            val remaining = group.remaining
            if (next != null && remaining != null) {
                Text(
                    stringResource(
                        R.string.event_progress_point_next,
                        next.gifts.take(3).joinToString(", ") { giftName(it, names) },
                        formatCount(remaining),
                    ),
                    Modifier.testTag("event-progress-point-next:${group.groupId}"),
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text(
                    stringResource(R.string.event_progress_point_all_reached),
                    Modifier.testTag("event-progress-point-done:${group.groupId}"),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else {
            Text(
                stringResource(
                    R.string.event_progress_point_steps_total,
                    group.totalSteps,
                    formatCount(group.lastPoint),
                ),
                Modifier.testTag("event-progress-point-total:${group.groupId}"),
            )
        }
    }
}

@Composable
private fun RouletteCard(lotteries: List<LotteryProgress>, hasAccount: Boolean, names: GameNameMap) {
    SectionCard(stringResource(R.string.event_kind_lottery), EVENT_PROGRESS_ROULETTE_TAG) {
        lotteries.forEach { lottery ->
            Column(Modifier.testTag(lotteryTag(lottery.lotteryId)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val coin = names.items[lottery.itemId] ?: "#${lottery.itemId}"
                val box = lottery.boxProgress
                if (box != null) {
                    BoxProgressLines(lottery.lotteryId, box)
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                }
                lottery.held?.let {
                    Text(stringResource(R.string.event_progress_coins_held, coin, formatCount(it)))
                }
                if (box == null) {
                    Text(stringResource(R.string.event_progress_coins_per_spin, lottery.costPerDraw))
                }
                lottery.draws?.let {
                    Text(
                        stringResource(R.string.event_progress_spins, it.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()),
                        Modifier.testTag("event-progress-spins:${lottery.lotteryId}"),
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (box != null) {
                    Text(
                        stringResource(
                            R.string.event_progress_box_total,
                            box.total.box,
                            formatCount(box.total.drawn.toLong()),
                            formatCount(box.totalBoxSize.toLong()),
                        ),
                        Modifier.testTag("event-progress-box-total:${lottery.lotteryId}"),
                        fontWeight = FontWeight.Bold,
                    )
                } else {
                    lottery.drawsPerBox?.let { perBox ->
                        val boxes = lottery.boxes
                        val extra = lottery.extraDraws
                        if (boxes != null && extra != null) {
                            Text(
                                if (extra > 0) {
                                    stringResource(
                                        R.string.event_progress_rounds,
                                        formatCount(boxes),
                                        formatCount(extra),
                                    )
                                } else {
                                    stringResource(R.string.event_progress_rounds_even, formatCount(boxes))
                                },
                                Modifier.testTag("event-progress-rounds:${lottery.lotteryId}"),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(
                            stringResource(R.string.event_progress_box_size, formatCount(perBox.toLong())),
                            Modifier.testTag("event-progress-box-size:${lottery.lotteryId}"),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (boxes != null) {
                            Text(
                                stringResource(R.string.event_progress_rounds_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        if (!hasAccount) {
            Text(
                stringResource(R.string.event_progress_roulette_no_account),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (lotteries.any { it.boxProgress == null }) {
            Text(
                stringResource(R.string.event_progress_box_pending),
                Modifier.testTag(EVENT_PROGRESS_BOX_TAG),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun BoxProgressLines(lotteryId: Int, box: BoxProgress) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.event_progress_box_current, box.currentBox),
                Modifier.weight(1f).testTag("event-progress-box-current:$lotteryId"),
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(
                    R.string.event_progress_box_drawn,
                    formatCount(box.drawn.toLong()),
                    formatCount(box.boxSize.toLong()),
                ),
                Modifier.testTag("event-progress-box-drawn:$lotteryId"),
            )
        }
        LinearProgressIndicator(
            progress = { (box.drawn.toFloat() / box.boxSize).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            stringResource(R.string.event_progress_box_left, formatCount((box.boxSize - box.drawn).toLong())),
            Modifier.testTag("event-progress-box-left:$lotteryId"),
        )
    }
}
