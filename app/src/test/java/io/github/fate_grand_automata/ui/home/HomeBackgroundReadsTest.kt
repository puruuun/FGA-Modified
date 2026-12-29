package io.github.fate_grand_automata.ui.home

import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.DashboardProgressLoader
import io.github.fate_grand_automata.capture.EventInfoStore
import io.github.fate_grand_automata.capture.RouletteLine
import io.github.fate_grand_automata.capture.RunningEventsResult
import io.github.fate_grand_automata.capture.captureAccountFixture
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.weekly.AtlasRouteRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.util.Collections

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HomeBackgroundReadsTest {
    private val dispatcher = StandardTestDispatcher()
    private val dir = Files.createTempDirectory("home-bg").toFile()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() {
        Dispatchers.resetMain()
        dir.deleteRecursively()
    }

    private class Fixture(
        val accounts: MutableStateFlow<List<CaptureAccount>>,
        val loads: MutableList<String>,
        val released: MutableList<String>,
        val runningLoads: MutableList<String>,
        val vm: HomeBlocksViewModel,
    )

    private fun fixture(): Fixture {
        val accounts = MutableStateFlow(
            listOf(
                captureAccountFixture("7001").copy(server = "KR"),
                captureAccountFixture("7002").copy(server = "JP"),
            ),
        )
        val loads = Collections.synchronizedList(mutableListOf<String>())
        val released = Collections.synchronizedList(mutableListOf<String>())
        val runningLoads = Collections.synchronizedList(mutableListOf<String>())
        val loader = DashboardProgressLoader(
            AtlasRouteRepository(File(dir, "weekly")),
            EventInfoStore(File(dir, "events")),
            allowDownload = { false },
        )
        val vm = HomeBlocksViewModel(
            loadRunning = { server, _ ->
                runningLoads += server
                RunningEventsResult(server, null, false)
            },
            accountServers = flowOf(listOf("KR", "JP")),
            eventServers = flowOf(listOf("KR")),
            accountEvents = homeAccountEvents(
                accounts,
                MutableStateFlow(true),
                loader,
                loadState = {
                    loads += it
                    null
                },
                releaseState = { released += it },
                io = dispatcher,
            ),
            itemKeys = flowOf(emptyList()),
            nowSeconds = { 1_000L },
            entries = flowOf(listOf(battleLogFixture())),
            changeAccounts = flowOf(emptyList()),
            periodDays = flowOf(7),
            loadChanges = { _, _, _ -> error("not used") },
            itemRows = { _, _ -> emptyMap() },
            worker = dispatcher,
        )
        return Fixture(accounts, loads, released, runningLoads, vm)
    }

    private fun Fixture.touch() {
        accounts.value =
            accounts.value.map { it.copy(lastUpdateTime = it.lastUpdateTime + 1, revision = it.revision + 1) }
    }

    private fun TestScope.subscribe(f: Fixture): Job = backgroundScope.launch { f.vm.events.collect { } }

    @Test
    fun noSubscriberMeansNoAccountReadsOrRunningListLoads() = runTest {
        val f = fixture()
        f.vm.refresh()
        runCurrent()
        f.touch()
        advanceTimeBy(60_000)
        runCurrent()
        f.touch()
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(emptyList<String>(), f.loads)
        assertEquals(emptyList<String>(), f.runningLoads)
    }

    @Test
    fun oneLoadPerAccountWhileVisibleNoneAfterFiveSecondsInBackgroundOneOnReturn() = runTest {
        val f = fixture()
        val first = subscribe(f)
        runCurrent()
        assertEquals(listOf("7001", "7002"), f.loads.sorted())

        f.loads.clear()
        f.touch()
        runCurrent()
        assertEquals(listOf("7001", "7002"), f.loads.sorted())

        f.loads.clear()
        first.cancel()
        advanceTimeBy(5_001)
        runCurrent()
        f.touch()
        advanceTimeBy(60_000)
        runCurrent()
        f.touch()
        runCurrent()
        assertEquals(emptyList<String>(), f.loads)

        subscribe(f)
        runCurrent()
        assertEquals(listOf("7001", "7002"), f.loads.sorted())
    }

    @Test
    fun runningListIsLoadedAgainOnReturnAndNotInTheBackground() = runTest {
        val f = fixture()
        f.vm.refresh()
        val first = subscribe(f)
        runCurrent()
        assertEquals(listOf("KR", "JP"), f.runningLoads.toList())

        first.cancel()
        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(listOf("KR", "JP"), f.runningLoads.toList())

        subscribe(f)
        runCurrent()
        assertEquals(listOf("KR", "JP", "KR", "JP"), f.runningLoads.toList())
    }

    @Test
    fun hiddenRecentRunsDropTheLastDisplayState() = runTest {
        val f = fixture()
        val recent = backgroundScope.launch { f.vm.recent.collect { } }
        runCurrent()
        assertTrue(f.vm.recent.value != null)
        recent.cancel()
        advanceTimeBy(5_100)
        runCurrent()
        assertTrue("hidden recent runs", f.vm.recent.value == null)
    }

    @Test
    fun heldAccountCopiesAreReleasedWhenCollectionStops() = runTest {
        val f = fixture()
        f.vm.refresh()
        val first = subscribe(f)
        runCurrent()
        assertTrue(f.released.isEmpty())
        assertTrue(f.vm.events.value != null)

        first.cancel()
        advanceTimeBy(4_000)
        runCurrent()
        assertTrue(f.released.isEmpty())

        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(listOf("7001", "7002"), f.released.sorted())
        assertTrue("hidden home events", f.vm.events.value == null)
    }

    @Test
    fun theRouletteLookupGetsTheServerAndTheStoredBoxTableOfEachAccount() = runTest {
        val asked = Collections.synchronizedList(mutableListOf<Pair<String, String?>>())
        val state = AccountState(
            rawTables = mapOf("userEvent" to "[]", "userBoxGacha" to "[]"),
            rawLoginResponse = "[]",
            snapshotTime = 1,
            lastUpdateTime = 1,
        )
        val flow = homeAccountEvents(
            MutableStateFlow(listOf(captureAccountFixture("7001").copy(server = "KR"))),
            MutableStateFlow(true),
            DashboardProgressLoader(
                AtlasRouteRepository(File(dir, "weekly")),
                EventInfoStore(File(dir, "events")),
                allowDownload = { false },
            ),
            loadState = { state },
            releaseState = {},
            io = dispatcher,
            rouletteFor = { server, raw ->
                asked += server to raw.boxGacha
                listOf(RouletteLine(5, 2, 83, 300))
            },
        )
        var result = emptyList<AccountEventProgress>()
        backgroundScope.launch { flow.collect { result = it } }
        runCurrent()
        assertEquals(listOf("KR" to "[]"), asked.toList())
        assertEquals(listOf(RouletteLine(5, 2, 83, 300)), result.single().roulette)
    }
}
