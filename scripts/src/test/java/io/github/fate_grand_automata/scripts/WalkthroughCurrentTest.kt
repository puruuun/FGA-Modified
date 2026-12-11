package io.github.fate_grand_automata.scripts
import io.github.fate_grand_automata.scripts.event.EventProgress
import io.github.fate_grand_automata.scripts.event.StepStatus
import io.github.fate_grand_automata.scripts.event.Walkthrough
import io.github.fate_grand_automata.scripts.event.WalkthroughInput
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.event.WalkthroughStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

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

    @Test fun `the current view after the story shows the merged first clear`() {
        val clears = input.war.oneTime.associate { it.id to 1 }
        val progress = EventProgress(questClears = clears)
        for (mode in modes) {
            val current = Walkthrough.current(input, mode, progress, start + 20 * 86400)
            assertNotNull(current.ex)
            assertTrue(current.remainingFirstClearIds.isNotEmpty(), "$mode")
            val after = current.untilNextStory.filterIsInstance<WalkthroughStep.AfterStory>().last()
            assertEquals(after.firstClearIds, current.remainingFirstClearIds)
            for (id in current.remainingFirstClearIds) {
                assertTrue(id !in clears)
                val item = current.remaining.single { it.quest.id == id }
                assertEquals(after.items.single { it.quest.id == id }.count, item.count)
                assertTrue(item.count >= 2)
                assertTrue(
                    current.untilNextStory.filterIsInstance<WalkthroughStep.FirstClears>().none { f ->
                        f.quests.any {
                            it.id ==
                                id
                        }
                    },
                )
            }
        }
    }

    @Test fun `current after the story shows after-story and ex`() {
        val progress = EventProgress(
            missionStates = input.missions.missions.associate { it.id to 4 },
            questClears = (input.war.oneTime.map { it.id } + input.free.map { it.id }).associateWith { 1 },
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
        val latest = (
            input.war.free.map { it.openedAt } + input.missions.missions.mapNotNull { it.gates.openAt } +
                input.war.oneTime.map { it.openedAt }
            ).max()
        for (mode in modes) {
            val steps = Walkthrough.current(input, mode, null, start).untilNextStory
            steps.filterIsInstance<WalkthroughStep.Opens>().forEach { assertTrue(it.at <= latest) }
        }
        val partial = WalkthroughInput(
            input.missions,
            input.war.copy(free = input.war.free.filter { it.openedAt <= start + 86400 }),
            input.free.filter { q -> input.war.free.first { it.quest.id == q.id }.openedAt <= start + 86400 },
            input.story,
            start,
            start + 86400,
        )
        val steps = Walkthrough.current(partial, WalkthroughMode.TopFirst, null, start).untilNextStory
        steps.filterIsInstance<WalkthroughStep.Opens>().forEach { assertTrue(it.at <= start + 86400) }
    }

    @Test fun `late account current reaches the next story`() {
        val progress = EventProgress(
            missionStates = mapOf(80476001 to 4),
            questClears = mapOf(94097601 to 1, 94097602 to 1),
        )
        for (mode in modes) {
            val steps = Walkthrough.current(input, mode, progress, 1771387200L).untilNextStory
            assertTrue(steps.none { it is WalkthroughStep.Stopped }, "$mode $steps")
            assertTrue(
                steps.any { it is WalkthroughStep.FirstClears } ||
                    steps.any { it is WalkthroughStep.StoryClear && it.quests.any { q -> q.id == 94097603 } },
                "$mode $steps",
            )
        }
    }

    @Test fun `current marks uncleared free quests with unknown conditions as unverified`() {
        val base = mapOf(94097601 to 1, 94097602 to 1)
        val current = Walkthrough.current(
            input,
            WalkthroughMode.TopFirst,
            EventProgress(questClears = base),
            1771387200L,
        )
        val firsts = current.untilNextStory.filterIsInstance<WalkthroughStep.FirstClears>().flatMap {
            it.quests.map { q -> q.id }
        }
        assertTrue(94097701 in firsts)
        assertTrue(94097701 in current.unverified.map { it.id })

        val cleared = Walkthrough.current(
            input,
            WalkthroughMode.TopFirst,
            EventProgress(
                questClears =
                base + (94097701 to 1),
            ),
            1771387200L,
        )
        assertFalse(94097701 in cleared.unverified.map { it.id })
        val nothing = Walkthrough.current(input, WalkthroughMode.TopFirst, null, 1771387200L)
        assertTrue(nothing.unverified.isEmpty())
    }

    @Test fun `current lists no unverified quests when every release is known`() {
        val other = WalkFixtures.input80534
        val current = Walkthrough.current(other, WalkthroughMode.TopFirst, EventProgress(), EventFixtures.START_80534)
        assertTrue(current.untilNextStory.any { it is WalkthroughStep.FirstClears })
        assertTrue(current.unverified.isEmpty())
    }
}
