package io.github.fate_grand_automata.ui.main

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.ui.VectorIcon
import io.github.fate_grand_automata.ui.icon

/** The screens reachable from the navigation bar, in the order it shows them. */
enum class TopLevelDestination(val route: Route, @StringRes val label: Int, val icon: VectorIcon) {
    Home(Route.Home, R.string.nav_home, icon(Icons.Default.Home)),
    BattleConfigs(Route.BattleConfigList, R.string.p_battle_config, icon(R.drawable.ic_swords)),
    Logs(Route.Logs, R.string.p_logs, icon(Icons.Default.History)),
    Tools(Route.Tools, R.string.nav_tools, icon(Icons.Default.Build)),
    Options(Route.MoreOptions, R.string.nav_options, icon(Icons.Default.Settings)),
    ;

    companion object {
        fun of(route: Route?) = entries.firstOrNull { it.route == route }
    }
}

internal const val MAIN_NAVIGATION_BAR_TAG = "main-navigation-bar"
internal const val MAIN_NAVIGATION_RAIL_TAG = "main-navigation-rail"

internal fun mainTabTag(destination: TopLevelDestination) = "main-tab:${destination.name}"

/** The navigation bar for narrow screens, shown below the content. */
@Composable
fun MainNavigationBar(selected: TopLevelDestination, onSelect: (TopLevelDestination) -> Unit) {
    NavigationBar(Modifier.testTag(MAIN_NAVIGATION_BAR_TAG)) {
        TopLevelDestination.entries.forEach { destination ->
            NavigationBarItem(
                selected = destination == selected,
                onClick = { onSelect(destination) },
                icon = { Icon(destination.icon.asPainter(), contentDescription = null) },
                modifier = Modifier.testTag(mainTabTag(destination)),
                // Every label takes two lines, so a label that wraps doesn't push its icon above the others
                label = { NavigationLabel(destination, minLines = 2) },
            )
        }
    }
}

/** The navigation rail for wide screens, shown beside the content. */
@Composable
fun MainNavigationRail(selected: TopLevelDestination, onSelect: (TopLevelDestination) -> Unit) {
    NavigationRail(Modifier.testTag(MAIN_NAVIGATION_RAIL_TAG)) {
        Spacer(Modifier.weight(1f))

        TopLevelDestination.entries.forEach { destination ->
            NavigationRailItem(
                selected = destination == selected,
                onClick = { onSelect(destination) },
                icon = { Icon(destination.icon.asPainter(), contentDescription = null) },
                modifier = Modifier.testTag(mainTabTag(destination)),
                label = { NavigationLabel(destination) },
            )
        }

        Spacer(Modifier.weight(1f))
    }
}

@Composable
private fun NavigationLabel(destination: TopLevelDestination, minLines: Int = 1) {
    Text(
        stringResource(destination.label),
        minLines = minLines,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center,
    )
}
