package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.EventFixtures.missionsOf
import io.github.fate_grand_automata.scripts.event.EventProgress
import io.github.fate_grand_automata.scripts.event.EventQuestParser
import io.github.fate_grand_automata.scripts.event.StepStatus
import io.github.fate_grand_automata.scripts.event.StoryQuest
import io.github.fate_grand_automata.scripts.event.Walkthrough
import io.github.fate_grand_automata.scripts.event.WalkthroughInput
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.event.WalkthroughState
import io.github.fate_grand_automata.scripts.event.WalkthroughStep
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RaidQuestTest {
    private val war by lazy {
        EventQuestParser.parseWar(
            checkNotNull(RaidQuestTest::class.java.getResource("/event/war-9208-jp.json")).readText(),
        )
    }

    private val input by lazy {
        WalkthroughInput(
            missionsOf(emptyList()),
            war,
            war.free.map {
                it.quest
            },
            war.oneTime.map { StoryQuest(it, null) },
            0,
            10_000_000_000,
        )
    }

    @Test fun `all 35 raid quests of war 9208 are kept apart`() {
        assertEquals(35, war.raids.size)
        assertEquals(35, war.raids.map { it.quest.id }.toSet().size)
        assertEquals(94164200, war.raids.minOf { it.quest.id })
    }

    @Test fun `no raid quest is a free quest or a high difficulty quest`() {
        val raidIds = war.raids.map { it.quest.id }.toSet()
        assertEquals(35, raidIds.size)
        assertTrue(war.free.none { it.quest.id in raidIds })
        assertTrue(war.highDifficulty.none { it.quest.id in raidIds })
    }

    @Test fun `the real high difficulty quest and the free quests are unchanged`() {
        assertEquals(listOf(94164400), war.highDifficulty.map { it.quest.id })
        assertEquals(9, war.free.size)
    }

    @Test fun `one-time quests that open after a raid are not raid quests`() {
        val ids = war.oneTime.map { it.id }.toSet()
        assertTrue((94164600..94164606).all { it in ids })
        assertTrue(war.raids.none { it.quest.id in 94164600..94164606 })
    }

    @Test fun `the ex step lists only the real high difficulty quest and counts the raids`() {
        val steps = Walkthrough.chart(input, WalkthroughMode.TopFirst, WalkthroughState.from(null, input.missions, 0))
        val ex = steps.last() as WalkthroughStep.Ex
        assertEquals(listOf(94164400), ex.highDifficulty.map { it.id })
        assertEquals(35, ex.raidCount)
    }

    private val steps by lazy {
        Walkthrough.chart(input, WalkthroughMode.TopFirst, WalkthroughState.from(null, input.missions, 0))
    }

    private fun clearsWith(vararg extra: Int) =
        (war.oneTime.map { it.id } + war.free.map { it.quest.id } + extra.toList()).associateWith { 1 }

    @Test fun `every step is passed once the missions are done and the high difficulty quest is cleared`() {
        val marks = Walkthrough.mark(steps, EventProgress(questClears = clearsWith(94164400)), input.missions)
        assertTrue(marks.all { it == StepStatus.Passed }, marks.toString())
    }

    @Test fun `the ex step stays now while a high difficulty quest is not cleared`() {
        val marks = Walkthrough.mark(steps, EventProgress(questClears = clearsWith()), input.missions)
        assertTrue(steps.last() is WalkthroughStep.Ex)
        assertEquals(StepStatus.Now, marks.last())
        assertTrue(marks.dropLast(1).all { it == StepStatus.Passed }, marks.toString())
    }

    @Test fun `a war without raids reports none`() {
        assertEquals(0, WalkFixtures.war9169.raids.size)
        val steps = Walkthrough.chart(
            WalkFixtures.input80476,
            WalkthroughMode.TopFirst,
            WalkFixtures.fresh(WalkFixtures.input80476),
        )
        assertEquals(0, (steps.last() as WalkthroughStep.Ex).raidCount)
    }
}
