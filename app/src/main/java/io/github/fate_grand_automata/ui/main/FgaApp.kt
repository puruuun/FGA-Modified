package io.github.fate_grand_automata.ui.main

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.runner.ScriptRunnerService
import io.github.fate_grand_automata.ui.FgaScreen
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.account.EventProgressScreen
import io.github.fate_grand_automata.ui.battle_config_item.BattleConfigDestination
import io.github.fate_grand_automata.ui.battle_config_item.BattleConfigScreen
import io.github.fate_grand_automata.ui.battle_config_item.BattleConfigScreenViewModel
import io.github.fate_grand_automata.ui.battle_config_list.BattleConfigListScreen
import io.github.fate_grand_automata.ui.card_priority.CardPriorityScreen
import io.github.fate_grand_automata.ui.card_priority.CardPriorityViewModel
import io.github.fate_grand_automata.ui.fine_tune.AddedFeatureTuningScreen
import io.github.fate_grand_automata.ui.fine_tune.FineTuneScreen
import io.github.fate_grand_automata.ui.home.HomeBlocksViewModel
import io.github.fate_grand_automata.ui.home.HomeRecentChangesBlock
import io.github.fate_grand_automata.ui.home.HomeRecentRunsBlock
import io.github.fate_grand_automata.ui.home.HomeRunningEventsBlock
import io.github.fate_grand_automata.ui.home.HomeTopScriptsBlock
import io.github.fate_grand_automata.ui.log.LogScreen
import io.github.fate_grand_automata.ui.more.LicenseScreen
import io.github.fate_grand_automata.ui.more.MoreOptionsScreen
import io.github.fate_grand_automata.ui.more.ToolsScreen
import io.github.fate_grand_automata.ui.onboarding.OnboardingScreen
import io.github.fate_grand_automata.ui.openLinkIntent
import io.github.fate_grand_automata.ui.pref_support.PreferredSupportScreen
import io.github.fate_grand_automata.ui.pref_support.PreferredSupportViewModel
import io.github.fate_grand_automata.ui.pref_support.SupportViewModel
import io.github.fate_grand_automata.ui.script_management.ScriptManagementScreen
import io.github.fate_grand_automata.ui.skill_maker.SkillMakerActivity
import io.github.fate_grand_automata.ui.spam.SpamScreen
import io.github.fate_grand_automata.ui.spam.SpamScreenViewModel
import io.github.fate_grand_automata.util.OpenDocTreePersistable
import io.github.fate_grand_automata.widget.WidgetCaptureNavigationEffect
import io.github.fate_grand_automata.widget.WidgetLaunchRequests
import io.github.fate_grand_automata.widget.WidgetStartNavigationEffect

@Composable
fun FgaApp(vm: MainScreenViewModel, supportVm: SupportViewModel) {
    val context = LocalContext.current
    val backStack = rememberMainBackStack(
        if (vm.prefs.isOnboardingRequired()) {
            Route.Onboarding
        } else {
            Route.Home
        },
    )

    val currentTab = TopLevelDestination.of(backStack.lastOrNull() as? Route)

    val pickFolderForBattleConfigs = rememberLauncherForActivityResult(OpenDocTreePersistable()) {
        if (it != null) {
            vm.storageProvider.setRoot(it)
            selectTab(backStack, TopLevelDestination.BattleConfigs)
        }
    }

    val onSelectTab: (TopLevelDestination) -> Unit = { tab ->
        val canOpen = tab != TopLevelDestination.BattleConfigs ||
            vm.ensureRootDir(context) { pickFolderForBattleConfigs.launch(Uri.EMPTY) }

        if (canOpen) {
            selectTab(backStack, tab)
        }
    }

    val navigateBack: (() -> Unit)? =
        if (backStack.size > 1 && currentTab == null) {
            { backStack.removeLastOrNull() }
        } else {
            null
        }

    WidgetNavigationEffects(vm.widgetRequests, vm.prefs.isOnboardingRequired(), backStack) {
        ScriptRunnerService.serviceStarted.value
    }

    FgaScreen {
        AppUpdateDialog(vm.updates)
        CompositionLocalProvider(LocalNavigateBack provides navigateBack) {
            MainTabLayout(currentTab, wideNavigation(), onSelectTab) { modifier ->
                FgaNavDisplay(
                    backStack = backStack,
                    vm = vm,
                    supportVm = supportVm,
                    openLogs = { selectTab(backStack, TopLevelDestination.Logs) },
                    modifier = modifier,
                )
            }
        }
    }
}

