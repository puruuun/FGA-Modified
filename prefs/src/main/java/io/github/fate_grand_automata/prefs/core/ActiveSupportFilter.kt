package io.github.fate_grand_automata.prefs.core

import android.content.SharedPreferences
import io.github.fate_grand_automata.prefs.import

enum class SupportFilterStatus {
    Loading,
    Ready,
    Unavailable,
}

class ActiveSupportFilter internal constructor(val server: SupportFilterServer, private val file: SharedPreferences) {
    private val maker = PrefMaker(file)
    val conditions = SupportPrefsCore(maker)
    val enabled = maker.bool("support_filter_on")
    val source = maker.enum("support_filter_source", SupportFilterSource.None)
    val sourceName = maker.string("support_filter_source_name")

    internal fun seed(prefs: PrefsCore) {
        if (file.getBoolean("initialized", false)) return
        val editor = file.edit()
        editor.import(prefs.activeSupportFilterFile.all)
        editor.putBoolean(enabled.key, prefs.supportFilterOn.get())
        editor.putString(source.key, prefs.supportFilterSource.get().name)
        editor.putString(sourceName.key, prefs.supportFilterSourceName.get())
        check(editor.putBoolean("initialized", true).commit())
    }

    fun load(from: SupportPrefsCore, kind: SupportFilterSource, name: String) {
        conditions.copyConditionsFrom(from, withDisplayedAscensions = kind == SupportFilterSource.Profile)
        sourceName.set(name)
        source.set(kind)
    }

    fun watch(onChange: (Boolean) -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key != source.key && key != sourceName.key) onChange(key == null || key == enabled.key)
        }
        file.registerOnSharedPreferenceChangeListener(listener)
        return { file.unregisterOnSharedPreferenceChangeListener(listener) }
    }
}
