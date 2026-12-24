package io.github.fate_grand_automata.ui.main

import android.Manifest.permission.POST_NOTIFICATIONS
import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.launch
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.accessibility.TapperService
import io.github.fate_grand_automata.accessibility.hasReconnectPermission
import io.github.fate_grand_automata.accessibility.isTapperConfigured
import io.github.fate_grand_automata.accessibility.requestTapperReconnect
import io.github.fate_grand_automata.accessibility.tapperWaitRemaining
import io.github.fate_grand_automata.capture.CaptureMainState
import io.github.fate_grand_automata.capture.CaptureProfileRow
import io.github.fate_grand_automata.capture.CaptureServiceButtons
import io.github.fate_grand_automata.capture.CaptureServiceLifecycle
import io.github.fate_grand_automata.capture.rememberCaptureMain
import io.github.fate_grand_automata.runner.ScriptRunnerService
import io.github.fate_grand_automata.scripts.prefs.wantsMediaProjectionToken
import io.github.fate_grand_automata.shizuku.isShizukuReady
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.OnPause
import io.github.fate_grand_automata.ui.OnResume
import io.github.fate_grand_automata.ui.StartMediaProjection
import io.github.fate_grand_automata.ui.dialog.FgaDialog
import io.github.fate_grand_automata.ui.home.HomeBalancedColumns
import io.github.fate_grand_automata.ui.home.HomeMasonry
import io.github.fate_grand_automata.ui.home.HomePadded
import io.github.fate_grand_automata.ui.home.useThreeColumns
import io.github.fate_grand_automata.ui.home.useTwoColumns
import io.github.fate_grand_automata.util.OpenDocTreePersistable
import io.github.fate_grand_automata.widget.WidgetCaptureStartEffect
import io.github.fate_grand_automata.widget.WidgetStartEffect
import kotlinx.coroutines.delay
import rikka.shizuku.Shizuku

private const val WIDGET_START_WINDOW_MS = 3 * 60_000L