@Composable
internal fun rememberMainBackStack(start: Route) = rememberNavBackStack(start)

internal fun selectTab(backStack: MutableList<NavKey>, tab: TopLevelDestination) {
    backStack.subList(1, backStack.size).clear()

    if (tab.route != Route.Home) {
        backStack.add(tab.route)
    }
}

@Composable
internal fun wideNavigation() = LocalConfiguration.current.screenWidthDp >= 600

@Composable
internal fun MainTabLayout(
    currentTab: TopLevelDestination?,
    wide: Boolean,
    onSelectTab: (TopLevelDestination) -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    Row {
        if (wide && currentTab != null) {
            MainNavigationRail(selected = currentTab, onSelect = onSelectTab)
        }

        Column(
            modifier = Modifier
                .weight(1f),
        ) {
            content(Modifier.weight(1f))

            if (!wide && currentTab != null) {
                MainNavigationBar(selected = currentTab, onSelect = onSelectTab)
            }
        }
    }
}

@Composable
private fun FgaNavDisplay(
    backStack: NavBackStack<NavKey>,
    vm: MainScreenViewModel,
    supportVm: SupportViewModel,
    openLogs: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motionDistance = with(LocalDensity.current) { 30.dp.roundToPx() }
    val context = LocalContext.current

    NavDisplay(
        modifier = modifier,
        backStack = backStack,
        onBack = { backStack.removeLastOrNull() },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        transitionSpec = { sharedAxisX(motionDistance) },
        popTransitionSpec = { sharedAxisX(-motionDistance) },
        predictivePopTransitionSpec = { sharedAxisX(-motionDistance) },
        entryProvider = entryProvider {
            entry<Route.Home> {
                val homeBlocks: HomeBlocksViewModel = hiltViewModel()
                MainScreen(
                    vm = vm,
                    events = {
                        HomeRunningEventsBlock(
                            vm = homeBlocks,
                            onOpenEvent = { server, eventId ->
                                backStack.add(homeEventRoute(server, eventId, CaptureTracker.accounts.value))
                            },
                        )
                    },
                    recentRuns = { HomeRecentRunsBlock(vm = homeBlocks) },
                    topScripts = { HomeTopScriptsBlock(vm = homeBlocks) },
                    recentChanges = { HomeRecentChangesBlock(vm = homeBlocks) },
                    navigate = {
                        when (it) {
                            MainScreenDestinations.AccessibilitySettings -> {
                                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                context.startActivity(intent)
                            }

                            MainScreenDestinations.GainsTracker -> {
                                backStack.add(Route.GainsTracker)
                            }

                            is MainScreenDestinations.AccountDashboard -> {
                                backStack.add(Route.AccountDashboard(it.userId))
                            }

                            MainScreenDestinations.OverlaySettings -> {
                                val intent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    "package:${context.packageName}".toUri(),
                                )

                                context.startActivity(intent)
                            }

                            MainScreenDestinations.Releases -> {
                                context.openLinkIntent(R.string.link_releases)
                            }
                        }
                    },
                )
            }
            entry<Route.Onboarding> {
                OnboardingScreen(
                    vm = hiltViewModel(),
                    navigateToHome = {
                        backStack.clear()
                        backStack.add(Route.Home)
                    },
                )
            }
            entry<Route.BattleConfigList>(metadata = tabTransitions) {
                BattleConfigListScreen(
                    vm = hiltViewModel(),
                    navigate = { backStack.add(Route.BattleConfigItem(it)) },
                    navigateEditor = { id, destination ->
                        when (destination) {
                            is BattleConfigDestination.CardPriority ->
                                backStack.add(Route.CardPriority(id, destination.profileIndex))

                            BattleConfigDestination.PreferredSupport ->
                                backStack.add(Route.PreferredSupport(id))

                            is BattleConfigDestination.SkillMaker -> {
                                val intent = Intent(context, SkillMakerActivity::class.java).apply {
                                    putExtra(Route.BattleConfig.ID_ARG, id)
                                    putExtra(Route.BattleConfig.PROFILE_ARG, destination.profileIndex)
                                }

                                context.startActivity(intent)
                            }

                            BattleConfigDestination.Spam -> backStack.add(Route.Spam(id))

                            BattleConfigDestination.Back, is BattleConfigDestination.Other -> Unit
                        }
                    },
                )
            }
            entry<Route.Logs>(metadata = tabTransitions) {
                LogScreen()
            }
            entry<Route.Tools>(metadata = tabTransitions) {
                ToolsScreen(
                    vm = hiltViewModel(),
                    openWalkthrough = { backStack.add(Route.EventProgress()) },
                    navigateToGainsTracker = { backStack.add(Route.GainsTracker) },
                    navigateToFriendManager = { backStack.add(Route.FriendManager()) },
                    navigateToSupportListFilter = { backStack.add(Route.SupportListFilter) },
                    navigateToScriptManagement = { backStack.add(Route.ScriptManagement) },
                    navigateToArchive = { backStack.add(Route.AccountArchive()) },
                )
            }
            entry<Route.ScriptManagement> {
                ScriptManagementScreen(vm = hiltViewModel(), settings = hiltViewModel())
            }
            entry<Route.MoreOptions>(metadata = tabTransitions) {
                MoreOptionsScreen(
                    vm = hiltViewModel(),
                    navigateToFineTune = { backStack.add(Route.FineTune) },
                    navigateToAddedFeatureTuning = { backStack.add(Route.AddedFeatureTuning) },
                    navigateToLicense = { backStack.add(Route.License) },
                    navigateToHomeSettings = { backStack.add(Route.HomeSettings) },
                    navigateToWeeklySettings = { backStack.add(Route.WeeklyRouteSettings) },
                    navigateToWidgetSettings = { backStack.add(Route.WidgetSettings) },
                    navigateToUpdateSettings = { backStack.add(Route.UpdateSettings) },
                )
            }
            entry<Route.EventProgress> { key ->
                EventProgressScreen(eventId = key.eventId, userId = key.userId)
            }
            entry<Route.SupportListFilter> {
                io.github.fate_grand_automata.ui.more.SupportListFilterScreen(
                    prefs = hiltViewModel<io.github.fate_grand_automata.ui.more.SupportListFilterViewModel>()
                        .prefsCore,
                    editProfile = { backStack.add(Route.SupportFilterProfile(it)) },
                )
            }
            entry<Route.SupportFilterProfile> { key ->
                io.github.fate_grand_automata.ui.more.SupportFilterProfileScreen(
                    prefs = hiltViewModel<io.github.fate_grand_automata.ui.more.SupportListFilterViewModel>()
                        .prefsCore,
                    id = key.id,
                    supportVm = supportVm,
                )
            }
            entry<Route.WeeklyRouteSettings> {
                io.github.fate_grand_automata.ui.more.WeeklyRouteSettingsScreen(vm.prefsCore)
            }
            entry<Route.WidgetSettings> {
                io.github.fate_grand_automata.ui.more.WidgetSettingsScreen(vm.prefsCore)
            }
            entry<Route.UpdateSettings> {
                io.github.fate_grand_automata.ui.more.UpdateSettingsScreen(vm.prefsCore, vm.updates)
            }
            entry<Route.GainsTracker> {
                io.github.fate_grand_automata.ui.more.GainsTrackerScreen(vm = hiltViewModel())
            }
            entry<Route.FriendManager> { key ->
                io.github.fate_grand_automata.ui.more.FriendManagerScreen(
                    vm = hiltViewModel(),
                    requestedId = key.userId,
                )
            }
            entry<Route.HomeSettings> {
                io.github.fate_grand_automata.ui.more.HomeSettingsScreen(vm.prefsCore)
            }
            entry<Route.License> {
                LicenseScreen()
            }
            entry<Route.AccountDashboard> { key ->
                io.github.fate_grand_automata.ui.account.AccountDashboardScreen(
                    userId = key.userId,
                    openSettings = { backStack.add(Route.GainsTracker) },
                    openLogs = openLogs,
                    openFriends = { backStack.add(Route.FriendManager(key.userId)) },
                    openArchive = { backStack.add(Route.AccountArchive(key.userId)) },
                    openEventProgress = { userId, eventId -> backStack.add(Route.EventProgress(eventId, userId)) },
                )
            }
            entry<Route.AccountArchive> { key ->
                io.github.fate_grand_automata.ui.account.AccountArchiveScreen(key.userId, vm.prefsCore)
            }
            entry<Route.FineTune> {
                FineTuneScreen(
                    vm = hiltViewModel(),
                )
            }
            entry<Route.AddedFeatureTuning> {
                AddedFeatureTuningScreen(vm = hiltViewModel())
            }
            entry<Route.BattleConfigItem> { key ->
                val id = key.id

                BattleConfigScreen(
                    vm = hiltViewModel<BattleConfigScreenViewModel, BattleConfigScreenViewModel.Factory>(
                        creationCallback = { it.create(id) },
                    ),
                    navigate = {
                        when (it) {
                            BattleConfigDestination.Back -> backStack.removeLastOrNull()

                            is BattleConfigDestination.CardPriority ->
                                backStack.add(Route.CardPriority(id, it.profileIndex))

                            is BattleConfigDestination.Other -> {
                                val listIndex =
                                    backStack.indexOfLast { it is Route.BattleConfigList }
                                check(listIndex >= 0) {
                                    "Route.BattleConfigList not found below $it on the back stack"
                                }
                                backStack.subList(listIndex + 1, backStack.size).clear()
                                backStack.add(Route.BattleConfigItem(it.id))
                            }

                            BattleConfigDestination.PreferredSupport ->
                                backStack.add(Route.PreferredSupport(id))

                            is BattleConfigDestination.SkillMaker -> {
                                val intent = Intent(context, SkillMakerActivity::class.java).apply {
                                    putExtra(Route.BattleConfig.ID_ARG, id)
                                    putExtra(Route.BattleConfig.PROFILE_ARG, it.profileIndex)
                                }

                                context.startActivity(intent)
                            }

                            BattleConfigDestination.Spam -> backStack.add(Route.Spam(id))
                        }
                    },
                )
            }
            entry<Route.CardPriority> { key ->
                CardPriorityScreen(
                    vm = hiltViewModel<CardPriorityViewModel, CardPriorityViewModel.Factory>(
                        creationCallback = { it.create(key.id, key.profileIndex) },
                    ),
                )
            }
            entry<Route.PreferredSupport> { key ->
                PreferredSupportScreen(
                    vm = hiltViewModel<PreferredSupportViewModel, PreferredSupportViewModel.Factory>(
                        creationCallback = { it.create(key.id) },
                    ),
                    supportVm = supportVm,
                )
            }
            entry<Route.Spam> { key ->
                SpamScreen(
                    vm = hiltViewModel<SpamScreenViewModel, SpamScreenViewModel.Factory>(
                        creationCallback = { it.create(key.id) },
                    ),
                )
            }
        },
    )
}

