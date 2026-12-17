package io.github.fate_grand_automata.runner

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.update.InstallGuard
import io.github.lib_automata.EntryPoint
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Pattern
import io.github.lib_automata.ScreenshotService
import io.github.lib_automata.ScriptAbortException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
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

    private class HeldScript(private val release: CountDownLatch) : EntryPoint(ExitManager()) {
        override fun script(): Nothing {
            release.await(10, TimeUnit.SECONDS)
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

    private fun runHeldScript(service: ServiceController<ScriptRunnerService>): CountDownLatch {
        val release = CountDownLatch(1).also { releases += it }
        runBlocking { service.get().controller.scriptManager.runForTest(NoScreenshots, HeldScript(release)) }
        return release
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
        val release = runHeldScript(service)
        assertTrue(InstallGuard.scriptBusy.value)
        destroy(service)
        assertTrue(InstallGuard.scriptBusy.value)
        release.countDown()
        awaitNotBusy()
    }

    @Test fun aNewServiceClearsABusyFlagLeftFromBefore() {
        InstallGuard.setScriptBusy { true }
        startService()
        assertFalse(InstallGuard.scriptBusy.value)
    }

    @Test fun aNewServiceKeepsTheBusyFlagWhileTheOldScriptThreadStillRuns() {
        val old = startService()
        val release = runHeldScript(old)
        destroy(old)
        startService()
        assertTrue(InstallGuard.scriptBusy.value)
        release.countDown()
        awaitNotBusy()
    }

    @Test fun aStartCutOffByTheServiceEndingLeavesNoBusyFlag() {
        val service = startService()
        val controller = service.get().controller
        destroy(service)
        controller.scriptManager.startScript(service.get(), NoScreenshots, controller.scriptComponentBuilder)
        awaitNotBusy()
    }
}
