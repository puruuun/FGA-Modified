package io.github.fate_grand_automata.capture

import android.app.Activity
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.ui.OnResume
import io.github.fate_grand_automata.ui.PlayerNameText
import io.github.fate_grand_automata.util.grouped
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Date

data class CaptureMainState(
    val showButton: Boolean = false,
    val running: Boolean = false,
    val profiles: List<CaptureAccount> = emptyList(),
    val now: Long = System.currentTimeMillis() / 1000,
)

class CaptureMainActions(
    val state: CaptureMainState,
    val toggle: () -> Unit,
    val withAgreement: (Boolean, () -> Unit) -> Unit,
)

@Composable
fun rememberCaptureMain(
    prefs: PrefsCore,
    onStartFinished: (Boolean) -> Unit = {},
    openSettings: () -> Unit,
): CaptureMainActions {
    val context = LocalContext.current
    val enabled by prefs.captureTrackerEnabled.asFlow().collectAsStateWithLifecycle(
        initialValue = prefs.captureTrackerEnabled.get(),
    )
    val jpEnabled by prefs.captureJpRoot.asFlow().collectAsStateWithLifecycle(initialValue = prefs.captureJpRoot.get())
    val running by CaptureTracker.running.collectAsStateWithLifecycle()
    val accounts by CaptureTracker.accounts.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val finishStart by rememberUpdatedState(onStartFinished)
    var awaitingStart by rememberSaveable { mutableStateOf(false) }
    val agreement = rememberCaptureAgreement(prefs) { finishStart(false) }
    LaunchedEffect(awaitingStart) {
        if (awaitingStart) {
            val started = withTimeoutOrNull(30_000) { CaptureTracker.running.first { it } } == true
            awaitingStart = false
            finishStart(started)
        }
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    var installed by remember(context) { mutableStateOf(installedGamePackages(context)) }
    val gameInstalled = allowedGamePackages(installed, jpEnabled).isNotEmpty()
    OnResume {
        installed = installedGamePackages(context)
    }
    LaunchedEffect(lifecycle) {
        CaptureTracker.init(context)
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis() / 1000
                delay(60_000)
            }
        }
    }
    fun start() {
        if (!captureButtonVisible(prefs.captureTrackerEnabled.get(), Build.VERSION.SDK_INT, gameInstalled) ||
            !CaptureConsent.agreed(prefs.captureConsentVersion.get())
        ) {
            finishStart(false)
            return
        }
        runCatching {
            if (!captureReadiness(context, prefs).ready) {
                Toast.makeText(context, R.string.capture_main_no_certificate, Toast.LENGTH_SHORT).show()
                finishStart(false)
                openSettings()
            } else {
                if (CaptureController.start(context)) {
                    awaitingStart = true
                } else {
                    finishStart(false)
                }
            }
        }.onFailure {
            finishStart(false)
            Toast.makeText(context, R.string.capture_start_failed, Toast.LENGTH_SHORT).show()
        }
    }
    val vpnConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) start() else finishStart(false)
    }
    val toggle: () -> Unit = {
        if (CaptureTracker.running.value) {
            CaptureController.stop(context = context)
        } else {
            agreement(false) {
                runCatching {
                    if (!captureReadiness(context, prefs).ready) {
                        Toast.makeText(context, R.string.capture_main_no_certificate, Toast.LENGTH_SHORT).show()
                        finishStart(false)
                        openSettings()
                    } else {
                        val intent = CaptureController.consentIntent(context)
                        if (intent == null) start() else vpnConsent.launch(intent)
                    }
                }.onFailure {
                    finishStart(false)
                    Toast.makeText(context, R.string.capture_start_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    return CaptureMainActions(
        CaptureMainState(
            showButton = captureButtonVisible(enabled, Build.VERSION.SDK_INT, gameInstalled),
            running = running,
            profiles = if (captureFeaturesAvailable(enabled, Build.VERSION.SDK_INT) &&
                accounts.isNotEmpty()
            ) {
                CaptureTracker.accountSummaries(now)
            } else {
                emptyList()
            },
            now = now,
        ),
        toggle,
        agreement,
    )
}

// #613
val captureStopBackground = Color(0xFFFFD54F)
val captureStopForeground = Color(0xFF1B1B1B)

internal data class CaptureButtonColors(val container: Color, val content: Color)

@Composable
internal fun captureButtonColors(running: Boolean): CaptureButtonColors =
    if (captureButtonState(running) == CaptureButtonState.Stop) {
        CaptureButtonColors(captureStopBackground, captureStopForeground)
    } else {
        CaptureButtonColors(
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer,
        )
    }

@Composable
fun CaptureMainButton(running: Boolean, onClick: () -> Unit) {
    val collecting = captureButtonState(running) == CaptureButtonState.Stop
    val colors = captureButtonColors(running)
    ExtendedFloatingActionButton(
        onClick = onClick,
        containerColor = colors.container,
        contentColor = colors.content,
    ) {
        Icon(Icons.Default.VpnKey, contentDescription = null)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(if (collecting) R.string.capture_main_stop else R.string.capture_main_start))
    }
}

@Composable
fun CaptureServiceButtons(state: CaptureMainState, onToggle: () -> Unit, serviceButton: @Composable () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp, androidx.compose.ui.Alignment.End),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.showButton) CaptureMainButton(state.running, onToggle)
        serviceButton()
    }
}

@Composable
fun CaptureProfileRow(profiles: List<CaptureAccount>, now: Long, onClick: (String) -> Unit) {
    LazyRow(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(profiles, key = { it.id }) { account ->
            CaptureProfileCard(account.summary.copy(masterName = account.displayName), now, account.server) {
                onClick(account.id)
            }
        }
    }
}

@Composable
fun CaptureProfileCard(summary: AccountSummary, now: Long, server: String = "KR", onClick: () -> Unit) {
    val context = LocalContext.current
    val fullAt = fullApAt(summary, now)
    Card(onClick = onClick, modifier = Modifier.width(264.dp), shape = MaterialTheme.shapes.medium) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                PlayerNameText(
                    summary.masterName,
                    Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleSmall,
                    background = CardDefaults.cardColors().containerColor,
                )
                Text(
                    server,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text("AP ${summary.ap.grouped()} / ${summary.apMax.grouped()}", style = MaterialTheme.typography.bodyMedium)
            Text(
                if (fullAt == null) {
                    stringResource(R.string.capture_ap_full)
                } else {
                    stringResource(
                        R.string.capture_ap_full_at,
                        android.text.format.DateFormat.getTimeFormat(context).format(Date(fullAt * 1000)),
                    )
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
