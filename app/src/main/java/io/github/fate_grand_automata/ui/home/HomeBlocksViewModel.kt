package io.github.fate_grand_automata.ui.home

import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.battlelog.BattleLogRepository
import io.github.fate_grand_automata.capture.AtlasBasic
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.DailyChanges
import io.github.fate_grand_automata.capture.DashboardProgressLoader
import io.github.fate_grand_automata.capture.DashboardStateTables
import io.github.fate_grand_automata.capture.EventInfoLoader
import io.github.fate_grand_automata.capture.EventInfoLoaders
import io.github.fate_grand_automata.capture.EventInfoRawTables
import io.github.fate_grand_automata.capture.EventInfoStore
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.GameNames
import io.github.fate_grand_automata.capture.RouletteLine
import io.github.fate_grand_automata.capture.RunningEventsResult
import io.github.fate_grand_automata.capture.captureFeaturesAvailable
import io.github.fate_grand_automata.capture.chaldea.ChaldeaSyncManager
import io.github.fate_grand_automata.capture.eventInfoRawTables
import io.github.fate_grand_automata.capture.homeRouletteLines
import io.github.fate_grand_automata.capture.projectProgressInput
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.RecentChangePrefsCore
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.weekly.AtlasRouteRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
internal class HomeBlocksViewModel internal constructor(
    private val loadRunning: suspend (String, Long) -> RunningEventsResult,
    accountServers: Flow<List<String>>,
    eventServers: Flow<List<String>>,
    accountEvents: Flow<List<AccountEventProgress>>,
    itemKeys: Flow<List<String>>,
    private val nowSeconds: () -> Long,
    entries: Flow<List<BattleLogEntry>>,
    changeAccounts: Flow<List<ChangesAccount>>,
    periodDays: Flow<Int>,
    private val loadChanges: (userId: String, period: Int, keys: List<String>) -> DailyChanges,
    private val itemRows: (list: String, server: String) -> Map<Long, AtlasBasic>,
    private val worker: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        repository: BattleLogRepository,
        prefs: PrefsCore,
    ) : this(
        EventInfoLoaders.shared(context.cacheDir)::running,
        CaptureTracker.accounts
            .onStart { withContext(Dispatchers.IO) { CaptureTracker.init(context) } }
            .map { accounts -> accounts.map { it.server } },
        prefs.recentChange.eventServer.asFlow().map(RecentChangePrefsCore::eventServers),
        homeAccountEvents(
            CaptureTracker.accounts.onStart { withContext(Dispatchers.IO) { CaptureTracker.init(context) } },
            prefs.captureTrackerEnabled.asFlow(),
            DashboardProgressLoader(
                AtlasRouteRepository(File(context.cacheDir, "atlas-weekly")),
                EventInfoStore(File(context.cacheDir, "dashboard-events")),
                allowDownload = { !ChaldeaSyncManager.isScriptRunning },
            ),
            rouletteFor = homeRoulette(EventInfoLoaders.shared(context.cacheDir)),
        ),
        prefs.recentChange.items.asFlow().map(::homeItemKeys),
        { System.currentTimeMillis() / 1000 },
        repository.entries,
        combine(
            CaptureTracker.accounts.onStart { withContext(Dispatchers.IO) { CaptureTracker.init(context) } },
            prefs.captureTrackerEnabled.asFlow(),
        ) { accounts, enabled ->
            if (captureFeaturesAvailable(enabled, Build.VERSION.SDK_INT)) {
                accounts.map { ChangesAccount(it.id, it.displayName, it.lastUpdateTime) }
            } else {
                emptyList()
            }
        },
        prefs.recentChange.periodDays.asFlow().map(RecentChangePrefsCore::normalize),
        { id, period, keys -> CaptureTracker.recentChangesNow(id, period, keys) },
        GameNames(File(context.filesDir, "capture/names"))::cachedRows,
    )

    private val refreshes = MutableStateFlow(-1)

    fun refresh() = refreshes.update { it + 1 }

    private val progress: StateFlow<List<AccountEventProgress>> = accountEvents
        .flowOn(worker)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), emptyList())

    val events: StateFlow<HomeEventsState?> = combine(
        combine(
            accountServers.distinctUntilChanged(),
            eventServers.distinctUntilChanged(),
            refreshes.filter { it >= 0 },
        ) { servers, chosen, _ -> chosen to servers }
            .mapLatest { (chosen, servers) -> loadHomeEvents(chosen, servers, nowSeconds(), loadRunning) },
        progress,
    ) { state, accounts -> state.copy(progress = accounts) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(HOME_STOP_TIMEOUT_MS, replayExpirationMillis = 0), null)

    val recent: StateFlow<RecentRunsState?> = entries
        .map(::recentRunsState)
        .flowOn(worker)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(HOME_STOP_TIMEOUT_MS, replayExpirationMillis = 0), null)

    val changeAccounts: StateFlow<List<ChangesAccount>> = changeAccounts
        .flowOn(worker)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(HOME_STOP_TIMEOUT_MS, replayExpirationMillis = 0),
            emptyList(),
        )

    val period: StateFlow<Int> = periodDays
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(HOME_STOP_TIMEOUT_MS), RecentChangePrefsCore.DEFAULT)

    val keys: StateFlow<List<String>> = itemKeys
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(HOME_STOP_TIMEOUT_MS), HOME_DEFAULT_ITEM_KEYS)

    suspend fun changes(userId: String, period: Int, keys: List<String>): DailyChanges =
        withContext(Dispatchers.IO) { loadChanges(userId, period, keys) }

    suspend fun itemNames(): GameNameMap = withContext(Dispatchers.IO) { homeItemNames(itemRows) }
}

