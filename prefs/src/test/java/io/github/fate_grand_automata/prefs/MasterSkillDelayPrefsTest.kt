package io.github.fate_grand_automata.prefs

import android.content.ContextWrapper
import android.content.SharedPreferences
import io.github.fate_grand_automata.prefs.core.CompletedRunsHolder
import io.github.fate_grand_automata.prefs.core.MASTER_SKILL_DELAY_DEFAULT_MS
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.masterSkillDelayOf
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class MasterSkillDelayPrefsTest {
    @Test
    fun `default is 1000 ms and maps to a Duration`() {
        assertEquals(1000, MASTER_SKILL_DELAY_DEFAULT_MS)
        assertEquals(1000.milliseconds, masterSkillDelayOf(MASTER_SKILL_DELAY_DEFAULT_MS))
        assertEquals(750.milliseconds, masterSkillDelayOf(750))
    }

    @Test
    fun `stored values outside 300 to 3000 ms are clamped when read`() {
        assertEquals(300.milliseconds, masterSkillDelayOf(300))
        assertEquals(3000.milliseconds, masterSkillDelayOf(3000))
        assertEquals(300.milliseconds, masterSkillDelayOf(0))
        assertEquals(300.milliseconds, masterSkillDelayOf(-500))
        assertEquals(3000.milliseconds, masterSkillDelayOf(60000))
    }

    @Test
    fun `PreferencesImpl reads the 1000 ms default and clamps stored values`() {
        assertEquals(1000.milliseconds, createFixture().preferences.masterSkillDelay)
        assertEquals(300.milliseconds, createFixture(mapOf(CURRENT_KEY to 0)).preferences.masterSkillDelay)
        assertEquals(3000.milliseconds, createFixture(mapOf(CURRENT_KEY to 60000)).preferences.masterSkillDelay)
        assertEquals(700.milliseconds, createFixture(mapOf(CURRENT_KEY to 700)).preferences.masterSkillDelay)
    }

    @Test
    fun `migration copies legacy master_skill_menu_delay once and deletes the old key`() {
        val fixture = createFixture(mapOf(LEGACY_KEY to 800))

        assertEquals(800.milliseconds, fixture.preferences.masterSkillDelay)
        assertEquals(800, fixture.values[CURRENT_KEY])
        assertFalse(LEGACY_KEY in fixture.values)
        assertEquals(true, fixture.values[MIGRATED_KEY])

        fixture.values[LEGACY_KEY] = 2400
        fixture.values[CURRENT_KEY] = 1200
        val secondInit = createFixture(fixture.values)

        assertEquals(1200.milliseconds, secondInit.preferences.masterSkillDelay)
        assertEquals(2400, secondInit.values[LEGACY_KEY])
    }

    @Test
    fun `migration clamps out-of-range legacy value`() {
        val low = createFixture(mapOf(LEGACY_KEY to 50))
        assertEquals(300.milliseconds, low.preferences.masterSkillDelay)
        assertEquals(300, low.values[CURRENT_KEY])
        assertFalse(LEGACY_KEY in low.values)

        val high = createFixture(mapOf(LEGACY_KEY to 9000))
        assertEquals(3000.milliseconds, high.preferences.masterSkillDelay)
        assertEquals(3000, high.values[CURRENT_KEY])
        assertFalse(LEGACY_KEY in high.values)
    }

    @Test
    fun `migration keeps existing master_skill_delay when both keys are present`() {
        val fixture = createFixture(
            mapOf(
                LEGACY_KEY to 1800,
                CURRENT_KEY to 900,
            ),
        )

        assertEquals(900.milliseconds, fixture.preferences.masterSkillDelay)
        assertEquals(900, fixture.values[CURRENT_KEY])
        assertFalse(LEGACY_KEY in fixture.values)
        assertTrue(fixture.values[MIGRATED_KEY] == true)
    }

    @Test
    fun `migration leaves default 1000 ms untouched when legacy key was never set`() {
        val fixture = createFixture()

        assertEquals(1000.milliseconds, fixture.preferences.masterSkillDelay)
        assertFalse(CURRENT_KEY in fixture.values)
        assertTrue(fixture.values[MIGRATED_KEY] == true)
    }

    private class Fixture(val values: MutableMap<String, Any>, val preferences: PreferencesImpl)

    private fun createFixture(initial: Map<String, Any> = emptyMap()): Fixture {
        val values = initial.toMutableMap()
        val editor = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "putInt", "putBoolean", "putString", "putLong", "putFloat", "putStringSet" -> {
                    val key = args[0] as String
                    val value = args[1]
                    if (value == null) values.remove(key) else values[key] = value
                    proxy
                }

                "remove" -> {
                    values.remove(args[0] as String)
                    proxy
                }

                "clear" -> {
                    values.clear()
                    proxy
                }

                "commit" -> true

                "apply" -> Unit

                else -> proxy
            }
        }
        val store = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getInt" -> values[args[0] as String] as? Int ?: args[1]
                "getBoolean" -> values[args[0] as String] as? Boolean ?: args[1]
                "getString" -> values[args[0] as String] as? String ?: args[1]
                "getStringSet" -> values[args[0] as String] as? Set<*> ?: args[1]
                "getLong" -> values[args[0] as String] as? Long ?: args[1]
                "getFloat" -> values[args[0] as String] as? Float ?: args[1]
                "contains" -> values.containsKey(args[0] as String)
                "edit" -> editor
                "registerOnSharedPreferenceChangeListener", "unregisterOnSharedPreferenceChangeListener" -> Unit
                else -> throw UnsupportedOperationException(method.name)
            }
        } as SharedPreferences
        val prefs = PrefsCore(PrefMaker(store), ContextWrapper(null))
        return Fixture(values, PreferencesImpl(prefs, CompletedRunsHolder()))
    }

    private companion object {
        const val LEGACY_KEY = "master_skill_menu_delay"
        const val CURRENT_KEY = "master_skill_delay"
        const val MIGRATED_KEY = "master_skill_delay_migrated"
    }
}
