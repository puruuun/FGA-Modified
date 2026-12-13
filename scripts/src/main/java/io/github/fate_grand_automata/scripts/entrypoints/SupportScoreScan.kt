package io.github.fate_grand_automata.scripts.entrypoints

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.modules.SupportScreen
import io.github.fate_grand_automata.scripts.supportSelection.ApiScoreScanFrames
import io.github.fate_grand_automata.scripts.supportSelection.ScoreScanDevice
import io.github.fate_grand_automata.scripts.supportSelection.ScoreScanNativeFrames
import io.github.fate_grand_automata.scripts.supportSelection.ScoreScanResult
import io.github.fate_grand_automata.scripts.supportSelection.ScoreScanStorage
import io.github.fate_grand_automata.scripts.supportSelection.SupportBoundsFinder
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelReader
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreScanner
import io.github.lib_automata.EntryPoint
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Transformer
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject

/**
 * Issue #568: the owner's support score scan, started only from the launcher of the beta and rust
 * build types (no [io.github.fate_grand_automata.scripts.enums.ScriptModeEnum] value). [ScoreScanStorage],
 * [ScoreScanDevice] and [ScoreScanNativeFrames] are bound only in those build types, so no other build
 * can construct it. The scan records the engine's answers only (issue #811 step 4): the score
 * field through [engine] and each row's NP level beside it through [npReader] ([SupportNpLevelReader.scan]).
 */
@ScriptScope
class SupportScoreScan @Inject constructor(
    exitManager: ExitManager,
    private val api: IFgoAutomataApi,
    private val screen: SupportScreen,
    private val boundsFinder: SupportBoundsFinder,
    private val engine: SupportScoreEngine,
    private val npReader: SupportNpLevelReader,
    private val storage: ScoreScanStorage,
    private val device: ScoreScanDevice,
    private val nativeFrames: ScoreScanNativeFrames,
    private val transformer: Transformer,
) : EntryPoint(exitManager),
    IFgoAutomataApi by api {
    class ExitException(val result: ScoreScanResult) : Exception("support score scan: ${result.reason.wireName}")

    override fun script(): Nothing {
        val result = SupportScoreScanner(
            screen = screen,
            frames = ApiScoreScanFrames(api, boundsFinder, transformer),
            engine = engine,
            storage = storage,
            device = device,
            exitManager = exitManager,
            server = prefs.gameServer,
            nativeFrames = nativeFrames,
            npReader = npReader,
        ).run()
        throw ExitException(result)
    }
}
