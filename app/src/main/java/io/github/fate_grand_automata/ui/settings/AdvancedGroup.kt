package io.github.fate_grand_automata.ui.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.AppTheme
import io.github.fate_grand_automata.prefs.core.Pref
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.RecentChangePrefsCore
import io.github.fate_grand_automata.ui.FGASwitchColors
import io.github.fate_grand_automata.ui.icon
import io.github.fate_grand_automata.ui.prefs.LanguagePref
import io.github.fate_grand_automata.ui.prefs.ListPreference
import io.github.fate_grand_automata.ui.prefs.Preference
import io.github.fate_grand_automata.ui.prefs.SwitchPreference
import io.github.fate_grand_automata.ui.prefs.remember
import io.github.fate_grand_automata.util.readerDiagnosticsOffered
import rikka.shizuku.Shizuku

fun LazyListScope.advancedGroup(
    prefs: PrefsCore,
    goToAddedFeatureTuning: () -> Unit,
    goToFineTune: () -> Unit,
    goToLicense: () -> Unit,
    goToHomeSettings: () -> Unit = {},
    goToWidgetSettings: () -> Unit = {},
    goToUpdateSettings: () -> Unit = {},
) {
    item {
        Preference(
            title = stringResource(R.string.p_update_settings),
            summary = stringResource(R.string.p_update_settings_summary),
            icon = icon(Icons.Default.SystemUpdate),
            onClick = goToUpdateSettings,
            modifier = Modifier.testTag("update-settings-row"),
        )
    }
    if (readerDiagnosticsOffered()) {
        item {
            prefs.supportReaderDiagnostics.SwitchPreference(
                title = stringResource(R.string.p_support_reader_diagnostics),
                summary = stringResource(R.string.p_support_reader_diagnostics_summary),
                icon = icon(R.drawable.ic_bug),
            )
        }
    }

    item {
        Preference(
            title = stringResource(R.string.widget_settings),
            summary = stringResource(R.string.widget_settings_summary),
            icon = icon(Icons.Default.Widgets),
            onClick = goToWidgetSettings,
        )
    }
    item {
        remember { LanguagePref() }.ListPreference(
            title = stringResource(R.string.p_app_language),
            icon = icon(Icons.Default.Language),
            entries = LanguagePref.availableLanguages(),
        )
    }

    item {
        prefs.appTheme.ListPreference(
            title = stringResource(R.string.p_app_theme),
            icon = icon(Icons.Default.DarkMode),
            entries = mapOf(
                AppTheme.System to stringResource(R.string.p_app_theme_system),
                AppTheme.Light to stringResource(R.string.p_app_theme_light),
                AppTheme.Dark to stringResource(R.string.p_app_theme_dark),
            ),
        )
    }

    item {
        Preference(
            title = stringResource(R.string.added_tuning_title),
            icon = icon(R.drawable.ic_tune),
            onClick = goToAddedFeatureTuning,
        )
    }

    item {
        Preference(
            title = stringResource(R.string.p_fine_tune),
            icon = icon(R.drawable.ic_tune),
            onClick = goToFineTune,
        )
    }

    item {
        prefs.debugMode.SwitchPreference(
            title = stringResource(R.string.p_debug_mode),
            summary = stringResource(R.string.p_debug_mode_summary),
            icon = icon(R.drawable.ic_bug),
        )
    }

    item {
        val rootForScreenshots by prefs.useRootForScreenshots.remember()
        val useShizuku by prefs.useShizuku.remember()
        val useRootControl by prefs.useRootControl.remember()

        val enabled = when {
            useShizuku || useRootControl -> true

            rootForScreenshots -> false

            // MediaProjection recording only works before Android 13
            else -> android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU
        }
        if (!enabled) {
            prefs.recordScreen.resetToDefault()
        }
        prefs.recordScreen.SwitchPreference(
            title = stringResource(R.string.p_record_screen),
            summary = stringResource(R.string.p_record_screen_summary),
            icon = icon(R.drawable.ic_video),
            enabled = enabled,
        )
    }

    item {
        RootForScreenshots(prefs.useRootForScreenshots)
    }

    item {
        UseShizuku(prefs.useShizuku, prefs.useRootControl)
    }

    item {
        UseRootControl(prefs.useRootControl, prefs.useShizuku)
    }

    item {
        prefs.autoStartService.SwitchPreference(
            title = stringResource(R.string.p_auto_start_service),
            icon = icon(R.drawable.ic_launch),
        )
    }

    item {
        val context = LocalContext.current
        Preference(
            title = stringResource(R.string.p_battery_optimization_action),
            icon = icon(Icons.Default.BatterySaver),
            onClick = {
                try {
                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (_: ActivityNotFoundException) {
                    try {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${BuildConfig.APPLICATION_ID}"),
                            ),
                        )
                    } catch (_: ActivityNotFoundException) {
                    }
                }
            },
        )
    }

    item {
        prefs.stageCounterNew.SwitchPreference(
            title = stringResource(R.string.p_thresholded_stage_counter),
            icon = icon(R.drawable.ic_counter),
        )
    }

    item {
        Preference(
            title = stringResource(R.string.home_settings_title),
            icon = icon(Icons.Default.Home),
            onClick = goToHomeSettings,
            modifier = Modifier.testTag("home-settings-row"),
        )
    }

    item {
        Preference(
            title = stringResource(R.string.p_license),
            icon = icon(R.drawable.ic_info),
            onClick = goToLicense,
        )
    }
}

