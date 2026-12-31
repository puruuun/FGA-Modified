package io.github.fate_grand_automata.runner

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.IBinder
import android.widget.Toast
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.CaptureServiceLifecycle
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.prefs.AppLanguageStore
import io.github.fate_grand_automata.widget.ServiceWidget
import javax.inject.Inject

@AndroidEntryPoint
class ScriptRunnerService : Service() {
    companion object {
        private val mServiceStarted = mutableStateOf(false)
        val serviceStarted: State<Boolean> = mServiceStarted

        private var instance: ScriptRunnerService? = null
            set(value) {
                field = value
                mServiceStarted.value = value != null
            }

        fun startService(context: Context) {
            val intent = makeServiceIntent(context)

            ContextCompat.startForegroundService(context, intent)
        }

        private fun makeServiceIntent(context: Context) = Intent(context, ScriptRunnerService::class.java)

        fun stopService(context: Context): Boolean {
            instance?.controller?.onStopRequested()

            val intent = makeServiceIntent(context)
            return context.stopService(intent)
        }

        suspend fun captureDisplayForCalibration() = instance?.controller?.captureDisplayForCalibration()

        var mediaProjectionToken: Intent? = null
            set(value) {
                field = value
                if (value != null) {
                    instance?.controller?.onNewMediaProjectionToken()
                }
            }

        fun onMediaProjectionConsentCancelled(context: Context) {
            val controller = instance?.controller
            if (controller != null) {
                controller.onMediaProjectionConsentCancelled()
            } else {
                Toast.makeText(
                    context.applicationContext,
                    R.string.screen_capture_permission_denied,
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }

        fun onMediaProjectionConsentLaunchFailed(context: Context) {
            val controller = instance?.controller
            if (controller != null) {
                controller.onMediaProjectionConsentLaunchFailed()
            } else {
                Toast.makeText(
                    context.applicationContext,
                    R.string.error_screen_capture_stopped,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }

        fun onMediaProjectionConsentAbandoned() {
            instance?.controller?.onMediaProjectionConsentAbandoned()
        }
    }

    @Inject
    lateinit var controller: ScriptRunnerServiceController

    @Inject
    lateinit var prefsCore: PrefsCore

    override fun onDestroy() {
        CaptureServiceLifecycle.onStop(this, prefsCore)
        controller.onDestroy()
        instance = null
        ServiceWidget.requestUpdate(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Never let the system re-create this service on its own after the process dies.
        // The MediaProjection consent token lives in this process and cannot be recovered,
        // so a restarted service can't do anything useful - and on Android 14+ it crashes
        // outright, because startForeground() with the mediaProjection type throws a
        // SecurityException once the android:project_media app-op is gone.
        return START_NOT_STICKY
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguageStore.wrap(newBase))
    }

    override fun onCreate() {
        super.onCreate()
        if (controller.onCreate()) instance = this
        ServiceWidget.requestUpdate(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        controller.onScreenConfigChanged()
    }
}
