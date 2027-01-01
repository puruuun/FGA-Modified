package io.github.fate_grand_automata.prefs.core

import android.content.Context
import androidx.core.content.edit
import com.fredporciuncula.flow.preferences.Serializer
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.modules.FpSellPolicy
import io.github.lib_automata.Location
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

const val MASTER_SKILL_DELAY_DEFAULT_MS = 1000
const val MASTER_SKILL_DELAY_MIN_MS = 300
const val MASTER_SKILL_DELAY_MAX_MS = 3000

fun masterSkillDelayOf(storedMs: Int): Duration =
    storedMs.coerceIn(MASTER_SKILL_DELAY_MIN_MS, MASTER_SKILL_DELAY_MAX_MS).milliseconds

enum class WalkthroughView { Chart, Current }

const val WALKTHROUGH_MODE_TOP = "top"
const val WALKTHROUGH_MODE_STEP = "step"
const val WALKTHROUGH_VIEW_CHART = "chart"
const val WALKTHROUGH_VIEW_CURRENT = "current"

fun walkthroughModeOf(raw: String) = if (raw ==
    WALKTHROUGH_MODE_STEP
) {
    WalkthroughMode.Stepwise
} else {
    WalkthroughMode.TopFirst
}

fun walkthroughViewOf(raw: String) = if (raw ==
    WALKTHROUGH_VIEW_CURRENT
) {
    WalkthroughView.Current
} else {
    WalkthroughView.Chart
}

fun WalkthroughMode.key() = if (this == WalkthroughMode.Stepwise) WALKTHROUGH_MODE_STEP else WALKTHROUGH_MODE_TOP

fun WalkthroughView.key() = if (this == WalkthroughView.Current) WALKTHROUGH_VIEW_CURRENT else WALKTHROUGH_VIEW_CHART

@Singleton
class PrefsCore @Inject constructor(maker: PrefMaker, @param:ApplicationContext val context: Context) {
    companion object {
        const val GAME_SERVER_AUTO_DETECT = "auto_detect"

        // increase for each changed Onboarding screen
        const val CURRENT_ONBOARDING_VERSION = 2

        // #685
        const val MANUAL_SUPPORT_FILTER_FILE = "support_list_filter_manual"

        // #695
        const val SUPPORT_FILTER_PROFILE_FILE_PREFIX = "support_filter_profile_"

        // #685, #695
        const val LEGACY_SUPPORT_LIST_FILTER_KEY = "support_list_filter"
    }

    val onboardingCompletedVersion = maker.int("onboarding_completed_version")

    val scriptMode = maker.enum("script_mode", ScriptModeEnum.Battle)

    val gameServerRaw = maker.string(
        "game_server",
        GAME_SERVER_AUTO_DETECT,
    )

    val battleConfigList = maker.stringSet("autoskill_list")

    val storySkip = maker.bool("story_skip")

    val legacyWithdrawEnabled = maker.bool("withdraw_enabled")
    val retreatMergeMigrated = maker.bool("retreat_merge_migrated")

    val stopOnCEGet = maker.bool("stop_on_ce_get")
    val stopOnFirstClearRewards = maker.bool("stop_on_first_clear_rewards")

    val useRootForScreenshots = maker.bool("use_root_screenshot")
    val useShizuku = maker.bool("use_shizuku")
    val useRootControl = maker.bool("use_root_control")
    val recordScreen = maker.bool("record_screen")
    val screenshotDrops = maker.bool("screenshot_drops")
    val screenshotDropsUnmodified = maker.bool("screenshot_drops_unmodified")
    val screenshotBond = maker.bool("screenshot_bond")
    val missionPopupClear = maker.bool("mission_popup_clear")
    val missionPopupClearSeconds = maker.int("mission_popup_clear_seconds", 10)
    val hidePlayButton = maker.bool("hide_play_button")
    val debugMode = maker.bool("debug_mode")
    val supportReaderDiagnostics = maker.bool("support_reader_diagnostics")
    val autoStartService = maker.bool("auto_start_service")
    val checkForUpdates = maker.bool("check_for_updates", true)
    val updateAutomatically = maker.bool("update_automatically", true)
    val updateOnMobileData = maker.bool("update_on_mobile_data", false)
    val updateLastCheckAt = maker.string("update_last_check_at")
    val updateLastResult = maker.string("update_last_result")
    val updateLaterVersion = maker.string("update_later_version")
    val updateLaterUntil = maker.string("update_later_until")
    val updateSkippedVersion = maker.string("update_skipped_version")
    val updateDeclinedVersion = maker.string("update_declined_version")
    val updateDeclinedUntil = maker.string("update_declined_until")
    val updateFailedVersion = maker.string("update_failed_version")
    val updatePendingVersion = maker.string("update_pending_version")
    val updatePendingPath = maker.string("update_pending_path")
    val updateUnknownSourcesExplained = maker.bool("update_unknown_sources_explained", false)
    val appTheme = maker.enum("app_theme", AppTheme.System)

