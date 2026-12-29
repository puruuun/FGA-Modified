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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
        native.queue("readEventState", EngineReplies["readState.resident"])
        val state = runBlocking { vm.event(account, 80520) }
        assertTrue(state is EventInfoState.Ready)
        assertEventRead(1)
        assertEquals(0L, heldGenerationOnTheNextDashboardRead())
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
