package io.github.fate_grand_automata.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.RemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.accessibility.awaitTapperRestore
import io.github.fate_grand_automata.accessibility.hasReconnectPermission
import io.github.fate_grand_automata.accessibility.requestTapperReconnect
import io.github.fate_grand_automata.runner.ScriptRunnerService
import io.github.fate_grand_automata.util.AutomataApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

internal fun startupServiceWidget(context: Context) =
    RemoteViews(context.packageName, R.layout.widget_picker_service).apply {
        setOnClickPendingIntent(R.id.service_start_tile, tilePendingIntent(context, ServiceWidgetAction.Start))
    }

/** Restores only placed widgets, off the application/receiver main thread. */
object WidgetRefresh {
    /** Production always runs on Dispatchers.IO; tests swap in an inline scope so no wall-clock waiting is needed. */
    internal var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val updates = MutableStateFlow(0L)

    /** Bumped on every update of the placed widgets, so live Glance sessions re-read the widget settings. */
    internal val revision = updates.asStateFlow()

    internal var updateService: suspend (Context) -> Unit = {
        updateReceiverWidgets(it, ServiceWidgetReceiver::class.java, ServiceWidget())
    }
    internal var updateAp: suspend (Context) -> Unit = { ApWidgetRefresh.updateAll(it) }

    /**
     * Updates the widgets placed for one receiver, found by its component.
     * Glance's own updateAll finds them through a stored receiver-to-class-name map, which goes stale
     * when a new build renames or merges the widget classes; the receiver component never changes.
     */
    internal suspend fun updateReceiverWidgets(context: Context, receiver: Class<*>, widget: GlanceAppWidget) {
        val ids = AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, receiver))
        if (ids.isEmpty()) return
        val glance = GlanceAppWidgetManager(context)
        for (id in ids) widget.update(context, glance.getGlanceIdBy(id))
    }

    internal fun hasApWidget(context: Context): Boolean = AppWidgetManager.getInstance(context)
        .getAppWidgetIds(ComponentName(context, ApWidgetReceiver::class.java)).isNotEmpty()

    suspend fun updatePlaced(context: Context) {
        updates.update { it + 1 }
        val manager = AppWidgetManager.getInstance(context)
        if (manager.getAppWidgetIds(ComponentName(context, ServiceWidgetReceiver::class.java)).isNotEmpty()) {
            runCatching { updateService(context) }.onFailure { Timber.w(it, "Service widget refresh failed") }
        }
        if (hasApWidget(context)) {
            runCatching { updateAp(context) }.onFailure { Timber.w(it, "AP widget refresh failed") }
        }
    }

    fun requestUpdate(context: Context) {
        val app = context.applicationContext
        scope.launch { updatePlaced(app) }
    }

    fun onAppStart(context: Context) {
        val app = context.applicationContext
        scope.launch {
            runCatching {
                val manager = AppWidgetManager.getInstance(app)
                val ids = manager.getAppWidgetIds(ComponentName(app, ServiceWidgetReceiver::class.java))
                if (ids.isNotEmpty() && !ScriptRunnerService.serviceStarted.value) {
                    manager.updateAppWidget(ids, startupServiceWidget(app))
                }
            }.onFailure { Timber.w(it, "Service widget startup failed") }
            updatePlaced(app)
        }
    }
}

class WidgetRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext
        if (intent.action == Intent.ACTION_BOOT_COMPLETED && (Build.VERSION.SDK_INT >= 35 || hasReconnectPermission(app)) &&
            !(app as AutomataApplication).prefsCore.useShizuku.get()
        ) {
            requestTapperReconnect(app)
        }
        io.github.fate_grand_automata.capture.CaptureController.ensureProxy(context)
        val pending = goAsync()
        WidgetRefresh.scope.launch {
            try {
                awaitTapperRestore()
                WidgetRefresh.updatePlaced(app)
            } finally {
                pending?.finish()
            }
        }
    }
}
