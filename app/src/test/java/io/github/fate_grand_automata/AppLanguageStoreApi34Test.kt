package io.github.fate_grand_automata

import android.app.Activity
import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import android.os.Looper
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.capture.CaptureProxyService
import io.github.fate_grand_automata.capture.CaptureVpnService
import io.github.fate_grand_automata.runner.ScriptRunnerService
import io.github.fate_grand_automata.ui.main.MainActivity
import io.github.fate_grand_automata.ui.prefs.AppLanguageStore
import io.github.fate_grand_automata.ui.prefs.LanguagePref
import io.github.fate_grand_automata.ui.skill_maker.SkillMakerActivity
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppLanguageStoreApi34Test {
    private val context: Context get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var previousLocale: Locale

    private fun setSystemPerAppLocale(tags: String) {
        context.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tags)
    }

    @Before
    fun setUp() {
        previousLocale = Locale.getDefault()
        AppLanguageStore.attach(context)
        context.getSharedPreferences("fga_app_language", Context.MODE_PRIVATE).edit().clear().commit()
        setSystemPerAppLocale("")
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
    }

    @After
    fun tearDown() {
        setSystemPerAppLocale("")
        Locale.setDefault(previousLocale)
    }

    @Test
    fun manifestReceiversKeepAndroidBaseAcrossLanguageChanges() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val receiverBase = Class.forName("android.app.ContextImpl")
        RuntimeEnvironment.setQualifiers("zh-rCN")
        for ((language, label) in listOf("ko" to "언어 선택", "ja" to "アプリ言語")) {
            LanguagePref().set(language)
            assertTrue(receiverBase.isInstance(app.baseContext), app.baseContext.javaClass.name)
            assertEquals(label, app.getString(R.string.p_app_language))
            assertTrue(app.assets === app.resources.assets)
        }
    }

    @Test
    fun `empty per-app locale and stored Korean give Korean on application service and activity contexts`() {
        LanguagePref().set("ko")
        setSystemPerAppLocale("")
        assertEquals("언어 선택", AppLanguageStore.wrap(context).getString(R.string.p_app_language))
        val service = Robolectric.buildService(ScriptRunnerService::class.java).get()
        assertEquals("언어 선택", service.getString(R.string.p_app_language))
        val activity = Robolectric.buildActivity(Activity::class.java).get()
        assertEquals("언어 선택", AppLanguageStore.wrap(activity).getString(R.string.p_app_language))
    }

    @Test
    fun `main activity attaches the chosen language`() {
        LanguagePref().set("ko")
        setSystemPerAppLocale("")
        val activity = Robolectric.buildActivity(MainActivity::class.java).get()
        assertEquals("언어 선택", activity.getString(R.string.p_app_language))
    }

    @Test
    fun `Chinese per-app locale cannot replace Korean when the screen is recreated`() {
        RuntimeEnvironment.setQualifiers("zh-rCN")
        LanguagePref().set("ko")
        setSystemPerAppLocale("zh-CN")
        AppLanguageStore.attach(context)
        val activity = Robolectric.buildActivity(MainActivity::class.java).get()
        assertEquals("언어 선택", activity.getString(R.string.p_app_language))
        assertEquals("ko", AppLanguageStore.stored())
        assertEquals("ko", LanguagePref().get())
    }

    @Test
    fun `a choice in FGA does not set an Android app language`() {
        LanguagePref().set("ja")
        assertTrue(context.getSystemService(LocaleManager::class.java).applicationLocales.isEmpty)
        assertEquals("アプリ言語", context.getString(R.string.p_app_language))
    }

    @Test
    fun `the open main screen switches language without an Android locale event`() {
        LanguagePref().set("ja")
        Robolectric.buildActivity(MainActivity::class.java).setup().use { screen ->
            assertEquals("アプリ言語", screen.get().getString(R.string.p_app_language))
            LanguagePref().set("ko")
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("언어 선택", screen.get().getString(R.string.p_app_language))
        }
    }

    @Test
    fun `attached services and the application pick up a language change without restarting`() {
        LanguagePref().set("ja")
        val service = Robolectric.buildService(ScriptRunnerService::class.java).get()
        val proxy = Robolectric.buildService(CaptureProxyService::class.java).get()
        val vpn = Robolectric.buildService(CaptureVpnService::class.java).get()
        assertEquals("アプリ言語", service.getString(R.string.p_app_language))
        assertEquals("ログ収集実行中", proxy.getString(R.string.capture_notification_title))
        assertEquals("ログ収集実行中", vpn.getString(R.string.capture_notification_title))
        LanguagePref().set("ko")
        assertEquals("언어 선택", service.getString(R.string.p_app_language))
        assertEquals("로그 수집 실행 중", proxy.getString(R.string.capture_notification_title))
        assertEquals("로그 수집 실행 중", vpn.getString(R.string.capture_notification_title))
        assertEquals("언어 선택", context.getString(R.string.p_app_language))
    }

    @Test
    fun `unsupported system per-app locale does not override the stored language`() {
        LanguagePref().set("ko")
        setSystemPerAppLocale("fr")
        assertEquals("언어 선택", AppLanguageStore.wrap(context).getString(R.string.p_app_language))
        assertEquals("ko", AppLanguageStore.stored())
    }

    @Test
    fun `skill maker activity attaches the chosen language`() {
        LanguagePref().set("ko")
        setSystemPerAppLocale("")
        val activity = Robolectric.buildActivity(SkillMakerActivity::class.java).get()
        assertEquals("언어 선택", activity.getString(R.string.p_app_language))
    }

    @Test
    fun `wrapped application context follows a later rotation and keeps the chosen locale`() {
        LanguagePref().set("ko")
        setSystemPerAppLocale("")
        RuntimeEnvironment.setQualifiers("+port")
        val wrapped = AppLanguageStore.wrap(context)
        RuntimeEnvironment.setQualifiers("+land")
        assertEquals(Configuration.ORIENTATION_LANDSCAPE, wrapped.resources.configuration.orientation)
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        wrapped.getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(metrics)
        assertTrue(metrics.widthPixels > metrics.heightPixels)
        assertEquals("언어 선택", wrapped.getString(R.string.p_app_language))
    }
}
