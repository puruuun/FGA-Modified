package io.github.fate_grand_automata.runner

import android.app.Service
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.widget.Toast
import androidx.annotation.VisibleForTesting
import dagger.hilt.EntryPoints
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.scopes.ServiceScoped
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.accessibility.TapperService
import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.battlelog.BattleLogRepository
import io.github.fate_grand_automata.battlelog.BattleLogSource
import io.github.fate_grand_automata.battlelog.shouldRecordBattleLog
import io.github.fate_grand_automata.capture.CaptureAutoStart
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.captureSafely
import io.github.fate_grand_automata.di.script.ScriptComponent
import io.github.fate_grand_automata.di.script.ScriptComponentBuilder
import io.github.fate_grand_automata.di.script.ScriptEntryPoint
import io.github.fate_grand_automata.di.service.ServiceCoroutineScope
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.entrypoints.AutoCEEnhance
import io.github.fate_grand_automata.scripts.entrypoints.AutoFriendGacha
import io.github.fate_grand_automata.scripts.entrypoints.AutoGiftBox
import io.github.fate_grand_automata.scripts.entrypoints.AutoLottery
import io.github.fate_grand_automata.scripts.entrypoints.AutoServantLevel
import io.github.fate_grand_automata.scripts.entrypoints.AutoWeeklyRoute
import io.github.fate_grand_automata.scripts.entrypoints.SkillLevelScript
import io.github.fate_grand_automata.scripts.entrypoints.SupportImageMaker
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum
import io.github.fate_grand_automata.scripts.modules.SkillLevelStep
import io.github.fate_grand_automata.scripts.modules.SlotStop
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.fate_grand_automata.shizuku.PrivilegedServiceConnection
import io.github.fate_grand_automata.ui.exit.BattleExit
import io.github.fate_grand_automata.ui.launcher.ScriptLauncher
import io.github.fate_grand_automata.ui.launcher.ScriptLauncherResponse
import io.github.fate_grand_automata.ui.more.GameAreaPreviewManager
import io.github.fate_grand_automata.ui.runner.ScriptRunnerUIState
import io.github.fate_grand_automata.ui.runner.ScriptRunnerUIStateHolder
import io.github.fate_grand_automata.ui.support_img_namer.showSupportImageNamer
import io.github.fate_grand_automata.update.InstallGuard
import io.github.fate_grand_automata.util.FakedComposeView
import io.github.fate_grand_automata.util.ImageLoader
import io.github.fate_grand_automata.util.KnownException
import io.github.fate_grand_automata.util.ScriptMessages
import io.github.fate_grand_automata.util.ScriptState
import io.github.fate_grand_automata.util.StorageProvider
import io.github.fate_grand_automata.util.WEEKLY_ROUTE_TAG
import io.github.fate_grand_automata.util.displayText
import io.github.fate_grand_automata.util.messageAndStackTrace
import io.github.fate_grand_automata.util.set
import io.github.fate_grand_automata.util.showOverlayDialog
import io.github.fate_grand_automata.util.skillLevelStepMessage
import io.github.fate_grand_automata.util.skillLevelSummary
import io.github.lib_automata.EntryPoint
import io.github.lib_automata.ScreenshotService
import io.github.lib_automata.ScriptAbortException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds

private const val PROBE_SUMMARY_LINES = 25

internal fun PrivilegedServiceConnection.foregroundPackageOrNull(): String? = try {
    call { it.foregroundPackage() }
} catch (e: KnownException) {
    if (e.reason == KnownException.Reason.RootServiceUnavailable ||
        e.reason == KnownException.Reason.RootServiceConnectionLost
    ) {
        throw e
    }
    Timber.e(e, "Failed to get the foreground app from Shizuku")
    null
}

