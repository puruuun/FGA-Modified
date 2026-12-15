package io.github.fate_grand_automata.ui.settings

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EventRepeat
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Public
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.ui.icon
import io.github.fate_grand_automata.ui.prefs.ListPreference
import io.github.fate_grand_automata.ui.prefs.Preference
import io.github.fate_grand_automata.ui.prefs.SwitchPreference
import io.github.fate_grand_automata.ui.prefs.remember
import io.github.fate_grand_automata.util.stringRes

internal const val WEEKLY_ROUTE_SWITCH_TAG = "weekly-route-switch"

fun LazyListScope.battleGroup(prefs: PrefsCore, goToWeeklySettings: () -> Unit = {}) {
    item {
        prefs.gameServerRaw.ListPreference(
            title = stringResource(R.string.p_game_server),
            icon = icon(Icons.Default.Public),
            entries =
            mapOf(PrefsCore.GAME_SERVER_AUTO_DETECT to stringResource(R.string.p_game_server_auto_detect))
                .plus(
                    GameServers.values.associate {
                        it.serialize() to stringResource(it.stringRes)
                    },
                ),
        )
    }

    item {
        prefs.storySkip.SwitchPreference(
            title = stringResource(R.string.p_story_skip),
            summary = stringResource(R.string.p_story_skip_summary),
            icon = icon(Icons.Default.FastForward),
        )
    }

    item {
        prefs.stopOnCEGet.SwitchPreference(
            title = stringResource(R.string.p_stop_on_ce_get),
            summary = stringResource(R.string.p_stop_on_ce_get_summary),
            icon = icon(R.drawable.ic_card),
        )
    }

    item {
        prefs.stopOnFirstClearRewards.SwitchPreference(
            title = stringResource(R.string.p_stop_on_first_clear_rewards),
            icon = icon(R.drawable.ic_gift),
        )
    }

    item {
        prefs.screenshotDrops.SwitchPreference(
            title = stringResource(R.string.p_screenshot_drops),
            summary = stringResource(R.string.p_screenshot_drops_summary),
            icon = icon(R.drawable.ic_screenshot),
        )
    }

    item {
        prefs.screenshotDropsUnmodified.SwitchPreference(
            title = stringResource(R.string.p_screenshot_drops_unmodified),
            summary = stringResource(R.string.p_screenshot_drops_unmodified_summary),
            icon = icon(R.drawable.ic_screenshot),
        )
    }
    item {
        prefs.screenshotBond.SwitchPreference(
            title = stringResource(R.string.p_screenshot_bond),
            summary = stringResource(R.string.p_screenshot_bond_summary),
            icon = icon(R.drawable.ic_screenshot),
        )
    }

    item {
        prefs.hideSQInAPResources.SwitchPreference(
            title = stringResource(R.string.p_hide_sq_in_resource),
            summary = stringResource(R.string.p_hide_sq_in_resource_summary),
            icon = icon(R.drawable.ic_apple),
        )
    }

    item {
        val useShizuku by prefs.useShizuku.remember()
        prefs.weeklyRouteFeatureEnabled.SwitchPreference(
            title = stringResource(R.string.p_weekly_route_feature_enabled),
            summary = if (useShizuku) stringResource(R.string.p_weekly_route_shizuku_off) else "",
            icon = icon(R.drawable.ic_gift),
            enabled = !useShizuku,
            modifier = Modifier.testTag(WEEKLY_ROUTE_SWITCH_TAG),
        )
    }
    item {
        prefs.bondTrackingFeatureEnabled.SwitchPreference(
            title = stringResource(R.string.p_bond_tracking_feature_enabled),
            icon = icon(R.drawable.ic_gift),
        )
    }
    item {
        prefs.questItemControl.enabled.SwitchPreference(
            title = stringResource(R.string.p_enable_quest_item_control),
            icon = icon(R.drawable.ic_gift),
        )
    }
    item {
        Preference(
            title = stringResource(R.string.weekly_route_settings),
            icon = icon(Icons.Default.EventRepeat),
            onClick = goToWeeklySettings,
        )
    }
}
