package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.event.EventQuestParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EventWarParserTest {
    private val war = WalkFixtures.war9169

    @Test fun `war 9169 has 15 free 1 high difficulty and 37 one-time quests`() {
        assertEquals(15, war.free.size)
        assertEquals(1, war.highDifficulty.size)
        assertEquals(94097801, war.highDifficulty.single().quest.id)
        assertEquals(37, war.oneTime.size)
        assertTrue(war.noPhases.isEmpty())
    }

    @Test fun `one-time quests are sorted by priority descending`() {
        assertEquals(war.oneTime.map { it.priority }.sortedDescending(), war.oneTime.map { it.priority })
        assertEquals(94097601, war.oneTime.first().id)
    }

    @Test fun `one-time battle phases exclude no-battle phases`() {
        assertEquals(listOf(1), war.oneTime.single { it.id == 94097601 }.battlePhases)
        assertEquals(listOf(2, 3, 4), war.oneTime.single { it.id == 94097602 }.battlePhases)
    }

    @Test fun `free quests keep their level and times without a time filter`() {
        val q = war.free.single { it.quest.id == 94097715 }
        assertEquals("90++", q.quest.recommendLv)
        assertEquals(1771383600L, q.openedAt)
        assertEquals(15, war.free.map { it.quest.id }.toSet().size)
    }

    @Test fun `time filtered parse still keeps only quests open now`() {
        val now = 1770865200L + 3600
        val quests = EventQuestParser.parse(WalkFixtures.text("war-9169-kr.json"), now)
        assertTrue(quests.candidates.all { it.openedAt <= now })
        assertTrue(quests.candidates.size < 15)
    }
}
