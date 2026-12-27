package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.EventFixtures.mission
import io.github.fate_grand_automata.scripts.event.EventMissions
import io.github.fate_grand_automata.scripts.event.EventQuest
import io.github.fate_grand_automata.scripts.event.EventWar
import io.github.fate_grand_automata.scripts.event.MissionGates
import io.github.fate_grand_automata.scripts.event.OneTimeQuest
import io.github.fate_grand_automata.scripts.event.QuestEfficiency
import io.github.fate_grand_automata.scripts.event.QuestRelease
import io.github.fate_grand_automata.scripts.event.StepNote
import io.github.fate_grand_automata.scripts.event.StoryChain
import io.github.fate_grand_automata.scripts.event.StoryEnemies
import io.github.fate_grand_automata.scripts.event.StoryQuest
import io.github.fate_grand_automata.scripts.event.Walkthrough
import io.github.fate_grand_automata.scripts.event.WalkthroughInput
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.event.WalkthroughState
import io.github.fate_grand_automata.scripts.event.WalkthroughStep
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.NativeEventRouteSearch
import io.github.fate_grand_automata.scripts.weekly.RouteEnemy
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WalkthroughChartTest {
    private val modes = WalkthroughMode.values()

    private fun chart(input: WalkthroughInput, mode: WalkthroughMode) =
        Walkthrough.chart(input, mode, WalkFixtures.fresh(input))

    private fun runsOf(steps: List<WalkthroughStep>) = steps.sumOf { s ->
        when (s) {
            is WalkthroughStep.FreeRuns -> s.items.sumOf { it.count }
            is WalkthroughStep.AfterStory -> s.items.sumOf { it.count }
            else -> 0
        }
    }

    private fun oneTime(id: Int, priority: Int, vararg releases: QuestRelease, openedAt: Long = 0) = OneTimeQuest(
        id, "s$id", "main", "spot", priority, openedAt, Long.MAX_VALUE, emptyList(), releases.toList(),
    )

    private fun freeQuest(id: Int, trait: Int, openedAt: Long = 0) = RouteQuest(
        id, 1, 1, "c", "s", "f$id", 40, "event", "repeatLast", enemies = listOf(RouteEnemy(10, 1, setOf(trait))),
        recommendLv = "90",
    ) to openedAt

    private fun synthetic(free: List<Pair<RouteQuest, Long>>, target: Int = 3): WalkthroughInput {
        val a = mission(100, target, MissionKind.EnemyTraitAny, setOf(1))
        val war = EventWar(
            free.map { (q, at) -> EventQuest(q, at, Long.MAX_VALUE, emptyList()) },
            listOf(
                oneTime(3, 80, QuestRelease("questClear", 2, 0)),
                oneTime(2, 90, QuestRelease("questClear", 1, 0), QuestRelease("eventMissionAchieve", 100, 0)),
                oneTime(1, 100),
            ),
            emptyList(),
            emptyList(),
        )
        val story = war.oneTime.map { StoryQuest(it, null) }
        return WalkthroughInput(
            EventMissions(1, "e", listOf(a), 0, false),
            war,
            free.map { it.first },
            story,
            0,
            10_000,
        )
    }

    @Test fun `stepwise falls back for both the story gate and the remaining runs in each view`() {
        val base = synthetic(listOf(freeQuest(11, 1), freeQuest(12, 2)))
        val extra = mission(101, 6, MissionKind.EnemyTraitAny, setOf(2))
        val input = base.copy(missions = base.missions.copy(missions = base.missions.missions + extra))
        val targets = mutableListOf<Int>()
        val search = NativeEventRouteSearch { request ->
            targets += request[4]
            intArrayOf(request[0], 0, 0)
        }
        val mode = WalkthroughMode.Stepwise
        val current = Walkthrough.current(input, mode, null, 0, search)
        assertEquals(listOf(2, 5), targets)
        assertEquals(listOf(12 to 5), current.remaining.map { it.quest.id to it.count })
        targets.clear()
        val steps = Walkthrough.chart(input, mode, WalkFixtures.fresh(input), search)
        assertEquals(listOf(2, 5), targets)
        assertEquals(9, runsOf(steps) + steps.filterIsInstance<WalkthroughStep.FirstClears>().sumOf { it.quests.size })
        assertEquals(chart(input, mode), steps)
        targets.clear()
        Walkthrough.chart(input, WalkthroughMode.TopFirst, WalkFixtures.fresh(input), search)
        assertTrue(targets.isEmpty())
    }

    private fun replay(
        input: WalkthroughInput,
        steps: List<WalkthroughStep>,
        beforeOpens: (WalkthroughState) -> Unit = {},
    ): List<String> {
        val st = WalkthroughState.from(null, input.missions, input.eventStart)
        st.tracked = null
        val ml = input.missions.missions
        val storyById = input.story.associateBy { it.quest.id }
        val problems = mutableListOf<String>()
        for ((i, s) in steps.withIndex()) {
            when (s) {
                is WalkthroughStep.StoryClear -> s.quests.forEach { q ->
                    st.apply(
                        storyById.getValue(q.id).enemies
                            ?: RouteQuest(q.id, 0, 0, "", "", "", 0, "event", "close", enemyDataAvailable = false),
                        1,
                        ml,
                    )
                }

                is WalkthroughStep.FirstClears -> s.quests.forEach { st.apply(it, 1, ml) }

                is WalkthroughStep.Opens -> {
                    beforeOpens(st)
                    st.clock = s.at
                }

                is WalkthroughStep.FreeRuns -> {
                    s.items.forEach { st.apply(it.quest, it.count, ml) }
                    val open = s.targets.filter { t ->
                        !(
                            t.route.kind == MissionKind.QuestClear &&
                                t.route.ids.all { it in storyById }
                            )
                    }
                        .filter { st.counted(it) && it.id !in st.done && st.isOpen(it) && st.remaining(it) > 0 }
                    if (open.isNotEmpty()) problems += "step ${i + 1} left ${open.map { it.id }}"
                }

                is WalkthroughStep.AfterStory -> s.items.forEach { st.apply(it.quest, it.count, ml) }

                else -> Unit
            }
        }
        return problems
    }

    @Test fun `no opens step while the next story is open`() {
        val input = WalkFixtures.input80476
        val chain = StoryChain.mainChain(input.war.oneTime, input.missions)
        val order = input.war.oneTime.filter { it.id in chain }
        val known = input.war.oneTime.map { it.id }.toSet() + input.war.free.map { it.quest.id }
        val missionIds = input.missions.missions.map { it.id }.toSet()
        for (mode in modes) {
            replay(input, chart(input, mode)) { st ->
                val next = order.firstOrNull { (st.cleared[it.id] ?: 0) == 0 }
                if (next != null && next.openedAt <= st.clock) {
                    val met = next.releases.all { r ->
                        when (r.type) {
                            "questClear", "questClearPhase" ->
                                r.targetId !in known ||
                                    (st.cleared[r.targetId] ?: 0) >= 1

                            "eventMissionAchieve" -> r.targetId !in missionIds || r.targetId in st.done

                            else -> true
                        }
                    }
                    assertFalse(met, "$mode opens while ${next.id} is open")
                }
            }
        }
    }

    @Test fun `every free run step is followed by a story clear that opens the next main quest`() {
        val input = WalkFixtures.input80476
        val chain = StoryChain.mainChain(input.war.oneTime, input.missions)
        for (mode in modes) {
            val steps = chart(input, mode)
            assertTrue(steps.last() is WalkthroughStep.Ex, "$mode ${steps.last()}")
            val firstAfter = steps.indexOfFirst { it is WalkthroughStep.AfterStory }
            steps.forEachIndexed { i, s ->
                if (s is WalkthroughStep.FreeRuns && i < firstAfter) {
                    val next = steps.drop(i + 1).first {
                        it !is WalkthroughStep.Opens &&
                            it !is WalkthroughStep.FirstClears &&
                            it !is WalkthroughStep.FreeRuns
                    }
                    assertTrue(
                        (next is WalkthroughStep.StoryClear && next.quests.any { it.id in chain }) ||
                            next is WalkthroughStep.AfterStory,
                        "$mode step ${i + 1} is followed by $next",
                    )
                }
            }
        }
    }

    @Test fun `replaying the chart leaves no target short`() {
        for (input in listOf(WalkFixtures.input80476, WalkFixtures.input80534)) {
            for (mode in modes) {
                assertEquals(emptyList(), replay(input, chart(input, mode)), "$mode")
            }
        }
    }

    @Test fun `the first story steps follow the main chain order`() {
        val input = WalkFixtures.input80476
        val prereqs = input.war.oneTime.flatMap { q ->
            q.releases.filter { it.type == "questClear" }.map { it.targetId }
        }.toSet()
        for (mode in modes) {
            val cleared = chart(input, mode).filterIsInstance<WalkthroughStep.StoryClear>().flatMap { it.quests }
            val viaQuests = cleared.filter { it.id in prereqs }
            assertEquals(viaQuests.sortedByDescending { it.priority }.map { it.id }, viaQuests.map { it.id })
            val chainIds = StoryChain.mainChain(input.war.oneTime, input.missions)
            assertTrue(cleared.map { it.id }.containsAll(chainIds))
            val position = cleared.withIndex().associate { it.value.id to it.index }
            cleared.forEach { q ->
                q.releases.filter { it.type == "questClear" && it.targetId in position }.forEach {
                    assertTrue(
                        position.getValue(it.targetId) < position.getValue(q.id),
                        "${q.id} before ${it.targetId}",
                    )
                }
            }
        }
    }

    @Test fun `top first after story starts with the 90++ quest`() {
        val input = WalkFixtures.input80476
        val after = chart(input, WalkthroughMode.TopFirst).filterIsInstance<WalkthroughStep.AfterStory>().single()
        assertEquals(94097715, after.items.first().quest.id)
        assertEquals("90++", after.items.first().quest.recommendLv)
        val order = after.items.map { it.quest }
        assertEquals(order.sortedWith(QuestEfficiency.order), order)
    }

    @Test fun `gating mission waits for a dated free quest`() {
        val input = synthetic(listOf(freeQuest(10, 1, openedAt = 5000)))
        for (mode in modes) {
            val steps = chart(input, mode)
            val opens = steps.indexOfFirst { it is WalkthroughStep.Opens && it.at == 5000L }
            val runs = steps.indexOfFirst { it is WalkthroughStep.FreeRuns }
            assertTrue(opens in 0 until runs, "$mode ${steps.map { it::class.simpleName }}")
            assertEquals(
                listOf(10 to 3),
                (steps[runs] as WalkthroughStep.FreeRuns).items.map {
                    it.quest.id to it.count
                },
            )
            assertEquals(setOf(10), (steps[runs] as WalkthroughStep.FreeRuns).firstClearIds)
            assertTrue(steps.last() is WalkthroughStep.Ex)
        }
    }

    @Test fun `a date-only gating mission already met when it opens is done at once`() {
        val a = mission(100, 1, MissionKind.EnemyTraitAny, setOf(1), MissionGates(openAt = 500))
        val free = freeQuest(10, 1)
        val war = EventWar(
            listOf(EventQuest(free.first, 0, Long.MAX_VALUE, emptyList())),
            listOf(oneTime(2, 90, QuestRelease("eventMissionAchieve", 100, 0)), oneTime(1, 100)),
            emptyList(),
            emptyList(),
        )
        val input = WalkthroughInput(
            EventMissions(1, "e", listOf(a), 0, false),
            war,
            listOf(free.first),
            war.oneTime.map {
                StoryQuest(it, null)
            },
            0,
            10_000,
        )
        for (mode in modes) {
            val steps = chart(input, mode)
            assertTrue(
                steps.none {
                    it is WalkthroughStep.Stopped || it is WalkthroughStep.FreeRuns
                },
                "$mode ${steps.map { it::class.simpleName }}",
            )
            assertTrue(steps.any { it is WalkthroughStep.Opens && it.at == 500L })
            assertTrue(steps.filterIsInstance<WalkthroughStep.StoryClear>().any { s -> s.quests.any { it.id == 2 } })
            assertTrue(steps.last() is WalkthroughStep.Ex)
        }
    }

    @Test fun `a date-only gating mission already met when it opens does not stop the main chain`() {
        val base = synthetic(listOf(freeQuest(10, 1)))
        val a = mission(100, 1, MissionKind.EnemyTraitAny, setOf(1), MissionGates(openAt = 500))
        val input = base.copy(missions = EventMissions(1, "e", listOf(a), 0, false))
        for (mode in modes) {
            val steps = chart(input, mode)
            assertTrue(
                steps.none {
                    it is WalkthroughStep.Stopped || it is WalkthroughStep.FreeRuns
                },
                "$mode ${steps.map { it::class.simpleName }}",
            )
            assertEquals(
                setOf(1, 2, 3),
                steps.filterIsInstance<WalkthroughStep.StoryClear>().flatMap { s ->
                    s.quests.map { it.id }
                }.toSet(),
            )
        }
    }

    @Test fun `an impossible gate stops with a reason`() {
        val input = synthetic(listOf(freeQuest(10, 9)))
        for (mode in modes) {
            val steps = chart(input, mode)
            val stop = steps.last() as WalkthroughStep.Stopped
            assertTrue("100" in stop.reason, stop.reason)
            assertTrue(steps.none { it is WalkthroughStep.AfterStory })
        }
    }

    @Test fun `an impossible gate fills the quest and the missions of the stopped step`() {
        val input = synthetic(listOf(freeQuest(10, 9)))
        for (mode in modes) {
            val stop = chart(input, mode).last() as WalkthroughStep.Stopped
            assertEquals(3, stop.beforeQuest?.id)
            assertEquals(listOf(100), stop.missions.map { it.id })
        }
    }

    @Test fun `missing story phases count zero kills`() {
        val input = WalkFixtures.input80476
        val dropped = WalkFixtures.input(
            WalkFixtures.war9169,
            EventFixtures.kr80476,
            EventFixtures.START_80476,
            dropStory = true,
        )
        assertTrue(input.story.any { it.enemies != null })
        assertTrue(dropped.story.all { it.enemies == null })
        for (mode in modes) {
            val withEnemies = chart(input, mode)
            val without = chart(dropped, mode)
            assertTrue(without.last() is WalkthroughStep.Ex)
            assertTrue(runsOf(without) >= runsOf(withEnemies), "$mode ${runsOf(without)} vs ${runsOf(withEnemies)}")
            assertEquals(emptyList(), replay(dropped, without))
        }
    }

    @Test fun `bonus scenarios are cleared exactly once`() {
        val input = WalkFixtures.input80534
        val bonus = (94143802..94143807).toSet()
        for (mode in modes) {
            val steps = chart(input, mode)
            val inStory = steps.filterIsInstance<WalkthroughStep.StoryClear>().flatMap { s ->
                s.quests.map { it.id }
            }.filter {
                it in
                    bonus
            }
            val after = steps.filterIsInstance<WalkthroughStep.AfterStory>().single().extraQuests.map { it.id }
            assertEquals(bonus, (inStory + after).toSet())
            assertEquals(bonus.size, inStory.size + after.size)
            assertTrue(94143802 in after && 94143804 in after)
        }
    }

    @Test fun `80476 shadow servant mission needs one greed run`() {
        val input = WalkFixtures.input80476
        for (mode in modes) {
            val first = chart(input, mode).filterIsInstance<WalkthroughStep.FreeRuns>().first()
            assertEquals(listOf(80476012), first.targets.map { it.id })
            val runs = first.items.map { it.quest.id to it.count }
            if (mode == WalkthroughMode.Stepwise) {
                assertEquals(listOf(94097701 to 1), runs)
            } else {
                assertEquals(listOf(94097704 to 3), runs)
            }
        }
    }

    @Test fun `section one shadow servants count in the story`() {
        val input = WalkFixtures.input80476
        val mission = input.missions.missions.first { it.detailId == 80476001 }
        val section = input.story.first { it.quest.id == 94097602 }
        assertEquals(14, mission.route.contribution(section.enemies!!))
    }

    @Test fun `ex lists the top free quest and the high difficulty quest with its mission`() {
        val ex = chart(WalkFixtures.input80476, WalkthroughMode.TopFirst).last() as WalkthroughStep.Ex
        assertEquals(94097715, ex.farm?.id)
        assertEquals(listOf(94097801), ex.highDifficulty.map { it.id })
        assertEquals(listOf(80476100), ex.highDifficultyMissions)
    }

    @Test fun `manual gating missions become check yourself notes`() {
        val steps = chart(WalkFixtures.input80534, WalkthroughMode.TopFirst)
        val notes = steps.filterIsInstance<WalkthroughStep.StoryClear>().flatMap { it.notes }
        assertTrue(notes.any { it is StepNote.CheckYourself })
        assertTrue(notes.any { it is StepNote.TrainingOpens })
    }

    @Test fun `quests cleared once on opening are not listed again`() {
        val steps = chart(WalkFixtures.input80476, WalkthroughMode.TopFirst)
        val ids = steps.filterIsInstance<WalkthroughStep.FirstClears>().flatMap { it.quests.map { q -> q.id } }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test fun `both events reach ex in both modes`() {
        for (input in listOf(WalkFixtures.input80476, WalkFixtures.input80534)) {
            for (mode in modes) {
                val steps = chart(input, mode)
                assertTrue(steps.last() is WalkthroughStep.Ex, "$mode ${steps.last()}")
                assertTrue(steps.none { it is WalkthroughStep.Stopped })
            }
        }
    }

    @Test fun `story enemies merge is null when a phase file does not match`() {
        val base = RouteQuest(94097715, 9169, 0, "", "", "", 40, "event", "close")
        assertNull(StoryEnemies.merge(base, listOf("""{"id":1,"warId":2}""")))
        val merged = StoryEnemies.merge(base, listOf(WalkFixtures.text("quest-jp-94097715-1.json")))
        assertEquals(0, merged?.ap)
        assertTrue(merged?.enemies.orEmpty().isNotEmpty())
    }

    private fun metaMission(id: Int, target: Int) = mission(id, target, MissionKind.Unsupported).let {
        it.copy(route = it.route.copy(meta = true))
    }

    @Test fun `meta extra missions are only those an open quest progresses`() {
        val a = mission(100, 3, MissionKind.EnemyTraitAny, setOf(1))
        val b = mission(101, 1, MissionKind.QuestClear, setOf(99))
        val c = mission(102, 5, MissionKind.EnemyTraitAny, setOf(1))
        val meta = metaMission(103, 2)
        val ten = freeQuest(10, 1)
        val ninetyNine = freeQuest(99, 7, openedAt = 5000)
        val free = listOf(ten, ninetyNine)
        val war = EventWar(
            free.map { (q, at) -> EventQuest(q, at, Long.MAX_VALUE, emptyList()) },
            listOf(
                oneTime(3, 80, QuestRelease("questClear", 2, 0)),
                oneTime(2, 90, QuestRelease("questClear", 1, 0), QuestRelease("eventMissionAchieve", 103, 0)),
                oneTime(1, 100),
            ),
            emptyList(),
            emptyList(),
        )
        val input = WalkthroughInput(
            EventMissions(1, "e", listOf(a, b, c, meta), 0, false),
            war,
            free.map { it.first },
            war.oneTime.map { StoryQuest(it, null) },
            0,
            10_000,
        )
        for (mode in modes) {
            val steps = chart(input, mode)
            val firstRuns = steps.indexOfFirst { it is WalkthroughStep.FreeRuns }
            val firstOpens = steps.indexOfFirst { it is WalkthroughStep.Opens }
            assertTrue(
                firstRuns >= 0 && (firstOpens < 0 || firstRuns < firstOpens),
                "$mode ${steps.map {
                    it::class.simpleName
                }}",
            )
            val runs = steps[firstRuns] as WalkthroughStep.FreeRuns
            assertEquals(setOf(100, 102), runs.targets.map { it.id }.toSet())
            assertEquals(listOf(10), runs.items.map { it.quest.id })
        }
    }

    @Test fun `final chapter gated by a mission is on the main chain`() {
        val m = mission(100, 3, MissionKind.EnemyTraitAny, setOf(1))
        val free = listOf(freeQuest(10, 1))
        val war = EventWar(
            free.map { (q, at) -> EventQuest(q, at, Long.MAX_VALUE, emptyList()) },
            listOf(
                oneTime(3, 80, QuestRelease("questClear", 2, 0), QuestRelease("eventMissionAchieve", 100, 0)),
                oneTime(2, 90, QuestRelease("questClear", 1, 0)),
                oneTime(1, 100),
            ),
            emptyList(),
            emptyList(),
        )
        val input = WalkthroughInput(
            EventMissions(1, "e", listOf(m), 0, false),
            war,
            free.map { it.first },
            war.oneTime.map { StoryQuest(it, null) },
            0,
            10_000,
        )
        assertTrue(3 in StoryChain.mainChain(war.oneTime, input.missions))
        for (mode in modes) {
            val steps = chart(input, mode)
            val runs = steps.indexOfFirst { it is WalkthroughStep.FreeRuns }
            val story3 = steps.indexOfFirst { it is WalkthroughStep.StoryClear && it.quests.any { q -> q.id == 3 } }
            assertTrue(runs in 0 until story3, "$mode ${steps.map { it::class.simpleName }}")
            assertTrue(steps.filterIsInstance<WalkthroughStep.AfterStory>().single().extraQuests.isEmpty())
        }
    }

    @Test fun `only one of two exclusive branch endings is cleared`() {
        val input = WalkFixtures.input80534
        for (mode in modes) {
            val steps = chart(input, mode)
            val cleared = steps.filterIsInstance<WalkthroughStep.StoryClear>().flatMap { it.quests.map { q -> q.id } } +
                steps.filterIsInstance<WalkthroughStep.AfterStory>().flatMap { it.extraQuests.map { q -> q.id } }
            assertTrue(cleared.count { it == 94143808 || it == 94143891 } <= 1, "$mode")
            assertTrue(cleared.count { it == 94143808 || it == 94143891 } == 1, "$mode")
        }
    }

    @Test fun `story enemies traits are the intersection of the phases`() {
        fun phase(vararg traits: Int, individuality: Int) =
            """{"id":1,"warId":9169,"consume":40,"individuality":[{"id":$individuality}],"phaseIndividuality":[${traits.joinToString(
                ",",
            ) {
                """{"id":$it}"""
            }}],"stages":[]}"""
        val base = RouteQuest(1, 9169, 0, "", "", "", 40, "event", "close")
        val merged = StoryEnemies.merge(base, listOf(phase(6, individuality = 5), phase(7, individuality = 5)))
        assertEquals(setOf(5), merged?.traits)
    }
}
