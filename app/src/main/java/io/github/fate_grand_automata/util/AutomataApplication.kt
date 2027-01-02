package io.github.fate_grand_automata.util

import android.app.Application
import android.content.Context
import android.content.res.AssetManager
import android.content.res.Resources
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import dagger.hilt.android.HiltAndroidApp
import io.github.fate_grand_automata.accessibility.TapperService
import io.github.fate_grand_automata.capture.CaptureController
import io.github.fate_grand_automata.capture.archive.AccountArchive
import io.github.fate_grand_automata.capture.deleteLegacyEventCache
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.runner.ScriptRunnerService
import io.github.fate_grand_automata.ui.prefs.AppLanguageStore
import io.github.fate_grand_automata.update.UpdateActivityCallbacks
import io.github.fate_grand_automata.update.UpdateCoordinator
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

    @Inject lateinit var updateCoordinator: UpdateCoordinator
    internal val appThemeObserver = AppThemeObserver()
    private lateinit var localized: Context

    override fun attachBaseContext(base: Context) {
        AppLanguageStore.attach(base)
        localized = AppLanguageStore.wrap(base)
        super.attachBaseContext(base)
    }

    override fun getResources(): Resources = localized.resources

    override fun getAssets(): AssetManager = localized.assets

    override fun onCreate() {
        super.onCreate()

        initLogging()
        initGlobalUiState()

        AppCompatDelegate.setDefaultNightMode(prefsCore.appTheme.get().nightMode())
        appThemeObserver.start(prefsCore)

        OpenCVLoader.initLocal()

        WidgetRefresh.requestUpdate(this)
        io.github.fate_grand_automata.capture.chaldea.ChaldeaSyncManager.init(this, prefsCore)
        WidgetSettingsObserver.start(prefsCore) { WidgetRefresh.requestUpdate(this@AutomataApplication) }
        runCatching { AccountArchive.start(this, prefsCore) }
            .onFailure { Timber.w("Account archive unavailable (%s)", it.javaClass.simpleName) }
        CaptureController.ensureProxy(this)
        io.github.fate_grand_automata.capture.SupportListFilterController.init(this, prefsCore)
        registerActivityLifecycleCallbacks(UpdateActivityCallbacks(updateCoordinator))
        updateCoordinator.start()

        CoroutineScope(Dispatchers.IO).launch {
            deleteLegacyEventCache(File(filesDir, "capture/names"))
            deleteLegacyTessdata(File(filesDir, "tessdata"))
        }
    }

    private fun initLogging() {
        Timber.plant(FgaTree())
    }
}

// #360
internal fun initGlobalUiState() {
    ScriptRunnerService.serviceStarted.value
    TapperService.serviceStarted.value
}

// #811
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
