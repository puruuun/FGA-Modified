package io.github.fate_grand_automata.capture

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EventInfoReaderTest {
    private fun raw(
        events: String? = "[]",
        points: String? = null,
        raids: String? = null,
        missions: String? = null,
        quests: String? = null,
        items: String? = null,
        boxGacha: String? = null,
    ) = EventInfoRawTables(events, points, raids, missions, quests, items, 1, boxGacha)

    @Test
    fun eventsAreReadWithTheirFirstJoinedTime() {
        val d = eventAccountData(raw("""[{"eventId":7,"createdAt":50},{"eventId":0,"createdAt":1}]"""), null)
        assertEquals(listOf(7 to 50L), d.events.map { it.eventId to it.createdAt })
        assertTrue(d.points.isEmpty())
    }

    @Test
    fun onlyTheEventsOwnPointsRaidsAndMissionsAreRead() {
        val d = eventAccountData(
            raw(
                points = """[{"eventId":7,"groupId":0,"value":10},{"eventId":8,"groupId":0,"value":99}]""",
                raids = """[{"eventId":7,"day":1,"damage":5},{"eventId":8,"day":1,"damage":6}]""",
                missions = """[{"missionId":7001,"missionProgressType":5,"updatedAt":3},""" +
                    """{"missionId":8001,"missionProgressType":5}]""",
            ),
            7,
        )
        assertEquals(listOf(10L), d.points.map { it.value })
        assertEquals(listOf(5L), d.raids.map { it.damage })
        assertEquals(listOf(7001), d.missions.map { it.missionId })
        assertEquals(3L, d.missions.single().updatedAt)
    }

    @Test
    fun questsAndItemsAreReadOnlyWhenWanted() {
        val d = eventAccountData(
            raw(
                quests = """[{"questId":1,"clearNum":4},{"questId":2,"clearNum":9}]""",
                items = """[{"itemId":10,"num":5},{"itemId":11,"num":6}]""",
            ),
            7,
            setOf(2),
            setOf(10L),
        )
        assertEquals(mapOf(2 to 9), d.questClears)
        assertEquals(mapOf(10L to 5L), d.items)
    }

    @Test
    fun noQuestIdsSkipsQuestLookupsAndStillReadsLotteryData() {
        val lookups = mutableListOf<Int>()
        val noQuests = object : Set<Int> by emptySet<Int>() {
            override fun contains(element: Int): Boolean {
                lookups += element
                return false
            }
        }
        val d = eventAccountData(
            raw(
                quests = """[{"questId":1,"clearNum":4},{"questId":2,"clearNum":9}]""",
                items = """[{"itemId":10,"num":5}]""",
                boxGacha = realRow,
            ),
            80646,
            noQuests,
            setOf(10L),
            setOf(806461),
        )
        assertEquals(emptyList(), lookups)
        assertTrue(d.questClears.isEmpty())
        assertEquals(mapOf(10L to 5L), d.items)
        assertEquals(33, d.boxGacha.getValue(806461).drawNum)
    }

    @Test
    fun missingTablesGiveEmptyData() {
        val d = eventAccountData(raw(null), 7, setOf(1), setOf(1L))
        assertTrue(d.events.isEmpty() && d.points.isEmpty() && d.questClears.isEmpty() && d.items.isEmpty())
    }

    private val realRow = """[{"script":{},"userId":1,"boxGachaId":806461,"resetNum":1,"drawNum":33,""" +
        """"isReset":false,"boxIndex":0,"flag":0}]"""

    @Test
    fun theBoxGachaRowOfTheLotteryIsRead() {
        val d = eventAccountData(raw(boxGacha = realRow), 80646, lotteryIds = setOf(806461))
        val row = d.boxGacha.getValue(806461)
        assertEquals(1, row.resetNum)
        assertEquals(33, row.drawNum)
        assertEquals(0, row.boxIndex)
    }

    @Test
    fun aBoxGachaRowOfAnotherLotteryIsIgnored() {
        val d = eventAccountData(raw(boxGacha = realRow), 80646, lotteryIds = setOf(806462))
        assertTrue(d.boxGacha.isEmpty())
    }

    @Test
    fun withoutTheBoxGachaTableThereIsNoBoxProgress() {
        val d = eventAccountData(raw(), 80646, lotteryIds = setOf(806461))
        assertTrue(d.boxGacha.isEmpty())
    }
}
