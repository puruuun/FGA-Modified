package io.github.fate_grand_automata.ui.account

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.battlelog.BattleLogRepository
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.DashboardData
import io.github.fate_grand_automata.capture.DashboardProgress
import io.github.fate_grand_automata.capture.DashboardProgressLoader
import io.github.fate_grand_automata.capture.DashboardProjectionCache
import io.github.fate_grand_automata.capture.DashboardStateTables
import io.github.fate_grand_automata.capture.EventInfoStore
import io.github.fate_grand_automata.capture.EventMissionLoader
import io.github.fate_grand_automata.capture.EventMissionStore
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.GameNames
import io.github.fate_grand_automata.capture.QuestRecordsState
import io.github.fate_grand_automata.capture.RecordNameStatus
import io.github.fate_grand_automata.capture.RecordsKey
import io.github.fate_grand_automata.capture.RecordsLoader
import io.github.fate_grand_automata.capture.ShopRecords
import io.github.fate_grand_automata.capture.ShopRecordsState
import io.github.fate_grand_automata.capture.chaldea.ChaldeaSyncManager
import io.github.fate_grand_automata.capture.eventMissionRawTables
import io.github.fate_grand_automata.capture.readUserQuest
import io.github.fate_grand_automata.capture.readUserShop
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.key
import io.github.fate_grand_automata.prefs.core.walkthroughModeOf
import io.github.fate_grand_automata.prefs.core.walkthroughViewOf
import io.github.fate_grand_automata.scripts.weekly.AtlasRouteRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    repository: BattleLogRepository,
    @ApplicationContext context: Context,
    private val prefs: PrefsCore,
) : ViewModel() {
    internal val names = MutableStateFlow(GameNameMap())
    internal val battles = repository.entries.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        emptyList(),
    )
    private val versions = mutableMapOf<String, StateFlow<DashboardVersion>>()

    private var customCache: GameNames? = null
    private val cache by lazy { customCache ?: GameNames(File(context.filesDir, "capture/names")) }
    private val appContext = context
    private val progressLoader by lazy {
        DashboardProgressLoader(
            AtlasRouteRepository(File(appContext.cacheDir, "atlas-weekly")),
            EventInfoStore(File(appContext.cacheDir, "dashboard-events")),
            allowDownload = { !ChaldeaSyncManager.isScriptRunning },
        )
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
            EventMissionStore(File(appContext.cacheDir, "event-missions"), allowDownload = {
                !ChaldeaSyncManager.isScriptRunning
            }),
            allowDownload = { !ChaldeaSyncManager.isScriptRunning },
        )
    }
    private val eventMissionSources = mutableMapOf<String, EventMissionsSource>()

    internal fun eventMissions(userId: String): EventMissionsSource = eventMissionSources.getOrPut(userId) {
        val keys = account(userId).map { version ->
            version.data?.takeIf { it.hasEventMissions && version.server in setOf("KR", "JP") }
                ?.let { EventMissionKey(version.server, it.lastUpdateTime) }
        }
        val mode = prefs.walkthroughMode.asFlow().map(::walkthroughModeOf)
        val controller = EventMissionController(
            viewModelScope,
            keys,
            mode,
            read = { withContext(Dispatchers.IO) { CaptureTracker.loadState(userId)?.let(::eventMissionRawTables) } },
            load = { server, raw, m, recalculate, now -> eventMissionLoader.load(server, raw, m, recalculate, now) },
        )
        EventMissionsSource(
            controller.state,
            controller::recalculate,
            prefs.walkthroughView.asFlow().map(::walkthroughViewOf),
            { prefs.walkthroughMode.set(it.key()) },
            { prefs.walkthroughView.set(it.key()) },
        )
    }

    internal constructor(repository: BattleLogRepository, context: Context, namesCache: GameNames) : this(
        repository,
        context,
        PrefsCore(
            PrefMaker(context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)),
            context,
        ),
    ) {
        customCache = namesCache
    }

    init {
        viewModelScope.launch(Dispatchers.IO) { CaptureTracker.init(appContext) }
    }

    // #258
    internal fun account(userId: String): StateFlow<DashboardVersion> = versions.getOrPut(userId) {
        val projection = DashboardProjectionCache()
        var lastRevision: Long? = null
        var lastServer: String? = null
        var lastData: DashboardData? = null
        CaptureTracker.accounts
            .onStart { CaptureTracker.init(appContext) }
            .map { accounts -> accounts.find { it.id == userId } }
            .distinctUntilChangedBy { p ->
                listOf(p?.revision, p?.displayName, p?.friendCount, p?.friendUpdatedAt, p?.server)
            }
            .mapLatest { profile ->
                val server = profile?.server ?: "KR"
                val data = if (profile != null && lastData != null && profile.revision == lastRevision &&
                    server == lastServer
                ) {
                    lastData
                } else {
                    val state = if (profile == null) null else CaptureTracker.loadState(userId)
                    val tables = state?.let(::DashboardStateTables)
                    val atlas = if (tables ==
                        null
                    ) {
                        names.value
                    } else {
                        cache.dashboardTables(listOf(tables), hasJpAccount = server == "JP")
                    }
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

    // #730
    internal fun questRecords(userId: String): Flow<QuestRecordsState> =
        questLoader.load(userId, recordKeys(userId), questRetries)
            .catch { emit(QuestRecordsState(records = emptyList(), names = RecordNameStatus.Missing)) }
            .flowOn(Dispatchers.IO)

    internal fun retryQuestNames() {
        questRetries.value++
    }

    internal fun shopRecords(userId: String): Flow<ShopRecordsState> =
        shopLoader.load(userId, recordKeys(userId), shopRetries)
            .catch {
                emit(
                    ShopRecordsState(
                        records = ShopRecords(emptyList(), emptyList(), emptyList()),
                        names = RecordNameStatus.Missing,
                    ),
                )
            }
            .flowOn(Dispatchers.IO)

    internal fun retryShopNames() {
        shopRetries.value++
    }

    override fun onCleared() {
        versions.keys.forEach(CaptureTracker::releaseState)
    }
}