@ServiceScoped
class ScriptManager @Inject constructor(
    private val service: Service,
    @param:ApplicationContext private val context: Context,
    private val imageLoader: ImageLoader,
    private val preferences: IPreferences,
    private val prefsCore: PrefsCore,
    private val storageProvider: StorageProvider,
    private val messages: ScriptMessages,
    private val uiStateHolder: ScriptRunnerUIStateHolder,
    private val clipboardManager: ClipboardManager,
    private val messageBox: ScriptRunnerMessageBox,
    @param:ServiceCoroutineScope private val scope: CoroutineScope,
    private val launcherResponseHandler: ScriptLauncherResponseHandler,
    private val weeklyRoute: WeeklyRouteFlow,
    private val gameAreaPreview: GameAreaPreviewManager,
    private val battleLog: BattleLogRepository,
    private val ownerTestScripts: OwnerTestScripts,
    private val privilegedConnection: PrivilegedServiceConnection,
) {
    var scriptState: ScriptState = ScriptState.Stopped
        private set(value) {
            field = value
            if (value is ScriptState.Stopped) dropStateHold()
        }

    private val runLock = Any()
    private var serviceEnded = false
    private var stateHold: InstallGuard.ScriptHold? = null

    private fun dropStateHold() = synchronized(runLock) {
        stateHold?.release()
        stateHold = null
    }

    fun onServiceDestroyed() = synchronized(runLock) {
        serviceEnded = true
        stopScript()
        dropStateHold()
    }

    private val runEngines = RunEngines()

    fun releaseEngines() = runEngines.release()

    private fun StringBuilder.appendWeeklyResults(
        context: Context,
        results: List<io.github.fate_grand_automata.scripts.weekly.StopResult>,
    ) {
        results.forEach { result ->
            val status = when (result.status) {
                io.github.fate_grand_automata.scripts.weekly.StopStatus.Done ->
                    context.getString(R.string.weekly_route_status_done)

                io.github.fate_grand_automata.scripts.weekly.StopStatus.NotFound -> context.getString(
                    R.string.weekly_route_status_not_found,
                    context.getString(R.string.weekly_route_check_log),
                )

                io.github.fate_grand_automata.scripts.weekly.StopStatus.Aborted -> context.getString(
                    R.string.weekly_route_status_aborted,
                    context.getString(R.string.weekly_route_check_log),
                )

                io.github.fate_grand_automata.scripts.weekly.StopStatus.NotRun ->
                    context.getString(R.string.weekly_route_status_not_run)
            }
            append("\n")
            append(
                context.getString(
                    R.string.weekly_route_summary_line,
                    result.item.quest.chapter,
                    result.item.quest.name,
                    result.item.quest.ap,
                    result.done,
                    result.item.count,
                    status,
                ),
            )
        }
    }

    // docs/design/0009-weekly-mission-route.md
    private fun probeSummary(context: Context, reason: AutoWeeklyRoute.ExitReason.Probed): String {
        val results = reason.results
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        val path = "weeklyRoute/probe/probe-${reason.server}-$stamp.csv"
        val saved = runCatching {
            storageProvider.writeDiagnosticFile(path, "text/csv") { out ->
                out.write(
                    io.github.fate_grand_automata.scripts.weekly.WeeklyProbe.csv(results).toByteArray(Charsets.UTF_8),
                )
            }
        }.onFailure { Timber.tag(WEEKLY_ROUTE_TAG).w(it, "mode=probe csv write failed path=%s", path) }.isSuccess
        weeklyRoute.rememberProbeSucceeded(
            reason.server,
            results.filter {
                it.status == io.github.fate_grand_automata.scripts.weekly.ProbeStatus.Success
            }.map { it.quest.id },
        )
        Timber.tag(WEEKLY_ROUTE_TAG).i(
            "mode=probe summary quests=${results.size} csv=${if (saved) "diagnostics/$path" else "failed"}",
        )
        return buildString {
            append(
                context.getString(
                    if (reason.userStopped) {
                        R.string.weekly_probe_summary_user
                    } else {
                        R.string.weekly_probe_summary_finished
                    },
                ),
            )
            for (status in io.github.fate_grand_automata.scripts.weekly.ProbeStatus.entries) {
                val count = results.count { it.status == status }
                if (count > 0) {
                    append("\n").append(
                        context.getString(
                            R.string.weekly_probe_count,
                            context.getString(probeStatusName(status)),
                            count,
                        ),
                    )
                }
            }
            val failures = results.filter {
                it.status != io.github.fate_grand_automata.scripts.weekly.ProbeStatus.Success &&
                    it.status != io.github.fate_grand_automata.scripts.weekly.ProbeStatus.NotRun
            }
            failures.take(PROBE_SUMMARY_LINES).forEach {
                append("\n").append(
                    context.getString(
                        R.string.weekly_probe_line,
                        it.quest.chapter.replace('\n', ' '),
                        it.quest.name,
                        context.getString(probeStatusName(it.status)),
                    ),
                )
            }
            if (failures.size > PROBE_SUMMARY_LINES) {
                append("\n").append(
                    context.getString(R.string.weekly_probe_more, failures.size - PROBE_SUMMARY_LINES),
                )
            }
            append("\n").append(
                if (saved) {
                    context.getString(R.string.weekly_probe_csv, "diagnostics/$path")
                } else {
                    context.getString(
                        R.string.weekly_probe_csv_failed,
                    )
                },
            )
        }
    }

    private fun probeStatusName(status: io.github.fate_grand_automata.scripts.weekly.ProbeStatus) = when (status) {
        io.github.fate_grand_automata.scripts.weekly.ProbeStatus.Success -> R.string.weekly_probe_status_success
        io.github.fate_grand_automata.scripts.weekly.ProbeStatus.MapFitFailed -> R.string.weekly_probe_status_map
        io.github.fate_grand_automata.scripts.weekly.ProbeStatus.NoPanel -> R.string.weekly_probe_status_no_panel
        io.github.fate_grand_automata.scripts.weekly.ProbeStatus.Mismatch -> R.string.weekly_probe_status_mismatch
        io.github.fate_grand_automata.scripts.weekly.ProbeStatus.ChapterNotFound -> R.string.weekly_probe_status_chapter
        io.github.fate_grand_automata.scripts.weekly.ProbeStatus.NotRun -> R.string.weekly_probe_status_not_run
    }

    private fun recordBattleExit(exception: AutoBattle.ExitException, source: BattleLogSource) {
        if (!shouldRecordBattleLog(source, exception.reason, exception.state.timesRan)) {
            captureSafely("recordBattleExitDiscard") { CaptureTracker.discardRun() }
            return
        }
        captureSafely("recordBattleExit") {
            val entry = CaptureTracker.finishRun(
                BattleLogEntry.snapshot(
                    exception = exception,
                    configName = preferences.selectedBattleConfig.name,
                    configId = preferences.selectedBattleConfig.id,
                    reasonText = exception.reason.displayText(context),
                    refillEnabled = preferences.selectedServerConfigPref.resources.isNotEmpty(),
                ),
            )
            scope.launch { battleLog.add(entry) }
        }
    }

    @Volatile
    private var runResources: List<AutoCloseable> = emptyList()

    /**
     * Set while [startScript] prepares a run. [scriptState] stays [ScriptState.Stopped] until the
     * script thread starts, and the play button is enabled again before that.
     */
    private val isStarting = AtomicBoolean(false)

    @get:VisibleForTesting
    internal val starting get() = isStarting.get()

    @Synchronized
    fun releaseRunResources() {
        val resources = runResources
        runResources = emptyList()

        for (resource in resources) {
            runCatching { resource.close() }
                .onFailure { e -> Timber.w(e, "Failed to release $resource") }
        }
    }

    /**
     * Frees the run's resources now, unless a run is being prepared or a script is running: those
     * are still using them and free them themselves when they end.
     */
    fun releaseRunResourcesUnlessRunning() {
        if (scriptState is ScriptState.Stopped && !isStarting.get()) {
            releaseRunResources()
        }
    }

    private suspend fun showBattleExit(context: Context, exception: AutoBattle.ExitException) =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                var dialog: DialogInterface? = null

                val composeView = FakedComposeView(context) {
                    BattleExit(
                        exception = exception,
                        prefs = preferences,
                        prefsCore = prefsCore,
                        onClose = { dialog?.dismiss() },
                        onCopy = {
                            clipboardManager.set(context, exception)
                        },
                    )
                }

                dialog = showOverlayDialog(context) {
                    setView(composeView.view)

                    setOnDismissListener {
                        composeView.close()
                        continuation.resume(Unit)
                    }
                }
            }
        }

    private fun onScriptExit(e: Exception) = scope.launch {
        withContext(Dispatchers.Main) { gameAreaPreview.endScript() }
        uiStateHolder.uiState = ScriptRunnerUIState.Idle
        performScriptExitCaptureAndCleanup(
            e = e,
            cleanup = {
                uiStateHolder.isPlayButtonEnabled = false
                imageLoader.clearSupportCache()
                releaseEngines()
            },
        )

        // Stop recording
        scriptState.let { state ->
            if (state is ScriptState.Started) {
                scriptState = ScriptState.Stopping(state)
            }

            val recording = when (state) {
                ScriptState.Stopped -> null
                is ScriptState.Started -> state.recording
                is ScriptState.Stopping -> state.start.recording
            }

            if (recording != null) {
                // A little bit of delay so the exit message can be recorded
                launch {
                    try {
                        delay(500.milliseconds)
                        withContext(Dispatchers.Main) {
                            recording.close()
                        }
                    } catch (e: Exception) {
                        val msg = context.getString(R.string.cannot_stop_recording)
                        Timber.e(e, msg)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(service, "$msg: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    }

                    uiStateHolder.isRecording = false
                }
            }
        }

        val scriptExitedString by lazy { context.getString(R.string.script_exited) }

        // #568
        val ownerTestMessage = ownerTestScripts.scripts.firstNotNullOfOrNull { it.exitMessage(context, e) }
        if (ownerTestMessage != null) {
            messages.notify(ownerTestMessage)
            messageBox.show(scriptExitedString, ownerTestMessage)
        } else {
            when (e) {
                is SupportImageMaker.ExitException -> {
                    when (e.reason) {
                        SupportImageMaker.ExitReason.NotFound -> {
                            val msg = context.getString(R.string.support_img_maker_not_found)

                            messages.notify(msg)
                            messageBox.show(scriptExitedString, msg)
                        }

                        SupportImageMaker.ExitReason.Success -> showSupportImageNamer(
                            context,
                            storageProvider,
                            preferences,
                        )
                    }
                }

                is AutoLottery.ExitException -> {
                    val msg = when (e.reason) {
                        AutoLottery.ExitReason.PresentBoxFull -> context.getString(R.string.present_box_full)
                        AutoLottery.ExitReason.RanOutOfCurrency -> context.getString(R.string.lottery_currency_depleted)
                    }

                    messages.notify(msg)
                    messageBox.show(scriptExitedString, msg)
                }

                is AutoGiftBox.ExitException -> {
                    val msg = when (val reason = e.reason) {
                        is AutoGiftBox.ExitReason.CannotSelectAnyMore -> context.getString(
                            R.string.picked_exp_stacks,
                            reason.pickedStacks,
                            reason.pickedGoldEmbers,
                        )

                        AutoGiftBox.ExitReason.NoEmbersFound -> context.getString(R.string.no_embers_found)
                    }

                    messages.notify(msg)
                    messageBox.show(scriptExitedString, msg)
                }

                is AutoFriendGacha.ExitException -> {
                    val msg = when (val reason = e.reason) {
                        AutoFriendGacha.ExitReason.InventoryFull -> context.getString(R.string.inventory_full)

                        AutoFriendGacha.ExitReason.InventoryFullNothingToSell -> context.getString(
                            R.string.fp_sell_nothing,
                        )

                        AutoFriendGacha.ExitReason.InventoryFullNotServant ->
                            context.getString(R.string.fp_sell_not_servant)

                        is AutoFriendGacha.ExitReason.BannerReturnStopped -> context.getString(
                            when (reason) {
                                AutoFriendGacha.ExitReason.WorkshopNotReached -> R.string.fp_sell_return_workshop
                                AutoFriendGacha.ExitReason.WorkshopMenuFailed -> R.string.fp_sell_return_menu
                                AutoFriendGacha.ExitReason.SummonMenuFailed -> R.string.fp_sell_return_summon
                                AutoFriendGacha.ExitReason.FpBannerNotAtPosition -> R.string.fp_sell_return_position
                            },
                        )

                        AutoFriendGacha.ExitReason.SellScreenUnknown -> context.getString(
                            R.string.fp_sell_screen_unknown,
                        )

                        is AutoFriendGacha.ExitReason.SellStopped -> {
                            val text = when (reason) {
                                is AutoFriendGacha.ExitReason.SellEntryFailed -> R.string.fp_sell_stop_entry
                                is AutoFriendGacha.ExitReason.ColumnSwitchFailed -> R.string.fp_sell_stop_columns
                                is AutoFriendGacha.ExitReason.SelectionScreenLost -> R.string.fp_sell_stop_grid
                                is AutoFriendGacha.ExitReason.SellFlowFailed -> R.string.fp_sell_stop_flow
                            }
                            val state = context.getString(
                                if (reason.dryRun) R.string.fp_sell_state_on else R.string.fp_sell_state_off,
                            )
                            context.getString(text) + "\n" + context.getString(
                                R.string.fp_sell_stop_state,
                                state,
                                reason.selected,
                                reason.unknownLock,
                            )
                        }

                        is AutoFriendGacha.ExitReason.SellDryRunDone ->
                            context.getString(R.string.fp_sell_dry_done) + "\n" +
                                io.github.fate_grand_automata.util.fpSellSummary(context, reason.summary)

                        is AutoFriendGacha.ExitReason.Limit -> context.getString(R.string.times_rolled, reason.count)
                    }

                    messages.notify(msg)
                    messageBox.show(scriptExitedString, msg)
                }

                is AutoBattle.ExitException -> {
                    recordBattleExit(e, BattleLogSource.BattleExit)
                    preferences.hidePlayButton = false

                    if (e.reason !is AutoBattle.ExitReason.Abort) {
                        messages.notify(scriptExitedString)
                    }

                    showBattleExit(service, e)
                }

                is AutoServantLevel.ExitException -> {
                    val msg = when (val reason = e.reason) {
                        AutoServantLevel.ExitReason.NoServantSelected ->
                            context.getString(R.string.servant_enhancement_none_selected)

                        is AutoServantLevel.ExitReason.Unexpected -> {
                            e.let {
                                "${context.getString(R.string.unexpected_error)}: ${reason.exception.message}"
                            }
                        }

                        AutoServantLevel.ExitReason.MaxLevelAchieved ->
                            context.getString(R.string.servant_enhancement_max_level)

                        AutoServantLevel.ExitReason.NoEmbersOrQPLeft ->
                            context.getString(R.string.servant_enhancement_no_embers_or_qp_left)

                        AutoServantLevel.ExitReason.Abort ->
                            context.getString(R.string.servant_enhancement_aborted)

                        AutoServantLevel.ExitReason.RedirectAscension ->
                            context.getString(R.string.servant_enhancement_redirect_ascension_success)

                        AutoServantLevel.ExitReason.RedirectGrail ->
                            context.getString(R.string.servant_enhancement_redirect_grail_success)

                        AutoServantLevel.ExitReason.UnableToPerformAscension ->
                            context.getString(R.string.servant_enhancement_perform_ascension_failed)
                    }
                    messageBox.show(scriptExitedString, msg)
                }

                is SkillLevelScript.ExitException -> {
                    val msg = when (val reason = e.reason) {
                        is SkillLevelScript.ExitReason.Done ->
                            context.getString(
                                if (reason.results.any {
                                        it.stop == SlotStop.Stuck || it.stop == SlotStop.ConnectionError
                                    }
                                ) {
                                    R.string.skill_level_stopped
                                } else {
                                    R.string.skill_level_done
                                },
                            ) + "\n" + skillLevelSummary(context, reason.results)

                        SkillLevelScript.ExitReason.NoServantSelected ->
                            context.getString(R.string.skill_level_select_servant)

                        SkillLevelScript.ExitReason.WrongScreen -> context.getString(R.string.skill_level_wrong_screen)

                        SkillLevelScript.ExitReason.UnsupportedServer ->
                            context.getString(R.string.skill_level_unsupported_server)

                        SkillLevelScript.ExitReason.NothingSelected ->
                            context.getString(R.string.skill_level_nothing_selected)

                        is SkillLevelScript.ExitReason.EngineUnavailable ->
                            context.getString(R.string.skill_level_engine_unavailable, reason.reason) + "\n" +
                                skillLevelSummary(context, reason.results)

                        is SkillLevelScript.ExitReason.Abort ->
                            context.getString(R.string.skill_level_aborted) + "\n" + skillLevelSummary(
                                context,
                                reason.results,
                            )

                        is SkillLevelScript.ExitReason.Unexpected ->
                            "${context.getString(R.string.unexpected_error)}: ${reason.exception.message}\n" +
                                skillLevelSummary(context, reason.results)
                    }

                    val stagedMessage = skillLevelStepMessage(context, e.step, msg)
                    messages.notify(stagedMessage)
                    messageBox.show(scriptExitedString, stagedMessage)
                }

                is AutoWeeklyRoute.ExitException -> {
                    (e.reason as? AutoWeeklyRoute.ExitReason.Finished)?.stop?.let {
                        recordBattleExit(it, BattleLogSource.WeeklyRouteFinished)
                    } ?: captureSafely("weeklyRouteDiscard") { CaptureTracker.discardRun() }
                    val msg = when (val reason = e.reason) {
                        AutoWeeklyRoute.ExitReason.NoRoute -> context.getString(R.string.weekly_route_stop_no_route)

                        AutoWeeklyRoute.ExitReason.NotOnMainScreen -> context.getString(
                            R.string.weekly_route_stop_not_main,
                        )

                        is AutoWeeklyRoute.ExitReason.EngineUnavailable -> buildString {
                            append(context.getString(R.string.weekly_route_stop_engine_unavailable, reason.reason))
                            appendWeeklyResults(context, reason.results)
                        }

                        is AutoWeeklyRoute.ExitReason.Probed -> probeSummary(context, reason)

                        is AutoWeeklyRoute.ExitReason.Finished -> buildString {
                            append(
                                context.getString(
                                    when {
                                        reason.userStopped -> R.string.weekly_route_summary_user

                                        reason.stop != null -> R.string.weekly_route_summary_battle

                                        reason.results.any {
                                            it.status in setOf(
                                                io.github.fate_grand_automata.scripts.weekly.StopStatus.Aborted,
                                                io.github.fate_grand_automata.scripts.weekly.StopStatus.NotRun,
                                            )
                                        } ->
                                            R.string.weekly_route_summary_stopped

                                        else -> R.string.weekly_route_summary_finished
                                    },
                                ),
                            )
                            appendWeeklyResults(context, reason.results)
                            if (reason.manual.isNotEmpty()) {
                                append(
                                    "\n" + context.getString(
                                        R.string.weekly_route_summary_manual,
                                        reason.manual.joinToString("\n"),
                                    ),
                                )
                            }
                        }
                    }
                    messages.notify(msg)
                    messageBox.show(scriptExitedString, msg)
                    (e.reason as? AutoWeeklyRoute.ExitReason.Finished)?.stop?.let {
                        showBattleExit(context, it)
                    }
                }

                is ScriptAbortException -> {
                    // user aborted. do nothing
                }

                is AutoCEEnhance.ExitException -> {
                    val msg = when (val reason = e.reason) {
                        AutoCEEnhance.ExitReason.MaxLevel -> context.getString(R.string.ce_enhance_max_level)

                        AutoCEEnhance.ExitReason.NoMatchingCE -> context.getString(R.string.ce_enhance_no_matching_ce)

                        AutoCEEnhance.ExitReason.NoMaterialsOrQP ->
                            context.getString(R.string.ce_enhance_no_materials_or_qp)

                        AutoCEEnhance.ExitReason.Abort -> context.getString(R.string.ce_enhance_aborted)

                        is AutoCEEnhance.ExitReason.Unexpected ->
                            context.getString(R.string.unexpected_error) + ": " + reason.exception.message
                    }

                    messages.notify(msg)
                    messageBox.show(scriptExitedString, msg)
                }

                is KnownException -> {
                    messages.notify(scriptExitedString)

                    messageBox.show(scriptExitedString, e.reason.msg(context))
                }

                else -> {
                    println(e.messageAndStackTrace)

                    val msg = context.getString(R.string.unexpected_error)
                    messages.notify(msg)

                    messageBox.show(msg, e.messageAndStackTrace, e)
                }
            }
        }

        scriptState = ScriptState.Stopped
        delay(250.milliseconds)
        uiStateHolder.isPlayButtonEnabled = true
    }

    private fun getEntryPoint(entryPoint: ScriptEntryPoint): EntryPoint = when (preferences.scriptMode) {
        ScriptModeEnum.Battle -> entryPoint.battle()
        ScriptModeEnum.FP -> entryPoint.fp()
        ScriptModeEnum.Lottery -> entryPoint.lottery()
        ScriptModeEnum.PresentBox -> entryPoint.giftBox()
        ScriptModeEnum.SupportImageMaker -> entryPoint.supportImageMaker()
        ScriptModeEnum.CEEnhance -> entryPoint.ceEnhance()
        ScriptModeEnum.ServantLevel -> entryPoint.servantLevel()
        ScriptModeEnum.SkillLevel -> entryPoint.skillLevel()
        ScriptModeEnum.AppendLevel -> entryPoint.appendLevel()
        ScriptModeEnum.WeeklyRoute -> entryPoint.weeklyRoute()
    }

    enum class PauseAction {
        Pause,
        Resume,
        Toggle,
    }

    fun pause(action: PauseAction): Boolean {
        scriptState.let { state ->
            if (state is ScriptState.Started) {
                if (state.paused && action != PauseAction.Pause) {
                    uiStateHolder.uiState = ScriptRunnerUIState.Running
                    state.entryPoint.exitManager.resume()

                    state.paused = false

                    return true
                } else if (!state.paused && action != PauseAction.Resume) {
                    state.entryPoint.exitManager.pause()
                    uiStateHolder.uiState = ScriptRunnerUIState.Paused(state.entryPoint.pausedStatus())

                    state.paused = true

                    return true
                }
            }
        }

        return false
    }

    /**
     * Sets [IPreferences.gameServer] from the Game Server setting.
     *
     * @return false if the setting is auto-detect and no FGO app has been detected,
     * in which case the server is left unchanged.
     */
    private suspend fun updateGameServer(): Boolean {
        val server = prefsCore.gameServerRaw.get()

        if (server == PrefsCore.GAME_SERVER_AUTO_DETECT) {
            val detected = detectFgoServer()
                ?: return false

            Timber.d("Using auto-detected Game Server: $detected")
            preferences.gameServer = detected

            return true
        }

        preferences.gameServer =
            try {
                GameServers.deserialize(server)?.also {
                    Timber.d("Using Game Server: $it")
                } ?: GameServers.default
            } catch (e: Exception) {
                Timber.e(e, "Game Server: Falling back to NA")

                GameServers.default
            }

        return true
    }

    /**
     * The server of the FGO app in the foreground. With Shizuku this asks for the foreground app
     * right now; the accessibility service remembers the last FGO app it saw.
     */
    private suspend fun detectFgoServer(): GameServer? {
        if (!prefsCore.useShizuku.get() && !prefsCore.useRootControl.get()) {
            return TapperService.instance?.detectedFgoServer
        }

        // Waits for the binding off the main thread, which also covers a restarted Shizuku server
        val foregroundPackage = withContext(Dispatchers.IO) {
            privilegedConnection.foregroundPackageOrNull()
        }

        return foregroundPackage?.let { GameServers.fromPackageName(it) }
    }

    fun startScript(context: Context, screenshotService: ScreenshotService, componentBuilder: ScriptComponentBuilder) =
        beginStart(context) { prepareAndRun(context, screenshotService, componentBuilder) }

    @VisibleForTesting
    internal fun startForTest(context: Context, prepare: suspend () -> Unit) = beginStart(context) {
        prepare()
        null
    }

    private fun beginStart(context: Context, prepare: suspend () -> StartFailure?) {
        if (synchronized(runLock) { serviceEnded } ||
            scriptState !is ScriptState.Stopped ||
            !isStarting.compareAndSet(false, true)
        ) {
            return
        }

        val hold = InstallGuard.beginScriptStart()
        if (hold == null) {
            isStarting.set(false)
            scope.launch {
                messageBox.show(
                    context.getString(R.string.update_script_start_refused_title),
                    context.getString(R.string.update_script_start_refused_message),
                )
            }
            return
        }

        val startEnded = AtomicBoolean(false)
        val endStart = {
            if (startEnded.compareAndSet(false, true)) {
                isStarting.set(false)
                hold.release()
            }
        }

        uiStateHolder.isPlayButtonEnabled = false

        scope.launch {
            val failure = try {
                prepare()
            } finally {
                /*
                 * On success, scriptState is already Started by now and the script frees the
                 * resources when it exits. Otherwise, this is the only place that frees them, also
                 * when the service's scope was canceled.
                 */
                if (scriptState is ScriptState.Stopped) {
                    releaseRunResources()
                }
                endStart()
            }

            // Shown after releasing the reservation, so Play works again while it's open
            failure?.let { messageBox.show(it.title, it.message) }
        }.invokeOnCompletion { endStart() }
    }

    private class StartFailure(val title: String, val message: String)

    /**
     * Prepares a run, lets the user pick the script and starts it.
     *
     * @return why the run couldn't start, or null if it started or the user canceled
     */
    private suspend fun prepareAndRun(
        context: Context,
        screenshotService: ScreenshotService,
        componentBuilder: ScriptComponentBuilder,
    ): StartFailure? {
        val serverReady = try {
            updateGameServer()
        } catch (e: KnownException) {
            uiStateHolder.isPlayButtonEnabled = true
            return StartFailure(context.getString(R.string.p_game_server), e.reason.msg(context))
        }
        if (!serverReady) {
            Timber.w("Game Server: auto-detect found no FGO app, not starting")

            uiStateHolder.isPlayButtonEnabled = true

            return StartFailure(
                context.getString(R.string.p_game_server),
                context.getString(
                    R.string.error_game_server_not_detected,
                    context.getString(R.string.nav_options),
                    context.getString(R.string.p_script_mode_battle),
                    context.getString(R.string.p_game_server),
                ),
            )
        }

        val scriptComponent = componentBuilder
            .screenshotService(screenshotService)
            .build()

        val hiltEntryPoint = EntryPoints.get(scriptComponent, ScriptEntryPoint::class.java)

        releaseEngines()
        runEngines.attach(hiltEntryPoint.supportScoreEngine())

        // A fresh ScriptComponent comes with fresh resources; drop the previous ones first
        releaseRunResources()
        runResources = listOf(
            hiltEntryPoint.screenshotManager(),
            AutoCloseable(screenshotService::releaseBetweenRuns),
        )

        val previewWasVisible = withContext(Dispatchers.Main) { gameAreaPreview.beginScript() }
        try {
            if (previewWasVisible) delay(100.milliseconds)
            /*
             * Screen detection needs a screenshot, which can fail when the projection never
             * delivered a frame. Don't let that take the whole app down.
             */
            val detectedMode = try {
                hiltEntryPoint.autoDetect().get()
            } catch (e: Exception) {
                Timber.e(e, "Screen detection failed")

                val msg = if (e is KnownException) {
                    e.reason.msg(context)
                } else {
                    "${context.getString(R.string.unexpected_error)}: ${e.message}"
                }

                uiStateHolder.isPlayButtonEnabled = true
                releaseEngines()

                return StartFailure(context.getString(R.string.unexpected_error), msg)
            }

            if ((detectedMode == ScriptModeEnum.SkillLevel || detectedMode == ScriptModeEnum.AppendLevel) &&
                !hiltEntryPoint.autoDetect().skillServantSelected()
            ) {
                uiStateHolder.isPlayButtonEnabled = true
                releaseEngines()

                return StartFailure(
                    context.getString(R.string.script_exited),
                    skillLevelStepMessage(
                        context,
                        SkillLevelStep.Select,
                        context.getString(R.string.skill_level_select_servant),
                    ),
                )
            }

            val resp = scriptPicker(context, detectedMode)

            uiStateHolder.isPlayButtonEnabled = true
            val effectiveResp = resp
            launcherResponseHandler.handle(effectiveResp)

            if (effectiveResp !is ScriptLauncherResponse.Cancel) {
                CaptureAutoStart.onScriptStart(
                    context,
                    prefsCore,
                    preferences.gameServer,
                    battle = effectiveResp is ScriptLauncherResponse.Battle ||
                        effectiveResp is ScriptLauncherResponse.WeeklyRoute,
                )
                delay(500.milliseconds)
                runEntryPoint(
                    screenshotService = screenshotService,
                    entryPointProvider = {
                        (effectiveResp as? ScriptLauncherResponse.OwnerTest)?.script?.entryPoint(scriptComponent)
                            ?: getEntryPoint(hiltEntryPoint)
                    },
                )
            } else {
                releaseEngines()
            }
        } finally {
            if (scriptState is ScriptState.Stopped) {
                withContext(NonCancellable + Dispatchers.Main) { gameAreaPreview.endScript() }
            }
        }

        return null
    }

    fun stopScript() {
        scriptState.let { state ->
            if (state is ScriptState.Started) {
                uiStateHolder.isPlayButtonEnabled = false
                scriptState = ScriptState.Stopping(state)
                state.entryPoint.stop()
            }
        }
    }

    private suspend fun runEntryPoint(
        screenshotService: ScreenshotService,
        entryPointProvider: () -> EntryPoint,
        launch: (EntryPoint) -> Unit = EntryPoint::run,
    ) {
        if (scriptState !is ScriptState.Stopped) {
            return
        }

        val recording = try {
            if (preferences.recordScreen) {
                withContext(Dispatchers.Main) {
                    screenshotService.startRecording()
                }
            } else {
                null
            }
        } catch (e: Exception) {
            val msg = context.getString(R.string.cannot_start_recording)
            Timber.e(e, msg)
            withContext(Dispatchers.Main) {
                Toast.makeText(service, "$msg: ${e.message}", Toast.LENGTH_SHORT).show()
            }

            null
        }

        val entryPoint = entryPointProvider()

        val scriptThread = synchronized(runLock) {
            if (serviceEnded) {
                null
            } else {
                InstallGuard.holdScript().also {
                    stateHold = InstallGuard.holdScript()
                    scriptState = ScriptState.Started(entryPoint, recording)
                }
            }
        }

        if (scriptThread == null) {
            Timber.w("The service ended before the script started, not starting it")
            closeRecording(recording)
            return
        }

        entryPoint.scriptExitListener = {
            try {
                releaseRunResources()
            } finally {
                scriptThread.release()
            }
            onScriptExit(it)
        }

        uiStateHolder.uiState = ScriptRunnerUIState.Running

        if (recording != null) {
            uiStateHolder.isRecording = true
        }

        try {
            launch(entryPoint)
        } catch (e: Throwable) {
            entryPoint.scriptExitListener = { }
            scriptThread.release()
            scriptState = ScriptState.Stopped
            uiStateHolder.uiState = ScriptRunnerUIState.Idle
            uiStateHolder.isRecording = false
            closeRecording(recording)
            throw e
        }
    }

    private suspend fun closeRecording(recording: AutoCloseable?) {
        if (recording == null) return
        withContext(NonCancellable + Dispatchers.Main) {
            runCatching { recording.close() }
                .onFailure { e -> Timber.w(e, "Failed to stop the recording") }
        }
    }

    @VisibleForTesting
    internal suspend fun runForTest(
        screenshotService: ScreenshotService,
        entryPoint: () -> EntryPoint,
        launch: (EntryPoint) -> Unit = EntryPoint::run,
    ) = runEntryPoint(screenshotService, entryPoint, launch)

    private suspend fun scriptPicker(context: Context, detectedMode: ScriptModeEnum) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine<ScriptLauncherResponse> { continuation ->

            var dialog: DialogInterface? = null
            var launcherBaseWidth: Int? = null

            val composeView = FakedComposeView(context) {
                ScriptLauncher(
                    scriptMode = detectedMode,
                    onResponse = {
                        continuation.resume(it)
                        dialog?.dismiss()
                    },
                    prefs = preferences,
                    prefsCore = prefsCore,
                    prepareWeekly = weeklyRoute::prepare,
                    prepareProbe = weeklyRoute::prepareProbe,
                    ownerTests = ownerTestScripts.scripts,
                    onSidePanelExpanded = { widen ->
                        val window = (dialog as? androidx.appcompat.app.AlertDialog)?.window
                        val decor = window?.decorView
                        val base = launcherBaseWidth ?: decor?.width?.takeIf { it > 0 }
                        if (base != null) {
                            launcherBaseWidth = base
                            val available = service.resources.displayMetrics.widthPixels
                            window?.setLayout(
                                if (widen > 1f) minOf(available - 24, (base * widen).toInt()) else base,
                                android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                            )
                        } else if (decor != null && widen > 1f) {
                            // #708
                            decor.addOnLayoutChangeListener(object : android.view.View.OnLayoutChangeListener {
                                override fun onLayoutChange(
                                    v: android.view.View,
                                    l: Int,
                                    t: Int,
                                    r: Int,
                                    b: Int,
                                    ol: Int,
                                    ot: Int,
                                    or: Int,
                                    ob: Int,
                                ) {
                                    if (v.width <= 0) return
                                    v.removeOnLayoutChangeListener(this)
                                    launcherBaseWidth = v.width
                                    val available = service.resources.displayMetrics.widthPixels
                                    window.setLayout(
                                        minOf(available - 24, (v.width * widen).toInt()),
                                        android.view.WindowManager.LayoutParams.WRAP_CONTENT,
                                    )
                                }
                            })
                        }
                    },
                )
            }

            dialog = showOverlayDialog(context) {
                setView(composeView.view)

                setOnDismissListener {
                    uiStateHolder.isPlayButtonEnabled = true
                    composeView.close()
                    try {
                        continuation.resume(ScriptLauncherResponse.Cancel)
                    } catch (e: IllegalStateException) {
                        // Ignore exception on resuming twice
                    }
                }
            }
        }
    }

    fun showStatus(status: Exception) {
        if (status is AutoBattle.ExitException) {
            scope.launch { showBattleExit(service, status) }
        }
    }
}

internal fun performScriptExitCaptureAndCleanup(
    e: Exception,
    onScriptEnd: () -> Unit = { CaptureAutoStart.onScriptEnd() },
    discardRun: () -> Unit = { CaptureTracker.discardRun() },
    cleanup: () -> Unit,
) {
    captureSafely("onScriptEnd") { onScriptEnd() }
    if (e !is AutoBattle.ExitException &&
        (e !is AutoWeeklyRoute.ExitException || e.reason !is AutoWeeklyRoute.ExitReason.Finished)
    ) {
        captureSafely("onScriptExitDiscard") { discardRun() }
    }
    cleanup()
}
