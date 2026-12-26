package io.github.fate_grand_automata.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.fate_grand_automata.ui.main.MainActivity

object WidgetIntents {
    const val EXTRA_WIDGET_START = "io.github.fate_grand_automata.extra.WIDGET_START"
    const val EXTRA_WIDGET_CAPTURE_START = "io.github.fate_grand_automata.extra.WIDGET_CAPTURE_START"
    const val EXTRA_OPEN_ACCOUNT = "io.github.fate_grand_automata.extra.OPEN_ACCOUNT"
    private const val ACTION_WIDGET_START = "io.github.fate_grand_automata.action.WIDGET_START"
    private const val ACTION_OPEN_ACCOUNT = "io.github.fate_grand_automata.action.OPEN_ACCOUNT"
    private const val ACTION_OPEN_ACCOUNT_ITEM = "io.github.fate_grand_automata.action.OPEN_ACCOUNT_ITEM"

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

    fun openAccountTemplate(context: Context) = Intent(context, MainActivity::class.java)
        .setAction(ACTION_OPEN_ACCOUNT_ITEM)

    fun openAccountFillIn(accountId: String) = Intent().putExtra(EXTRA_OPEN_ACCOUNT, accountId)

    fun openApp(context: Context) = Intent(context, MainActivity::class.java)
}

class WidgetLaunchRequests {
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
    fun takeCaptureStart(): Boolean = captureStartPending.also { captureStartPending = false }
    fun takeAccount(): String? = accountPending.also { accountPending = null }

    fun consume(intent: Intent?, restored: Boolean = false): Boolean {
        intent ?: return false
        val start = intent.getBooleanExtra(WidgetIntents.EXTRA_WIDGET_START, false)
        val captureStart = intent.getBooleanExtra(WidgetIntents.EXTRA_WIDGET_CAPTURE_START, false)
        val account = intent.getStringExtra(WidgetIntents.EXTRA_OPEN_ACCOUNT)
        intent.removeExtra(WidgetIntents.EXTRA_WIDGET_START)
        intent.removeExtra(WidgetIntents.EXTRA_WIDGET_CAPTURE_START)
        intent.removeExtra(WidgetIntents.EXTRA_OPEN_ACCOUNT)
        if (restored || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return false
        if (start) requestStart()
        if (captureStart) requestCaptureStart()
        if (account != null) requestAccount(account)
        return start || captureStart || account != null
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
    LaunchedEffect(pending) {
        if (pending) {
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

internal class AutoStartLaunchGate(private val widgetRequests: WidgetLaunchRequests) {
    private enum class State { Stopped, WidgetBeforeStart, AutoStartPending, Started }

    private var state = State.Stopped

    fun onActivityIntent(intent: Intent?, restored: Boolean = false) {
        if (widgetRequests.consume(intent, restored)) {
            state = when (state) {
                State.Stopped, State.WidgetBeforeStart -> State.WidgetBeforeStart
                State.AutoStartPending, State.Started -> State.Started
            }
        }
    }

    fun onActivityStarted() {
        state = if (state == State.WidgetBeforeStart) State.Started else State.AutoStartPending
    }

    fun onActivityStopped() {
        state = State.Stopped
    }

    fun consume(): Boolean {
        if (state != State.AutoStartPending) return false
        state = State.Started
        return true
    }
}

@Composable
fun WidgetStartEffect(requests: WidgetLaunchRequests, serviceStarted: () -> Boolean, onStart: () -> Unit) {
    val pending = requests.startPending
    LaunchedEffect(pending) {
        if (pending && requests.takeStart() && !serviceStarted()) onStart()
    }
}