@Composable
@OptIn(ExperimentalPermissionsApi::class)
fun MainScreen(
    vm: MainScreenViewModel = viewModel(),
    navigate: (MainScreenDestinations) -> Unit,
    events: @Composable () -> Unit = {},
    recentRuns: @Composable () -> Unit = {},
    topScripts: @Composable () -> Unit = {},
    recentChanges: @Composable () -> Unit = {},
) {
    var dirPicker: ActivityResultLauncher<Uri?>? by remember { mutableStateOf(null) }
    val permissionState = rememberPermissionState(permission = POST_NOTIFICATIONS)

    var toggling by rememberSaveable { mutableStateOf(false) }
    var startTrackerWithService by rememberSaveable { mutableStateOf(false) }
    var widgetStartDeadline by rememberSaveable { mutableLongStateOf(0L) }
    var widgetTrackerPending by remember { mutableStateOf(false) }

    val context = LocalContext.current
    val accessibilityServiceStarted by TapperService.serviceStarted
    var configured by remember { mutableStateOf(!accessibilityServiceStarted && isTapperConfigured(context)) }
    var pendingStart by rememberSaveable { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }
    var checking by remember(resumed, accessibilityServiceStarted) {
        mutableStateOf(!accessibilityServiceStarted && vm.checkConnection)
    }
    val reconnecting = !accessibilityServiceStarted && checking

    val accessibilityDisabledDialog = FgaDialog()
    accessibilityDisabledDialog.build {
        if (configured) {
            title(stringResource(R.string.accessibility_status_disconnected))
            message(stringResource(R.string.accessibility_reconnect_failed))
        } else {
            title(stringResource(R.string.accessibility_disabled_title))
            message(stringResource(R.string.accessibility_disabled_message))
        }

        buttons(
            okLabel = stringResource(R.string.accessibility_disabled_go_to_settings),
            onSubmit = {
                navigate(MainScreenDestinations.AccessibilitySettings)
                toggling = true
            },
        )
    }

    val overlayDisabledDialog = FgaDialog()
    overlayDisabledDialog.build {
        title(stringResource(R.string.draw_overlay_disabled_title))
        message(stringResource(R.string.draw_overlay_disabled_message))

        buttons(
            okLabel = stringResource(R.string.accessibility_disabled_go_to_settings),
            onSubmit = {
                navigate(MainScreenDestinations.OverlaySettings)
                toggling = true
            },
        )
    }

    val startMediaProjection = rememberLauncherForActivityResult(StartMediaProjection()) {
        if (it == null) {
            startTrackerWithService = false
            widgetStartDeadline = 0L
        }
        vm.onStartMediaProjectionResult(context, it)
    }

    val pickDirectory: () -> Unit = { dirPicker?.launch(Uri.EMPTY) }

    val requestNotifications: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !permissionState.status.isGranted
        ) {
            permissionState.launchPermissionRequest()
        }
    }

    fun toggleOverlayService() {
        toggling = false

        toggleOverlayService(
            context = context,
            vm = vm,
            pickDirectory = pickDirectory,
            requestNotifications = requestNotifications,
            showOverlayDisabled = { overlayDisabledDialog.show() },
            showAccessibilityDisabled = {
                if (reconnecting || (vm.checkConnection && requestTapperReconnect(context))) {
                    pendingStart = true
                    checking = true
                } else {
                    configured = isTapperConfigured(context)
                    accessibilityDisabledDialog.show()
                }
            },
            startMediaProjection = { startMediaProjection.launch() },
            onStartingService = { startTrackerWithService = true },
        )
    }

    dirPicker = rememberLauncherForActivityResult(OpenDocTreePersistable()) {
        if (it != null) {
            vm.storageProvider.setRoot(it)

            toggleOverlayService()
        }
    }

    OnResume { resumed = true }
    OnPause { resumed = false }

    LaunchedEffect(resumed, accessibilityServiceStarted, checking) {
        if (accessibilityServiceStarted) {
            accessibilityDisabledDialog.hide()
            return@LaunchedEffect
        }
        if (!resumed) return@LaunchedEffect
        if (!checking) {
            configured = isTapperConfigured(context)
            return@LaunchedEffect
        }
        if (requestTapperReconnect(context)) {
            val listener = if (!TapperService.serviceStarted.value && !hasReconnectPermission(context) &&
                vm.prefsCore.fastTapperReconnect.get()
            ) {
                Shizuku.OnBinderReceivedListener { vm.tryFastReconnect() }
            } else null
            if (listener != null) Shizuku.addBinderReceivedListenerSticky(listener)
            try {
                delay(tapperWaitRemaining())
            } finally {
                if (listener != null) Shizuku.removeBinderReceivedListener(listener)
            }
        }
        configured = !TapperService.serviceStarted.value && isTapperConfigured(context)
        checking = false
    }

    val newLaunch = vm.widgetRequests.homePending || vm.widgetRequests.startPending
    LaunchedEffect(resumed, reconnecting, newLaunch) {
        if (newLaunch) {
            toggling = false
            pendingStart = false
        } else if (resumed && !reconnecting && (toggling || pendingStart)) {
            toggling = false
            pendingStart = false
            if (!ScriptRunnerService.serviceStarted.value) toggleOverlayService()
        }
    }

    WidgetStartEffect(
        requests = vm.widgetRequests,
        serviceStarted = { ScriptRunnerService.serviceStarted.value },
        ready = resumed && !reconnecting,
    ) {
        widgetStartDeadline = SystemClock.elapsedRealtime() + WIDGET_START_WINDOW_MS
        toggleOverlayService()
    }

    var widgetCapturePending by rememberSaveable { mutableStateOf(false) }
    val capture = rememberCaptureMain(vm.prefsCore, onStartFinished = { started ->
        if (widgetCapturePending && started) (context as? Activity)?.finish()
        widgetCapturePending = false
    }) { navigate(MainScreenDestinations.GainsTracker) }
    WidgetCaptureStartEffect(vm.widgetRequests, capture.state.running) {
        widgetCapturePending = true
        capture.toggle()
    }
    val overlayServiceStarted by ScriptRunnerService.serviceStarted
    val trackerConsent = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK && ScriptRunnerService.serviceStarted.value) {
            CaptureServiceLifecycle.onStart(context, vm.prefsCore, requestConsent = {})
        }
        widgetTrackerPending = false
    }
    LaunchedEffect(overlayServiceStarted, startTrackerWithService) {
        if (overlayServiceStarted && startTrackerWithService) {
            startTrackerWithService = false
            if (capture.state.showButton) {
                widgetTrackerPending = true
                capture.withAgreement(false) {
                    var waitingForConsent = false
                    if (ScriptRunnerService.serviceStarted.value) {
                        CaptureServiceLifecycle.onStart(context, vm.prefsCore) {
                            waitingForConsent = true
                            trackerConsent.launch(it)
                        }
                    }
                    if (!waitingForConsent) widgetTrackerPending = false
                }
            }
        }
    }
    LaunchedEffect(overlayServiceStarted, startTrackerWithService, widgetTrackerPending, widgetStartDeadline) {
        if (widgetStartDeadline != 0L && overlayServiceStarted && !startTrackerWithService && !widgetTrackerPending) {
            val inWindow = SystemClock.elapsedRealtime() <= widgetStartDeadline
            widgetStartDeadline = 0L
            if (inWindow) (context as? Activity)?.finish()
        }
    }
    MainScreenContent(
        navigate = navigate,
        capture = capture.state,
        toggleCapture = capture.toggle,
        overlayServiceStarted = overlayServiceStarted,
        toggleOverlayService = { toggleOverlayService() },
        accessibilityServiceStarted = accessibilityServiceStarted,
        configured = configured,
        reconnecting = reconnecting,
        toggleAccessibilityService = { navigate(MainScreenDestinations.AccessibilitySettings) },
        events = events,
        recentRuns = recentRuns,
        topScripts = topScripts,
        recentChanges = recentChanges,
    )
}

