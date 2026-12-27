package io.github.fate_grand_automata.ui.more

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.SupportFilterProfileCore
import io.github.fate_grand_automata.prefs.core.SupportFilterScope
import io.github.fate_grand_automata.prefs.core.SupportFilterServer
import io.github.fate_grand_automata.ui.battle_config_list.ServerChip
import io.github.fate_grand_automata.ui.icon
import io.github.fate_grand_automata.ui.prefs.Preference
import io.github.fate_grand_automata.ui.prefs.remember

private val SupportFilterServer.label: Int
    get() = when (this) {
        SupportFilterServer.KR -> R.string.support_filter_server_kr
        SupportFilterServer.JP -> R.string.support_filter_server_jp
    }

@Composable
internal fun List<SupportFilterProfileCore>.matchingProfiles(
    matches: (SupportFilterScope) -> Boolean,
): List<SupportFilterProfileCore> {
    val visible = mutableListOf<SupportFilterProfileCore>()
    for (profile in this) {
        key(profile.id) {
            val scope by profile.scope.remember()
            if (matches(scope)) visible.add(profile)
        }
    }
    return visible
}

@Composable
internal fun SupportFilterTabs(selected: SupportFilterScope, select: (SupportFilterScope) -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (scope in SupportFilterScope.entries) {
            ServerChip(
                label = stringResource(scope.server?.label ?: R.string.support_filter_show_all),
                selected = selected == scope,
                tag = "supportListFilter:tab:$scope",
                onClick = { select(scope) },
            )
        }
    }
}

@Composable
internal fun SupportFilterServerSetting(profile: SupportFilterProfileCore) {
    var selected by profile.scope.remember()
    var expanded by remember { mutableStateOf(false) }
    Box {
        Preference(
            title = stringResource(R.string.p_battle_config_server),
            summary = stringResource(selected.server?.label ?: R.string.support_filter_all_servers),
            icon = icon(Icons.Default.Public),
            modifier = Modifier.testTag("supportListFilter:server"),
            onClick = { expanded = true },
            trailing = { Icon(Icons.Default.ArrowDropDown, contentDescription = null) },
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            for (scope in SupportFilterScope.entries) {
                DropdownMenuItem(
                    text = { Text(stringResource(scope.server?.label ?: R.string.support_filter_all_servers)) },
                    trailingIcon = { if (scope == selected) Icon(Icons.Default.Check, contentDescription = null) },
                    onClick = {
                        selected = scope
                        expanded = false
                    },
                    modifier = Modifier.testTag("supportListFilter:scope:$scope"),
                )
            }
        }
    }
}

@Composable
internal fun SupportFilterDestination(dismiss: () -> Unit, apply: (SupportFilterServer) -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.support_filter_choose_destination)) },
        text = {
            Column {
                for (server in SupportFilterServer.entries) {
                    TextButton(
                        onClick = { apply(server) },
                        modifier = Modifier.fillMaxWidth().testTag("supportListFilter:apply:$server"),
                    ) {
                        Text(stringResource(server.label))
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}
