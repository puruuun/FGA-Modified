package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.scripts.event.DetailLottery
import io.github.fate_grand_automata.scripts.event.DetailMission
import io.github.fate_grand_automata.scripts.event.EventDetail
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRouletteTest {
    private val running = listOf(BasicEvent(80646, "Roulette", "eventQuest", 0, 100, listOf(1)))
    private val lottery = DetailLottery(806461, 9000, 2, false, listOf(0), mapOf(0 to 300))

    private fun detail(vararg lotteries: DetailLottery) =
        EventDetail(80646, "Roulette", emptyList(), emptyList(), emptyList(), emptyMap(), lotteries.toList())

    private fun raw(box: String?, coins: Long?) = EventInfoRawTables(
        events = "[]",
        points = null,
        raids = null,
        missions = null,
        quests = null,
        items = coins?.let { """[{"itemId":9000,"num":$it},{"itemId":1,"num":5}]""" },
        snapshotTime = 1,
        boxGacha = box,
    )

    private fun row(id: Int, reset: Int, drawn: Int, index: Int = 0) =
        """{"boxGachaId":$id,"resetNum":$reset,"drawNum":$drawn,"boxIndex":$index}"""

    private fun lines(raw: EventInfoRawTables, detail: EventDetail? = detail(lottery)) =
        runBlocking { homeRouletteLines(raw, running) { detail } }

    @Test
    fun coinsFirstFillTheCurrentBox() {
        val result = lines(raw("[${row(806461, 1, 33)}]", 44))
        assertEquals(listOf(RouletteLine(80646, 1, 55, 300)), result)
    }

    @Test
    fun coinsRollIntoTheNextBox() {
        val result = lines(raw("[${row(806461, 1, 33)}]", 700))
        assertEquals(listOf(RouletteLine(80646, 2, 83, 300)), result)
    }

    @Test
    fun withoutABoxRowThereIsNoLine() {
        assertTrue(lines(raw(null, 44)).isEmpty())
        assertTrue(lines(raw("[]", 44)).isEmpty())
    }

    @Test
    fun anotherLotterysRowIsIgnored() {
        assertTrue(lines(raw("[${row(806462, 1, 33)}]", 44)).isEmpty())
    }

    @Test
    fun anEventWithoutALotteryGivesNoLine() {
        val missionOnly = EventDetail(
            80646,
            "Roulette",
            emptyList(),
            listOf(DetailMission(1, "m", 1)),
            emptyList(),
            emptyMap(),
            emptyList(),
        )
        assertTrue(lines(raw("[${row(806461, 1, 33)}]", 44), missionOnly).isEmpty())
    }

    @Test
    fun anUnreadableDetailGivesNoLine() {
        assertTrue(lines(raw("[${row(806461, 1, 33)}]", 44), null).isEmpty())
    }

    @Test
    fun noCoinRowMeansNoSpinsBeyondThePosition() {
        val result = lines(raw("[${row(806461, 1, 33)}]", null))
        assertEquals(listOf(RouletteLine(80646, 1, 33, 300)), result)
    }
}
