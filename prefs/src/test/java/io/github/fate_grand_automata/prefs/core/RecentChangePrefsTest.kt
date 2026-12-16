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

class RecentChangeItemsPrefsTest {
    @Test
    fun `an unset item list reads as the default`() {
        val prefs = RecentChangePrefsCore(PrefMaker(InMemorySharedPreferences()))

        assertThat(RecentChangePrefsCore.decodeItems(prefs.items.get())).isEqualTo(null)
    }

    @Test
    fun `an item list keeps its order and drops repeats`() {
        val raw = RecentChangePrefsCore.encodeItems(listOf("2", "100", "2", "4001"))

        assertThat(RecentChangePrefsCore.decodeItems(raw)).isEqualTo(listOf("2", "100", "4001"))
    }

    @Test
    fun `an empty selection is kept and does not read as the default`() {
        val raw = RecentChangePrefsCore.encodeItems(emptyList())

        assertThat(RecentChangePrefsCore.decodeItems(raw)).isEqualTo(emptyList<String>())
    }

    @Test
    fun `the event server defaults to KR and unknown values read as KR`() {
        val prefs = RecentChangePrefsCore(PrefMaker(InMemorySharedPreferences()))

        assertThat(RecentChangePrefsCore.eventServers(prefs.eventServer.get())).isEqualTo(listOf("KR"))
        assertThat(RecentChangePrefsCore.eventServers("x")).isEqualTo(listOf("KR"))
        assertThat(RecentChangePrefsCore.eventServers("JP")).isEqualTo(listOf("JP"))
        assertThat(RecentChangePrefsCore.eventServers("BOTH")).isEqualTo(listOf("KR", "JP"))
    }
}
