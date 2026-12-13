package io.github.fate_grand_automata.util

import android.app.Application
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import dagger.hilt.android.HiltAndroidApp
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.accessibility.TapperService
import io.github.fate_grand_automata.capture.CaptureController
import io.github.fate_grand_automata.capture.deleteLegacyEventCache
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.runner.ScriptRunnerService
import io.github.fate_grand_automata.widget.WidgetRefresh
import io.github.fate_grand_automata.widget.WidgetSettingsObserver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.opencv.android.OpenCVLoader
import timber.log.Timber
import java.io.File
import javax.inject.Inject

@HiltAndroidApp
class AutomataApplication : Application() {
    @Inject lateinit var prefsCore: PrefsCore
    internal val appThemeObserver = AppThemeObserver()

    override fun onCreate() {
        super.onCreate()

        initLogging()
        initGlobalUiState()

        AppCompatDelegate.setDefaultNightMode(prefsCore.appTheme.get().nightMode())
        appThemeObserver.start(prefsCore)

        OpenCVLoader.initLocal()

        WidgetRefresh.requestUpdate(this)
        // Reaches the sync hooks (no Context there) and starts the sync only when its switch is on.
        io.github.fate_grand_automata.capture.chaldea.ChaldeaSyncManager.init(this, prefsCore)
        WidgetSettingsObserver.start(prefsCore) { WidgetRefresh.requestUpdate(this@AutomataApplication) }
        CaptureController.ensureProxy(this)
        io.github.fate_grand_automata.capture.SupportListFilterController.init(this, prefsCore)

        CoroutineScope(Dispatchers.IO).launch {
            deleteLegacyEventCache(File(filesDir, "capture/names"))
            deleteLegacyTessdata(File(filesDir, "tessdata"))
        }
    }

    private fun initLogging() {
        Timber.plant(FgaTree())
    }

    private class FgaTree : Timber.DebugTree() {
        override fun isLoggable(tag: String?, priority: Int): Boolean = isFgaLoggable(
            tag,
            priority,
            BuildConfig.DEBUG,
            BuildConfig.BUILD_TYPE in setOf("beta", "deviceTest"),
        )
    }
}

// Initialize global service states on startup so background readers never create them after a composition snapshot (#360).
internal fun initGlobalUiState() {
    ScriptRunnerService.serviceStarted.value
    TapperService.serviceStarted.value
}

/**
 * Same production policy, with an explicit debug flag so non-debug logging is unit-testable. Bond and Grand CE evidence
 * is beta-only. Face card evidence is beta-only at INFO, but a WARN (an NP card type read that matched nothing, with
 * the banner's unknown turns and their reason; issue #811) reaches every build, as upstream logs it.
 */
internal fun isFgaLoggable(tag: String?, priority: Int, debug: Boolean, beta: Boolean = false): Boolean = when (tag) {
    FACE_CARDS_TAG -> priority >= Log.WARN || (beta && priority >= Log.INFO)

    BOND_TAG, SUPPORT_CE_TAG -> beta && priority >= Log.INFO

    else -> debug || priority > Log.INFO || (
        priority >= Log.INFO &&
            tag in setOf(
                SUPPORT_SCORE_TAG,
                "FGA.DirectCards",
                FP_SELL_TAG,
                SKILL_LEVEL_TAG,
                WEEKLY_ROUTE_TAG,
                GIFT_BOX_TAG,
            )
        )
}
