package io.github.fate_grand_automata.ui.main

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.ui.VectorIcon
import io.github.fate_grand_automata.ui.icon

/** The screens reachable from the navigation bar, in the order it shows them. */
enum class TopLevelDestination(
    val route: Route,
    @StringRes val label: Int,
    val icon: VectorIcon,
    val unselectedIcon: VectorIcon = icon,
) {
    Home(Route.Home, R.string.nav_home, icon(Icons.Default.Home), icon(Icons.Outlined.Home)),
    BattleConfigs(Route.BattleConfigList, R.string.p_battle_config, icon(R.drawable.ic_swords)),
    Logs(Route.Logs, R.string.p_logs, icon(Icons.Default.History), icon(Icons.Outlined.History)),
    Tools(Route.Tools, R.string.nav_tools, icon(Icons.Default.Extension), icon(Icons.Outlined.Extension)),
    Options(Route.MoreOptions, R.string.nav_options, icon(Icons.Default.Settings), icon(Icons.Outlined.Settings)),
    ;

    companion object {
        fun of(route: Route?) = entries.firstOrNull { it.route == route }
    }
}

internal const val MAIN_NAVIGATION_BAR_TAG = "main-navigation-bar"
internal const val MAIN_NAVIGATION_RAIL_TAG = "main-navigation-rail"

internal fun mainTabTag(destination: TopLevelDestination) = "main-tab:${destination.name}"

internal fun mainTabIconTag(destination: TopLevelDestination) = "main-tab-icon:${destination.name}"

internal fun mainTabBarTag(destination: TopLevelDestination) = "main-tab-bar:${destination.name}"

private const val SELECTION_MILLIS = 150
private val IconLabelGap = 2.dp
private val RailItemGap = 20.dp
private val RailChildSpacing = 4.dp
private val RailBarShape = RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)
private val BottomBarShape = RoundedCornerShape(1.5.dp)
private val BottomBarLabelGap = 4.dp
private val ItemShape = RoundedCornerShape(12.dp)

/** The navigation bar for narrow screens, shown below the content. */
@Composable
fun MainNavigationBar(selected: TopLevelDestination, onSelect: (TopLevelDestination) -> Unit) {
    NavigationBar(Modifier.testTag(MAIN_NAVIGATION_BAR_TAG)) {
        TopLevelDestination.entries.forEach { destination ->
            BarItem(
                destination = destination,
                label = stringResource(destination.label),
                selected = destination == selected,
                onClick = { onSelect(destination) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** The navigation rail for wide screens, shown beside the content. */
@Composable
fun MainNavigationRail(selected: TopLevelDestination, onSelect: (TopLevelDestination) -> Unit) {
    NavigationRail(Modifier.testTag(MAIN_NAVIGATION_RAIL_TAG).fillMaxHeight().verticalScroll(rememberScrollState())) {
        Spacer(Modifier.weight(1f))

        TopLevelDestination.entries.forEachIndexed { index, destination ->
            if (index > 0) Spacer(Modifier.height(RailItemGap - RailChildSpacing * 2))
            RailItem(destination, destination == selected) { onSelect(destination) }
        }

        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun navTint(selected: Boolean): Color = animateColorAsState(
    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
    tween(SELECTION_MILLIS),
    label = "navigation-tint",
).value

@Composable
private fun NavIcon(destination: TopLevelDestination, selected: Boolean, tint: Color, width: Dp) {
    Box(
        modifier = Modifier
            .size(width = width, height = 32.dp)
            .testTag(mainTabIconTag(destination)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            (if (selected) destination.icon else destination.unselectedIcon).asPainter(),
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = tint,
        )
    }
}

@Composable
private fun NavLabel(
    text: String,
    selected: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
    onTextLayout: (TextLayoutResult) -> Unit = {},
) {
    Text(
        text,
        modifier = modifier,
        color = tint,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = if (selected) FontWeight.SemiBold else null,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
        onTextLayout = onTextLayout,
    )
}

@Composable
private fun SelectionBar(destination: TopLevelDestination, visible: Boolean, shape: Shape, modifier: Modifier) {
    Box(modifier) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(SELECTION_MILLIS)),
            exit = fadeOut(tween(SELECTION_MILLIS)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .clip(shape)
                    .background(MaterialTheme.colorScheme.primary)
                    .testTag(mainTabBarTag(destination)),
            )
        }
    }
}

@Composable
private fun RailItem(destination: TopLevelDestination, selected: Boolean, onClick: () -> Unit) {
    val tint = navTint(selected)
    Box(Modifier.width(80.dp).heightIn(min = 48.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(ItemShape)
                .selectable(selected = selected, onClick = onClick, role = Role.Tab)
                .testTag(mainTabTag(destination)),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(IconLabelGap),
            ) {
                NavIcon(destination, selected, tint, 56.dp)
                NavLabel(stringResource(destination.label), selected, tint)
            }
        }
        Box(Modifier.matchParentSize()) {
            SelectionBar(destination, selected, RailBarShape, Modifier.width(4.dp).fillMaxHeight())
        }
    }
}

@Composable
internal fun BarItem(
    destination: TopLevelDestination,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tint = navTint(selected)
    var lines by remember { mutableIntStateOf(2) }
    val lineHeight = with(LocalDensity.current) { MaterialTheme.typography.labelMedium.lineHeight.toDp() }
    Box(
        modifier = modifier
            .heightIn(min = 72.dp)
            .clip(ItemShape)
            .selectable(selected = selected, onClick = onClick, role = Role.Tab)
            .testTag(mainTabTag(destination)),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            NavIcon(destination, selected, tint, 64.dp)
            Spacer(Modifier.height(IconLabelGap))
            NavLabel(label, selected, tint, onTextLayout = { lines = it.lineCount })
            Spacer(Modifier.height(BottomBarLabelGap))
            SelectionBar(destination, selected, BottomBarShape, Modifier.size(width = 32.dp, height = 3.dp))
            Spacer(Modifier.height(lineHeight * (2 - lines).coerceAtLeast(0)))
        }
    }
}
