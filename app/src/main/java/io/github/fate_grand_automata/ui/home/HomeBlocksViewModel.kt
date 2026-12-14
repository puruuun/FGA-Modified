package io.github.fate_grand_automata.ui.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.battlelog.BattleLogRepository
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.EventInfoLoader
import io.github.fate_grand_automata.capture.EventMissionStore
import io.github.fate_grand_automata.capture.RunningEventsResult
import io.github.fate_grand_automata.capture.chaldea.ChaldeaSyncManager
import io.github.fate_grand_automata.ui.prefs.LanguagePref
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
internal class HomeBlocksViewModel internal constructor(
    private val loadRunning: suspend (String, Long) -> RunningEventsResult,
    accountServers: Flow<List<String>>,
    private val appLanguage: () -> String,
    private val nowSeconds: () -> Long,
    entries: Flow<List<BattleLogEntry>>,
) : ViewModel() {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        repository: BattleLogRepository,
    ) : this(
        EventInfoLoader(
            EventMissionStore(File(context.cacheDir, "event-missions"), allowDownload = {
                !ChaldeaSyncManager.isScriptRunning
            }),
        )::running,
        CaptureTracker.accounts
            .onStart { withContext(Dispatchers.IO) { CaptureTracker.init(context) } }
            .map { accounts -> accounts.map { it.server } },
        { LanguagePref().get() },
        { System.currentTimeMillis() / 1000 },
        repository.entries,
    )

    private val refreshes = MutableStateFlow(-1)

    fun refresh() = refreshes.update { it + 1 }

    val events: StateFlow<HomeEventsState?> = combine(
        accountServers.distinctUntilChanged(),
        refreshes.filter { it >= 0 },
    ) { servers, _ -> servers }
        .mapLatest { servers -> loadHomeEvents(appLanguage(), servers, nowSeconds(), loadRunning) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val recent: StateFlow<RecentRunsState?> = entries
        .map(::recentRunsState)
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}
