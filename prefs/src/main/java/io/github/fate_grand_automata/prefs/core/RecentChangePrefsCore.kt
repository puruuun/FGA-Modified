package io.github.fate_grand_automata.prefs.core

class RecentChangePrefsCore(maker: PrefMaker) {
    val periodDays = maker.int("home_recent_change_days", DEFAULT)

    companion object {
        const val DEFAULT = 7
        val choices = listOf(1, 7, 30)
        fun normalize(value: Int) = value.takeIf { it in choices } ?: DEFAULT
    }
}