    val hideSQInAPResources = maker.bool("hide_sq_in_ap_resources", true)
    val weeklyRouteFeatureEnabled = maker.bool("weekly_route_feature_enabled", true)
    val bondTrackingFeatureEnabled = maker.bool("bond_tracking_feature_enabled", true)
    val questItemControl = QuestItemControlPrefsCore(maker)
    val weeklyRoute = WeeklyRoutePrefsCore(maker)

    val captureTrackerEnabled = maker.bool("capture_tracker_enabled", false)
    val captureConsentVersion = maker.int("capture_consent_version", 0)
    val captureStopWithService = maker.bool("capture_stop_with_service", false)
    val captureJpRoot = maker.bool("capture_jp_root", false)
    val captureConnectionMode = maker.enum("capture_connection_mode", CaptureConnectionMode.Vpn)
    val captureProxyPort = maker.int("capture_proxy_port", CaptureConnectionMode.DEFAULT_PROXY_PORT).map(
        defaultValue = CaptureConnectionMode.DEFAULT_PROXY_PORT,
        convert = CaptureConnectionMode::clampProxyPort,
        reverse = CaptureConnectionMode::clampProxyPort,
    )

    // #636, #685
    val legacySupportFilterEnabled = maker.bool("capture_support_filter_enabled", false)
    val legacySupportFilterServants = maker.stringSet("capture_support_filter_servants")
    val legacySupportFilterCes = maker.stringSet("capture_support_filter_ces")
    val supportFilterMigrated = maker.bool("capture_support_filter_migrated", false)

    // #695, #728
    val supportFilterFeature = maker.bool("support_filter_feature", false)
    val supportFilterOn = maker.bool("support_filter_on", false)

    // #708
    val supportFilterPanelOpen = maker.bool("support_filter_panel_open", false)
    val supportFilterSource = maker.enum("support_filter_source", SupportFilterSource.None)

    val supportFilterSourceName = maker.string("support_filter_source_name", "")
    val supportFilterProfiles = maker.stringSet("support_filter_profiles")

    // #685
    val supportFilterToggleMigrated = maker.bool("support_filter_toggle_migrated", false)
    val captureAdGuardAutoSwitch = maker.bool("capture_adguard_auto_switch", false)
    val captureAdGuardAutomationPassword = maker.string("capture_adguard_automation_password", "")

    val chaldeaSyncEnabled = maker.bool("chaldea_sync_enabled", false)
    val chaldeaSyncCloseMinutes = maker.int("chaldea_sync_close_minutes", 30)
    val chaldeaSyncStopMinutes = maker.int("chaldea_sync_stop_minutes", 10)

    // #362
    val chaldeaSyncRootGranted = maker.bool("chaldea_sync_root_granted", false)

    // #958
    val walkthroughMode = maker.string("walkthrough_mode", WALKTHROUGH_MODE_TOP)
    val walkthroughView = maker.string("walkthrough_view", WALKTHROUGH_VIEW_CHART)

    val widgetTheme = maker.enum("widget_theme", WidgetTheme.System) // #915
    val widgetShowLogButton = maker.bool("widget_show_log_button", true)
    val widgetDisplayStyle = maker.enum("widget_display_style", WidgetDisplayStyle.OneAccount)
    val widgetShowServiceButton = maker.bool("widget_show_service_button", true)
    val widgetShowServer = maker.bool("widget_show_server", false)

    val widgetBackgroundTransparency = maker.int("widget_background_transparency", 0)
    val logRetention = LogRetentionPrefsCore(maker)
    val recentChange = RecentChangePrefsCore(maker)
    val addedFeatureTuning = AddedFeatureTuningPrefsCore(maker)

    val shouldLimitFP = maker.bool("should_fp_limit")
    val limitFP = maker.int("fp_limit", 1)
    val fpAutoSell = maker.bool("fpAutoSell", false)
    val fpBannerPosition = maker.int("fpBannerPosition", 1)
    val fpSellDryRun = maker.bool("fpSellDryRun", FpSellPolicy.DEFAULT_DRY_RUN)

    val receiveEmbersWhenGiftBoxFull = maker.bool("receive_embers_when_gift_box_full")

    val supportSwipesPerUpdate = maker.int("support_swipes_per_update_x", 10)
    val supportMaxUpdates = maker.int("support_max_updates_x", 35)

