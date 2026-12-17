package io.github.fate_grand_automata.update

import android.content.Intent
import android.content.pm.PackageInstaller
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.time.Duration.Companion.milliseconds

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class UpdateConfirmationTest {
    private val store = MemoryStore()
    private val env = FakeEnv().apply { sdk = 30 }
    private val coordinator = testCoordinator(store, env)

    @Before fun reset() = InstallGuard.resetForTest()

    @After fun clean() {
        TestScopes.cancelAll()
        InstallGuard.resetForTest()
        env.dir.deleteRecursively()
    }

    @Test fun confirmationArrivingInTheBackgroundIsLaunchedAtTheNextForeground() = runBlocking<Unit> {
        coordinator.backgroundRun()
        coordinator.updateNow()
        assertTrue(InstallGuard.committed.value)
        val confirm = Intent("confirm")
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, SESSION_ID))
        assertFalse(InstallGuard.committed.value)
        val launched = mutableListOf<Intent>()
        coordinator.screenOpened { launched += it }
        assertEquals(listOf(confirm), launched)
        assertTrue(InstallGuard.committed.value)
    }

    @Test fun aHeldConfirmationStopsTheRetryUntilItIsLaunched() = runBlocking<Unit> {
        val silentEnv = FakeEnv().apply { conditions = conditions.copy(scriptBusy = true) }
        val fast = testCoordinator(store, silentEnv, retryInterval = 20.milliseconds)
        fast.backgroundRun()
        assertTrue(fast.retryLoopRunning())
        val confirm = Intent("confirm")
        fast.onInstallStatus(InstallStatus.PendingUserAction(confirm, SESSION_ID))
        awaitRetryEnd(fast)
        assertFalse(silentEnv.retryScheduled)
        silentEnv.conditions = silentEnv.conditions.copy(scriptBusy = false)
        val launched = mutableListOf<Intent>()
        fast.screenOpened { launched += it }
        assertEquals(listOf(confirm), launched)
        assertTrue(fast.retryLoopRunning())
        silentEnv.dir.deleteRecursively()
    }

    private suspend fun heldConfirmation(): Intent {
        coordinator.backgroundRun()
        coordinator.updateNow()
        assertTrue(InstallGuard.committed.value)
        val confirm = Intent("held")
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, SESSION_ID))
        assertFalse(InstallGuard.committed.value)
        return confirm
    }

    private fun launchedAtTheNextScreen(): List<Intent> {
        val launched = mutableListOf<Intent>()
        coordinator.screenOpened { launched += it }
        return launched
    }

    @Test fun aHeldConfirmationOfASkippedVersionIsDroppedAndItsSessionAbandoned() = runBlocking<Unit> {
        val confirm = heldConfirmation()
        coordinator.skip()
        assertFalse(confirm in launchedAtTheNextScreen())
        assertEquals(listOf(SESSION_ID), env.abandonedSessions)
        assertFalse(InstallGuard.committed.value)
    }

    @Test fun aHeldConfirmationIsDroppedWhenUpdateChecksAreTurnedOff() = runBlocking<Unit> {
        val confirm = heldConfirmation()
        store.checkEnabled = false
        assertFalse(confirm in launchedAtTheNextScreen())
        assertEquals(listOf(SESSION_ID), env.abandonedSessions)
        assertFalse(InstallGuard.committed.value)
    }

    @Test fun aHeldConfirmationIsDroppedWhenANewerReleaseSupersedesIt() = runBlocking<Unit> {
        val confirm = heldConfirmation()
        env.json = TestRelease.json(version = "1.8.8")
        env.now += 31 * 60_000L
        coordinator.check()
        assertEquals(listOf(SESSION_ID), env.abandonedSessions)
        assertFalse(confirm in launchedAtTheNextScreen())
    }

    @Test fun aHeldConfirmationIsDroppedWhenALaterInstallOfThatVersionIsDeclined() = runBlocking<Unit> {
        val confirm = heldConfirmation()
        coordinator.onInstallStatus(InstallStatus.Failure(PackageInstaller.STATUS_FAILURE_ABORTED, null))
        assertFalse(confirm in launchedAtTheNextScreen())
        assertEquals(listOf(SESSION_ID), env.abandonedSessions)
    }

    @Test fun aConfirmationForAVersionSkippedWhileItWasCommittedIsAbandonedNotOpened() = runBlocking<Unit> {
        coordinator.backgroundRun()
        val launched = mutableListOf<Intent>()
        coordinator.screenOpened { launched += it }
        coordinator.updateNow()
        assertTrue(InstallGuard.committed.value)
        coordinator.skip()
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(Intent("late"), SESSION_ID))
        assertTrue(launched.isEmpty())
        assertFalse(InstallGuard.committed.value)
        assertEquals(listOf(SESSION_ID), env.abandonedSessions)
    }

    @Test fun startKeepsTheSessionOfAHeldConfirmation() = runBlocking<Unit> {
        val confirm = heldConfirmation()
        coordinator.start()
        assertEquals(0, env.abandoned)
        assertEquals(listOf(confirm), launchedAtTheNextScreen())
    }

    private suspend fun declinedOnce(silentEnv: FakeEnv, launched: MutableList<Intent>): UpdateCoordinator {
        val fast = testCoordinator(store, silentEnv, retryInterval = 20.milliseconds)
        fast.backgroundRun()
        assertEquals(1, silentEnv.commits.size)
        fast.screenOpened { launched += it }
        fast.onInstallStatus(InstallStatus.PendingUserAction(Intent("confirm"), SESSION_ID))
        assertEquals(1, launched.size)
        fast.onInstallStatus(InstallStatus.Failure(PackageInstaller.STATUS_FAILURE_ABORTED, null))
        fast.screenClosed()
        return fast
    }

    @Test fun aDeclinedConfirmationStopsAutomaticInstallsOfThatVersionForADayButNotUpdateNow() = runBlocking<Unit> {
        val silentEnv = FakeEnv()
        val launched = mutableListOf<Intent>()
        val fast = declinedOnce(silentEnv, launched)
        delay(300)
        awaitRetryEnd(fast)
        assertFalse(fast.tryAutoInstall())
        assertEquals(1, silentEnv.commits.size)
        assertEquals(1, launched.size)
        assertFalse(silentEnv.retryScheduled)
        fast.updateNow()
        assertEquals(2, silentEnv.commits.size)
        silentEnv.dir.deleteRecursively()
    }

    @Test fun aDeclinedVersionIsInstalledAutomaticallyAgainAfterADay() = runBlocking<Unit> {
        val silentEnv = FakeEnv()
        val fast = declinedOnce(silentEnv, mutableListOf())
        awaitRetryEnd(fast)
        silentEnv.now += 24 * 60 * 60_000L + 60_000L
        fast.backgroundRun()
        assertEquals(2, silentEnv.commits.size)
        assertTrue(fast.retryLoopRunning())
        silentEnv.dir.deleteRecursively()
    }

    private suspend fun committedAutomatically(silentEnv: FakeEnv): UpdateCoordinator {
        val auto = testCoordinator(store, silentEnv)
        auto.backgroundRun()
        assertEquals(1, silentEnv.commits.size)
        assertTrue(InstallGuard.committed.value)
        return auto
    }

    private fun tryAutoInstallWhenTheGuardOpens(auto: UpdateCoordinator, results: MutableList<Boolean>) {
        TestScopes.create().launch {
            InstallGuard.committed.collect { committed ->
                if (!committed && results.isEmpty()) results += auto.tryAutoInstall()
            }
        }
    }

    @Test fun aConfirmationArrivingDuringAnAutomaticInstallAttemptStopsASecondCommit() = runBlocking<Unit> {
        val silentEnv = FakeEnv()
        val auto = committedAutomatically(silentEnv)
        silentEnv.onConditions =
            { auto.onInstallStatus(InstallStatus.PendingUserAction(Intent("confirm"), SESSION_ID)) }
        assertFalse(auto.tryAutoInstall())
        assertEquals(1, silentEnv.commits.size)
        silentEnv.dir.deleteRecursively()
    }

    @Test fun aDeclineArrivingDuringAnAutomaticInstallAttemptStopsASecondCommit() = runBlocking<Unit> {
        val silentEnv = FakeEnv()
        val auto = committedAutomatically(silentEnv)
        silentEnv.onConditions = {
            auto.onInstallStatus(InstallStatus.Failure(PackageInstaller.STATUS_FAILURE_ABORTED, null))
        }
        assertFalse(auto.tryAutoInstall())
        assertEquals(1, silentEnv.commits.size)
        silentEnv.dir.deleteRecursively()
    }

    @Test fun noAutomaticInstallSlipsInWhenTheGuardOpensForAConfirmation() = runBlocking<Unit> {
        val silentEnv = FakeEnv()
        val auto = committedAutomatically(silentEnv)
        val results = mutableListOf<Boolean>()
        tryAutoInstallWhenTheGuardOpens(auto, results)
        auto.onInstallStatus(InstallStatus.PendingUserAction(Intent("confirm"), SESSION_ID))
        assertEquals(listOf(false), results)
        assertEquals(1, silentEnv.commits.size)
        silentEnv.dir.deleteRecursively()
    }

    @Test fun noAutomaticInstallSlipsInWhenTheGuardOpensForADecline() = runBlocking<Unit> {
        val silentEnv = FakeEnv()
        val auto = committedAutomatically(silentEnv)
        val results = mutableListOf<Boolean>()
        tryAutoInstallWhenTheGuardOpens(auto, results)
        auto.onInstallStatus(InstallStatus.Failure(PackageInstaller.STATUS_FAILURE_ABORTED, null))
        assertEquals(listOf(false), results)
        assertEquals(1, silentEnv.commits.size)
        silentEnv.dir.deleteRecursively()
    }

    @Test fun noAutomaticInstallSlipsInWhenTheGuardOpensForAFailure() = runBlocking<Unit> {
        val silentEnv = FakeEnv()
        val auto = committedAutomatically(silentEnv)
        val results = mutableListOf<Boolean>()
        tryAutoInstallWhenTheGuardOpens(auto, results)
        auto.onInstallStatus(InstallStatus.Failure(PackageInstaller.STATUS_FAILURE, "broken"))
        assertEquals(listOf(false), results)
        assertEquals(1, silentEnv.commits.size)
        silentEnv.dir.deleteRecursively()
    }

    @Test fun aHeldConfirmationThatCannotOpenReleasesTheGuardAndIsKeptForTheNextScreen() = runBlocking<Unit> {
        coordinator.backgroundRun()
        coordinator.updateNow()
        val confirm = Intent("confirm")
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, SESSION_ID))
        coordinator.screenOpenedWith { false }
        assertFalse(InstallGuard.committed.value)
        assertFalse(coordinator.state.value.installing)
        coordinator.screenClosed()
        val launched = mutableListOf<Intent>()
        coordinator.screenOpened { launched += it }
        assertEquals(listOf(confirm), launched)
        assertTrue(InstallGuard.committed.value)
    }

    @Test fun aConfirmationThatCannotOpenInTheForegroundReleasesTheGuardAndIsKept() = runBlocking<Unit> {
        coordinator.screenOpenedWith { false }
        coordinator.backgroundRun()
        coordinator.updateNow()
        val confirm = Intent("confirm")
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, SESSION_ID))
        assertFalse(InstallGuard.committed.value)
        assertFalse(coordinator.state.value.installing)
        coordinator.screenClosed()
        val launched = mutableListOf<Intent>()
        coordinator.screenOpened { launched += it }
        assertEquals(listOf(confirm), launched)
    }

    @Test fun confirmationInTheForegroundIsLaunchedAtOnce() = runBlocking<Unit> {
        val launched = mutableListOf<Intent>()
        coordinator.screenOpened { launched += it }
        coordinator.backgroundRun()
        coordinator.updateNow()
        val confirm = Intent("confirm")
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, SESSION_ID))
        assertEquals(listOf(confirm), launched)
    }

    @Test fun declinedConfirmationKeepsTheFileAndHidesTheVersionForADay() = runBlocking<Unit> {
        coordinator.backgroundRun()
        coordinator.updateNow()
        coordinator.onInstallStatus(InstallStatus.Failure(PackageInstaller.STATUS_FAILURE_ABORTED, null))
        assertFalse(InstallGuard.committed.value)
        assertEquals("1.8.7", store.pendingVersion)
        assertEquals("1.8.7", store.laterVersion)
        assertEquals("", store.failedVersion)
    }

    @Test fun pendingUserActionWithoutIntentIsAFailure() {
        val intent = Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
        assertTrue(UpdateInstaller.parse(intent) is InstallStatus.Failure)
        val success = Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS)
        assertEquals(InstallStatus.Success, UpdateInstaller.parse(success))
    }
}
