package io.github.fate_grand_automata.ui.home

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val TWO_COLUMN_MIN_WIDTH = 840.dp

internal fun useTwoColumns(contentWidth: Dp): Boolean = contentWidth >= TWO_COLUMN_MIN_WIDTH

internal val THREE_COLUMN_MIN_WIDTH = 960.dp

internal fun useThreeColumns(contentWidth: Dp): Boolean = contentWidth >= THREE_COLUMN_MIN_WIDTH

internal data class PairWidths(val left: Int, val right: Int)

internal fun pairWidths(total: Int, gap: Int, leftPresent: Boolean, rightPresent: Boolean): PairWidths = when {
    leftPresent && rightPresent -> {
        val left = ((total - gap) / 2).coerceAtLeast(0)
        PairWidths(left, (total - gap - left).coerceAtLeast(0))
    }

    leftPresent -> PairWidths(total, 0)

    rightPresent -> PairWidths(0, total)

    else -> PairWidths(0, 0)
}
