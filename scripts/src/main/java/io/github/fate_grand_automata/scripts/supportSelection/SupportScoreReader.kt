package io.github.fate_grand_automata.scripts.supportSelection

import io.github.fate_grand_automata.scripts.prefs.IAddedFeatureTuning
import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.ScriptLog
import io.github.fate_grand_automata.scripts.diagnostics.DiagnosticJson
import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.diagnostics.NoReaderDiagnostics
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.SupportScoreLayout
import io.github.lib_automata.OcrService
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.Size
import io.github.lib_automata.TextLineOcrOptions
import io.github.lib_automata.dagger.ScriptScope
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlin.math.max

enum class SupportScoreDisplay { Ordinary, Compound, Unknown }

enum class SupportScoreDarkRetry { Never, WhenInconclusive }

data class SupportScoreReadProfile(
    val name: String,
    val primaryOcrProfiles: List<TextLineOcrOptions> = SupportScoreReader.OCR_PROFILES,
    val darkOcrProfiles: List<TextLineOcrOptions> = SupportScoreReader.OCR_DARK_PROFILES,
    val darkRetry: SupportScoreDarkRetry = SupportScoreDarkRetry.Never,
    val minOcrConfidence: Int = SupportScoreReader.MIN_OCR_CONFIDENCE,
    val minConfirmConfidence: Int = SupportScoreReader.MIN_CONFIRM_CONFIDENCE,
    val minAgreement: Int = SupportScoreReader.MIN_AGREEMENT,
    val compactFieldSimilarity: Double = SupportScoreReader.COMPACT_FIELD_SIMILARITY,
    val grandFieldSimilarity: Double = SupportScoreReader.GRAND_FIELD_SIMILARITY,
    val legacyScoreSimilarity: Double = SupportScoreSelection.SCORE_SIMILARITY,
    val useBlocks: Boolean = false,
    val ignoreSlashlessPartialsInCompound: Boolean = false,
    val grandTail416AsPlus16: Boolean = false,
    val noGlyphNotClippedWithVerifiedGrand: Boolean = false
) {
    companion object {
        val Default = SupportScoreReadProfile(name = "default")
        val Kr = SupportScoreReadProfile(
            name = "kr",
            darkRetry = SupportScoreDarkRetry.WhenInconclusive
        )
        val Jp = SupportScoreReadProfile(
            name = "jp",
            useBlocks = true,
            ignoreSlashlessPartialsInCompound = true,
            grandTail416AsPlus16 = true,
            noGlyphNotClippedWithVerifiedGrand = true
        )

        fun forServer(server: GameServer): SupportScoreReadProfile = when (server) {
            is GameServer.Kr -> Kr
            is GameServer.Jp -> Jp
            else -> Default
        }
    }
}

/** Keep the confirmed display format separate from independently read numeric fields. */
data class SupportScores(
    val classScore: Int? = null,
    val grandScore: Int? = null,
    val display: SupportScoreDisplay = if (grandScore != null) SupportScoreDisplay.Compound else SupportScoreDisplay.Unknown,
    /** Why the reader gave no answer for the asked conditions, for the selection's log (issue #811); null when it answered. */
    val unknownReason: String? = null,
)

