package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.prefs.IAddedFeatureTuning
import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.models.*
import io.github.lib_automata.*
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * Reads the battle result's bond screen. Each gain column crop and the level-up popup's level crop is first given
 * to the Rust engine ([BondEngine]); a value from it is that crop's value for the frame. Whenever the engine gives
 * none, the crop is read exactly as without an engine (the profiles, the fallbacks, the majority); the two are
 * never mixed within a crop (design 0026, D-1). Every guard after the read is unchanged: MAX by template, the
 * column base cross-check (an engine column takes part with its text as its one piece of evidence), and in
 * [BondTracker] the frame schedule. A column the engine answered Blank (nothing in the crop) is not read by
 * Tesseract either: it is reported with [BLANK_REASON] and left to the tracker, which takes it as an empty column
 * when two reads of it are blank.
 */
@ScriptScope
class BondReader @Inject constructor(api: IFgoAutomataApi, private val ocr: OcrService,
    private val addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default,
    private val engine: BondEngine = NoBondEngine,
    private val recorder: BondEngineRecorder = BondEngineRecorder.off(api),
) : IFgoAutomataApi by api {
    companion object {
        /** The reason of a column the engine answered. */
        const val ENGINE_REASON = "engine"

        /** The reason of a column whose crop was too small to read: no engine or Tesseract read happened for it. */
        const val CLIPPED_REASON = "crop clipped"

        /** The reason of a column the engine found empty; Tesseract is not asked for such a crop. */
        const val BLANK_REASON = "blank"

        const val TEXT_CONFIDENCE = 85
        const val VOTE_CONFIDENCE = 60
        const val IMAGE_SIMILARITY = 0.85
        val IMAGE_SCALES = listOf(0.9, 0.95, 1.0, 1.05, 1.1)
        val GAIN_PROFILES = listOf(3, 4, 6).flatMap { scale ->
            // Higher binary thresholds erase the thin interior of the KR digit 9.
            listOf(0, 80).map { threshold ->
                TextLineOcrOptions(scale = scale, threshold = threshold / 255.0, invert = true,
                    rawGrayscale = threshold == 0, padding = 12, allowedCharacters = "+(),0123456789 ")
            }
        }
        val JP_GAIN_PROFILES = GAIN_PROFILES + listOf(3, 4, 6).flatMap { scale ->
            listOf(110, 140).map { threshold ->
                GAIN_PROFILES.first().copy(scale = scale, threshold = threshold / 255.0, rawGrayscale = false)
            }
        }
        // Only retry inconclusive lines. Widening thin glyphs helps long bonuses and downscaled captures.
        val GAIN_FALLBACK_PROFILES = listOf(3, 4, 6).flatMap { scale ->
            listOf(0, 80, 110).map { threshold ->
                GAIN_PROFILES.first().copy(scale = scale, threshold = threshold / 255.0,
                    rawGrayscale = threshold == 0, horizontalScale = 1.4)
            }
        }
        // Compact rendering separates the JP parenthesis/plus glyphs that wide retries can merge.
        // Use it only after both existing passes fail, and retain all earlier conflict evidence.
        val GAIN_COMPACT_PROFILES = listOf(0, 60, 140).map { threshold ->
            GAIN_PROFILES.first().copy(scale = 2, threshold = threshold / 255.0,
                rawGrayscale = threshold == 0, horizontalScale = 0.8)
        }
        val LEVEL_PROFILES = JP_GAIN_PROFILES.filter { it.scale != 6 }.map { it.copy(allowedCharacters = "0123456789 ") }
        private val gain = Regex("""\+?(\d{1,3}(?:,\d{3})*|\d+)\(\+?(\d{1,3}(?:,\d{3})*|\d+)\)""")

        fun parseGain(text: String): BondValue.Gain? {
            val match = gain.matchEntire(text.replace(Regex("""\s+"""), "")) ?: return null
            val base = match.groupValues[1].replace(",", "").toIntOrNull() ?: return null
            val bonus = match.groupValues[2].replace(",", "").toIntOrNull() ?: return null
            // A complete pair is mandatory. Never join unrelated numbers from the NEXT row.
            return BondValue.Gain(base, bonus)
        }

        internal fun readGain(profiles: List<TextLineOcrOptions>, read: (TextLineOcrOptions) -> OcrText): BondValue.Gain? {
            val readings = profiles.map(read)
            // Retain primary evidence through every consensus retry and the majority fallback.
            confirmedGain(readings)?.let { return it }
            val widened = readings + GAIN_FALLBACK_PROFILES.map(read)
            confirmedGain(widened)?.let { return it }
            val all = widened + GAIN_COMPACT_PROFILES.map(read)
            return confirmedGain(all) ?: majorityGain(all)
        }

        internal fun readLevel(read: (TextLineOcrOptions) -> OcrText): Int? {
            val readings = LEVEL_PROFILES.map(read)
            val fallback = LEVEL_PROFILES.map { it.copy(horizontalScale = GAIN_FALLBACK_PROFILES.first().horizontalScale) }
            return confirmedLevel(readings) ?: confirmedLevel(readings + fallback.map(read))
        }

        /** 720p bright digit extent; require vertical strokes rather than a line or an empty crop. */
        internal fun digitWidth(pixels: ByteArray?, width: Int, height: Int): Int? {
            if (pixels == null || width <= 0 || height <= 0 || pixels.size != width * height) return null
            fun bright(x: Int, y: Int) = (pixels[y * width + x].toInt() and 255) >= 180
            val columns = (0 until width).filter { x -> (0 until height).count { y -> bright(x, y) } >= 3 }
            val rows = (0 until height).filter { y -> (0 until width).count { x -> bright(x, y) } >= 3 }
            if (columns.isEmpty() || rows.isEmpty() || rows.last() - rows.first() + 1 !in 24..53) return null
            return columns.last() - columns.first() + 1
        }

        // Fixtures: one digit 21px; two digits 41..64px. Leave 27..35 undecided.
        internal fun widthAtLeastTen(width: Int?): Boolean? = when (width) {
            in 10..26 -> false
            in 36..80 -> true
            else -> null
        }

        fun confirmedGain(readings: List<OcrText>): BondValue.Gain? = consensus(readings, ::parseGain)
        internal fun majorityGain(readings: List<OcrText>, base: Int? = null): BondValue.Gain? {
            val votes = readings.filter { it.confidence >= VOTE_CONFIDENCE }.mapNotNull { reading ->
                parseGain(reading.text)?.takeIf { base == null || it.base == base }?.let { it to reading.confidence }
            }.groupBy({ it.first }, { it.second }).entries.sortedByDescending { it.value.size }
            val winner = votes.firstOrNull() ?: return null
            val runnerUp = votes.getOrNull(1)?.value?.size ?: 0
            return winner.key.takeIf {
                winner.value.size >= 3 && winner.value.any { it >= TEXT_CONFIDENCE } &&
                    winner.value.size - runnerUp >= 2 && runnerUp * 2 <= winner.value.size
            }
        }

        /** Third path only: all >=60 candidates agree, with six votes and independent same-frame base evidence. */
        internal fun unanimousGain(readings: List<OcrText>, base: Int): BondValue.Gain? {
            val candidates = readings.filter { it.confidence >= VOTE_CONFIDENCE }
            if (candidates.size < 6) return null
            val values = candidates.map { parseGain(it.text) ?: return null }
            return values.distinct().singleOrNull()?.takeIf { it.base == base }
        }

        /** Use a snapshot so column order cannot create its own corroborating evidence. */
        internal fun crossCheck(columns: List<ColumnReading>): List<ColumnReading> = columns.map { column ->
            if (column.candidates.isEmpty()) return@map column
            val bases = columns.filter { it.column != column.column }.mapNotNull { (it.value as? BondValue.Gain)?.base }
                .groupingBy { it }.eachCount().filterValues { it >= 2 }.keys
            val base = bases.singleOrNull()
            if (bases.size > 1) column.copy(value = BondValue.Unknown, reason = "conflicting column bases")
            else if (base == null) column
            else {
                val conflict = column.candidates.any {
                    it.confidence >= VOTE_CONFIDENCE && parseGain(it.text)?.let { gain -> gain.base != base } == true
                }
                if ((column.value as? BondValue.Gain)?.base == base && column.reason == "consensus") column
                else if (!conflict) {
                    val gain = if (column.value == BondValue.Unknown && confirmedGain(column.candidates) == null &&
                        majorityGain(column.candidates) == null) unanimousGain(column.candidates, base) else null
                    if (gain == null) column else column.copy(value = gain, reason = "unanimous+base")
                }
                else {
                    val gain = majorityGain(column.candidates, base)
                    column.copy(value = gain ?: BondValue.Unknown,
                        reason = if (gain == null) "base conflict" else "majority+base")
                }
            }
        }
        fun confirmedLevel(readings: List<OcrText>): Int? = consensus(readings) { text ->
            text.trim().takeIf { it.matches(Regex("[0-9]{1,2}")) }?.toIntOrNull()?.takeIf { it in 1..99 }
        }
        private fun <T> consensus(readings: List<OcrText>, parse: (String) -> T?): T? {
            val values = readings.filter { it.confidence >= TEXT_CONFIDENCE }.mapNotNull { parse(it.text) }
            return values.distinct().singleOrNull()?.takeIf { values.size >= 2 }
        }
    }

    /** Evidence from exactly the last frame, including every OCR profile actually used. */
    data class ColumnReading(val column: Int, val value: BondValue, val candidates: List<OcrText>, val reason: String?) {
        fun compact(): String = "c${column + 1}=$value" + (reason?.let { "($it)" } ?: "") +
            candidates.groupingBy { "${it.text.trim().replace(Regex("\\s+"), " ")}@${it.confidence}" }
                .eachCount().entries.joinToString(prefix = if (reason == ENGINE_REASON) " engine=[" else " ocr=[", postfix = "]") {
                    (text, count) -> "$text*$count"
                }
    }
    var lastColumns: List<ColumnReading> = emptyList()
        private set

    /** Whether the last popup frame's level is the engine's, after the digit-width check (device QA reads it). */
    var lastLevelByEngine: Boolean = false
        private set

    private fun matches(region: Region, image: Images): List<Match> {
        val template = images[image]
        return IMAGE_SCALES.flatMap { scale ->
            if (scale == 1.0) region.findAll(template, addedTuning.bond.similarity(IMAGE_SIMILARITY))
            else template.resize(Size((template.width * scale).toInt(), (template.height * scale).toInt())).use {
                region.findAll(it, addedTuning.bond.similarity(IMAGE_SIMILARITY))
            }
        }
    }

    /** Cheap detector; OCR and mutable bookkeeping only run in the handler. */
    fun isScreen(): Boolean = matches(locations.bond.popupTitle, Images.BondPopupTitle).isNotEmpty() ||
        matches(locations.bond.resultTitle, Images.BondResultTitle).isNotEmpty()

    /** The engine's value of [crop], or null when it gave none or was not asked (an unavailable engine is not). */
    private fun engineRead(crop: Pattern, kind: BondCrop): Pair<EngineBond?, String?> {
        val why = engine.unavailableReason
        return (if (why == null) engine.readBond(crop, kind) else null) to why
    }

    /** All text and image evidence belongs to this one frame. Never reuse across a click. */
    /**
     * [only] limits a result frame to those columns (0..4); the others are not read and show [BondValue.Unknown], and
     * [lastColumns] lists the columns read. [settled] holds the gains already accepted for the other columns: they
     * take part in the base cross-check as evidence but are not read again.
     */
    fun read(
        readGains: Boolean = true,
        only: Set<Int>? = null,
        settled: Map<Int, BondValue> = emptyMap(),
    ): BondFrame = useSameSnapIn {
        lastColumns = emptyList()
        lastLevelByEngine = false
        if (matches(locations.bond.popupTitle, Images.BondPopupTitle).isNotEmpty()) {
            val arrow = matches(locations.bond.popupArrow, Images.Bond).maxByOrNull { it.score }
            var atLeastTen: Boolean? = null
            val level = arrow?.let { match ->
                val region = locations.bond.reachedLevel(match.region)
                number(region) { pattern ->
                    val started = System.nanoTime()
                    val (engineRead, why) = engineRead(pattern, BondCrop.Level)
                    // The engine's level must agree with the digit-width rule on the same crop: a one-digit level
                    // where the width says two digits (or the reverse) is a cut or misplaced read (#788).
                    // Measured at most once, and only for an engine level to check or a level still unknown.
                    val width by lazy(LazyThreadSafetyMode.NONE) {
                        widthAtLeastTen(digitWidth(pattern.grayPixels(), pattern.width, pattern.height))
                    }
                    val engineLevel = (engineRead?.field as? EngineBondField.Level)?.level
                        ?.takeIf { width == null || width == (it >= 10) }
                    val tesseract = mutableListOf<OcrText>()
                    lastLevelByEngine = engineLevel != null
                    val level = engineLevel ?: readLevel { ocr.detectTextLine(pattern, it).also(tesseract::add) }
                    if (recorder.enabled) {
                        recorder.record(BondCrop.Level, null, region, pattern, engineRead, why,
                            tesseract.takeIf { engineLevel == null }, level?.toString(), engineLevel != null, started)
                    }
                    atLeastTen = level?.let { it >= 10 } ?: width
                    level
                }
            }
            val columns = (0..4).filter { matches(locations.bond.levelUpMarker(it), Images.BondLevelUpMarker).isNotEmpty() }
            return@useSameSnapIn BondFrame.LevelUp(level, columns.singleOrNull(), atLeastTen)
        }
        if (matches(locations.bond.resultTitle, Images.BondResultTitle).isEmpty()) return@useSameSnapIn BondFrame.Other
        val readIndexes = (0..4).filter { only == null || it in only }
        val columns = readIndexes.map { index ->
            val candidates = mutableListOf<OcrText>()
            var reason: String? = null
            var answeredByEngine = false
            var blankByEngine = false
            val value = if (matches(locations.bond.gain(index), Images.BondMax).isNotEmpty()) BondValue.Max
            else if (readGains) number(locations.bond.gainText(index)) { pattern ->
                val started = System.nanoTime()
                val (engineRead, why) = engineRead(pattern, BondCrop.Gain)
                val engineGain = (engineRead?.field as? EngineBondField.Gain)?.let { BondValue.Gain(it.base, it.bonus) }
                val gain = if (engineGain != null) {
                    // The engine's text is the column's one piece of evidence, so the base cross-check judges it
                    // as it judges a Tesseract read.
                    candidates += OcrText(engineRead.text, ((engineRead.confidence ?: 0f) * 100).roundToInt())
                    answeredByEngine = true
                    engineGain
                } else if ((engineRead?.field as? EngineBondField.Unknown)?.reason == EngineBondUnknownReason.Blank) {
                    // An empty column has nothing for Tesseract to read; it costs seconds to find that out.
                    blankByEngine = true
                    null
                } else {
                    readGain(if (prefs.gameServer is GameServer.Kr) GAIN_PROFILES else JP_GAIN_PROFILES) {
                        ocr.detectTextLine(pattern, it).also(candidates::add)
                    }
                }
                if (recorder.enabled) {
                    recorder.record(BondCrop.Gain, index, locations.bond.gainText(index), pattern, engineRead, why,
                        candidates.takeUnless { answeredByEngine || blankByEngine }, gain?.let { "${it.base}(${it.bonus})" },
                        answeredByEngine, started)
                }
                gain
            } ?: BondValue.Unknown.also {
                reason = if (blankByEngine) BLANK_REASON
                    else if (candidates.isEmpty()) CLIPPED_REASON else "OCR consensus failed"
            }
            else BondValue.Unknown.also { reason = "gain reading disabled" }
            if (value is BondValue.Gain) reason = when {
                answeredByEngine -> ENGINE_REASON
                confirmedGain(candidates) == value -> "consensus"
                else -> "majority"
            }
            ColumnReading(index, value, candidates, reason)
        }
        val anchors = settled.filterKeys { it !in readIndexes }
            .map { (index, value) -> ColumnReading(index, value, emptyList(), "settled") }
        lastColumns = crossCheck(columns + anchors).filter { it.column in readIndexes }.sortedBy { it.column }
        BondFrame.Normal((0..4).map { index -> lastColumns.firstOrNull { it.column == index }?.value ?: BondValue.Unknown })
    }

    private fun <T> number(region: Region, read: (Pattern) -> T?): T? =
        region.getPattern("bond_text").use { pattern ->
            if (pattern.width * 2 < region.width - 2 || pattern.height * 2 < region.height - 2) null
            else read(pattern)
        }
}
