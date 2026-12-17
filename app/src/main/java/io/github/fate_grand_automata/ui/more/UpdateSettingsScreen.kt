package io.github.fate_grand_automata.ui.more

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.Heading
import io.github.fate_grand_automata.ui.icon
import io.github.fate_grand_automata.ui.prefs.SwitchPreference
import io.github.fate_grand_automata.ui.prefs.remember
import io.github.fate_grand_automata.update.UpdatePolicy

@Composable
fun UpdateSettingsScreen(prefs: PrefsCore, sdk: Int = android.os.Build.VERSION.SDK_INT) {
    val checking by prefs.checkForUpdates.remember()
    val automatic by prefs.updateAutomatically.remember()
    CappedWidth {
        Column(Modifier.fillMaxSize()) {
            Heading(stringResource(R.string.p_update_settings))
            prefs.checkForUpdates.SwitchPreference(
                title = stringResource(R.string.p_check_for_updates),
                summary = stringResource(R.string.p_check_for_updates_summary),
                icon = icon(Icons.Default.SystemUpdate),
                modifier = Modifier.testTag("update-check"),
            )
            if (UpdatePolicy.inAppInstallSupported(sdk)) {
                prefs.updateAutomatically.SwitchPreference(
                    title = stringResource(R.string.p_update_automatically),
                    summary = stringResource(R.string.p_update_automatically_summary),
                    icon = icon(Icons.Default.SystemUpdate),
                    enabled = checking,
                    modifier = Modifier.testTag("update-automatically"),
                )
                prefs.updateOnMobileData.SwitchPreference(
                    title = stringResource(R.string.p_update_on_mobile_data),
                    summary = stringResource(R.string.p_update_on_mobile_data_summary),
                    icon = icon(Icons.Default.SystemUpdate),
                    enabled = checking,
                    modifier = Modifier.testTag("update-mobile-data"),
                )
            }
        }
    }
}
