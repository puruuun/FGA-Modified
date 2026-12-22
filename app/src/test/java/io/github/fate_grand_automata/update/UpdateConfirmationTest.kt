package io.github.fate_grand_automata.update

import android.content.Intent
import android.content.pm.PackageInstaller
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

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

    private suspend fun installFromManualCheck() {
        store.automatic = false
        coordinator.checkNow().join()
        assertEquals("1.8.7", coordinator.state.value.update?.version)
        coordinator.updateNow()
        withTimeout(5.seconds) { while (env.commits.isEmpty()) delay(10) }
        assertTrue(InstallGuard.committed.value)
    }

    @Test fun reopeningDownloadProgressPreservesExplicitInstallConfirmation() = runBlocking<Unit> {
        store.checkEnabled = false
        var checks = 0
        env.inspectorHook = {
            if (++checks == 1) {
                coordinator.dismiss()
                runBlocking { coordinator.checkNow().join() }
            } else {
                runBlocking { coordinator.check() }
            }
        }
        installFromManualCheck()
        assertEquals(1, env.calls)
        assertTrue(env.commits.single().isFile)
        val confirm = Intent("manual")
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, env.lastSession))
        assertEquals(listOf(confirm), launchedAtTheNextScreen())
    }

    @Test fun aForegroundCheckDuringManualVerificationRetainsTheApk() = runBlocking<Unit> {
        store.checkEnabled = false
        var checks = 0
        env.inspectorHook = {
            if (++checks == 2) runBlocking { coordinator.check() }
        }
        installFromManualCheck()
        assertEquals(2, checks)
        assertEquals("1.8.7", store.pendingVersion)
        assertTrue(env.commits.single().isFile)
    }

    @Test fun aManualInstallWithChecksOffCanConfirmAfterReturningToTheApp() = runBlocking<Unit> {
        store.checkEnabled = false
        installFromManualCheck()
        val confirm = Intent("manual")
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, env.lastSession))
        coordinator.check()
        assertEquals(listOf(confirm), launchedAtTheNextScreen())
        assertFalse(store.checkEnabled)
        assertTrue(env.abandonedSessions.isEmpty())
    }

    @Test fun aManualInstallOfAPreviouslySkippedReleaseCanConfirmWithoutClearingTheSkip() = runBlocking<Unit> {
        store.skippedVersion = "1.8.7"
        installFromManualCheck()
        val confirm = Intent("manual")
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, env.lastSession))
        assertEquals(listOf(confirm), launchedAtTheNextScreen())
        assertEquals("1.8.7", store.skippedVersion)
        assertTrue(env.abandonedSessions.isEmpty())
    }

    @Test fun aPreviouslyPostponedManualInstallCanConfirmOnReturn() = runBlocking<Unit> {
        store.laterVersion = "1.8.7"
        val until = env.now + 60.seconds.inWholeMilliseconds
        store.laterUntil = until
        installFromManualCheck()
        val confirm = Intent("manual")
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, env.lastSession))
        assertEquals(listOf(confirm), launchedAtTheNextScreen())
        assertEquals(until, store.laterUntil)
    }

    @Test fun disablingChecksAfterManualInstallStartedStillDropsItsConfirmation() = runBlocking<Unit> {
        installFromManualCheck()
        store.checkEnabled = false
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(Intent("unwanted"), env.lastSession))
        assertEquals(listOf(SESSION_ID), env.abandonedSessions)
        assertTrue(launchedAtTheNextScreen().isEmpty())
    }

    @Test fun confirmationArrivingInTheBackgroundIsLaunchedAtTheNextForeground() = runBlocking<Unit> {
        coordinator.backgroundRun()
        coordinator.updateNow()
        assertTrue(InstallGuard.committed.value)
        val confirm = Intent("confirm")
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, env.lastSession))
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
        silentEnv.conditions = silentEnv.conditions.copy(scriptBusy = false)
        withTimeout(5.seconds) { while (silentEnv.commits.isEmpty()) delay(10) }
        val confirm = Intent("confirm")
        fast.onInstallStatus(InstallStatus.PendingUserAction(confirm, silentEnv.lastSession))
        awaitRetryEnd(fast)
        assertFalse(silentEnv.retryScheduled)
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
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, env.lastSession))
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
        env.now += 61 * 60_000L
        coordinator.check()
        assertEquals(listOf(SESSION_ID), env.abandonedSessions)
        assertFalse(confirm in launchedAtTheNextScreen())
    }

    @Test fun aHeldConfirmationIsDroppedWhenALaterInstallOfThatVersionIsDeclined() = runBlocking<Unit> {
        val confirm = heldConfirmation()
        coordinator.onInstallStatus(
            InstallStatus.Failure(PackageInstaller.STATUS_FAILURE_ABORTED, null, env.lastSession),
        )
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
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(Intent("late"), env.lastSession))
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
        fast.onInstallStatus(InstallStatus.PendingUserAction(Intent("confirm"), silentEnv.lastSession))
        assertEquals(1, launched.size)
        fast.onInstallStatus(
            InstallStatus.Failure(PackageInstaller.STATUS_FAILURE_ABORTED, null, silentEnv.lastSession),
        )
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
            { auto.onInstallStatus(InstallStatus.PendingUserAction(Intent("confirm"), silentEnv.lastSession)) }
        assertFalse(auto.tryAutoInstall())
        assertEquals(1, silentEnv.commits.size)
        silentEnv.dir.deleteRecursively()
    }

    @Test fun aDeclineArrivingDuringAnAutomaticInstallAttemptStopsASecondCommit() = runBlocking<Unit> {
        val silentEnv = FakeEnv()
        val auto = committedAutomatically(silentEnv)
        silentEnv.onConditions = {
            auto.onInstallStatus(
                InstallStatus.Failure(PackageInstaller.STATUS_FAILURE_ABORTED, null, silentEnv.lastSession),
            )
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
        auto.onInstallStatus(InstallStatus.PendingUserAction(Intent("confirm"), silentEnv.lastSession))
        assertEquals(listOf(false), results)
        assertEquals(1, silentEnv.commits.size)
        silentEnv.dir.deleteRecursively()
    }

    @Test fun noAutomaticInstallSlipsInWhenTheGuardOpensForADecline() = runBlocking<Unit> {
        val silentEnv = FakeEnv()
        val auto = committedAutomatically(silentEnv)
        val results = mutableListOf<Boolean>()
        tryAutoInstallWhenTheGuardOpens(auto, results)
        auto.onInstallStatus(
            InstallStatus.Failure(PackageInstaller.STATUS_FAILURE_ABORTED, null, silentEnv.lastSession),
        )
        assertEquals(listOf(false), results)
        assertEquals(1, silentEnv.commits.size)
        silentEnv.dir.deleteRecursively()
    }

    @Test fun noAutomaticInstallSlipsInWhenTheGuardOpensForAFailure() = runBlocking<Unit> {
        val silentEnv = FakeEnv()
        val auto = committedAutomatically(silentEnv)
        val results = mutableListOf<Boolean>()
        tryAutoInstallWhenTheGuardOpens(auto, results)
        auto.onInstallStatus(InstallStatus.Failure(PackageInstaller.STATUS_FAILURE, "broken", silentEnv.lastSession))
        assertEquals(listOf(false), results)
        assertEquals(1, silentEnv.commits.size)
        silentEnv.dir.deleteRecursively()
    }

    @Test fun aHeldConfirmationThatCannotOpenReleasesTheGuardAndIsKeptForTheNextScreen() = runBlocking<Unit> {
        coordinator.backgroundRun()
        coordinator.updateNow()
        val confirm = Intent("confirm")
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, env.lastSession))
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
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, env.lastSession))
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
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, env.lastSession))
        assertEquals(listOf(confirm), launched)
    }

    @Test fun declinedConfirmationKeepsTheFileAndHidesTheVersionForADay() = runBlocking<Unit> {
        coordinator.backgroundRun()
        coordinator.updateNow()
        coordinator.onInstallStatus(
            InstallStatus.Failure(PackageInstaller.STATUS_FAILURE_ABORTED, null, env.lastSession),
        )
        assertFalse(InstallGuard.committed.value)
        assertEquals("1.8.7", store.pendingVersion)
        assertEquals("1.8.7", store.laterVersion)
        assertEquals("", store.failedVersion)
    }

    @Test fun pendingUserActionWithoutIntentIsAFailure() {
        val intent = Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
        assertTrue(UpdateInstaller.parse(intent) is InstallStatus.Failure)
        val success = Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS)
        assertEquals(InstallStatus.Success(UpdateInstaller.NO_SESSION), UpdateInstaller.parse(success))
    }

    @Test fun parsingKeepsTheSessionIdOfEveryStatusAndMarksAMissingOne() {
        val confirm = Intent("confirm")
        val pending = Intent()
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
            .putExtra(Intent.EXTRA_INTENT, confirm)
        assertEquals(UpdateInstaller.NO_SESSION, UpdateInstaller.parse(pending).sessionId)
        pending.putExtra(PackageInstaller.EXTRA_SESSION_ID, SESSION_ID)
        assertEquals(SESSION_ID, UpdateInstaller.parse(pending).sessionId)
        val aborted = Intent()
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_ABORTED)
            .putExtra(PackageInstaller.EXTRA_SESSION_ID, SESSION_ID)
        assertEquals(
            InstallStatus.Failure(PackageInstaller.STATUS_FAILURE_ABORTED, null, SESSION_ID),
            UpdateInstaller.parse(aborted),
        )
        val success = Intent()
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS)
            .putExtra(PackageInstaller.EXTRA_SESSION_ID, SESSION_ID)
        assertEquals(InstallStatus.Success(SESSION_ID), UpdateInstaller.parse(success))
    }

    @Test fun aStatusWithoutASessionIdLeavesTheCommittedInstallAlone() = runBlocking<Unit> {
        coordinator.backgroundRun()
        coordinator.updateNow()
        assertTrue(InstallGuard.committed.value)
        coordinator.onInstallStatus(
            InstallStatus.Failure(PackageInstaller.STATUS_FAILURE, "x", UpdateInstaller.NO_SESSION),
        )
        assertTrue(InstallGuard.committed.value)
        assertEquals("", store.failedVersion)
        assertEquals("1.8.7", store.pendingVersion)
    }

    private suspend fun newerReleaseWhileTheOlderConfirmationIsOpen(launched: MutableList<Intent>): Int {
        coordinator.backgroundRun()
        coordinator.screenOpened { launched += it }
        coordinator.updateNow()
        val old = env.lastSession
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(Intent("old"), old))
        assertEquals(1, launched.size)
        assertTrue(InstallGuard.committed.value)
        env.json = TestRelease.json(version = "1.8.8")
        env.now += 61 * 60_000L
        coordinator.backgroundRun()
        assertEquals("1.8.8", store.pendingVersion)
        return old
    }

    @Test fun aDeclineOfAnOlderVersionsOpenConfirmationLeavesTheNewerDownloadAlone() = runBlocking<Unit> {
        val old = newerReleaseWhileTheOlderConfirmationIsOpen(mutableListOf())
        val newer = store.pendingPath
        coordinator.onInstallStatus(InstallStatus.Failure(PackageInstaller.STATUS_FAILURE_ABORTED, null, old))
        assertFalse(InstallGuard.committed.value)
        assertEquals("1.8.8", store.pendingVersion)
        assertTrue(java.io.File(newer).isFile)
        assertEquals("1.8.7", store.declinedVersion)
        assertEquals("1.8.7", store.laterVersion)
        assertEquals("", store.failedVersion)
    }

    @Test fun aFailureOfAnOlderVersionsOpenConfirmationLeavesTheNewerDownloadAlone() = runBlocking<Unit> {
        val old = newerReleaseWhileTheOlderConfirmationIsOpen(mutableListOf())
        val newer = store.pendingPath
        coordinator.onInstallStatus(InstallStatus.Failure(PackageInstaller.STATUS_FAILURE, "old", old))
        assertFalse(InstallGuard.committed.value)
        assertEquals("1.8.8", store.pendingVersion)
        assertTrue(java.io.File(newer).isFile)
        assertEquals("1.8.7", store.failedVersion)
    }

    @Test fun aStatusOfAnUnknownSessionLeavesTheHeldAndThenTheCommittedInstallAlone() = runBlocking<Unit> {
        val confirm = heldConfirmation()
        coordinator.onInstallStatus(InstallStatus.Failure(PackageInstaller.STATUS_FAILURE_ABORTED, null, 99))
        assertEquals("", store.declinedVersion)
        assertTrue(env.abandonedSessions.isEmpty())
        assertEquals(listOf(confirm), launchedAtTheNextScreen())
        coordinator.onInstallStatus(InstallStatus.Failure(PackageInstaller.STATUS_FAILURE, "old", 99))
        assertTrue(InstallGuard.committed.value)
        assertEquals("", store.failedVersion)
        assertEquals("1.8.7", store.pendingVersion)
    }

    private suspend fun heldThenUpdateNow() {
        heldConfirmation()
        coordinator.updateNow()
        assertTrue(InstallGuard.committed.value)
        assertTrue(coordinator.state.value.installing)
    }

    @Test fun updateNowDropsTheHeldConfirmationBeforeCommittingANewSession() = runBlocking<Unit> {
        heldThenUpdateNow()
        assertEquals(listOf(SESSION_ID), env.abandonedSessions)
        assertEquals(SESSION_ID + 1, env.lastSession)
    }

    private fun assertTheNewSessionCarriesOn() {
        assertTrue(InstallGuard.committed.value)
        assertTrue(coordinator.state.value.installing)
        assertEquals("1.8.7", store.pendingVersion)
        assertTrue(java.io.File(store.pendingPath).isFile)
        assertEquals("", store.failedVersion)
        assertEquals("", store.declinedVersion)
        assertEquals("", store.laterVersion)
        val confirm = Intent("new")
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm, env.lastSession))
        assertEquals(listOf(confirm), launchedAtTheNextScreen())
    }

    @Test fun aFailureOfTheReplacedSessionLeavesTheNewInstallAlone() = runBlocking<Unit> {
        heldThenUpdateNow()
        coordinator.onInstallStatus(InstallStatus.Failure(PackageInstaller.STATUS_FAILURE, "gone", SESSION_ID))
        assertTheNewSessionCarriesOn()
    }

    @Test fun aDeclineOfTheReplacedSessionLeavesTheNewInstallAlone() = runBlocking<Unit> {
        heldThenUpdateNow()
        coordinator.onInstallStatus(InstallStatus.Failure(PackageInstaller.STATUS_FAILURE_ABORTED, null, SESSION_ID))
        assertTheNewSessionCarriesOn()
    }

    @Test fun aLateConfirmationOfTheReplacedSessionLeavesTheNewInstallAlone() = runBlocking<Unit> {
        heldThenUpdateNow()
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(Intent("replaced"), SESSION_ID))
        assertTheNewSessionCarriesOn()
    }

    @Test fun aLaterTimeTooFarAheadForTheClockDoesNotStopTheHeldConfirmation() = runBlocking<Unit> {
        val confirm = heldConfirmation()
        store.laterVersion = "1.8.7"
        store.laterUntil = env.now + 10 * UpdatePolicy.laterDuration.inWholeMilliseconds
        assertEquals(listOf(confirm), launchedAtTheNextScreen())
    }

    @Test fun aLateConfirmationOfAnOlderVersionIsNotOpenedAsTheNewerOne() = runBlocking<Unit> {
        coordinator.backgroundRun()
        val launched = mutableListOf<Intent>()
        coordinator.screenOpened { launched += it }
        coordinator.updateNow()
        val old = env.lastSession
        env.json = TestRelease.json(version = "1.8.8")
        env.now += 61 * 60_000L
        coordinator.backgroundRun()
        assertEquals("1.8.8", store.pendingVersion)
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(Intent("old"), old))
        assertTrue(launched.isEmpty())
        assertEquals(listOf(old), env.abandonedSessions)
        assertFalse(InstallGuard.committed.value)
        assertTrue(launchedAtTheNextScreen().isEmpty())
    }

    @Test fun aLateConfirmationOfAnUnknownSessionIsAbandonedNotOpened() = runBlocking<Unit> {
        coordinator.backgroundRun()
        val launched = mutableListOf<Intent>()
        coordinator.screenOpened { launched += it }
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(Intent("stray"), 99))
        assertTrue(launched.isEmpty())
        assertEquals(listOf(99), env.abandonedSessions)
    }

    @Test fun aConfirmationThatFailsToOpenWhileItsVersionIsClearedIsNotKept() = runBlocking<Unit> {
        coordinator.backgroundRun()
        val opening = CountDownLatch(1)
        val fail = CountDownLatch(1)
        var blockLaunch = false
        coordinator.screenOpenedWith {
            if (blockLaunch) {
                opening.countDown()
                fail.await(5, TimeUnit.SECONDS)
            }
            false
        }
        coordinator.updateNow()
        assertTrue(InstallGuard.committed.value)
        blockLaunch = true
        val arrival = thread {
            coordinator.onInstallStatus(InstallStatus.PendingUserAction(Intent("held"), env.lastSession))
        }
        assertTrue(opening.await(5, TimeUnit.SECONDS))
        store.onPendingVersionSet = {
            store.onPendingVersionSet = {}
            fail.countDown()
            arrival.join(5_000)
        }
        env.json = TestRelease.json(version = "1.8.8")
        env.now += 61 * 60_000L
        coordinator.check()
        arrival.join(5_000)
        assertEquals(listOf(SESSION_ID), env.abandonedSessions)
        assertFalse(InstallGuard.committed.value)
    }

    @Test fun aHeldConfirmationIsNotReopenedAfterLaterButUpdateNowStillOpensOne() = runBlocking<Unit> {
        val confirm = heldConfirmation()
        coordinator.later()
        val launched = mutableListOf<Intent>()
        coordinator.screenOpened { launched += it }
        assertTrue(launched.isEmpty())
        assertFalse(InstallGuard.committed.value)
        coordinator.updateNow()
        val fresh = Intent("fresh")
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(fresh, env.lastSession))
        assertEquals(listOf(fresh), launched)
        assertEquals(listOf(SESSION_ID), env.abandonedSessions)
        assertFalse(confirm in launched)
    }
}
