package io.github.fate_grand_automata.scripts.event

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class WarQuestIndexTest {
    private val export = """[
        {"id":10,"name":"a","coordinates":[[1,2]],"spots":[
            {"id":1,"name":"s1","quests":[{"id":1001,"name":"q","phases":[1,2],"gifts":[{"id":1}]},{"id":1002}]},
            {"id":2,"quests":[{"id":1003,"releaseConditions":[{"type":"questClear","targetId":1001}]}]}
        ]},
        {"id":20,"spots":[{"id":3,"quests":[{"id":2001}]}]},
        {"id":30,"banner":null,"spots":[{"id":4,"quests":[{"id":3001},{"id":3002}]}]}
    ]"""

    private fun parse(text: String, wanted: Set<Int>) = WarQuestIndex.parse(text.byteInputStream(), wanted)

    @Test
    fun theParserKeepsOnlyTheWantedWars() {
        val index = assertNotNull(parse(export, setOf(10, 30, 99)))
        assertEquals(setOf(10, 30), index.questsByWar.keys)
        assertEquals(listOf(1001, 1002, 1003), index.questsByWar[10])
        assertEquals(listOf(10), index.warsOf(1003))
        assertEquals(emptyList(), index.warsOf(2001))
        assertEquals(5, index.questCount)
    }

    @Test
    fun aQuestListedByTwoWarsMapsToBoth() {
        val index = WarQuestIndex(mapOf(10 to listOf(1), 11 to listOf(1, 2)))
        assertEquals(setOf(10, 11), index.warsOf(1).toSet())
    }

    @Test
    fun aMalformedExportGivesNoIndex() {
        assertNull(parse(export.dropLast(40), setOf(10)))
        assertNull(parse("""{"id":10}""", setOf(10)))
        assertNull(parse("not json", setOf(10)))
        assertNull(parse("", setOf(10)))
        assertNull(parse("""[{"id":"x","spots":5}]""", setOf(10)))
    }

    @Test
    fun theStoredIndexRoundTrips() {
        val index = assertNotNull(parse(export, setOf(10, 20)))
        val back = assertNotNull(WarQuestIndex.decode(index.encode()))
        assertEquals(index.questsByWar, back.questsByWar)
    }

    @Test
    fun aStoredIndexOfAnotherVersionOrBrokenTextIsNotUsed() {
        assertNull(WarQuestIndex.decode("""{"version":0,"wars":[{"id":10,"quests":[1]}]}"""))
        assertNull(WarQuestIndex.decode("""{"version":1,"wars":[{"id":10,"quests":[1]"""))
        assertNull(WarQuestIndex.decode("[]"))
    }

    @Test
    fun theWantedWarsComeFromQualifyingEventsOnly() {
        val events = listOf(
            BasicEvent(1, "a", "eventQuest", 0, 100, listOf(10, 11)),
            BasicEvent(2, "b", "questCampaign", 0, 100, listOf(20)),
            BasicEvent(3, "c", "eventQuest", 0, EventListing.MAX_PERIOD_SECONDS + 1, listOf(30)),
            BasicEvent(4, "d", "eventQuest", 0, 100, emptyList()),
        )
        assertEquals(setOf(10, 11), WarQuestIndex.wantedWars(events))
    }
}
