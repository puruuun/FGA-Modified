package io.github.fate_grand_automata

import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.runner.ScriptRunnerService
import io.github.fate_grand_automata.ui.prefs.AppLanguageStore
import io.github.fate_grand_automata.ui.prefs.LanguagePref
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertSame

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class AppLanguageStoreTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var previousLocale: Locale

    @Before
    fun setUp() {
        previousLocale = Locale.getDefault()
        AppLanguageStore.attach(context)
        context.getSharedPreferences("fga_app_language", Context.MODE_PRIVATE).edit().clear().commit()
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
    }

    @After
    fun tearDown() {
        Locale.setDefault(previousLocale)
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
    }

    private fun appLanguageLabel(base: Context) = AppLanguageStore.wrap(base, 32).getString(R.string.p_app_language)

    @Test
    fun `stored Korean wins over a Simplified Chinese system locale for the application context`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        LanguagePref().set("ko")
        assertEquals("언어 선택", appLanguageLabel(context))
    }

    @Test
    fun `stored Korean reaches the script runner service context`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        LanguagePref().set("ko")
        val service = Robolectric.buildService(ScriptRunnerService::class.java).get()
        assertEquals("언어 선택", service.getString(R.string.p_app_language))
    }

    @Test
    fun `ja en zh-CN and zh-TW stored choices map to their resource folders`() {
        Locale.setDefault(Locale.KOREAN)
        for ((key, expected) in mapOf(
            "ja" to "アプリ言語",
            "en" to "App Language",
            "zh-CN" to "语言",
            "zh-TW" to "應用程式語言",
        )) {
            LanguagePref().set(key)
            assertEquals(expected, appLanguageLabel(context), key)
        }
    }

    @Test
    fun `an existing AppCompat choice is migrated when the own store is empty`() {
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("ja"))
        assertEquals(null, AppLanguageStore.stored())
        assertEquals("アプリ言語", appLanguageLabel(context))
        assertEquals("ja", AppLanguageStore.stored())
        assertEquals("ja", LanguagePref().get())
    }

    @Test
    fun `nothing stored and no AppCompat choice leaves the context unchanged`() {
        assertSame(context, AppLanguageStore.wrap(context, 32))
    }

    @Test
    fun `Android 13 and newer leave the context to the per-app locale of the system`() {
        LanguagePref().set("ko")
        assertSame(context, AppLanguageStore.wrap(context, 33))
    }
}
