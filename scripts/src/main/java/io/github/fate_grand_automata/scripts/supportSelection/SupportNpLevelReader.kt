package io.github.fate_grand_automata.scripts.supportSelection

import io.github.fate_grand_automata.scripts.prefs.IAddedFeatureTuning
import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.locations.SupportNpLayout
import io.github.lib_automata.Match
import io.github.lib_automata.OcrService
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.Size
import io.github.lib_automata.TextLineOcrOptions
import io.github.lib_automata.dagger.ScriptScope
import io.github.lib_automata.size
import javax.inject.Inject
import kotlin.math.abs

@ScriptScope
class SupportNpLevelReader @Inject constructor(
    api: IFgoAutomataApi,
    private val ocr: OcrService,
    private val addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default
) : IFgoAutomataApi by api {
    companion object {
        const val PREFIX_SIMILARITY = 0.80
        const val MIN_OCR_CONFIDENCE = 75
        const val AMBIGUITY_SCORE_GAP = 0.05
        const val SAME_PREFIX_DISTANCE = 8
        const val OCR_SCALE = 4
        const val OCR_THRESHOLD = 100.0 / 255.0
        const val OCR_PADDING = 12
        val OCR_OPTIONS = TextLineOcrOptions(
            scale = OCR_SCALE, threshold = OCR_THRESHOLD, fillOutline = true,
            padding = OCR_PADDING, allowedCharacters = "LlvV.0123456789"
        )
        // Recover smaller NP-name fonts and resampling differences only after the fast read fails.
        // The lower search threshold proposes a crop; it never accepts an NP level on its own.
        const val RECOVERY_PREFIX_SIMILARITY = 0.75
        // KR white Lv markers have different outline sampling on the blue name panel.
        // This only proposes a suffix; two exact, high-confidence OCR reads still decide.
        const val KR_RECOVERY_PREFIX_SIMILARITY = 0.72
        const val MIN_RECOVERY_OCR_CONFIDENCE = 85
        const val MIN_RECOVERY_AGREEMENT = 2
        const val RECOVERY_BRIGHT_THRESHOLD = 110.0 / 255.0
        const val RECOVERY_DARK_THRESHOLD = 80.0 / 255.0
        const val RECOVERY_OCR_SCALE = 6
        // Uniform scales are for smaller name fonts and device resampling, not for the squeeze. The
        // squeeze measurement (960 lines) never needed them, but it holds no other screen sizes, so
        // they stay. The unscaled template is the first width of the squeeze sweep.
        val RECOVERY_PREFIX_SCALES = listOf(0.80, 0.85, 0.90, 0.95, 1.05, 1.10)

        /**
         * Template widths for a squeezed NP line: every integer width from [templateWidth] down to half of
         * it (rounded up), at full height. The game squeezes a long NP line horizontally and uniformly and
         * keeps the glyph height (8 real squeezed lines, JP and KR). Between a few fixed ratios the nearest
         * integer width missed the real one by 1-2 px and lost 0.15-0.25 of score; every width finds all
         * 8 real lines and squeezes down to 0.50 (docs/qa/np-level-width-sweep.md).
         */
        fun squeezeWidths(templateWidth: Int): List<Int> =
            (templateWidth downTo (templateWidth + 1) / 2).toList()

        /**
         * The level digit is squeezed with the "Lv." before it: [SupportNpLayout.DIGIT_WIDTH] (1440p) at the
         * ratio of the matched template width, rounded half up in integers so no ratio drifts by a pixel.
         */
        fun squeezedDigitWidth(templateWidth: Int, matchedWidth: Int): Int =
            (2 * SupportNpLayout.DIGIT_WIDTH * matchedWidth + templateWidth) / (2 * templateWidth)

        val RECOVERY_OCR_OPTIONS = listOf(
            OCR_OPTIONS,
            OCR_OPTIONS.copy(threshold = RECOVERY_BRIGHT_THRESHOLD),
            OCR_OPTIONS.copy(threshold = RECOVERY_DARK_THRESHOLD),
            OCR_OPTIONS.copy(scale = RECOVERY_OCR_SCALE)
        )
        private val levelText = Regex("""Lv\.?\s*([1-5])""", RegexOption.IGNORE_CASE)

        fun parse(result: OcrText): Int? =
            if (result.confidence < MIN_OCR_CONFIDENCE) null
            else levelText.matchEntire(result.text.trim())?.groupValues?.get(1)?.toInt()

        fun recoveryLevel(results: List<OcrText>): Int? {
            // Inspect every profile, including the later ones: two agreeing reads must not
            // hide a third confident result that names a different level.
            val level = results.mapNotNull(::parse).distinct().singleOrNull() ?: return null
            return level.takeIf {
                results.count { it.confidence >= MIN_RECOVERY_OCR_CONFIDENCE && parse(it) == level } >=
                    MIN_RECOVERY_AGREEMENT
            }
        }
    }

    /** Pure read of the caller's candidate snapshot. No taps, waits or display changes. */
    fun read(bounds: SupportBounds): Int? {
        val search = SupportNpLayout.nameRegion(bounds.region)
        val prefixes = prefixTemplates()
        val matches = prefixes.flatMap { search.findAll(it, similarity = addedTuning.support.similarity(PREFIX_SIMILARITY)) }
        val best = matches.maxByOrNull { it.score }
        if (best != null) {
            if (ambiguous(matches, best)) return null
            val results = readSuffix(search, best, listOf(OCR_OPTIONS)) ?: return null
            parse(results.single())?.let { return it }
        }

        val recovery = recoveryMatches(search, prefixes)
        val recoveryBest = recovery.maxByOrNull { it.match.score } ?: return null
        if (ambiguous(recovery.map { it.match }, recoveryBest.match)) return null
        return readSuffix(search, recoveryBest.match, RECOVERY_OCR_OPTIONS, recoveryBest.digitWidth)
            ?.let(::recoveryLevel)
    }

    /**
     * Finds the "Lv." marker of a row without reading the level. The NP image maker uses it to
     * decide where the NP name image ends (0006 D-2). Same search as [read], without OCR.
     */
    fun findLevelPrefix(bounds: SupportBounds): Region? {
        val search = SupportNpLayout.nameRegion(bounds.region)
        val prefixes = prefixTemplates()
        val matches = prefixes.flatMap { search.findAll(it, similarity = addedTuning.support.similarity(PREFIX_SIMILARITY)) }
        val best = matches.maxByOrNull { it.score }
        if (best != null) return if (ambiguous(matches, best)) null else best.region
        val recovery = recoveryMatches(search, prefixes)
        val recoveryBest = recovery.maxByOrNull { it.match.score } ?: return null
        return if (ambiguous(recovery.map { it.match }, recoveryBest.match)) null else recoveryBest.match.region
    }

    private fun prefixTemplates(): List<Pattern> {
        val server = prefs.gameServer
        return listOf(Images.SupportNpLevelPrefix, Images.SupportNpLevelPrefixGold).flatMap { image ->
            // JP also tries the En marker. Without a JP file of its own the loader serves that same En file
            // under the JP key, and matching it twice only doubles the work.
            val servers = when {
                server !is GameServer.Jp -> listOf(server)
                images.hasOwnImage(image, server) -> listOf(server, GameServers.default)
                else -> listOf(GameServers.default)
            }
            servers.map { images[image, it] }
        }
    }

    /** [digitWidth] is the 1440p width of the level digit after this "Lv." match. */
    private data class RecoveryMatch(val match: Match, val digitWidth: Int = SupportNpLayout.DIGIT_WIDTH)

    private fun recoveryMatches(search: Region, prefixes: List<Pattern>): List<RecoveryMatch> {
        val recoverySimilarity = if (prefs.gameServer is GameServer.Kr)
            KR_RECOVERY_PREFIX_SIMILARITY else RECOVERY_PREFIX_SIMILARITY
        val similarity = addedTuning.support.similarity(recoverySimilarity)
        return prefixes.flatMap { template ->
            val squeezed = squeezeWidths(template.width).flatMap { width ->
                val digitWidth = squeezedDigitWidth(template.width, width)
                val matches = if (width == template.width) search.findAll(template, similarity = similarity)
                else template.resize(Size(width, template.height)).use {
                    // Image-loader templates are borrowed; only resized copies belong to this reader.
                    search.findAll(it, similarity = similarity)
                }
                matches.map { RecoveryMatch(it, digitWidth) }
            }
            val uniform = RECOVERY_PREFIX_SCALES.flatMap { scale ->
                template.resize(template.size * scale).use {
                    search.findAll(it, similarity = similarity).map { match -> RecoveryMatch(match) }
                }
            }
            squeezed + uniform
        }
    }

    private fun ambiguous(matches: List<Match>, best: Match): Boolean {
        // White/gold templates can match the same marker. A competing marker elsewhere is ambiguous.
        return matches.any {
            it.score >= best.score - AMBIGUITY_SCORE_GAP &&
                (abs(it.region.x - best.region.x) > SAME_PREFIX_DISTANCE ||
                    abs(it.region.y - best.region.y) > SAME_PREFIX_DISTANCE)
        }
    }

    private fun readSuffix(
        search: Region,
        prefix: Match,
        profiles: List<TextLineOcrOptions>,
        digitWidth: Int = SupportNpLayout.DIGIT_WIDTH
    ): List<OcrText>? {
        val suffix = SupportNpLayout.suffixRegion(prefix.region, digitWidth)
        val allowed = search.copy(width = search.width + SupportNpLayout.SUFFIX_RIGHT_OVERHANG)
        if (suffix !in allowed) return null
        return suffix.getPattern("support_np_level").use { cropped ->
            // Script coordinates are 1440p; matching patterns are 720p. A screen-edge crop
            // must not silently remove part of the number after the prefix has matched.
            if (cropped.width * 2 < suffix.width - 1 || cropped.height * 2 < suffix.height - 1) null
            else profiles.map { options -> ocr.detectTextLine(cropped, options) }
        }
    }
}
