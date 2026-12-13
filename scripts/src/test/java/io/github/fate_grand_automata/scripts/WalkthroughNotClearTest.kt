package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.EventFixtures.mission
import io.github.fate_grand_automata.scripts.EventFixtures.missionsOf
import io.github.fate_grand_automata.scripts.event.CommonReleaseRow
import io.github.fate_grand_automata.scripts.event.EventMissions
import io.github.fate_grand_automata.scripts.event.EventProgress
import io.github.fate_grand_automata.scripts.event.EventQuest
import io.github.fate_grand_automata.scripts.event.EventWar
import io.github.fate_grand_automata.scripts.event.OneTimeQuest
import io.github.fate_grand_automata.scripts.event.QuestRelease
import io.github.fate_grand_automata.scripts.event.StepNote
import io.github.fate_grand_automata.scripts.event.StoryQuest
import io.github.fate_grand_automata.scripts.event.Walkthrough
import io.github.fate_grand_automata.scripts.event.WalkthroughInput
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.event.WalkthroughState
import io.github.fate_grand_automata.scripts.event.WalkthroughStep
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.RouteEnemy
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WalkthroughNotClearTest {
    private val outside = 999

    private fun oneTime(id: Int, priority: Int, vararg releases: QuestRelease) = OneTimeQuest(
        id, "s$id", "main", "spot", priority, 0, Long.MAX_VALUE, emptyList(), releases.toList(),
    )

    private fun inputOf(
        war: EventWar,
        free: List<RouteQuest> = emptyList(),
        missions: EventMissions = missionsOf(emptyList()),
    ) = WalkthroughInput(missions, war, free, war.oneTime.map { StoryQuest(it, null) }, 0, 10_000)

    private fun notClear(target: Int) = QuestRelease("questNotClear", target, 0)

    private fun freeInput(
        release: QuestRelease,
        common: Map<Int, List<CommonReleaseRow>> = emptyMap(),
    ): WalkthroughInput {
        val q = RouteQuest(
            10, 1, 1, "c", "s", "f10", 40, "event", "repeatLast",
            enemies = listOf(RouteEnemy(10, 1, setOf(1))), recommendLv = "90",
        )
        val m = mission(100, 2, MissionKind.EnemyTraitAny, setOf(1))
        val war =
            EventWar(listOf(EventQuest(q, 0, Long.MAX_VALUE, listOf(release))), emptyList(), emptyList(), emptyList())
        return inputOf(war, listOf(q), missionsOf(listOf(m))).copy(commonReleases = common)
    }

    private fun common(vararg rows: CommonReleaseRow) =
        freeInput(QuestRelease("commonRelease", 500, 0), mapOf(500 to rows.toList()))

    private fun marked(input: WalkthroughInput, progress: EventProgress?) =
        chartOf(input, progress).filterIsInstance<WalkthroughStep.AfterStory>().single().notes
            .any { it == StepNote.CheckCondition("commonRelease") }

    private fun storyInput(target: Int, vararg extra: OneTimeQuest) = inputOf(
        EventWar(emptyList(), listOf(oneTime(1, 10, notClear(target))) + extra, emptyList(), emptyList()),
    )

    private fun notes(steps: List<WalkthroughStep>) = steps.filterIsInstance<WalkthroughStep.StoryClear>().flatMap {
        it.notes
    }

    private fun storyIds(steps: List<WalkthroughStep>) =
        steps.filterIsInstance<WalkthroughStep.StoryClear>().flatMap { it.quests }.map { it.id }

    private fun progress(vararg cleared: Int) = EventProgress(questClears = cleared.associateWith { 1 })

    private fun chartOf(input: WalkthroughInput, progress: EventProgress?): List<WalkthroughStep> =
        Walkthrough.chart(input, WalkthroughMode.TopFirst, WalkthroughState.from(progress, input.missions, 0))

    @Test fun `without progress an untracked target leaves the quest open without a check condition note`() {
        val steps = chartOf(storyInput(outside), null)
        assertEquals(listOf(1), storyIds(steps))
        assertTrue(notes(steps).none { it is StepNote.CheckCondition })
    }

    @Test fun `with progress an uncleared untracked target makes the condition met without a note`() {
        val steps = chartOf(storyInput(outside), progress())
        assertEquals(listOf(1), storyIds(steps))
        assertTrue(notes(steps).none { it is StepNote.CheckCondition })
    }

    @Test fun `with progress a cleared untracked target makes the condition unmet`() {
        val steps = chartOf(storyInput(outside), progress(outside))
        assertTrue(1 !in storyIds(steps))
        assertTrue(notes(steps).none { it is StepNote.CheckCondition })
    }

    @Test fun `a tracked target is judged from the simulation without progress`() {
        val input = storyInput(2, oneTime(2, 5))
        val steps = chartOf(input, null)
        assertEquals(setOf(1, 2), storyIds(steps).toSet())
        assertTrue(notes(steps).none { it is StepNote.CheckCondition })
    }

    @Test fun `a tracked cleared target keeps the quest closed with progress`() {
        val steps = chartOf(storyInput(2, oneTime(2, 5)), progress(2))
        assertTrue(1 !in storyIds(steps))
    }

    @Test fun `with account data an untracked not-cleared target keeps the free quest out of unverified`() {
        val input = freeInput(notClear(outside))
        val current = Walkthrough.current(input, WalkthroughMode.TopFirst, progress(), 0)
        assertEquals(listOf(10), current.remaining.map { it.quest.id })
        assertTrue(current.unverified.isEmpty())
    }

    @Test fun `a common release with a not-clear row on an outside quest is met with account data`() {
        val input = common(CommonReleaseRow(0, "questNotClear", outside, 0))
        assertTrue(!marked(input, progress()))
        assertTrue(Walkthrough.current(input, WalkthroughMode.TopFirst, progress(), 0).unverified.isEmpty())
    }

    @Test fun `a common release with a not-clear row on an outside quest is met without account data`() {
        assertTrue(!marked(common(CommonReleaseRow(0, "questNotClear", outside, 0)), null))
    }

    @Test fun `a common release with a phase row on an outside quest is met without account data`() {
        assertTrue(!marked(common(CommonReleaseRow(0, "notQuestClearPhase", outside, 3)), null))
    }

    @Test fun `a cleared outside quest closes a common release not-clear row with account data`() {
        val input = common(CommonReleaseRow(0, "questNotClear", outside, 0))
        assertTrue(10 !in WalkFixtures.openFree(input, progress(outside), 0).map { it.id })
        assertTrue(10 in WalkFixtures.openFree(input, progress(), 0).map { it.id })
    }

    @Test fun `a free quest behind an untracked not-clear condition is open without a check condition note`() {
        val trait = 1
        val q = RouteQuest(
            10, 1, 1, "c", "s", "f10", 40, "event", "repeatLast",
            enemies = listOf(
                RouteEnemy(10, 1, setOf(trait)),
            ),
            recommendLv = "90",
        )
        val m = mission(100, 2, MissionKind.EnemyTraitAny, setOf(trait))
        val war =
            EventWar(
                listOf(EventQuest(q, 0, Long.MAX_VALUE, listOf(notClear(outside)))),
                emptyList(),
                emptyList(),
                emptyList(),
            )
        val input = inputOf(war, listOf(q), missionsOf(listOf(m)))
        val after = chartOf(input, null).filterIsInstance<WalkthroughStep.AfterStory>().single()
        assertEquals(listOf(10), after.items.map { it.quest.id })
        assertTrue(after.notes.none { it is StepNote.CheckCondition })
        assertTrue(Walkthrough.current(input, WalkthroughMode.TopFirst, null, 0).unverified.isEmpty())
        val withAccount = chartOf(input, progress()).filterIsInstance<WalkthroughStep.AfterStory>().single()
        assertTrue(withAccount.notes.none { it is StepNote.CheckCondition })
    }
}
