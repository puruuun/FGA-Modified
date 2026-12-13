package io.github.fate_grand_automata.scripts.entrypoints

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.ScriptLog
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.SkillLevelLocations
import io.github.fate_grand_automata.scripts.modules.ConnectionRetry
import io.github.fate_grand_automata.scripts.modules.EngineUnavailableException
import io.github.fate_grand_automata.scripts.modules.NoSkillLevelEngine
import io.github.fate_grand_automata.scripts.modules.SkillLevelCheckFlow
import io.github.fate_grand_automata.scripts.modules.SkillLevelDevice
import io.github.fate_grand_automata.scripts.modules.SkillLevelDigits
import io.github.fate_grand_automata.scripts.modules.SkillLevelEngine
import io.github.fate_grand_automata.scripts.modules.SkillLevelFlow
import io.github.fate_grand_automata.scripts.modules.SkillLevelMode
import io.github.fate_grand_automata.scripts.modules.SkillLevelPanelReader
import io.github.fate_grand_automata.scripts.modules.SkillLevelRun
import io.github.fate_grand_automata.scripts.modules.SkillLevelScreens
import io.github.fate_grand_automata.scripts.modules.SkillLevelStep
import io.github.fate_grand_automata.scripts.modules.SlotResult
import io.github.fate_grand_automata.scripts.modules.throwIfStopped
import io.github.fate_grand_automata.scripts.prefs.IAddedFeatureTuning
import io.github.lib_automata.EntryPoint
import io.github.lib_automata.ExitManager
import io.github.lib_automata.ScriptAbortException
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject

/**
 * Raises the skill (3 slots) or append skill (5 slots) levels of the selected servant up to the targets in the
 * settings dialog. One shared flow, two entry points. Never unlocks a slot, never goes above a target.
 */
