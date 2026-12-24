package io.github.fate_grand_automata.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.ui.main.MainActivity
import kotlin.math.abs

/** The intents the home-screen widgets send to [MainActivity]. */
object WidgetIntents {
    const val EXTRA_WIDGET_START = "io.github.fate_grand_automata.extra.WIDGET_START"
    const val EXTRA_WIDGET_CAPTURE_START = "io.github.fate_grand_automata.extra.WIDGET_CAPTURE_START"
    const val EXTRA_OPEN_ACCOUNT = "io.github.fate_grand_automata.extra.OPEN_ACCOUNT"
    internal const val ACTION_WIDGET_START = "io.github.fate_grand_automata.action.WIDGET_START"
    private const val ACTION_OPEN_ACCOUNT = "io.github.fate_grand_automata.action.OPEN_ACCOUNT"
    private const val ACTION_OPEN_ACCOUNT_ITEM = "io.github.fate_grand_automata.action.OPEN_ACCOUNT_ITEM"

    /** Distinct actions and data keep the PendingIntents of the widgets apart; extras do not count for intent equality. */
    fun startService(context: Context) = Intent(context, MainActivity::class.java)
        .setAction(ACTION_WIDGET_START)
        .putExtra(EXTRA_WIDGET_START, true)

    fun startCapture(context: Context) = Intent(context, MainActivity::class.java)
        .setAction("io.github.fate_grand_automata.action.WIDGET_CAPTURE_START")
        .putExtra(EXTRA_WIDGET_CAPTURE_START, true)

    fun openAccount(context: Context, accountId: String) = Intent(context, MainActivity::class.java)
        .setAction(ACTION_OPEN_ACCOUNT)
        .setData(Uri.Builder().scheme("fga").authority("account").appendPath(accountId).build())
        .putExtra(EXTRA_OPEN_ACCOUNT, accountId)

    /**
     * The tap template of the account stack. Each card adds [openAccountFillIn]; extras of the fill-in
     * are merged into this intent when the card is tapped.
     */
    fun openAccountTemplate(context: Context) = Intent(context, MainActivity::class.java)
        .setAction(ACTION_OPEN_ACCOUNT_ITEM)

    fun openAccountFillIn(accountId: String) = Intent().putExtra(EXTRA_OPEN_ACCOUNT, accountId)

    fun openApp(context: Context) = Intent(context, MainActivity::class.java)
}

/**
 * Requests carried by widget taps into the main activity. Held by the view model so rotation or
 * recreation never replays one: each request is handed out once by [takeStart] / [takeAccount].
 */
class WidgetLaunchRequests(private val context: Context? = null) {
    var homePending by mutableStateOf(false)
        private set
    var captureStartPending by mutableStateOf(false)
        private set
    var startPending by mutableStateOf(false)
        private set
    var accountPending by mutableStateOf<String?>(null)
        private set

    fun requestStart() {
        startPending = true
    }
    fun requestCaptureStart() {
        captureStartPending = true
    }
    fun requestAccount(id: String) {
        accountPending = id
    }

    fun takeStart(): Boolean = startPending.also { startPending = false }
    fun takeHome(): Boolean = homePending.also { homePending = false }
    fun takeCaptureStart(): Boolean = captureStartPending.also { captureStartPending = false }
    fun takeAccount(): String? = accountPending.also { accountPending = null }

