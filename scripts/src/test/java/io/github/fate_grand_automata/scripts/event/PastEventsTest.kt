package io.github.fate_grand_automata.scripts.event

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PastEventsTest {
    private val jp = EventInfoFixtures.list("JP")
    private val after = 1797184800L
    private val during80639 = 1795143600L

    private fun joined(vararg ids: Int) = EventAccountData(events = ids.map { UserEventEntry(it, 1000L + it) })

    @Test
    fun rowsAreNewestEndFirst() {
        val rows = PastEvents.list(jp, joined(80586, 80608, 80639), after) { null }
        val expected = listOf(80639, 80586, 80608).sortedByDescending { id -> jp.first { it.id == id }.endedAt }
        assertEquals(expected, rows.map { it.eventId })
        assertEquals(rows.map { it.endedAt }.sortedDescending(), rows.map { it.endedAt })
    }

    @Test
    fun theRunningEventIsDropped() {
        val rows = PastEvents.list(jp, joined(80639, 80608), during80639) { null }
        assertEquals(listOf(80608), rows.map { it.eventId })
    }

    @Test
    fun aCampaignWithoutWarIdsIsLeftOut() {
        val campaign = BasicEvent(9001, "campaign", "event", 100L, 200L, emptyList())
        val real = jp.first { it.id == 80608 }
        val rows = PastEvents.list(listOf(campaign, real), joined(9001, 80608), after) { null }
        assertEquals(listOf(80608), rows.map { it.eventId })
    }

    @Test
    fun anEventWithWarIdsIsKept() {
        val real = jp.first { it.id == 80608 }
        assertTrue(real.warIds.isNotEmpty())
        val rows = PastEvents.list(listOf(real), joined(80608), after) { null }
        assertEquals(listOf(80608), rows.map { it.eventId })
    }

    @Test
    fun idsNotInTheListAreDropped() {
        val rows = PastEvents.list(jp, joined(80608, 1), after) { null }
        assertEquals(listOf(80608), rows.map { it.eventId })
    }

    @Test
    fun rowsCarryNamePeriodAndFirstJoinedDate() {
        val row = PastEvents.list(jp, joined(80608), after) { null }.single()
        val event = jp.first { it.id == 80608 }
        assertEquals(event.name, row.name)
        assertEquals(event.startedAt, row.startedAt)
        assertEquals(event.endedAt, row.endedAt)
        assertEquals(1000L + 80608, row.joinedAt)
    }

    @Test
    fun theEarliestCreatedAtWinsForDuplicateRows() {
        val account = EventAccountData(events = listOf(UserEventEntry(80608, 500), UserEventEntry(80608, 300)))
        assertEquals(300L, PastEvents.list(jp, account, after) { null }.single().joinedAt)
    }

    @Test
    fun kindsComeOnlyFromTheCachedDetail() {
        val rows = PastEvents.list(jp, joined(80608, 80586), after) { id ->
            if (id == 80608) listOf(EventKind.Mission) else null
        }
        assertEquals(listOf(EventKind.Mission), rows.first { it.eventId == 80608 }.kinds)
        assertNull(rows.first { it.eventId == 80586 }.kinds)
    }

    private val mission = EventInfoFixtures.detail(80608)
    private val ids = mission.missions.map { it.id }

    private fun state(id: Int, type: Int, at: Long = 0) = UserMissionEntry(id, type, at)

    @Test
    fun typesFourAndFiveAreCompletedAndZeroIsNot() {
        val account = EventAccountData(
            missions = listOf(state(ids[0], 5, 100), state(ids[1], 4, 200), state(ids[2], 0, 300)),
        )
        val m = checkNotNull(PastEvents.missions(mission, account))
        assertEquals(2, m.completed)
        assertEquals(ids.size, m.total)
        assertEquals(MissionState.Received, m.rows[0].state)
        assertEquals(100L, m.rows[0].updatedAt)
        assertEquals(MissionState.Achieved, m.rows[1].state)
        assertEquals(MissionState.Incomplete, m.rows[2].state)
        assertNull(m.rows[2].updatedAt)
        assertEquals(false, m.noRecords)
    }

    @Test
    fun aMissionOfAnotherEventIsNotCounted() {
        val foreign = 79999001
        val account = EventAccountData(missions = listOf(state(foreign, 5, 1), state(ids[0], 5, 1)))
        val m = checkNotNull(PastEvents.missions(mission, account))
        assertEquals(1, m.completed)
        assertEquals(ids.size, m.total)
    }

    @Test
    fun aMissionInTheDetailOfAnotherEventIsNotTotalled() {
        val text = """{"id":80608,"missions":[{"id":80608001,"name":"a","dispNo":1},""" +
            """{"id":79999001,"name":"b","dispNo":2}]}"""
        val d = EventDetailParser.parse(text)
        val account = EventAccountData(missions = listOf(state(80608001, 5, 1), state(79999001, 5, 1)))
        val m = checkNotNull(PastEvents.missions(d, account))
        assertEquals(1, m.total)
        assertEquals(1, m.completed)
    }

    @Test
    fun noRecordsAreFlagged() {
        val m = checkNotNull(PastEvents.missions(mission, EventAccountData()))
        assertEquals(0, m.completed)
        assertTrue(m.noRecords)
    }

    @Test
    fun anEventWithoutMissionsHasNoMissionSection() {
        assertNull(PastEvents.missions(EventInfoFixtures.detail(80639), EventAccountData()))
    }

    @Test
    fun raidDamageIsSummedByDay() {
        val account = EventAccountData(
            raids = listOf(
                UserRaidEntry(5, 2, 30),
                UserRaidEntry(5, 1, 10),
                UserRaidEntry(5, 2, 5),
                UserRaidEntry(6, 1, 999),
            ),
        )
        val r = checkNotNull(PastEvents.raid(5, account))
        assertEquals(45L, r.total)
        assertEquals(listOf(1L to 10L, 2L to 35L), r.byDay)
        assertNull(PastEvents.raid(7, account))
    }

    private val war = EventQuestParser.parseWar(
        """{"id":1,"priority":1,"longName":"w","spots":[{"id":1,"name":"s1","quests":[
        {"id":101,"name":"free-a","type":"free","consumeType":"ap","consume":20,"afterClear":"repeatLast","phases":[1,2],"flags":["displayLoopmark"]},
        {"id":102,"name":"free-b","type":"free","consumeType":"ap","consume":20,"afterClear":"repeatLast","phases":[1],"flags":["displayLoopmark"]},
        {"id":103,"name":"free-c","type":"free","consumeType":"ap","consume":20,"afterClear":"repeatLast","phases":[1],"flags":["displayLoopmark"]},
        {"id":104,"name":"story","type":"main","consume":0,"afterClear":"close","phases":[1]},
        {"id":105,"name":"story2","type":"main","consume":0,"afterClear":"close","phases":[1]}
        ]}]}""",
    )

    @Test
    fun freeQuestsAreSortedByClearCountHighestFirst() {
        val q = PastEvents.quests(listOf(war), EventAccountData(questClears = mapOf(101 to 5, 102 to 90, 103 to 0)))
        assertEquals(listOf(102, 101, 103), q.free.map { it.questId })
        assertEquals(listOf(90, 5, 0), q.free.map { it.clears })
    }

    @Test
    fun otherQuestsAreListedOnlyWhenCleared() {
        val q = PastEvents.quests(listOf(war), EventAccountData(questClears = mapOf(104 to 1)))
        assertEquals(listOf(104), q.others.map { it.questId })
    }

    @Test
    fun detailGathersEverythingForAMissionEventWithNoRecords() {
        val d = PastEvents.detail(mission, listOf(war), EventAccountData(questClears = mapOf(101 to 3)))
        assertEquals(listOf(EventKind.Mission), d.kinds)
        assertTrue(checkNotNull(d.missions).noRecords)
        assertNull(d.points)
        assertNull(d.raid)
        assertEquals(3, d.quests.free.first().clears)
    }

    @Test
    fun detailOfAPointEventHasPointsByTheSameRule() {
        val gunma = EventInfoFixtures.detail(80639)
        val points = listOf(UserPointEntry(80639, 0, 3_000_000))
        val d = PastEvents.detail(gunma, emptyList(), EventAccountData(points = points))
        val p = checkNotNull(d.points).single()
        assertEquals(200, p.achievedSteps)
        assertNull(d.missions)
    }
}