private fun toggleOverlayService(
    context: Context,
    vm: MainScreenViewModel,
    pickDirectory: () -> Unit,
    requestNotifications: () -> Unit,
    showOverlayDisabled: () -> Unit,
    showAccessibilityDisabled: () -> Unit,
    startMediaProjection: () -> Unit,
    onStartingService: () -> Unit,
) {
    if (!Settings.canDrawOverlays(context)) {
        showOverlayDisabled()
        return
    }

    if (vm.prefsCore.useShizuku.get()) {
        // Only starting needs Shizuku; a running service must stay stoppable after Shizuku died
        if (!ScriptRunnerService.serviceStarted.value && !isShizukuReady()) {
            Toast.makeText(context, R.string.error_shizuku_unavailable, Toast.LENGTH_LONG).show()
            return
        }
    } else if (!TapperService.serviceStarted.value) {
        showAccessibilityDisabled()
        return
    }

    if (!vm.ensureRootDir(context, pickDirectory)) {
        return
    }

    requestNotifications()

    if (ScriptRunnerService.serviceStarted.value) {
        ScriptRunnerService.stopService(context)
    } else {
        onStartingService()
        if (vm.prefs.wantsMediaProjectionToken) {
            if (ScriptRunnerService.mediaProjectionToken == null) {
                startMediaProjection()
                return
            }
        }

        // if we already have a token or are using root mode
        ScriptRunnerService.startService(context)
    }
}

sealed class MainScreenDestinations {
    object Releases : MainScreenDestinations()
    data class AccountDashboard(val userId: String) : MainScreenDestinations()
    object GainsTracker : MainScreenDestinations()
    object AccessibilitySettings : MainScreenDestinations()
    object OverlaySettings : MainScreenDestinations()
}

internal const val HOME_LIST_TAG = "home-list"
internal const val HOME_BUTTONS_TAG = "home-buttons"
internal const val HOME_TITLE_TAG = "home-title"
internal const val HOME_ACCOUNTS_TAG = "home-accounts"

@Composable
internal fun MainScreenContent(
    navigate: (MainScreenDestinations) -> Unit,
    overlayServiceStarted: Boolean,
    toggleOverlayService: () -> Unit,
    accessibilityServiceStarted: Boolean,
    toggleAccessibilityService: () -> Unit,
    capture: CaptureMainState = CaptureMainState(),
    toggleCapture: () -> Unit = {},
    configured: Boolean = false,
    reconnecting: Boolean = false,
    events: @Composable () -> Unit = {},
    recentRuns: @Composable () -> Unit = {},
    topScripts: @Composable () -> Unit = {},
    recentChanges: @Composable () -> Unit = {},
) {
    var buttonsHeight by remember { mutableIntStateOf(0) }
    val bottomPadding = with(LocalDensity.current) { buttonsHeight.toDp() }

    Box(Modifier.fillMaxSize()) {
        CappedWidth {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val twoColumns = useTwoColumns(maxWidth)
                val threeColumns = useThreeColumns(maxWidth)
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag(HOME_LIST_TAG),
                    contentPadding = PaddingValues(bottom = bottomPadding),
                ) {
                    item {
                        MainBuildStatusRow(
                            accessibilityServiceStarted,
                            { navigate(MainScreenDestinations.Releases) },
                            toggleAccessibilityService,
                            configured = configured,
                            reconnecting = reconnecting,
                            title = stringResource(R.string.app_name),
                        )
                    }

                    if (capture.profiles.isNotEmpty()) {
                        item {
                            Box(Modifier.testTag(HOME_ACCOUNTS_TAG)) {
                                CaptureProfileRow(capture.profiles, capture.now) {
                                    navigate(MainScreenDestinations.AccountDashboard(it))
                                }
                            }
                        }
                    }

                    if (threeColumns) {
                        item {
                            HomeMasonry(3, listOf(events, recentRuns, recentChanges, topScripts))
                        }
                    } else if (twoColumns) {
                        item {
                            HomeBalancedColumns(
                                left = {
                                    Column {
                                        events()
                                        recentRuns()
                                    }
                                },
                                right = recentChanges,
                                shorter = topScripts,
                            )
                        }
                    } else {
                        item { HomePadded(events) }
                        item { HomePadded(recentRuns) }
                        item { HomePadded(topScripts) }
                        item { HomePadded(recentChanges) }
                    }
                }
            }
        }

        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .onSizeChanged { buttonsHeight = it.height }
                .testTag(HOME_BUTTONS_TAG),
        ) {
            CaptureServiceButtons(capture, toggleCapture) {
                OverlayServiceToggleButton(
                    serviceStarted = overlayServiceStarted,
                    toggleService = toggleOverlayService,
                )
            }
        }
    }
}

