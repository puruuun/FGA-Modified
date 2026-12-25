package io.github.fate_grand_automata.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.capture.CaptureTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class WidgetRefreshTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val originalService = WidgetRefresh.updateService
    private val originalAp = WidgetRefresh.updateAp
    private val originalScheduleAp = WidgetRefresh.scheduleAp
    private val originalLauncher = ApWidgetRefresh.launcher
    private val originalScope = WidgetRefresh.scope
    private val originalApScope = ApWidgetRefresh.scope

    @Before fun inlineScopes() {
        WidgetSettingsObserver.stop()
        runBlocking {
            originalScope.coroutineContext[Job]?.children?.toList()?.forEach { it.cancelAndJoin() }
            originalApScope.coroutineContext[Job]?.children?.toList()?.forEach { it.cancelAndJoin() }
        }
        CaptureTracker.setRunning(false)
        WidgetRefresh.scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        ApWidgetRefresh.scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After fun restore() {
        runBlocking {
            WidgetRefresh.scope.coroutineContext[Job]?.children?.toList()?.forEach { it.cancelAndJoin() }
            ApWidgetRefresh.scope.coroutineContext[Job]?.children?.toList()?.forEach { it.cancelAndJoin() }
        }
        WidgetRefresh.updateService = originalService
        WidgetRefresh.updateAp = originalAp
        WidgetRefresh.scheduleAp = originalScheduleAp
        ApWidgetRefresh.launcher = originalLauncher
        WidgetRefresh.scope = originalScope
        ApWidgetRefresh.scope = originalApScope
        CaptureTracker.setRunning(false)
    }

    private fun place(id: Int, receiver: Class<*>) {
        shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(
            id,
            AppWidgetProviderInfo().apply {
                provider = ComponentName(context, receiver)
            },
        )
    }

    private fun broadcast(action: String) {
        place(1, ServiceWidgetReceiver::class.java)
        place(2, ApWidgetReceiver::class.java)
        val updated = java.util.Collections.synchronizedList(mutableListOf<String>())
        val done = CountDownLatch(2)
        WidgetRefresh.updateService = {
            updated += "service"
            done.countDown()
        }
        WidgetRefresh.updateAp = {
            updated += "ap"
            done.countDown()
        }
        val receiver = WidgetRestoreReceiver()
        receiver.onReceive(context, Intent(action))
        assertEquals(0L, done.count)
        assertEquals(setOf("service", "ap"), synchronized(updated) { updated.toSet() })
    }

    @Test fun bootRestoresBothPlacedWidgets() = broadcast(Intent.ACTION_BOOT_COMPLETED)

    @Test fun packageReplacementRestoresBothPlacedWidgets() = broadcast(Intent.ACTION_MY_PACKAGE_REPLACED)

    @Test fun everyUpdateOfThePlacedWidgetsBumpsTheSettingsRevision() = runBlocking {
        val before = WidgetRefresh.revision.value
        WidgetRefresh.updatePlaced(context)
        assertTrue(WidgetRefresh.revision.value > before)
    }

    @Test fun noPlacedWidgetsDoesNoRendering() = runBlocking {
        var calls = 0
        WidgetRefresh.updateService = { calls++ }
        WidgetRefresh.updateAp = { calls++ }
        WidgetRefresh.updatePlaced(context)
        assertEquals(0, calls)
    }

    @Test fun onlyThePlacedKindIsRendered() = runBlocking {
        place(2, ApWidgetReceiver::class.java)
        var service = 0
        var ap = 0
        WidgetRefresh.updateService = { service++ }
        WidgetRefresh.updateAp = { ap++ }
        WidgetRefresh.updatePlaced(context)
        assertEquals(0, service)
        assertEquals(1, ap)
    }

    @Test fun failureInOneWidgetStillRefreshesTheOther() = runBlocking {
        place(1, ServiceWidgetReceiver::class.java)
        place(2, ApWidgetReceiver::class.java)
        var refreshed = false
        WidgetRefresh.updateService = { error("render failure") }
        WidgetRefresh.updateAp = { refreshed = true }
        WidgetRefresh.updatePlaced(context)
        assertTrue(refreshed)
    }

    @Test fun unrelatedBroadcastDoesNotGoAsync() {
        val receiver = WidgetRestoreReceiver()
        receiver.onReceive(context, Intent(Intent.ACTION_TIME_CHANGED))
        assertFalse(shadowOf(receiver).wentAsync())
    }

    @Test fun everyCaptureRunningTransitionRefreshesBothPlacedWidgets() {
        place(1, ServiceWidgetReceiver::class.java)
        place(2, ApWidgetReceiver::class.java)
        val done = CountDownLatch(4)
        val service = java.util.concurrent.atomic.AtomicInteger()
        val ap = java.util.concurrent.atomic.AtomicInteger()
        WidgetRefresh.updateService = {
            service.incrementAndGet()
            done.countDown()
        }
        WidgetRefresh.updateAp = {
            ap.incrementAndGet()
            done.countDown()
        }
        io.github.fate_grand_automata.capture.CaptureTracker.initSummaries(context)
        io.github.fate_grand_automata.capture.CaptureTracker.setRunning(true)
        io.github.fate_grand_automata.capture.CaptureTracker.setRunning(false)
        assertEquals(0L, done.count)
        assertEquals(2, service.get())
        assertEquals(2, ap.get())
    }

    @Test fun saveHookRefreshesAnyAccountWhenAnApWidgetIsPlaced() {
        place(2, ApWidgetReceiver::class.java)
        val done = CountDownLatch(3)
        ApWidgetRefresh.launcher = { done.countDown() }
        ApWidgetRefresh.onAccountSaved(context, "7001")
        ApWidgetRefresh.onAccountSaved(context, "7002")
        ApWidgetRefresh.onAccountSaved(context, null)
        assertEquals(0L, done.count)
    }

    @Test fun updatePlacedSchedulesApRefreshOnlyWhenAnApWidgetIsPlaced() = runBlocking {
        var scheduled = 0
        WidgetRefresh.scheduleAp = { scheduled++ }
        WidgetRefresh.updateAp = {}
        WidgetRefresh.updateService = {}

        WidgetRefresh.updatePlaced(context)
        assertEquals(0, scheduled)

        place(2, ApWidgetReceiver::class.java)
        WidgetRefresh.updatePlaced(context)
        assertEquals(1, scheduled)
    }
}
