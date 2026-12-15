package io.github.fate_grand_automata.ui.battle_config_list

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.prefs.core.PrefMaker
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [32])
class AutoSkillListStateTest {
    private val sharedPrefs by lazy {
        ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("list_state", Context.MODE_PRIVATE)
    }

    @Before
    fun clear() {
        sharedPrefs.edit().clear().commit()
    }

    private fun state() = AutoSkillListState(AutoSkillListPrefsCore(PrefMaker(sharedPrefs)))

    @Test
    fun `the initial sort is by name`() {
        assertThat(state().sort.value).isEqualTo(ConfigSort.Name)
    }

    @Test
    fun `a chosen sort is stored and read back by a new state`() {
        state().setSort(ConfigSort.Frequent)

        assertThat(sharedPrefs.getString(AutoSkillListPrefsCore.SORT_KEY, null)).isEqualTo("frequent")
        assertThat(state().sort.value).isEqualTo(ConfigSort.Frequent)
    }

    @Test
    fun `an unreadable stored sort falls back to name`() {
        sharedPrefs.edit().putString(AutoSkillListPrefsCore.SORT_KEY, "garbage").commit()

        assertThat(state().sort.value).isEqualTo(ConfigSort.Name)
    }

    @Test
    fun `selection and chip are kept by the state object`() {
        val state = state()
        state.select("a")
        state.setServerChip("jp")

        assertThat(state.selectedId.value).isEqualTo("a")
        assertThat(state.serverChip.value).isEqualTo("jp")
    }
}
