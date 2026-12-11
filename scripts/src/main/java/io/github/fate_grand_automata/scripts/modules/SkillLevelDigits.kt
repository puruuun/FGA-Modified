package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.locations.SkillLevelLocations
import io.github.lib_automata.Region
import javax.inject.Inject

/**
 * D-11: reads `Lv.current > Lv.next` from the confirm dialog with the Rust engine ([SkillLevelEngine]) alone (issue
 * #811 step 3c). A level from it is that side's value, a 0 for the current side included, so the unlock guard sees it.
 * A side the engine refuses (blank, low confidence, format, range, crop size) is unread, with the engine's reason in
 * [SkillLevelReading]; the flow then decides from the other reads exactly as for any unread side, and never confirms
 * on a level no read determined. An engine that is gone, or that answers an error, ends the run with
 * [EngineUnavailableException]: the level read decides a QP spend, so it is never read by a lesser reader.
 */
class SkillLevelDigits @Inject constructor(
    api: IFgoAutomataApi,
    private val loc: SkillLevelLocations,
    private val engine: SkillLevelEngine = NoSkillLevelEngine,
    private val recorder: SkillLevelEngineRecorder = SkillLevelEngineRecorder.off(api),
) : IFgoAutomataApi by api {
    companion object {
        const val ENGINE_TAG = "skill_level_engine"
    }

    private class Side(val level: Int?, val unread: String?)

    private fun readDigit(region: Region, kind: SkillLevelCrop): Side {
        val started = System.nanoTime()
        val why = engine.unavailableReason
        if (why != null) {
            // The crop is cut only for the record, which is written first and never decides the stop.
            if (recorder.enabled) {
                region.getPattern(ENGINE_TAG).use { crop ->
                    recorder.record(kind, region, crop, null, why, null, EngineUnknownReason.unavailable(why), started)
                }
            }
            throw EngineUnavailableException(why)
        }
        return region.getPattern(ENGINE_TAG).use { crop ->
            val read = engine.readSkillLevel(crop, kind)
            val level = read.field.levelOrNull
            val failure = read.failure(null)
            val unread = when {
                level != null -> null

                failure != null -> failure

                else -> EngineUnknownReason.refused(
                    (read.field as EngineSkillField.Unknown).reason,
                    read.text,
                    read.detail,
                )
            }
            if (recorder.enabled) recorder.record(kind, region, crop, read, null, level, unread, started)
            if (failure != null) throw EngineUnavailableException(failure)
            Side(level, unread)
        }
    }

    /** Raw sides before inference. Next 1 is retained so an inferred current 0 reaches the unlock guard. */
    fun read(mode: SkillLevelMode): SkillLevelReading = useSameSnapIn {
        val current = readDigit(loc.currentLevel(mode), SkillLevelCrop.current(mode))
        val next = readDigit(loc.nextLevel(mode), SkillLevelCrop.next(mode))
        SkillLevelReading(current.level, next.level, currentUnread = current.unread, nextUnread = next.unread)
    }
}
