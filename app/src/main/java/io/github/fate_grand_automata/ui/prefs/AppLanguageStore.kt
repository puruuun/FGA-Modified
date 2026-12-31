package io.github.fate_grand_automata.ui.prefs

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

// #1062
object AppLanguageStore {
    private const val FILE = "fga_app_language"
    private const val KEY = "language"

    private lateinit var prefs: SharedPreferences
    private val selected = MutableStateFlow(Locale.ENGLISH)
    val language = selected.asStateFlow()

    fun attach(context: Context) {
        prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val saved = stored()
        if (saved == null) save(systemApplicationLanguage()) else selected.value = Locale.forLanguageTag(saved)
    }

    fun stored(): String? = prefs.getString(KEY, null)

    fun save(language: String) {
        prefs.edit().putString(KEY, language).apply()
        selected.value = Locale.forLanguageTag(language)
    }

    fun forActivity(base: Context): Context = localized(base, language.value)

    private fun localized(base: Context, locale: Locale): Context {
        val config = Configuration().apply { setLocale(locale) }
        val context = base.createConfigurationContext(config)
        if (context.resources.configuration.locales[0] == locale) return context
        config.setLocales(LocaleList(locale, Locale.US))
        return base.createConfigurationContext(config)
    }

    fun wrap(base: Context): Context = object : ContextWrapper(base) {
        @Volatile
        private var cached = localized(base, language.value)

        private fun current(): Context {
            val locale = language.value
            val context = cached
            if (context.resources.configuration.locales[0] == locale) return context
            return localized(baseContext, locale).also { cached = it }
        }

        override fun getResources(): Resources = current().resources

        override fun getAssets(): AssetManager = current().assets
    }
}
