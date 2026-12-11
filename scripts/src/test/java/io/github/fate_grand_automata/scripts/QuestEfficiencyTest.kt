package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.event.QuestEfficiency
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QuestEfficiencyTest {
    private fun q(id: Int, lv: String, bond: Int = 0, ap: Int = 40, spot: Int = 0) =
        RouteQuest(id, 1, 1, "c", "s", "q", ap, "event", "repeatLast", recommendLv = lv, bond = bond, spotId = spot)

    @Test fun `rank orders 90++ 90+ 90 and numbers`() {
        val ranks = listOf("90++", "90+", "90", "80", "15", "", "x").map { QuestEfficiency.rank(it) }
        assertEquals(ranks.sortedDescending(), ranks)
        assertEquals(5, ranks.take(5).toSet().size)
        assertTrue(QuestEfficiency.rank("x") < QuestEfficiency.rank("15"))
        assertEquals(QuestEfficiency.rank(""), QuestEfficiency.rank("x"))
    }

    @Test fun `order breaks a level tie by bond then AP`() {
        val list = listOf(
            q(1, "90+", bond = 100, ap = 40),
            q(2, "90+", bond = 200, ap = 40),
            q(3, "90+", bond = 200, ap = 30),
            q(4, "90++", bond = 1),
            q(5, "80", bond = 999),
            q(6, "90+", bond = 200, ap = 30, spot = -1),
        )
        assertEquals(listOf(4, 6, 3, 2, 1, 5), list.sortedWith(QuestEfficiency.order).map { it.id })
    }
}