internal const val HOME_STOP_TIMEOUT_MS = 5_000L

internal fun homeItemNames(rows: (list: String, server: String) -> Map<Long, AtlasBasic>): GameNameMap {
    val merged = rows("nice_item", "JP") + rows("nice_item", "KR")
    return GameNameMap(
        items = merged.mapNotNull { (id, row) -> row.name?.takeIf { it.isNotBlank() }?.let { id to it } }.toMap(),
        itemIcons = merged.mapNotNull { (id, row) -> row.icon?.let { id to it } }.toMap(),
        itemData = merged,
    )
}

internal fun homeAccountEvents(
    accounts: Flow<List<CaptureAccount>>,
    enabled: Flow<Boolean>,
    loader: DashboardProgressLoader,
    loadState: (String) -> AccountState? = CaptureTracker::loadState,
    releaseState: (String) -> Unit = CaptureTracker::releaseState,
    io: CoroutineDispatcher = Dispatchers.IO,
    rouletteFor: suspend (server: String, raw: EventInfoRawTables) -> List<RouletteLine> = { _, _ -> emptyList() },
): Flow<List<AccountEventProgress>> = flow {
    val read = ConcurrentHashMap.newKeySet<String>()
    try {
        emitAll(homeAccountEventsRead(accounts, enabled, loader, loadState, read, rouletteFor))
    } finally {
        withContext(NonCancellable) { read.forEach(releaseState) }
    }
}.flowOn(io)

private fun homeAccountEventsRead(
    accounts: Flow<List<CaptureAccount>>,
    enabled: Flow<Boolean>,
    loader: DashboardProgressLoader,
    loadState: (String) -> AccountState?,
    read: MutableSet<String>,
    rouletteFor: suspend (String, EventInfoRawTables) -> List<RouletteLine>,
): Flow<List<AccountEventProgress>> = combine(accounts, enabled) { list, on ->
    if (captureFeaturesAvailable(on, Build.VERSION.SDK_INT)) {
        list.filter { it.server == "KR" || it.server == "JP" }
    } else {
        emptyList()
    }
}
    .distinctUntilChanged { old, new ->
        old.map { listOf(it.id, it.revision, it.server, it.lastUpdateTime, it.displayName) } ==
            new.map { listOf(it.id, it.revision, it.server, it.lastUpdateTime, it.displayName) }
    }
    .mapLatest { list ->
        list.map { account ->
            read += account.id
            val state = loadState(account.id)
            val input = state?.let {
                val tables = DashboardStateTables(it)
                projectProgressInput(
                    it.snapshotTime,
                    tables.rows("userEventMission"),
                    tables.rows("userEventPoint"),
                )
            }
            val events = input?.let { loader.eventLines(it, account.server, network = true) }.orEmpty()
            val roulette = state?.let(::eventInfoRawTables)?.let { rouletteFor(account.server, it) }.orEmpty()
            AccountEventProgress(
                account.server,
                account.id,
                account.displayName,
                account.lastUpdateTime,
                events,
                roulette,
            )
        }
    }
    .catch { emit(emptyList()) }

internal fun homeRoulette(loader: EventInfoLoader): suspend (String, EventInfoRawTables) -> List<RouletteLine> =
    { server, raw ->
        val running = loader.running(server, System.currentTimeMillis() / 1000).events?.running.orEmpty()
        homeRouletteLines(raw, running) { loader.runningDetail(server, it).detail }
    }
