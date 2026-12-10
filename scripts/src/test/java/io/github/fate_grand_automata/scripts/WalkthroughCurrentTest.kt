package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.event.*
import kotlin.test.*

class WalkthroughCurrentTest {
    private val input = WalkFixtures.input80476
    private val modes = WalkthroughMode.values()
    private val start = EventFixtures.START_80476

    @Test fun `current with no progress equals the chart up to the first gate`() {
        for (mode in modes) {
            val chart = Walkthrough.chart(input, mode, WalkFixtures.fresh(input))
            val current = Walkthrough.current(input, mode, null, start)
            assertTrue(current.untilNextStory.isNotEmpty())
            assertEquals(chart.take(current.untilNextStory.size), current.untilNextStory)
            assertNull(current.ex)
            assertTrue(current.untilNextStory.size < chart.size)
            val next = chart[current.untilNextStory.size]
            assertTrue(next is WalkthroughStep.StoryClear)
            assertTrue(current.untilNextStory.any { it is WalkthroughStep.Opens || it is WalkthroughStep.FreeRuns })
        }
    }

    @Test fun `current after the story shows after-story and ex`() {
        val progress = EventProgress(
            missionStates = input.missions.missions.associate { it.id to 4 },
            questClears = (input.war.oneTime.map { it.id } + input.free.map { it.id }).associateWith { 1 }
        )
        for (mode in modes) {
            val current = Walkthrough.current(input, mode, progress, input.eventEnd - 1)
            assertNotNull(current.ex)
            assertTrue(current.untilNextStory.last() is WalkthroughStep.AfterStory)
            assertEquals(94097715, current.ex.farm?.id)
        }
    }

    @Test fun `passed marks are a prefix`() {
        val chart = Walkthrough.chart(input, WalkthroughMode.TopFirst, WalkFixtures.fresh(input))
        val f = chart.indexOfFirst { it is WalkthroughStep.FreeRuns }
        val stories = chart.withIndex().filter { it.value is WalkthroughStep.StoryClear && it.index > f }
        val cleared = mutableMapOf<Int, Int>()
        chart.take(f).forEach { s ->
            when (s) {
                is WalkthroughStep.StoryClear -> s.quests.forEach { cleared[it.id] = 1 }
                is WalkthroughStep.FirstClears -> s.quests.forEach { cleared[it.id] = 1 }
                else -> Unit
            }
        }
        (stories[1].value as WalkthroughStep.StoryClear).quests.forEach { cleared[it.id] = 1 }
        val status = Walkthrough.mark(chart, EventProgress(questClears = cleared), input.missions)
        assertEquals(StepStatus.Now, status[f])
        assertTrue(status.take(f).all { it == StepStatus.Passed })
        assertTrue(status.drop(f + 1).all { it == StepStatus.Ahead })
    }

    @Test fun `a free run step is passed when its next story is passed`() {
        val chart = Walkthrough.chart(input, WalkthroughMode.TopFirst, WalkFixtures.fresh(input))
        val f = chart.indexOfFirst { it is WalkthroughStep.FreeRuns }
        val cleared = mutableMapOf<Int, Int>()
        chart.take(f + 3).forEach { s ->
            when (s) {
                is WalkthroughStep.StoryClear -> s.quests.forEach { cleared[it.id] = 1 }
                is WalkthroughStep.FirstClears -> s.quests.forEach { cleared[it.id] = 1 }
                else -> Unit
            }
        }
        val status = Walkthrough.mark(chart, EventProgress(questClears = cleared), input.missions)
        assertEquals(StepStatus.Passed, status[f])
    }

    @Test fun `no progress marks only the first step as now`() {
        val chart = Walkthrough.chart(input, WalkthroughMode.TopFirst, WalkFixtures.fresh(input))
        val status = Walkthrough.mark(chart, null, input.missions)
        assertEquals(StepStatus.Now, status.first())
        assertTrue(status.drop(1).all { it == StepStatus.Ahead })
    }

    @Test fun `JP-style current uses only open data`() {
        val latest = (input.war.free.map { it.openedAt } + input.missions.missions.mapNotNull { it.gates.openAt } +
            input.war.oneTime.map { it.openedAt }).max()
        for (mode in modes) {
            val steps = Walkthrough.current(input, mode, null, start).untilNextStory
            steps.filterIsInstance<WalkthroughStep.Opens>().forEach { assertTrue(it.at <= latest) }
        }
        val partial = WalkthroughInput(
            input.missions, input.war.copy(free = input.war.free.filter { it.openedAt <= start + 86400 }),
            input.free.filter { q -> input.war.free.first { it.quest.id == q.id }.openedAt <= start + 86400 },
            input.story, start, start + 86400
        )
        val steps = Walkthrough.current(partial, WalkthroughMode.TopFirst, null, start).untilNextStory
        steps.filterIsInstance<WalkthroughStep.Opens>().forEach { assertTrue(it.at <= start + 86400) }
    }

    @Test fun `late account current reaches the next story`() {
        val progress = EventProgress(
            missionStates = mapOf(80476001 to 4),
            conditionProgress = mapOf(80476040 to 3),
            questClears = mapOf(94097601 to 1, 94097602 to 1) + input.war.free.associate { it.quest.id to 1 }
        )
        for (mode in modes) {
            val steps = Walkthrough.current(input, mode, progress, 1771387200L).untilNextStory
            assertTrue(steps.none { it is WalkthroughStep.Stopped }, "$mode $steps")
            assertTrue(steps.any { it is WalkthroughStep.StoryClear && it.quests.any { q -> q.id == 94097603 } }, "$mode")
        }
        val behind = progress.copy(conditionProgress = emptyMap())
        for (mode in modes) {
            val steps = Walkthrough.current(input, mode, behind, 1771387200L).untilNextStory
            assertTrue(steps.none { it is WalkthroughStep.Stopped }, "$mode $steps")
            assertTrue(steps.last() is WalkthroughStep.FreeRuns, "$mode ${steps.last()}")
        }
    }

    @Test fun `current locks uncleared free quests with unknown conditions`() {
        val base = mapOf(94097601 to 1, 94097602 to 1)
        val locked = Walkthrough.current(input, WalkthroughMode.TopFirst, EventProgress(questClears = base), 1771387200L)
        assertTrue(94097701 in locked.locked.map { it.id })
        val firsts = locked.untilNextStory.filterIsInstance<WalkthroughStep.FirstClears>().flatMap { it.quests.map { q -> q.id } }
        assertFalse(94097701 in firsts)
        assertTrue(locked.untilNextStory.filterIsInstance<WalkthroughStep.FreeRuns>().flatMap { s -> s.items.map { it.quest.id } }.none { it in locked.locked.map { q -> q.id } })

        val cleared = Walkthrough.current(input, WalkthroughMode.TopFirst, EventProgress(questClears = base + (94097701 to 1)), 1771387200L)
        assertFalse(94097701 in cleared.locked.map { it.id })
        val nothing = Walkthrough.current(input, WalkthroughMode.TopFirst, null, 1771387200L)
        assertTrue(nothing.locked.isEmpty())
    }
}