@ScriptScope
class SupportScoreReader @Inject constructor(
    api: IFgoAutomataApi,
    private val ocr: OcrService,
    private val diagnostics: IReaderDiagnostics = NoReaderDiagnostics,
    private val addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default
) : IFgoAutomataApi by api, ISupportScoreReader {
    companion object {
        const val MIN_OCR_CONFIDENCE = 75
        const val MIN_CONFIRM_CONFIDENCE = 85
        const val MIN_AGREEMENT = 2
        const val OCR_SCALE = 4
        const val OCR_LARGE_SCALE = 6
        const val OCR_THRESHOLD = 100.0 / 255.0
        const val OCR_BRIGHT_THRESHOLD = 110.0 / 255.0
        const val OCR_DARK_THRESHOLD = 80.0 / 255.0
        const val OCR_PADDING = 12
        // JP screenshot field crops: true matches >= .96; negatives <= .85.
        // Templates include the slash, so an ordinary +16 or +62 cannot supply a compound field.
        const val COMPACT_FIELD_SIMILARITY = 0.94
        // Grand "/+16" templates (and their final-digit check) use their own floor. A BlueStacks
        // 2340x1080 frame scales to 720p slightly differently from the 1920x1080 frames the older
        // templates were cut from: the same +59/+16 field scored 0.9397 whole and 0.9248 on the last
        // digit against the 2340 template. Measured JP/KR negatives never exceed 0.67 whole-field.
        const val GRAND_FIELD_SIMILARITY = 0.90
        val COMPACT_CLASS_TEMPLATES = listOf(
            Images.SupportCompactClass62A, Images.SupportCompactClass62B, Images.SupportCompactClass62C
        )
        val GRAND_TEMPLATES = listOf(
            Images.SupportGrand16A, Images.SupportGrand16B, Images.SupportGrand16C, Images.SupportGrand16D,
            Images.SupportGrand16LargeA, Images.SupportGrand16LargeB, Images.SupportGrand16LargeC,
            Images.SupportGrand16LargeD
        )
        val OCR_OPTIONS = TextLineOcrOptions(
            scale = OCR_SCALE, threshold = OCR_THRESHOLD, fillOutline = true,
            padding = OCR_PADDING, allowedCharacters = "+/0123456789"
        )
        val OCR_PROFILES = listOf(
            OCR_OPTIONS,
            OCR_OPTIONS.copy(threshold = OCR_BRIGHT_THRESHOLD),
            OCR_OPTIONS.copy(scale = OCR_LARGE_SCALE),
            OCR_OPTIONS.copy(scale = OCR_LARGE_SCALE, threshold = OCR_BRIGHT_THRESHOLD)
        )
        // KR blue score panels lose their outlined digits at the primary thresholds.
        // Retry only inconclusive fields, keeping all primary conflict evidence.
        val OCR_DARK_PROFILES = listOf(OCR_SCALE, OCR_LARGE_SCALE).map {
            OCR_OPTIONS.copy(scale = it, threshold = OCR_DARK_THRESHOLD)
        }
        // At 720p OCR can omit the small plus sign. The slash and both complete
        // numeric fields are mandatory; their order, not the plus glyph, identifies the score.
        private val compoundScore = Regex("""\+?(-?\d+)/\+?(-?\d+)""")

        private val ordinaryScore = Regex("""\+?(-?\d+)""")

        // Anything may precede the slash (a garbled Class field); only the Grand digits matter here.
        private val grandTail = Regex(""".*/\+?(-?\d+)""")

        private fun isNormalizedGrandTail416(text: String, profile: SupportScoreReadProfile): Boolean =
            profile.grandTail416AsPlus16 && '/' in text && text.filterNot(Char::isWhitespace).substringAfter('/') == "416"

        // A Grand tail source must itself show Class 62: exactly "62/<grand>" with an optional leading plus.
        private val class62GrandTail = Regex("""\+?62/(\+?)(\d+)""")

        private fun grandTailValue(text: String, profile: SupportScoreReadProfile): Int? {
            val match = class62GrandTail.matchEntire(text.filterNot(Char::isWhitespace)) ?: return null
            val hasPlus = match.groupValues[1].isNotEmpty()
            val digits = match.groupValues[2]
            if (digits == "416") {
                // "+416" is a plus misread plus a stray 4: no tail. A raw "416" is a plus read as 4.
                return if (!hasPlus && profile.grandTail416AsPlus16) 16 else null
            }
            return digits.toIntOrNull()?.takeIf { it in 0..16 }
        }

        private fun ordinaryValue(text: String): Int? {
            if ('/' in text) return null
            return ordinaryScore.matchEntire(text.filterNot(Char::isWhitespace))
                ?.groupValues?.get(1)?.toIntOrNull()
        }

        private fun partitionSlashlessPartials(
            results: List<OcrText>,
            profile: SupportScoreReadProfile
        ): Pair<List<OcrText>, List<OcrText>> {
            if (!profile.ignoreSlashlessPartialsInCompound || results.none { '/' in it.text }) {
                return results to emptyList()
            }
            val tails = results.mapNotNullTo(mutableSetOf()) { grandTailValue(it.text, profile) }
            if (tails.isEmpty()) return results to emptyList()
            return results.partition { ordinaryValue(it.text) !in tails }
        }

        /**
         * OCR fallback for a Grand +16 whose Class half is unreadable. Every readable result must end in
         * exactly "/16" (with or without the plus), and at least [MIN_AGREEMENT] of them must be strong.
         */
        fun grandTail16(results: List<OcrText>, profile: SupportScoreReadProfile = SupportScoreReadProfile.Default): Boolean {
            val tails = results.filter { it.confidence >= profile.minOcrConfidence && !isNormalizedGrandTail416(it.text, profile) }.mapNotNull { result ->
                grandTail.matchEntire(result.text.trim().replace(Regex("""\s+"""), ""))
                    ?.let { (it.groupValues[1].toIntOrNull() ?: Int.MAX_VALUE) to result.confidence }
            }
            return tails.isNotEmpty() && tails.all { it.first == 16 } &&
                tails.count { it.second >= profile.minConfirmConfidence } >= profile.minAgreement
        }

        /** Diagnostics stop recording after this many candidates in one run. */
        const val MAX_DIAGNOSTIC_CANDIDATES = 500

        /** Folder under the diagnostics root. */
        const val DIAGNOSTIC_READER = "support-score"

        /** Widening of the score region on each side, in 1440p script pixels. */
        const val DIAGNOSTIC_MARGIN = 20

        private const val DIAGNOSTIC_SCORE_TAG = "support_score_diagnostic"
        private const val DIAGNOSTIC_WIDE_TAG = "support_score_diagnostic_wide"

        private fun rawParse(result: OcrText, profile: SupportScoreReadProfile = SupportScoreReadProfile.Default): SupportScores? {
            if (result.confidence < profile.minOcrConfidence) return null
            val text = result.text.trim().replace(Regex("""\s+"""), "")
            compoundScore.matchEntire(text)?.let {
                val grand = if (isNormalizedGrandTail416(text, profile)) null else (it.groupValues[2].toIntOrNull() ?: Int.MAX_VALUE)
                return SupportScores((it.groupValues[1].toIntOrNull() ?: Int.MAX_VALUE), grand, SupportScoreDisplay.Compound)
            }
            return ordinaryScore.matchEntire(text)?.let {
                SupportScores(classScore = (it.groupValues[1].toIntOrNull() ?: Int.MAX_VALUE), display = SupportScoreDisplay.Ordinary)
            }
        }

        fun parse(result: OcrText, profile: SupportScoreReadProfile = SupportScoreReadProfile.Default): SupportScores? = rawParse(result, profile)?.let {
            it.copy(classScore = it.classScore?.takeIf { value -> value in 0..62 },
                grandScore = it.grandScore?.takeIf { value -> value in 0..16 })
        }

        private fun invalidClass(results: List<OcrText>, profile: SupportScoreReadProfile = SupportScoreReadProfile.Default) = results.any {
            rawParse(it, profile)?.classScore?.let { value -> value !in 0..62 } == true
        }

        private fun invalidGrand(results: List<OcrText>, profile: SupportScoreReadProfile = SupportScoreReadProfile.Default) = results.any {
            it.confidence >= profile.minOcrConfidence && !isNormalizedGrandTail416(it.text, profile) &&
                grandTail.matchEntire(it.text.filterNot(Char::isWhitespace))
                    ?.groupValues?.get(1)?.let { text -> text.toIntOrNull() ?: Int.MAX_VALUE }?.let { value -> value !in 0..16 } == true
        }

        fun confirmed(
            results: List<OcrText>,
            profile: SupportScoreReadProfile = SupportScoreReadProfile.Default,
            ignored: List<OcrText> = emptyList()
        ): SupportScores? {
            val kept = if (ignored.isEmpty()) results else results.filterNot { it in ignored }
            val parsed = kept.mapNotNull { result -> parse(result, profile)?.let { it to result.confidence } }
            val compound = kept.any { '/' in it.text }
            val readings = parsed.filter { (scores, _) ->
                scores.display == if (compound) SupportScoreDisplay.Compound else SupportScoreDisplay.Ordinary
            }
            fun field(value: (SupportScores) -> Int?): Int? {
                val detected = readings.mapNotNull { value(it.first) }.distinct().singleOrNull() ?: return null
                return detected.takeIf {
                    readings.count { it.second >= profile.minConfirmConfidence && value(it.first) == detected } >= profile.minAgreement
                }
            }
            // A disabled/uncertain Class field must not veto a confidently read Grand field,
            // and vice versa. Only the selected conditions are combined by the selection policy.
            val classScore = if (invalidClass(kept, profile)) null else field { it.classScore }
            val grandScore = if (invalidGrand(kept, profile)) null else field { it.grandScore }
            if (classScore == null && grandScore == null) return null
            return SupportScores(classScore, grandScore,
                if (compound) SupportScoreDisplay.Compound else SupportScoreDisplay.Ordinary)
        }
    }

    internal var profileOverrideForTest: SupportScoreReadProfile? = null

    private var diagnosticCandidates = 0
    private var diagnosticLimitLogged = false

    /**
     * Evidence for the diagnostic record. Only allocated while diagnostics are on; the decisions in
     * [readScores] never read it.
     */
    private class ReadEvidence {
        val ocr = mutableListOf<Map<String, Any?>>()
        val templates = linkedMapOf<String, Boolean>()
        val blocks = linkedMapOf<String, Any?>()
    }

    /** Read-only within the caller's candidate snapshot, before any Append display switch. */
    override fun read(bounds: SupportBounds, checkClass: Boolean, checkGrand: Boolean, screen: Int, row: Int): SupportScores {
        if (!checkClass && !checkGrand) return SupportScores()
        if (!diagnostics.enabled) return readScores(bounds, checkClass, checkGrand, null)
        if (diagnosticCandidates >= MAX_DIAGNOSTIC_CANDIDATES) {
            if (!diagnosticLimitLogged) {
                diagnosticLimitLogged = true
                messages.log(ScriptLog.SupportDiagnosticsLimit(MAX_DIAGNOSTIC_CANDIDATES))
            }
            return readScores(bounds, checkClass, checkGrand, null)
        }

        val evidence = ReadEvidence()
        val started = System.nanoTime()
        val scores = readScores(bounds, checkClass, checkGrand, evidence)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000

        // Both images come from the same snapshot as the reading above, so they show what it saw.
        val region = SupportScoreLayout.numberRegion(bounds.region)
        region.getPattern(DIAGNOSTIC_SCORE_TAG).use { score ->
            region.widened(DIAGNOSTIC_MARGIN).getPattern(DIAGNOSTIC_WIDE_TAG).use { wide ->
                val json = DiagnosticJson.write(linkedMapOf(
                    "schema" to 1,
                    "reader" to "supportScore",
                    "server" to prefs.gameServer.simple,
                    "time" to timestamp(),
                    "run" to diagnostics.runId,
                    "screen" to screen,
                    "row" to row,
                    "rowY1440" to bounds.region.y,
                    // Score crop size at 720p, so the frame scale can be checked from the record.
                    "cropSize" to listOf(score.width, score.height),
                    // The reader never runs inside useColor, so its crops are always grayscale.
                    "colorMode" to "gray",
                    "checkClass" to checkClass,
                    "checkGrand" to checkGrand,
                    "ocr" to evidence.ocr,
                    "templates" to evidence.templates,
                    "blocks" to evidence.blocks,
                    "result" to linkedMapOf(
                        "class" to scores.classScore,
                        "grand" to scores.grandScore,
                        "display" to scores.display.name
                    ),
                    "matched" to SupportScoreSelection.matches(scores, checkClass, checkGrand),
                    "elapsedMs" to elapsedMs
                ))
                diagnostics.record(
                    DIAGNOSTIC_READER,
                    "$screen-$row",
                    // "" and "-wide" are file suffixes; see IReaderDiagnostics.record.
                    mapOf("" to score, "-wide" to wide),
                    json
                )
            }
        }
        ++diagnosticCandidates
        return scores
    }

    private fun readScores(
        bounds: SupportBounds,
        checkClass: Boolean,
        checkGrand: Boolean,
        evidence: ReadEvidence?
    ): SupportScores {
        val profile = profileOverrideForTest ?: SupportScoreReadProfile.forServer(prefs.gameServer)
        val region = SupportScoreLayout.numberRegion(bounds.region)
        // Preserve the validated ordinary +62 matcher; compact +62/+16 uses a different font.
        val legacyClass62 = evidence.template(
            Images.SupportScore62,
            region.exists(images[Images.SupportScore62], similarity = addedTuning.support.similarity(profile.legacyScoreSimilarity))
        )
        var blockedClass = false
        var blockedGrand = false
        var inconsistentGrand = false
        var clippedEdge = false
        var nullInk = false
        var noGlyphDark = false
        val noGlyphProfiles = mutableListOf<Int>()
        fun inspect(pattern: Pattern, options: TextLineOcrOptions, result: OcrText, profileIndex: Int?) {
            pattern.resize(Size(pattern.width * options.scale, pattern.height * options.scale)).use { scaled ->
                scaled.threshold(options.threshold).use { binary ->
                    binary.fillText().use { filled ->
                        val ink = filled.grayPixels()?.let {
                            SupportScoreInk(it, filled.width, filled.height, binary.grayPixels())
                        }
                        if (ink == null) {
                            nullInk = true
                        } else if (!ink.hasGlyphs) {
                            if (profileIndex != null) noGlyphProfiles.add(profileIndex)
                            else noGlyphDark = true
                        } else if (ink.clippedByEdgeOnly(options.scale)) {
                            clippedEdge = true
                        }
                        if ('/' in result.text) {
                            val tail = grandTail.matchEntire(result.text.filterNot(Char::isWhitespace))
                            val expectedDigits = if (isNormalizedGrandTail416(result.text, profile)) 2 else tail?.groupValues?.get(1)?.length
                            if (ink == null ||
                                (result.confidence >= profile.minOcrConfidence && expectedDigits != null &&
                                    !ink.grandDigitsAgree(expectedDigits))) inconsistentGrand = true
                        }
                    }
                }
            }
        }

        var blocks: SupportScoreBlocks.Result? = null
        var darkRan = false
        val results = region.getPattern("support_class_grand_scores").use { pattern ->
            if (pattern.width * 2 < region.width - 1 || pattern.height * 2 < region.height - 1) emptyList()
            else {
                if (profile.useBlocks) {
                    blocks = pattern.grayPixels()?.let { SupportScoreBlocks.read(it, pattern.width, pattern.height, addedTuning.support) }
                }
                val primary = profile.primaryOcrProfiles.mapIndexed { profileIdx, options ->
                    detect(pattern, options, "primary", profileIdx, evidence).also { inspect(pattern, options, it, profileIdx) }
                }
                val (primaryKept, primaryIgnored) = partitionSlashlessPartials(primary, profile)
                val known = confirmed(primaryKept, profile, primaryIgnored)
                val inconclusive = !(known != null && (known.display == SupportScoreDisplay.Ordinary ||
                    ((!checkClass || known.classScore != null) && (!checkGrand || known.grandScore != null))))
                val runDark = when (profile.darkRetry) {
                    SupportScoreDarkRetry.Never -> false
                    SupportScoreDarkRetry.WhenInconclusive -> inconclusive
                }
                if (!runDark) primary
                else {
                    darkRan = true
                    primary + profile.darkOcrProfiles.mapIndexed { profileIdx, options ->
                        detect(pattern, options, "dark", profileIdx, evidence).also {
                            inspect(pattern, options, it, null)
                        }
                    }
                }
            }
        }
        // A clipped number is not evidence that Grand is absent.
        if (results.isEmpty()) return SupportScores()
        // JP shrinks the entire pair for two-digit Class scores. Reading both tiny fields
        // as one OCR word can lose the slash/plus or produce low confidence even on +56/+16.
        // Independently recover only a requested maximum, with a delimiter-bearing template.
        // Reconcile both sources before returning; neither may override contradictory evidence.
        var differentGrandDigit = false
        fun matches(templates: List<Images>, verifyGrandDigit: Boolean = false) = templates.any { image ->
            val template = images[image]
            val hit = if (!verifyGrandDigit) region.exists(template, similarity = addedTuning.support.similarity(profile.compactFieldSimilarity))
            else {
                val candidates = region.findAll(template, similarity = addedTuning.support.similarity(profile.grandFieldSimilarity))
                if (candidates.isEmpty()) false else {
                    // The common /+1 prefix must not hide a different final digit.
                    val pixels = SupportScoreLayout.grandLastDigit(template.width, template.height)
                    template.crop(pixels).use { digit ->
                        candidates.any { match ->
                            SupportScoreLayout.matchedPixels(match.region, template.width, template.height, pixels)
                                .exists(digit, similarity = addedTuning.support.similarity(profile.grandFieldSimilarity)).also {
                                    if (!it) differentGrandDigit = true
                                }
                        }
                    }
                }
            }
            evidence.template(image, hit)
        }
        val class62 = checkClass && matches(COMPACT_CLASS_TEMPLATES)
        val grandTemplate16 = checkGrand && matches(GRAND_TEMPLATES, verifyGrandDigit = true)
        val (keptResults, ignoredPartials) = partitionSlashlessPartials(results, profile)
        val recognized = confirmed(keptResults, profile, ignoredPartials)?.let {
            if (inconsistentGrand) it.copy(grandScore = null) else it
        }
        val noGlyphExempt = profile.noGlyphNotClippedWithVerifiedGrand &&
            noGlyphProfiles.isNotEmpty() && grandTemplate16 && !differentGrandDigit
        val clipped = nullInk || clippedEdge || noGlyphDark || (noGlyphProfiles.isNotEmpty() && !noGlyphExempt)
        // A width mismatch discards OCR (including the tail fallback), while a complete,
        // final-digit-verified template is independent evidence. Explicit OCR contradictions
        // and range/clipping vetoes below still make the field unknown.
        val grand16 = grandTemplate16 || (checkGrand && !inconsistentGrand && grandTail16(keptResults, profile))
        val compound = blocks?.compound == true || class62 || grand16 || results.any { '/' in it.text }
        val blockClass62 = checkClass && blocks?.class62 == SupportScoreBlocks.Decision.Positive
        val blockGrand16 = checkGrand && blocks?.grand16 == SupportScoreBlocks.Decision.Positive
        val classTemplate = if (compound) class62 else legacyClass62
        val raw = keptResults.mapNotNull { rawParse(it, profile) }
        blockedClass = blockedClass || (!compound && clipped) || invalidClass(keptResults, profile) ||
            ((classTemplate || blockClass62) && raw.any { it.classScore != null && it.classScore != 62 })
        blockedGrand = blockedGrand || (compound && clipped) || invalidGrand(keptResults, profile) ||
            ((grandTemplate16 || blockGrand16) && keptResults.any {
                it.confidence >= profile.minOcrConfidence && !isNormalizedGrandTail416(it.text, profile) &&
                    grandTail.matchEntire(it.text.filterNot(Char::isWhitespace))
                        ?.groupValues?.get(1)?.let { text -> text.toIntOrNull() ?: Int.MAX_VALUE }?.let { value -> value != 16 } == true
            }) || (!grandTemplate16 && differentGrandDigit && (recognized?.grandScore == 16 || blockGrand16))
        // D-2 is independent evidence, never permission to override D-1 conflicts, clipping or ranges.
        // A counted one-digit block or a decisive near-miss vetoes an existing maximum as well.
        val rejectClass62 = blocks?.class62 == SupportScoreBlocks.Decision.Negative
        val rejectGrand16 = blocks?.grand16 == SupportScoreBlocks.Decision.Negative
        blockedClass = blockedClass || (rejectClass62 && (classTemplate || recognized?.classScore == 62)) ||
            (blockClass62 && recognized?.classScore?.let { it != 62 } == true)
        blockedGrand = blockedGrand || (rejectGrand16 && (grand16 || recognized?.grandScore == 16)) ||
            (blockGrand16 && recognized?.grandScore?.let { it != 16 } == true)
        val grandTail416 = keptResults.any { isNormalizedGrandTail416(it.text, profile) }
        evidence?.blocks?.putAll(mapOf(
            "readProfile" to profile.name,
            "darkRan" to darkRan,
            "noGlyphProfiles" to noGlyphProfiles,
            "clippedEdge" to clippedEdge,
            "noGlyphExempt" to noGlyphExempt,
            "noGlyphDark" to noGlyphDark,
            "partialsIgnored" to ignoredPartials.size,
            "grandTail416" to grandTail416,
            "class62" to blocks?.class62?.name, "grand16" to blocks?.grand16?.name,
            "compound" to blocks?.compound, "clipped" to clipped,
            "invalidClass" to invalidClass(keptResults, profile), "invalidGrand" to invalidGrand(keptResults, profile),
            "blockedClass" to blockedClass, "blockedGrand" to blockedGrand,
            "differentGrandDigit" to differentGrandDigit, "inconsistentGrand" to inconsistentGrand
        ))
        return SupportScores(
            if (blockedClass) null else recognized?.classScore ?: if (classTemplate || blockClass62) 62 else null,
            if (blockedGrand) null else recognized?.grandScore ?: if (grand16 || blockGrand16) 16 else null,
            if (compound) SupportScoreDisplay.Compound else recognized?.display ?:
                if (legacyClass62) SupportScoreDisplay.Ordinary else SupportScoreDisplay.Unknown
        )
    }

    private fun detect(
        pattern: Pattern,
        options: TextLineOcrOptions,
        stage: String,
        profile: Int,
        evidence: ReadEvidence?
    ): OcrText {
        val result = ocr.detectTextLine(pattern, options)
        evidence?.ocr?.add(mapOf(
            "stage" to stage,
            "profile" to profile,
            "text" to result.text,
            "confidence" to result.confidence
        ))
        return result
    }

    private fun ReadEvidence?.template(image: Images, hit: Boolean): Boolean {
        this?.templates?.set(image.name, hit)
        return hit
    }

    private fun Region.widened(margin: Int) = Region(
        max(0, x - margin),
        max(0, y - margin),
        width + 2 * margin,
        height + 2 * margin
    )

    private fun timestamp() =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSXXX", Locale.US).format(Date())
}
