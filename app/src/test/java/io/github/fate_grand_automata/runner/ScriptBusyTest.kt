package io.github.fate_grand_automata.runner

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.update.InstallGuard
import io.github.fate_grand_automata.util.ScriptState
import io.github.lib_automata.EntryPoint
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Pattern
import io.github.lib_automata.ScreenshotService
import io.github.lib_automata.ScriptAbortException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class ScriptBusyTest {
    private val services = mutableListOf<ServiceController<ScriptRunnerService>>()
    private val releases = mutableListOf<CountDownLatch>()
    private val gates = mutableListOf<CompletableDeferred<Unit>>()

    private class HeldScript(private val release: CountDownLatch) : EntryPoint(ExitManager()) {
        @Volatile var thread: Thread? = null

        @Volatile var stopped = false

        override fun script(): Nothing {
            thread = Thread.currentThread()
            release.await(10, TimeUnit.SECONDS)
            stopped = exitManager.isExitRequested
            throw ScriptAbortException()
        }
    }

    private object NoScreenshots : ScreenshotService {
        override fun takeScreenshot(): Pattern = error("Not used in test")

        override fun startRecording(): AutoCloseable? = null

        override fun close() = Unit
    }

    @Before fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Shadows.shadowOf(app).grantPermissions("${app.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        ScriptRunnerService.mediaProjectionToken = null
        InstallGuard.resetForTest()
    }

    @After fun tearDown() {
        releases.forEach { it.countDown() }
        gates.forEach { it.complete(Unit) }
        services.forEach { runCatching { it.destroy() } }
        ScriptRunnerService.mediaProjectionToken = null
        awaitNotBusy()
        InstallGuard.resetForTest()
    }

    private fun startService(): ServiceController<ScriptRunnerService> =
        Robolectric.buildService(ScriptRunnerService::class.java).create().also { services += it }

    private fun destroy(service: ServiceController<ScriptRunnerService>) {
        services -= service
        service.destroy()
    }

    private fun ServiceController<ScriptRunnerService>.manager() = get().controller.scriptManager

    private fun heldScript(): HeldScript = HeldScript(CountDownLatch(1).also { releases += it })

    private fun runHeldScript(service: ServiceController<ScriptRunnerService>): HeldScript {
        val script = heldScript()
        runBlocking { service.manager().runForTest(NoScreenshots, { script }) }
        return script
    }

    private fun HeldScript.end() {
        releases.forEach { it.countDown() }
        repeat(500) {
            thread?.let {
                it.join(5_000)
                return
            }
            Thread.sleep(10)
        }
        fail("The script thread never started")
    }

    private fun awaitNotBusy() {
        repeat(500) {
            if (!InstallGuard.scriptBusy.value) return
            Thread.sleep(10)
        }
        fail("The script busy flag stayed set")
    }

    @Test fun aScriptThatEndsAfterTheServiceIsDestroyedLeavesNoBusyFlag() {
        val service = startService()
        val script = runHeldScript(service)
        assertTrue(InstallGuard.scriptBusy.value)
        destroy(service)
        assertTrue(InstallGuard.scriptBusy.value)
        script.end()
        assertFalse(InstallGuard.scriptBusy.value)
    }

    @Test fun aNewServiceKeepsTheBusyFlagWhileTheOldScriptThreadStillRuns() {
        val old = startService()
        val script = runHeldScript(old)
        destroy(old)
        startService()
        assertTrue(InstallGuard.scriptBusy.value)
        script.end()
        assertFalse(InstallGuard.scriptBusy.value)
    }

    @Test fun anOldScriptEndingDoesNotClearTheBusyFlagOfAStartInANewService() {
        val old = startService()
        val script = runHeldScript(old)
        destroy(old)
        val next = startService()
        val gate = CompletableDeferred<Unit>().also { gates += it }
        next.manager().startForTest(next.get()) { gate.await() }
        assertTrue(next.manager().starting)
        script.end()
        assertTrue(next.manager().starting)
        assertTrue(InstallGuard.scriptBusy.value)
        assertFalse(InstallGuard.beginInstall { true })
        gate.complete(Unit)
        awaitNotBusy()
        assertFalse(next.manager().starting)
    }

    @Test fun aStartOnAnEndedServiceIsRefusedAndLeavesNothingStarting() {
        val service = startService()
        val controller = service.get().controller
        destroy(service)
        controller.scriptManager.startScript(service.get(), NoScreenshots, controller.scriptComponentBuilder)
        assertFalse(controller.scriptManager.starting)
        assertFalse(InstallGuard.scriptBusy.value)
    }

    @Test fun aServiceEndingJustBeforeTheScriptThreadStartsLaunchesNoThread() {
        val service = startService()
        val manager = service.manager()
        val script = heldScript()
        runBlocking {
            manager.runForTest(NoScreenshots, {
                destroy(service)
                script
            })
        }
        Thread.sleep(200)
        assertNull(script.thread)
        assertTrue(manager.scriptState is ScriptState.Stopped)
        assertFalse(InstallGuard.scriptBusy.value)
    }

    @Test fun aScriptClaimedJustBeforeTheServiceEndsIsStoppedAndKeepsBusyUntilItExits() {
        val service = startService()
        val script = heldScript()
        runBlocking {
            service.manager().runForTest(NoScreenshots, { script }) {
                destroy(service)
                it.run()
            }
        }
        assertTrue(InstallGuard.scriptBusy.value)
        script.end()
        assertTrue(script.stopped)
        assertFalse(InstallGuard.scriptBusy.value)
    }

    @OptIn(InternalCoroutinesApi::class)
    @Test
    fun aClaimLandingWhileTheServiceIsBeingDestroyedLaunchesNoThread() {
        val service = startService()
        val controller = service.get().controller
        val script = heldScript()
        controller.scope.coroutineContext.job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) {
            runBlocking { controller.scriptManager.runForTest(NoScreenshots, { script }) }
        }
        destroy(service)
        Thread.sleep(200)
        assertNull(script.thread)
        assertTrue(controller.scriptManager.scriptState is ScriptState.Stopped)
        assertFalse(InstallGuard.scriptBusy.value)
    }

    @Test fun aScriptThreadThatCannotStartRollsBackTheBusyFlagAndTheState() {
        val service = startService()
        val manager = service.manager()
        assertThrows(OutOfMemoryError::class.java) {
            runBlocking {
                manager.runForTest(NoScreenshots, { heldScript() }) {
                    throw OutOfMemoryError("unable to create native thread")
                }
            }
        }
        assertTrue(manager.scriptState is ScriptState.Stopped)
        assertFalse(InstallGuard.scriptBusy.value)
        val script = runHeldScript(service)
        assertTrue(InstallGuard.scriptBusy.value)
        script.end()
    }
}
