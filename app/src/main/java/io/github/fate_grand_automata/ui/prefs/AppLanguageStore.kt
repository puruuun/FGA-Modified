package io.github.fate_grand_automata.ui.prefs

import android.app.LocaleManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import java.util.Locale

// #1062
object AppLanguageStore {
    private const val FILE = "fga_app_language"
    private const val KEY = "language"

    @Volatile
    private var prefs: SharedPreferences? = null

    private fun prefs(context: Context): SharedPreferences {
        prefs?.let { return it }
        val base = context.applicationContext ?: context
        return base.getSharedPreferences(FILE, Context.MODE_PRIVATE).also { prefs = it }
    }

    fun attach(context: Context) {
        prefs = (context.applicationContext ?: context).getSharedPreferences(FILE, Context.MODE_PRIVATE)
    }

    fun stored(): String? = prefs?.getString(KEY, null)

    fun save(language: String) {
        prefs?.edit()?.putString(KEY, language)?.apply()
    }

    private fun systemPerAppLanguage(context: Context): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
        val locale = context.getSystemService(LocaleManager::class.java)?.applicationLocales?.takeIf { !it.isEmpty }
            ?.get(0) ?: return null
        val language = resolveApplicationLanguage(locale)
        return language.takeIf { it != "en" || locale.language == "en" }
    }

    fun resolve(context: Context): String? {
        val store = prefs(context)
        systemPerAppLanguage(context)?.let {
            store.edit().putString(KEY, it).apply()
            return it
        }
        store.getString(KEY, null)?.let { return it }
        val fromAppCompat = AppCompatDelegate.getApplicationLocales().get(0)?.let(::resolveApplicationLanguage)
        if (fromAppCompat != null) {
            store.edit().putString(KEY, fromAppCompat).apply()
        }
        return fromAppCompat
    }

    fun localeFor(language: String): Locale = Locale.forLanguageTag(language)

    fun wrap(base: Context): Context {
        val language = resolve(base) ?: return base
        val locale = localeFor(language)
        val configuration = Configuration(base.resources.configuration)
        configuration.setLocales(LocaleList(locale))
        return base.createConfigurationContext(configuration)
    }
}
