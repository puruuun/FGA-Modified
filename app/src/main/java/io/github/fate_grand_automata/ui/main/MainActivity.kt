package io.github.fate_grand_automata.ui.main

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import dagger.hilt.android.AndroidEntryPoint
import io.github.fate_grand_automata.capture.CaptureController
import io.github.fate_grand_automata.ui.pref_support.SupportViewModel
import io.github.fate_grand_automata.ui.prefs.AppLanguageStore
import io.github.fate_grand_automata.ui.prefs.initializeApplicationLanguage
import io.github.fate_grand_automata.util.CutoutManager
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    @Inject
    lateinit var cutoutManager: CutoutManager

    val vm: MainScreenViewModel by viewModels()
    val supportVm: SupportViewModel by viewModels()

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguageStore.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initializeApplicationLanguage()
        vm.onActivityIntent(intent, restored = savedInstanceState != null)
        WindowCompat.setDecorFitsSystemWindows(window, false)

        setContent {
            FgaApp(
                vm = vm,
                supportVm = supportVm,
            )
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        cutoutManager.applyCutout(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        vm.onActivityIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        vm.activityStarted()
        CaptureController.ensureProxy(this)
        vm.updates.onForeground { confirm -> runCatching { startActivity(confirm) }.isSuccess }
    }

    override fun onStop() {
        vm.activityStopped()
        vm.updates.onBackground()
        super.onStop()
    }
}
