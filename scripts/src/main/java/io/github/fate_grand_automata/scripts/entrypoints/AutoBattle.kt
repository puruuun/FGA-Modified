package io.github.fate_grand_automata.scripts.entrypoints

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.ScriptLog
import io.github.fate_grand_automata.scripts.ScriptNotify
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.enums.MaterialEnum
import io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum
import io.github.fate_grand_automata.scripts.models.BoostItem
import io.github.fate_grand_automata.scripts.models.FieldSlot
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.modules.Battle
import io.github.fate_grand_automata.scripts.modules.BondTracker
import io.github.fate_grand_automata.scripts.modules.CaptureBattleTracker
import io.github.fate_grand_automata.scripts.models.BondFrame
import io.github.fate_grand_automata.scripts.models.BondSummary
import io.github.fate_grand_automata.scripts.modules.CEDropsTracker
import io.github.fate_grand_automata.scripts.modules.CommandCodeReward
import io.github.fate_grand_automata.scripts.modules.ConnectionRetry
import io.github.fate_grand_automata.scripts.modules.MaterialsTracker
import io.github.fate_grand_automata.scripts.modules.MissionPopupClear
import io.github.fate_grand_automata.scripts.modules.QuestLaunch
import io.github.fate_grand_automata.scripts.modules.Refill
import io.github.fate_grand_automata.scripts.modules.ScreenshotDrops
import io.github.fate_grand_automata.scripts.modules.Support
import io.github.fate_grand_automata.scripts.modules.TurnLimitRetreat
import io.github.fate_grand_automata.scripts.modules.Withdraw
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.lib_automata.EntryPoint
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Match
import io.github.lib_automata.ScriptAbortException
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Checks if Support Selection menu is up (both standard 10-tab and compact 11-tab layouts).
 * Does not wrap in useSameSnapIn because AutoBattle.loop already holds a snapshot and
 * ScreenshotManager.useSameSnapIn is not re-entrant.
 */
fun IFgoAutomataApi.isInSupport(): Boolean =
    locations.support.screenCheckRegion.exists(images[Images.SupportScreen], similarity = 0.85) ||
        locations.support.screenCheckRegion.exists(images[Images.SupportScreenCompact], similarity = 0.85)

/** Shared with offline device QA; keeps the battle loop's default similarity and centered region. */
fun IFgoAutomataApi.isRankUpScreen() = images[Images.RankUp] in locations.rankUpRegion

fun IFgoAutomataApi.isInventoryFull() =
    images[Images.InventoryFull] in locations.inventoryFullRegion

/**
 * Script for starting quests, selecting the support and doing battles.
 */
