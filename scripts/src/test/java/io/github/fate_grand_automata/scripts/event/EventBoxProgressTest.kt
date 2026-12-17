package io.github.fate_grand_automata.scripts.event

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EventBoxProgressTest {
    private val sizes = (0..10).associateWith { 300 }

    private fun lottery(limited: Boolean = false, boxSizes: Map<Int, Int> = sizes) =
        DetailLottery(806461, 1L, 1, limited, boxSizes.keys.toList(), boxSizes)

    private fun row(resetNum: Int = 1, drawNum: Int = 33, boxIndex: Int = 0) =
        UserBoxGachaEntry(806461, resetNum, drawNum, boxIndex)

    private fun total(spins: Long, row: UserBoxGachaEntry = row(), l: DetailLottery = lottery()) =
        checkNotNull(EventInfo.boxProgress(l, row, spins)).total

    @Test
    fun currentBoxIsTheRowPosition() {
        val p = checkNotNull(EventInfo.boxProgress(lottery(), row(), 0))
        assertEquals(1, p.currentBox)
        assertEquals(33, p.drawn)
        assertEquals(300, p.boxSize)
    }

    @Test
    fun spinsInsideTheBoxAdvanceTheDrawCount() {
        assertEquals(BoxPosition(1, 55), total(22))
    }

    @Test
    fun spinsPastTheBoxRollIntoTheNextBox() {
        assertEquals(BoxPosition(2, 83), total(350))
    }

    @Test
    fun spinsThatFillTheBoxExactlyStayOnItsFullPosition() {
        assertEquals(BoxPosition(1, 300), total(267))
    }

    @Test
    fun oneSpinPastAFullBoxStartsTheNextOne() {
        assertEquals(BoxPosition(2, 1), total(268))
    }

    @Test
    fun noSpinsKeepTheCurrentPosition() {
        assertEquals(BoxPosition(1, 33), total(0))
    }

    @Test
    fun manyBoxesRollThroughTheRepeatingBox() {
        assertEquals(BoxPosition(4, 33), total(900))
        assertEquals(BoxPosition(14, 300), total(267 + 300L * 13))
        assertEquals(BoxPosition(15, 1), total(267 + 300L * 13 + 1))
    }

    @Test
    fun laterBoxesUseTheirOwnSize() {
        val l = lottery(boxSizes = mapOf(0 to 100, 1 to 200, 2 to 400))
        assertEquals(BoxPosition(2, 50), total(150, row(drawNum = 0), l))
        assertEquals(BoxPosition(3, 5), total(305, row(drawNum = 0), l))
        assertEquals(400, checkNotNull(EventInfo.boxProgress(l, row(drawNum = 0), 305)).totalBoxSize)
        assertEquals(BoxPosition(4, 400), total(1100, row(drawNum = 0), l))
    }

    @Test
    fun aLimitedLotteryStopsAtItsLastFullBox() {
        val l = lottery(limited = true, boxSizes = mapOf(0 to 100, 1 to 100))
        assertEquals(BoxPosition(2, 100), total(5000, row(drawNum = 0), l))
    }

    @Test
    fun theCurrentBoxSizeFollowsTheRowBoxIndex() {
        val l = lottery(boxSizes = mapOf(0 to 100, 1 to 200))
        val p = checkNotNull(EventInfo.boxProgress(l, row(resetNum = 2, drawNum = 10, boxIndex = 1), 0))
        assertEquals(200, p.boxSize)
    }

    @Test
    fun aLotteryWithoutBoxSizesGivesNoProgress() {
        assertNull(EventInfo.boxProgress(lottery(boxSizes = emptyMap()), row(), 5))
    }

    @Test
    fun lotteriesUseOnlyTheRowOfTheirOwnId() {
        val detail = EventInfoFixtures.detail(80586)
        val l = detail.lotteries.single()
        val withRow = EventAccountData(
            items = mapOf(l.costItemId to l.costAmount * 22L),
            boxGacha = mapOf(l.id to UserBoxGachaEntry(l.id, 1, 33, 0)),
        )
        assertEquals(BoxPosition(1, 55), EventInfo.lotteries(detail, withRow).single().boxProgress?.total)
        val other = EventAccountData(boxGacha = mapOf(l.id + 1 to UserBoxGachaEntry(l.id + 1, 1, 33, 0)))
        assertNull(EventInfo.lotteries(detail, other).single().boxProgress)
        assertNull(EventInfo.lotteries(detail, null).single().boxProgress)
    }
}
