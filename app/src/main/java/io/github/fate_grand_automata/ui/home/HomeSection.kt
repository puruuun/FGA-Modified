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
