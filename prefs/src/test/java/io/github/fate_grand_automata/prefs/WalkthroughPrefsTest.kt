package io.github.fate_grand_automata.prefs

import android.content.ContextWrapper
import android.content.SharedPreferences
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.WalkthroughView
import io.github.fate_grand_automata.prefs.core.key
import io.github.fate_grand_automata.prefs.core.walkthroughModeOf
import io.github.fate_grand_automata.prefs.core.walkthroughViewOf
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import kotlin.test.Test
import kotlin.test.assertEquals

// #958
class WalkthroughPrefsTest {
    @Test
    fun `defaults are 90++ first and the full chart`() {
        val prefs = PrefsCore(PrefMaker(WalkthroughMemoryPrefs()), ContextWrapper(null))
        assertEquals("top", prefs.walkthroughMode.get())
        assertEquals("chart", prefs.walkthroughView.get())
        assertEquals(WalkthroughMode.TopFirst, walkthroughModeOf(prefs.walkthroughMode.get()))
        assertEquals(WalkthroughView.Chart, walkthroughViewOf(prefs.walkthroughView.get()))
    }

    @Test
    fun `unknown stored values read as the defaults`() {
        val store = WalkthroughMemoryPrefs()
        store.data["walkthrough_mode"] = "garbage"
        store.data["walkthrough_view"] = ""
        val prefs = PrefsCore(PrefMaker(store), ContextWrapper(null))
        assertEquals(WalkthroughMode.TopFirst, walkthroughModeOf(prefs.walkthroughMode.get()))
        assertEquals(WalkthroughView.Chart, walkthroughViewOf(prefs.walkthroughView.get()))
    }

    @Test
    fun `stepwise and current round trip through the keys`() {
        val store = WalkthroughMemoryPrefs()
        val prefs = PrefsCore(PrefMaker(store), ContextWrapper(null))
        prefs.walkthroughMode.set(WalkthroughMode.Stepwise.key())
        prefs.walkthroughView.set(WalkthroughView.Current.key())
        assertEquals("step", store.data["walkthrough_mode"])
        assertEquals("current", store.data["walkthrough_view"])
        assertEquals(WalkthroughMode.Stepwise, walkthroughModeOf(prefs.walkthroughMode.get()))
        assertEquals(WalkthroughView.Current, walkthroughViewOf(prefs.walkthroughView.get()))
    }
}

private class WalkthroughMemoryPrefs : SharedPreferences {
    val data = mutableMapOf<String, Any?>()
    override fun getAll(): MutableMap<String, *> = data.toMutableMap()
    override fun getString(key: String?, defValue: String?) = data[key] as? String ?: defValue
    override fun getInt(key: String?, defValue: Int) = data[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long) = data[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float) = data[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean) = data[key] as? Boolean ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?) =
        (data[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun contains(key: String?) = data.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {}
    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {}
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val changes = mutableMapOf<String, Any?>()
        private var clear = false
        private fun put(key: String?, value: Any?): SharedPreferences.Editor {
            changes[checkNotNull(key)] = value
            return this
        }
        override fun putString(key: String?, value: String?) = put(key, value)
        override fun putStringSet(key: String?, values: MutableSet<String>?) = put(key, values?.toSet())
        override fun putInt(key: String?, value: Int) = put(key, value)
        override fun putLong(key: String?, value: Long) = put(key, value)
        override fun putFloat(key: String?, value: Float) = put(key, value)
        override fun putBoolean(key: String?, value: Boolean) = put(key, value)
        override fun remove(key: String?) = put(key, null)
        override fun clear(): SharedPreferences.Editor {
            clear = true
            return this
        }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            if (clear) data.clear()
            for ((key, value) in changes) if (value == null) data.remove(key) else data[key] = value
        }
    }
}
