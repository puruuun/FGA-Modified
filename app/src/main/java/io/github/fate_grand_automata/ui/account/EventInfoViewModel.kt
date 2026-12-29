package io.github.fate_grand_automata.ui.account

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.EventInfoLoader
import io.github.fate_grand_automata.capture.EventInfoLoaders
import io.github.fate_grand_automata.capture.EventInfoRawTables
import io.github.fate_grand_automata.capture.runningEventAccountData
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.scripts.event.EventDetail
import io.github.fate_grand_automata.scripts.event.EventInfo
import io.github.fate_grand_automata.scripts.event.EventInfoProgress
import io.github.fate_grand_automata.scripts.event.EventKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

internal sealed interface RunningListState {
    data object Loading : RunningListState

    data object Failed : RunningListState

    data class Ready(val events: List<BasicEvent>, val cacheOnly: Boolean) : RunningListState
}

internal sealed interface EventInfoState {
    data object Loading : EventInfoState

    data object Failed : EventInfoState

    data class Ready(
        val detail: EventDetail,
        val progress: EventInfoProgress,
        val hasAccount: Boolean,
        val cacheOnly: Boolean,
    ) : EventInfoState
}

internal fun accountForEvent(server: String, accounts: List<CaptureAccount>): CaptureAccount? =
    accounts.firstOrNull { it.server == server }

internal suspend fun loadRunningList(loader: EventInfoLoader, server: String, now: Long): RunningListState {
    val result = loader.running(server, now)
    val running = result.events?.running ?: return RunningListState.Failed
    return RunningListState.Ready(running, result.fromCache)
}

internal suspend fun loadEventInfo(
    loader: EventInfoLoader,
    server: String,
    eventId: Int,
    readAccount: suspend (EventDetail) -> EventInfoRawTables?,
): EventInfoState {
    val result = loader.runningDetail(server, eventId)
    val detail = result.detail ?: return EventInfoState.Failed
    val raw = readAccount(detail)
    val account = raw?.let { runningEventAccountData(it, detail) }
    return EventInfoState.Ready(detail, EventInfo.progress(detail, account), raw != null, result.fromCache)
}

@HiltViewModel
class EventInfoViewModel @Inject constructor(@ApplicationContext context: Context, internal val prefs: PrefsCore) :
    ViewModel() {
    private val appContext = context
    internal val accounts: StateFlow<List<CaptureAccount>> = CaptureTracker.accounts
    private var customLoader: EventInfoLoader? = null
    private val loader by lazy { customLoader ?: EventInfoLoaders.shared(appContext.cacheDir) }

    init {
        viewModelScope.launch(Dispatchers.IO) { CaptureTracker.init(appContext) }
    }

    internal constructor(context: Context, prefs: PrefsCore, loader: EventInfoLoader) : this(context, prefs) {
        customLoader = loader
    }

    internal suspend fun running(server: String): RunningListState =
        loadRunningList(loader, server, System.currentTimeMillis() / 1000)

    internal suspend fun event(
        target: WalkthroughTarget,
        eventId: Int,
        missionInfo: (suspend (WalkthroughTarget.Account) -> EventInfoRawTables?)? = null,
    ): EventInfoState = loadEventInfo(loader, target.server, eventId) { detail ->
        when {
            target !is WalkthroughTarget.Account -> null
            missionInfo != null && EventKind.Mission in detail.kinds -> missionInfo(target)
            else -> withContext(Dispatchers.IO) { CaptureTracker.eventInfo(target.id) }
        }
    }
}
