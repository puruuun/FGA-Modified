package io.github.fate_grand_automata.ui.more

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.captureFeaturesAvailable
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.account.ArchiveReportIcon
import io.github.fate_grand_automata.ui.icon
import io.github.fate_grand_automata.ui.prefs.InlineSubStepperRow
import io.github.fate_grand_automata.ui.prefs.Preference
import io.github.fate_grand_automata.ui.prefs.SwitchPreference
import io.github.fate_grand_automata.ui.prefs.remember
import io.github.fate_grand_automata.ui.settings.SettingsViewModel

internal const val TOOLS_LIST_TAG = "tools-list"
internal const val TOOLS_WALKTHROUGH_TAG = "tools:walkthrough"

@Composable
fun ToolsScreen(
    vm: SettingsViewModel = viewModel(),
    openWalkthrough: () -> Unit,
    navigateToGainsTracker: () -> Unit,
    navigateToFriendManager: () -> Unit,
    navigateToSupportListFilter: () -> Unit,
    navigateToScriptManagement: () -> Unit,
    navigateToArchive: () -> Unit,
) {
    ToolsContent(
        prefs = vm.prefsCore,
        openWalkthrough = openWalkthrough,
        goToGainsTracker = navigateToGainsTracker,
        goToFriendManager = navigateToFriendManager,
        goToSupportListFilter = navigateToSupportListFilter,
        goToArchive = navigateToArchive,
        additionalTools = { AdditionalTools(vm, navigateToScriptManagement) },
    )
}

@Composable
internal fun ToolsContent(
    prefs: PrefsCore,
    openWalkthrough: () -> Unit,
    goToGainsTracker: () -> Unit = {},
    goToFriendManager: () -> Unit = {},
    goToSupportListFilter: () -> Unit = {},
    goToArchive: () -> Unit = {},
    additionalTools: @Composable () -> Unit = {},
) {
    val captureEnabled by prefs.captureTrackerEnabled.asFlow()
        .collectAsState(initial = prefs.captureTrackerEnabled.get())
    val captureAvailable = captureFeaturesAvailable(captureEnabled, Build.VERSION.SDK_INT)
    CappedWidth {
        Column(
            modifier = Modifier.fillMaxSize(),
        ) {
            Card(
                modifier = Modifier
                    .padding(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
            ) {
                LazyColumn(
                    modifier = Modifier.testTag(TOOLS_LIST_TAG),
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    item {
                        Preference(
                            title = stringResource(R.string.tools_event_walkthrough),
                            icon = icon(Icons.Default.Flag),
                            onClick = openWalkthrough,
                            modifier = Modifier.testTag(TOOLS_WALKTHROUGH_TAG),
                        )
                    }
                    item {
                        Preference(
                            title = stringResource(R.string.archive_title),
                            icon = icon(ArchiveReportIcon),
                            onClick = goToArchive,
                            modifier = Modifier.testTag("tools:archive"),
                        )
                    }
                    item { additionalTools() }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        item {
                            Preference(
                                title = stringResource(R.string.capture_title),
                                icon = icon(Icons.Default.VpnKey),
                                onClick = goToGainsTracker,
                            )
                            if (captureAvailable) {
                                Preference(
                                    title = stringResource(R.string.friends_title),
                                    icon = icon(Icons.Default.People),
                                    onClick = goToFriendManager,
                                )
                                Preference(
                                    title = stringResource(R.string.support_list_filter),
                                    icon = icon(Icons.Default.FilterList),
                                    onClick = goToSupportListFilter,
                                    modifier = Modifier.testTag("more:supportListFilter"),
                                )
                            }
                        }
                    }
                    item {
                        prefs.missionPopupClear.SwitchPreference(
                            title = stringResource(R.string.p_mission_popup_clear),
                            summary = stringResource(R.string.p_mission_popup_clear_summary),
                            icon = icon(Icons.Default.TouchApp),
                        )
                    }
                    item {
                        val enabled by prefs.missionPopupClear.remember()
                        var seconds by prefs.missionPopupClearSeconds.remember()
                        val resources = LocalResources.current
                        InlineSubStepperRow(
                            title = stringResource(R.string.p_mission_popup_clear_seconds),
                            value = seconds,
                            onValueChange = { seconds = it },
                            valueRange = 1..60,
                            enabled = enabled,
                            valueRepresentation = {
                                resources.getString(R.string.p_mission_popup_clear_seconds_value, it)
                            },
                            modifier = Modifier.testTag("mission-popup-clear-seconds"),
                            titleTestTag = "mission-popup-clear-seconds-title",
                        )
                    }
                }
            }
        }
    }
}
