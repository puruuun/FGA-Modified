package io.github.fate_grand_automata.ui.account

import io.github.fate_grand_automata.capture.EventMissionOverview
import io.github.fate_grand_automata.capture.EventMissionRawTables
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EventMissionControllerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun stop() = scope.cancel()

    private class Calls {
        val list = java.util.Collections.synchronizedList(mutableListOf<Call>())
    }

    private data class Call(val server: String, val mode: WalkthroughMode, val recalc: Boolean)

    private fun controller(
        keys: MutableStateFlow<EventMissionKey?>,
        calls: Calls,
        mode: MutableStateFlow<WalkthroughMode> = MutableStateFlow(WalkthroughMode.TopFirst),
        owner: CoroutineScope = scope,
        gate: (suspend (Call) -> Unit)? = null,
    ) = EventMissionController(
        owner,
        keys,
        mode,
        read = { EventMissionRawTables("[]", null, null, 5, 9) },
        load = { server, raw, m, recalc, now ->
            val call = Call(server, m, recalc)
            calls.list += call
            gate?.invoke(call)
            EventMissionOverview(server, lastUpdateTime = raw?.lastUpdateTime, now = calls.list.size.toLong())
        },
        clock = { 100 },
    )

    private fun <T> await(block: suspend () -> T): T = runBlocking { withTimeout(10_000) { block() } }

    @Test
    fun aStateIsLoadedForTheKey() = await {
        val calls = Calls()
        val c = controller(MutableStateFlow(EventMissionKey("KR", 1)), calls)
        val s = c.state.first { it.overview != null && !it.loading }
        assertEquals("KR", s.overview!!.server)
        assertEquals(1, calls.list.size)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun missionStopsHoldingTheOverviewAfterTheHandoffWindow() = runTest {
        val calls = Calls()
        val keys = MutableStateFlow<EventMissionKey?>(EventMissionKey("JP", 1))
        val c = controller(keys, calls, owner = backgroundScope)
        c.state.first { it.overview != null && !it.loading }
        advanceTimeBy(4_000)
        assertEquals("JP", c.state.value.overview?.server)
        advanceTimeBy(1_100)
        runCurrent()
        assertNull(c.state.value.overview)
        keys.value = EventMissionKey("KR", 2)
        runCurrent()
        assertEquals(1, calls.list.size)
        assertEquals("KR", c.state.first { it.overview != null }.overview?.server)
    }

    @Test
    fun noKeyGivesAnEmptyIdleState() = await {
        val c = controller(MutableStateFlow(null), Calls())
        val s = c.state.first { !it.loading }
        assertNull(s.overview)
    }

    @Test
    fun changingTheModeLoadsAgainWithTheNewModeAndDoesNotRecalculate() = await {
        val calls = Calls()
        val mode = MutableStateFlow(WalkthroughMode.TopFirst)
        val c = controller(MutableStateFlow(EventMissionKey("KR", 1)), calls, mode)
        c.state.first { it.overview != null && !it.loading }
        mode.value = WalkthroughMode.Stepwise
        val s = c.state.first { it.mode == WalkthroughMode.Stepwise && !it.loading && it.overview?.now == 2L }
        assertEquals(WalkthroughMode.Stepwise, s.mode)
        assertEquals(WalkthroughMode.Stepwise, calls.list.last().mode)
        assertFalse(calls.list.last().recalc)
    }

    @Test
    fun theOverviewCarriesTheLastUpdateTimeOfTheAccount() = await {
        val c = controller(MutableStateFlow(EventMissionKey("KR", 1)), Calls())
        val s = c.state.first { it.overview != null && !it.loading }
        assertEquals(9L, s.overview!!.lastUpdateTime)
    }

    @Test
    fun recalculateRunsOneRecalculatingLoad() = await {
        val calls = Calls()
        val c = controller(MutableStateFlow(EventMissionKey("KR", 1)), calls)
        c.state.first { it.overview != null && !it.loading }
        c.recalculate()
        c.state.first { it.overview?.now == 2L && !it.loading }
        assertTrue(calls.list.last().recalc)
    }

    @Test
    fun switchingTheServerDropsTheOldResult() = await {
        val calls = Calls()
        val keys = MutableStateFlow<EventMissionKey?>(EventMissionKey("KR", 1))
        val c = controller(keys, calls)
        c.state.first { it.overview != null && !it.loading }
        keys.value = EventMissionKey("JP", 1)
        val s = c.state.first { it.overview?.server == "JP" && !it.loading }
        assertEquals("JP", s.overview!!.server)
        assertEquals("JP", calls.list.last().server)
    }

    @Test
    fun aSlowOldLoadIsCancelledWhenTheKeyChanges() = await {
        val calls = Calls()
        val keys = MutableStateFlow<EventMissionKey?>(EventMissionKey("KR", 1))
        val release = CompletableDeferred<Unit>()
        val c = controller(keys, calls, gate = { call -> if (call.server == "KR") release.await() })
        scope.launch { c.state.collect { } }
        while (calls.list.size < 1) kotlinx.coroutines.delay(10)
        keys.value = EventMissionKey("JP", 1)
        val s = c.state.first { it.overview != null && !it.loading }
        assertEquals("JP", s.overview!!.server)
        release.complete(Unit)
        kotlinx.coroutines.delay(200)
        assertEquals("JP", c.state.value.overview!!.server)
    }

    @Test
    fun theSameKeyDoesNotLoadAgain() = await {
        val calls = Calls()
        val keys = MutableStateFlow<EventMissionKey?>(EventMissionKey("KR", 1))
        val c = controller(keys, calls)
        c.state.first { it.overview != null && !it.loading }
        keys.value = EventMissionKey("KR", 1)
        kotlinx.coroutines.delay(200)
        assertEquals(1, calls.list.size)
    }

    @Test
    fun aNewLastUpdateTimeLoadsAgainWithoutRecalculating() = await {
        val calls = Calls()
        val keys = MutableStateFlow<EventMissionKey?>(EventMissionKey("KR", 1))
        val c = controller(keys, calls)
        c.state.first { it.overview != null && !it.loading }
        keys.value = EventMissionKey("KR", 2)
        c.state.first { it.overview?.now == 2L && !it.loading }
        assertEquals(2, calls.list.size)
        assertFalse(calls.list.last().recalc)
    }
}
