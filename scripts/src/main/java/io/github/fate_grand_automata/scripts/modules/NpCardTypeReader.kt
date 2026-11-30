package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.enums.CardTypeEnum
import io.github.fate_grand_automata.scripts.models.CommandCard
import io.github.lib_automata.OcrService
import io.github.lib_automata.Pattern
import io.github.lib_automata.TextLineOcrOptions

/**
 * Reads the NP card type in a Servant's details dialog (INFO tab) and the remaining-turns digit of the banner
 * that covers it after a type-changing skill, and matches face cards with NP card portraits. Shared by
 * [ServantTracker] and the `npType` device QA suite.
 *
 * The banner digit is first given to the Rust engine ([NpTurnsEngine]); a number from it is the answer. Whenever
 * the engine gives none, the crop is read with Tesseract exactly as without an engine; the two are never mixed
 * (design 0026, D-1). An unavailable engine is not asked and no crop is cut for it.
 */
class NpCardTypeReader(
    api: IFgoAutomataApi,
    private val ocr: OcrService?,
    private val engine: NpTurnsEngine = NoNpTurnsEngine,
    private val recorder: NpTurnsEngineRecorder = NpTurnsEngineRecorder.off(api),
) : IFgoAutomataApi by api {
    data class Reading(val type: CardTypeEnum?, val scores: Map<CardTypeEnum, Double>)

    /** [text] is the text of the reader that answered: the engine's when [answeredByEngine], else Tesseract's. */
    data class TurnsReading(val text: String, val turns: Int?, val answeredByEngine: Boolean = false)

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

    /**
     * The banner's remaining turns: the engine's number, else Tesseract's read, or null when the engine gave none and
     * there is no OCR. A Tesseract text that is not a single positive number gives null turns.
     */
    fun readChangeTurns(): TurnsReading? {
        val region = locations.battle.servantNpChangeTurnsRegion
        val started = System.nanoTime()
        val recording = recorder.enabled
        val why = engine.unavailableReason
        // The engine's crop is cut only when the engine or the record needs it.
        val crop: Pattern? = if (why == null || recording) region.getPattern(ENGINE_TAG) else null
        try {
            val engineRead = if (why == null && crop != null) engine.readNpTurns(crop) else null
            engineRead?.field?.turnsOrNull?.let { turns ->
                if (recording) recorder.record(region, crop, engineRead, null, null, turns, true, started)
                return TurnsReading(engineRead.text, turns, answeredByEngine = true)
            }
            val ocr = ocr ?: run {
                if (recording) recorder.record(region, crop, engineRead, why, null, null, false, started)
                return null
            }
            val text = region.getPattern("NP change turns").use { pattern ->
                ocr.detectTextLine(pattern, TURN_DIGIT_OCR).text
            }
            val turns = parseNpChangeTurns(text)
            if (recording) recorder.record(region, crop, engineRead, why, text, turns, false, started)
            return TurnsReading(text, turns)
        } finally {
            crop?.close()
        }
    }

    companion object {
        const val ENGINE_TAG = "np_turns_engine"

        /**
         * Equal to upstream's `detectText(upscale = true)` for this digit (#2087): the 720p crop enlarged 2x with
         * INTER_CUBIC, then thresholded at 0.5. Not tuned on our captures; only the planner's device run of the
         * npType suite shows that Tesseract reads the KR and JP digits with it.
         */
        val TURN_DIGIT_OCR = TextLineOcrOptions(scale = 2, threshold = 0.5)
    }
}
