package io.github.fate_grand_automata.scripts.event

import io.github.fate_grand_automata.scripts.weekly.RouteQuest

object QuestEfficiency {
    private val level = Regex("""^(\d+)(\+*)$""")

    fun rank(recommendLv: String): Int {
        val m = level.matchEntire(recommendLv.trim()) ?: return -1
        val n = m.groupValues[1].toIntOrNull() ?: return -1
        return n * 10 + minOf(m.groupValues[2].length, 9)
    }

    val order: Comparator<RouteQuest> = Comparator { a, b ->
        compareValuesBy(
            a,
            b,
            { -rank(it.recommendLv) },
            { -it.bond },
            { it.ap },
            { it.spotId },
            { it.id },
        )
    }
}
