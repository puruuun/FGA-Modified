package io.github.fate_grand_automata.scripts.event

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PastEventsTest {
    private fun event(id: Int, start: Long, end: Long, wars: List<Int>, type: String = "eventQuest") =
        BasicEvent(id, "event $id", type, start, end, wars)

    private val original = event(100, 1000, 2000, listOf(10))
    private val second = event(200, 3000, 4000, listOf(20))
    private val revival = event(300, 5000, 6000, listOf(10))
    private val campaign = event(400, 1000, 2000, listOf(40), type = "questCampaign")
    private val noWars = event(500, 1000, 2000, emptyList())
    private val running = event(600, 7000, 9000, listOf(60))
    private val events = listOf(original, second, revival, campaign, noWars, running)
    private val now = 8000L

    private val index = WarQuestIndex(
        mapOf(
            10 to listOf(1001),
            20 to listOf(2001),
            40 to listOf(4001),
            60 to listOf(6001),
        ),
    )

    private fun list(records: PastEventRecords, index: WarQuestIndex? = this.index) =
        PastEvents.list(events, records, index, now) { null }

    @Test
    fun aPointRecordAloneAddsItsEvent() {
        val rows = list(PastEventRecords(points = listOf(PointRecord(200, 3500, 3600))))
        assertEquals(listOf(200), rows.map { it.eventId })
        assertEquals(3500L, rows.single().joinedAt)
    }

    @Test
    fun aMissionRecordAloneAddsTheEventOfItsIdDividedByAThousand() {
        val rows = list(PastEventRecords(missions = listOf(MissionRecord(200_017, 3700, 3800))))
        assertEquals(listOf(200), rows.map { it.eventId })
        assertEquals(3700L, rows.single().joinedAt)
    }

    @Test
    fun aClearedQuestAloneAddsTheEventThatListsItsWar() {
        val rows = list(PastEventRecords(quests = listOf(QuestRecord(2001, 3, 3100, 3900))))
        assertEquals(listOf(200), rows.map { it.eventId })
        assertEquals(3100L, rows.single().joinedAt)
    }

    private val jp = EventInfoFixtures.list("JP")
    private val jpAfter = 1797184800L

    @Test
    fun aCampaignWithoutWarIdsIsLeftOut() {
        val campaign = BasicEvent(9001, "campaign", "event", 100L, 200L, emptyList())
        val real = jp.first { it.id == 80608 }
        val records =
            PastEventRecords(events = listOf(UserEventEntry(9001, 150), UserEventEntry(80608, real.startedAt)))
        val rows = PastEvents.list(listOf(campaign, real), records, null, jpAfter) { null }
        assertEquals(listOf(80608), rows.map { it.eventId })
    }

    @Test
    fun anEventWithWarIdsIsKept() {
        val real = jp.first { it.id == 80608 }
        assertTrue(real.warIds.isNotEmpty())
        val records = PastEventRecords(events = listOf(UserEventEntry(80608, real.startedAt)))
        val rows = PastEvents.list(listOf(real), records, null, jpAfter) { null }
        assertEquals(listOf(80608), rows.map { it.eventId })
    }

    @Test
    fun aQuestWithoutAClearAddsNothing() {
        assertTrue(list(PastEventRecords(quests = listOf(QuestRecord(2001, 0, 3100, 3900)))).isEmpty())
    }

    @Test
    fun aQuestOutsideTheIndexAddsNothing() {
        assertTrue(list(PastEventRecords(quests = listOf(QuestRecord(9999, 5, 3100, 3900)))).isEmpty())
    }

    @Test
    fun negativeIdsCampaignsAndEventsWithoutWarsAddNothingFromUserEvent() {
        val records = PastEventRecords(
            events = listOf(UserEventEntry(-100, 1500), UserEventEntry(400, 1500), UserEventEntry(500, 1500)),
        )
        assertTrue(list(records).isEmpty())
    }

    @Test
    fun campaignAndWarlessEventsAreNotAddedByOtherRecordsEither() {
        val records = PastEventRecords(
            points = listOf(PointRecord(400, 1500, 1500), PointRecord(500, 1500, 1500)),
            quests = listOf(QuestRecord(4001, 1, 1500, 1500)),
        )
        assertTrue(list(records).isEmpty())
    }

    @Test
    fun aQualifyingUserEventRowStillAddsItsEventWithoutADate() {
        val rows = list(PastEventRecords(events = listOf(UserEventEntry(200, 3500))))
        assertEquals(listOf(200), rows.map { it.eventId })
        assertNull(rows.single().joinedAt)
    }

    @Test
    fun aClearInTheOriginalPeriodDoesNotAddTheRevival() {
        val rows = list(PastEventRecords(quests = listOf(QuestRecord(1001, 2, 1500, 1600))))
        assertEquals(listOf(100), rows.map { it.eventId })
    }

    @Test
    fun aClearOnlyInTheRevivalPeriodAddsOnlyTheRevival() {
        val rows = list(PastEventRecords(quests = listOf(QuestRecord(1001, 2, 5200, 5300))))
        assertEquals(listOf(300), rows.map { it.eventId })
        assertEquals(5200L, rows.single().joinedAt)
    }

    @Test
    fun aClearCreatedInTheOriginalAndUpdatedInTheRevivalAddsBoth() {
        val rows = list(PastEventRecords(quests = listOf(QuestRecord(1001, 9, 1500, 5500))))
        assertEquals(listOf(300, 100), rows.map { it.eventId })
        assertEquals(5500L, rows.first { it.eventId == 300 }.joinedAt)
        assertEquals(1500L, rows.first { it.eventId == 100 }.joinedAt)
    }

    @Test
    fun aClearOutsideEveryPeriodAddsNothing() {
        assertTrue(list(PastEventRecords(quests = listOf(QuestRecord(1001, 2, 2500, 2600)))).isEmpty())
    }

    @Test
    fun aClearOutsideThePeriodOfTheOnlyEventThatListsTheWarAddsNothing() {
        assertTrue(list(PastEventRecords(quests = listOf(QuestRecord(2001, 2, 7500, 7600)))).isEmpty())
    }

    @Test
    fun aClearWithoutTimesIsGivenToEveryEventThatListsTheWar() {
        val rows = list(PastEventRecords(quests = listOf(QuestRecord(1001, 2, 0, 0))))
        assertEquals(listOf(300, 100), rows.map { it.eventId })
        assertTrue(rows.all { it.joinedAt == null })
    }

    @Test
    fun withoutTheIndexOnlyPointsMissionsAndUserEventAddEvents() {
        val records = PastEventRecords(
            points = listOf(PointRecord(200, 3500, 3600)),
            missions = listOf(MissionRecord(100_001, 1100, 1200)),
            quests = listOf(QuestRecord(1001, 2, 5200, 5300)),
        )
        assertEquals(listOf(200, 100), list(records, index = null).map { it.eventId })
        assertEquals(listOf(300, 200, 100), list(records).map { it.eventId })
    }

    @Test
    fun rowsAreLatestEndFirst() {
        val records = PastEventRecords(
            missions = listOf(MissionRecord(100_001, 1100, 1200)),
            points = listOf(PointRecord(200, 3100, 3100), PointRecord(300, 5100, 5100)),
        )
        assertEquals(listOf(300, 200, 100), list(records).map { it.eventId })
    }

    @Test
    fun theRunningEventIsLeftOut() {
        val records = PastEventRecords(
            points = listOf(PointRecord(600, 7100, 7100), PointRecord(200, 3100, 3100)),
            quests = listOf(QuestRecord(6001, 1, 7200, 7200)),
            events = listOf(UserEventEntry(600, 7000)),
        )
        assertEquals(listOf(200), list(records).map { it.eventId })
    }

    @Test
    fun idsNotInTheListAreLeftOut() {
        val records =
            PastEventRecords(points = listOf(PointRecord(777, 3100, 3100)), events = listOf(UserEventEntry(1, 1)))
        assertTrue(list(records).isEmpty())
    }

    @Test
    fun rowsCarryNameAndPeriodOfTheListing() {
        val row = list(PastEventRecords(points = listOf(PointRecord(200, 3500, 3500)))).single()
        assertEquals(second.name, row.name)
        assertEquals(second.startedAt, row.startedAt)
        assertEquals(second.endedAt, row.endedAt)
    }

    @Test
    fun theDateIsTheEarliestPointOrMissionTimeInsideThePeriod() {
        val records = PastEventRecords(
            points = listOf(PointRecord(200, 2900, 3600)),
            missions = listOf(MissionRecord(200_001, 3400, 4500)),
            quests = listOf(QuestRecord(2001, 1, 3050, 3050)),
        )
        assertEquals(3400L, list(records).single().joinedAt)
    }

    @Test
    fun theQuestTimeIsUsedOnlyWhenNoPointOrMissionTimeFallsInThePeriod() {
        val records = PastEventRecords(
            points = listOf(PointRecord(200, 2900, 4100)),
            quests = listOf(QuestRecord(2001, 1, 2950, 3300)),
        )
        assertEquals(3300L, list(records).single().joinedAt)
    }

    @Test
    fun thereIsNoDateWhenNoRecordTimeFallsInThePeriod() {
        val records = PastEventRecords(points = listOf(PointRecord(200, 2900, 4100)))
        assertNull(list(records).single().joinedAt)
    }

    @Test
    fun kindsComeOnlyFromTheCachedDetail() {
        val records = PastEventRecords(points = listOf(PointRecord(200, 3100, 3100), PointRecord(100, 1100, 1100)))
        val rows = PastEvents.list(events, records, index, now) { id ->
            if (id == 200) listOf(EventKind.Mission) else null
        }
        assertEquals(listOf(EventKind.Mission), rows.first { it.eventId == 200 }.kinds)
        assertNull(rows.first { it.eventId == 100 }.kinds)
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
