package io.github.fate_grand_automata.ui.more

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.RecentChangePrefsCore
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.Heading
import io.github.fate_grand_automata.ui.prefs.remember

internal fun homeSettingsPeriodTag(days: Int) = "home-settings-period:$days"

@Composable
fun HomeSettingsScreen(prefs: PrefsCore) {
    var stored by prefs.recentChange.periodDays.remember()
    val period = RecentChangePrefsCore.normalize(stored)
    CappedWidth {
        Column(Modifier.fillMaxSize()) {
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
        }
    }
}