abstract class SkillLevelScript(
    exitManager: ExitManager,
    private val api: IFgoAutomataApi,
    private val loc: SkillLevelLocations,
    private val screens: SkillLevelScreens,
    private val digits: SkillLevelDigits,
    private val panelReader: SkillLevelPanelReader,
    val mode: SkillLevelMode,
    private val engine: SkillLevelEngine = NoSkillLevelEngine,
    private val addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default,
    private val connectionRetry: ConnectionRetry = ConnectionRetry(api),
) : EntryPoint(exitManager),
    IFgoAutomataApi by api {

    sealed class ExitReason(
        /** Readable name for logs. Never derive it from the class: release builds obfuscate class names. */
        val logName: String,
    ) {
        /** The flow ran through every slot; the per-slot results say how each one ended. */
        class Done(val results: List<SlotResult>) : ExitReason("Done")
        data object NoServantSelected : ExitReason("NoServantSelected")

        /** The skill / append enhancement screen is not showing. */
        data object WrongScreen : ExitReason("WrongScreen")
        data object UnsupportedServer : ExitReason("UnsupportedServer")

        /** Every slot is set to 0 (off). */
        data object NothingSelected : ExitReason("NothingSelected")

        /** The OCR engine cannot be used, so nothing that spends QP ran or goes on; [reason] is the engine's own text. */
        class EngineUnavailable(val reason: String, val results: List<SlotResult> = emptyList()) :
            ExitReason(
                "EngineUnavailable",
            )
        class Abort(val results: List<SlotResult>) : ExitReason("Abort")
        class Unexpected(val exception: Exception, val results: List<SlotResult>) : ExitReason("Unexpected")
    }

    class ExitException(
        val reason: ExitReason,
        val mode: SkillLevelMode,
        val step: SkillLevelStep = SkillLevelStep.Select,
    ) : Exception()

    private var flow: SkillLevelRun? = null

    private fun log(message: String) = messages.log(ScriptLog.SkillLevel(message))

    override fun script(): Nothing {
        try {
            throw ExitException(start(), mode, flow?.activeStep ?: SkillLevelStep.Select)
        } catch (e: ExitException) {
            log("stop slot=${flow?.activeSlot?.plus(1) ?: 0} step=${e.step.token} reason=${e.reason.logName}")
            throw e
        } catch (e: EngineUnavailableException) {
            // A stop pressed while the engine loaded is the user's stop, not the engine's failure.
            if (exitManager.isExitRequested) throw aborted()
            log(
                "stop slot=${flow?.activeSlot?.plus(
                    1,
                ) ?: 0} step=${flow?.activeStep?.token ?: "select"} reason=EngineUnavailable detail=${e.reason}",
            )
            throw ExitException(
                ExitReason.EngineUnavailable(e.reason, flow?.results.orEmpty()),
                mode,
                flow?.activeStep ?: SkillLevelStep.Select,
            )
        } catch (e: ScriptAbortException) {
            throw aborted()
        } catch (e: Exception) {
            log(
                "stop slot=${flow?.activeSlot?.plus(
                    1,
                ) ?: 0} step=${flow?.activeStep?.token ?: "select"} reason=Unexpected error=${e.message}",
            )
            throw ExitException(
                ExitReason.Unexpected(e, flow?.results.orEmpty()),
                mode,
                flow?.activeStep ?: SkillLevelStep.Select,
            )
        }
    }

    private fun aborted(): ExitException {
        log("stop slot=${flow?.activeSlot?.plus(1) ?: 0} step=${flow?.activeStep?.token ?: "select"} reason=Abort")
        return ExitException(ExitReason.Abort(flow?.results.orEmpty()), mode, flow?.activeStep ?: SkillLevelStep.Select)
    }

    /** Best scores of the screen checks, so a "wrong screen" report can be diagnosed from the log alone. */
    private fun logScores(reason: ExitReason): ExitReason {
        runCatching { log(screens.bestScores().describe(screens.detectMode())) }
        return reason
    }

    private fun start(): ExitReason {
        val server = prefs.gameServer
        log("start mode=$mode server=${server.simple}")
        if (server !is GameServer.Jp && server !is GameServer.Kr) return ExitReason.UnsupportedServer
        val targets = prefs.skillLevel.targets(mode)
        val checkOnly = prefs.skillLevel.checkOnly
        if (!checkOnly && targets.none { it > 0 }) return ExitReason.NothingSelected
        val (onScreen, selected) = useSameSnapIn { screens.onLabel(mode) to screens.servantSelected() }
        if (!onScreen) return logScores(ExitReason.WrongScreen)
        if (!selected) return logScores(ExitReason.NoServantSelected)
        // Every tap from here on can lead to a confirm that spends QP on a level this engine reads.
        engine.unavailableReason?.let { reason ->
            exitManager.throwIfStopped()
            log("engine unavailable detail=$reason")
            return ExitReason.EngineUnavailable(reason)
        }
        val device = SkillLevelDevice(api, mode, loc, screens, digits, panelReader, addedTuning, connectionRetry)
        if (checkOnly) {
            log("check-only=true targets=ignored")
            val run = SkillLevelCheckFlow(device, ::log).also { flow = it }
            return ExitReason.Done(run.runAll(mode))
        }
        val run = SkillLevelFlow(device, ::log).also { flow = it }
        return ExitReason.Done(run.runAll(targets))
    }
}

@ScriptScope
class AutoSkillLevel @Inject constructor(
    exitManager: ExitManager,
    api: IFgoAutomataApi,
    loc: SkillLevelLocations,
    screens: SkillLevelScreens,
    digits: SkillLevelDigits,
    panelReader: SkillLevelPanelReader,
    engine: SkillLevelEngine = NoSkillLevelEngine,
    addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default,
    connectionRetry: ConnectionRetry = ConnectionRetry(api),
) : SkillLevelScript(
    exitManager,
    api,
    loc,
    screens,
    digits,
    panelReader,
    SkillLevelMode.Skill,
    engine,
    addedTuning,
    connectionRetry,
)

@ScriptScope
class AutoAppendLevel @Inject constructor(
    exitManager: ExitManager,
    api: IFgoAutomataApi,
    loc: SkillLevelLocations,
    screens: SkillLevelScreens,
    digits: SkillLevelDigits,
    panelReader: SkillLevelPanelReader,
    engine: SkillLevelEngine = NoSkillLevelEngine,
    addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default,
    connectionRetry: ConnectionRetry = ConnectionRetry(api),
) : SkillLevelScript(
    exitManager,
    api,
    loc,
    screens,
    digits,
    panelReader,
    SkillLevelMode.Append,
    engine,
    addedTuning,
    connectionRetry,
)
