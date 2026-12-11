package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.RouteEnemy
import io.github.fate_grand_automata.scripts.weekly.RouteMission
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import io.github.fate_grand_automata.scripts.weekly.WeeklyRouteSolver
import kotlin.test.Test
import kotlin.test.assertEquals

class WeeklyRouteSolverCostTest {
    private fun quest(id: Int, ap: Int, enemies: Int) = RouteQuest(
        id, 100, 100, "c", "s", "q$id", ap, "free", "repeatLast",
        enemies = List(enemies) { RouteEnemy(10, 1, setOf(1)) }
    )

    private val mission = listOf(RouteMission(1, "m", 4, MissionKind.EnemyTraitAny, setOf(1)))
    private val quests = listOf(quest(1, 40, 2), quest(2, 15, 1))

    @Test fun `run cost prefers fewer runs over cheaper AP`() {
        val byRuns = WeeklyRouteSolver.solve(mission, quests, emptySet(), cost = { 1000 + it.ap })
        assertEquals(listOf(1 to 2), byRuns.items.map { it.quest.id to it.count })
        assertEquals(2, byRuns.items.sumOf { it.count })
        val byAp = WeeklyRouteSolver.solve(mission, quests, emptySet())
        assertEquals(listOf(2 to 4), byAp.items.map { it.quest.id to it.count })
    }


    @Test fun `dominance filter uses the supplied cost`() {
        val q = listOf(quest(1, 40, 2), quest(2, 20, 2))
        val plan = WeeklyRouteSolver.solve(mission, q, emptySet(), cost = { 100 - it.ap })
        assertEquals(listOf(1 to 2), plan.items.map { it.quest.id to it.count })
    }
}
