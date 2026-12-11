package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.enums.CardTypeEnum
import io.github.fate_grand_automata.scripts.models.CommandCard
import io.github.lib_automata.Pattern

/**
 * Reads the NP card type in a Servant's details dialog (INFO tab) and the remaining-turns digit of the banner
 * that covers it after a type-changing skill, and matches face cards with NP card portraits. Shared by
 * [ServantTracker] and the `npType` device QA suite.
 *
 * The banner digit is read by the Rust engine ([NpTurnsEngine]) alone (issue #811 step 3b; owner, 2026-12-02): a
 * crop the engine refuses, or an engine that cannot read, gives no turns, with [TurnsReading.unknownReason] saying
 * why. An unavailable engine is not asked, and no crop is cut for it unless diagnostics record the read.
 */
class NpCardTypeReader(
    api: IFgoAutomataApi,
    private val engine: NpTurnsEngine = NoNpTurnsEngine,
    private val recorder: NpTurnsEngineRecorder = NpTurnsEngineRecorder.off(api),
) : IFgoAutomataApi by api {
    data class Reading(val type: CardTypeEnum?, val scores: Map<CardTypeEnum, Double>)

    /** [text] is the engine's text; [unknownReason] is set exactly when [turns] is null. */
    data class TurnsReading(val text: String, val turns: Int?, val unknownReason: String? = null)

    // Loaded on the first read, so a run without Chain Priority never loads them.
    private val templates by lazy {
        mapOf(
            CardTypeEnum.Buster to images[Images.NpBuster],
            CardTypeEnum.Arts to images[Images.NpArts],
            CardTypeEnum.Quick to images[Images.NpQuick],
        )
    }

    fun readType(minSimilarity: Double, tag: String = "NP type"): Reading =
        locations.battle.servantNpCardTypeRegion.getPattern(tag).use { readType(it, minSimilarity) }

    /** The best type at or above [minSimilarity], with every type's score for the log. */
    fun readType(npImage: Pattern, minSimilarity: Double): Reading {
        // Similarity 0 returns the best score even when it is too low, so the log can show it
        val scores = templates.mapValues { (_, template) -> npImage.findBestMatch(template, 0.0)?.score ?: 0.0 }
        val type = scores
            .filterValues { it >= minSimilarity }
            .maxByOrNull { it.value }
            ?.key
        return Reading(type, scores)
    }

    /**
     * How well a Servant's face card [face], captured in the details dialog, matches the portrait on [npCard] of the
     * card screen. ServantTracker compares it with the NP card detection similarity to keep a spam NP in the plan.
     */
    fun npPortraitScore(npCard: CommandCard.NP, face: Pattern): Double =
        locations.attack.servantNPMatchRegion(npCard).getPattern("NP portrait $npCard").use {
            it.findBestMatch(face, 0.0)?.score ?: 0.0
        }

    /** The banner's remaining turns as the engine reads them. */
    fun readChangeTurns(): TurnsReading {
        val region = locations.battle.servantNpChangeTurnsRegion
        val started = System.nanoTime()
        val why = engine.unavailableReason
        if (why != null) {
            val reason = EngineUnknownReason.unavailable(why)
            if (recorder.enabled) {
                region.getPattern(ENGINE_TAG).use { crop ->
                    recorder.record(region, crop, null, why, null, reason, started)
                }
            }
            return TurnsReading("", null, reason)
        }
        return region.getPattern(ENGINE_TAG).use { crop ->
            val read = engine.readNpTurns(crop)
            val turns = read.field.turnsOrNull
            val reason = if (turns != null) {
                null
            } else {
                val field = read.field as EngineTurnsField.Unknown
                EngineUnknownReason.refused(field.reason, read.text, read.detail)
            }
            if (recorder.enabled) recorder.record(region, crop, read, null, turns, reason, started)
            TurnsReading(read.text, turns, reason)
        }
    }

    companion object {
        const val ENGINE_TAG = "np_turns_engine"
    }
}
