package io.github.fate_grand_automata.ui.account

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.battlelog.BattleLogRepository
import io.github.fate_grand_automata.capture.*
import io.github.fate_grand_automata.capture.chaldea.ChaldeaSyncManager
import io.github.fate_grand_automata.scripts.weekly.AtlasRouteRepository
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File
import javax.inject.Inject

internal data class DashboardVersion(
    val data: DashboardData? = null,
    val displayName: String? = null,
    val friendCount: Int? = null,
    val server: String = "KR",
    val loading: Boolean = false,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AccountDashboardViewModel @Inject constructor(
    repository: BattleLogRepository, @ApplicationContext context: Context,
) : ViewModel() {
    internal val names = MutableStateFlow(GameNameMap())
    internal val battles = repository.entries.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    private val versions = mutableMapOf<String, StateFlow<DashboardVersion>>()

    private var customCache: GameNames? = null
    private val cache by lazy { customCache ?: GameNames(File(context.filesDir, "capture/names")) }
    private val appContext = context
    private val progressLoader by lazy {
        DashboardProgressLoader(AtlasRouteRepository(File(appContext.cacheDir, "atlas-weekly")), EventInfoStore(File(appContext.cacheDir, "dashboard-events")),
            allowDownload = { !ChaldeaSyncManager.isScriptRunning })
    }

    private suspend fun storedTable(userId: String, table: String): String? =
        withContext(Dispatchers.IO) { CaptureTracker.loadState(userId)?.rawTables?.get(table) }

    private val questRetries = MutableStateFlow(0)
    private val questLoader by lazy {
        RecordsLoader(
            readTable = { id -> storedTable(id, "userQuest") },
            parse = ::readUserQuest,
            names = { server, allowDownload, force -> cache.questWars(server, allowDownload, force) },
            hasNames = { it.isNotEmpty() },
            project = { read, wars -> io.github.fate_grand_automata.capture.questRecords(read, wars) },
            scriptRunning = ChaldeaSyncManager.scriptActive,
            isScriptRunning = { ChaldeaSyncManager.isScriptRunning },
        )
    }
    private val shopRetries = MutableStateFlow(0)
    private val shopLoader by lazy {
        RecordsLoader(
            readTable = { id -> storedTable(id, "userShop") },
            parse = ::readUserShop,
            names = { server, allowDownload, force -> cache.shopNames(server, allowDownload, force) },
            hasNames = { it.complete },
            project = { read, lists -> io.github.fate_grand_automata.capture.shopRecords(read, lists) },
            scriptRunning = ChaldeaSyncManager.scriptActive,
            isScriptRunning = { ChaldeaSyncManager.isScriptRunning },
        )
    }
    private val eventMissionLoader by lazy {
        EventMissionLoader(
            EventMissionStore(File(appContext.cacheDir, "event-missions"), allowDownload = { !ChaldeaSyncManager.isScriptRunning }),
            allowDownload = { !ChaldeaSyncManager.isScriptRunning },
        )
    }
    private val eventMissionSources = mutableMapOf<String, EventMissionsSource>()

    internal fun eventMissions(userId: String): EventMissionsSource = eventMissionSources.getOrPut(userId) {
        val keys = account(userId).map { version ->
            version.data?.takeIf { it.hasEventMissions && version.server in setOf("KR", "JP") }
                ?.let { EventMissionKey(version.server, it.snapshotTime) }
        }
        val controller = EventMissionController(
            viewModelScope, keys,
            read = { withContext(Dispatchers.IO) { CaptureTracker.loadState(userId)?.let(::eventMissionRawTables) } },
            load = { server, raw, off, recalculate, now -> eventMissionLoader.load(server, raw, off, recalculate, now) },
        )
        EventMissionsSource(controller.state, controller::recalculate, controller::setOff)
    }

    internal constructor(repository: BattleLogRepository, context: Context, namesCache: GameNames) : this(repository, context) {
        customCache = namesCache
    }

    init {
        viewModelScope.launch(Dispatchers.IO) { CaptureTracker.init(appContext) }
    }

    /**
     * The account's state is read from disk when this account changes and is dropped after the projection and the
     * names are built (issue #258); only the current accounts stay resident in the tracker.
     */
    internal fun account(userId: String): StateFlow<DashboardVersion> = versions.getOrPut(userId) {
        val projection = DashboardProjectionCache()
        var lastRevision: Long? = null
        var lastServer: String? = null
        var lastData: DashboardData? = null
        CaptureTracker.accounts
            .onStart { CaptureTracker.init(appContext) }
            .map { accounts -> accounts.find { it.id == userId } }
            .distinctUntilChangedBy { p -> listOf(p?.revision, p?.displayName, p?.friendCount, p?.friendUpdatedAt, p?.server) }
            .mapLatest { profile ->
                val server = profile?.server ?: "KR"
                val data = if (profile != null && lastData != null && profile.revision == lastRevision && server == lastServer) {
                    lastData
                } else {
                    val state = if (profile == null) null else CaptureTracker.loadState(userId)
                    val tables = state?.let(::DashboardStateTables)
                    val atlas = if (tables == null) names.value else cache.dashboardTables(listOf(tables), hasJpAccount = server == "JP")
                    names.value = atlas
                    projection.getTables(tables, atlas).also {
                        lastRevision = profile?.revision
                        lastServer = server
                        lastData = it
                    }
                }
                DashboardVersion(data, profile?.displayName, profile?.friendCount, server, loading = false)
            }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardVersion(loading = true))
    }

    /**
     * The "in progress" block lags behind [account] on purpose: the dashboard renders from the stored state first and
     * the block fills in when the master data has been read, or downloaded when it was not cached.
     */
    internal fun progress(userId: String): Flow<DashboardProgress> = account(userId)
        .map { it.data?.progressInput to it.server }
        .distinctUntilChanged()
        .flatMapLatest { (input, server) -> progressLoader.load(input, server) }
        .catch { emit(DashboardProgress()) }
        .flowOn(Dispatchers.IO)

    private fun recordKeys(userId: String) = CaptureTracker.accounts
        .onStart { CaptureTracker.init(appContext) }
        .mapNotNull { accounts -> accounts.find { it.id == userId } }
        .map { RecordsKey(it.revision, it.server) }

    /**
     * The quest records block's data. A cold flow, not shared: it runs only while the block collects it, so leaving the
     * tab drops the records (#730).
     */
    internal fun questRecords(userId: String): Flow<QuestRecordsState> =
        questLoader.load(userId, recordKeys(userId), questRetries)
            .catch { emit(QuestRecordsState(records = emptyList(), names = RecordNameStatus.Missing)) }
            .flowOn(Dispatchers.IO)

    internal fun retryQuestNames() { questRetries.value++ }

    /** The shop records block's data, collected and dropped like [questRecords]. */
    internal fun shopRecords(userId: String): Flow<ShopRecordsState> =
        shopLoader.load(userId, recordKeys(userId), shopRetries)
            .catch { emit(ShopRecordsState(records = ShopRecords(emptyList(), emptyList(), emptyList()), names = RecordNameStatus.Missing)) }
            .flowOn(Dispatchers.IO)

    internal fun retryShopNames() { shopRetries.value++ }
}
