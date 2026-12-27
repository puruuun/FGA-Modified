package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.modules.FpSellGrid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FpSellGridTest {
    private fun grid(
        count: Int,
        pitch: Int,
        cardHeight: Int,
        frame: IntRange,
        contrast: (Int) -> Int = { 30 },
    ): FpSellGrid.Result {
        val origin = 169
        val columns = List(count) { 5 + it * 937 / count }
        val visible = columns.takeLast((count + 1) / 2)
        val data = ByteArray(925 * 551)
        for (y in 0 until 551) {
            val value = if ((y + origin + 1) % pitch in frame) 10 + contrast(y) else 10
            for (x in visible) data[y * 925 + x] = value.toByte()
        }
        return assertNotNull(FpSellGrid.read(data, 925, 551, columns, origin, pitch, cardHeight))
    }

    @Test fun `five and six columns can be readable without being seven`() {
        assertEquals(FpSellGrid.Result(false, listOf(199, 399, 599), true), grid(5, 200, 180, 21..154))
        assertEquals(FpSellGrid.Result(false, listOf(165, 331, 497, 663), true), grid(6, 166, 150, 17..128))
    }

    @Test fun `frame contrast must reach the threshold`() {
        val tops = listOf(141, 283, 425, 567, 709)
        assertEquals(FpSellGrid.Result(false, tops), grid(7, 142, 126, 15..110) { 29 })
        assertEquals(FpSellGrid.Result(true, tops), grid(7, 142, 126, 15..110))
    }

    @Test fun `clipped bands contribute only their visible rows`() {
        val top = grid(7, 142, 126, 15..110) { y -> if (y < 83) 34 else 29 }
        val bottom = grid(5, 200, 180, 21..154) { y -> if (y >= 451) 34 else 29 }
        assertEquals(FpSellGrid.Result(true, listOf(141, 283, 425, 567, 709)), top)
        assertEquals(FpSellGrid.Result(false, listOf(199, 399, 599), true), bottom)
    }

    @Test fun `equal scores keep the first row alignment`() {
        assertEquals(FpSellGrid.Result(true, listOf(142, 284, 426, 568, 710)), grid(7, 142, 126, 15..111))
    }

    @Test fun `empty pixels and incomplete borders never count as a card`() {
        val w = 132
        val h = 92
        val blank = ByteArray(w * h)
        assertFalse(FpSellGrid.present(blank, w, h, 8, 116))
        val border = blank.copyOf()
        for (y in 0 until h) {
            border[y * w + 8] = 200.toByte()
            border[y * w + 123] = 200.toByte()
        }
        assertTrue(FpSellGrid.present(border, w, h, 8, 116))
        for (y in h / 2 until h) border[y * w + 123] = 0
        assertFalse(FpSellGrid.present(border, w, h, 8, 116))
    }

    @Test fun `one row phase covers every fully visible row at every scroll offset`() {
        val w = 925
        val h = 551
        val origin = 169
        val cols = (0..6).map { 3 + (it * 133.25).toInt() }
        for (phase in 0 until 142 step 7) {
            val data = ByteArray(w * h)
            for (y in 0 until h) {
                if ((y + origin - phase).mod(142) in 0..125) {
                    for (x in cols) data[y * w + x] = 200.toByte()
                }
            }
            val result = assertNotNull(FpSellGrid.read(data, w, h, cols, origin, 142, 126))
            assertTrue(result.seven)
            val expected = generateSequence(phase) { it + 142 }.takeWhile { it + 126 <= 720 }.filter { it >= 169 }
            for (top in expected) {
                assertTrue(
                    result.tops.any {
                        kotlin.math.abs(it - top) <= 8
                    },
                    "$phase $top ${result.tops}",
                )
            }
        }
        assertNull(FpSellGrid.read(byteArrayOf(), 0, h, cols, origin, 142, 126))
        assertFalse(assertNotNull(FpSellGrid.read(ByteArray(w * h), w, h, cols, origin, 142, 126)).seven)
    }
}
