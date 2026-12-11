package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.RouteEnemy
import io.github.fate_grand_automata.scripts.weekly.RouteMission
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import io.github.fate_grand_automata.scripts.weekly.WeeklyRouteSolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WeeklyAllowEventTest {
    private val enemy = listOf(RouteEnemy(10, 1, setOf(1)))
    private fun quest(type: String) =
        RouteQuest(1, 100, 100, "c", "s", "q", 10, type, "repeatLast", enemies = enemy, spotId = 1)

    private val mission = RouteMission(1, "m", 2, MissionKind.EnemyTraitAny, setOf(1))

    @Test fun `event quests are not planned by solve with the default argument`() {
        val plan = WeeklyRouteSolver.solve(listOf(mission), listOf(quest("event")), emptySet())
        assertTrue(plan.items.isEmpty())
        assertEquals(listOf(1), plan.manual.map { it.id })
        assertFalse(quest("event").repeatable(emptySet()))
    }

    @Test fun `event quests are planned when allowEvent is true and free quests always`() {
        val plan = WeeklyRouteSolver.solve(listOf(mission), listOf(quest("event")), emptySet(), allowEvent = true)
        assertEquals(listOf(1 to 2), plan.items.map { it.quest.id to it.count })
        assertTrue(quest("event").repeatable(emptySet(), allowEvent = true))
        assertTrue(quest("free").repeatable(emptySet()))
        assertFalse(quest("other").repeatable(emptySet(), allowEvent = true))
    }
}
