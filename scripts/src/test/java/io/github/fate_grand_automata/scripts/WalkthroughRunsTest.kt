package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.EventFixtures.mission
import io.github.fate_grand_automata.scripts.event.MissionGates
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.event.WalkthroughRuns
import io.github.fate_grand_automata.scripts.event.WalkthroughState
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.NativeEventRouteSearch
import io.github.fate_grand_automata.scripts.weekly.RouteEnemy
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WalkthroughRunsTest {
    private fun quest(id: Int, ap: Int, lv: String, vararg traitPerEnemy: Int) = RouteQuest(
        id, 1, 1, "c", "s", "q$id", ap, "event", "repeatLast",
        enemies = traitPerEnemy.map { RouteEnemy(10, 1, setOf(it)) }, recommendLv = lv,
    )

    private fun kill(id: Int, target: Int, trait: Int, gates: MissionGates = MissionGates()) =
        mission(id, target, MissionKind.EnemyTraitAny, setOf(trait), gates)

    @Test fun `top first fills from the highest level down`() {
        val top = quest(1, 40, "90++", 1, 1)
        val low = quest(2, 40, "50", 1, 2)
        val a = kill(1, 10, 1)
        val b = kill(2, 4, 2)
        val r = WalkthroughRuns.runs(WalkthroughMode.TopFirst, listOf(a, b), WalkthroughState(0), listOf(low, top))
        assertEquals(listOf(1 to 5, 2 to 4), r.items.map { it.quest.id to it.count })
        assertTrue(r.unreachable.isEmpty())
    }

    @Test fun `top first uses a lower quest only for what the top quest does not progress`() {
        val top = quest(1, 40, "90++", 1)
        val low = quest(2, 40, "50", 1, 2)
        val a = kill(1, 6, 1)
        val b = kill(2, 2, 2)
        val r = WalkthroughRuns.runs(WalkthroughMode.TopFirst, listOf(a, b), WalkthroughState(0), listOf(low, top))
        assertEquals(listOf(1 to 6, 2 to 2), r.items.map { it.quest.id to it.count })
    }

    @Test fun `top first runs the top quest until its largest target is met`() {
        val top = quest(1, 40, "90++", 1, 1, 1)
        val targets = listOf(kill(1, 60, 1), kill(2, 30, 1))
        val r = WalkthroughRuns.runs(WalkthroughMode.TopFirst, targets, WalkthroughState(0), listOf(top))
        assertEquals(listOf(1 to 20), r.items.map { it.quest.id to it.count })
    }

    @Test fun `top first does not mutate the passed state`() {
        val s = WalkthroughState(0)
        val t = kill(1, 3, 1)
        WalkthroughRuns.runs(WalkthroughMode.TopFirst, listOf(t), s, listOf(quest(1, 40, "90", 1)))
        assertEquals(3, s.remaining(t))
    }

    @Test fun `top first finishes a chain through the same quest`() {
        val top = quest(1, 40, "90++", 1)
        val a = kill(1, 3, 1)
        val b = kill(2, 3, 1, MissionGates(missionIds = setOf(1)))
        val r = WalkthroughRuns.runs(WalkthroughMode.TopFirst, listOf(a, b), WalkthroughState(0), listOf(top))
        assertEquals(listOf(1 to 3), r.items.map { it.quest.id to it.count })
        assertTrue(r.unreachable.isEmpty())
    }

    @Test fun `stepwise finishes a chain with the later layer after the earlier`() {
        val q = quest(1, 40, "90", 1)
        val a = kill(1, 3, 1)
        val b = kill(2, 3, 1, MissionGates(missionIds = setOf(1)))
        val r = WalkthroughRuns.runs(WalkthroughMode.Stepwise, listOf(a, b), WalkthroughState(0), listOf(q))
        assertEquals(listOf(1 to 3), r.items.map { it.quest.id to it.count })
        assertNull(r.error)
        assertTrue(r.unreachable.isEmpty())
    }

    @Test fun `stepwise searches each unlocked layer with weighted costs and keeps the first layer on error`() {
        val first = kill(1, 3, 1)
        val next = kill(2, 5, 2, MissionGates(missionIds = setOf(1)))
        val requests = mutableListOf<List<Int>>()
        val search = NativeEventRouteSearch { input ->
            requests += input.drop(3)
            if (requests.size == 1) intArrayOf(input[0], 0, 2) else intArrayOf(input[0], 1)
        }
        val result = WalkthroughRuns.runs(
            WalkthroughMode.Stepwise,
            listOf(first, next),
            WalkthroughState(0),
            listOf(quest(11, 20, "50", 1, 1), quest(12, 40, "90", 2)),
            maxNodes = 37,
            search = search,
        )
        assertEquals(listOf(listOf(37, 3, 100020, 2), listOf(37, 5, 100040, 1)), requests)
        assertEquals(listOf(11 to 2), result.items.map { it.quest.id to it.count })
        assertEquals(listOf(next), result.unreachable)
        assertEquals("weekly solver node limit reached; no proven route", result.error)
    }

    @Test fun `stepwise minimises runs then AP`() {
        val shapes = listOf(
            listOf(intArrayOf(1, 1, 2), intArrayOf(1, 2, 2)),
            listOf(intArrayOf(1, 1, 1, 2), intArrayOf(2, 2, 1)),
            listOf(intArrayOf(1, 2), intArrayOf(1, 1, 1, 1, 2, 2, 2)),
        )
        for (shape in shapes) {
            for (aps in listOf(
                40 to 20,
                20 to 40,
                30 to 30,
            )) {
                for (t1 in 2..7 step 2) {
                    for (t2 in 1..6 step 3) {
                        val q1 = quest(1, aps.first, "90", *shape[0])
                        val q2 = quest(2, aps.second, "90", *shape[1])
                        val m1 = kill(1, t1, 1)
                        val m2 = kill(2, t2, 2)
                        fun cover(n1: Int, n2: Int, trait: Int, t: Int) =
                            n1 * shape[0].count { it == trait } + n2 * shape[1].count { it == trait } >= t
                        var best: Pair<Int, Int>? = null
                        for (n1 in 0..20) {
                            for (n2 in 0..20) {
                                if (!cover(n1, n2, 1, t1) || !cover(n1, n2, 2, t2)) continue
                                val cand = (n1 + n2) to (n1 * aps.first + n2 * aps.second)
                                if (best == null ||
                                    cand.first < best.first ||
                                    (cand.first == best.first && cand.second < best.second)
                                ) {
                                    best =
                                        cand
                                }
                            }
                        }
                        val r = WalkthroughRuns.runs(
                            WalkthroughMode.Stepwise,
                            listOf(m1, m2),
                            WalkthroughState(0),
                            listOf(q1, q2),
                        )
                        assertEquals(
                            best,
                            r.items.sumOf { it.count } to r.items.sumOf { it.count * it.quest.ap },
                            "$shape $aps $t1 $t2",
                        )
                    }
                }
            }
        }
    }

    @Test fun `unprogressable target is unreachable`() {
        val q = quest(1, 40, "90", 1)
        val t = kill(5, 2, 9)
        for (mode in WalkthroughMode.values()) {
            val r = WalkthroughRuns.runs(mode, listOf(t), WalkthroughState(0), listOf(q))
            assertTrue(r.items.isEmpty())
            assertEquals(listOf(5), r.unreachable.map { it.id })
        }
    }

    @Test fun `items are in efficiency order`() {
        val q1 = quest(1, 40, "50", 1)
        val q2 = quest(2, 40, "90+", 2)
        val targets = listOf(kill(1, 2, 1), kill(2, 2, 2))
        for (mode in WalkthroughMode.values()) {
            val r = WalkthroughRuns.runs(mode, targets, WalkthroughState(0), listOf(q1, q2))
            assertEquals(listOf(2, 1), r.items.map { it.quest.id })
        }
    }

    @Test fun `stepwise over the solver limit still returns runs`() {
        val q = quest(1, 40, "90", 1, 1, 1)
        val t = kill(1, 1200, 1)
        val r = WalkthroughRuns.runs(WalkthroughMode.Stepwise, listOf(t), WalkthroughState(0), listOf(q))
        assertNull(r.error)
        assertEquals(listOf(1 to 400), r.items.map { it.quest.id to it.count })
        assertTrue(r.unreachable.isEmpty())
    }
}
