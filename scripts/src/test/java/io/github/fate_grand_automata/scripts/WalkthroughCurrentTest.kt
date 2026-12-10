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
        val status = Walkthrough.mark(chart, null)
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
}
