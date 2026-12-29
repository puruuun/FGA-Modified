package io.github.fate_grand_automata.ui.more

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.RecentChangePrefsCore
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.Heading
import io.github.fate_grand_automata.ui.WhileScreenVisible
import io.github.fate_grand_automata.ui.home.homeItemKeys
import io.github.fate_grand_automata.ui.prefs.remember

internal fun homeSettingsPeriodTag(days: Int) = "home-settings-period:$days"

internal fun homeSettingsServerTag(server: String) = "home-settings-server:$server"

internal const val HOME_SETTINGS_ITEMS_TAG = "home-settings-items"

@Composable
fun HomeSettingsScreen(prefs: PrefsCore) = WhileScreenVisible {
    val picker: HomeItemPickerViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    val data by picker.data.collectAsStateWithLifecycle(ItemPickerData(pickerGroups(emptyList())))
    HomeSettingsContent(prefs, data)
}

@Composable
internal fun HomeSettingsContent(prefs: PrefsCore, pickerData: ItemPickerData) {
    var stored by prefs.recentChange.periodDays.remember()
    var storedItems by prefs.recentChange.items.remember()
    var storedServer by prefs.recentChange.eventServer.remember()
    var picking by rememberSaveable { mutableStateOf(false) }
    val period = RecentChangePrefsCore.normalize(stored)
    val server = RecentChangePrefsCore.normalizeEventServer(storedServer)
    val selected = homeItemKeys(storedItems)
    CappedWidth {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Heading(stringResource(R.string.home_settings_title))
            Text(
                stringResource(R.string.home_recent_change_period),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.titleSmall,
            )
            Column(Modifier.selectableGroup()) {
                RecentChangePrefsCore.choices.forEach { days ->
                    Row(
                        Modifier.fillMaxWidth()
                            .testTag(homeSettingsPeriodTag(days))
                            .selectable(selected = period == days, role = Role.RadioButton) { stored = days }
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = period == days, onClick = null)
                        Text(
                            pluralStringResource(R.plurals.home_recent_change_days, days, days),
                            Modifier.padding(start = 16.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
            Column(
                Modifier.fillMaxWidth()
                    .testTag(HOME_SETTINGS_ITEMS_TAG)
                    .clickable { picking = true }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(stringResource(R.string.home_recent_change_items), style = MaterialTheme.typography.titleSmall)
                Text(
                    pluralStringResource(R.plurals.home_recent_change_items_count, selected.size, selected.size),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                stringResource(R.string.home_events_server),
                Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                style = MaterialTheme.typography.titleSmall,
            )
            Column(Modifier.selectableGroup()) {
                RecentChangePrefsCore.eventServerChoices.forEach { choice ->
                    Row(
                        Modifier.fillMaxWidth()
                            .testTag(homeSettingsServerTag(choice))
                            .selectable(selected = server == choice, role = Role.RadioButton) { storedServer = choice }
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = server == choice, onClick = null)
                        Text(
                            stringResource(serverLabel(choice)),
                            Modifier.padding(start = 16.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }
    }
    if (picking) {
        HomeItemPickerDialog(
            data = pickerData,
            selected = selected,
            onChange = { storedItems = RecentChangePrefsCore.encodeItems(it) },
            onReset = { storedItems = "" },
            onDismiss = { picking = false },
        )
    }
}

private fun serverLabel(choice: String) = when (choice) {
    RecentChangePrefsCore.EVENT_SERVER_JP -> R.string.home_events_server_jp
    RecentChangePrefsCore.EVENT_SERVER_BOTH -> R.string.home_events_server_both
    else -> R.string.home_events_server_kr
}
