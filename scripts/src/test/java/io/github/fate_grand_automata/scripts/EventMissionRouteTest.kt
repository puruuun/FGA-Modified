package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.EventFixtures.DAY
import io.github.fate_grand_automata.scripts.EventFixtures.START_80476
import io.github.fate_grand_automata.scripts.EventFixtures.START_80534
import io.github.fate_grand_automata.scripts.EventFixtures.mission
import io.github.fate_grand_automata.scripts.EventFixtures.missionsOf
import io.github.fate_grand_automata.scripts.EventFixtures.quest
import io.github.fate_grand_automata.scripts.EventFixtures.questsOf
import io.github.fate_grand_automata.scripts.EventFixtures.text
import io.github.fate_grand_automata.scripts.event.EventEnemies
import io.github.fate_grand_automata.scripts.event.EventMissionParser
import io.github.fate_grand_automata.scripts.event.EventMissionRoute
import io.github.fate_grand_automata.scripts.event.EventMissions
import io.github.fate_grand_automata.scripts.event.EventProgress
import io.github.fate_grand_automata.scripts.event.EventQuests
import io.github.fate_grand_automata.scripts.event.EventRoutePlan
import io.github.fate_grand_automata.scripts.event.MissionGates
import io.github.fate_grand_automata.scripts.event.NoPhaseQuest
import io.github.fate_grand_automata.scripts.event.WaitReason
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EventMissionRouteTest {
    private val kr = EventFixtures.kr80476
    private val mid = START_80476 + 10 * DAY
    private val late = 1772700000L
    private val noReason = "no open quest counts for it"

    private fun plan69(progress: EventProgress?, now: Long = mid, missions: EventMissions = kr) =
        EventMissionRoute.plan(missions, EventFixtures.quests9169(mid), EventFixtures.enemyTexts9169, progress, now)

    private fun openProgress(details: Map<Int, Int> = emptyMap()) = EventProgress(
        missionStates = kr.missions.flatMap { it.gates.missionIds }.associateWith { 4 },
        conditionProgress = details,
        questClears = (
            kr.missions.flatMap {
                it.gates.questIds
            } + EventFixtures.enemyTexts9169.keys
            ).associateWith { 1 },
    )

    private fun waitingIds(p: EventRoutePlan) = p.waiting.map { it.mission.id }
    private fun manualIds(p: EventRoutePlan) = p.manual.map { it.mission.id }

    @Test fun `date gated mission is waiting with its open time`() {
        val p = plan69(null, START_80476 + 3600)
        val w = p.waiting.single { it.mission.id == 80476003 }
        assertEquals(listOf<WaitReason>(WaitReason.Date(1770951600L)), w.reasons)
        assertFalse(80476003 in manualIds(p))
    }

    @Test fun `mission gated by a prerequisite mission waits until that mission is done`() {
        val now = START_80476 + 3600
        val blocked = plan69(EventProgress(), now)
        assertEquals(
            listOf<WaitReason>(WaitReason.Missions(setOf(80476001))),
            blocked.waiting.single { it.mission.id == 80476002 }.reasons,
        )
        val open = plan69(EventProgress(missionStates = mapOf(80476001 to 4)), now)
        assertFalse(80476002 in waitingIds(open))
        assertEquals(noReason, open.manual.single { it.mission.id == 80476002 }.reason)
        assertEquals(1, open.doneCount)
        assertFalse(80476001 in waitingIds(open) || 80476001 in manualIds(open))
    }

    @Test fun `mission gated by a story quest waits until that quest is cleared`() {
        val m = kr.missions.first { it.gates.questIds.isNotEmpty() }
        val blocked = plan69(EventProgress(), late)
        assertTrue(blocked.remaining.getValue(m.id) > 0)
        assertTrue(
            blocked.waiting.single {
                it.mission.id == m.id
            }.reasons.contains(WaitReason.Quests(m.gates.questIds)),
        )
        val cleared = plan69(
            EventProgress(
                missionStates = m.gates.missionIds.associateWith { 4 },
                questClears = m.gates.questIds.associateWith { 1 },
            ),
            late,
        )
        assertFalse(m.id in waitingIds(cleared))
    }

    @Test fun `quest locked by questClear opens when that quest is cleared`() {
        val locked = plan69(EventProgress())
        val l = locked.lockedQuests.single { it.quest.quest.id == 94097714 }
        assertEquals(listOf("quest 94097625 not cleared"), l.reasons)
        val open = plan69(EventProgress(questClears = mapOf(94097625 to 1)))
        assertTrue(open.lockedQuests.none { it.quest.quest.id in setOf(94097714, 94097715) })
    }

    @Test fun `quest locked by commonRelease opens once itself cleared`() {
        val locked = plan69(EventProgress())
        assertEquals(
            listOf("story progress needed"),
            locked.lockedQuests.single {
                it.quest.quest.id == 94097701
            }.reasons,
        )
        assertEquals(15, locked.lockedQuests.size)
        val open = plan69(EventProgress(questClears = mapOf(94097701 to 1)))
        assertTrue(open.lockedQuests.none { it.quest.quest.id == 94097701 })
        assertEquals(14, open.lockedQuests.size)
    }

    @Test fun `quest gated by eventMissionAchieve opens when that mission is achieved`() {
        val k = EventFixtures.kr80534
        val quests = EventFixtures.quests9192(START_80534 + 10 * DAY)
        val now = START_80534 + 10 * DAY
        fun plan(progress: EventProgress) = EventMissionRoute.plan(k, quests, emptyMap(), progress, now)
        val blocked = plan(EventProgress())
        assertEquals(
            listOf("quest 94143707 not cleared", "mission 80534206 not achieved"),
            blocked.lockedQuests.single { it.quest.quest.id == 94143911 }.reasons,
        )
        assertEquals(
            listOf("quest 94143705 not cleared"),
            blocked.lockedQuests.single { it.quest.quest.id == 94143909 }.reasons,
        )
        val achieved = plan(EventProgress(missionStates = mapOf(80534206 to 5)))
        assertEquals(
            listOf("quest 94143707 not cleared"),
            achieved.lockedQuests.single { it.quest.quest.id == 94143911 }.reasons,
        )
        val open = plan(EventProgress(questClears = mapOf(94143707 to 1)))
        assertTrue(open.lockedQuests.none { it.quest.quest.id == 94143911 })
    }

    @Test fun `closed missions are listed as closed and not waiting or manual`() {
        val now = 1772722799L
        val p = plan69(null, now)
        val expected = kr.missions.filter { it.endedAt <= now }.map { it.id }
        assertTrue(expected.isNotEmpty())
        assertEquals(expected, p.closed.map { it.id })
        assertTrue(p.waiting.none { it.mission.id in expected })
        assertTrue(p.manual.none { it.mission.id in expected })
        assertTrue(p.items.isEmpty())
    }

    @Test fun `without account state only date gates apply and remaining is full`() {
        val now = START_80476 + 2 * DAY
        val p = plan69(null, now)
        assertTrue(p.noAccountState)
        assertEquals(0, p.doneCount)
        assertEquals(100, p.totalCount)
        assertTrue(p.waiting.isNotEmpty())
        assertTrue(p.waiting.all { w -> w.reasons.all { it is WaitReason.Date } })
        assertTrue(p.waiting.all { it.mission.gates.openAt!! > now })
        assertTrue(kr.missions.filter { (it.gates.openAt ?: 0) <= now }.none { it.id in waitingIds(p) })
        assertEquals(kr.missions.associate { it.id to it.route.target }, p.remaining)
        assertTrue(p.lockedQuests.isEmpty())
        assertTrue(p.items.isNotEmpty())
        assertFalse(plan69(EventProgress()).noAccountState)
    }

    @Test fun `unknown gate keeps a mission waiting with its type`() {
        val gated = mission(1, gates = MissionGates(unknown = listOf("questGroupClear")))
        val q = questsOf(listOf(quest(10, 10, 1)))
        val p = EventMissionRoute.plan(missionsOf(listOf(gated)), q, emptyMap(), EventProgress(), 0)
        assertEquals(listOf<WaitReason>(WaitReason.Gate("questGroupClear")), p.waiting.single().reasons)
        val none = EventMissionRoute.plan(missionsOf(listOf(gated)), q, emptyMap(), null, 0)
        assertTrue(none.waiting.isEmpty())
    }

    @Test fun `shared detail ids give each mission its own remaining`() {
        val group = kr.missions.filter { it.detailId != null }.groupBy { it.detailId!! }
            .values.first { g -> g.map { it.route.target }.toSet().size > 1 }
        val id = group.first().detailId!!
        val p = plan69(EventProgress(conditionProgress = mapOf(id to 3)), late)
        group.forEach { assertEquals(maxOf(0, it.route.target - 3), p.remaining.getValue(it.id)) }
    }

    @Test fun `remaining is cut at zero and a finished detail mission is done`() {
        val m = kr.missions.first { it.detailId != null && it.route.target > 1 }
        val p = plan69(EventProgress(conditionProgress = mapOf(m.detailId!! to m.route.target + 500)), late)
        assertEquals(0, p.remaining.getValue(m.id))
        assertTrue(p.doneCount >= 1)
        assertFalse(m.id in waitingIds(p) || m.id in manualIds(p))
        val row = plan69(EventProgress(), late)
        assertEquals(m.route.target, row.remaining.getValue(m.id))
    }

    @Test fun `state 4 and 5 are done`() {
        val p = plan69(EventProgress(missionStates = mapOf(80476002 to 4, 80476003 to 5, 80476004 to 3)), late)
        assertEquals(2, p.doneCount)
        assertTrue(p.waiting.none { it.mission.id in setOf(80476002, 80476003) })
        assertTrue(p.manual.none { it.mission.id in setOf(80476002, 80476003) })
        assertEquals(1, p.remaining.getValue(80476002))
    }

    @Test fun `done lists the done missions and matches the done count`() {
        val p = plan69(EventProgress(missionStates = mapOf(80476002 to 4, 80476003 to 5, 80476004 to 3)), late)
        assertEquals(setOf(80476002, 80476003), p.done.map { it.id }.toSet())
        assertEquals(p.doneCount, p.done.size)
        assertTrue(p.done.none { it.id in waitingIds(p) || it.id in manualIds(p) })
        val none = plan69(null, late)
        assertEquals(none.doneCount, none.done.size)
        assertTrue(none.done.isEmpty())
    }

    @Test fun `quest clear mission without details is done when its quest has clearNum`() {
        val p = plan69(EventProgress(questClears = mapOf(94097602 to 1)), late)
        assertEquals(0, p.remaining.getValue(80476001))
        assertEquals(1, p.doneCount)
        val none = plan69(EventProgress(questClears = mapOf(94097602 to 0)), late)
        assertEquals(1, none.remaining.getValue(80476001))
        assertEquals(0, none.doneCount)
    }

    @Test fun `quest clear remaining sums clears over the target quests`() {
        val m = mission(1, target = 5, ids = setOf(1, 2))
        val p = EventMissionRoute.plan(
            missionsOf(listOf(m)),
            questsOf(listOf(quest(1, 10, 1))),
            emptyMap(),
            EventProgress(questClears = mapOf(1 to 2, 2 to 1)),
            0,
        )
        assertEquals(2, p.remaining.getValue(1))
        assertEquals(listOf(2), p.items.map { it.count })
    }

    @Test fun `with no progress the plan covers every routable mission`() {
        val p = plan69(null, mid)
        assertNull(p.solverError)
        assertTrue(p.items.isNotEmpty())
        val excluded = waitingIds(p).toSet() + manualIds(p) + p.closed.map { it.id } + p.meta.map { it.id }
        val routable = kr.missions.filter { it.id !in excluded }
        assertTrue(routable.size > 10)
        routable.forEach { m ->
            val covered = p.items.sumOf { m.route.contribution(it.quest).toLong() * it.count }
            assertTrue(
                covered >= p.remaining.getValue(m.id),
                "mission ${m.id} covered $covered of ${p.remaining.getValue(m.id)}",
            )
        }
        assertEquals(p.items.sumOf { it.quest.ap.toLong() * it.count }, p.totalAp)
        assertTrue(p.noEnemyData.isEmpty())
    }

    @Test fun `with given progress the remaining counts and the plan shrink`() {
        val base = plan69(openProgress(), late)
        val details = kr.missions.mapNotNull { it.detailId }.toSet().associateWith { 3 }
        val shrunk = plan69(openProgress(details), late)
        assertNull(base.solverError)
        assertNull(shrunk.solverError)
        assertTrue(base.totalAp > 0)
        assertTrue(shrunk.totalAp < base.totalAp, "${shrunk.totalAp} vs ${base.totalAp}")
        kr.missions.filter { it.detailId != null }.forEach {
            assertEquals(maxOf(0, it.route.target - 3), shrunk.remaining.getValue(it.id))
        }
        assertTrue(shrunk.doneCount > base.doneCount)
    }

    @Test fun `total AP matches an exhaustive search for two fixture missions and two quests`() {
        val quests = EventFixtures.quests9169(mid)
        val chosen = quests.candidates.filter { it.quest.id in setOf(94097701, 94097702) }
        val attached = chosen.map { EventEnemies.attach(it.quest, EventFixtures.enemyTexts9169[it.quest.id]) }
        val enemyKinds = setOf(MissionKind.EnemyTraitAny, MissionKind.EnemyTraitAll)
        val missions = kr.missions.filter { m ->
            m.manualReason == null && m.route.kind in enemyKinds && attached.any { m.route.contribution(it) > 0 }
        }.take(2).map { it.copy(gates = MissionGates()) }
        assertEquals(2, missions.size)
        var best = Long.MAX_VALUE
        for (a in 0..300) {
            for (b in 0..300) {
                val ok = missions.all { m ->
                    m.route.contribution(attached[0]) * a + m.route.contribution(attached[1]) * b >= m.route.target
                }
                if (ok) best = minOf(best, attached[0].ap.toLong() * a + attached[1].ap.toLong() * b)
            }
        }
        val p = EventMissionRoute.plan(missionsOf(missions), questsOf(chosen), EventFixtures.enemyTexts9169, null, mid)
        assertNull(p.solverError)
        assertTrue(best < Long.MAX_VALUE)
        assertEquals(best, p.totalAp)
    }

    @Test fun `hand calculated plan for covering and specific quest missions`() {
        val a = quest(1, 10, 1)
        val b = quest(2, 25, 2)
        val p = EventMissionRoute.plan(
            missionsOf(listOf(mission(1, target = 7), mission(2, target = 2, ids = setOf(2)))),
            questsOf(listOf(a, b)),
            emptyMap(),
            null,
            0,
        )
        assertEquals(listOf(1 to 5, 2 to 2), p.items.map { it.quest.id to it.count })
        assertEquals(100L, p.totalAp)
    }

    @Test fun `remaining above 1000 is manual and not passed to the solver`() {
        val p = EventMissionRoute.plan(
            missionsOf(listOf(mission(1, target = 1500), mission(2, target = 3))),
            questsOf(listOf(quest(1, 10, 1))),
            emptyMap(),
            null,
            0,
        )
        assertNull(p.solverError)
        assertEquals("target over 1000", p.manual.single { it.mission.id == 1 }.reason)
        assertEquals(30L, p.totalAp)
        val exact = EventMissionRoute.plan(
            missionsOf(listOf(mission(1, target = 1000))),
            questsOf(listOf(quest(1, 1, 1))),
            emptyMap(),
            null,
            0,
        )
        assertTrue(exact.manual.isEmpty())
        assertEquals(1000L, exact.totalAp)
    }

    @Test fun `route items are sorted by spot id then quest id`() {
        val p = EventMissionRoute.plan(
            missionsOf(listOf(mission(1, ids = setOf(1)), mission(2, ids = setOf(2)), mission(3, ids = setOf(3)))),
            questsOf(listOf(quest(1, 10, 30), quest(2, 10, 10), quest(3, 10, 10))),
            emptyMap(),
            null,
            0,
        )
        assertEquals(listOf(2, 3, 1), p.items.map { it.quest.id })
    }

    @Test fun `quest clear missions use quests without enemy data`() {
        val q = EventFixtures.quests9192(START_80534 + 10 * DAY)
        val p = EventMissionRoute.plan(
            missionsOf(listOf(mission(1, target = 2, ids = setOf(94143904)))),
            q,
            mapOf(94143904 to text("quest-jp-94143904-1.json")),
            null,
            START_80534 + 10 * DAY,
        )
        assertEquals(listOf(94143904 to 2), p.items.map { it.quest.id to it.count })
        assertEquals(80L, p.totalAp)
        assertEquals(16, p.noEnemyData.size)
        assertTrue(p.noEnemyData.none { it.id == 94143904 })
        val bare = EventMissionRoute.plan(
            missionsOf(listOf(mission(1, target = 2, ids = setOf(94143904)))),
            q,
            emptyMap(),
            null,
            START_80534 + 10 * DAY,
        )
        assertEquals(80L, bare.totalAp)
        assertEquals(17, bare.noEnemyData.size)
    }

    @Test fun `enemy missions get zero from a quest without enemy data`() {
        val trait = mission(1, target = 2, kind = MissionKind.EnemyTraitAny, ids = setOf(2001))
        val p = EventMissionRoute.plan(
            missionsOf(listOf(trait)),
            questsOf(listOf(quest(1, 10, 1))),
            emptyMap(),
            null,
            0,
        )
        assertTrue(p.items.isEmpty())
        assertEquals(noReason, p.manual.single().reason)
    }

    @Test fun `meta missions and random count are reported and not routed`() {
        val k = EventFixtures.kr80534
        val now = START_80534 + 10 * DAY
        val p = EventMissionRoute.plan(k, EventFixtures.quests9192(now), emptyMap(), null, now)
        assertEquals(6, p.meta.size)
        assertTrue(p.manual.none { m -> p.meta.any { it.id == m.mission.id } })
        assertEquals(195, p.randomCount)
        assertEquals(100, p.totalCount)
        assertEquals(11, p.manual.count { it.reason == "multiple details" })
    }

    @Test fun `JP use and the solver result are carried into the plan`() {
        val e = EventMissionParser.parse("""{"id":80476,"name":"x","missions":[]}""", EventFixtures.jp80476)
        val p = EventMissionRoute.plan(
            e,
            EventFixtures.quests9169(mid),
            EventFixtures.enemyTexts9169,
            null,
            1718000000L,
        )
        assertTrue(p.usedJp)
        assertTrue(p.noAccountState)
    }

    @Test fun `switched off and no phase quests are reported`() {
        val q = EventQuests(listOf(quest(1, 10, 1)), listOf(NoPhaseQuest(9, "n")))
        val p = EventMissionRoute.plan(missionsOf(emptyList()), q, emptyMap(), null, 0)
        assertEquals(listOf(NoPhaseQuest(9, "n")), p.noPhases)
        assertTrue(p.items.isEmpty())
        assertNull(p.solverError)
    }

    @Test fun `manual detail mission remaining uses its detail progress`() {
        val m = mission(1, target = 10, kind = MissionKind.Unsupported, detailId = 7, manualReason = "loot")
        val p = EventMissionRoute.plan(
            missionsOf(listOf(m)),
            questsOf(listOf(quest(1, 10, 1))),
            emptyMap(),
            EventProgress(conditionProgress = mapOf(7 to 4)),
            0,
        )
        assertEquals(6, p.remaining.getValue(1))
        assertEquals("loot", p.manual.single().reason)
    }

    @Test fun `a tiny node limit gives an empty route and a solver error instead of throwing`() {
        val p = EventMissionRoute.plan(
            missionsOf(listOf(mission(1, target = 7), mission(2, target = 2, ids = setOf(2)))),
            questsOf(listOf(quest(1, 10, 1), quest(2, 25, 2))),
            emptyMap(),
            null,
            0,
            maxNodes = 0,
        )
        assertTrue(p.items.isEmpty())
        assertEquals(0L, p.totalAp)
        assertNotNull(p.solverError)
    }

    @Test fun `routed lists the missions that went to the solver`() {
        val missions =
            missionsOf(
                listOf(
                    mission(1, target = 3),
                    mission(2, target = 1, manualReason = "loot"),
                    mission(3, target = 1, gates = MissionGates(unknown = listOf("x"))),
                ),
            )
        val p = EventMissionRoute.plan(missions, questsOf(listOf(quest(1, 10, 1))), emptyMap(), EventProgress(), 0)
        assertEquals(listOf(1), p.routed.map { it.id })
    }
}