@ScriptScope
class AutoBattle @Inject constructor(
    exitManager: ExitManager,
    api: IFgoAutomataApi,
    private val state: BattleState,
    private val battle: Battle,
    private val support: Support,
    private val withdraw: Withdraw,
    private val questLaunch: QuestLaunch,
    private val screenshotDrops: ScreenshotDrops,
    private val connectionRetry: ConnectionRetry,
    private val refill: Refill,
    private val matTracker: MaterialsTracker,
    private val ceDropsTracker: CEDropsTracker,
    private val bonds: BondTracker,
    private val turnLimitRetreat: TurnLimitRetreat,
    private val capture: CaptureBattleTracker? = null,
    private val missionPopupClear: MissionPopupClear = MissionPopupClear(api),
    private val commandCodeReward: CommandCodeReward = CommandCodeReward(api),
) : EntryPoint(exitManager), IFgoAutomataApi by api {
    sealed class ExitReason(val cause: Exception? = null) {
        data object Abort : ExitReason()
        class Unexpected(cause: Exception) : ExitReason(cause)
        data object CEGet : ExitReason()
        class LimitCEs(val count: Int) : ExitReason()
        data object FirstClearRewards : ExitReason()
        class LimitMaterials(val count: Int) : ExitReason()
        data object WithdrawDisabled : ExitReason()
        data object APRanOut : ExitReason()
        data object InventoryFull : ExitReason()
        class LimitRuns(val count: Int) : ExitReason()
        data object SupportSelectionManual : ExitReason()
        data object SupportSelectionPreferredNotSet : ExitReason()
        data object SupportSkillDisplayFailed : ExitReason()
        /** The OCR engine cannot read the preferred support conditions (issue #811); [reason] is the engine's own text. */
        class SupportEngineUnavailable(val reason: String) : ExitReason()
        data object QuestItemSettingFailed : ExitReason()
        class BondMax(val positions: List<Int>) : ExitReason()
        class DirectCardsUnavailable(val sequence: String) : ExitReason()
        class SkillCommandParseError(cause: Exception) : ExitReason(cause)
        class CardPriorityParseError(val msg: String) : ExitReason()
        data object Paused : ExitReason()
        data object StopAfterThisRun : ExitReason()
        data object OutOfCommandSpells: ExitReason()
        data object CommandStartRecognitionFailed : ExitReason()
        class CommandStartTargetUnavailable(val servant: Int) : ExitReason()
        class CommandStartWaitLimit(val turns: Int) : ExitReason()
        data object CommandStartReturnFailed : ExitReason()
        data object ShuffleUntilReturnFailed : ExitReason()
        data class ShuffleUntilUnmet(val reason: io.github.fate_grand_automata.scripts.modules.ShuffleEndReason, val presses: Int) : ExitReason()
        data object CommandStartDuplicateTargets : ExitReason()
        data object CommandStartTargetsUnavailable : ExitReason()
        data object TurnLimitRetreatFailed : ExitReason()
        data class TurnLimitRetreatStreak(val count: Int) : ExitReason()
    }

    internal class BattleExitException(val reason: ExitReason) : Exception(reason.cause)

    class ExitException(val reason: ExitReason, val state: ExitState) : Exception(reason.cause)

    private var isContinuing = false

    // for tracking whether the story skip button could be visible in the current screen
    private var storySkipPossible = true

    // for tracking whether to check for servant death and wave transition animations
    private var isInBattle = false


    private var canScreenshotBondCE = false

    private var missionPopupClearedForRepeat = false

    override fun script(): Nothing = try { runLoop() } finally { finishRun() }

    private var routeQuest = false

    /** Weekly route already tapped a validated panel. Reuse AP handling and battle, but never choose a map quest blindly. */
    fun runSelectedQuest(): Nothing {
        routeQuest = true
        // The weekly mission route never retreats.
        turnLimitRetreat.disabled = true
        isContinuing = false
        isInBattle = false
        storySkipPossible = true
        return try {
            runLoop(selectedQuest = true)
        } finally {
            routeQuest = false
            turnLimitRetreat.disabled = false
        }
    }

    /**
     * Runs after [Battle.performBattle] asked for a turn-limit retreat. Cleared `isInBattle` first so the
     * death-animation and between-waves checks never tap the result window or the quest list.
     */
    private fun retreatFromQuest() {
        isInBattle = false
        storySkipPossible = true
        isContinuing = false
        turnLimitRetreat.execute()
        battle.abandonRun()
        turnLimitRetreat.checkStreak()
    }

    /** A party wipe: withdraw, then reset the run like a turn-limit retreat (no run is counted). */
    private fun wipeWithdraw() {
        if (!withdraw.withdraw()) return
        isInBattle = false
        storySkipPossible = true
        isContinuing = false
        battle.abandonRun()
        turnLimitRetreat.checkStreak()
    }

    private fun runLoop(selectedQuest: Boolean = false): Nothing {
        commandCodeReward.clear()
        try {
            // Before the first tap: the score and NP level conditions need the OCR engine (issue #811).
            support.requireEngine()
            capture?.start()
            if (selectedQuest) { battle.resetState(); capture?.beginBattle(); afterSelectingQuest() }
            loop()
        } catch (e: BattleExitException) {
            throw ExitException(e.reason, makeExitState())
        } catch (_: ScriptAbortException) {
            throw ExitException(ExitReason.Abort, makeExitState())
        } catch (e: Exception) {
            throw ExitException(ExitReason.Unexpected(e), makeExitState())
        }
    }

    /** Once per script, not once per route quest: trackers contain cumulative resource use. */
    fun finishRun(updateRunLimit: Boolean = true) {
        refill.autoDecrement()
        matTracker.autoDecrement()
        ceDropsTracker.autoDecrement()
        val perServerConfigPref = prefs.selectedServerConfigPref
        if (updateRunLimit && perServerConfigPref.shouldLimitRuns) {
            perServerConfigPref.limitRuns -= state.runs
            if (perServerConfigPref.limitRuns <= 0) {
                perServerConfigPref.limitRuns = 1
                perServerConfigPref.shouldLimitRuns = false
            }
        }
    }

    override fun pausedStatus() =
        ExitException(ExitReason.Paused, makeExitState())

    private fun useBoostItem() {
        val boostItem = BoostItem.of(prefs.boostItemSelectionMode)
        if (boostItem is BoostItem.Enabled) {
            locations.locate(boostItem).click()

            // in case you run out of items
            if (boostItem !is BoostItem.Enabled.Skip) {
                locations.locate(BoostItem.Enabled.Skip).click()
            }
        }
    }

    class ExitState(
        val timesRan: Int,
        val runLimit: Int?,
        val timesRefilled: Int,
        val refillLimit: Int,
        val ceDropCount: Int,
        val materials: Map<MaterialEnum, Int>,
        val wipeWithdrawCount: Int = 0,
        val turnLimitRetreatCount: Int = 0,
        val totalTime: Duration,
        val averageTimePerRun: Duration,
        val minTurnsPerRun: Int,
        val maxTurnsPerRun: Int,
        val averageTurnsPerRun: Double,
        val bond: BondSummary? = null
    )

    private fun makeExitState(): ExitState {
        return ExitState(
            timesRan = state.runs,
            runLimit = if (prefs.selectedServerConfigPref.shouldLimitRuns) prefs.selectedServerConfigPref.limitRuns else null,
            timesRefilled = refill.timesRefilled,
            refillLimit = prefs.selectedServerConfigPref.currentAppleCount,
            ceDropCount = ceDropsTracker.count,
            materials = matTracker.farmed,
            wipeWithdrawCount = turnLimitRetreat.wipeCount,
            turnLimitRetreatCount = turnLimitRetreat.turnLimitCount,
            totalTime = state.totalBattleTime,
            averageTimePerRun = state.averageTimePerRun,
            minTurnsPerRun = state.minTurnsPerRun,
            maxTurnsPerRun = state.maxTurnsPerRun,
            averageTurnsPerRun = state.averageTurnsPerRun,
            bond = bonds.summary()
        )
    }

    private fun loop(): Nothing {
        // a map of validators and associated actions
        // if the validator function evaluates to true, the associated action function is called
        val retryAction: () -> Unit = { connectionRetry.retry() }
        val commandCodeRewardAction: () -> Unit = { commandCodeReward.onReward() }
        val ceRewardDetailsAction: () -> Unit = { ceRewardDetails() }
        val keepsCommandCodeReward = setOf(retryAction, commandCodeRewardAction, ceRewardDetailsAction)
        val screens: Map<() -> Boolean, () -> Unit> = mapOf(
            { connectionRetry.needsToRetry() } to retryAction,
            { battle.isIdle() } to {
                storySkipPossible = false
                isInBattle = true
                missionPopupClearedForRepeat = false
                bonds.beginBattle()
                battle.performBattle()
                if (turnLimitRetreat.pending) retreatFromQuest()
            },
            { isInMenu() } to { menu() },
            { isStartingNp() } to { skipNp() },
            { bonds.isScreen() } to { trackedBondResult() },
            { isInBondScreen() } to { handleBondScreen() },
            { isInResult() } to { result() },
            { isInDropsScreen() } to { dropScreen() },
            { isInQuestRewardScreen() } to { questReward() },
            { isInSupport() } to { support() },
            { isRepeatScreen() } to { repeatQuest() },
            { isInOrdealCallOutOfPodsScreen() } to { closeBottomCentreDialog() },
            { isInInterludeEndScreen() } to { locations.interludeCloseClick.click() },
            { withdraw.needsToWithdraw() } to { wipeWithdraw() },
            { needsToStorySkip() } to { skipStory() },
            { isFriendRequestScreen() } to { skipFriendRequestScreen() },
            { isBond10CEReward() } to { bond10CEReward() },
            { commandCodeReward.isRewardScreen() } to commandCodeRewardAction,
            { isCeRewardDetails() } to ceRewardDetailsAction,
            { isDeathAnimation() } to { locations.battle.battleSafeMiddleOfScreenClick.click() },
            { isRankUp() } to { locations.middleOfScreenClick.click() },
            { isBetweenWaves() } to { locations.battle.battleSafeMiddleOfScreenClick.click() },
        )

        // Loop through SCREENS until a Validator returns true
        while (true) {
            val actor = useSameSnapIn {
                screens
                    .asSequence()
                    .filter { (validator, _) -> validator() }
                    .map { (_, actor) -> actor }
                    .firstOrNull()
            }

            if (actor != null && actor !in keepsCommandCodeReward) commandCodeReward.clear()
            actor?.invoke()

            0.5.seconds.wait()
        }
    }

    /**
     *  Checks if in menu.png is on the screen, indicating that a quest can be chosen.
     */
    private fun isInMenu() = images[Images.Menu] in locations.menuScreenRegion

    /**
     * Resets the battle state, clicks on the quest and refills the AP if needed.
     */
    private fun menu() {
        if (routeQuest) throw BattleExitException(ExitReason.StopAfterThisRun)
        // In case the repeat loop breaks and we end up in menu (like withdrawing from quests)
        isContinuing = false
        turnLimitRetreat.onQuestListSeen()

        battle.resetState()

        // After the finished run is counted and its normal end (run limit, stop after this run) is decided, before
        // the quest tap, which can open the AP refill: a run whose engine was lost spends nothing more (issue #811).
        support.requireEngine()

        capture?.beginBattle()

        showRefillsAndRunsMessage()

        // Click uppermost quest
        locations.menuSelectQuestClick.click()

        afterSelectingQuest()
    }

    /**
     * Checks if the Quest Completed screen is up. This can be one of many screens:
     * - Bond point distribution
     * - Bond level up
     * - Master EXP gains
     * - Dropped materials
     * - Master Level or Mystic Codes level ups
     *
     * All screens need to be included in case of getting stuck in one of them because of lags or
     * too few clicks.
     */
    private fun isInResult(): Boolean {
        val cases = sequenceOf(
            images[Images.Result] to locations.resultScreenRegion,
            images[Images.MasterLevelUp] to locations.resultMasterLvlUpRegion,
            images[Images.MasterExp] to locations.resultMasterExpRegion
        )

        return cases.any { (image, region) -> image in region }
    }

    private fun isInBondScreen() = images[Images.Bond] in locations.resultBondRegion

    private fun handleBondScreen(){
        capture?.checkBond()
        canScreenshotBondCE = true

        if (prefs.screenshotBond){
            screenshotDrops.screenshotBond()
            messages.notify(ScriptNotify.BondLevelUp)
            0.5.seconds.wait()
        }

        result()
    }

    private fun trackedBondResult() {
        isInBattle = false
        val frame = bonds.process()
        if (frame is BondFrame.Other) return
        if (frame is BondFrame.LevelUp) {
            canScreenshotBondCE = true
            if (prefs.screenshotBond) {
                screenshotDrops.screenshotBond()
                messages.notify(ScriptNotify.BondLevelUp)
            }
        }
        // Advance one screen so a following level-up popup cannot be skipped.
        result()
    }

    private fun isBond10CEReward() =
        locations.resultCeRewardRegion.exists(images[Images.Bond10Reward], similarity = 0.75)

    /**
     * It seems like we need to click on CE (center of screen) to accept them
     */
    private fun bond10CEReward(){
        if (prefs.screenshotBond && canScreenshotBondCE){
            screenshotDrops.screenshotBond()
            0.5.seconds.wait()
            canScreenshotBondCE = false
        }

        locations.scriptArea.center.click()
    }

    private fun isCeRewardDetails() =
        images[Images.CEDetails] in locations.resultCeRewardDetailsRegion

    private fun isDeathAnimation() =
        isInBattle && FieldSlot.list
            .map { locations.battle.servantPresentRegion(it) }
            .count { it.exists(images[Images.ServantExist], similarity = 0.70) } in 1..2

    private fun ceRewardDetails() {
        bonds.finishResult()
        if (commandCodeReward.isDetailAfterReward()) {
            locations.resultCeRewardCloseClick.click()
            return
        }
        if (prefs.stopOnCEGet) {
            // Count the current run
            state.nextRun()

            throw BattleExitException(ExitReason.CEGet)
        } else messages.notify(ScriptNotify.CEGet)

        locations.resultCeRewardCloseClick.click()
    }

    /**
     * Clicks through the reward screens.
     */
    private fun result() {
        capture?.checkBond()
        bonds.finishResult()
        isInBattle = false
        locations.resultClick.click(
            times = if (bonds.enabled) 1 else if (prefs.screenshotBond) 5 else 15
        )
        storySkipPossible = true
    }

    private fun isInDropsScreen() =
        images[Images.MatRewards] in locations.resultMatRewardsRegion

    private fun dropScreen() {
        capture?.checkBond()
        bonds.finishResult()
        canScreenshotBondCE = false

        ceDropsTracker.lookForCEDrops()
        matTracker.parseMaterials()
        screenshotDrops.screenshotDrops()

        locations.resultMatRewardsRegion.click()
    }

    private fun isInOrdealCallConfirmPodUseScreen(): Boolean {
        return findImage(locations.ordealCallConfirmPodUseRegion, Images.StartQuest)
    }

    private fun isInOrdealCallOutOfPodsScreen(): Boolean {
        return findImage(locations.ordealCallOutOfPodsRegion, Images.Close)
    }

    private fun closeBottomCentreDialog() {
        locations.ordealCallOutOfPodsClick.click()
    }

    private fun findRepeatButton(): Match? {
        var match = locations.continueRegion.find(images[Images.Repeat])

        // for TranslateFGO where the Repeat button is in English
        if (match == null && prefs.gameServer is GameServer.Jp) {
            match = locations.continueRegion.find(images[Images.Repeat, GameServers.default])
        }
        return match
    }

    private fun isRepeatScreen() = findRepeatButton() != null

    private fun repeatQuest() {
        bonds.finishResult()
        // Needed to show we don't need to enter the "StartQuest" function
        isContinuing = true
        storySkipPossible = false

        // Pressing Continue option after completing a quest, resetting the state as would occur in "Menu" function
        battle.resetState()

        // After the finished run is counted and its normal end is decided, before the mission popup taps and
        // Continue, which can open the AP refill: a run whose engine was lost spends nothing more (issue #811).
        support.requireEngine()

        capture?.beginBattle()

        if (prefs.missionPopupClear && !missionPopupClearedForRepeat) {
            missionPopupClearedForRepeat = true
            missionPopupClear.clear(prefs.missionPopupClearDuration)
        }

        val continueButtonRegion = findRepeatButton()?.region
            ?: return

        // If Boost items are usable, Continue button shifts to the right
        val useBoost = if (continueButtonRegion.x > locations.scriptArea.center.x + 350) {
            val boost = BoostItem.of(prefs.boostItemSelectionMode)

            boost is BoostItem.Enabled && boost != BoostItem.Enabled.Skip
        } else false

        if (useBoost) {
            locations.continueBoostClick.click()
            useBoostItem()
        } else continueButtonRegion.click()

        missionPopupClearedForRepeat = false

        showRefillsAndRunsMessage()

        // If Stamina is empty, follow same protocol as is in "Menu" function Auto refill.
        afterSelectingQuest()
    }

    private fun isFriendRequestScreen() =
        images[Images.SupportExtra] in locations.resultFriendRequestRegion

    private fun skipFriendRequestScreen() {
        val supportPrefs = prefs.selectedBattleConfig.support
        val sendRequest = supportPrefs.selectionMode == SupportSelectionModeEnum.Preferred &&
            supportPrefs.autoFriendRequest && !supportPrefs.friendsOnly

        if (!sendRequest) {
            locations.resultFriendRequestRejectClick.click()
            messages.log(ScriptLog.FriendRequest(sent = false, fallbackReject = false))
            return
        }

        locations.resultFriendRequestSendClick.click()
        1.seconds.wait()
        // Capture again after the tap and wait; never reuse the loop's detection frame.
        val fallbackReject = useSameSnapIn { isFriendRequestScreen() }
        if (fallbackReject) locations.resultFriendRequestRejectClick.click()
        messages.log(ScriptLog.FriendRequest(sent = true, fallbackReject = fallbackReject))
    }

    private fun isInInterludeEndScreen() =
        images[Images.Close] in locations.interludeEndScreenClose

    /**
     * Checks if FGO is on the quest reward screen for Mana Prisms, SQ, ...
     */
    private fun isInQuestRewardScreen() =
        images[Images.QuestReward] in locations.resultQuestRewardRegion

    /**
     * Handles the quest rewards screen.
     */
    private fun questReward() {
        bonds.finishResult()
        if (prefs.stopOnFirstClearRewards) {
            // Count the current run
            state.nextRun()

            throw BattleExitException(ExitReason.FirstClearRewards)
        }

        locations.resultClick.click()
    }

    // Selections Support option
    private fun support() {
        canScreenshotBondCE = false

        support.selectSupport()

        if (!isContinuing) {
            4.seconds.wait()
            party()
        }
    }

    /** Launches after support selection; starting directly on the party screen is unsupported. */
    private fun party() {
        canScreenshotBondCE = false
        startQuest()
        // Let the transition settle before checking battle screens again.
        5.seconds.wait()
    }

    /**
     * Checks if the SKIP button exists on the screen.
     */
    private fun needsToStorySkip() =
        prefs.storySkip && storySkipPossible &&
                locations.menuStorySkipRegion.exists(images[Images.StorySkip], similarity = 0.7)

    private fun skipStory() {
        locations.menuStorySkipClick.click()
        0.5.seconds.wait()
        locations.menuStorySkipYesClick.click()
    }

    /**
     * Checks if BetterFGO is running and an NP is starting.
     */
    private fun isStartingNp() =
        prefs.gameServer.betterFgo && locations.npStartedRegion.isWhite()

    /**
     * Black screen probably means we're between waves.
     */
    private fun isBetweenWaves() =
        isInBattle && locations.npStartedRegion.isBlack()

    /**
     * Taps in the center a few times to trigger NP skip in BetterFGO.
     */
    private fun skipNp() {
        0.6.seconds.wait()
        locations.battle.battleSafeMiddleOfScreenClick.click(10)
    }

    private fun isRankUp() = isRankUpScreen()

    /**
     * Starts the quest after the support has already been selected. The following features are done optionally:
     * 1. The configured party is selected if it is set in the selected AutoSkill config
     * Teapot/Storm Pod settings are confirmed after party selection and before Quest Start.
     * 2. A boost item is selected if [IPreferences.boostItemSelectionMode] is set (needed in some events)
     * 3. The story is skipped if [IPreferences.storySkip] is activated
     */
    private fun startQuest() {
        questLaunch.start()

        useBoostItem()
        storySkipPossible = true
    }

    /**
     * Will show a toast informing the user of number of runs and how many apples have been used so far.
     * Also shows CE drop count (if any have dropped).
     */
    private fun showRefillsAndRunsMessage() {
        if (state.runs < 1) return
        
        messages.notify(
            ScriptNotify.BetweenRuns(
                refills = refill.timesRefilled,
                runs = state.runs,
                ceDrops = ceDropsTracker.count
            )
        )
    }

    private fun afterSelectingQuest() {
        // delay so refill with copper is not disturbed
        2.5.seconds.wait()

        var closeScreen = false
        var inventoryFull = false
        var confirmPodUsage = false

        useSameSnapIn {
            closeScreen = isInOrdealCallOutOfPodsScreen()
            inventoryFull = isInventoryFull()
            confirmPodUsage = isInOrdealCallConfirmPodUseScreen()
        }

        when {
            closeScreen -> throw BattleExitException(ExitReason.LimitRuns(state.runs))
            inventoryFull -> throw BattleExitException(ExitReason.InventoryFull)
            confirmPodUsage -> locations.ordealCallConfirmPodUseRegion.center.click()
        }

        refill.refill()
    }
}
