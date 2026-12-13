package io.github.fate_grand_automata.scripts.prefs

import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum
import io.github.lib_automata.PlatformPrefs
import kotlin.time.Duration

interface IPreferences {
    var scriptMode: ScriptModeEnum
    var gameServer: GameServer
    val battleConfigs: List<IBattleConfig>
    var showGameServers: List<GameServer>
    var selectedServerConfigPref: IPerServerConfigPrefs
    var selectedBattleConfig: IBattleConfig
    val storySkip: Boolean
    val stopOnCEGet: Boolean
    val stopOnFirstClearRewards: Boolean
    val boostItemSelectionMode: Int

    val useRootForScreenshots: Boolean
    val useShizuku: Boolean
    val recordScreen: Boolean
    val skillDelay: Duration
    val masterSkillMenuDelay: Duration
    val screenshotDrops: Boolean
    val screenshotDropsUnmodified: Boolean
    val screenshotBond: Boolean
    val missionPopupClear: Boolean
    val missionPopupClearDuration: Duration
    val supportReaderDiagnostics: Boolean
    var hidePlayButton: Boolean
    val hideSQInAPResources: Boolean
    val bondTrackingFeatureEnabled: Boolean
    val ignoreQuestItemUsage: Boolean

    var maxGoldEmberStackSize: Int
    var maxGoldEmberTotalCount: Int
    var stopAfterThisRun: Boolean

    var shouldLimitFP: Boolean
    var limitFP: Int
    var fpAutoSell: Boolean

    /** Left-arrow presses from the first banner on return: 1 = last banner (default), 2 = second from the end, up to 7. */
    var fpBannerPosition: Int
    var fpSellDryRun: Boolean

    /** Build policy supplied by the app; never persisted. */
    val fpSellStableBuild: Boolean

    var receiveEmbersWhenGiftBoxFull: Boolean

    val stageCounterSimilarity: Double
    val stageCounterNew: Boolean
    val waitBeforeTurn: Duration
    val waitBeforeCards: Duration
    val waitAfterOrderChange: Duration
    val servantDetailsWait: Duration

    val npCardDetectionSimilarity: Double
    val npCardTypeSimilarity: Double

    val support: ISupportPreferencesCommon
    val platformPrefs: PlatformPrefs
    val gestures: IGesturesPreferences

    val servant: IServantEnhancementPreferences

    val skillLevel: ISkillLevelPreferences

    fun getPerServerConfigPref(server: GameServer): IPerServerConfigPrefs

    fun addPerServerConfigPref(server: GameServer): IPerServerConfigPrefs

    fun forBattleConfig(id: String): IBattleConfig
    fun addBattleConfig(id: String): IBattleConfig
    fun removeBattleConfig(id: String)
    fun isOnboardingRequired(): Boolean
    fun completedOnboarding()

    fun updateCompletedRuns(runs: Int)
    fun resetCompletedRuns()
}

val IPreferences.wantsMediaProjectionToken get() = !useRootForScreenshots && !useShizuku