@Composable
private fun RootForScreenshots(pref: Pref<Boolean>, vm: RootScreenshotViewModel = viewModel()) {
    val state by pref.remember()
    PermissionSwitch(
        title = stringResource(R.string.p_root_screenshot),
        summary = stringResource(if (vm.denied) R.string.root_failed else R.string.p_root_screenshot_summary),
        checked = state,
        onCheckedChange = { vm.setEnabled(pref, it) },
        enabled = !vm.asking,
    )
}

private const val SHIZUKU_PERMISSION_REQUEST_CODE = 1

/**
 * Only turns on once Shizuku is running and has granted FGA its permission, asking for it if
 * necessary.
 */
@Composable
private fun UseShizuku(pref: Pref<Boolean>, rootControlPref: Pref<Boolean>, vm: RootControlViewModel = viewModel()) {
    var state by pref.remember()
    var errorRes: Int? by remember { mutableStateOf(null) }
    var pending by remember { mutableLongStateOf(-1L) }

    DisposableEffect(Unit) {
        val listener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE && vm.isCurrent(pending)) {
                pending = -1L
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    rootControlPref.set(false)
                    state = true
                } else {
                    errorRes = R.string.shizuku_permission_denied
                }
            }
        }

        Shizuku.addRequestPermissionResultListener(listener)
        onDispose { Shizuku.removeRequestPermissionResultListener(listener) }
    }

    val action: (Boolean) -> Unit = { enable ->
        errorRes = null
        val request = vm.beginSelection()

        when {
            !enable -> state = false

            !Shizuku.pingBinder() -> errorRes = R.string.shizuku_not_running

            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> {
                rootControlPref.set(false)
                state = true
            }

            else -> {
                pending = request
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
            }
        }
    }

    PermissionSwitch(
        title = stringResource(R.string.p_use_shizuku),
        summary = stringResource(errorRes ?: R.string.p_use_shizuku_summary),
        checked = state,
        onCheckedChange = action,
    )
}

@Composable
private fun UseRootControl(pref: Pref<Boolean>, shizukuPref: Pref<Boolean>, vm: RootControlViewModel = viewModel()) {
    val state by pref.remember()
    PermissionSwitch(
        title = stringResource(R.string.p_use_root_control),
        summary = stringResource(if (vm.denied) R.string.root_failed else R.string.p_use_root_control_summary),
        checked = state,
        onCheckedChange = { vm.setEnabled(pref, shizukuPref, it) },
        enabled = !vm.asking,
    )
}

/**
 * A switch for a setting that needs a permission first. Unlike [SwitchPreference], it leaves
 * saving the new value to [onCheckedChange], which can refuse it.
 */
@Composable
private fun PermissionSwitch(
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Preference(
        title = title,
        summary = summary,
        icon = icon(R.drawable.ic_key),
        enabled = enabled,
        onClick = { onCheckedChange(!checked) },
    ) {
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = FGASwitchColors(),
        )
    }
}
