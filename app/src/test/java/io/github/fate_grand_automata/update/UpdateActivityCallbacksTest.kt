package io.github.fate_grand_automata.update

import android.app.Activity
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [32])
class UpdateActivityCallbacksTest {
    private val store = MemoryStore()
    private val env = FakeEnv()
    private val coordinator = testCoordinator(store, env)
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val callbacks = UpdateActivityCallbacks(coordinator)

    @Before fun setUp() {
        InstallGuard.resetForTest()
        app.registerActivityLifecycleCallbacks(callbacks)
    }

    @After fun clean() {
        app.unregisterActivityLifecycleCallbacks(callbacks)
        TestScopes.cancelAll()
        InstallGuard.resetForTest()
        ForegroundGame.resetForTest()
        env.dir.deleteRecursively()
    }

    @Test fun anyStartedActivityHoldsAutomaticInstallsUntilTheLastOneStops() = runBlocking<Unit> {
        val main = Robolectric.buildActivity(Activity::class.java).create().start()
        val editor = Robolectric.buildActivity(Activity::class.java).create().start()
        main.stop()
        coordinator.backgroundRun()
        assertEquals("1.8.7", store.pendingVersion)
        assertTrue(env.commits.isEmpty())
        assertFalse(coordinator.tryAutoInstall())
        editor.stop()
        assertTrue(coordinator.tryAutoInstall())
        assertEquals(1, env.commits.size)
    }
}
