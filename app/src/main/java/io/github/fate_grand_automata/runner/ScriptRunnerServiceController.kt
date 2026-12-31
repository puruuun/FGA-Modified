package io.github.fate_grand_automata.runner

import android.app.Service
import android.content.Context
import androidx.annotation.VisibleForTesting
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.scopes.ServiceScoped
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.di.script.ScriptComponentBuilder
import io.github.fate_grand_automata.di.service.ServiceCoroutineScope
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.fate_grand_automata.scripts.prefs.wantsMediaProjectionToken
import io.github.fate_grand_automata.shizuku.PrivilegedServiceConnection
import io.github.fate_grand_automata.ui.more.GameAreaPreviewManager
import io.github.fate_grand_automata.util.DisplayHelper
import io.github.fate_grand_automata.util.ImageLoader
import io.github.fate_grand_automata.util.ScreenOffReceiver
import io.github.fate_grand_automata.util.ScriptMessages
import io.github.fate_grand_automata.util.ScriptState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

@ServiceScoped
class ScriptRunnerServiceController @Inject constructor(
    private val service: Service,
    @param:ApplicationContext private val context: Context,
    @get:VisibleForTesting internal val scriptManager: ScriptManager,
    @get:VisibleForTesting internal val screenshotServiceHolder: ScreenshotServiceHolder,
    private val imageLoader: ImageLoader,
    @get:VisibleForTesting internal val overlay: ScriptRunnerOverlay,
    private val prefs: IPreferences,
    private val gameAreaCaptureSignal: GameAreaCaptureSignal,
    private val notification: ScriptRunnerNotification,
    private val displayHelper: DisplayHelper,
    private val messages: ScriptMessages,
    private val messageBox: ScriptRunnerMessageBox,
    private val gameAreaPreview: GameAreaPreviewManager,
    @get:VisibleForTesting internal val projectionRestart: ProjectionRestart,
    @get:VisibleForTesting internal val scriptComponentBuilder: ScriptComponentBuilder,
    private val privilegedConnection: PrivilegedServiceConnection,
    @param:ServiceCoroutineScope @get:VisibleForTesting internal val scope: CoroutineScope,
) {
    private val screenOffReceiver = ScreenOffReceiver()

    suspend fun captureDisplayForCalibration() = if (scriptManager.scriptState is ScriptState.Stopped) {
        screenshotServiceHolder.takeFullDisplayScreenshot()
    } else {
        null
    }

    /**
     * Releases the screen capture while the service is still in the foreground: leaving it stops
     * the MediaProjection before [onDestroy], which on Android 10-13 leaks the capture's display.
     */
    fun onStopRequested() {
        scriptManager.stopScript()
        screenshotServiceHolder.close()
    }

    fun onDestroy() {
        Timber.i("Script runner service destroyed")

        scriptManager.onServiceDestroyed()
        scriptManager.releaseEngines()
        // A run being prepared or a stopping script frees its resources itself; otherwise nothing else will
        scriptManager.releaseRunResourcesUnlessRunning()
        screenshotServiceHolder.close()
        privilegedConnection.disconnect()

        imageLoader.clearImageCache()

        overlay.hide()
        projectionRestart.reset()
        scope.cancel()
        gameAreaPreview.endScript()

        screenOffReceiver.unregister(service)
    }

    fun onCreate(): Boolean {
        Timber.i("Script runner service created")

        scope.launch(Dispatchers.Main, start = CoroutineStart.UNDISPATCHED) {
            gameAreaCaptureSignal.changes.collect {
                screenshotServiceHolder.resizeCapture()
            }
        }

        // Only claim the mediaProjection FGS type while we actually hold consent for it,
        // otherwise Android 14+ throws a SecurityException out of Service.onCreate().
        val hasMediaProjectionToken = ScriptRunnerService.mediaProjectionToken != null

        if (!notification.show(withMediaProjection = hasMediaProjectionToken)) {
            // We're not allowed to be a foreground service, and the system kills us within
            // 5s if we stay up without one. Go away quietly instead.
            Timber.e("Stopping the service because it couldn't be promoted to the foreground")
            service.stopSelf()
            return false
        }

        screenOffReceiver.register(service) {
            Timber.v("SCREEN OFF")

            scriptManager.pause(ScriptManager.PauseAction.Pause).let { success ->
                if (success) {
                    val title = context.getString(R.string.script_paused)
                    val msg = context.getString(R.string.screen_turned_off)
                    messages.notify(msg)

                    scope.launch {
                        messageBox.show(title, msg)
                    }
                }
            }
        }

        val willAskForToken = prefs.wantsMediaProjectionToken && !hasMediaProjectionToken

        if (!willAskForToken) {
            if (shouldDisplayPlayButton()) {
                overlay.show()
            }

            screenshotServiceHolder.prepareScreenshotService()
        }
        return true
    }

    fun onScreenConfigChanged() {
        if (shouldDisplayPlayButton()) {
            overlay.show()
        } else {
            overlay.hide()

            // Pause if script is running
            scope.launch {
                // This delay is to avoid race-condition with screen turn OFF listener
                delay(1.seconds)

                scriptManager.pause(ScriptManager.PauseAction.Pause).let { success ->
                    if (success) {
                        val msg = context.getString(R.string.script_paused)
                        messages.toast(msg)
                    }
                }
            }
        }
    }

    private fun shouldDisplayPlayButton(): Boolean {
        val isLandscape = displayHelper.metrics.let { it.widthPixels >= it.heightPixels }

        Timber.v(if (isLandscape) "LANDSCAPE" else "PORTRAIT")

        return isLandscape
    }

    fun onNewMediaProjectionToken() {
        // We came up without a token, so the service is only running as specialUse. Android 14+
        // wants the mediaProjection type active before getMediaProjection() is called, and now
        // that consent has been granted we're allowed to add it.
        if (!notification.show(withMediaProjection = true)) {
            Timber.e("Stopping the service because the mediaProjection type was rejected")
            projectionRestart.reset()
            service.stopSelf()
            return
        }

        screenshotServiceHolder.prepareScreenshotService()

        if (shouldDisplayPlayButton()) {
            overlay.show()
        }

        if (projectionRestart.consentGranted()) {
            val screenshotService = screenshotServiceHolder.screenshotService
            if (screenshotService != null && !screenshotServiceHolder.needsNewConsent()) {
                if (scriptManager.scriptState is ScriptState.Stopped) {
                    scope.launch(Dispatchers.Main.immediate) {
                        if (scriptManager.scriptState is ScriptState.Stopped) {
                            scriptManager.startScript(service, screenshotService, scriptComponentBuilder)
                        }
                    }
                }
            } else {
                showCaptureStoppedError()
            }
        }
    }

    fun onMediaProjectionConsentCancelled() {
        projectionRestart.consentDenied()
        messages.toast(context.getString(R.string.screen_capture_permission_denied))
    }

    fun onMediaProjectionConsentLaunchFailed() {
        projectionRestart.consentDenied()
        showCaptureStoppedError()
    }

    fun onMediaProjectionConsentAbandoned() {
        projectionRestart.consentDenied()
    }

    private fun showCaptureStoppedError() {
        scope.launch {
            messageBox.show(
                context.getString(R.string.script_exited),
                context.getString(R.string.error_screen_capture_stopped),
            )
        }
    }
}
