package io.github.fate_grand_automata.ui.account

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.capture.CaptureCore
import io.github.fate_grand_automata.capture.CaptureEngine
import io.github.fate_grand_automata.capture.CaptureEngineNative
import io.github.fate_grand_automata.capture.CaptureScheduler
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.EngineReplies
import io.github.fate_grand_automata.capture.EventInfoLoaders
import io.github.fate_grand_automata.capture.FakeEngineNative
import io.github.fate_grand_automata.capture.OutsideLogRepository
import io.github.fate_grand_automata.capture.RecordingDisk
import io.github.fate_grand_automata.capture.chaldea.ChaldeaSyncManager
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds

// #952
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class EventScreensAccountReadTest {
    @get:Rule val tmp = TemporaryFolder()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private val disk = RecordingDisk()
    private val native = FakeEngineNative(disk)
    private val store = ViewModelStore()
    private val previousCore = CaptureTracker.core
    private val previousDisk = CaptureTracker.diskRunner
    private val previousScheduler = CaptureTracker.scheduler
    private val account = WalkthroughTarget.Account("70001", "KR")

    private fun prefs() = PrefsCore(
        PrefMaker(context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)),
        context,
    )

    @Before fun engineTracker() {
        OutsideLogRepository.resetForTest()
        CaptureTracker.restartForTest()
        CaptureTracker.diskRunner = disk
        CaptureTracker.scheduler = object : CaptureScheduler {
            override fun execute(task: () -> Unit) = task()
            override fun schedule(delaySeconds: Long, task: () -> Unit): () -> Unit = {}
        }
        CaptureTracker.core = CaptureTracker.NativeCore(CaptureEngine(true, native, disk))
        val directory = tmp.newFolder()
        CaptureTracker.initAt(directory, directory) { 100 }
        CaptureTracker.onGameResponse("https://yfgo-game.netmarble.com/login/top", byteArrayOf(1), null)
        ChaldeaSyncManager.onScriptStart()
        native.calls.clear()
    }

    @After fun restoreTracker() {
        store.clear()
        ChaldeaSyncManager.onScriptEnd()
        CaptureTracker.restartForTest()
        CaptureTracker.core = previousCore
        CaptureTracker.diskRunner = previousDisk
        CaptureTracker.scheduler = previousScheduler
        OutsideLogRepository.resetForTest()
    }

    private inline fun <reified T : ViewModel> viewModel(noinline make: () -> T): T {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <V : ViewModel> create(modelClass: Class<V>): V = make() as V
        }
        return ViewModelProvider(store, factory)[T::class.java]
    }

    private fun readStateCalls() = native.calls.filter { it.method == "readState" }.map { it.args }

    private fun assertEventRead(query: Int) {
        assertTrue(readStateCalls().isEmpty())
        val reads = native.calls.filter { it.method == "readEventState" }
        assertEquals(listOf(listOf("70001", 0L, false, query)), reads.map { it.args })
    }

    private fun heldGenerationOnTheNextDashboardRead(): Any? {
        native.calls.clear()
        native.queue("readState", EngineReplies["readState.resident"])
        CaptureTracker.loadState("70001")
        return readStateCalls().first()[1]
    }

    @Test fun theEventInfoScreenReadsTheAccountWithoutHoldingTheDashboardCopy() {
        val detail = File("../scripts/src/test/resources/eventinfo/ev_80520.json").readBytes()
        val loader = EventInfoLoaders.create(
            tmp.newFolder(),
            { path -> if (path == "nice/KR/event/80520") detail.inputStream() else null },
            { false },
        )
        val vm = viewModel { EventInfoViewModel(context, prefs(), loader) }
        val detailHeader = """{"schema":1,"state":"resident","generation":1,"snapshotTime":12,"lastUpdateTime":23,""" +
            """"serverTime":null,"loginResponse":0,"tables":[["userEvent",2]]}"""
        native.queue("readEventState", (detailHeader + "\n[]").encodeToByteArray())
        val state = runBlocking { vm.event(account, 80520) }
        assertTrue(state is EventInfoState.Ready)
        assertEventRead(7)
        assertEquals(0L, heldGenerationOnTheNextDashboardRead())
    }

    private fun runOnViewModel(vm: ViewModel, action: suspend () -> Unit) {
        val result = vm.viewModelScope.async { action() }
        val end = System.nanoTime() + 30.seconds.inWholeNanoseconds
        while (!result.isCompleted) {
            check(System.nanoTime() < end) { "the event did not load" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        runBlocking { result.await() }
    }

    @Test fun firstMissionDetailReadsOneFileAndLaterDetailsLeaveTheActiveSourceAlone() {
        val detail = """{"id":7,"name":"Seven","missions":[{"id":7001}]}"""
        val loader = EventInfoLoaders.create(
            tmp.newFolder(),
            { path -> if (path == "nice/KR/event/7") detail.byteInputStream() else null },
            { false },
        )
        val info = viewModel { EventInfoViewModel(context, prefs(), loader) }
        val walkthrough = viewModel { EventWalkthroughViewModel(context, prefs()) }
        val header = """{"schema":1,"state":"disk","generation":null,"snapshotTime":12,"lastUpdateTime":23,""" +
            """"serverTime":null,"loginResponse":0,"tables":[["userEvent",2],["userEventMission",2]]}"""
        val both = (header + "\n[][]").encodeToByteArray()
        repeat(2) { native.queue("readEventState", EngineReplies["readState.none"], both) }
        val refreshed = CompletableDeferred<Unit>()
        native.onCall = { if (it.method == "readEventState" && it.args[3] == 4) refreshed.complete(Unit) }
        runOnViewModel(info) {
            val first = info.event(account, 7) { walkthrough.firstMissionInfo(it, active = true) }
            assertTrue((first as EventInfoState.Ready).hasAccount)
            val source = walkthrough.source(account)
            source.state.first { !it.loading && it.overview != null }
            val second = info.event(account, 7) { walkthrough.firstMissionInfo(it, active = true) }
            assertTrue((second as EventInfoState.Ready).hasAccount)
            assertTrue(source === walkthrough.source(account))
            assertEquals(listOf(8, 8, 7, 7), native.calls.filter { it.method == "readEventState" }.map { it.args[3] })
            native.queue("readEventState", EngineReplies["readState.unreadable"])
            source.recalculate()
            refreshed.await()
            source.state.first { !it.loading }
        }
        val reads = native.calls.filter { it.method == "readEventState" }
        assertEquals(listOf(8, 8, 7, 7, 4), reads.map { it.args[3] })
        assertEquals(listOf(false, true, false, true, false), reads.map { it.onDisk })
        assertEquals(0L, heldGenerationOnTheNextDashboardRead())
    }

    @Test fun inactiveOrDeletedAccountsDoNotStartACombinedRead() {
        val vm = viewModel { EventWalkthroughViewModel(context, prefs()) }
        native.queue("readEventState", EngineReplies["readState.unreadable"])
        runOnViewModel(vm) {
            assertNull(vm.firstMissionInfo(account, active = false))
            assertEventRead(7)
            CaptureTracker.delete(account.id)
            native.calls.clear()
            assertNull(vm.firstMissionInfo(account, active = true))
            assertTrue(native.calls.none { it.method == "readEventState" })
        }
    }

    @Test fun cancellationDuringAFileReadDoesNotFeedAnotherRequest() {
        val vm = viewModel { EventWalkthroughViewModel(context, prefs()) }
        val started = CompletableDeferred<Unit>()
        val resume = CountDownLatch(1)
        val slow = object : CaptureEngineNative by native {
            override fun readEventState(id: String, known: Long, disk: Boolean, query: Int): ByteArray? {
                val reply = native.readEventState(id, known, disk, query)
                if (disk) {
                    started.complete(Unit)
                    check(resume.await(10, TimeUnit.SECONDS))
                }
                return reply
            }
        }
        CaptureTracker.core = CaptureTracker.NativeCore(CaptureEngine(true, slow, disk))
        val prior = """{"schema":1,"state":"disk","generation":null,"snapshotTime":12,"lastUpdateTime":23,""" +
            """"serverTime":null,"loginResponse":0,"tables":[["userEvent",2]]}"""
        val fresh = """{"schema":1,"state":"resident","generation":2,"snapshotTime":15,"lastUpdateTime":27,""" +
            """"serverTime":null,"loginResponse":0,"tables":[["userEvent",4]]}"""
        native.queue(
            "readEventState",
            EngineReplies["readState.none"],
            (prior + "\n[]").encodeToByteArray(),
            (
                fresh +
                    "\n[{}]"
                ).encodeToByteArray(),
        )
        runOnViewModel(vm) {
            coroutineScope {
                val pending = launch { vm.firstMissionInfo(account, active = true) }
                try {
                    started.await()
                    pending.cancelAndJoin()
                } finally {
                    resume.countDown()
                }
            }
            assertEquals("[{}]", vm.firstMissionInfo(account, active = true)?.events)
        }
        val reads = native.calls.filter { it.method == "readEventState" }
        assertEquals(listOf(8, 8, 8), reads.map { it.args[3] })
    }

    @Test fun aPlainDetailOrMissingAccountNeverStartsAMissionRead() {
        val loader = EventInfoLoaders.create(
            tmp.newFolder(),
            { path ->
                when (path) {
                    "nice/KR/event/7" -> """{"id":7,"missions":[]}""".byteInputStream()
                    "nice/KR/event/8" -> """{"id":8,"missions":[{"id":8001}]}""".byteInputStream()
                    else -> null
                }
            },
            { false },
        )
        val info = viewModel { EventInfoViewModel(context, prefs(), loader) }
        native.queue("readEventState", EngineReplies["readState.unreadable"])
        runBlocking {
            val noAccount = WalkthroughTarget.NoAccount("KR")
            val absent = info.event(noAccount, 8) { error("unexpected mission read") }
            assertTrue(!(absent as EventInfoState.Ready).hasAccount)
            val failed = info.event(account, 9) { error("unexpected mission read") }
            assertEquals(EventInfoState.Failed, failed)
            val plain = info.event(account, 7) { error("unexpected mission read") }
            assertTrue(!(plain as EventInfoState.Ready).hasAccount)
        }
        assertEventRead(7)
    }

    @Test fun theWalkthroughMissionsReadTheAccountWithoutHoldingTheDashboardCopy() {
        val vm = viewModel { EventWalkthroughViewModel(context, prefs()) }
        val header = """{"schema":1,"state":"resident","generation":1,"snapshotTime":12,"lastUpdateTime":23,""" +
            """"serverTime":null,"loginResponse":0,"tables":[["userEventMission",2]]}"""
        native.queue("readEventState", (header + "\n[]").encodeToByteArray())
        var loaded = false
        vm.viewModelScope.launch {
            vm.source(account).state.first { !it.loading && it.overview != null }
            loaded = true
        }
        val end = System.nanoTime() + 30.seconds.inWholeNanoseconds
        while (!loaded) {
            check(System.nanoTime() < end) { "the walkthrough did not load" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertEventRead(4)
        assertEquals(0L, heldGenerationOnTheNextDashboardRead())
    }

    @Test fun theWalkthroughNamesReadTheAccountWithoutHoldingTheDashboardCopy() {
        val vm = viewModel { EventWalkthroughViewModel(context, prefs()) }
        native.queue("readEventState", EngineReplies["readState.resident"])
        runBlocking { vm.names(account).first() }
        assertEventRead(5)
        assertEquals(0L, heldGenerationOnTheNextDashboardRead())
    }

    @Test fun japaneseWalkthroughNamesUseTheTargetServerAndSkipAccountsWhenAbsent() {
        val vm = viewModel { EventWalkthroughViewModel(context, prefs()) }
        native.queue("readEventState", EngineReplies["readState.resident"])
        runBlocking { vm.names(WalkthroughTarget.Account("70001", "JP")).first() }
        assertEventRead(6)
        native.calls.clear()
        runBlocking { vm.names(WalkthroughTarget.NoAccount("JP")).first() }
        assertTrue(native.calls.none { it.method == "readState" || it.method == "readEventState" })
    }
}
