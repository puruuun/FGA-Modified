package io.github.fate_grand_automata.widget

import android.app.Application
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.WidgetTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "en-xhdpi")
class ServiceWidgetLayoutTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val originalScope = WidgetRefresh.scope

    @Before fun inlineScope() {
        WidgetRefresh.scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    }

    @After fun restoreScope() {
        WidgetRefresh.scope = originalScope
    }

    @Test fun plainRemoteViewsFitBothTilesSideBySideOnlyAtTwoCells() {
        for (width in listOf(72, 119, 120, 140, 150, 160)) {
            for (theme in WidgetTheme.entries) {
                val views = buildServiceWidgetViews(
                    context = context,
                    started = false,
                    settings = WidgetSettings(theme, showLogButton = true),
                    widthDp = width,
                    collecting = true,
                    logAvailable = true,
                )
                val host = AppWidgetHostView(context)
                val root = views.apply(context, host)
                host.addView(root)
                shadowOf(android.os.Looper.getMainLooper()).idle()
                val density = context.resources.displayMetrics.density
                val w = (width * density).toInt()
                val h = (72 * density).toInt()
                root.measure(
                    View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
                )
                root.layout(0, 0, w, h)
                fun labels(view: View): List<TextView> = when (view) {
                    is TextView -> if (view.visibility == View.VISIBLE) listOf(view) else emptyList()

                    is ViewGroup -> if (view.visibility == View.VISIBLE) {
                        (0 until view.childCount).flatMap { labels(view.getChildAt(it)) }
                    } else {
                        emptyList()
                    }

                    else -> emptyList()
                }
                val texts = labels(root).filter { it.text.toString() in listOf("ON", "OFF") }
                assertEquals(
                    if (width >= SERVICE_LOG_TILE_MIN_WIDTH_DP) listOf("ON", "OFF") else listOf("OFF"),
                    texts.map { it.text.toString() },
                    "$width $theme",
                )
                val bounds = texts.map { text ->
                    Rect(0, 0, text.width, text.height).also {
                        (root as ViewGroup).offsetDescendantRectToMyCoords(text, it)
                    }
                }
                bounds.forEach { assertTrue(it.width() > 0 && it.left >= 0 && it.right <= w, "$width $theme $it") }
                if (bounds.size == 2) assertTrue(bounds[0].right < bounds[1].left, "$width $theme $bounds")
            }
        }
    }

    @Test fun receiverDefaultsToSingleTileWhenOptionsBundleIsEmpty() {
        val manager = AppWidgetManager.getInstance(context)
        val app = context as Application
        val shadowManager = shadowOf(manager)
        context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("capture_tracker_enabled", true)
            .putBoolean("widget_show_log_button", true)
            .commit()
        val id = shadowManager.createWidget(ServiceWidgetReceiver::class.java, R.layout.widget_service_root)
        val receiver = ServiceWidgetReceiver()
        receiver.onUpdate(context, manager, intArrayOf(id))
        val views = shadowManager.getViewFor(id)
        assertEquals(View.GONE, views.findViewById<View>(R.id.service_log_tile).visibility)
        assertEquals(View.VISIBLE, views.findViewById<View>(R.id.service_tile).visibility)
        views.findViewById<View>(R.id.service_tile).performClick()
        val started = shadowOf(app).nextStartedActivity
        assertEquals(WidgetIntents.startService(context).action, started.action)
    }

    @Test fun aSlowRenderCannotPutBackTheLogTileAfterItIsDisabled() = runBlocking {
        val manager = AppWidgetManager.getInstance(context)
        val host = shadowOf(manager)
        val id = host.createWidget(ServiceWidgetReceiver::class.java, R.layout.widget_service_root)
        manager.updateAppWidgetOptions(
            id,
            Bundle().apply {
                putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 150)
                putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 150)
            },
        )
        val prefs = context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)
        prefs.edit().putBoolean("capture_tracker_enabled", true).putBoolean("widget_show_log_button", true).commit()
        val ids = intArrayOf(id)
        fun logTile() = host.getViewFor(id).findViewById<View>(R.id.service_log_tile)
        ServiceWidgetRenderer.update(context, manager, ids)
        assertEquals(View.VISIBLE, logTile().visibility)
        val reading = CountDownLatch(1)
        val resume = CountDownLatch(1)
        val slowContext = object : ContextWrapper(context) {
            override fun getResources(): Resources {
                reading.countDown()
                check(resume.await(10, TimeUnit.SECONDS))
                return super.getResources()
            }
        }
        val older = async(Dispatchers.IO) { ServiceWidgetRenderer.update(slowContext, manager, ids) }
        val newer = try {
            assertTrue(reading.await(10, TimeUnit.SECONDS))
            prefs.edit().putBoolean("widget_show_log_button", false).commit()
            async(start = CoroutineStart.UNDISPATCHED) { ServiceWidgetRenderer.update(context, manager, ids) }
        } finally {
            resume.countDown()
        }
        older.await()
        newer.await()
        assertEquals(View.GONE, logTile().visibility)
    }

    @Test fun stopAndLogTilesDispatchDirectBroadcasts() {
        val app = context as Application
        val views = buildServiceWidgetViews(
            context = context,
            started = true,
            settings = WidgetSettings(showLogButton = true),
            widthDp = 150,
            collecting = false,
            logAvailable = true,
        )
        val root = views.apply(context, AppWidgetHostView(context))
        root.findViewById<View>(R.id.service_tile).performClick()
        val stop = shadowOf(app).broadcastIntents.last()
        assertEquals(StopServiceReceiver::class.java.name, stop.component!!.className)

        root.findViewById<View>(R.id.service_log_tile).performClick()
        val log = shadowOf(app).broadcastIntents.last()
        assertEquals(ToggleCaptureReceiver::class.java.name, log.component!!.className)
    }
}
