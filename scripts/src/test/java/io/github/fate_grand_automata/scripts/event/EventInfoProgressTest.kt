package io.github.fate_grand_automata.scripts.event

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EventInfoProgressTest {
    private val gunma = EventInfoFixtures.detail(80639)
    private val steps = gunma.rewards.sortedBy { it.point }

    private fun account(value: Long, event: Int = 80639, group: Int = 0) =
        EventAccountData(points = listOf(UserPointEntry(event, group, value)))

    @Test
    fun theFixtureHasTwoHundredStepsEndingAtThreeMillion() {
        assertEquals(200, steps.size)
        assertEquals(3_000_000L, steps.last().point)
    }

    @Test
    fun zeroPointsAchievesNothingAndTheFirstRewardIsNext() {
        val g = EventInfo.points(gunma, account(0)).single()
        assertEquals(0, g.achievedSteps)
        assertEquals(steps.first(), g.nextReward)
        assertEquals(steps.first().point, g.remaining)
        assertEquals(0L, g.points)
    }

    @Test
    fun exactlyAStepsPointsAchievesIt() {
        val step = steps[4]
        val g = EventInfo.points(gunma, account(step.point)).single()
        assertEquals(5, g.achievedSteps)
        assertEquals(steps[5], g.nextReward)
        assertEquals(steps[5].point - step.point, g.remaining)
    }

    @Test
    fun oneBelowAStepDoesNotAchieveIt() {
        val step = steps[4]
        val g = EventInfo.points(gunma, account(step.point - 1)).single()
        assertEquals(4, g.achievedSteps)
        assertEquals(step, g.nextReward)
        assertEquals(1L, g.remaining)
    }

    @Test
    fun atTheFinalPointsEveryStepIsAchievedAndThereIsNoNextReward() {
        val g = EventInfo.points(gunma, account(3_000_000)).single()
        assertEquals(200, g.achievedSteps)
        assertNull(g.nextReward)
        assertNull(g.remaining)
    }

    @Test
    fun aboveTheFinalPointsStaysComplete() {
        val g = EventInfo.points(gunma, account(9_999_999)).single()
        assertEquals(200, g.achievedSteps)
        assertNull(g.nextReward)
    }

    @Test
    fun withoutAccountDataOnlyTheStepCountAndLastPointAreKnown() {
        val g = EventInfo.points(gunma, null).single()
        assertEquals(200, g.totalSteps)
        assertEquals(3_000_000L, g.lastPoint)
        assertNull(g.points)
        assertNull(g.achievedSteps)
        assertNull(g.nextReward)
        assertNull(g.remaining)
    }

    @Test
    fun eachPointGroupGetsItsOwnLineMatchedByGroupId() {
        val d = EventInfoFixtures.detail(80511)
        val rows = listOf(
            UserPointEntry(80511, 8051101, 1),
            UserPointEntry(80511, 8051103, 1_000_000),
            UserPointEntry(80511, 99, 777),
            UserPointEntry(80512, 8051102, 55),
        )
        val groups = EventInfo.points(d, EventAccountData(points = rows))
        assertEquals(listOf(8051101, 8051102, 8051103), groups.map { it.groupId })
        assertEquals(listOf(1L, 0L, 1_000_000L), groups.map { it.points })
        assertEquals(d.pointGroupNames[8051101], groups[0].name)
        assertEquals(groups[2].totalSteps, groups[2].achievedSteps)
    }

    @Test
    fun aUserRowWithoutAMatchingRewardGroupIsDropped() {
        val d = EventInfoFixtures.detail(80511)
        val groups = EventInfo.points(d, EventAccountData(points = listOf(UserPointEntry(80511, 99, 777))))
        assertTrue(groups.none { it.groupId == 99 })
        assertEquals(3, groups.size)
        assertTrue(groups.all { it.points == 0L })
    }

    private val lottery = EventInfoFixtures.detail(80586)
    private val coin = 94151101L

    private fun coins(n: Long?) = n?.let { EventAccountData(items = mapOf(coin to it)) } ?: EventAccountData()

    @Test
    fun exactMultipleOfCoinsGivesThatManyDraws() {
        val l = EventInfo.lotteries(lottery, coins(10)).single()
        assertEquals(10L, l.held)
        assertEquals(2, l.costPerDraw)
        assertEquals(5L, l.draws)
    }

    @Test
    fun aRemainderIsRoundedDown() {
        assertEquals(5L, EventInfo.lotteries(lottery, coins(11)).single().draws)
    }

    @Test
    fun zeroCoinsGivesZeroDraws() {
        assertEquals(0L, EventInfo.lotteries(lottery, coins(0)).single().draws)
    }

    @Test
    fun drawsAreSplitIntoFullBoxesAndARemainder() {
        val l = EventInfo.lotteries(lottery, coins(4321)).single()
        assertEquals(2160L, l.draws)
        assertEquals(300, l.drawsPerBox)
        assertEquals(7L, l.boxes)
        assertEquals(60L, l.extraDraws)
    }

    @Test
    fun drawsForExactlyTwoBoxesLeaveNoRemainder() {
        val l = EventInfo.lotteries(lottery, coins(1200)).single()
        assertEquals(2L, l.boxes)
        assertEquals(0L, l.extraDraws)
    }

    @Test
    fun withoutAccountDataTheBoxSizeIsKnownButNotTheRounds() {
        val l = EventInfo.lotteries(lottery, null).single()
        assertEquals(300, l.drawsPerBox)
        assertEquals(null, l.boxes)
        assertEquals(null, l.extraDraws)
    }

    @Test
    fun aLimitedRouletteNeverCountsMoreBoxesThanItHas() {
        val limited = lottery.copy(
            lotteries = listOf(DetailLottery(1, coin, 1, true, listOf(1, 2), mapOf(1 to 10, 2 to 10))),
        )
        val l = EventInfo.lotteries(limited, coins(100)).single()
        assertEquals(2L, l.boxes)
        assertEquals(0L, l.extraDraws)
    }

    @Test
    fun oneCoinIsNotEnoughForADraw() {
        assertEquals(0L, EventInfo.lotteries(lottery, coins(1)).single().draws)
    }

    @Test
    fun anItemMissingFromTheTableCountsAsZero() {
        val l = EventInfo.lotteries(lottery, EventAccountData()).single()
        assertEquals(0L, l.held)
        assertEquals(0L, l.draws)
    }

    @Test
    fun withoutAccountDataHeldAndDrawsAreUnknown() {
        val l = EventInfo.lotteries(lottery, null).single()
        assertNull(l.held)
        assertNull(l.draws)
    }

    @Test
    fun theBoxLineIsAlwaysNotConfirmed() {
        for (n in listOf(null, 0L, 7L, 100L)) {
            assertEquals(BoxState.NotConfirmed, EventInfo.lotteries(lottery, coins(n)).single().box)
        }
    }

    @Test
    fun progressCombinesKindsPointsAndLotteries() {
        val p = EventInfo.progress(lottery, coins(4))
        assertEquals(listOf(EventKind.Lottery), p.kinds)
        assertEquals(emptyList(), p.points)
        assertEquals(2L, p.lotteries.single().draws)
    }
}
