package io.github.fate_grand_automata.update

import android.content.Intent
import android.content.pm.PackageInstaller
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
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm))
        assertFalse(InstallGuard.committed.value)
        val launched = mutableListOf<Intent>()
        coordinator.onForeground { launched += it }
        assertEquals(listOf(confirm), launched)
        assertTrue(InstallGuard.committed.value)
    }

    @Test fun confirmationInTheForegroundIsLaunchedAtOnce() = runBlocking<Unit> {
        val launched = mutableListOf<Intent>()
        coordinator.onForeground { launched += it }
        coordinator.backgroundRun()
        coordinator.updateNow()
        val confirm = Intent("confirm")
        coordinator.onInstallStatus(InstallStatus.PendingUserAction(confirm))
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
