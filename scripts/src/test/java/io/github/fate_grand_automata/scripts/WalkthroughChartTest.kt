package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.EventFixtures.mission
import io.github.fate_grand_automata.scripts.event.*
import io.github.fate_grand_automata.scripts.weekly.*
import kotlin.test.*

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
        id, "s$id", "main", "spot", priority, openedAt, Long.MAX_VALUE, emptyList(), releases.toList()
    )

    private fun freeQuest(id: Int, trait: Int, openedAt: Long = 0) = RouteQuest(
        id, 1, 1, "c", "s", "f$id", 40, "event", "repeatLast", enemies = listOf(RouteEnemy(10, 1, setOf(trait))),
        recommendLv = "90"
    ) to openedAt

    private fun synthetic(free: List<Pair<RouteQuest, Long>>, target: Int = 3): WalkthroughInput {
        val a = mission(100, target, MissionKind.EnemyTraitAny, setOf(1))
        val war = EventWar(
            free.map { (q, at) -> EventQuest(q, at, Long.MAX_VALUE, emptyList()) },
            listOf(
                oneTime(3, 80, QuestRelease("questClear", 2, 0)),
                oneTime(2, 90, QuestRelease("questClear", 1, 0), QuestRelease("eventMissionAchieve", 100, 0)),
                oneTime(1, 100)
            ),
            emptyList(), emptyList()
        )
        val story = war.oneTime.map { StoryQuest(it, null) }
        return WalkthroughInput(
            EventMissions(1, "e", listOf(a), 0, false), war, free.map { it.first }, story, 0, 10_000
        )
    }

    private fun replay(input: WalkthroughInput, steps: List<WalkthroughStep>): List<String> {
        val st = WalkthroughState.from(null, input.missions, input.eventStart)
        st.tracked = null
        val ml = input.missions.missions
        val storyById = input.story.associateBy { it.quest.id }
        val problems = mutableListOf<String>()
        for ((i, s) in steps.withIndex()) when (s) {
            is WalkthroughStep.StoryClear -> s.quests.forEach { q ->
                st.apply(storyById.getValue(q.id).enemies ?: RouteQuest(q.id, 0, 0, "", "", "", 0, "event", "close", enemyDataAvailable = false), 1, ml)
            }
            is WalkthroughStep.FirstClears -> s.quests.forEach { st.apply(it, 1, ml) }
            is WalkthroughStep.Opens -> st.clock = s.at
            is WalkthroughStep.FreeRuns -> {
                s.items.forEach { st.apply(it.quest, it.count, ml) }
                val open = s.targets.filter { t -> !(t.route.kind == MissionKind.QuestClear && t.route.ids.all { it in storyById }) }
                    .filter { st.counted(it) && it.id !in st.done && st.isOpen(it) && st.remaining(it) > 0 }
                if (open.isNotEmpty()) problems += "step ${i + 1} left ${open.map { it.id }}"
            }
            is WalkthroughStep.AfterStory -> s.items.forEach { st.apply(it.quest, it.count, ml) }
            else -> Unit
        }
        return problems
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
                    val next = steps.drop(i + 1).first { it !is WalkthroughStep.Opens && it !is WalkthroughStep.FirstClears && it !is WalkthroughStep.FreeRuns }
                    assertTrue(
                        (next is WalkthroughStep.StoryClear && next.quests.any { it.id in chain }) || next is WalkthroughStep.AfterStory,
                        "$mode step ${i + 1} is followed by $next"
                    )
                }
            }
        }
    }

    @Test fun `replaying the chart leaves no target short`() {
        for (input in listOf(WalkFixtures.input80476, WalkFixtures.input80534)) for (mode in modes) {
            assertEquals(emptyList(), replay(input, chart(input, mode)), "$mode")
        }
    }

    @Test fun `the first story steps follow the main chain order`() {
        val input = WalkFixtures.input80476
        val prereqs = input.war.oneTime.flatMap { q -> q.releases.filter { it.type == "questClear" }.map { it.targetId } }.toSet()
        for (mode in modes) {
            val cleared = chart(input, mode).filterIsInstance<WalkthroughStep.StoryClear>().flatMap { it.quests }
            val viaQuests = cleared.filter { it.id in prereqs }
            assertEquals(viaQuests.sortedByDescending { it.priority }.map { it.id }, viaQuests.map { it.id })
            val chainIds = StoryChain.mainChain(input.war.oneTime, input.missions)
            assertTrue(cleared.map { it.id }.containsAll(chainIds))
            val position = cleared.withIndex().associate { it.value.id to it.index }
            cleared.forEach { q ->
                q.releases.filter { it.type == "questClear" && it.targetId in position }.forEach {
                    assertTrue(position.getValue(it.targetId) < position.getValue(q.id), "${q.id} before ${it.targetId}")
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
            assertEquals(listOf(10 to 2), (steps[runs] as WalkthroughStep.FreeRuns).items.map { it.quest.id to it.count })
            assertTrue(steps.last() is WalkthroughStep.Ex)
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

    @Test fun `missing story phases count zero kills`() {
        val input = WalkFixtures.input80476
        val dropped = WalkFixtures.input(WalkFixtures.war9169, EventFixtures.kr80476, EventFixtures.START_80476, dropStory = true)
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

    @Test fun `bonus scenarios appear only as after-story extra quests`() {
        val input = WalkFixtures.input80534
        val bonus = (94143802..94143807).toSet()
        for (mode in modes) {
            val steps = chart(input, mode)
            assertTrue(steps.filterIsInstance<WalkthroughStep.StoryClear>().none { s -> s.quests.any { it.id in bonus } })
            val after = steps.filterIsInstance<WalkthroughStep.AfterStory>().single()
            assertEquals(bonus, after.extraQuests.map { it.id }.toSet())
        }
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
        for (input in listOf(WalkFixtures.input80476, WalkFixtures.input80534)) for (mode in modes) {
            val steps = chart(input, mode)
            assertTrue(steps.last() is WalkthroughStep.Ex, "$mode ${steps.last()}")
            assertTrue(steps.none { it is WalkthroughStep.Stopped })
        }
    }

    @Test fun `story enemies merge is null when a phase file does not match`() {
        val base = RouteQuest(94097715, 9169, 0, "", "", "", 40, "event", "close")
        assertNull(StoryEnemies.merge(base, listOf("""{"id":1,"warId":2}""")))
        val merged = StoryEnemies.merge(base, listOf(WalkFixtures.text("quest-jp-94097715-1.json")))
        assertEquals(0, merged?.ap)
        assertTrue(merged?.enemies.orEmpty().isNotEmpty())
    }
}
