package io.github.fate_grand_automata.update

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.ui.ProjectionConsentActivity
import io.github.fate_grand_automata.ui.main.MainActivity
import io.github.fate_grand_automata.ui.skill_maker.SkillMakerActivity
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
    class MainScreen : Activity()

    class EditorScreen : Activity()

    class PromptScreen : Activity()

    private val store = MemoryStore()
    private val env = FakeEnv()
    private val coordinator = testCoordinator(store, env)
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val callbacks = UpdateActivityCallbacks(
        coordinator,
        coversScreen = { it != PromptScreen::class.java },
        keepsEdits = { it == EditorScreen::class.java },
    )
    private val probes = mutableListOf<Application.ActivityLifecycleCallbacks>()

    @Before fun setUp() {
        InstallGuard.resetForTest()
        ForegroundGame.resetForTest()
        app.registerActivityLifecycleCallbacks(callbacks)
    }

    @After fun clean() {
        app.unregisterActivityLifecycleCallbacks(callbacks)
        probes.forEach { app.unregisterActivityLifecycleCallbacks(it) }
        TestScopes.cancelAll()
        InstallGuard.resetForTest()
        ForegroundGame.resetForTest()
        env.dir.deleteRecursively()
    }

    private fun probe(onStopped: () -> Unit = {}, onDestroyed: () -> Unit = {}) {
        val probe = object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStopped(activity: Activity) = onStopped()

            override fun onActivityDestroyed(activity: Activity) = onDestroyed()

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivityStarted(activity: Activity) = Unit

            override fun onActivityResumed(activity: Activity) = Unit

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        }
        probes += probe
        app.registerActivityLifecycleCallbacks(probe)
    }

    @Test fun anyStartedActivityHoldsAutomaticInstallsUntilTheLastOneStops() = runBlocking<Unit> {
        val main = Robolectric.buildActivity(MainScreen::class.java).create().start()
        val other = Robolectric.buildActivity(PromptScreen::class.java).create().start()
        main.stop()
        coordinator.backgroundRun()
        assertEquals("1.8.7", store.pendingVersion)
        assertTrue(env.commits.isEmpty())
        assertFalse(coordinator.tryAutoInstall())
        other.stop()
        assertTrue(coordinator.tryAutoInstall())
        assertEquals(1, env.commits.size)
    }

    @Test fun aRotationKeepsTheScreenCountedThroughTheOldInstancesStopAndDestroy() {
        val seen = mutableListOf<Boolean>()
        val screen = Robolectric.buildActivity(MainScreen::class.java).setup()
        probe(
            onStopped = { seen += coordinator.anyActivityStarted() },
            onDestroyed = { seen += coordinator.anyActivityStarted() },
        )
        screen.recreate()
        assertEquals(listOf(true, true), seen)
        assertTrue(coordinator.anyActivityStarted())
        screen.pause().stop()
        assertFalse(coordinator.anyActivityStarted())
    }

    @Test fun anOpenEditorHoldsAutomaticInstallsWhileStoppedUntilItIsDestroyed() = runBlocking<Unit> {
        val editor = Robolectric.buildActivity(EditorScreen::class.java).setup()
        editor.pause().stop()
        assertFalse(coordinator.anyActivityStarted())
        assertTrue(coordinator.editorOpen())
        coordinator.backgroundRun()
        assertEquals("1.8.7", store.pendingVersion)
        assertTrue(env.commits.isEmpty())
        assertFalse(coordinator.tryAutoInstall())
        editor.destroy()
        assertFalse(coordinator.editorOpen())
        assertTrue(coordinator.tryAutoInstall())
    }

    @Test fun aStoppedMainScreenLeftBehindStillAllowsAutomaticInstalls() = runBlocking<Unit> {
        val main = Robolectric.buildActivity(MainScreen::class.java).setup()
        main.pause().stop()
        assertFalse(coordinator.editorOpen())
        coordinator.backgroundRun()
        assertEquals(1, env.commits.size)
    }

    @Test fun anEditorRotationKeepsTheEditorOpenThroughTheOldInstancesDestroy() {
        val seen = mutableListOf<Boolean>()
        val editor = Robolectric.buildActivity(EditorScreen::class.java).setup()
        probe(onDestroyed = { seen += coordinator.editorOpen() })
        editor.recreate()
        assertEquals(listOf(true), seen)
        assertTrue(coordinator.editorOpen())
        editor.pause().stop().destroy()
        assertFalse(coordinator.editorOpen())
    }

    @Test fun aSeeThroughScreenLeavesTheGameFlagAndAFullScreenEndsIt() {
        ForegroundGame.onWindowStateChanged(FGO_PACKAGE, OWN_PACKAGE, true)
        Robolectric.buildActivity(PromptScreen::class.java).setup()
        assertTrue(coordinator.anyActivityStarted())
        assertTrue(ForegroundGame.lastWindowIsFgo)
        Robolectric.buildActivity(MainScreen::class.java).setup()
        assertFalse(ForegroundGame.lastWindowIsFgo)
    }

    @Test fun onlyTheMainScreenAndTheSkillMakerCoverTheGame() {
        assertTrue(UpdateActivityCallbacks.coversScreen(MainActivity::class.java))
        assertTrue(UpdateActivityCallbacks.coversScreen(SkillMakerActivity::class.java))
        assertFalse(UpdateActivityCallbacks.coversScreen(ProjectionConsentActivity::class.java))
    }

    @Test fun onlyTheSkillMakerKeepsUnsavedEdits() {
        assertTrue(UpdateActivityCallbacks.keepsEdits(SkillMakerActivity::class.java))
        assertFalse(UpdateActivityCallbacks.keepsEdits(MainActivity::class.java))
        assertFalse(UpdateActivityCallbacks.keepsEdits(ProjectionConsentActivity::class.java))
    }
}
