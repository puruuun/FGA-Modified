package io.github.fate_grand_automata.scripts.event

import kotlin.test.Test
import kotlin.test.assertEquals

class EventDetailTest {
    @Test
    fun missionEventIsMission() {
        assertEquals(listOf(EventKind.Mission), EventInfoFixtures.detail(80608).kinds)
    }

    @Test
    fun pointEventIsPoint() {
        assertEquals(listOf(EventKind.Point), EventInfoFixtures.detail(80639).kinds)
    }

    @Test
    fun lotteryEventIsLottery() {
        assertEquals(listOf(EventKind.Lottery), EventInfoFixtures.detail(80586).kinds)
    }

    @Test
    fun eventWithNoneIsEmpty() {
        assertEquals(emptyList(), EventInfoFixtures.detail(80520).kinds)
    }

    @Test
    fun severalKindsComeInMissionPointLotteryOrder() {
        val text = """{"id":1,"lotteries":[{"id":1,"cost":{"item":{"id":5},"amount":1}}],""" +
            """"rewards":[{"groupId":0,"point":10,"gifts":[]}],"missions":[{"id":1001,"name":"m","dispNo":1}]}"""
        assertEquals(
            listOf(EventKind.Mission, EventKind.Point, EventKind.Lottery),
            EventDetailParser.parse(text).kinds,
        )
    }

    @Test
    fun lotteryFieldsAreRead() {
        val l = EventInfoFixtures.detail(80586).lotteries.single()
        assertEquals(2, l.costAmount)
        assertEquals(94151101L, l.costItemId)
        assertEquals(false, l.limited)
        assertEquals(true, 10 in l.boxIndexes)
    }

    @Test
    fun eachRouletteBoxHoldsThreeHundredDraws() {
        val l = EventInfoFixtures.detail(80586).lotteries.single()
        assertEquals((0..10).associateWith { 300 }, l.boxSizes)
    }

    @Test
    fun pointGroupNamesComeFromPointGroups() {
        val d = EventInfoFixtures.detail(80511)
        assertEquals(setOf(8051101, 8051102, 8051103), d.pointGroupNames.keys)
    }
}
