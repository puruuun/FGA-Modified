package io.github.fate_grand_automata.ui.account

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.EventInfoRawTables
import io.github.fate_grand_automata.capture.EventMissionLoader
import io.github.fate_grand_automata.capture.EventMissionOverview
import io.github.fate_grand_automata.capture.EventMissionRawTables
import io.github.fate_grand_automata.capture.EventMissionStore
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.GameNames
import io.github.fate_grand_automata.capture.chaldea.ChaldeaSyncManager
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.WalkthroughView
import io.github.fate_grand_automata.prefs.core.key
import io.github.fate_grand_automata.prefs.core.walkthroughModeOf
import io.github.fate_grand_automata.prefs.core.walkthroughViewOf
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

internal val WALKTHROUGH_SERVERS = setOf("KR", "JP")

internal sealed interface WalkthroughTarget {
    val server: String

    data class Account(val id: String, override val server: String) : WalkthroughTarget

    data class NoAccount(override val server: String) : WalkthroughTarget
}

internal fun walkthroughAccounts(accounts: List<CaptureAccount>, captureAvailable: Boolean): List<CaptureAccount> =
    if (captureAvailable) accounts.filter { it.server in WALKTHROUGH_SERVERS } else emptyList()

internal fun walkthroughTarget(
    accounts: List<CaptureAccount>,
    selectedId: String?,
    appLanguage: String,
): WalkthroughTarget {
    val account = accounts.firstOrNull { it.id == selectedId } ?: accounts.firstOrNull()
    return if (account != null) {
        WalkthroughTarget.Account(account.id, account.server)
    } else {
        WalkthroughTarget.NoAccount(if (appLanguage.lowercase().startsWith("ko")) "KR" else "JP")
    }
}

internal fun walkthroughKeys(target: WalkthroughTarget, accounts: Flow<List<CaptureAccount>>): Flow<EventMissionKey?> =
    when (target) {
        is WalkthroughTarget.Account -> accounts.map { list ->
            list.find { it.id == target.id }?.let { EventMissionKey(it.server, it.lastUpdateTime) }
        }

        is WalkthroughTarget.NoAccount -> flowOf(EventMissionKey(target.server, 0))
    }

internal fun walkthroughSource(
    scope: CoroutineScope,
    target: WalkthroughTarget,
    accounts: Flow<List<CaptureAccount>>,
    readAccount: suspend (String) -> EventMissionRawTables?,
    load: suspend (
        server: String,
        raw: EventMissionRawTables?,
        mode: WalkthroughMode,
        recalculate: Boolean,
        now: Long,
    ) -> EventMissionOverview,
    mode: Flow<WalkthroughMode>,
    view: Flow<WalkthroughView>,
    setMode: (WalkthroughMode) -> Unit,
    setView: (WalkthroughView) -> Unit,
): EventMissionsSource {
    val controller = EventMissionController(
        scope,
        walkthroughKeys(target, accounts),
        mode,
        read = {
            when (target) {
                is WalkthroughTarget.Account -> readAccount(target.id)
                is WalkthroughTarget.NoAccount -> null
            }
        },
        load = load,
    )
    return EventMissionsSource(controller.state, controller::recalculate, view, setMode, setView)
}

@HiltViewModel
class EventWalkthroughViewModel @Inject constructor(
    @ApplicationContext context: Context,
    internal val prefs: PrefsCore,
) : ViewModel() {
    private val appContext = context
    internal val accounts: StateFlow<List<CaptureAccount>> = CaptureTracker.accounts
    private val names by lazy { GameNames(File(appContext.filesDir, "capture/names")) }
    private val loader by lazy {
        EventMissionLoader(
            EventMissionStore(File(appContext.cacheDir, "event-missions"), allowDownload = {
                !ChaldeaSyncManager.isScriptRunning
            }),
            allowDownload = { !ChaldeaSyncManager.isScriptRunning },
        )
    }
    private val sources = mutableMapOf<WalkthroughTarget, EventMissionsSource>()

    init {
        viewModelScope.launch(Dispatchers.IO) { CaptureTracker.init(appContext) }
    }

    private suspend fun readMissions(id: String) = withContext(Dispatchers.IO) { CaptureTracker.eventMissions(id) }

    internal suspend fun firstMissionInfo(target: WalkthroughTarget.Account, active: Boolean): EventInfoRawTables? {
        if (!active || target in sources) return withContext(Dispatchers.IO) { CaptureTracker.eventInfo(target.id) }
        return coroutineScope {
            val lifetime = Job(viewModelScope.coroutineContext.job)
            val info = CompletableDeferred<EventInfoRawTables?>(lifetime)
            var pending: CompletableDeferred<EventInfoRawTables?>? = info
            val source = createSource(target, viewModelScope + lifetime) { id ->
                val request = pending
                if (request == null || request.isCompleted) {
                    readMissions(id)
                } else {
                    val both = withContext(Dispatchers.IO) { CaptureTracker.runningMissions(id) }
                    request.complete(both?.info)
                    both?.missions
                }
            }
            sources[target] = source
            val subscription = launch {
                source.state.first { !it.loading }
                info.complete(null)
            }
            try {
                info.await()
            } catch (cancelled: CancellationException) {
                if (sources[target] === source) sources.remove(target)
                lifetime.cancel()
                throw cancelled
            } finally {
                pending = null
                subscription.cancel()
            }
        }
    }

    internal fun source(target: WalkthroughTarget): EventMissionsSource = sources.getOrPut(target) {
        createSource(target, viewModelScope, ::readMissions)
    }

    private fun createSource(
        target: WalkthroughTarget,
        scope: CoroutineScope,
        readAccount: suspend (String) -> EventMissionRawTables?,
    ): EventMissionsSource = walkthroughSource(
        scope,
        target,
        CaptureTracker.accounts,
        readAccount = readAccount,
        load = { server, raw, m, recalculate, now -> loader.load(server, raw, m, recalculate, now) },
        mode = prefs.walkthroughMode.asFlow().map(::walkthroughModeOf),
        view = prefs.walkthroughView.asFlow().map(::walkthroughViewOf),
        setMode = { prefs.walkthroughMode.set(it.key()) },
        setView = { prefs.walkthroughView.set(it.key()) },
    )

    internal fun names(target: WalkthroughTarget): Flow<GameNameMap> = flow {
        val tables = when (target) {
            is WalkthroughTarget.Account -> CaptureTracker.walkthroughNames(target.id, target.server)
            is WalkthroughTarget.NoAccount -> null
        }
        emit(names.dashboardTables(listOfNotNull(tables), hasJpAccount = target.server == "JP"))
    }.catch { emit(GameNameMap()) }.flowOn(Dispatchers.IO)
}