@Composable
internal fun WidgetNavigationEffects(
    requests: WidgetLaunchRequests,
    onboardingRequired: Boolean,
    backStack: MutableList<NavKey>,
    serviceStarted: () -> Boolean,
) {
    val showMain = {
        if (backStack.lastOrNull() != Route.Home) {
            backStack.clear()
            backStack.add(Route.Home)
        }
    }
    WidgetStartNavigationEffect(requests, onboardingRequired, serviceStarted, showMain)
    WidgetCaptureNavigationEffect(requests, onboardingRequired, showMain)

    val widgetAccount = requests.accountPending
    LaunchedEffect(widgetAccount) {
        val id = requests.takeAccount() ?: return@LaunchedEffect
        if (!onboardingRequired) {
            backStack.clear()
            backStack.add(Route.Home)
            backStack.add(Route.AccountDashboard(id))
        }
    }
}

private val tabTransitions =
    NavDisplay.transitionSpec { fadeIn() togetherWith fadeOut() } +
        NavDisplay.popTransitionSpec { fadeIn() togetherWith fadeOut() } +
        NavDisplay.predictivePopTransitionSpec { fadeIn() togetherWith fadeOut() }

private fun sharedAxisX(distance: Int): androidx.compose.animation.ContentTransform {
    val easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    return (
        slideInHorizontally(tween(250, easing = easing)) { distance } +
            fadeIn(tween(250, easing = easing))
        ) togetherWith
        (
            slideOutHorizontally(tween(250, easing = easing)) { -distance } +
                fadeOut(tween(250, easing = easing))
            )
}
