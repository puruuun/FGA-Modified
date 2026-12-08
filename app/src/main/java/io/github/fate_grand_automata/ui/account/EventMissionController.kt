package io.github.fate_grand_automata.ui.account

import io.github.fate_grand_automata.capture.EventMissionOverview
import io.github.fate_grand_automata.capture.EventMissionRawTables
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

internal data class EventMissionKey(val server: String, val snapshotTime: Long)

internal data class EventMissionUiState(
    val overview: EventMissionOverview? = null,
    val loading: Boolean = false,
    val switchedOff: Map<Int, Set<Int>> = emptyMap(),
)

internal class EventMissionsSource(
    val state: Flow<EventMissionUiState>,
    val recalculate: () -> Unit,
    val setOff: (eventId: Int, questId: Int, off: Boolean) -> Unit,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal class EventMissionController(
    scope: CoroutineScope,
    keys: Flow<EventMissionKey?>,
    private val read: suspend () -> EventMissionRawTables?,
    private val load: suspend (server: String, raw: EventMissionRawTables?, off: Map<Int, Set<Int>>, recalculate: Boolean, now: Long) -> EventMissionOverview,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private val off = MutableStateFlow(emptyMap<Int, Set<Int>>())
    private val recalcCount = MutableStateFlow(0)
    private var lastServer: String? = null

    val state: StateFlow<EventMissionUiState> = keys.distinctUntilChanged().flatMapLatest { key ->
        if (key == null) {
            off.value = emptyMap()
            lastServer = null
            flowOf(EventMissionUiState())
        } else {
            if (key.server != lastServer) off.value = emptyMap()
            lastServer = key.server
            channelFlow {
                var last: EventMissionOverview? = null
                var handled = recalcCount.value
                combine(off, recalcCount) { o, r -> o to r }.distinctUntilChanged().collectLatest { (o, r) ->
                    send(EventMissionUiState(last, true, o))
                    val recalculate = r != handled
                    val result = load(key.server, read(), o, recalculate, clock())
                    handled = r
                    last = result
                    send(EventMissionUiState(result, false, o))
                }
            }
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), EventMissionUiState(loading = true))

    fun recalculate() {
        recalcCount.value++
    }

    fun setOff(eventId: Int, questId: Int, switchedOff: Boolean) {
        off.value = off.value.toMutableMap().also { map ->
            val set = map[eventId].orEmpty()
            val next = if (switchedOff) set + questId else set - questId
            if (next.isEmpty()) map.remove(eventId) else map[eventId] = next
        }
    }
}
