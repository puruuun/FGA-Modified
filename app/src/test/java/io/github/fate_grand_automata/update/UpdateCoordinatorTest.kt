package io.github.fate_grand_automata.update

import android.content.pm.PackageInstaller
import io.github.fate_grand_automata.util.GitHubUpdate
import io.github.fate_grand_automata.util.UpdateReleaseSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class UpdateCoordinatorTest {
    private val store = MemoryStore()
    private val env = FakeEnv()
    private val coordinator = testCoordinator(store, env)

    @BeforeTest fun reset() = InstallGuard.resetForTest()

    @AfterTest fun clean() {
        TestScopes.cancelAll()
        InstallGuard.resetForTest()
        ForegroundGame.resetForTest()
        env.dir.deleteRecursively()
    }

    @Test fun `GitHub is called once within 30 minutes and the stored result is used`() = runBlocking<Unit> {
        assertNotNull(coordinator.check())
        env.now += 29 * 60_000L
        assertEquals("1.8.7", coordinator.check()?.version)
        assertEquals(1, env.calls)
        env.now += 60_000L
        coordinator.check()
        assertEquals(2, env.calls)
    }

    @Test fun `Later hides the dialog for 24 hours and Skip for good`() = runBlocking<Unit> {
        store.automatic = false
        coordinator.check()
        assertNotNull(coordinator.state.value.update)
        coordinator.later()
        assertNull(coordinator.state.value.update)
        env.now += 24 * 60 * 60_000L
        env.now += 31 * 60_000L
        coordinator.check()
        assertNotNull(coordinator.state.value.update)
        coordinator.skip()
        env.now += 365L * 24 * 60 * 60_000L
        coordinator.check()
        assertNull(coordinator.state.value.update)
    }

    @Test fun `Android 7 and 8 offer only Open release and never download`() = runBlocking<Unit> {
        env.sdk = 27
        coordinator.backgroundRun()
        val state = coordinator.state.value
        assertNotNull(state.update)
        assertFalse(state.inAppInstall)
        assertTrue(env.dir.listFiles()!!.isEmpty())
        coordinator.updateNow()
        assertTrue(env.commits.isEmpty())
        assertNull(coordinator.state.value.download)
    }

    @Test fun `an automatic update downloads verifies and installs when idle on Android 12`() = runBlocking<Unit> {
        coordinator.backgroundRun()
        assertEquals(1, env.commits.size)
        assertEquals("1.8.7", store.pendingVersion)
        assertTrue(InstallGuard.committed.value)
        assertNull(InstallGuard.beginScriptStart())
    }

    @Test fun `automatic downloads wait for an unmetered network unless mobile data is allowed`() = runBlocking<Unit> {
        env.network = NetworkState(connected = true, metered = true)
        coordinator.backgroundRun()
        assertEquals("", store.pendingVersion)
        store.mobileData = true
        env.now += 31 * 60_000L
        coordinator.backgroundRun()
        assertEquals("1.8.7", store.pendingVersion)
    }

    @Test fun `automatic installs wait while FGA's screen is open and run after it closes`() = runBlocking<Unit> {
        coordinator.screenOpened()
        coordinator.backgroundRun()
        assertEquals("1.8.7", store.pendingVersion)
        assertTrue(env.commits.isEmpty())
        assertFalse(coordinator.tryAutoInstall())
        coordinator.screenClosed()
        assertTrue(coordinator.tryAutoInstall())
        assertEquals(1, env.commits.size)
    }

    @Test fun `automatic installs wait while only another FGA screen is open and run after the last one stops`() =
        runBlocking<Unit> {
            coordinator.onActivityStarted(coversScreen = true)
            coordinator.onActivityStarted(coversScreen = true)
            coordinator.onActivityStopped(changingConfigurations = false)
            coordinator.backgroundRun()
            assertEquals("1.8.7", store.pendingVersion)
            assertTrue(env.commits.isEmpty())
            assertFalse(coordinator.tryAutoInstall())
            coordinator.onActivityStopped(changingConfigurations = false)
            assertTrue(coordinator.tryAutoInstall())
        }

    @Test fun `a screen rotation leaves no gap for an automatic install`() = runBlocking<Unit> {
        coordinator.onActivityStarted(coversScreen = true)
        coordinator.backgroundRun()
        coordinator.onActivityStopped(changingConfigurations = true)
        assertFalse(coordinator.tryAutoInstall())
        coordinator.onActivityStarted(coversScreen = true)
        assertFalse(coordinator.tryAutoInstall())
        coordinator.onActivityStopped(changingConfigurations = false)
        assertTrue(coordinator.tryAutoInstall())
    }

    @Test fun `a full FGA screen ends the FGO window flag and a see-through one does not`() {
        ForegroundGame.onWindowStateChanged(FGO_PACKAGE, OWN_PACKAGE, true)
        coordinator.onActivityStarted(coversScreen = false)
        assertTrue(ForegroundGame.lastWindowIsFgo)
        coordinator.onActivityStarted(coversScreen = true)
        assertFalse(ForegroundGame.lastWindowIsFgo)
    }

    @Test fun `an open Skill Maker holds automatic installs even while it is stopped`() = runBlocking<Unit> {
        coordinator.onEditorCreated()
        coordinator.screenOpened()
        coordinator.screenClosed()
        coordinator.backgroundRun()
        assertEquals("1.8.7", store.pendingVersion)
        assertTrue(env.commits.isEmpty())
        assertFalse(coordinator.tryAutoInstall())
        coordinator.onEditorDestroyed(changingConfigurations = false)
        assertTrue(coordinator.tryAutoInstall())
    }

    @Test fun `a Skill Maker rotation leaves no gap for an automatic install`() = runBlocking<Unit> {
        coordinator.onEditorCreated()
        coordinator.backgroundRun()
        coordinator.onEditorDestroyed(changingConfigurations = true)
        assertFalse(coordinator.tryAutoInstall())
        coordinator.onEditorCreated()
        assertFalse(coordinator.tryAutoInstall())
        coordinator.onEditorDestroyed(changingConfigurations = false)
        assertTrue(coordinator.tryAutoInstall())
    }

    @Test fun `Update now installs while the Skill Maker is open`() = runBlocking<Unit> {
        coordinator.onEditorCreated()
        coordinator.backgroundRun()
        assertTrue(env.commits.isEmpty())
        coordinator.updateNow()
        assertEquals(1, env.commits.size)
    }

    @Test fun `Update now installs at once while FGA's screen is open`() = runBlocking<Unit> {
        coordinator.screenOpened()
        coordinator.backgroundRun()
        assertTrue(env.commits.isEmpty())
        coordinator.updateNow()
        assertEquals(1, env.commits.size)
    }

    @Test fun `automatic installs wait while capture or the game is on and proceed once clear`() = runBlocking<Unit> {
        env.conditions = env.conditions.copy(captureOn = true)
        coordinator.backgroundRun()
        assertEquals("1.8.7", store.pendingVersion)
        assertTrue(env.commits.isEmpty())
        env.conditions = env.conditions.copy(captureOn = false, fgoLastWindow = true)
        assertFalse(coordinator.tryAutoInstall())
        env.conditions = env.conditions.copy(screenOn = false)
        assertTrue(coordinator.tryAutoInstall())
        assertEquals(1, env.commits.size)
    }

    @Test fun `app start calls no GitHub and keeps no timer while no install waits`() = runBlocking<Unit> {
        coordinator.start()
        assertEquals(0, env.calls)
        assertFalse(coordinator.retryLoopRunning())
    }

    @Test fun `a verified automatic download waiting for idle keeps the in-process retry`() = runBlocking<Unit> {
        env.conditions = env.conditions.copy(scriptBusy = true)
        coordinator.backgroundRun()
        assertEquals("1.8.7", store.pendingVersion)
        assertTrue(coordinator.retryLoopRunning())
    }

    private suspend fun waitingInstall(s: MemoryStore = store, e: FakeEnv = env): UpdateCoordinator {
        val fast = testCoordinator(s, e, retryInterval = 20.milliseconds)
        e.conditions = e.conditions.copy(scriptBusy = true)
        fast.backgroundRun()
        assertEquals("1.8.7", s.pendingVersion)
        assertTrue(fast.retryLoopRunning())
        assertTrue(e.retryScheduled)
        return fast
    }

    @Test fun `the retry stops while unknown apps may not be installed and restarts at the next screen`() =
        runBlocking<Unit> {
            val fast = waitingInstall()
            env.canInstall = false
            awaitRetryEnd(fast)
            assertFalse(env.retryScheduled)
            assertTrue(File(store.pendingPath).isFile)
            env.canInstall = true
            fast.screenOpened()
            assertTrue(fast.retryLoopRunning())
            assertTrue(env.retryScheduled)
        }

    @Test fun `a waiting file that disappears ends the retry and clears the pending version`() = runBlocking<Unit> {
        val fast = waitingInstall()
        File(store.pendingPath).delete()
        awaitRetryEnd(fast)
        assertEquals("", store.pendingVersion)
        assertFalse(env.retryScheduled)
    }

    @Test fun `the retry worker clears a pending version whose file is gone`() = runBlocking<Unit> {
        waitingInstall()
        TestScopes.cancelAll()
        File(store.pendingPath).delete()
        val cold = testCoordinator(store, env)
        assertFalse(cold.tryAutoInstall())
        assertEquals("", store.pendingVersion)
        assertFalse(env.retryScheduled)
    }

    @Test fun `the retry worker cancels itself while unknown apps may not be installed`() = runBlocking<Unit> {
        waitingInstall()
        TestScopes.cancelAll()
        env.canInstall = false
        env.conditions = env.conditions.copy(scriptBusy = false)
        val cold = testCoordinator(store, env)
        assertFalse(cold.tryAutoInstall())
        assertEquals("1.8.7", store.pendingVersion)
        assertFalse(env.retryScheduled)
    }

    @Test fun `a waiting file that is not the current release ends the retry`() = runBlocking<Unit> {
        val fast = waitingInstall()
        store.pendingVersion = "1.8.9"
        awaitRetryEnd(fast)
        assertFalse(env.retryScheduled)
    }

    @Test fun `a newer release deletes the older waiting file even when it is skipped`() = runBlocking<Unit> {
        val fast = waitingInstall()
        val old = File(store.pendingPath)
        store.skippedVersion = "1.8.8"
        env.json = TestRelease.json(version = "1.8.8")
        env.now += 31 * 60_000L
        fast.backgroundRun()
        assertFalse(old.exists())
        assertEquals("", store.pendingVersion)
        awaitRetryEnd(fast)
        assertFalse(env.retryScheduled)
    }

    @Test fun `a waiting file whose release lost its digest ends the retry`() = runBlocking<Unit> {
        val fast = waitingInstall()
        env.json = TestRelease.json(sha = "missing")
        env.now += 31 * 60_000L
        fast.backgroundRun()
        assertEquals("1.8.7", store.pendingVersion)
        awaitRetryEnd(fast)
        assertFalse(env.retryScheduled)
    }

    @Test fun `a blocked retry schedules the retry work once instead of on every tick`() = runBlocking<Unit> {
        val fast = waitingInstall()
        val schedules = env.retrySchedules
        delay(300)
        assertTrue(fast.retryLoopRunning())
        assertTrue(env.retryScheduled)
        assertEquals(schedules, env.retrySchedules)
    }

    @Test fun `a retry schedule sent during another ends on the latest wanted state`() = runBlocking<Unit> {
        env.conditions = env.conditions.copy(scriptBusy = true)
        coordinator.backgroundRun()
        assertTrue(env.retryScheduled)
        env.canInstall = false
        coordinator.tryAutoInstall()
        assertFalse(env.retryScheduled)
        env.canInstall = true
        var other: Thread? = null
        env.onScheduleRetry = { wanted ->
            env.onScheduleRetry = {}
            assertTrue(wanted)
            env.canInstall = false
            other = thread { runBlocking { coordinator.tryAutoInstall() } }.also { it.join(300) }
        }
        coordinator.tryAutoInstall()
        assertNotNull(other).join(5_000)
        assertFalse(env.retryScheduled)
    }

    @Test fun `start abandons old sessions when no install is committed`() = runBlocking<Unit> {
        coordinator.start()
        assertEquals(1, env.abandoned)
    }

    @Test fun `start never abandons a session that an install is committing`() = runBlocking<Unit> {
        env.conditions = env.conditions.copy(scriptBusy = true)
        coordinator.backgroundRun()
        assertEquals("1.8.7", store.pendingVersion)
        env.conditions = env.conditions.copy(scriptBusy = false)
        env.inspectorHook = {
            env.inspectorHook = {}
            coordinator.start()
        }
        assertTrue(coordinator.tryAutoInstall())
        assertEquals(1, env.commits.size)
        assertEquals(0, env.abandoned)
    }

    @Test fun `the retry loop installs once idle and ends after the install succeeds`() = runBlocking<Unit> {
        val fast = waitingInstall()
        env.conditions = env.conditions.copy(scriptBusy = false)
        withTimeout(5.seconds) { while (env.commits.isEmpty()) delay(10) }
        fast.onInstallStatus(InstallStatus.Success(env.lastSession))
        awaitRetryEnd(fast)
        assertEquals("", store.pendingVersion)
        assertFalse(env.retryScheduled)
    }

    @Test fun `the retry loop ends after the install fails`() = runBlocking<Unit> {
        val fast = waitingInstall()
        env.conditions = env.conditions.copy(scriptBusy = false)
        withTimeout(5.seconds) { while (env.commits.isEmpty()) delay(10) }
        fast.onInstallStatus(InstallStatus.Failure(PackageInstaller.STATUS_FAILURE, "failed", env.lastSession))
        awaitRetryEnd(fast)
        assertEquals("1.8.7", store.failedVersion)
        assertFalse(env.retryScheduled)
    }

    @Test fun `Skip of the waiting version deletes the file and stops the retry`() = runBlocking<Unit> {
        val fast = waitingInstall()
        val file = File(store.pendingPath)
        fast.skip()
        awaitRetryEnd(fast)
        assertEquals("", store.pendingVersion)
        assertFalse(file.exists())
        assertFalse(env.retryScheduled)
    }

    @Test fun `turning Check for updates off deletes the waiting file and stops the retry`() = runBlocking<Unit> {
        val fast = waitingInstall()
        val file = File(store.pendingPath)
        fast.screenOpened()
        store.checkEnabled = false
        awaitRetryEnd(fast)
        assertEquals("", store.pendingVersion)
        assertFalse(file.exists())
        assertFalse(env.retryScheduled)
    }

    @Test fun `turning only Update automatically off keeps the file for Update now but stops the retry`() =
        runBlocking<Unit> {
            val fast = waitingInstall()
            fast.screenOpened()
            store.automatic = false
            awaitRetryEnd(fast)
            assertEquals("1.8.7", store.pendingVersion)
            assertTrue(File(store.pendingPath).isFile)
            assertFalse(env.retryScheduled)
        }

    @Test fun `the retry loop also stops on its own when checking is off or the version is skipped or failed`() =
        runBlocking<Unit> {
            for (change in listOf<(MemoryStore) -> Unit>(
                { it.checkEnabled = false },
                { it.skippedVersion = "1.8.7" },
                { it.failedVersion = "1.8.7" },
            )) {
                val s = MemoryStore()
                val e = FakeEnv()
                val fast = waitingInstall(s, e)
                change(s)
                awaitRetryEnd(fast)
                assertEquals("1.8.7", s.pendingVersion)
                e.dir.deleteRecursively()
            }
        }

    @Test fun `automatic installs wait while a script runs`() = runBlocking<Unit> {
        env.conditions = env.conditions.copy(scriptBusy = true)
        coordinator.backgroundRun()
        assertTrue(env.commits.isEmpty())
        env.conditions = env.conditions.copy(scriptBusy = false)
        assertTrue(coordinator.tryAutoInstall())
    }

    @Test fun `Android 9 to 11 download automatically but install only from the dialog`() = runBlocking<Unit> {
        env.sdk = 30
        coordinator.backgroundRun()
        assertTrue(env.commits.isEmpty())
        assertTrue(coordinator.state.value.ready)
        coordinator.updateNow()
        assertEquals(1, env.commits.size)
    }

    @Test fun `Update now with log capture on and the game in front installs at once`() = runBlocking<Unit> {
        store.automatic = false
        coordinator.check()
        env.conditions = env.conditions.copy(captureOn = true, fgoLastWindow = true)
        coordinator.updateNow()
        coordinator.backgroundRun()
        assertEquals(1, env.commits.size)
    }

    @Test fun `a digest mismatch deletes the download and falls back to Open release`() = runBlocking<Unit> {
        env.json = TestRelease.json(sha = "00".repeat(32))
        coordinator.backgroundRun()
        assertTrue(env.dir.listFiles()!!.isEmpty())
        assertEquals("1.8.7", store.failedVersion)
        assertFalse(coordinator.state.value.inAppInstall)
        assertTrue(coordinator.state.value.failed)
        assertTrue(env.commits.isEmpty())
    }

    @Test fun `a signer mismatch deletes the download and falls back to Open release`() = runBlocking<Unit> {
        env.inspector.archive = PackageFacts(FakeInspector.PACKAGE, 3108, setOf("22".repeat(32)))
        coordinator.backgroundRun()
        assertTrue(env.dir.listFiles()!!.isEmpty())
        assertEquals("1.8.7", store.failedVersion)
        assertTrue(env.commits.isEmpty())
    }

    @Test fun `a failed install ends the script start lock and deletes the file`() = runBlocking<Unit> {
        coordinator.backgroundRun()
        assertTrue(InstallGuard.committed.value)
        coordinator.onInstallStatus(InstallStatus.Failure(1, "failed", env.lastSession))
        assertFalse(InstallGuard.committed.value)
        assertTrue(env.dir.listFiles()!!.isEmpty())
        assertEquals("1.8.7", store.failedVersion)
        assertNotNull(InstallGuard.beginScriptStart())
    }

    @Test fun `without permission to install unknown apps the dialog explains it once`() = runBlocking<Unit> {
        env.canInstall = false
        coordinator.backgroundRun()
        assertTrue(env.commits.isEmpty())
        assertTrue(coordinator.state.value.explainUnknownSources)
        coordinator.unknownSourcesExplained()
        assertFalse(coordinator.state.value.explainUnknownSources)
    }

    @Test fun `a skipped version is not downloaded automatically`() = runBlocking<Unit> {
        store.skippedVersion = "1.8.7"
        coordinator.backgroundRun()
        assertEquals("", store.pendingVersion)
        assertTrue(env.dir.listFiles()!!.isEmpty())
    }

    @Test fun `the dialog is not shown at a foreground while a script runs or starts`() = runBlocking<Unit> {
        store.automatic = false
        env.conditions = env.conditions.copy(scriptBusy = true)
        coordinator.screenOpened()
        assertNull(coordinator.state.value.update)
        env.conditions = env.conditions.copy(scriptBusy = false)
        coordinator.dialogTick()
        assertNull(coordinator.state.value.update)
        coordinator.screenClosed()
        coordinator.screenOpened()
        assertNotNull(coordinator.state.value.update)
    }

    @Test fun `the dialog is not shown at a foreground while a Chaldea sync job works`() = runBlocking<Unit> {
        store.automatic = false
        env.conditions = env.conditions.copy(chaldeaJob = true)
        coordinator.screenOpened()
        assertNull(coordinator.state.value.update)
        env.conditions = env.conditions.copy(chaldeaJob = false)
        coordinator.screenClosed()
        coordinator.screenOpened()
        assertNotNull(coordinator.state.value.update)
    }

    @Test fun `log capture does not hide the dialog`() = runBlocking<Unit> {
        store.automatic = false
        env.conditions = env.conditions.copy(captureOn = true, fgoLastWindow = true)
        coordinator.screenOpened()
        assertNotNull(coordinator.state.value.update)
    }

    @Test fun `a script started with the dialog open closes it and refuses the install`() = runBlocking<Unit> {
        store.automatic = false
        coordinator.screenOpened()
        assertNotNull(coordinator.state.value.update)
        env.conditions = env.conditions.copy(scriptBusy = true)
        coordinator.updateNow()
        coordinator.backgroundRun()
        assertNull(coordinator.state.value.update)
        assertTrue(env.commits.isEmpty())
        assertTrue(env.dir.listFiles()!!.isEmpty())
        env.conditions = env.conditions.copy(scriptBusy = false)
        coordinator.screenClosed()
        coordinator.screenOpened()
        assertNotNull(coordinator.state.value.update)
    }

    @Test fun `a script starting during the download refuses the install and keeps the file`() = runBlocking<Unit> {
        store.automatic = false
        env.inspectorHook = { env.conditions = env.conditions.copy(scriptBusy = true) }
        coordinator.screenOpened()
        coordinator.updateNow()
        coordinator.backgroundRun()
        assertTrue(env.commits.isEmpty())
        assertNull(coordinator.state.value.update)
        assertEquals("1.8.7", store.pendingVersion)
        assertFalse(InstallGuard.committed.value)
    }

    @Test fun `the dialog closes when a busy state appears while it is open`() = runBlocking<Unit> {
        store.automatic = false
        coordinator.screenOpened()
        env.conditions = env.conditions.copy(chaldeaJob = true)
        coordinator.dialogTick()
        assertNull(coordinator.state.value.update)
    }

    @Test fun `Update now on a metered network without the option does not download and shows the Wi-Fi line`() =
        runBlocking<Unit> {
            store.automatic = false
            env.network = NetworkState(connected = true, metered = true)
            coordinator.screenOpened()
            coordinator.updateNow()
            coordinator.backgroundRun()
            assertTrue(env.dir.listFiles()!!.isEmpty())
            assertTrue(env.commits.isEmpty())
            assertTrue(coordinator.dialogTick())
            assertNotNull(coordinator.state.value.update)
        }

    @Test fun `Update now on a metered network with the option downloads and installs`() = runBlocking<Unit> {
        store.automatic = false
        store.mobileData = true
        env.network = NetworkState(connected = true, metered = true)
        coordinator.screenOpened()
        assertFalse(coordinator.dialogTick())
        coordinator.updateNow()
        coordinator.backgroundRun()
        assertEquals(1, env.commits.size)
    }

    @Test fun `Update now on an unmetered network downloads and installs`() = runBlocking<Unit> {
        store.automatic = false
        coordinator.screenOpened()
        assertFalse(coordinator.dialogTick())
        coordinator.updateNow()
        coordinator.backgroundRun()
        assertEquals(1, env.commits.size)
    }
}
