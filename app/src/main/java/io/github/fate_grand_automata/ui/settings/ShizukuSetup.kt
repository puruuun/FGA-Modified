package io.github.fate_grand_automata.ui.settings

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.chaldea.ShizukuStateReader
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.capture.chaldea.ShizukuState
import io.github.fate_grand_automata.ui.OnResume
import io.github.fate_grand_automata.ui.prefs.SwitchPreference
import io.github.fate_grand_automata.ui.prefs.remember
import rikka.shizuku.Shizuku

private const val CHECK_PERMISSION = 3553

@Composable
internal fun ShizukuSetup(prefs: PrefsCore, showAlternative: Boolean) {
    val context = LocalContext.current
    var guide by rememberSaveable { mutableStateOf(false) }
    var state by remember { mutableStateOf(ShizukuStateReader.current(context)) }
    fun refresh() { state = ShizukuStateReader.current(context) }
    OnResume { refresh() }
    DisposableEffect(context) {
        val received = Shizuku.OnBinderReceivedListener { refresh() }
        val dead = Shizuku.OnBinderDeadListener { refresh() }
        val permission = Shizuku.OnRequestPermissionResultListener { _, _ -> refresh() }
        Shizuku.addBinderReceivedListenerSticky(received)
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(permission)
        onDispose {
            Shizuku.removeBinderReceivedListener(received)
            Shizuku.removeBinderDeadListener(dead)
            Shizuku.removeRequestPermissionResultListener(permission)
        }
    }

    fun open(url: String? = null) {
        val intent = url?.let { Intent(Intent.ACTION_VIEW, it.toUri()) }
            ?: context.packageManager.getLaunchIntentForPackage(ShizukuStateReader.MANAGER_PACKAGE)
        runCatching { context.startActivity(requireNotNull(intent)) }.onFailure {
            Toast.makeText(context, R.string.setup_settings_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    val status = when (state) {
        ShizukuState.NotInstalled -> R.string.fast_missing
        ShizukuState.Ready -> R.string.fast_ready
        ShizukuState.NotRunning -> R.string.shizuku_not_running
        ShizukuState.Outdated -> R.string.fast_update
        else -> R.string.fast_permission
    }
    Text(stringResource(status), style = MaterialTheme.typography.titleSmall)
    Row {
        TextButton(onClick = {
            refresh()
            when (state) {
                ShizukuState.NotInstalled, ShizukuState.Outdated -> open("https://shizuku.rikka.app/download/")
                ShizukuState.NotRunning, ShizukuState.Denied -> open()
                ShizukuState.NeedsPermission -> runCatching { Shizuku.requestPermission(CHECK_PERMISSION) }
                    .onFailure { refresh() }
                ShizukuState.Ready -> Toast.makeText(context, R.string.fast_ready, Toast.LENGTH_SHORT).show()
            }
        }) { Text(stringResource(R.string.fast_check)) }
        TextButton(onClick = { guide = true }) { Text(stringResource(R.string.fast_guide)) }
    }
    val alternative by prefs.useShizuku.remember()
    if (Build.VERSION.SDK_INT >= 35 && !alternative && showAlternative) {
        val enabled by prefs.fastTapperReconnect.remember()
        prefs.fastTapperReconnect.SwitchPreference(
            title = stringResource(R.string.fast_title),
            summary = stringResource(R.string.fast_summary),
            enabled = enabled || state == ShizukuState.Ready,
        )
    }
    HorizontalDivider()
    if (guide) {
        AlertDialog(
            onDismissRequest = { guide = false },
            title = { Text(stringResource(R.string.fast_guide)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.fast_steps))
                    Image(
                        painterResource(R.drawable.shizuku_guide),
                        contentDescription = stringResource(R.string.fast_image),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(stringResource(R.string.fast_finish))
                    TextButton(onClick = { open("https://shizuku.rikka.app/guide/setup/") }) {
                        Text(stringResource(R.string.fast_manual))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { guide = false }) { Text(stringResource(R.string.setup_permissions_close)) }
            },
        )
    }
}
