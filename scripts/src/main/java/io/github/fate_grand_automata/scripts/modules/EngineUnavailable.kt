package io.github.fate_grand_automata.scripts.modules

import io.github.lib_automata.ExitManager
import io.github.lib_automata.ScriptAbortException

import io.github.fate_grand_automata.scripts.supportSelection.EngineField
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpField
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpLevel
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpUnknownReason
import io.github.fate_grand_automata.scripts.supportSelection.EngineScore
import io.github.fate_grand_automata.scripts.supportSelection.EngineUnknownReason

/**
 * The OCR engine cannot be used and the feature that is running spends something (QP, AP) on what it reads. The run
 * must end before its next tap instead of reading with a lesser reader or skipping the read (issue #811). It is
 * deliberately not caught by the flows' own error handling, which treats a failure as a stop of one slot or one quest.
 */
class EngineUnavailableException(val reason: String) : RuntimeException("OCR engine unavailable: $reason")

/**
 * A stop pressed while the engine loads leaves it unavailable for the run with its own "stopped" reason, so the next
 * engine check sees an unavailable engine. That is the user's stop, not the engine's failure: it ends the run as a
 * stop ([ScriptAbortException]), silently as before the engine checks. [ExitManager.isExitRequested] tells the two apart
 * without reading the reason's text, and does not wait while the run is paused. Call it where an unavailable engine is
 * about to end a run.
 */
fun ExitManager.throwIfStopped() {
    if (isExitRequested) throw ScriptAbortException()
}

/**
 * What a required read of a spending feature (skill level, weekly route) answered when it gave the reader no value
 * because the engine could not read: [EngineSkillUnknownReason.Unavailable] or [EngineSkillUnknownReason.EngineError],
 * whether or not the engine object survived the error (a crop that is not grayscale or a throw of the library leaves it
 * loaded). A plain refusal of the reader (blank, low confidence, format, range, size) is not one.
 */
internal fun EngineSkillLevel.failure(engineReason: String?): String? {
    val field = field
    if (field !is EngineSkillField.Unknown) return null
    if (field.reason != EngineSkillUnknownReason.Unavailable && field.reason != EngineSkillUnknownReason.EngineError) return null
    return detail ?: engineReason ?: "the skill level engine could not read"
}

/** As [EngineSkillLevel.failure], for a weekly crop of [kind]; a Korean kind's `Unavailable` with the engine itself up is the recogniser's own failure and stays per read. */
internal fun EngineWeekly.failure(kind: WeeklyCrop, engineReason: String?): String? {
    val field = field
    if (field !is EngineWeeklyField.Unknown) return null
    val failed = when (field.reason) {
        EngineWeeklyUnknownReason.EngineError -> true
        EngineWeeklyUnknownReason.Unavailable -> engineReason != null || !kind.isKorean
        else -> false
    }
    return if (failed) detail ?: engineReason ?: "the weekly route engine could not read" else null
}

/**
 * The weekly route's engine, made to end the run when it cannot read. The route spends AP, so a read of its panel or
 * vault with an engine that is gone, or one that answers [EngineWeeklyUnknownReason.Unavailable] or
 * [EngineWeeklyUnknownReason.EngineError], must not fall back to a lesser reader: [unavailableReason] with a kind and
 * [readWeekly] throw [EngineUnavailableException] then. The property [unavailableReason] stays the plain answer, which
 * the route asks once before it taps. The Korean recogniser's own failure is not the engine's and stays per read:
 * a Korean kind that answers `Unavailable` while the engine itself is up falls to the existing reader.
 */
class RunEndingWeeklyEngine(val engine: WeeklyEngine) : WeeklyEngine by engine {
    override fun unavailableReason(kind: WeeklyCrop): String? {
        engine.unavailableReason?.let { throw EngineUnavailableException(it) }
        return engine.unavailableReason(kind)
    }

    override fun readWeekly(crop: io.github.lib_automata.Pattern, kind: WeeklyCrop): EngineWeekly {
        val read = engine.readWeekly(crop, kind)
        read.failure(kind, engine.unavailableReason)?.let { throw EngineUnavailableException(it) }
        return read
    }
}

/**
 * As [EngineSkillLevel.failure], for a support score: either field [EngineUnknownReason.Unavailable] or
 * [EngineUnknownReason.EngineError]. The support selection reads scores with the engine only, so such an answer ends
 * the run before a support is chosen (issue #811 step 3a).
 */
internal fun EngineScore.failure(): String? {
    val failed = listOf(classScore, grandScore).any {
        it == EngineField.Unknown(EngineUnknownReason.Unavailable) || it == EngineField.Unknown(EngineUnknownReason.EngineError)
    }
    return if (failed) detail ?: "the support score engine could not read" else null
}

/** As [EngineSkillLevel.failure], for a support NP level. */
internal fun EngineNpLevel.failure(): String? {
    val field = field
    if (field !is EngineNpField.Unknown) return null
    if (field.reason != EngineNpUnknownReason.Unavailable && field.reason != EngineNpUnknownReason.EngineError) return null
    return detail ?: "the NP level engine could not read"
}
