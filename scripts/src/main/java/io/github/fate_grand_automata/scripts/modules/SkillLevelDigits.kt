package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.locations.SkillLevelLocations
import io.github.lib_automata.OcrService
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.TextLineOcrOptions
import javax.inject.Inject

/**
 * D-11: reads `Lv.current > Lv.next` from the confirm dialog. The digits are large white (current) and yellow (next)
 * glyphs with a black outline, so several binarization profiles are tried and the reading only counts when the
 * confident ones agree.
 *
 * Each side is first given to the Rust engine ([SkillLevelEngine]); a level from it is that side's value, a 0 for the
 * current side included, so the unlock guard sees it as it sees a Tesseract 0. Whenever the engine gives none, that
 * side is read exactly as without an engine (the profiles, the consensus and the "9" template fallback); the two are
 * never mixed within a side (design 0026, D-1). An unavailable engine ends the run with [EngineUnavailableException]:
 * the level read decides a QP spend, so it is neither skipped nor read by a lesser reader (issue #811). Only a recorded
 * QA read goes on to Tesseract to compare.
 */
class SkillLevelDigits @Inject constructor(
    api: IFgoAutomataApi,
    private val loc: SkillLevelLocations,
    private val ocr: OcrService,
    private val engine: SkillLevelEngine = NoSkillLevelEngine,
    private val recorder: SkillLevelEngineRecorder = SkillLevelEngineRecorder.off(api),
) : IFgoAutomataApi by api {
    companion object {
        const val MIN_CONFIDENCE = 70
        const val ENGINE_TAG = "skill_level_engine"
        /**
         * Native size (scale 1): Tesseract misses or misreads the 40 px tall glyphs once they are enlarged, and a
         * horizontal stretch of 1.2 or more turns "1" into "4". These profiles were picked on the owner dialogs
         * (digits 1-6), where every confident reading of all of them was right.
         */
        val PROFILES = profiles(listOf(0.6, 0.65, 0.7, 0.75, 0.8))
        // Append's translucent background differs from the normal skill dialog. 0.60 merges
        // background into KR 5/7; 0.62/0.63 retain thin 9 in both KR/JP wide uploads.
        val APPEND_PROFILES = profiles(listOf(0.62, 0.63, 0.65, 0.7, 0.75, 0.8))
        private fun profiles(thresholds: List<Double>) = thresholds.flatMap { threshold ->
            listOf(0.8, 1.0).flatMap { stretch ->
                listOf(4, 12).map { padding ->
                    TextLineOcrOptions(scale = 1, threshold = threshold, invert = true, padding = padding,
                        allowedCharacters = "0123456789", horizontalScale = stretch)
                }
            }
        }

        /** Never replace a confident nonblank read, including invalid or contradictory primary reads. */
        fun needsTemplateFallback(readings: List<OcrText>): Boolean = readings.none {
            it.confidence >= MIN_CONFIDENCE && it.text.isNotBlank()
        }

        const val NINE_MIN_SCORE = 0.96
        const val NINE_MIN_MARGIN = 0.10
        fun templateNine(scores: List<Pair<Int, Double>>): Int? {
            if (scores.any { !it.second.isFinite() }) return null
            val nine = scores.filter { it.first == 9 }.maxOfOrNull { it.second } ?: return null
            val other = scores.filter { it.first != 9 }.maxOfOrNull { it.second } ?: return null
            return 9.takeIf { nine >= NINE_MIN_SCORE && nine - other >= NINE_MIN_MARGIN }
        }

        /** One value, supported by at least two confident readings and contradicted by none. */
        fun consensus(readings: List<OcrText>, valid: IntRange): Int? {
            val values = readings.filter { it.confidence >= MIN_CONFIDENCE }
                .mapNotNull { r -> r.text.trim().takeIf { it.matches(Regex("[0-9]{1,2}")) }?.toIntOrNull() }
            if (values.any { it !in valid }) return null
            return values.distinct().singleOrNull()?.takeIf { values.size >= 2 }
        }
    }

    private val digitTemplates by lazy {
        listOf(
            Images.SkillLevelDigit0, Images.SkillLevelDigit1, Images.SkillLevelDigit2, Images.SkillLevelDigit3,
            Images.SkillLevelDigit4, Images.SkillLevelDigit5, Images.SkillLevelDigit6, Images.SkillLevelDigit7,
            Images.SkillLevelDigit8, Images.SkillLevelDigit9, Images.SkillLevelDigit9Kr, Images.SkillLevelDigit9Next
        ).mapIndexedNotNull { index, image -> runCatching { images[image] }.getOrNull()?.let { minOf(index, 9) to it } }
            .takeIf { it.size == 12 }
    }

    /** Raw primary OCR readings, kept for the QA report. */
    fun readings(region: Region, mode: SkillLevelMode = SkillLevelMode.Skill): List<OcrText> = region.getPattern("skill_level_digit").use { pattern ->
        (if (mode == SkillLevelMode.Append) APPEND_PROFILES else PROFILES).map { ocr.detectTextLine(pattern, it) }
    }

    /** Template evidence for offline QA, using exactly the product fallback path. */
    fun templateScores(region: Region, similarity: Double = 0.7): List<Pair<Int, Double>> = digitTemplates.orEmpty().map { (digit, pattern) ->
        digit to (region.find(pattern, similarity = similarity)?.score ?: 0.0)
    }

    private class TesseractDigit(val value: Int?, val readings: List<OcrText>, val template: String?)

    private fun tesseractDigit(region: Region, valid: IntRange, mode: SkillLevelMode): TesseractDigit {
        val primary = readings(region, mode)
        // Preserve a confident zero as an unlock signal. Turning it into null would let the
        // panel fallback override it, including when another OCR profile disagrees.
        if (primary.any { it.confidence >= MIN_CONFIDENCE && it.text.trim().toIntOrNull() == 0 }) return TesseractDigit(0, primary, null)
        if (!needsTemplateFallback(primary)) return TesseractDigit(consensus(primary, valid), primary, null)
        // The isolated glyph 9 is missed by Tesseract. Require a near-exact match that beats every other digit.
        val scores = templateScores(region)
        if (scores.isEmpty()) return TesseractDigit(null, primary, "no-templates")
        val nine = templateNine(scores)?.takeIf { it in valid }
        return TesseractDigit(nine, primary, if (nine == null) "no-nine" else "nine")
    }

    private fun failIfEngineLost(read: EngineSkillLevel) {
        val field = read.field
        if (field is EngineSkillField.Unknown && (field.reason == EngineSkillUnknownReason.Unavailable || field.reason == EngineSkillUnknownReason.EngineError)) {
            engine.unavailableReason?.let { throw EngineUnavailableException(it) }
        }
    }

    private fun readDigit(region: Region, valid: IntRange, mode: SkillLevelMode, kind: SkillLevelCrop): Int? {
        val started = System.nanoTime()
        val recording = recorder.enabled
        val why = engine.unavailableReason
        // A level read feeds the QP spend, so a lost engine ends the run; only a recorded QA read goes on to compare.
        if (why != null && !recording) throw EngineUnavailableException(why)
        // The engine's crop is cut only when the engine or the record needs it.
        val crop: Pattern? = if (why == null || recording) region.getPattern(ENGINE_TAG) else null
        try {
            val engineRead = if (why == null && crop != null) engine.readSkillLevel(crop, kind) else null
            if (engineRead != null && !recording) failIfEngineLost(engineRead)
            engineRead?.field?.levelOrNull?.let { level ->
                if (recording) recorder.record(kind, region, crop, engineRead, null, null, null, level, true, started)
                return level
            }
            val tesseract = tesseractDigit(region, valid, mode)
            if (recording) recorder.record(kind, region, crop, engineRead, why, tesseract.readings, tesseract.template, tesseract.value, false, started)
            return tesseract.value
        } finally {
            crop?.close()
        }
    }

    /** Raw sides before inference. Next 1 is retained so an inferred current 0 reaches the unlock guard. */
    fun read(mode: SkillLevelMode): SkillLevelReading = useSameSnapIn {
        SkillLevelReading(
            readDigit(loc.currentLevel(mode), 1..9, mode, SkillLevelCrop.current(mode)),
            readDigit(loc.nextLevel(mode), 1..10, mode, SkillLevelCrop.next(mode)),
        )
    }
}
