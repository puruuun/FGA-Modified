package io.github.fate_grand_automata.scripts
import io.github.fate_grand_automata.scripts.event.EventDataMerge
import io.github.fate_grand_automata.scripts.event.EventMissionParser
import io.github.fate_grand_automata.scripts.event.EventQuestParser
import kotlin.test.Test
import kotlin.test.assertEquals

class EventDataMergeTest {
    private fun quest(id: Int, name: String, opened: Long, closed: Long, consume: Int = 0, phases: String = "[1]") =
        """{"id":$id,"name":"$name","type":"main","priority":1,"consumeType":"ap","consume":$consume,"afterClear":"close","openedAt":$opened,"closedAt":$closed,"phases":$phases,"phasesNoBattle":[],"flags":[],"releaseConditions":[]}"""

    private fun war(vararg quests: String, name: String = "w") =
        """{"id":1,"priority":1,"longName":"$name","spots":[{"id":1,"name":"s","quests":[${quests.joinToString(
            ",",
        )}]}]}"""

    private fun mission(id: Int, name: String, started: Long, ended: Long, date: Long? = null) =
        """{"id":$id,"name":"$name","dispNo":$id,"startedAt":$started,"endedAt":$ended,"closedAt":$ended,"conds":[""" +
            """{"id":$id,"missionProgressType":"clear","condType":"questClear","targetIds":[5],"targetNum":1}""" +
            (
                date?.let {
                    """,""" +
                        """{"id":$id,"missionProgressType":"open","condType":"date","targetIds":[],"targetNum":$it}"""
                }
                    ?: ""
                ) +
            "]}"

    private fun event(start: Long, vararg missions: String, name: String = "e") =
        """{"id":1,"name":"$name","startedAt":$start,"endedAt":${start + 1000},"missions":[${missions.joinToString(
            ",",
        )}]}"""

    @Test fun `KR quests use JP structure with KR dates`() {
        val kr = war(quest(10, "kr name", 5000, 6000, consume = 99, phases = "[1,2]"))
        val jp = war(quest(10, "jp name", 100, 200, consume = 5, phases = "[1,2,3]"))
        val merged = EventDataMerge.war(kr, jp, 4900)
        val one = EventQuestParser.parseWar(merged.json).oneTime.single()
        assertEquals("kr name", one.name)
        assertEquals(5000, one.openedAt)
        assertEquals(6000, one.closedAt)
        assertEquals(5, one.consume)
        assertEquals(listOf(1, 2, 3), one.battlePhases)
        assertEquals(0, merged.krOnly)
    }

    @Test fun `a JP-only quest is shifted by the event start difference`() {
        val kr = war(quest(10, "kr", 5000, 6000))
        val jp =
            war(quest(10, "jp", 100, 200), quest(11, "jp only", 150, 250), quest(12, "open ended", 0, 99_999_999_999))
        val merged = EventDataMerge.war(kr, jp, 4900)
        val byId = EventQuestParser.parseWar(merged.json).oneTime.associateBy { it.id }
        assertEquals(5050, byId.getValue(11).openedAt)
        assertEquals(5150, byId.getValue(11).closedAt)
        assertEquals("jp only", byId.getValue(11).name)
        assertEquals(0, byId.getValue(12).openedAt)
        assertEquals(99_999_999_999, byId.getValue(12).closedAt)
    }

    @Test fun `a KR-only quest is dropped and counted`() {
        val kr = war(quest(10, "kr", 5000, 6000), quest(13, "kr only", 5000, 6000))
        val jp = war(quest(10, "jp", 100, 200))
        val merged = EventDataMerge.war(kr, jp, 4900)
        assertEquals(listOf(10), EventQuestParser.parseWar(merged.json).oneTime.map { it.id })
        assertEquals(1, merged.krOnly)
    }

    @Test fun `mission names and dates come from KR and the rest from JP`() {
        val kr = event(5000, mission(1, "kr mission", 5000, 5900, date = 5500), name = "kr event")
        val jp = event(100, mission(1, "jp mission", 100, 900, date = 500), mission(2, "jp only", 100, 800, date = 300))
        val merged = EventDataMerge.event(kr, jp)
        val parsed = EventMissionParser.parse(merged.json)
        assertEquals("kr event", parsed.name)
        val m1 = parsed.missions.first { it.id == 1 }
        assertEquals("kr mission", m1.name)
        assertEquals(5900, m1.endedAt)
        assertEquals(5500, m1.gates.openAt)
        val m2 = parsed.missions.first { it.id == 2 }
        assertEquals("jp only", m2.name)
        assertEquals(4900, EventDataMerge.shift(kr, jp))
        assertEquals(5000, m2.startedAt)
        assertEquals(5700, m2.endedAt)
        assertEquals(5200, m2.gates.openAt)
    }

    @Test fun `a KR-only mission is dropped and counted`() {
        val kr = event(5000, mission(1, "a", 5000, 5900), mission(9, "kr only", 5000, 5900))
        val jp = event(100, mission(1, "a", 100, 900))
        val merged = EventDataMerge.event(kr, jp)
        assertEquals(listOf(1), EventMissionParser.parse(merged.json).missions.map { it.id })
        assertEquals(1, merged.krOnly)
    }
}
