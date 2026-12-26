package io.github.fate_grand_automata.ui.more

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.settings.RootControlViewModel
import io.github.fate_grand_automata.ui.settings.advancedGroup
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import rikka.shizuku.Shizuku
import kotlin.test.assertEquals

@Implements(value = Shizuku::class, isInAndroidSdk = false)
class PendingShizukuPermission {
    companion object {
        val requests = mutableListOf<Int>()
        lateinit var listener: Shizuku.OnRequestPermissionResultListener

        @JvmStatic
        @Implementation
        fun pingBinder() = true

        @JvmStatic
        @Implementation
        fun checkSelfPermission() = PackageManager.PERMISSION_DENIED

        @JvmStatic
        @Implementation
        fun addRequestPermissionResultListener(callback: Shizuku.OnRequestPermissionResultListener) {
            listener = callback
        }

        @JvmStatic
        @Implementation
        fun requestPermission(code: Int) {
            requests += code
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(
    sdk = [32],
    application = Application::class,
    shadows = [PendingShizukuPermission::class],
    instrumentedPackages = ["rikka.shizuku"],
    qualifiers = "w800dp-h2000dp",
)
class ControlPermissionTest {
    private val compose = createComposeRule()

    @get:Rule
    val rules = screenshotRules(compose)

    @Test
    fun oldShizukuDenialCannotConsumeTheNewGrantAfterSwitchingToRoot() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = PrefsCore(PrefMaker(context.getSharedPreferences("control", Context.MODE_PRIVATE)), context)
        val io = StandardTestDispatcher()
        val vm = RootControlViewModel({ true }, io)
        val requests = PendingShizukuPermission.requests
        requests.clear()
        compose.setContent {
            viewModel<RootControlViewModel> { vm }
            FGATheme { LazyColumn { advancedGroup(prefs, {}, {}, {}) } }
        }
        fun selection() = prefs.useRootControl.get() to prefs.useShizuku.get()
        val shizuku = compose.onNodeWithText(context.getString(R.string.p_use_shizuku))
        shizuku.performClick()
        compose.onNodeWithText(context.getString(R.string.p_use_root_control)).performClick()
        compose.runOnIdle { io.scheduler.runCurrent() }
        compose.runOnIdle { assertEquals(true to false, selection()) }
        shizuku.performClick()
        compose.runOnIdle {
            assertEquals(2, requests.size)
            val listener = PendingShizukuPermission.listener
            listener.onRequestPermissionResult(requests.first(), PackageManager.PERMISSION_DENIED)
            assertEquals(true to false, selection())
            listener.onRequestPermissionResult(requests.last(), PackageManager.PERMISSION_GRANTED)
            assertEquals(false to true, selection())
        }
    }
}
