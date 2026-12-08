package io.github.fate_grand_automata.ui.account

import io.github.fate_grand_automata.capture.EventMissionOverview
import io.github.fate_grand_automata.capture.EventMissionRawTables
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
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

    private data class Call(val server: String, val off: Map<Int, Set<Int>>, val recalc: Boolean)

    private fun controller(
        keys: MutableStateFlow<EventMissionKey?>, calls: Calls, gate: (suspend (Call) -> Unit)? = null,
    ) = EventMissionController(
        scope, keys, read = { EventMissionRawTables("[]", null, null, 5) },
        load = { server, _, off, recalc, now ->
            val call = Call(server, off, recalc)
            calls.list += call
            gate?.invoke(call)
            EventMissionOverview(server, snapshotTime = off.values.sumOf { it.size }.toLong(), now = calls.list.size.toLong())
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

    @Test
    fun noKeyGivesAnEmptyIdleState() = await {
        val c = controller(MutableStateFlow(null), Calls())
        val s = c.state.first { !it.loading }
        assertNull(s.overview)
    }

    @Test
    fun switchingAQuestOffRecomputesWithTheSetAndOnTheSwitchBackOn() = await {
        val calls = Calls()
        val c = controller(MutableStateFlow(EventMissionKey("KR", 1)), calls)
        c.state.first { it.overview != null && !it.loading }
        c.setOff(7, 11, true)
        val off = c.state.first { it.switchedOff == mapOf(7 to setOf(11)) && !it.loading && it.overview?.snapshotTime == 1L }
        assertEquals(mapOf(7 to setOf(11)), off.switchedOff)
        assertFalse(calls.list.last().recalc)
        c.setOff(7, 11, false)
        c.state.first { it.switchedOff.isEmpty() && !it.loading && it.overview?.snapshotTime == 0L }
        assertEquals(emptyMap(), calls.list.last().off)
    }

    @Test
    fun recalculateRunsOneRecalculatingLoad() = await {
        val calls = Calls()
        val c = controller(MutableStateFlow(EventMissionKey("KR", 1)), calls)
        c.state.first { it.overview != null && !it.loading }
        c.recalculate()
        c.state.first { it.overview?.now == 2L && !it.loading }
        assertTrue(calls.list.last().recalc)
        c.setOff(1, 1, true)
        c.state.first { it.overview?.now == 3L && !it.loading }
        assertFalse(calls.list.last().recalc)
    }

    @Test
    fun switchingTheServerDropsTheOldResultAndTheSwitchedOffSets() = await {
        val calls = Calls()
        val keys = MutableStateFlow<EventMissionKey?>(EventMissionKey("KR", 1))
        val c = controller(keys, calls)
        c.state.first { it.overview != null && !it.loading }
        c.setOff(7, 11, true)
        c.state.first { it.switchedOff.isNotEmpty() && !it.loading && it.overview?.snapshotTime == 1L }
        keys.value = EventMissionKey("JP", 1)
        val s = c.state.first { it.overview?.server == "JP" && !it.loading }
        assertTrue(s.switchedOff.isEmpty())
        assertEquals(emptyMap(), calls.list.last().off)
        assertEquals("JP", calls.list.last().server)
    }

    @Test
    fun aSlowOldLoadIsCancelledWhenTheKeyChanges() = await {
        val calls = Calls()
        val keys = MutableStateFlow<EventMissionKey?>(EventMissionKey("KR", 1))
        val release = CompletableDeferred<Unit>()
        val c = controller(keys, calls) { call -> if (call.server == "KR") release.await() }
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
    fun aNewSnapshotOfTheSameServerKeepsTheSwitchedOffSets() = await {
        val calls = Calls()
        val keys = MutableStateFlow<EventMissionKey?>(EventMissionKey("KR", 1))
        val c = controller(keys, calls)
        c.state.first { it.overview != null && !it.loading }
        c.setOff(7, 11, true)
        c.state.first { it.switchedOff.isNotEmpty() && !it.loading && it.overview?.snapshotTime == 1L }
        keys.value = EventMissionKey("KR", 2)
        val s = c.state.first { it.overview?.now == 3L && !it.loading }
        assertEquals(mapOf(7 to setOf(11)), s.switchedOff)
    }
}
