package io.github.fate_grand_automata.ui.home

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeLayoutLogicTest {
    @Test
    fun oneColumnJustBelowEightHundredFortyDp() = assertFalse(useTwoColumns(839.dp))

    @Test
    fun twoColumnsFromEightHundredFortyDp() = assertTrue(useTwoColumns(840.dp))

    @Test
    fun aPhoneAndATabletInPortraitStayInOneColumn() {
        assertFalse(useTwoColumns(360.dp))
        assertFalse(useTwoColumns(720.dp))
    }

    @Test
    fun aTabletInLandscapeGetsTwoColumns() = assertTrue(useTwoColumns(1020.dp))

    @Test
    fun twoColumnsJustBelowNineHundredSixtyDp() = assertFalse(useThreeColumns(959.dp))

    @Test
    fun threeColumnsFromNineHundredSixtyDp() = assertTrue(useThreeColumns(960.dp))

    @Test
    fun aTwoColumnWidthIsNotThreeColumns() = assertFalse(useThreeColumns(TWO_COLUMN_MIN_WIDTH))

    @Test
    fun twoPresentBlocksShareTheWidthAroundTheGap() {
        val widths = pairWidths(1000, 16, leftPresent = true, rightPresent = true)
        assertEquals(PairWidths(492, 492), widths)
    }

    @Test
    fun aLoneLeftBlockSpansTheFullWidth() =
        assertEquals(PairWidths(1000, 0), pairWidths(1000, 16, leftPresent = true, rightPresent = false))

    @Test
    fun aLoneRightBlockSpansTheFullWidth() =
        assertEquals(PairWidths(0, 1000), pairWidths(1000, 16, leftPresent = false, rightPresent = true))

    @Test
    fun noBlockTakesNoWidth() =
        assertEquals(PairWidths(0, 0), pairWidths(1000, 16, leftPresent = false, rightPresent = false))
}
