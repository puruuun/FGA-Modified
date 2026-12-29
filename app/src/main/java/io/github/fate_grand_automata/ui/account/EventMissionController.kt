package io.github.fate_grand_automata.ui.account

import io.github.fate_grand_automata.capture.EventMissionOverview
import io.github.fate_grand_automata.capture.EventMissionRawTables
import io.github.fate_grand_automata.prefs.core.WalkthroughView
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

internal data class EventMissionKey(val server: String, val lastUpdateTime: Long)

internal data class EventMissionUiState(
    val overview: EventMissionOverview? = null,
    val loading: Boolean = false,
    val mode: WalkthroughMode = WalkthroughMode.TopFirst,
)

internal class EventMissionsSource(
    val state: Flow<EventMissionUiState>,
    val recalculate: () -> Unit,
    val view: Flow<WalkthroughView> = flowOf(WalkthroughView.Chart),
    val setMode: (WalkthroughMode) -> Unit = {},
    val setView: (WalkthroughView) -> Unit = {},
)

@OptIn(ExperimentalCoroutinesApi::class)
internal class EventMissionController(
    scope: CoroutineScope,
    keys: Flow<EventMissionKey?>,
    mode: Flow<WalkthroughMode>,
    private val read: suspend () -> EventMissionRawTables?,
    private val load: suspend (
        server: String,
        raw: EventMissionRawTables?,
        mode: WalkthroughMode,
        recalculate: Boolean,
        now: Long,
    ) -> EventMissionOverview,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val recalcCount = MutableStateFlow(0)
    private val modes = mode.distinctUntilChanged()

    val state: StateFlow<EventMissionUiState> = keys.distinctUntilChanged().flatMapLatest { key ->
        if (key == null) {
            flowOf(EventMissionUiState())
        } else {
            channelFlow {
                var last: EventMissionOverview? = null
                var handled = recalcCount.value
                combine(modes, recalcCount) { m, r -> m to r }.distinctUntilChanged().collectLatest { (m, r) ->
                    send(EventMissionUiState(last, true, m))
                    val recalculate = r != handled
                    val result = load(key.server, read(), m, recalculate, clock())
                    handled = r
                    last = result
                    send(EventMissionUiState(result, false, m))
                }
            }
        }
    }.stateIn(
        scope,
        SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0),
        EventMissionUiState(loading = true),
    )

    fun recalculate() {
        recalcCount.value++
    }
}
