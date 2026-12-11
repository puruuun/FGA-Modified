package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.lib_automata.Region

/**
 * Reads the count ("x N") of a gold ember stack in the gift box with the Rust engine ([GiftCountEngine]) alone
 * (issue #811 step 3b; owner, 2026-12-02). A crop the engine refuses, an engine that cannot read, and every server
 * but KR and official JP (the two the engine was measured on) give no count, with [Reading.unknownReason] saying why;
 * the caller skips such a card. An unavailable engine is not asked, and no crop is cut for it unless diagnostics
 * record the read.
 *
 * The crop is cut from the screenshot the script already holds ([io.github.lib_automata.Region.getPattern] takes no
 * new one), so the read adds no screenshot, tap or wait.
 */
class GiftCountReader(
    api: IFgoAutomataApi,
    private val engine: GiftCountEngine = NoGiftCountEngine,
    private val recorder: GiftCountEngineRecorder = GiftCountEngineRecorder.off(api),
) : IFgoAutomataApi by api {
    /** [text] is the engine's text; [unknownReason] is set exactly when [count] is null. */
    data class Reading(val text: String, val count: Int?, val unknownReason: String? = null)

    fun read(region: Region): Reading {
        val started = System.nanoTime()
        val why = if (measuredServer()) engine.unavailableReason else NOT_MEASURED
        if (why != null) {
            val reason = EngineUnknownReason.unavailable(why)
            if (recorder.enabled) {
                region.getPattern(ENGINE_TAG).use { crop ->
                    recorder.record(region, crop, null, why, null, reason, started)
                }
            }
            return Reading("", null, reason)
        }
        return region.getPattern(ENGINE_TAG).use { crop ->
            val read = engine.readGiftCount(crop)
            val count = read.field.countOrNull
            val reason = if (count != null) {
                null
            } else {
                val field = read.field as EngineGiftField.Unknown
                EngineUnknownReason.refused(field.reason, read.text, read.detail)
            }
            if (recorder.enabled) recorder.record(region, crop, read, null, count, reason, started)
            Reading(read.text, count, reason)
        }
    }

    private fun measuredServer() = prefs.gameServer.let { it == GameServer.Kr || it == GameServer.Jp.Original }

    companion object {
        const val ENGINE_TAG = "gift_count_engine"
        const val NOT_MEASURED = "the gift box count engine is measured on KR and official JP only"
    }
}
