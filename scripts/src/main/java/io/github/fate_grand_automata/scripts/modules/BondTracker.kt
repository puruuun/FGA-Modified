package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.ScriptLog
import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.models.BondFrame
import io.github.fate_grand_automata.scripts.models.BondSummary
import io.github.fate_grand_automata.scripts.models.BondValue
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.prefs.IAddedFeatureTuning
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject
import kotlin.time.Duration.Companion.milliseconds

@ScriptScope
class BondTracker @Inject constructor(
    api: IFgoAutomataApi,
    private val reader: BondReader,
    private val state: BattleState,
    private val config: IBattleConfig,
    private val addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default,
    private val capture: CaptureBattleTracker? = null,
) : IFgoAutomataApi by api {
    private val ledger = BondLedger()
    private var battleRun: Int? = null
    private val capturing get() = capture?.enabled == true
    val enabled get() = prefs.bondTrackingFeatureEnabled &&
        (config.stopOnBondMax || (config.trackBond && !capturing)) &&
        (prefs.gameServer is GameServer.Kr || prefs.gameServer is GameServer.Jp)

    fun isScreen() = enabled && reader.isScreen()
    fun isPopup() = reader.isPopup()
    fun summary(): BondSummary? = if (enabled && config.trackBond && !capturing) ledger.summary() else null

    fun beginBattle() {
        if (enabled) battleRun = state.runs
    }

    fun finishResult() {
        capture?.checkBond()
        if (enabled && battleRun == state.runs) ledger.ensure(state.runs)
    }

    fun process(onLevelUp: () -> Unit = {}): BondFrame {
        if (!enabled) return BondFrame.Other
        addedTuning.bond.delay(1200.milliseconds).wait(applyMultiplier = false)
        val readGains = config.trackBond && !capturing
        fun read(number: Int, only: Set<Int>? = null, settled: Map<Int, BondValue> = emptyMap()): BondFrame =
            reader.read(readGains, only, settled).also { frame ->
                val level = if (frame is BondFrame.LevelUp) {
                    " level=${frame.reachedLevel ?: "unknown"} atLeastTen=${frame.atLeastTen ?: "unknown"}" +
                        (reader.lastLevelUnknownReason?.let { " unknown: $it" } ?: "")
                } else {
                    ""
                }
                messages.log(ScriptLog.Bond("run=${state.runs} read=$number ${frame::class.simpleName}$level"))
                reader.lastColumns.forEach { column ->
                    messages.log(ScriptLog.Bond("run=${state.runs} read=$number ${column.compact()}"))
                }
            }
        val stable = MutableList<BondValue>(5) { BondValue.Unknown }
        val done = BooleanArray(5)
        val empty = BooleanArray(5)
        val agreedReads = MutableList<List<Int>?>(5) { null }
        val agreedRules = MutableList<String?>(5) { null }
        val lastValue = MutableList<BondValue?>(5) { null }
        val lastReason = MutableList<String?>(5) { null }
        val maxSince = MutableList<Int?>(5) { null }
        val blanks = IntArray(5)
        fun needsTwoFrames(index: Int) = !readGains ||
            (config.stopOnBondMax && index + 1 !in config.bondMaxIgnoredCharacters)
        fun settle(index: Int, value: BondValue, reads: List<Int>, rule: String?) {
            stable[index] = value
            agreedReads[index] = reads
            agreedRules[index] = rule
            done[index] = readGains
        }
        fun apply(number: Int, frame: BondFrame.Normal, columns: List<BondReader.ColumnReading>) {
            for (index in 0..4) {
                if (done[index]) continue
                val value = frame.values[index]
                val column = columns.firstOrNull { it.column == index }
                lastValue[index] = value
                lastReason[index] = column?.reason
                stable[index] = BondValue.Unknown
                agreedReads[index] = null
                agreedRules[index] = null
                if (value != BondValue.Max) maxSince[index] = null
                blanks[index] = if (column?.reason == BondReader.BLANK_REASON) blanks[index] + 1 else 0
                when {
                    value is BondValue.Gain -> settle(index, value, listOf(number), column?.reason)

                    value == BondValue.Max -> {
                        val first = maxSince[index]
                        if (!needsTwoFrames(index)) {
                            settle(index, value, listOf(number), null)
                        } else if (first != null) {
                            settle(index, value, listOf(first, number), null)
                        } else {
                            maxSince[index] = number
                        }
                        if (first != null) maxSince[index] = number
                    }

                    blanks[index] >= 2 -> {
                        empty[index] = true
                        done[index] = true
                    }
                }
            }
        }
        fun logStable() {
            stable.forEachIndexed { index, value ->
                val reason = when {
                    empty[index] -> "empty"
                    value != BondValue.Unknown -> "agreed(reads=${checkNotNull(agreedReads[index]).joinToString(",")})"
                    !readGains -> "gain reading disabled"
                    lastReason[index] == BondReader.BLANK_REASON -> "blank in one read only"
                    lastValue[index] == BondValue.Unknown -> "unknown: ${lastReason[index] ?: "not read"}"
                    else -> "no agreement between reads"
                }
                val rule = agreedRules[index]?.takeIf { it == BondReader.ENGINE_REASON }
                messages.log(
                    ScriptLog.Bond(
                        "run=${state.runs} final c${index + 1}=$value reason=$reason rule=${rule ?: "none"}",
                    ),
                )
            }
        }
        var frame = read(0)
        if (frame is BondFrame.Normal) {
            apply(0, frame, reader.lastColumns)
            var number = 1
            while (number <= 3) {
                val pending = (0..4).filter { !done[it] }
                if (pending.isEmpty()) break
                if (pending.all { EngineUnknownReason.isUnavailable(lastReason[it]) }) break // #811
                addedTuning.bond.delay(350.milliseconds).wait()
                val gains = (0..4).filter { done[it] && stable[it] is BondValue.Gain }.associateWith { stable[it] }
                frame = read(number, pending.takeIf { it.size < 5 }?.toSet(), gains)
                val current = frame as? BondFrame.Normal
                if (current == null) {
                    logStable()
                    ledger.normal(state.runs, stable)
                    if (frame is BondFrame.LevelUp) onLevelUp()
                    return record(frame)
                }
                apply(number, current, reader.lastColumns)
                number++
            }
            logStable()
            ledger.normal(state.runs, stable)
            checkStop()
            return BondFrame.Normal(stable.toList())
        }
        if (frame is BondFrame.LevelUp) {
            onLevelUp()
            addedTuning.bond.delay(350.milliseconds).wait()
            val confirmed = read(1)
            if (confirmed !is BondFrame.LevelUp ||
                frame.atLeastTen == null ||
                frame.atLeastTen != confirmed.atLeastTen
            ) {
                ledger.levelUp(state.runs, null, null)
                return confirmed
            }
            frame = BondFrame.LevelUp(
                frame.reachedLevel.takeIf { it == confirmed.reachedLevel },
                frame.resultIndex.takeIf { it == confirmed.resultIndex },
                frame.atLeastTen,
            )
        }
        return record(frame)
    }

    private fun record(frame: BondFrame): BondFrame {
        if (frame is BondFrame.LevelUp) {
            ledger.levelUp(state.runs, frame.reachedLevel, frame.resultIndex, frame.atLeastTen)
        }
        checkStop()
        return frame
    }

    private fun checkStop() {
        if (!config.stopOnBondMax) return
        val watchedMax = ledger.maxPositions(state.runs) - config.bondMaxIgnoredCharacters
        if (ledger.hasMaxLevelUp(state.runs) || watchedMax.isNotEmpty()) {
            state.nextRun()
            throw AutoBattle.BattleExitException(AutoBattle.ExitReason.BondMax(watchedMax.sorted()))
        }
    }
}
