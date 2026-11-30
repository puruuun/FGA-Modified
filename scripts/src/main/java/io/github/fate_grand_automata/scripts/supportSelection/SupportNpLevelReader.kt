package io.github.fate_grand_automata.scripts.supportSelection

import io.github.fate_grand_automata.scripts.prefs.IAddedFeatureTuning
import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.diagnostics.DiagnosticJson
import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.diagnostics.NoReaderDiagnostics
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlin.math.abs

/**
 * Reads a support row's NP level: finds "Lv." by template, cuts the suffix after it and reads the
 * digit. On each suffix it cuts (the fast path's, then the recovery path's) the Rust engine
 * ([SupportNpLevelEngine]) is asked first; a level from it is the answer, and whenever it gives
 * none the suffix is read with Tesseract exactly as without an engine (1 call on the fast path, 4
 * on the recovery path). An answer always comes from one reader alone (design 0026, D-1). Without
 * an engine, or once it is unavailable for the run, only Tesseract reads.
 *
 * With diagnostics on, each [read] writes one record under [DIAGNOSTIC_READER] (see [record]).
 */
@ScriptScope
class SupportNpLevelReader @Inject constructor(
    api: IFgoAutomataApi,
    private val ocr: OcrService,
    private val addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default,
    private val engine: SupportNpLevelEngine = NoSupportNpLevelEngine,
    private val diagnostics: IReaderDiagnostics = NoReaderDiagnostics,
) : IFgoAutomataApi by api, SupportNpLevelScanning {
    companion object {
        const val DIAGNOSTIC_READER = "support-np-level-engine"
        const val SUFFIX_TAG = "support_np_level"

        // As the support-score readers: a run records at most this many rows.
        const val MAX_DIAGNOSTIC_CANDIDATES = SupportScoreReader.MAX_DIAGNOSTIC_CANDIDATES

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

    private var diagnosticCandidates = 0

    /**
     * Pure read of the caller's candidate snapshot. No taps, waits or display changes. [screen]
     * and [row] only name the diagnostics record.
     */
    fun read(bounds: SupportBounds, screen: Int = -1, row: Int = -1): Int? {
        val trace = if (diagnostics.enabled && diagnosticCandidates < MAX_DIAGNOSTIC_CANDIDATES) Trace() else null
        val level = try {
            readTraced(bounds, trace)
        } catch (e: Throwable) {
            trace?.close()
            throw e
        }
        trace?.use { record(bounds, screen, row, level, it) }
        return level
    }

    /**
     * The owner's NP level scan (the beta and rust build types): the same read as [read], with the same
     * finder and suffix cut, but Tesseract also reads each suffix the engine answered, so the two
     * readers can be compared on the same crop. The level and [NpLevelScanRead.answeredBy] are what
     * [read] gives; the extra reads change nothing else. Pure like [read]: no gesture, no wait.
     */
    override fun scan(bounds: SupportBounds): NpLevelScanRead {
        val trace = Trace()
        try {
            val level = readTraced(bounds, trace, alsoTesseract = true)
            val last = trace.attempts.lastOrNull()
            return NpLevelScanRead(
                found = trace.stopped != "noRecoveryMatch",
                stopped = trace.stopped,
                attempts = trace.attempts.map { it.toScan() },
                level = level,
                answeredBy = when {
                    level == null -> "none"
                    last?.engine?.field?.levelOrNull == level -> "engine"
                    else -> "kotlin"
                },
                elapsedMs = (System.nanoTime() - trace.started) / 1_000_000,
            )
        } finally {
            trace.close()
        }
    }

    private fun Attempt.toScan() = NpScanAttempt(
        path = path,
        crop = crop?.let { c -> java.io.ByteArrayOutputStream().also { c.save(it) }.toByteArray() },
        engineLevel = engine?.field?.levelOrNull,
        tesseractLevel = tesseract?.let { if (path == "fast") parse(it.single()) else recoveryLevel(it) },
        json = describe(),
    )

    private fun readTraced(bounds: SupportBounds, trace: Trace?, alsoTesseract: Boolean = false): Int? {
        val search = SupportNpLayout.nameRegion(bounds.region)
        val prefixes = prefixTemplates()
        val matches = prefixes.flatMap { template ->
            search.findAll(template, similarity = addedTuning.support.similarity(PREFIX_SIMILARITY))
                .map { RecoveryMatch(it, template = template) }
        }
        val best = matches.maxByOrNull { it.match.score }
        if (best != null) {
            if (ambiguous(matches.map { it.match }, best.match)) return trace.stop("ambiguousFast")
            when (val read = readSuffix(search, best, listOf(OCR_OPTIONS), "fast", trace, alsoTesseract)) {
                null -> return trace.stop("suffixCutFast")
                is SuffixRead.Engine -> return read.level
                is SuffixRead.Tesseract -> parse(read.results.single())?.let { return it }
            }
        }

        val recovery = recoveryMatches(search, prefixes)
        val recoveryBest = recovery.maxByOrNull { it.match.score } ?: return trace.stop("noRecoveryMatch")
        if (ambiguous(recovery.map { it.match }, recoveryBest.match)) return trace.stop("ambiguousRecovery")
        return when (val read = readSuffix(search, recoveryBest, RECOVERY_OCR_OPTIONS, "recovery", trace, alsoTesseract)) {
            null -> trace.stop("suffixCutRecovery")
            is SuffixRead.Engine -> read.level
            is SuffixRead.Tesseract -> recoveryLevel(read.results)
        }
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

    /**
     * [digitWidth] is the 1440p width of the level digit after this "Lv." match. [template] (the
     * loader's template, not a resized copy), [squeezeWidth] (720p, the squeeze sweep) and [scale]
     * (the uniform scales) are for the diagnostics record only.
     */
    private data class RecoveryMatch(
        val match: Match,
        val digitWidth: Int = SupportNpLayout.DIGIT_WIDTH,
        val template: Pattern? = null,
        val squeezeWidth: Int? = null,
        val scale: Double? = null,
    )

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
                matches.map { RecoveryMatch(it, digitWidth, template, squeezeWidth = width) }
            }
            val uniform = RECOVERY_PREFIX_SCALES.flatMap { scale ->
                template.resize(template.size * scale).use {
                    search.findAll(it, similarity = similarity).map { match -> RecoveryMatch(match, template = template, scale = scale) }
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

    private sealed interface SuffixRead {
        data class Engine(val level: Int) : SuffixRead
        data class Tesseract(val results: List<OcrText>) : SuffixRead
    }

    /** Null when the suffix cannot be cut whole; then neither the engine nor Tesseract is asked. */
    private fun readSuffix(
        search: Region,
        prefix: RecoveryMatch,
        profiles: List<TextLineOcrOptions>,
        path: String,
        trace: Trace?,
        alsoTesseract: Boolean,
    ): SuffixRead? {
        val suffix = SupportNpLayout.suffixRegion(prefix.match.region, prefix.digitWidth)
        val attempt = trace?.let { Attempt(path, prefix, suffix).also { a -> it.attempts += a } }
        val allowed = search.copy(width = search.width + SupportNpLayout.SUFFIX_RIGHT_OVERHANG)
        if (suffix !in allowed) {
            attempt?.cut = "outsideNameRegion"
            return null
        }
        return suffix.getPattern(SUFFIX_TAG).use { cropped ->
            attempt?.cropSize = listOf(cropped.width, cropped.height)
            // Script coordinates are 1440p; matching patterns are 720p. A screen-edge crop
            // must not silently remove part of the number after the prefix has matched.
            if (cropped.width * 2 < suffix.width - 1 || cropped.height * 2 < suffix.height - 1) {
                attempt?.cut = "screenEdge"
                null
            } else {
                attempt?.crop = cropped.copy()
                val level = askEngine(cropped, attempt)
                if (level != null) {
                    // Only the scan reads here too, whatever the trace is; the answer stays the engine's.
                    if (alsoTesseract) {
                        val results = profiles.map { options -> ocr.detectTextLine(cropped, options) }
                        attempt?.tesseract = results
                    }
                    SuffixRead.Engine(level)
                } else {
                    val results = profiles.map { options -> ocr.detectTextLine(cropped, options) }
                    attempt?.tesseract = results
                    SuffixRead.Tesseract(results)
                }
            }
        }
    }

    /**
     * The engine's level for [suffix], or null when it gives none. An engine error ends the engine
     * for the run on its side (it answers [SupportNpLevelEngine.unavailableReason] from then on),
     * so later suffixes go straight to Tesseract.
     */
    private fun askEngine(suffix: Pattern, attempt: Attempt?): Int? {
        val why = engine.unavailableReason
        if (why != null) {
            attempt?.engineUnavailable = why
            return null
        }
        val read = engine.readNpLevel(suffix)
        attempt?.engine = read
        return read.field.levelOrNull
    }

    /** What one read went through, for the diagnostics record. Owns the crops it copied. */
    private class Trace : AutoCloseable {
        val started = System.nanoTime()
        val attempts = mutableListOf<Attempt>()
        var stopped: String? = null

        override fun close() = attempts.forEach { it.crop?.close() }
    }

    private class Attempt(val path: String, val prefix: RecoveryMatch, val suffix: Region) {
        var cut: String = "ok"
        var cropSize: List<Int>? = null
        var crop: Pattern? = null
        var engineUnavailable: String? = null
        var engine: EngineNpLevel? = null
        var tesseract: List<OcrText>? = null
    }

    private fun Trace?.stop(why: String): Int? {
        this?.stopped = why
        return null
    }

    /**
     * One record per read: where the row is, each suffix that was cut (the path, the "Lv." match
     * with its template, squeeze width or uniform scale, the suffix region and whether it could be
     * cut, the engine's answer or why it was not asked, the Tesseract reads if they ran), where the
     * read stopped without a suffix, which reader answered and the level. The suffix crops are saved
     * beside it as `<stem>-fast.png` and `<stem>-recovery.png`.
     */
    private fun record(bounds: SupportBounds, screen: Int, row: Int, level: Int?, trace: Trace) {
        val elapsedMs = (System.nanoTime() - trace.started) / 1_000_000
        val last = trace.attempts.lastOrNull()
        val answeredBy = when {
            level == null -> "none"
            last?.engine?.field?.levelOrNull == level && last.tesseract == null -> "engine"
            else -> "kotlin"
        }
        val json = DiagnosticJson.write(linkedMapOf(
            "schema" to 1,
            "reader" to "supportNpLevelEngineFirst",
            "server" to prefs.gameServer.simple,
            "time" to SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(Date()),
            "run" to diagnostics.runId,
            "screen" to screen,
            "row" to row,
            "rowY1440" to bounds.region.y,
            "attempts" to trace.attempts.map { it.describe() },
            "stopped" to trace.stopped,
            "answeredBy" to answeredBy,
            "level" to level,
            "engineLoadMs" to engine.loadTime?.inWholeMilliseconds,
            "elapsedMs" to elapsedMs,
        ))
        val images = trace.attempts.mapNotNull { attempt -> attempt.crop?.let { "-${attempt.path}" to it } }.toMap()
        diagnostics.record(DIAGNOSTIC_READER, "$screen-$row", images, json)
        ++diagnosticCandidates
    }

    private fun Attempt.describe(): Map<String, Any?> = linkedMapOf(
        "path" to path,
        "match" to linkedMapOf(
            "score" to prefix.match.score,
            "template" to prefix.template?.tag,
            "how" to when {
                prefix.scale != null -> "uniform"
                prefix.squeezeWidth != null -> "sweep"
                else -> "fast"
            },
            "squeezeWidth720" to prefix.squeezeWidth,
            "scale" to prefix.scale,
            "region1440" to prefix.match.region.let { listOf(it.x, it.y, it.width, it.height) },
            "digitWidth1440" to prefix.digitWidth,
        ),
        "suffix1440" to listOf(suffix.x, suffix.y, suffix.width, suffix.height),
        "cut" to cut,
        "cropSize" to cropSize,
        "engineUnavailable" to engineUnavailable,
        "engine" to engine?.let {
            linkedMapOf(
                "level" to it.field.levelOrNull,
                "reason" to (it.field as? EngineNpField.Unknown)?.reason?.name,
                "text" to it.text,
                "confidence" to it.confidence,
                "digitConfidence" to it.digitConfidence,
                "digitConfidenceAmongDigits" to it.digitConfidenceAmongDigits,
                "rule" to when {
                    it.field is EngineNpField.Unknown -> null
                    it.acceptedAmongDigits -> "amongDigits"
                    else -> "floor"
                },
                "engineTimeUs" to it.engineTime?.inWholeMicroseconds,
                "callTimeUs" to it.duration.inWholeMicroseconds,
                "detail" to it.detail,
            )
        },
        "tesseract" to tesseract?.map { linkedMapOf("text" to it.text, "confidence" to it.confidence) },
    )
}