    @Suppress("DEPRECATION")
    private fun matchesWidgetSize(bounds: Rect, options: Bundle, density: Float, accountWidget: Boolean = false): Boolean {
        fun matches(width: Float, height: Float): Boolean {
            if (width <= 0 || height <= 0 || bounds.isEmpty) return false
            if (!accountWidget &&
                abs(bounds.width() - width * density) <= density &&
                abs(bounds.height() - height * density) <= density
            ) {
                return true
            }
            val hostScale = bounds.width() / width
            if (!accountWidget && abs(hostScale - density) > density * 0.1f) return false
            return abs(bounds.height() - height * hostScale) <= hostScale
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            if (!sizes.isNullOrEmpty()) return sizes.any { matches(it.width, it.height) }
        }
        return matches(
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH).toFloat(),
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT).toFloat(),
        ) || matches(
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).toFloat(),
            options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).toFloat(),
        )
    }

    private fun isLoadingServiceWidget(intent: Intent): Boolean {
        val context = context ?: return false
        val bounds = intent.sourceBounds ?: return false
        if (intent.`package` != null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
        val launcherFlags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        if (intent.flags and launcherFlags != launcherFlags) return false
        val resources = context.resources
        val receiver = ComponentName(context, ServiceWidgetReceiver::class.java)
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(receiver)
        val density = resources.displayMetrics.density
        if (ids.isNotEmpty()) {
            if (abs(bounds.width() - resources.getDimensionPixelSize(R.dimen.widget_service_loading_width)) <= 1 &&
                abs(bounds.height() - resources.getDimensionPixelSize(R.dimen.widget_service_loading_height)) <= 1
            ) return true
            if (ids.any { matchesWidgetSize(bounds, manager.getAppWidgetOptions(it), density) }) return true
        }
        val accountIds = manager.getAppWidgetIds(ComponentName(context, ApWidgetReceiver::class.java))
        return accountIds.any { id ->
            val info = manager.getAppWidgetInfo(id) ?: return@any false
            bounds.width() >= info.minResizeWidth &&
                matchesWidgetSize(bounds, manager.getAppWidgetOptions(id), density, accountWidget = true)
        } && loadWidgetSettings(context).showServiceButton
    }

    /**
     * Reads the widget extras of a freshly delivered [intent] and removes them, so the same intent
     * is never read twice. A [restored] activity (recreated from saved state) keeps the original
     * intent, which already ran once, so it requests nothing.
     */
    fun consume(intent: Intent?, restored: Boolean = false) {
        intent ?: return
        val widgetAction = intent.action == WidgetIntents.ACTION_WIDGET_START
        val start = widgetAction || intent.getBooleanExtra(WidgetIntents.EXTRA_WIDGET_START, false)
        if (widgetAction) intent.action = null
        val captureStart = intent.getBooleanExtra(WidgetIntents.EXTRA_WIDGET_CAPTURE_START, false)
        val account = intent.getStringExtra(WidgetIntents.EXTRA_OPEN_ACCOUNT)
        intent.removeExtra(WidgetIntents.EXTRA_WIDGET_START)
        intent.removeExtra(WidgetIntents.EXTRA_WIDGET_CAPTURE_START)
        intent.removeExtra(WidgetIntents.EXTRA_OPEN_ACCOUNT)
        if (restored) return
        if (intent.action == Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
            startPending = isLoadingServiceWidget(intent)
            homePending = !startPending
            captureStartPending = false
            accountPending = null
            return
        }
        homePending = false
        if (start && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) requestStart()
        if (captureStart) requestCaptureStart()
        if (account != null) requestAccount(account)
    }
}

@Composable
fun WidgetStartNavigationEffect(
    requests: WidgetLaunchRequests,
    onboardingRequired: Boolean,
    serviceStarted: () -> Boolean,
    showMain: () -> Unit,
) {
    val pending = requests.startPending
    LaunchedEffect(pending, requests.homePending) {
        if (requests.takeHome()) {
            if (!onboardingRequired) showMain()
        } else if (pending) {
            if (onboardingRequired || serviceStarted()) requests.takeStart() else showMain()
        }
    }
}

@Composable
fun WidgetCaptureNavigationEffect(requests: WidgetLaunchRequests, onboardingRequired: Boolean, showMain: () -> Unit) {
    val pending = requests.captureStartPending
    LaunchedEffect(pending) {
        if (pending) {
            if (onboardingRequired) requests.takeCaptureStart() else showMain()
        }
    }
}

@Composable
fun WidgetCaptureStartEffect(requests: WidgetLaunchRequests, running: Boolean, onStart: () -> Unit) {
    val pending = requests.captureStartPending
    LaunchedEffect(pending) {
        if (pending && requests.takeCaptureStart() && !running) onStart()
    }
}

/** Runs [onStart] once for a pending widget start; a service that is already running is left alone. */
@Composable
fun WidgetStartEffect(
    requests: WidgetLaunchRequests,
    serviceStarted: () -> Boolean,
    ready: Boolean = true,
    onStart: () -> Unit,
) {
    val pending = requests.startPending
    LaunchedEffect(pending, ready) {
        if (pending && ready && requests.takeStart() && !serviceStarted()) onStart()
    }
}
