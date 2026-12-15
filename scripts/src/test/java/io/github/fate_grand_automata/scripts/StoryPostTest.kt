package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.EventFixtures.mission
import io.github.fate_grand_automata.scripts.EventFixtures.missionsOf
import io.github.fate_grand_automata.scripts.event.EventMissions
import io.github.fate_grand_automata.scripts.event.EventQuestParser
import io.github.fate_grand_automata.scripts.event.EventWar
import io.github.fate_grand_automata.scripts.event.MissionGates
import io.github.fate_grand_automata.scripts.event.OneTimeQuest
import io.github.fate_grand_automata.scripts.event.QuestRelease
import io.github.fate_grand_automata.scripts.event.StoryChain
import io.github.fate_grand_automata.scripts.event.StoryQuest
import io.github.fate_grand_automata.scripts.event.Walkthrough
import io.github.fate_grand_automata.scripts.event.WalkthroughInput
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.event.WalkthroughState
import io.github.fate_grand_automata.scripts.event.WalkthroughStep
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StoryPostTest {
    private fun war(id: Int) = EventQuestParser.parseWar(
        checkNotNull(StoryPostTest::class.java.getResource("/event/war-$id-jp.json")).readText(),
    )

    private val empty = missionsOf(emptyList())

    private fun oneTime(id: Int, priority: Int, ending: Boolean, vararg parents: Int) = OneTimeQuest(
        id, "s$id", "main", "spot", priority, 0, Long.MAX_VALUE, emptyList(),
        parents.map { QuestRelease("questClear", it, 0) }, ending = ending,
    )

    private fun chartOf(oneTime: List<OneTimeQuest>, missions: EventMissions = empty): List<WalkthroughStep> {
        val war = EventWar(emptyList(), oneTime, emptyList(), emptyList())
        val input =
            WalkthroughInput(missions, war, emptyList(), oneTime.map { StoryQuest(it, null) }, 0, 10_000_000_000)
        return Walkthrough.chart(input, WalkthroughMode.TopFirst, WalkthroughState.from(null, missions, 0))
    }

    @Test fun `war 9206 ends its main chain at the finale and puts the lone battle after it`() {
        val w = war(9206)
        val finale = w.oneTime.single { it.id == 94162318 }
        assertTrue(finale.ending)
        assertFalse(w.oneTime.single { it.id == 94162406 }.ending)
        val chain = StoryChain.mainChain(w.oneTime, empty)
        assertTrue(94162318 in chain)
        assertFalse(94162406 in chain)
        assertEquals(setOf(94162406), StoryChain.postStory(w.oneTime, empty))
    }

    @Test fun `war 9206 shows the lone battle as its own step after the story`() {
        val w = war(9206)
        val steps = chartOf(w.oneTime)
        val lastStory = steps.filterIsInstance<WalkthroughStep.StoryClear>().last()
        assertEquals(94162318, lastStory.quests.last().id)
        assertTrue(
            steps.filterIsInstance<WalkthroughStep.StoryClear>().none { s ->
                s.quests.any { it.id == 94162406 }
            },
        )
        val after = steps.filterIsInstance<WalkthroughStep.AfterStory>().single()
        assertEquals(listOf(94162406), after.extraQuests.map { it.id })
        assertTrue(steps.indexOf(after) > steps.indexOf(lastStory))
    }

    @Test fun `war 9198 keeps both epilogues in the chain and moves the hidden epilogue out`() {
        val w = war(9198)
        val chain = StoryChain.mainChain(w.oneTime, empty)
        assertTrue(94155719 in chain)
        assertTrue(94155720 in chain)
        assertFalse(94155721 in chain)
        assertEquals(setOf(94155721), StoryChain.postStory(w.oneTime, empty))
    }

    @Test fun `a quest without phases is not an ending even with a gift icon`() {
        val json = """{"id":1,"spots":[{"id":1,"quests":[
            {"id":5,"afterClear":"close","phases":[],"phasesNoBattle":[],"giftIcon":"x"},
            {"id":6,"afterClear":"close","phases":[1],"phasesNoBattle":[1],"giftIcon":"x"}
        ]}]}"""
        val quests = EventQuestParser.parseWar(json).oneTime.associateBy { it.id }
        assertFalse(quests.getValue(5).ending)
        assertTrue(quests.getValue(6).ending)
    }

    @Test fun `a lone tail after a quest that is not an ending stays in the chain`() {
        val list = listOf(oneTime(1, 30, false), oneTime(2, 20, false, 1), oneTime(3, 10, false, 2))
        assertEquals(setOf(1, 2, 3), StoryChain.mainChain(list, empty))
        assertTrue(StoryChain.postStory(list, empty).isEmpty())
    }

    @Test fun `a lone tail after an ending that is itself an ending stays in the chain`() {
        val list = listOf(oneTime(1, 30, false), oneTime(2, 20, true, 1), oneTime(3, 10, true, 2))
        assertEquals(setOf(1, 2, 3), StoryChain.mainChain(list, empty))
        assertTrue(StoryChain.postStory(list, empty).isEmpty())
    }

    @Test fun `a lone tail after an ending that is not an ending is a post story quest`() {
        val list = listOf(oneTime(1, 30, false), oneTime(2, 20, true, 1), oneTime(3, 10, false, 2))
        assertEquals(setOf(1, 2), StoryChain.mainChain(list, empty))
        assertEquals(setOf(3), StoryChain.postStory(list, empty))
    }

    @Test fun `a quest that another quest needs stays in the chain even after an ending`() {
        val list =
            listOf(oneTime(1, 40, false), oneTime(2, 30, true, 1), oneTime(3, 20, false, 2), oneTime(4, 10, false, 3))
        assertEquals(setOf(1, 2, 3, 4), StoryChain.mainChain(list, empty))
        assertTrue(StoryChain.postStory(list, empty).isEmpty())
    }

    @Test fun `a tail that a mission needs cleared stays in the chain`() {
        val list = listOf(oneTime(1, 30, false), oneTime(2, 20, true, 1), oneTime(3, 10, false, 2))
        val needs = missionsOf(listOf(mission(100, 1, MissionKind.QuestClear, setOf(3))))
        assertTrue(3 in StoryChain.mainChain(list, needs))
        assertTrue(StoryChain.postStory(list, needs).isEmpty())
    }

    @Test fun `a tail that opens a mission gate stays in the chain`() {
        val list = listOf(oneTime(1, 30, false), oneTime(2, 20, true, 1), oneTime(3, 10, false, 2))
        val needs =
            missionsOf(listOf(mission(100, 1, MissionKind.QuestClear, emptySet(), MissionGates(questIds = setOf(3)))))
        assertTrue(3 in StoryChain.mainChain(list, needs))
    }

    @Test fun `the post story quest is cleared in the after-story step and not in the story`() {
        val list = listOf(oneTime(1, 30, false), oneTime(2, 20, true, 1), oneTime(3, 10, false, 2))
        val steps = chartOf(list)
        assertEquals(
            listOf(1, 2),
            steps.filterIsInstance<WalkthroughStep.StoryClear>().flatMap {
                it.quests
            }.map { it.id },
        )
        assertEquals(listOf(3), steps.filterIsInstance<WalkthroughStep.AfterStory>().single().extraQuests.map { it.id })
    }
}