    val minSimilarity = maker.int("min_similarity", 80)
    val mlbSimilarity = maker.int("mlb_similarity", 70)
    val stageCounterSimilarity = maker.int("stage_counter_similarity", 85)

    // FGA #2087
    val npCardTypeSimilarity = maker.int("card_type_similarity", 50)
    val npCardDetectionSimilarity = maker.int("np_card_detection_similarity", 80)
    val stageCounterNew = maker.bool("stage_counter_new")

    val skillDelay = maker.int("skill_delay", 500)
    val legacyMasterSkillMenuDelay = maker.int("master_skill_menu_delay", MASTER_SKILL_DELAY_DEFAULT_MS)
    val masterSkillDelayMigrated = maker.bool("master_skill_delay_migrated")
    val masterSkillDelay = maker.int("master_skill_delay", MASTER_SKILL_DELAY_DEFAULT_MS)
    val waitMultiplier = maker.int("wait_multiplier", 100)
    val waitBeforeTurn = maker.int("wait_before_turn", 500)
    val waitBeforeCards = maker.int("wait_before_cards", 2000)
    val waitAfterOrderChange = maker.int("wait_after_order_change", 1000)
    val servantDetailsWait = maker.int("servant_details_wait", 250)

    val clickWaitTime = maker.int("click_wait_time", 300)
    val clickDuration = maker.int("click_duration", 50)
    val clickDelay = maker.int("click_delay", 10)

    val swipeWaitTime = maker.int("swipe_wait_time", 700)
    val swipeDuration = maker.int("swipe_duration", 300)
    val swipeMultiplier = maker.int("swipe_multiplier", 100)

    val maxGoldEmberSetSize = maker.int("max_gold_ember_set_size", 1)
    val maxGoldEmberTotalCount = maker.int("max_gold_ember_total_count", 100)

    val stopAfterThisRun = maker.bool("stop_after_this_run")

    val playBtnLocation = maker.serialized(
        "play_btn_location",
        serializer = object : Serializer<Location> {
            override fun deserialize(serialized: String) = try {
                val split = serialized.split(',')

                Location(split[0].toInt(), split[1].toInt())
            } catch (e: Exception) {
                Location()
            }

            override fun serialize(value: Location) = "${value.x},${value.y}"
        },
        default = Location(),
    )

    val gameArea = GameAreaPrefsCore(maker)
    val gameAreaMode = gameArea.mode
    val gameOffsetLeft = gameArea.left
    val gameOffsetTop = gameArea.top
    val gameOffsetRight = gameArea.right
    val gameOffsetBottom = gameArea.bottom

    val dirRoot = maker.string("dir_root")
    val supportImagesExtractedVersion = maker.int("support_images_extracted_version")

    var showGameServer = maker.serialized(
        key = "show_game_server",
        default = listOf(GameServers.default),
        serializer = object : Serializer<List<GameServer>> {
            private val separator = ","
            override fun deserialize(serialized: String): List<GameServer> {
                val values = serialized.split(separator)
                return values.mapNotNull { GameServers.deserialize(it) }
            }

            override fun serialize(value: List<GameServer>): String = value.joinToString(separator)
        },
    )

    private val battleConfigMap = mutableMapOf<String, BattleConfigCore>()

    @Synchronized
    fun forBattleConfig(id: String): BattleConfigCore = battleConfigMap.getOrPut(id) {
        BattleConfigCore(
            id,
            context,
        )
    }

    @Synchronized
    fun removeBattleConfig(id: String) {
        battleConfigMap.remove(id)
        filterLinks.edit { SupportFilterServer.entries.forEach { remove(linkKey(it, id)) } }
    }

    private val perServerConfigPrefsMap = mutableMapOf<String, PerServerConfigPrefsCore>()

    fun forPerServerConfigPrefs(gameServer: GameServer): PerServerConfigPrefsCore =
        perServerConfigPrefsMap.getOrPut(gameServer.simple) {
            PerServerConfigPrefsCore(
                gameServer,
                context,
            )
        }

    val servantEnhancement = ServantEnhancementPrefsCore(maker)

    // #685
    val activeSupportFilterFile: android.content.SharedPreferences by lazy {
        context.getSharedPreferences(MANUAL_SUPPORT_FILTER_FILE, Context.MODE_PRIVATE)
    }

    // #695
    val activeSupportFilter: SupportPrefsCore by lazy { SupportPrefsCore(PrefMaker(activeSupportFilterFile)) }

    private val supportFilterProfileMap = mutableMapOf<String, SupportFilterProfileCore>()

