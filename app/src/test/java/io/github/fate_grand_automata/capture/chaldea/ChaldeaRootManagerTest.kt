package io.github.fate_grand_automata.capture.chaldea

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.capture.GameNames
import io.github.fate_grand_automata.capture.RootShellOutput
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaAccessMode
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaBackupReceiver
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaPatch
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaRunState
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaStateResult
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaSyncCode
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaSyncResult
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaSyncSession
import io.github.fate_grand_automata.scripts.capture.chaldea.ProbeKind
import io.github.fate_grand_automata.scripts.capture.chaldea.RootState
import io.github.fate_grand_automata.scripts.capture.chaldea.ShizukuState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class ChaldeaRootManagerTest {
    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var prefs: PrefsCore

    private class FakeSession : ChaldeaSyncSession {
        override suspend fun state() = ChaldeaStateResult(ChaldeaRunState.NotRunning, null)
        override suspend fun forceStop() = ChaldeaStateResult(ChaldeaRunState.NotRunning, null)
        override suspend fun prepare(sink: OutputStream) =
            ChaldeaSyncSession.PrepareOutcome(ChaldeaSyncResult(ChaldeaSyncCode.NotFound), null, false)
        override suspend fun commit(
            patch: ChaldeaPatch,
            expectedSha256: String,
            allowCreate: Boolean,
            expectedPackage: String,
            expectedBundleSha256: String,
        ) = ChaldeaSyncResult(ChaldeaSyncCode.Ok)
        override suspend fun restore(bundle: File, sha256: String, packageName: String) =
            ChaldeaSyncResult(ChaldeaSyncCode.Ok)
        override fun close() {}
    }

    @Before
    fun setup() {
        ChaldeaSyncManager.resetForTest()
        ChaldeaSyncManager.settingsDispatcher = Dispatchers.Unconfined
        ChaldeaSyncManager.gameNamesFactory =
            { GameNames(File(it.filesDir, "test_names"), download = { error("offline") }) }
        val store = context.getSharedPreferences("chaldea-root-manager-test", Context.MODE_PRIVATE)
        store.edit().clear().commit()
        prefs = PrefsCore(PrefMaker(store), context)
    }

    @After
    fun cleanup() = ChaldeaSyncManager.resetForTest()

    private fun waitFor(condition: () -> Boolean): Boolean {
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return true
            Thread.sleep(25)
        }
        return false
    }

    private fun initWithSyncOn(rootGrantedBefore: Boolean = false) {
        prefs.chaldeaSyncRootGranted.set(rootGrantedBefore)
        prefs.chaldeaSyncEnabled.set(true)
        ChaldeaSyncManager.init(context, prefs)
        assertTrue(waitFor { ChaldeaSyncManager.isOn }, "apply(true) never ran")
    }

    @Test
    fun cancellingSyncNowDuringSlowProbeFinishesTicketAndAllowsNextProbe() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val calls = AtomicInteger(0)
        ChaldeaSyncManager.probeRunner = {
            if (calls.incrementAndGet() == 1) {
                started.countDown()
                assertTrue(release.await(5, TimeUnit.SECONDS))
                RootState.Unavailable
            } else {
                RootState.Granted
            }
        }
        initWithSyncOn()

        val callerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val job = callerScope.launch { ChaldeaSyncManager.syncNow(null) }
            assertTrue(started.await(5, TimeUnit.SECONDS), "slow probe never started")
            assertTrue(ChaldeaSyncManager.isProbeBusy)

            job.cancelAndJoin()
            release.countDown()

            assertTrue(
                waitFor {
                    !ChaldeaSyncManager.isProbeBusy &&
                        ChaldeaSyncManager.access.value.root == RootState.Unavailable
                },
                "cancelled syncNow left policy busy",
            )
            assertEquals(RootState.Unavailable, ChaldeaSyncManager.access.value.root)

            ChaldeaSyncManager.syncNow(null)
            assertEquals(2, calls.get())
            assertFalse(ChaldeaSyncManager.isProbeBusy)
            assertEquals(RootState.Granted, ChaldeaSyncManager.access.value.root)
        } finally {
            callerScope.cancel()
        }
    }

    @Test
    fun throwingProbeRunnerInSyncNowLeavesPolicyNotBusy() = runBlocking {
        val calls = AtomicInteger(0)
        ChaldeaSyncManager.probeRunner = {
            if (calls.incrementAndGet() == 1) error("synthetic probe error")
            RootState.Granted
        }
        initWithSyncOn()

        ChaldeaSyncManager.syncNow(null)
        assertFalse(ChaldeaSyncManager.isProbeBusy)
        assertEquals(RootState.Unavailable, ChaldeaSyncManager.access.value.root)

        ChaldeaSyncManager.syncNow(null)
        assertEquals(2, calls.get())
        assertFalse(ChaldeaSyncManager.isProbeBusy)
        assertEquals(RootState.Granted, ChaldeaSyncManager.access.value.root)
    }

    @Test
    fun throwingProbeRunnerInStartProbeFinishesTicketAsUnavailableAndClearsBusy() = runBlocking {
        val ran = CountDownLatch(1)
        val calls = AtomicInteger(0)
        ChaldeaSyncManager.probeRunner = {
            if (calls.incrementAndGet() == 1) {
                ran.countDown()
                error("synthetic startProbe error")
            }
            RootState.Granted
        }
        initWithSyncOn(rootGrantedBefore = false)
        prefs.chaldeaSyncRootGranted.set(true)

        ChaldeaSyncManager.onUserTurnedOn()
        assertTrue(ran.await(5, TimeUnit.SECONDS))
        assertTrue(
            waitFor {
                !ChaldeaSyncManager.isProbeBusy &&
                    ChaldeaSyncManager.access.value.root == RootState.Unavailable
            },
        )
        assertFalse(prefs.chaldeaSyncRootGranted.get(), "interactive failure clears stored flag")

        ChaldeaSyncManager.syncNow(null)
        assertEquals(2, calls.get())
        assertFalse(ChaldeaSyncManager.isProbeBusy)
        assertEquals(RootState.Granted, ChaldeaSyncManager.access.value.root)
    }

    @Test
    fun throwingProbeRunnerInSilentStartProbeLeavesPolicyNotBusy() = runBlocking {
        val ran = CountDownLatch(1)
        val calls = AtomicInteger(0)
        ChaldeaSyncManager.probeRunner = {
            if (calls.incrementAndGet() == 1) {
                ran.countDown()
                error("synthetic silent probe error")
            }
            RootState.Granted
        }

        initWithSyncOn(rootGrantedBefore = true)
        assertTrue(ran.await(5, TimeUnit.SECONDS))
        assertTrue(
            waitFor {
                !ChaldeaSyncManager.isProbeBusy &&
                    ChaldeaSyncManager.access.value.root == RootState.Unavailable
            },
        )
        assertTrue(prefs.chaldeaSyncRootGranted.get(), "silent failure keeps stored flag")
    }

    @Test
    fun managerPassesInteractiveForSwitchOnAndSyncNowAndSilentForStartAndReprobe() = runBlocking {
        val kinds = CopyOnWriteArrayList<ProbeKind>()
        val probeResults = ArrayDeque(
            listOf(
                RootState.Unavailable,
                RootState.Unavailable,
                RootState.Granted,
                RootState.Granted,
            ),
        )
        ChaldeaSyncManager.probeRunner = { kind ->
            kinds += kind
            probeResults.removeFirst()
        }
        ChaldeaSyncManager.rootOpener = { null }

        initWithSyncOn(rootGrantedBefore = true)
        assertTrue(waitFor { kinds.size == 1 && !ChaldeaSyncManager.isProbeBusy })

        ChaldeaSyncManager.onUserTurnedOn()
        assertTrue(waitFor { kinds.size == 2 && !ChaldeaSyncManager.isProbeBusy })

        ChaldeaSyncManager.syncNow(null)
        assertEquals(RootState.Granted, ChaldeaSyncManager.access.value.root)

        assertNull(ChaldeaSyncManager.env().openSession())
        assertEquals(RootState.Unchecked, ChaldeaSyncManager.access.value.root)
        ChaldeaSyncManager.env().access()
        assertTrue(waitFor { kinds.size == 4 && !ChaldeaSyncManager.isProbeBusy })

        assertEquals(
            listOf(ProbeKind.Silent, ProbeKind.Interactive, ProbeKind.Interactive, ProbeKind.Silent),
            kinds.toList(),
        )
    }

    @Test
    fun defaultProbeRunnerUsesThirtySecondsForInteractiveAndFiveForSilent() = runBlocking {
        val timeouts = CopyOnWriteArrayList<Long>()
        ChaldeaSyncManager.probeShell = { cmd, _, timeoutSeconds ->
            assertEquals(listOf("su", "-c", "id"), cmd)
            timeouts += timeoutSeconds
            RootShellOutput(1, emptyList())
        }

        initWithSyncOn(rootGrantedBefore = true)
        assertTrue(waitFor { timeouts.size == 1 && !ChaldeaSyncManager.isProbeBusy })

        ChaldeaSyncManager.syncNow(null)
        assertEquals(listOf(5L, 30L), timeouts.toList())
    }

    @Test
    fun openSessionChoosesRootOverShizukuWhenRootIsGranted() = runBlocking {
        val rootSession = FakeSession()
        val shizukuSession = FakeSession()
        var rootCalls = 0
        var shizukuCalls = 0
        ChaldeaSyncManager.shizukuStateReader = { ShizukuState.Ready }
        ChaldeaSyncManager.probeRunner = { RootState.Granted }
        ChaldeaSyncManager.rootOpener = {
            rootCalls++
            rootSession
        }
        ChaldeaSyncManager.shizukuOpener = {
            shizukuCalls++
            shizukuSession
        }

        initWithSyncOn()
        ChaldeaSyncManager.syncNow(null)
        assertEquals(ChaldeaAccessMode.Root, ChaldeaSyncManager.access.value.mode)

        val opened = ChaldeaSyncManager.env().openSession()
        assertSame(rootSession, ChaldeaJobTracker.inner(opened))
        assertEquals(1, rootCalls)
        assertEquals(0, shizukuCalls)
    }

    @Test
    fun openSessionChoosesShizukuWhenRootIsNotGranted() = runBlocking {
        val rootSession = FakeSession()
        val shizukuSession = FakeSession()
        var rootCalls = 0
        var shizukuCalls = 0
        ChaldeaSyncManager.shizukuStateReader = { ShizukuState.Ready }
        ChaldeaSyncManager.probeRunner = { RootState.Unavailable }
        ChaldeaSyncManager.rootOpener = {
            rootCalls++
            rootSession
        }
        ChaldeaSyncManager.shizukuOpener = {
            shizukuCalls++
            shizukuSession
        }

        initWithSyncOn()
        ChaldeaSyncManager.syncNow(null)
        assertEquals(ChaldeaAccessMode.Shizuku, ChaldeaSyncManager.access.value.mode)

        val opened = ChaldeaSyncManager.env().openSession()
        assertSame(shizukuSession, ChaldeaJobTracker.inner(opened))
        assertEquals(0, rootCalls)
        assertEquals(1, shizukuCalls)
    }

    @Test
    fun openSessionReturnsNullWhenNeitherRootNorShizukuIsReady() = runBlocking {
        var rootCalls = 0
        var shizukuCalls = 0
        ChaldeaSyncManager.shizukuStateReader = { ShizukuState.NotRunning }
        ChaldeaSyncManager.probeRunner = { RootState.Unavailable }
        ChaldeaSyncManager.rootOpener = {
            rootCalls++
            FakeSession()
        }
        ChaldeaSyncManager.shizukuOpener = {
            shizukuCalls++
            FakeSession()
        }

        initWithSyncOn()
        ChaldeaSyncManager.syncNow(null)
        assertNull(ChaldeaSyncManager.access.value.mode)

        assertNull(ChaldeaSyncManager.env().openSession())
        assertEquals(0, rootCalls)
        assertEquals(0, shizukuCalls)
    }

    @Test
    fun rootBindFailureCallsOnRootBindFailedAndPublishesAccessAndSuccessResetsCap() = runBlocking {
        val rootSession = FakeSession()
        var failBind = true
        ChaldeaSyncManager.shizukuStateReader = { ShizukuState.Ready }
        ChaldeaSyncManager.probeRunner = { RootState.Granted }
        ChaldeaSyncManager.rootOpener = { if (failBind) null else rootSession }

        initWithSyncOn()
        ChaldeaSyncManager.syncNow(null)
        assertEquals(RootState.Granted, ChaldeaSyncManager.access.value.root)
        assertEquals(ChaldeaAccessMode.Root, ChaldeaSyncManager.access.value.mode)

        assertNull(ChaldeaSyncManager.env().openSession())
        assertEquals(RootState.Unchecked, ChaldeaSyncManager.access.value.root)
        assertEquals(ChaldeaAccessMode.Shizuku, ChaldeaSyncManager.access.value.mode)

        ChaldeaSyncManager.env().access()
        assertTrue(
            waitFor {
                !ChaldeaSyncManager.isProbeBusy &&
                    ChaldeaSyncManager.access.value.root == RootState.Granted
            },
        )

        failBind = false
        assertSame(rootSession, ChaldeaJobTracker.inner(ChaldeaSyncManager.env().openSession()))

        failBind = true
        assertNull(ChaldeaSyncManager.env().openSession())
        assertEquals(RootState.Unchecked, ChaldeaSyncManager.access.value.root)

        ChaldeaSyncManager.env().access()
        assertTrue(
            waitFor {
                !ChaldeaSyncManager.isProbeBusy &&
                    ChaldeaSyncManager.access.value.root == RootState.Granted
            },
        )
        assertNull(ChaldeaSyncManager.env().openSession())
        assertEquals(RootState.Unavailable, ChaldeaSyncManager.access.value.root)
        assertEquals(ChaldeaAccessMode.Shizuku, ChaldeaSyncManager.access.value.mode)
    }
}
