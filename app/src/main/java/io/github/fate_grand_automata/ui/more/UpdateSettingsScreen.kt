package io.github.fate_grand_automata.ui.more

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.Heading
import io.github.fate_grand_automata.ui.icon
import io.github.fate_grand_automata.ui.prefs.Preference
import io.github.fate_grand_automata.ui.prefs.SwitchPreference
import io.github.fate_grand_automata.ui.prefs.remember
import io.github.fate_grand_automata.update.ManualCheckState
import io.github.fate_grand_automata.update.UpdateCoordinator
import io.github.fate_grand_automata.update.UpdatePolicy

@Composable
fun UpdateSettingsScreen(
    prefs: PrefsCore,
    updates: UpdateCoordinator,
    sdk: Int = android.os.Build.VERSION.SDK_INT,
    installedVersion: String = BuildConfig.VERSION_NAME,
) {
    val checking by prefs.checkForUpdates.remember()
    val manual by updates.manualCheck.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { updates.manualResultSeen() }
    CappedWidth {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Heading(stringResource(R.string.p_update_settings))
            Preference(
                title = stringResource(R.string.p_update_check_now),
                summary = when (val state = manual) {
                    ManualCheckState.Checking -> stringResource(R.string.p_update_check_now_checking)
                    is ManualCheckState.UpToDate -> stringResource(R.string.p_update_check_now_latest, state.version)
                    ManualCheckState.NetworkFailure -> stringResource(R.string.p_update_check_now_network)
                    ManualCheckState.RateLimited -> stringResource(R.string.p_update_check_now_rate_limit)
                    else -> stringResource(R.string.p_update_check_now_summary, installedVersion)
                },
                icon = icon(Icons.Default.SystemUpdate),
                enabled = manual != ManualCheckState.Checking,
                onClick = { updates.checkNow() },
                modifier = Modifier.testTag("update-check-now"),
            )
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
