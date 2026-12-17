package io.github.fate_grand_automata.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

internal val HomeEdge = 16.dp
internal val HomeSectionGap = 24.dp
internal val HomeHeaderGap = 8.dp
internal val HomeColumnGap = 16.dp

internal const val HOME_SECTION_TITLE_TAG = "home-section-title"

@Composable
internal fun HomeSection(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(top = HomeSectionGap)) {
        HomeSectionHeader(title)
        Spacer(Modifier.height(HomeHeaderGap))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(HomeHeaderGap))
        content()
    }
}

@Composable
internal fun HomeSectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.testTag(HOME_SECTION_TITLE_TAG),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

internal val HomeRowPadding = 6.dp

@Composable
internal fun HomePadded(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = HomeEdge)) { content() }
}

@Composable
internal fun HomeColumns(left: @Composable () -> Unit, right: @Composable () -> Unit, modifier: Modifier = Modifier) {
    Layout(
        content = {
            Box { left() }
            Box { right() }
        },
        modifier = modifier.fillMaxWidth().padding(horizontal = HomeEdge),
    ) { measurables, constraints ->
        val total = constraints.maxWidth
        val gap = HomeColumnGap.roundToPx()
        val half = pairWidths(total, gap, leftPresent = true, rightPresent = true)
        val leftPresent = runCatching { measurables[0].minIntrinsicHeight(half.left) > 0 }.getOrDefault(true)
        val rightPresent = runCatching { measurables[1].minIntrinsicHeight(half.right) > 0 }.getOrDefault(true)
        val widths = pairWidths(total, gap, leftPresent, rightPresent)
        val left = measurables[0].measure(Constraints(maxWidth = widths.left))
        val right = measurables[1].measure(Constraints(maxWidth = widths.right))
        val height = maxOf(left.height, right.height)
        layout(total, height) {
            var x = 0
            if (leftPresent) {
                left.placeRelative(x, 0)
                x += widths.left + gap
            }
            if (rightPresent) right.placeRelative(x, 0)
        }
    }
}

@Composable
internal fun HomeBalancedColumns(
    left: @Composable () -> Unit,
    right: @Composable () -> Unit,
    shorter: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(
        content = {
            Box { left() }
            Box { right() }
            Box { shorter() }
        },
        modifier = modifier.fillMaxWidth().padding(horizontal = HomeEdge),
    ) { measurables, constraints ->
        val total = constraints.maxWidth
        val gap = HomeColumnGap.roundToPx()
        val half = pairWidths(total, gap, leftPresent = true, rightPresent = true)
        val leftPresent = runCatching { measurables[0].minIntrinsicHeight(half.left) > 0 }.getOrDefault(true)
        val rightPresent = runCatching { measurables[1].minIntrinsicHeight(half.right) > 0 }.getOrDefault(true)
        val widths = pairWidths(total, gap, leftPresent, rightPresent)
        val left = measurables[0].measure(Constraints(maxWidth = widths.left))
        val right = measurables[1].measure(Constraints(maxWidth = widths.right))
        val underRight = rightPresent && (!leftPresent || right.height < left.height)
        val extra = measurables[2].measure(Constraints(maxWidth = if (underRight) widths.right else widths.left))
        val leftHeight = left.height + if (underRight) 0 else extra.height
        val rightHeight = right.height + if (underRight) extra.height else 0
        layout(total, maxOf(leftHeight, rightHeight)) {
            val rightX = if (leftPresent) widths.left + gap else 0
            if (leftPresent) left.placeRelative(0, 0)
            if (rightPresent) right.placeRelative(rightX, 0)
            if (underRight) extra.placeRelative(rightX, right.height) else extra.placeRelative(0, left.height)
        }
    }
}

@Composable
internal fun HomeMasonry(columns: Int, blocks: List<@Composable () -> Unit>, modifier: Modifier = Modifier) {
    Layout(
        content = { blocks.forEach { block -> Box { block() } } },
        modifier = modifier.fillMaxWidth().padding(horizontal = HomeEdge),
    ) { measurables, constraints ->
        val total = constraints.maxWidth
        val gap = HomeColumnGap.roundToPx()
        val width = ((total - gap * (columns - 1)) / columns).coerceAtLeast(0)
        val heights = IntArray(columns)
        val placed = measurables.map { measurable ->
            val placeable = measurable.measure(Constraints(maxWidth = width))
            val column = heights.indices.minBy { heights[it] }
            val y = heights[column]
            if (placeable.height > 0) heights[column] += placeable.height
            Triple(placeable, column, y)
        }
        layout(total, heights.maxOrNull() ?: 0) {
            placed.forEach { (placeable, column, y) -> placeable.placeRelative(column * (width + gap), y) }
        }
    }
}
