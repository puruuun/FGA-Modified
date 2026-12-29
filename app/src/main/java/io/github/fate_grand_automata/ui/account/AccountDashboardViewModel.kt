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
import io.github.fate_grand_automata.capture.EventInfoLoaders
import io.github.fate_grand_automata.capture.EventInfoStore
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.GameNames
import io.github.fate_grand_automata.capture.QuestRecordsState
import io.github.fate_grand_automata.capture.RecordNameStatus
import io.github.fate_grand_automata.capture.RecordsKey
import io.github.fate_grand_automata.capture.RecordsLoader
import io.github.fate_grand_automata.capture.ServantBondTable
import io.github.fate_grand_automata.capture.ShopRecords
import io.github.fate_grand_automata.capture.ShopRecordsState
import io.github.fate_grand_automata.capture.chaldea.ChaldeaSyncManager
import io.github.fate_grand_automata.capture.eventInfoRawTables
import io.github.fate_grand_automata.capture.readUserQuest
import io.github.fate_grand_automata.capture.readUserShop
import io.github.fate_grand_automata.scripts.weekly.AtlasRouteRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onCompletion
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
    val names: GameNameMap = GameNameMap(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AccountDashboardViewModel @Inject constructor(
    repository: BattleLogRepository,
    @ApplicationContext context: Context,
) : ViewModel() {
    internal val battles = repository.entries.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(replayExpirationMillis = 0),
        emptyList(),
    )
    private val versions = mutableMapOf<String, StateFlow<DashboardVersion>>()

    private var customCache: GameNames? = null
    private fun nameCache() = customCache ?: GameNames(File(appContext.filesDir, "capture/names"))
    private val appContext = context
    private val progressLoader by lazy {
        DashboardProgressLoader(
            AtlasRouteRepository(File(appContext.cacheDir, "atlas-weekly")),
            EventInfoStore(File(appContext.cacheDir, "dashboard-events")),
            allowDownload = { !ChaldeaSyncManager.isScriptRunning },
        )
    }

    private suspend fun storedTable(userId: String, table: String): String? =
        withContext(Dispatchers.IO) { CaptureTracker.snapshot(userId)?.second?.rawTables?.get(table) }

    private val questRetries = MutableStateFlow(0)
    private fun questLoader() = nameCache().let { cache ->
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
    private fun shopLoader() = nameCache().let { cache ->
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
    private var customBondTables: (suspend (String) -> ServantBondTable?)? = null
    private val loadBondTable: suspend (String) -> ServantBondTable? = { server ->
        val custom = customBondTables
        if (custom != null) {
            custom(server)
        } else {
            EventInfoLoaders.shared(appContext.cacheDir).bondTable(server).table
        }
    }

    internal constructor(
        repository: BattleLogRepository,
        context: Context,
        namesCache: GameNames,
        bondTables: suspend (String) -> ServantBondTable? = { null },
    ) : this(repository, context) {
        customCache = namesCache
        customBondTables = bondTables
    }

    init {
        viewModelScope.launch(Dispatchers.IO) { CaptureTracker.init(appContext) }
    }

    // #258
    internal fun account(userId: String): StateFlow<DashboardVersion> = versions.getOrPut(userId) {
        flow { emitAll(observeAccount(userId)) }
            .onCompletion { CaptureTracker.releaseState(userId) }
            .flowOn(Dispatchers.IO)
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(replayExpirationMillis = 0),
                DashboardVersion(loading = true),
            )
    }

    private fun observeAccount(userId: String): Flow<DashboardVersion> {
        val cache = nameCache()
        val bondTables = mutableMapOf<String, ServantBondTable>()
        var names = GameNameMap()
        val projection = DashboardProjectionCache()
        var lastRevision: Long? = null
        var lastServer: String? = null
        var lastData: DashboardData? = null
        return CaptureTracker.accounts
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
                    names = if (tables == null) {
                        GameNameMap()
                    } else {
                        cache.dashboardTables(listOf(tables), hasJpAccount = server == "JP")
                    }
                    projection.getTables(tables, names).also {
                        lastRevision = profile?.revision
                        lastServer = server
                        lastData = it
                    }
                }
                DashboardVersion(
                    data,
                    profile?.displayName,
                    profile?.friendCount,
                    server,
                    loading = false,
                    names = names,
                )
            }
            .flatMapLatest { version -> withBondTable(version, bondTables) }
    }

    private fun withBondTable(
        version: DashboardVersion,
        bondTables: MutableMap<String, ServantBondTable>,
    ): Flow<DashboardVersion> = flow {
        val data = version.data
        if (data?.servants.isNullOrEmpty()) {
            emit(version)
            return@flow
        }
        val known = bondTables[version.server]
        emit(if (known == null) version else version.copy(data = data.copy(bondTable = known)))
        val loaded = loadBondTable(version.server)
        if (loaded != null && loaded !== known) {
            bondTables[version.server] = loaded
            emit(version.copy(data = data.copy(bondTable = loaded)))
        }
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
        questLoader().load(userId, recordKeys(userId), questRetries)
            .catch { emit(QuestRecordsState(records = emptyList(), names = RecordNameStatus.Missing)) }
            .flowOn(Dispatchers.IO)

    internal fun retryQuestNames() {
        questRetries.value++
    }

    internal fun shopRecords(userId: String): Flow<ShopRecordsState> =
        shopLoader().load(userId, recordKeys(userId), shopRetries)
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

    internal fun pastEvents(userId: String): PastEventsSource = pastEventsSource(
        loader = EventInfoLoaders.shared(appContext.cacheDir),
        keys = recordKeys(userId),
        readRaw = {
            withContext(Dispatchers.IO) { CaptureTracker.snapshot(userId)?.second?.let(::eventInfoRawTables) }
        },
    )
}
