package io.github.fate_grand_automata.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.runner.ScriptRunnerService
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

enum class ServiceWidgetAction { Start, Stop }

data class ServiceWidgetModel(
    val labelRes: Int,
    val descriptionRes: Int,
    val iconRes: Int,
    val action: ServiceWidgetAction,
)

fun serviceWidgetModel(started: Boolean) = if (started) {
    ServiceWidgetModel(
        R.string.widget_service_on,
        R.string.widget_service_stop,
        R.drawable.ic_stop,
        ServiceWidgetAction.Stop,
    )
} else {
    ServiceWidgetModel(
        R.string.widget_service_off,
        R.string.widget_service_start,
        R.drawable.ic_play,
        ServiceWidgetAction.Start,
    )
}

object ServiceWidget {
    fun requestUpdate(context: Context) {
        WidgetRefresh.requestUpdate(context)
    }
}

object ServiceWidgetRenderer {
    internal const val DEFAULT_WIDTH_DP = 72
    private val renderLock = Mutex()

    suspend fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, ServiceWidgetReceiver::class.java))
        update(context, manager, ids)
    }

    suspend fun update(context: Context, manager: AppWidgetManager, ids: IntArray) = renderLock.withLock {
        if (ids.isEmpty()) return@withLock
        val settings = loadWidgetSettings(context)
        val started = ScriptRunnerService.serviceStarted.value
        val collecting = CaptureTracker.running.value
        val logAvailable = widgetLogButtonAvailable(context, settings)
        val landscape = ApWidgetRenderer.isLandscape(context)
        for (id in ids) {
            runCatching {
                val widthDp = chooseWidgetWidthDp(
                    manager.getAppWidgetOptions(id),
                    landscape,
                    defaultWidthDp = DEFAULT_WIDTH_DP,
                )
                manager.updateAppWidget(
                    id,
                    buildServiceWidgetViews(
                        context = context,
                        started = started,
                        settings = settings,
                        widthDp = widthDp,
                        collecting = collecting,
                        logAvailable = logAvailable,
                    ),
                )
            }.onFailure { Timber.w(it, "Service widget %d update failed", id) }
        }
    }
}

fun buildServiceWidgetViews(
    context: Context,
    started: Boolean,
    settings: WidgetSettings = WidgetSettings(),
    widthDp: Int = ServiceWidgetRenderer.DEFAULT_WIDTH_DP,
    collecting: Boolean = false,
    logAvailable: Boolean = false,
): RemoteViews {
    val views = RemoteViews(context.packageName, R.layout.widget_service_root)
    val systemNight = isSystemNight(context)
    val palette = widgetPalette(settings.theme, systemNight)
    val showLog = widgetLogTileVisible(logAvailable, widthDp, SERVICE_LOG_TILE_MIN_WIDTH_DP)

    views.setViewVisibility(R.id.service_log_tile, if (showLog) View.VISIBLE else View.GONE)
    if (showLog) {
        views.setInt(
            R.id.service_log_tile,
            "setBackgroundResource",
            if (collecting) R.drawable.widget_log_tile_on else widgetTileCardRes(settings, systemNight),
        )
        views.setInt(
            R.id.service_log_circle,
            "setBackgroundResource",
            if (collecting) R.drawable.widget_log_circle_on else palette.toggleCircle,
        )
        views.setThemedFilter(context, R.id.service_log_icon, palette) {
            if (collecting) R.color.widget_log_on_foreground else it.accent
        }
        views.setTextViewText(
            R.id.service_log_label,
            context.getString(if (collecting) R.string.widget_service_on else R.string.widget_service_off),
        )
        views.setThemedText(context, R.id.service_log_label, palette) {
            if (collecting) R.color.widget_log_on_foreground else it.secondary
        }
        views.setContentDescription(
            R.id.service_log_tile,
            context.getString(if (collecting) R.string.capture_main_stop else R.string.capture_main_start),
        )
        views.setOnClickPendingIntent(R.id.service_log_tile, capturePendingIntent(context))
    }

    val model = serviceWidgetModel(started)
    views.setInt(R.id.service_tile, "setBackgroundResource", widgetTileCardRes(settings, systemNight))
    views.setInt(
        R.id.service_tile_circle,
        "setBackgroundResource",
        if (started) palette.toggleCircleOn else palette.toggleCircle,
    )
    views.setImageViewResource(R.id.service_tile_icon, model.iconRes)
    views.setThemedFilter(context, R.id.service_tile_icon, palette) { if (started) it.on else it.accent }
    views.setTextViewText(R.id.service_tile_label, context.getString(model.labelRes))
    views.setThemedText(context, R.id.service_tile_label, palette) { if (started) it.on else it.secondary }
    views.setContentDescription(R.id.service_tile, context.getString(model.descriptionRes))
    views.setOnClickPendingIntent(R.id.service_tile, tilePendingIntent(context, model.action))
    return views
}

internal fun stopServiceIfStarted(context: Context) {
    if (ScriptRunnerService.serviceStarted.value) ScriptRunnerService.stopService(context)
}

class StopServiceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        stopServiceIfStarted(context.applicationContext)
    }
}

class ServiceWidgetReceiver : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        render(context, appWidgetManager, appWidgetIds)
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        render(context, appWidgetManager, intArrayOf(appWidgetId))
    }

    private fun render(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        val app = context.applicationContext
        WidgetRefresh.scope.launch {
            try {
                ServiceWidgetRenderer.update(app, manager, ids)
            } finally {
                pending?.finish()
            }
        }
    }
}
