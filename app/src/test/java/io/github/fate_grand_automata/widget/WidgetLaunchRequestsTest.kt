package io.github.fate_grand_automata.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.util.SizeF
import android.view.LayoutInflater
import android.widget.FrameLayout
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class WidgetLaunchRequestsTest {
    private val compose = createComposeRule()

    @get:Rule val rules = io.github.fate_grand_automata.ui.screenshotRules(compose)
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    @Config(sdk = [32], qualifiers = "280dpi")
    fun accountWidgetColdTapUsesLauncherDimensionsAndRespectsHiddenServiceButton() {
        val manager = AppWidgetManager.getInstance(context)
        val tap = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            .apply { sourceBounds = Rect(854, 498, 1796, 636) }
        val requests = WidgetLaunchRequests(context)
        requests.consume(Intent(tap))
        assertEquals(true, requests.takeHome())
        shadowOf(manager).addBoundWidget(
            4,
            AppWidgetProviderInfo().apply {
                provider = ComponentName(context, ApWidgetReceiver::class.java)
                minResizeWidth = 315
            },
        )
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 74)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 510)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 188)
        }
        manager.updateAppWidgetOptions(4, options)
        requests.consume(Intent(tap))
        assertEquals(true, requests.takeStart())
        options.putParcelableArrayList(
            AppWidgetManager.OPTION_APPWIDGET_SIZES,
            arrayListOf(SizeF(250.57628f, 188.74576f), SizeF(510.91525f, 74.84746f), SizeF(484.88135f, 74.84746f)),
        )
        manager.updateAppWidgetOptions(4, options)
        requests.consume(Intent(tap))
        assertFalse(requests.takeHome())
        assertEquals(true, requests.takeStart())
        assertFalse(requests.takeStart())
        for (other in listOf(
            Intent(tap).apply { sourceBounds = Rect(1082, 315, 1325, 483) },
            Intent(tap).apply { sourceBounds = Rect(0, 0, 157, 23) },
            Intent(tap).apply { sourceBounds = Rect(854, 498, 1796, 680) },
            Intent(tap).setPackage(context.packageName),
            Intent(tap).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY),
            Intent(tap).apply { sourceBounds = null },
        )) {
            requests.consume(other)
            assertEquals(true, requests.takeHome())
            assertFalse(requests.takeStart())
        }
        context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)
            .edit().putBoolean("widget_show_service_button", false).commit()
        requests.consume(tap)
        assertEquals(true, requests.takeHome())
        assertFalse(requests.takeStart())
    }

    @Test
    @Config(sdk = [32], qualifiers = "280dpi")
    fun compactWidgetColdTapUsesLauncherDensityWithoutMatchingIcons() {
        val manager = AppWidgetManager.getInstance(context)
        shadowOf(manager).addBoundWidget(
            5,
            AppWidgetProviderInfo().apply { provider = ComponentName(context, ServiceWidgetReceiver::class.java) },
        )
        val sizes = arrayListOf(
            SizeF(50.440678f, 188.74576f),
            SizeF(115.52542f, 74.84746f),
            SizeF(109.01695f, 74.84746f),
        )
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 115)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 74)
        }
        val tap = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            .apply { sourceBounds = Rect(0, 0, 213, 138) }
        val requests = WidgetLaunchRequests(context)
        for (withSizes in listOf(false, true)) {
            if (withSizes) options.putParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, sizes)
            manager.updateAppWidgetOptions(5, options)
            requests.consume(Intent(tap))
            assertFalse(requests.takeHome())
            assertEquals(true, requests.takeStart())
            assertFalse(requests.takeStart())
            for (bounds in listOf(Rect(0, 0, 243, 168), Rect(0, 0, 105, 68), Rect(0, 0, 213, 150))) {
                requests.consume(Intent(tap).apply { sourceBounds = bounds })
                assertEquals(true, requests.takeHome())
                assertFalse(requests.takeStart())
            }
        }
    }

    @Test fun firstTapUsesHostWidgetSizeAndWaitsForConnectionOnce() {
        val manager = AppWidgetManager.getInstance(context)
        shadowOf(manager).addBoundWidget(
            1,
            AppWidgetProviderInfo().apply { provider = ComponentName(context, ServiceWidgetReceiver::class.java) },
        )
        val density = context.resources.displayMetrics.density
        manager.updateAppWidgetOptions(1, Bundle().apply {
            putParcelableArrayList(
                AppWidgetManager.OPTION_APPWIDGET_SIZES,
                arrayListOf(SizeF(213f / density, 138f / density), SizeF(90f, 120f)),
            )
        })
        val tap = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            .apply { sourceBounds = Rect(1340, 330, 1553, 468) }
        val requests = WidgetLaunchRequests(context)
        requests.consume(Intent(tap).apply { sourceBounds = Rect(1082, 315, 1325, 483) })
        assertEquals(true, requests.takeHome())
        requests.consume(tap)
        assertFalse(requests.takeHome())
        var ready by androidx.compose.runtime.mutableStateOf(false)
        var starts = 0
        compose.setContent {
            WidgetStartEffect(requests, serviceStarted = { false }, ready = ready) { starts++ }
        }
        compose.runOnIdle {
            assertEquals(0, starts)
            assertEquals(true, requests.startPending)
            ready = true
        }
        compose.runOnIdle {
            assertEquals(1, starts)
            assertFalse(requests.startPending)
        }
    }

    @Test fun startupTileSendsARealServiceStartEvenBeforeGlanceRenders() {
        val views = startupServiceWidget(context)
        val view = views.apply(context, FrameLayout(context))
        assertEquals(true, view.performClick())
        val intent = shadowOf(context.applicationContext as android.app.Application).nextStartedActivity
        assertEquals(WidgetIntents.startService(context).action, intent.action)
        val requests = WidgetLaunchRequests(context)
        requests.consume(intent)
        assertEquals(true, requests.takeStart())
        assertFalse(requests.takeStart())
    }

    @Test fun loadingServiceWidgetStartsOnceButIconAndHistoryOnlyOpenHome() {
        val requests = WidgetLaunchRequests(context)
        val layout = context.resources.getXml(R.xml.service_widget_info).use { xml ->
            while (xml.eventType != android.content.res.XmlResourceParser.START_TAG) xml.next()
            xml.getAttributeResourceValue("http://schemas.android.com/apk/res/android", "initialLayout", 0)
        }
        val params = LayoutInflater.from(context).inflate(layout, FrameLayout(context), false).layoutParams
        val tap = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            .apply { sourceBounds = Rect(20, 50, 20 + params.width, 50 + params.height) }
        requests.consume(Intent(tap))
        assertEquals(true, requests.takeHome())
        shadowOf(AppWidgetManager.getInstance(context)).addBoundWidget(
            1,
            AppWidgetProviderInfo().apply { provider = ComponentName(context, ServiceWidgetReceiver::class.java) },
        )
        requests.consume(Intent(tap), restored = true)
        assertFalse(requests.takeStart())
        requests.consume(Intent(tap))
        assertFalse(requests.takeHome())
        assertEquals(true, requests.takeStart())
        assertFalse(requests.takeStart())
        for (intent in listOf(
            Intent(tap).setPackage(context.packageName),
            Intent(tap).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY),
            Intent(tap).apply { sourceBounds = Rect(1082, 315, 1325, 483) },
            Intent(tap).apply { sourceBounds = null },
        )) {
            requests.consume(intent)
            assertEquals(true, requests.takeHome())
            assertFalse(requests.takeStart())
        }
    }

    @Test fun widgetActionSurvivesMissingExtrasButIsNotReplayedFromHistory() {
        val requests = WidgetLaunchRequests(context)
        val tap = WidgetIntents.startService(context).apply { removeExtra(WidgetIntents.EXTRA_WIDGET_START) }
        requests.consume(Intent(tap).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))
        assertFalse(requests.takeStart())
        requests.consume(tap)
        assertEquals(true, requests.takeStart())
        requests.consume(tap)
        assertFalse(requests.takeStart())
    }

    @Test fun startExtraIsReadOnceAndRemovedFromTheIntent() {
        val requests = WidgetLaunchRequests()
        val intent = WidgetIntents.startService(context)
        requests.consume(intent)
        assertFalse(intent.hasExtra(WidgetIntents.EXTRA_WIDGET_START))
        assertEquals(true, requests.takeStart())
        assertFalse(requests.takeStart())
        requests.consume(intent)
        assertFalse(requests.takeStart())
    }

    @Test fun aRestoredActivityDoesNotReplayTheOriginalIntent() {
        val requests = WidgetLaunchRequests()
        val start = WidgetIntents.startService(context)
        requests.consume(start, restored = true)
        assertFalse(requests.takeStart())
        assertFalse(start.hasExtra(WidgetIntents.EXTRA_WIDGET_START))
        requests.consume(WidgetIntents.openAccount(context, "7001"), restored = true)
        assertNull(requests.takeAccount())
    }

    @Test fun accountExtraIsReadOnce() {
        val requests = WidgetLaunchRequests()
        requests.consume(WidgetIntents.openAccount(context, "7001"))
        assertEquals("7001", requests.takeAccount())
        assertNull(requests.takeAccount())
    }

    @Test fun plainLaunchRequestsNothing() {
        val requests = WidgetLaunchRequests()
        requests.consume(Intent(Intent.ACTION_MAIN))
        requests.consume(null)
        assertFalse(requests.takeStart())
        assertNull(requests.takeAccount())
    }

    @Test fun widgetPendingIntentsAreDistinctForTheSystem() {
        val start = WidgetIntents.startService(context)
        val account = WidgetIntents.openAccount(context, "1")
        val other = WidgetIntents.openAccount(context, "2")
        assertFalse(start.filterEquals(account))
        assertFalse(account.filterEquals(other))
        assertFalse(start.filterEquals(WidgetIntents.openApp(context)))
    }

    @Test fun startEffectTogglesOnceAndNotAgainAfterRecomposition() {
        val requests = WidgetLaunchRequests()
        var toggles = 0
        var tick by mutableIntStateOf(0)
        requests.requestStart()
        compose.setContent {
            tick
            WidgetStartEffect(requests, serviceStarted = { false }) { toggles++ }
        }
        compose.waitForIdle()
        assertEquals(1, toggles)
        tick++
        compose.waitForIdle()
        assertEquals(1, toggles)
    }

    @Test fun aScreenRecreatedWithTheSameRequestsDoesNotToggleAgain() {
        val requests = WidgetLaunchRequests()
        var toggles = 0
        var generation by mutableIntStateOf(0)
        requests.requestStart()
        compose.setContent {
            androidx.compose.runtime.key(generation) {
                WidgetStartEffect(requests, serviceStarted = { false }) { toggles++ }
            }
        }
        compose.waitForIdle()
        assertEquals(1, toggles)
        generation++
        compose.waitForIdle()
        assertEquals(1, toggles)
    }

    @Test fun widgetTapWaitsForReconnectAndStartsOnlyOnce() {
        val requests = WidgetLaunchRequests()
        var ready by androidx.compose.runtime.mutableStateOf(false)
        var starts = 0
        requests.requestStart()
        compose.setContent {
            WidgetStartEffect(requests, serviceStarted = { false }, ready = ready) { starts++ }
        }
        compose.runOnIdle {
            assertEquals(0, starts)
            assertEquals(true, requests.startPending)
            requests.requestStart()
            ready = true
        }
        compose.runOnIdle {
            assertEquals(1, starts)
            assertFalse(requests.startPending)
            ready = false
        }
        compose.runOnIdle { ready = true }
        compose.runOnIdle { assertEquals(1, starts) }
    }

    @Test fun widgetWaitSurvivesLeavingHomeAndReturningAfterConnection() {
        val requests = WidgetLaunchRequests()
        var home by androidx.compose.runtime.mutableStateOf(true)
        var connected by androidx.compose.runtime.mutableStateOf(false)
        var starts = 0
        requests.consume(WidgetIntents.startService(context))
        compose.setContent {
            if (home) WidgetStartEffect(requests, serviceStarted = { false }, ready = connected) { starts++ }
        }
        compose.runOnIdle { home = false }
        compose.runOnIdle { connected = true }
        compose.runOnIdle {
            assertEquals(0, starts)
            assertEquals(true, requests.startPending)
            home = true
        }
        compose.runOnIdle {
            assertEquals(1, starts)
            assertFalse(requests.startPending)
        }
    }

    @Test fun aRunningServiceIsNeverToggledByAWidgetStart() {
        val requests = WidgetLaunchRequests()
        var toggles = 0
        requests.requestStart()
        compose.setContent { WidgetStartEffect(requests, serviceStarted = { true }) { toggles++ } }
        compose.waitForIdle()
        assertEquals(0, toggles)
        assertFalse(requests.startPending)
    }

    @Test fun logStartReturnsToMainFromAnExistingScreenThenRunsOnce() {
        val requests = WidgetLaunchRequests()
        var main by androidx.compose.runtime.mutableStateOf(false)
        var starts = 0
        requests.requestCaptureStart()
        compose.setContent {
            WidgetCaptureNavigationEffect(requests, onboardingRequired = false) { main = true }
            if (main) WidgetCaptureStartEffect(requests, running = false) { starts++ }
        }
        compose.waitForIdle()
        assertEquals(true, main)
        assertEquals(1, starts)
        assertFalse(requests.captureStartPending)
    }

    @Test fun logStartBeforeOnboardingIsDiscardedAndNeverRunsLater() {
        val requests = WidgetLaunchRequests()
        var onboarding by androidx.compose.runtime.mutableStateOf(true)
        var navigations = 0
        requests.requestCaptureStart()
        compose.setContent { WidgetCaptureNavigationEffect(requests, onboarding) { navigations++ } }
        compose.waitForIdle()
        assertFalse(requests.captureStartPending)
        onboarding = false
        compose.waitForIdle()
        assertEquals(0, navigations)
    }

    @Test fun aRunningCaptureIsNeverStoppedByAnActivityStartExtra() {
        val requests = WidgetLaunchRequests()
        var toggles = 0
        requests.requestCaptureStart()
        compose.setContent { WidgetCaptureStartEffect(requests, running = true) { toggles++ } }
        compose.waitForIdle()
        assertEquals(0, toggles)
        assertFalse(requests.captureStartPending)
    }
}
