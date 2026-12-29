package io.github.fate_grand_automata.ui.account

import io.github.fate_grand_automata.capture.EventInfoLoader
import io.github.fate_grand_automata.capture.EventInfoRawTables
import io.github.fate_grand_automata.capture.RecordsKey
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.scripts.event.PastEventDetail
import io.github.fate_grand_automata.scripts.event.PastEventRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

internal sealed interface PastEventsListState {
    data object Loading : PastEventsListState

    data object Failed : PastEventsListState

    data class Ready(val rows: List<PastEventRow>, val running: List<BasicEvent>, val cacheOnly: Boolean) :
        PastEventsListState
}

internal sealed interface PastEventDetailState {
    data object Loading : PastEventDetailState

    data class Failed(val scriptRunning: Boolean) : PastEventDetailState

    data class Ready(val detail: PastEventDetail, val questsIncomplete: Boolean) : PastEventDetailState
}

internal class PastEventsSource(
    val list: Flow<PastEventsListState>,
    val detail: suspend (eventId: Int) -> PastEventDetailState,
    val retry: () -> Unit,
)

@OptIn(ExperimentalCoroutinesApi::class)
internal fun pastEventsSource(
    loader: EventInfoLoader,
    keys: Flow<RecordsKey>,
    readRaw: suspend () -> EventInfoRawTables?,
    now: () -> Long = { System.currentTimeMillis() / 1000 },
): PastEventsSource {
    val past = loader.PastSession()
    val retries = MutableStateFlow(0)
    val list = combine(keys, retries) { key, _ -> key }.flatMapLatest { key ->
        flow {
            emit(PastEventsListState.Loading)
            val raw = readRaw()
            if (raw == null) {
                emit(PastEventsListState.Ready(emptyList(), emptyList(), false))
            } else {
                val result = past.pastList(key.server, raw, now())
                val rows = result.rows
                emit(
                    if (rows == null) {
                        PastEventsListState.Failed
                    } else {
                        PastEventsListState.Ready(rows, result.running, result.fromCache)
                    },
                )
            }
        }
    }
    val detail: suspend (Int) -> PastEventDetailState = { eventId ->
        try {
            val raw = readRaw()
            val server = keys.firstOrNull()?.server
            if (raw == null || server == null) {
                PastEventDetailState.Failed(false)
            } else {
                val result = past.pastDetail(server, eventId, raw)
                val found = result.detail
                if (found == null) {
                    PastEventDetailState.Failed(result.blocked)
                } else {
                    PastEventDetailState.Ready(found, result.questsIncomplete)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PastEventDetailState.Failed(false)
        }
    }
    return PastEventsSource(list, detail) { retries.value++ }
}
