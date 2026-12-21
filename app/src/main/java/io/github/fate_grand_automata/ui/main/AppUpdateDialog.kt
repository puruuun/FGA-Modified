package io.github.fate_grand_automata.ui.main

import android.content.Intent
import android.provider.Settings
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.ui.openLinkIntent
import io.github.fate_grand_automata.update.UpdateCoordinator
import io.github.fate_grand_automata.update.UpdateUiState
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

@Composable
fun AppUpdateDialog(updates: UpdateCoordinator) {
    val state by updates.state.collectAsStateWithLifecycle()
    var wifiOnly by remember { mutableStateOf(false) }
    val visible = state.update != null
    LaunchedEffect(visible) {
        while (visible) {
            wifiOnly = updates.dialogTick()
            delay(1.seconds)
        }
    }
    AppUpdateDialogContent(
        state = state,
        wifiOnly = wifiOnly,
        onUpdateNow = updates::updateNow,
        onLater = updates::later,
        onSkip = updates::skip,
        onDismiss = updates::dismiss,
        onCancelDownload = updates::cancelDownload,
        onUnknownSourcesHandled = updates::unknownSourcesExplained,
    )
}

@Composable
fun AppUpdateDialogContent(
    state: UpdateUiState,
    wifiOnly: Boolean,
    onUpdateNow: () -> Unit,
    onLater: () -> Unit,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
    onCancelDownload: () -> Unit,
    onUnknownSourcesHandled: () -> Unit,
) {
    val release = state.update ?: return
    val context = LocalContext.current
    val size = Formatter.formatShortFileSize(context, release.apkSize)

    if (state.explainUnknownSources) {
        AlertDialog(
            onDismissRequest = onUnknownSourcesHandled,
            title = { Text(stringResource(R.string.github_update_unknown_sources_title)) },
            text = { Text(stringResource(R.string.github_update_unknown_sources_message)) },
            confirmButton = {
                TextButton(onClick = {
                    onUnknownSourcesHandled()
                    runCatching {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                "package:${context.packageName}".toUri(),
                            ),
                        )
                    }
                }) { Text(stringResource(R.string.github_update_open_settings)) }
            },
            dismissButton = {
                TextButton(onClick = onUnknownSourcesHandled) { Text(stringResource(R.string.github_update_later)) }
            },
        )
        return
    }

    val download = state.download
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.github_update_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val message = when {
                    state.installing -> stringResource(R.string.github_update_installing)

                    !state.inAppInstall -> stringResource(
                        R.string.github_update_message,
                        BuildConfig.VERSION_NAME,
                        release.version,
                    )

                    state.ready -> stringResource(
                        R.string.github_update_ready,
                        BuildConfig.VERSION_NAME,
                        release.version,
                    )

                    else -> stringResource(
                        R.string.github_update_message_install,
                        BuildConfig.VERSION_NAME,
                        release.version,
                        size,
                    )
                }
                Text(message)
                if (state.inAppInstall && download == null && !state.installing && wifiOnly) {
                    Text(
                        stringResource(R.string.github_update_wifi_only),
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("update-wifi-only"),
                    )
                }
                if (state.failed) {
                    Text(stringResource(R.string.github_update_failed), color = MaterialTheme.colorScheme.error)
                }
                if (state.downloadFailed) {
                    Text(
                        stringResource(R.string.github_update_download_failed),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (download != null) {
                    LinearProgressIndicator(
                        progress = { if (download.total > 0) download.bytes.toFloat() / download.total else 0f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        stringResource(
                            R.string.github_update_downloading,
                            Formatter.formatShortFileSize(context, download.bytes),
                            Formatter.formatShortFileSize(context, download.total),
                        ),
                    )
                }
            }
        },
        confirmButton = {
            FlowRow(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                if (download != null) {
                    TextButton(onClick = onCancelDownload) { Text(stringResource(R.string.github_update_cancel)) }
                } else if (state.inAppInstall && !state.installing) {
                    TextButton(
                        onClick = onUpdateNow,
                        enabled = !wifiOnly,
                        modifier = Modifier.testTag("update-now"),
                    ) { Text(stringResource(R.string.github_update_now)) }
                }
                TextButton(onClick = {
                    onDismiss()
                    context.openLinkIntent(release.releaseUrl)
                }) { Text(stringResource(R.string.github_update_open)) }
                if (!state.installing && download == null) {
                    TextButton(onClick = onLater) { Text(stringResource(R.string.github_update_later)) }
                    TextButton(onClick = onSkip) { Text(stringResource(R.string.github_update_skip)) }
                }
            }
        },
    )
}
