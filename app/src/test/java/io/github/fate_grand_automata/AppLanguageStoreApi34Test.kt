package io.github.fate_grand_automata

import android.app.Activity
import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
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
    fun `system per-app locale wins over the stored value and is saved`() {
        LanguagePref().set("ko")
        setSystemPerAppLocale("ja")
        assertEquals("アプリ言語", AppLanguageStore.wrap(context).getString(R.string.p_app_language))
        assertEquals("ja", AppLanguageStore.stored())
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
