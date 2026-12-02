package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.prefs.IAddedFeatureTuning
import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.models.*
import io.github.lib_automata.*
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject

/**
 * Reads the battle result's bond screen. Each gain column crop and the level-up popup's level crop is read by the
 * Rust engine ([BondEngine]) alone (issue #811 step 3b; owner, 2026-12-02). A crop the engine refuses, or an engine
 * that cannot read, leaves that column (or the level) unknown, with the engine's reason in [ColumnReading.reason]
 * (or [lastLevelUnknownReason]); nothing else fills it. Every guard after the read is unchanged: MAX by template,
 * the column base cross-check, the level's digit-width check, and in [BondTracker] the frame schedule. A column the
 * engine answered Blank is reported with [BLANK_REASON] and left to the tracker, which takes it as an empty column
 * when two reads of it are blank.
 */
@ScriptScope
class BondReader @Inject constructor(api: IFgoAutomataApi,
    private val addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default,
    private val engine: BondEngine = NoBondEngine,
    private val recorder: BondEngineRecorder = BondEngineRecorder.off(api),
) : IFgoAutomataApi by api {
    companion object {
        /** The reason of a column the engine answered. */
        const val ENGINE_REASON = "engine"

        /** The reason of a column whose crop was too small to read: the engine was not asked for it. */
        const val CLIPPED_REASON = "crop clipped"

        /** The reason of a column the engine found empty. */
        const val BLANK_REASON = "blank"

        /** The reason of an engine gain whose base two other columns contradict. */
        const val BASE_CONFLICT_REASON = "base conflict"

        /** The reason of an engine gain while the other columns agree on two different bases. */
        const val CONFLICTING_BASES_REASON = "conflicting column bases"

        /** The reason of an engine level that the digit-width rule contradicts (#788). */
        const val LEVEL_WIDTH_REASON = "digit width disagrees"

        const val IMAGE_SIMILARITY = 0.85
        val IMAGE_SCALES = listOf(0.9, 0.95, 1.0, 1.05, 1.1)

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

        /**
         * An engine gain whose base differs from a base two other columns share is unknown, and so is every engine
         * gain while the other columns hold two such bases: every column of one result shows the same base. A
         * snapshot is judged, so column order cannot create its own corroborating evidence. Columns that are not
         * engine gains (MAX, unknown, the tracker's settled gains) are evidence only.
         */
        internal fun crossCheck(columns: List<ColumnReading>): List<ColumnReading> = columns.map { column ->
            val gain = column.value as? BondValue.Gain
            if (gain == null || column.reason != ENGINE_REASON) return@map column
            val bases = columns.filter { it.column != column.column }.mapNotNull { (it.value as? BondValue.Gain)?.base }
                .groupingBy { it }.eachCount().filterValues { it >= 2 }.keys
            when {
                bases.size > 1 -> column.copy(value = BondValue.Unknown, reason = CONFLICTING_BASES_REASON)
                bases.singleOrNull()?.let { it != gain.base } == true ->
                    column.copy(value = BondValue.Unknown, reason = BASE_CONFLICT_REASON)
                else -> column
            }
        }
    }

    /**
     * One column of exactly the last frame: its value, the reason (the engine's for an unknown) and [text], the
     * engine's text of a gain it read, for the log.
     */
    data class ColumnReading(val column: Int, val value: BondValue, val text: String?, val reason: String?) {
        fun compact(): String = "c${column + 1}=$value" + (reason?.let { "($it)" } ?: "") +
            (text?.let { " engine='$it'" } ?: "")
    }
    var lastColumns: List<ColumnReading> = emptyList()
        private set

    /** Whether the last popup frame's level is the engine's, after the digit-width check (device QA reads it). */
    var lastLevelByEngine: Boolean = false
        private set

    /** Why the last popup frame has no level, null when it has one or the frame was no popup (for the log). */
    var lastLevelUnknownReason: String? = null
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

    /** Cheap detector; the engine reads and mutable bookkeeping only run in the handler. */
    fun isScreen(): Boolean = matches(locations.bond.popupTitle, Images.BondPopupTitle).isNotEmpty() ||
        matches(locations.bond.resultTitle, Images.BondResultTitle).isNotEmpty()

    /** The engine's read of [crop], or null with the reason it was not asked (an unavailable engine is not). */
    private fun engineRead(crop: Pattern, kind: BondCrop): Pair<EngineBond?, String?> {
        val why = engine.unavailableReason
        return (if (why == null) engine.readBond(crop, kind) else null) to why
    }

    private fun unknownReason(read: EngineBond?, why: String?): String =
        if (read == null) EngineUnknownReason.unavailable(checkNotNull(why))
        else EngineUnknownReason.refused((read.field as EngineBondField.Unknown).reason, read.text, read.detail)

    /**
     * All text and image evidence belongs to this one frame. Never reuse across a click. [only] limits a result frame
     * to those columns (0..4); the others are not read and show [BondValue.Unknown], and [lastColumns] lists the
     * columns read. [settled] holds the gains already accepted for the other columns: they
     * take part in the base cross-check as evidence but are not read again.
     */
    fun read(
        readGains: Boolean = true,
        only: Set<Int>? = null,
        settled: Map<Int, BondValue> = emptyMap(),
    ): BondFrame = useSameSnapIn {
        lastColumns = emptyList()
        lastLevelByEngine = false
        lastLevelUnknownReason = null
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
                    // The width is not OCR: without a level it still says whether the level is 10 or more for the
                    // MAX stop, which needs two frames to agree on it (BondTracker).
                    val width = widthAtLeastTen(digitWidth(pattern.grayPixels(), pattern.width, pattern.height))
                    val engineValue = (engineRead?.field as? EngineBondField.Level)?.level
                    val level = engineValue?.takeIf { width == null || width == (it >= 10) }
                    lastLevelByEngine = level != null
                    lastLevelUnknownReason = when {
                        level != null -> null
                        engineValue != null -> "$LEVEL_WIDTH_REASON (engine $engineValue, width atLeastTen=$width)"
                        else -> unknownReason(engineRead, why)
                    }
                    if (recorder.enabled) {
                        recorder.record(BondCrop.Level, null, region, pattern, engineRead, why,
                            level?.toString(), lastLevelUnknownReason, started)
                    }
                    atLeastTen = level?.let { it >= 10 } ?: width
                    level
                }
            }
            if (level == null && lastLevelUnknownReason == null) {
                lastLevelUnknownReason = if (arrow == null) "no level arrow" else CLIPPED_REASON
            }
            val columns = (0..4).filter { matches(locations.bond.levelUpMarker(it), Images.BondLevelUpMarker).isNotEmpty() }
            return@useSameSnapIn BondFrame.LevelUp(level, columns.singleOrNull(), atLeastTen)
        }
        if (matches(locations.bond.resultTitle, Images.BondResultTitle).isEmpty()) return@useSameSnapIn BondFrame.Other
        val readIndexes = (0..4).filter { only == null || it in only }
        // With diagnostics on, each gain crop stays open until the cross-check has given the column its final verdict.
        val records = mutableListOf<GainRecord>()
        try {
            val columns = readIndexes.map { index ->
                var text: String? = null
                var reason: String? = null
                val value = if (matches(locations.bond.gain(index), Images.BondMax).isNotEmpty()) BondValue.Max
                else if (!readGains) BondValue.Unknown.also { reason = "gain reading disabled" }
                // An engine that cannot read gets no crop, unless diagnostics record the read.
                else if (!recorder.enabled && engine.unavailableReason != null) {
                    BondValue.Unknown.also { reason = EngineUnknownReason.unavailable(checkNotNull(engine.unavailableReason)) }
                } else {
                    val region = locations.bond.gainText(index)
                    val pattern = cut(region)
                    if (pattern == null) BondValue.Unknown.also { reason = CLIPPED_REASON }
                    else {
                        val record = if (recorder.enabled) GainRecord(index, region, pattern, System.nanoTime()) else null
                        try {
                            val (engineRead, asked) = engineRead(pattern, BondCrop.Gain)
                            record?.read = engineRead
                            record?.why = asked
                            val gain = (engineRead?.field as? EngineBondField.Gain)?.let { BondValue.Gain(it.base, it.bonus) }
                            reason = when {
                                gain != null -> ENGINE_REASON
                                (engineRead?.field as? EngineBondField.Unknown)?.reason == EngineBondUnknownReason.Blank -> BLANK_REASON
                                else -> unknownReason(engineRead, asked)
                            }
                            if (gain != null) text = engineRead?.text
                            gain ?: BondValue.Unknown
                        } finally {
                            if (record == null) pattern.close() else records += record
                        }
                    }
                }
                ColumnReading(index, value, text, reason)
            }
            val anchors = settled.filterKeys { it !in readIndexes }
                .map { (index, value) -> ColumnReading(index, value, null, "settled") }
            lastColumns = crossCheck(columns + anchors).filter { it.column in readIndexes }.sortedBy { it.column }
            for (record in records) {
                val column = lastColumns.first { it.column == record.column }
                val gain = column.value as? BondValue.Gain
                recorder.record(BondCrop.Gain, record.column, record.region, record.crop, record.read, record.why,
                    gain?.let { "${it.base}(${it.bonus})" }, column.reason.takeIf { gain == null }, record.started)
            }
        } finally {
            records.forEach { it.crop.close() }
        }
        BondFrame.Normal((0..4).map { index -> lastColumns.firstOrNull { it.column == index }?.value ?: BondValue.Unknown })
    }

    private class GainRecord(val column: Int, val region: Region, val crop: Pattern, val started: Long) {
        var read: EngineBond? = null
        var why: String? = null
    }

    /** The crop of [region], or null (and closed) when the screen cut it too small to read. */
    private fun cut(region: Region): Pattern? {
        val pattern = region.getPattern("bond_text")
        if (pattern.width * 2 < region.width - 2 || pattern.height * 2 < region.height - 2) {
            pattern.close()
            return null
        }
        return pattern
    }

    private fun <T> number(region: Region, read: (Pattern) -> T?): T? =
        region.getPattern("bond_text").use { pattern ->
            if (pattern.width * 2 < region.width - 2 || pattern.height * 2 < region.height - 2) null
            else read(pattern)
        }
}
