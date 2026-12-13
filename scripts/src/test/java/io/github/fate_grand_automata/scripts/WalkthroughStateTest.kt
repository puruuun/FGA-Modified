package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.EventFixtures.mission
import io.github.fate_grand_automata.scripts.event.EventProgress
import io.github.fate_grand_automata.scripts.event.MissionGates
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.event.PartyNote
import io.github.fate_grand_automata.scripts.event.PartyNoteKind
import io.github.fate_grand_automata.scripts.weekly.RouteEnemy
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import kotlin.test.Test
import io.github.fate_grand_automata.scripts.event.WalkthroughState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WalkthroughStateTest {
    private fun quest(id: Int, vararg traitPerEnemy: Int) = RouteQuest(
        id, 1, 1, "c", "s", "q$id", 40, "event", "repeatLast",
        enemies = traitPerEnemy.map { RouteEnemy(10, 1, setOf(it)) }
    )

    private fun kill(
        id: Int,
        target: Int,
        trait: Int,
        gates: MissionGates = MissionGates(),
        endedAt: Long = Long.MAX_VALUE
    ) =
        mission(id, target, MissionKind.EnemyTraitAny, setOf(trait), gates, endedAt)

    @Test fun `a chained mission counts kills made before it opens`() {
        val a = kill(1, 3, 1)
        val b = kill(2, 3, 1, MissionGates(missionIds = setOf(1)))
        val list = listOf(a, b)
        val s = WalkthroughState(0)
        s.apply(quest(10, 1), 2, list)
        assertEquals(1, s.remaining(a))
        assertEquals(1, s.remaining(b))
        s.apply(quest(10, 1), 1, list)
        assertTrue(1 in s.done)
        assertTrue(2 in s.done)
    }

    @Test fun `a mission already met when it opens is done without runs`() {
        val a = kill(1, 3, 1)
        val b = kill(2, 2, 1, MissionGates(missionIds = setOf(1)))
        val s = WalkthroughState(0)
        s.apply(quest(10, 1), 3, listOf(a, b))
        assertTrue(1 in s.done && 2 in s.done)
        assertEquals(0, s.remaining(b))
    }

    @Test fun `two missions that share a detail id read the same counter`() {
        val a = kill(1, 3, 1).copy(detailId = 500)
        val b = kill(2, 5, 1).copy(detailId = 500)
        val s = WalkthroughState(0)
        s.apply(quest(10, 1), 3, listOf(a, b))
        assertEquals(0, s.remaining(a))
        assertEquals(2, s.remaining(b))
        assertEquals(3, s.counters[500])
    }

    @Test fun `party condition clears count only after the mission opens`() {
        val m = EventFixtures.mission(
            1,
            2,
            MissionKind.QuestClear,
            gates = MissionGates(questIds = setOf(77)),
            detailId = 500
        )
            .copy(partyNote = PartyNote(PartyNoteKind.Servant, setOf(1)))
        val s = WalkthroughState(0)
        s.apply(quest(10, 1), 3, listOf(m))
        assertEquals(2, s.remaining(m))
        s.apply(quest(77), 1, listOf(m))
        assertEquals(2, s.remaining(m))
        s.apply(quest(10, 1), 2, listOf(m))
        assertTrue(1 in s.done)
    }

    @Test fun `80476 party condition missions are not done before they open`() {
        val input = WalkFixtures.input80476
        val s = WalkFixtures.fresh(input)
        val ml = input.missions.missions
        input.story.filter { it.quest.id in 94097601..94097604 }.forEach { st ->
            s.apply(
                st.enemies
                    ?: RouteQuest(st.quest.id, 0, 0, "", "", "", 0, "event", "close", enemyDataAvailable = false),
                1,
                ml
            )
        }
        input.free.forEach { s.apply(it, 3, ml) }
        for (id in 80476092..80476094) {
            val m = ml.first { it.id == id }
            assertFalse(id in s.done)
            assertEquals(m.route.target, s.remaining(m))
        }
    }

    @Test fun `a mission closed at the clock is not done`() {
        val m = kill(1, 3, 1, endedAt = 100)
        val s = WalkthroughState(100)
        s.apply(quest(10, 1), 3, listOf(m))
        assertFalse(1 in s.done)
    }

    @Test fun `a mission with a future date is done only once it opens`() {
        val m = kill(1, 3, 1, MissionGates(openAt = 500))
        val s = WalkthroughState(100)
        s.apply(quest(10, 1), 3, listOf(m))
        assertFalse(1 in s.done)
        s.clock = 500
        s.settle(listOf(m))
        assertTrue(1 in s.done)
    }

    @Test fun `a quest clear gate opens a mission after the clear`() {
        val m = kill(1, 2, 1, MissionGates(questIds = setOf(77)))
        val s = WalkthroughState(0)
        s.apply(quest(10, 1), 2, listOf(m))
        assertFalse(1 in s.done)
        s.apply(quest(77), 1, listOf(m))
        assertTrue(1 in s.done)
    }

    @Test fun `a gate on a quest outside the tracked set does not block`() {
        val m = kill(1, 2, 1, MissionGates(questIds = setOf(1000822)))
        val s = WalkthroughState(0, tracked = setOf(77))
        s.apply(quest(10, 1), 2, listOf(m))
        assertTrue(1 in s.done)
    }

    @Test fun `from seeds done missions and progress from account data`() {
        val missions = EventFixtures.kr80476
        val first = missions.missions.first { it.detailId != null && it.route.target > 1 }
        val progress = EventProgress(
            missionStates = mapOf(80476001 to 4),
            conditionProgress = mapOf(first.detailId!! to 1),
            questClears = mapOf(94097602 to 2)
        )
        val s = WalkthroughState.from(progress, missions, 5)
        assertTrue(80476001 in s.done)
        assertEquals(2, s.cleared[94097602])
        assertEquals(first.route.target - 1, s.remaining(first))
        assertEquals(5, s.clock)
    }

    @Test fun `from without progress is empty`() {
        val s = WalkthroughState.from(null, EventFixtures.kr80476, 9)
        assertTrue(s.done.isEmpty() && s.cleared.isEmpty() && s.counters.isEmpty())
    }
}
