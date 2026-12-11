package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.EventFixtures.mission
import io.github.fate_grand_automata.scripts.event.EventMission
import io.github.fate_grand_automata.scripts.event.EventProgress
import io.github.fate_grand_automata.scripts.event.OneTimeQuest
import io.github.fate_grand_automata.scripts.event.StepStatus
import io.github.fate_grand_automata.scripts.event.Walkthrough
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.event.WalkthroughStep
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.RouteItem
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WalkthroughFoldTest {
    private fun quest(id: Int) = RouteQuest(id, 1, 1, "c", "s", "q$id", 40, "event", "repeatLast")

    private fun story(id: Int) =
        OneTimeQuest(id, "s$id", "main", "spot", 1, 0, Long.MAX_VALUE, emptyList(), emptyList())

    private fun runs(vararg items: Pair<Int, Int>, targets: List<EventMission> = emptyList()) =
        WalkthroughStep.FreeRuns(items.map { RouteItem(quest(it.first), it.second) }, targets, emptyList())

    private fun counts(step: WalkthroughStep) = (step as WalkthroughStep.FreeRuns).items.map { it.quest.id to it.count }

    @Test fun `a first clear folds into the next runs of the same quest`() {
        val steps = listOf(
            WalkthroughStep.FirstClears(listOf(quest(1), quest(2))),
            WalkthroughStep.Opens(5),
            runs(1 to 2),
        )
        val folded = Walkthrough.foldFirstClears(steps)
        assertEquals(3, folded.size)
        assertEquals(listOf(2), (folded[0] as WalkthroughStep.FirstClears).quests.map { it.id })
        assertEquals(listOf(1 to 3), counts(folded[2]))
        assertEquals(setOf(1), (folded[2] as WalkthroughStep.FreeRuns).firstClearIds)
    }

    @Test fun `a first clear does not fold across a story clear`() {
        val steps = listOf(
            WalkthroughStep.FirstClears(listOf(quest(1))),
            WalkthroughStep.StoryClear(listOf(story(9)), emptyList()),
            runs(1 to 2),
        )
        assertEquals(steps, Walkthrough.foldFirstClears(steps))
    }

    @Test fun `an emptied first clears step is removed`() {
        val steps = listOf(WalkthroughStep.FirstClears(listOf(quest(1))), runs(1 to 2))
        val folded = Walkthrough.foldFirstClears(steps)
        assertEquals(1, folded.size)
        assertEquals(listOf(1 to 3), counts(folded[0]))
    }

    @Test fun `a first clear folds into the after-story runs`() {
        val steps =
            listOf(
                WalkthroughStep.FirstClears(listOf(quest(1))),
                WalkthroughStep.AfterStory(listOf(RouteItem(quest(1), 4)), emptyList(), emptyList()),
            )
        val folded = Walkthrough.foldFirstClears(steps).single() as WalkthroughStep.AfterStory
        assertEquals(5, folded.items.single().count)
        assertEquals(setOf(1), folded.firstClearIds)
    }

    private fun markedChart(targetDone: Boolean, firstCleared: Boolean): List<StepStatus> {
        val m = mission(100, 1, MissionKind.EnemyTraitAny, setOf(1))
        val chart = listOf(
            WalkthroughStep.StoryClear(listOf(story(5)), emptyList()),
            WalkthroughStep.FreeRuns(listOf(RouteItem(quest(1), 3)), listOf(m), emptyList(), setOf(1)),
            WalkthroughStep.StoryClear(listOf(story(6)), emptyList()),
        )
        val clears = buildMap {
            put(5, 1)
            if (firstCleared) put(1, 1)
        }
        val progress = EventProgress(
            missionStates = if (targetDone) mapOf(100 to 4) else emptyMap(),
            conditionProgress = emptyMap(),
            questClears = clears,
        )
        return Walkthrough.mark(chart, progress, EventFixtures.missionsOf(listOf(m)))
    }

    @Test fun `a merged step whose first clear is not done is not passed`() {
        assertEquals(StepStatus.Now, markedChart(targetDone = true, firstCleared = false)[1])
    }

    @Test fun `a merged step is not passed early only because the first clear is done`() {
        assertEquals(StepStatus.Now, markedChart(targetDone = false, firstCleared = true)[1])
        assertEquals(StepStatus.Passed, markedChart(targetDone = true, firstCleared = true)[1])
    }

    @Test fun `the run totals do not change when first clears are folded`() {
        for (input in listOf(WalkFixtures.input80476, WalkFixtures.input80534)) {
            for (mode in WalkthroughMode.values()) {
                val start = WalkFixtures.fresh(input)
                fun total(steps: List<WalkthroughStep>) = steps.sumOf { s ->
                    when (s) {
                        is WalkthroughStep.FirstClears -> s.quests.size
                        is WalkthroughStep.FreeRuns -> s.items.sumOf { it.count }
                        is WalkthroughStep.AfterStory -> s.items.sumOf { it.count }
                        else -> 0
                    }
                }
                val raw = Walkthrough.rawChart(input, mode, start)
                val folded = Walkthrough.chart(input, mode, start)
                assertEquals(total(raw), total(folded))
            }
        }
    }

    @Test fun `80476 folds the ziggurat first clear but not the sightseeing one`() {
        for (mode in WalkthroughMode.values()) {
            val steps = Walkthrough.chart(WalkFixtures.input80476, mode, WalkFixtures.fresh(WalkFixtures.input80476))
            val ziggurat = steps.filterIsInstance<WalkthroughStep.FreeRuns>().first { s ->
                s.targets.any {
                    it.id ==
                        80476014
                }
            }
            assertEquals(listOf(94097705 to 3), ziggurat.items.map { it.quest.id to it.count })
            assertEquals(setOf(94097705), ziggurat.firstClearIds)
            val sight = steps.filterIsInstance<WalkthroughStep.FreeRuns>().first { s ->
                s.targets.any {
                    it.id ==
                        80476015
                }
            }
            assertEquals(listOf(94097706 to 2), sight.items.map { it.quest.id to it.count })
            assertTrue(sight.firstClearIds.isEmpty())
            val firsts = steps.filterIsInstance<WalkthroughStep.FirstClears>().flatMap { s -> s.quests.map { it.id } }
            assertTrue(94097706 in firsts && 94097705 !in firsts)
        }
    }
}