@Composable
private fun OverlayServiceToggleButton(
    serviceStarted: Boolean,
    toggleService: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val backgroundColor by animateColorAsState(
        if (serviceStarted) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.primary
        },
    )

    val foregroundColor =
        if (serviceStarted) {
            MaterialTheme.colorScheme.onError
        } else {
            MaterialTheme.colorScheme.onPrimary
        }

    ExtendedFloatingActionButton(
        text = {
            Text(
                stringResource(if (serviceStarted) R.string.stop_service else R.string.start_service),
                color = foregroundColor,
            )
        },
        onClick = toggleService,
        icon = {
            Icon(
                painterResource(if (serviceStarted) R.drawable.ic_close else R.drawable.ic_launch),
                contentDescription = "Toggle service",
                tint = foregroundColor,
            )
        },
        containerColor = backgroundColor,
        modifier = modifier,
    )
}

@Composable
internal fun MainBuildStatusRow(
    serviceStarted: Boolean,
    openBuild: () -> Unit,
    toggleService: () -> Unit,
    title: String? = null,
    configured: Boolean = false,
    reconnecting: Boolean = false,
) {
    Layout(
        modifier = Modifier.fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = if (title != null) 12.dp else 0.dp, bottom = 12.dp),
        content = {
            Box(Modifier.testTag("buildBadge")) {
                Text(
                    "Build: ${BuildConfig.VERSION_NAME}",
                    Modifier.clickable(role = Role.Button, onClick = openBuild),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Surface(
                onClick = toggleService,
                enabled = !reconnecting && !serviceStarted,
                shape = CircleShape,
                color = if (serviceStarted) {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                } else {
                    MaterialTheme.colorScheme.errorContainer
                },
                contentColor = if (serviceStarted) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onErrorContainer
                },
                modifier = Modifier.testTag("accessibilityStatus"),
            ) {
                Text(
                    stringResource(
                        when {
                            serviceStarted -> R.string.accessibility_status_enabled
                            reconnecting -> R.string.accessibility_status_connecting
                            configured -> R.string.accessibility_status_disconnected
                            else -> R.string.accessibility_status_disabled
                        },
                    ),
                    Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            if (title != null) {
                Text(
                    title,
                    Modifier.testTag(HOME_TITLE_TAG),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        },
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val badge = measurables[0].measure(loose)
        val status = measurables[1].measure(loose)
        val gap = 8.dp.roundToPx()
        val heading = measurables.getOrNull(2)?.measure(loose)
        val headingWidth = heading?.let { it.width + gap } ?: 0
        val headingHeight = heading?.height ?: 0
        val cluster = headingWidth + badge.width
        val max = constraints.maxWidth
        if (cluster + gap + status.width <= max) {
            val height = maxOf(headingHeight, badge.height, status.height)
            layout(max, height) {
                heading?.placeRelative(0, (height - heading.height) / 2)
                badge.placeRelative(headingWidth, (height - badge.height) / 2)
                status.placeRelative(max - status.width, (height - status.height) / 2)
            }
        } else if (cluster <= max) {
            val line = maxOf(headingHeight, badge.height)
            layout(max, line + gap + status.height) {
                heading?.placeRelative(0, (line - heading.height) / 2)
                badge.placeRelative(headingWidth, (line - badge.height) / 2)
                status.placeRelative(max - status.width, line + gap)
            }
        } else {
            val top = if (heading != null) heading.height + gap else 0
            layout(max, top + badge.height + gap + status.height) {
                heading?.placeRelative(0, 0)
                badge.placeRelative(0, top)
                status.placeRelative(max - status.width, top + badge.height + gap)
            }
        }
    }
}
