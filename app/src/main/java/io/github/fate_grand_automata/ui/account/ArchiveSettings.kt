package io.github.fate_grand_automata.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R

@Composable
internal fun ArchiveSettings(
    enabled: Boolean,
    label: String?,
    custom: Boolean,
    pending: Int,
    warning: String?,
    overflow: Boolean,
    busy: Boolean,
    result: Int?,
    onEnabled: (Boolean) -> Unit,
    onPick: () -> Unit,
    onDefault: () -> Unit,
    onAcknowledge: () -> Unit,
    onLogs: () -> Unit,
    onImport: (() -> Unit)?,
    dismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.archive_storage)) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.archive_auto), Modifier.weight(1f))
                    Switch(enabled, onEnabled, Modifier.testTag("archive-toggle"))
                }
                ArchiveInfo(R.string.archive_auto_help)
                TextButton(onClick = onLogs, modifier = Modifier.testTag("archive-logs")) {
                    Text(stringResource(R.string.archive_logs))
                }
                HorizontalDivider()
                if (label != null) Text("$label/capture/archive", style = MaterialTheme.typography.bodyMedium)
                warning?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (pending > 0) Text(stringResource(R.string.archive_pending, pending))
                if (overflow) TextButton(onClick = onAcknowledge) { Text(stringResource(R.string.archive_dismiss)) }
                ArchiveInfo(R.string.archive_privacy)
                TextButton(onClick = onPick, modifier = Modifier.testTag("archive-pick")) {
                    Text(stringResource(R.string.archive_pick_folder))
                }
                if (custom) {
                    TextButton(onClick = onDefault) { Text(stringResource(R.string.archive_default_folder)) }
                }
                ArchiveInfo(R.string.archive_folder_help)
                if (onImport != null) {
                    HorizontalDivider()
                    ArchiveInfo(R.string.archive_import_help)
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    result?.let { Text(stringResource(it)) }
                    TextButton(
                        onClick = onImport,
                        enabled = enabled && !busy,
                        modifier = Modifier.testTag("archive-import"),
                    ) {
                        Text(stringResource(R.string.archive_import))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = dismiss) { Text(stringResource(android.R.string.ok)) }
        },
    )
}

@Composable
private fun ArchiveInfo(id: Int) = Text(stringResource(id), style = MaterialTheme.typography.bodySmall)
