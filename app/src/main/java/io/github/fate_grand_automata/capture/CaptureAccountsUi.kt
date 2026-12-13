package io.github.fate_grand_automata.capture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.scripts.capture.PlayerName
import io.github.fate_grand_automata.ui.ChaldeaExportAction
import io.github.fate_grand_automata.ui.PLAYER_NAME_MARKER
import io.github.fate_grand_automata.ui.PlayerNameText
import io.github.fate_grand_automata.ui.dialog.FgaDialog
import io.github.fate_grand_automata.ui.playerNameInFormat
import io.github.fate_grand_automata.ui.rememberChaldeaExport
import io.github.fate_grand_automata.util.grouped
import java.text.DateFormat
import java.util.Date

internal fun LazyListScope.captureAccountCards(
    accounts: List<CaptureAccount>,
    currentId: String?,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
) {
    if (accounts.isEmpty()) item { CaptureSummaryCard(null) }
    items(accounts, key = { "capture-account-${it.id}" }) { account ->
        CaptureAccountCard(account, account.id == currentId, onRename, onDelete)
        Spacer(Modifier.height(12.dp))
    }
    item {
        Text(
            stringResource(R.string.capture_chaldea_freshness),
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
internal fun CaptureAccountCard(
    account: CaptureAccount,
    current: Boolean,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
) {
    var rename by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    val export = rememberChaldeaExport(account.id)
    CaptureSummaryCard(
        account.summary,
        account.displayName,
        current,
        server = account.server,
        accountId = account.id,
    ) {
        ChaldeaExportAction(null, export)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { rename = true }) { Text(stringResource(R.string.capture_account_rename)) }
            TextButton(onClick = { delete = true }) { Text(stringResource(R.string.capture_account_delete)) }
        }
    }
    if (rename) {
        CaptureAccountRenameDialog(account, { rename = false }) {
            onRename(account.id, it)
            rename = false
        }
    }
    if (delete) {
        AlertDialog(
            onDismissRequest = { delete = false },
            title = { Text(stringResource(R.string.capture_account_delete)) },
            text = {
                Text(stringResource(R.string.capture_account_delete_message, PlayerName.plain(account.displayName)))
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(account.id)
                    delete = false
                }) {
                    Text(stringResource(R.string.capture_account_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { delete = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

@Composable
internal fun CaptureAccountRenameDialog(account: CaptureAccount, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by remember(account.id) { mutableStateOf(account.displayName) }
    val dialog = FgaDialog(initialValue = true)
    dialog.build(onDismiss = onDismiss) {
        title(stringResource(R.string.capture_account_rename))
        Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                modifier = Modifier.fillMaxWidth(),
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                label = { Text(stringResource(R.string.capture_account_name)) },
            )
            Text(stringResource(R.string.capture_account_name_hint), style = MaterialTheme.typography.bodySmall)
        }
        buttons(onSubmit = { onRename(name) }, onCancel = onDismiss)
    }
}

@Composable
internal fun CaptureSummaryCard(
    summary: AccountSummary?,
    displayName: String? = null,
    current: Boolean = false,
    server: String? = null,
    accountId: String? = null,
    actions: @Composable () -> Unit = {},
) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (summary == null) {
                Text(stringResource(R.string.capture_no_snapshot))
                return@Column
            }
            val format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
            fun time(seconds: Long) = format.format(Date(seconds * 1000))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerNameText(
                    playerNameInFormat(
                        "$PLAYER_NAME_MARKER  Lv.${summary.level.grouped()}",
                        PLAYER_NAME_MARKER,
                        displayName ?: summary.masterName,
                        MaterialTheme.colorScheme.surfaceVariant,
                    ),
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleMedium,
                )
                server?.takeIf { it.isNotBlank() }?.let { code ->
                    Text(
                        code,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.testTag(
                            if (accountId != null) "capture-account-server:$accountId" else "capture-account-server",
                        ),
                    )
                }
            }
            if (current) {
                Text(
                    stringResource(R.string.capture_account_current),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                stringResource(R.string.capture_snapshot_time, time(summary.snapshotTime)),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                stringResource(R.string.capture_last_update, time(summary.lastUpdateTime)),
                style = MaterialTheme.typography.bodySmall,
            )
            actions()
        }
    }
}