    @Synchronized
    fun forSupportFilterProfile(id: String): SupportFilterProfileCore = supportFilterProfileMap.getOrPut(id) {
        SupportFilterProfileCore(
            id,
            context.getSharedPreferences(SUPPORT_FILTER_PROFILE_FILE_PREFIX + id, Context.MODE_PRIVATE),
        )
    }

    fun supportFilterProfilesToShow(ids: Set<String> = supportFilterProfiles.get()): List<SupportFilterProfileCore> =
        ids.map(::forSupportFilterProfile).filter { it.name.get().isNotBlank() }.sortedBy { it.name.get().lowercase() }

    @Synchronized
    fun addSupportFilterProfile(
        name: String,
        id: String = java.util.UUID.randomUUID().toString(),
    ): SupportFilterProfileCore {
        val profile = forSupportFilterProfile(id)
        profile.sharedPrefs.edit(commit = true) { clear() }
        profile.name.set(name)
        profile.commit()
        supportFilterProfiles.set(supportFilterProfiles.get() + id)
        commitMainFile()
        return profile
    }

    @Synchronized
    fun removeSupportFilterProfile(id: String) {
        supportFilterProfiles.set(supportFilterProfiles.get() - id)
        filterLinks.edit {
            filterLinks.all.forEach { (key, value) -> if (value == id) remove(key) }
        }
        commitMainFile()
        forSupportFilterProfile(id).sharedPrefs.edit(commit = true) { clear() }
        supportFilterProfileMap.remove(id)
        context.deleteSharedPreferences(SUPPORT_FILTER_PROFILE_FILE_PREFIX + id)
    }

    private val mainFile = maker.prefs

    private val filters by lazy {
        SupportFilterServer.entries.associateWith { server ->
            val file = context.getSharedPreferences("support_list_filter_$server", Context.MODE_PRIVATE)
            ActiveSupportFilter(server, file)
        }
    }

    fun supportFilter(server: SupportFilterServer) = filters.getValue(server)

    private val filterLinks by lazy { context.getSharedPreferences("support_filter_links", Context.MODE_PRIVATE) }

    private fun linkKey(server: SupportFilterServer, configId: String) = "$server:$configId"

    @Synchronized
    fun loadSupportFilter(
        profile: SupportFilterProfileCore,
        server: SupportFilterServer,
        configId: String? = null,
    ): Boolean {
        if (filterStatus.value != SupportFilterStatus.Ready ||
            profile.id !in supportFilterProfiles.get() ||
            !profile.scope.get().allows(server) ||
            profile.name.get().isBlank() ||
            (configId != null && configId !in battleConfigList.get())
        ) {
            return false
        }
        supportFilter(server).load(profile.support, SupportFilterSource.Profile, profile.name.get())
        if (configId != null) filterLinks.edit { putString(linkKey(server, configId), profile.id) }
        return true
    }

    @Synchronized
    fun applyBattleFilter(server: SupportFilterServer, configId: String, useScript: Boolean = false) {
        if (filterStatus.value != SupportFilterStatus.Ready || configId !in battleConfigList.get()) return
        val key = linkKey(server, configId)
        val profileId = filterLinks.getString(key, null)
        if (profileId != null) {
            if (!useScript && profileId in supportFilterProfiles.get() &&
                loadSupportFilter(forSupportFilterProfile(profileId), server)
            ) {
                return
            }
            filterLinks.edit { remove(key) }
        }
        val config = forBattleConfig(configId)
        supportFilter(server).load(config.support, SupportFilterSource.Config, config.name.get())
    }

    private val filterStatus = MutableStateFlow(SupportFilterStatus.Loading)
    val supportFilterStatus = filterStatus.asStateFlow()

    fun supportFilterInitFailed() {
        filterStatus.value = SupportFilterStatus.Unavailable
    }

    @Synchronized
    fun prepareSupportFilters() {
        for (filter in filters.values) filter.seed(this)
        filterStatus.value = SupportFilterStatus.Ready
    }

    fun commitMainFile() = mainFile.edit(commit = true) { }

    init {
        RetreatMergeMigration.run(
            done = retreatMergeMigrated,
            legacyWithdrawEnabled = legacyWithdrawEnabled,
            targets = battleConfigList.get().map {
                val config = forBattleConfig(it)
                RetreatMergeMigration.Target(config.turnLimitRetreatEnabled, config.turnLimitRetreatTurns)
            },
        )
        MasterSkillDelayMigration.run(
            done = masterSkillDelayMigrated,
            legacyDelay = legacyMasterSkillMenuDelay,
            currentDelay = masterSkillDelay,
        )
    }
}
