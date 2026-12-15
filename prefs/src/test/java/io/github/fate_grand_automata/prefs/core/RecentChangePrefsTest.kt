package io.github.fate_grand_automata.prefs.core

import assertk.assertThat
import assertk.assertions.isEqualTo
import org.junit.jupiter.api.Test

class RecentChangePrefsTest {
    @Test
    fun `the period defaults to seven days`() {
        val prefs = RecentChangePrefsCore(PrefMaker(InMemorySharedPreferences()))

        assertThat(prefs.periodDays.get()).isEqualTo(7)
        assertThat(RecentChangePrefsCore.normalize(prefs.periodDays.get())).isEqualTo(7)
    }

    @Test
    fun `the normalizer keeps one seven and thirty days and maps every other value to seven`() {
        assertThat(RecentChangePrefsCore.choices).isEqualTo(listOf(1, 7, 30))
        listOf(1, 7, 30).forEach { assertThat(RecentChangePrefsCore.normalize(it)).isEqualTo(it) }
        listOf(0, -1, 2, 14, 31, 35, Int.MAX_VALUE).forEach {
            assertThat(RecentChangePrefsCore.normalize(it)).isEqualTo(7)
        }
    }

    @Test
    fun `a stored value outside the choices reads as seven through the normalizer`() {
        val shared = InMemorySharedPreferences()
        val prefs = RecentChangePrefsCore(PrefMaker(shared))

        shared.edit().putInt("home_recent_change_days", 30).apply()
        assertThat(RecentChangePrefsCore.normalize(prefs.periodDays.get())).isEqualTo(30)

        shared.edit().putInt("home_recent_change_days", 3).apply()
        assertThat(RecentChangePrefsCore.normalize(prefs.periodDays.get())).isEqualTo(7)
    }
}
