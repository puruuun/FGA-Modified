package io.github.fate_grand_automata.ui.battle_config_list

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.prefs.core.PrefMaker
import kotlinx.coroutines.flow.MutableStateFlow
import javax.inject.Inject
import javax.inject.Singleton

class AutoSkillListPrefsCore(maker: PrefMaker) {
    val sort = maker.string(SORT_KEY, ConfigSort.Name.key)

    companion object {
        const val SORT_KEY = "auto_skill_list_sort"

        fun fromContext(context: Context) = AutoSkillListPrefsCore(
            PrefMaker(context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE)),
        )
    }
}

@Singleton
class AutoSkillListState internal constructor(private val prefs: AutoSkillListPrefsCore) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(AutoSkillListPrefsCore.fromContext(context))

    internal val selectedId = MutableStateFlow<String?>(null)
    internal val serverChip = MutableStateFlow<String?>(null)
    internal val sort = MutableStateFlow(ConfigSort.fromKey(prefs.sort.get()))

    fun select(id: String?) {
        selectedId.value = id
    }

    internal fun setServerChip(key: String?) {
        serverChip.value = key
    }

    internal fun setSort(sort: ConfigSort) {
        prefs.sort.set(sort.key)
        this.sort.value = sort
    }
}
