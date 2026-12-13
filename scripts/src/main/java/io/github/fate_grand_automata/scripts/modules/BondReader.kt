package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.models.BondFrame
import io.github.fate_grand_automata.scripts.models.BondValue
import io.github.fate_grand_automata.scripts.prefs.IAddedFeatureTuning
import io.github.lib_automata.Match
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.Size
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject

@ScriptScope
class BondReader @Inject constructor(
    api: IFgoAutomataApi,
    private val addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default,
    private val engine: BondEngine = NoBondEngine,
    private val recorder: BondEngineRecorder = BondEngineRecorder.off(api),
) : IFgoAutomataApi by api {
    companion object {
        const val ENGINE_REASON = "engine"

        const val CLIPPED_REASON = "crop clipped"

        const val BLANK_REASON = "blank"

        const val BASE_CONFLICT_REASON = "base conflict"

        const val CONFLICTING_BASES_REASON = "conflicting column bases"

        const val LEVEL_WIDTH_REASON = "digit width disagrees" // #788

        const val IMAGE_SIMILARITY = 0.85
        val IMAGE_SCALES = listOf(0.9, 0.95, 1.0, 1.05, 1.1)

        internal fun digitWidth(pixels: ByteArray?, width: Int, height: Int): Int? {
            if (pixels == null || width <= 0 || height <= 0 || pixels.size != width * height) return null
            fun bright(x: Int, y: Int) = (pixels[y * width + x].toInt() and 255) >= 180
            val columns = (0 until width).filter { x -> (0 until height).count { y -> bright(x, y) } >= 3 }
            val rows = (0 until height).filter { y -> (0 until width).count { x -> bright(x, y) } >= 3 }
            if (columns.isEmpty() || rows.isEmpty() || rows.last() - rows.first() + 1 !in 24..53) return null
            return columns.last() - columns.first() + 1
        }

        internal fun widthAtLeastTen(width: Int?): Boolean? = when (width) {
            in 10..26 -> false
            in 36..80 -> true
            else -> null
        }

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

    data class ColumnReading(val column: Int, val value: BondValue, val text: String?, val reason: String?) {
        fun compact(): String = "c${column + 1}=$value" + (reason?.let { "($it)" } ?: "") +
            (text?.let { " engine='$it'" } ?: "")
    }
    var lastColumns: List<ColumnReading> = emptyList()
        private set

    var lastLevelByEngine: Boolean = false
        private set

    var lastLevelUnknownReason: String? = null
        private set

    private fun matches(region: Region, image: Images): List<Match> {
        val template = images[image]
        return IMAGE_SCALES.flatMap { scale ->
            if (scale == 1.0) {
                region.findAll(template, addedTuning.bond.similarity(IMAGE_SIMILARITY))
            } else {
                template.resize(Size((template.width * scale).toInt(), (template.height * scale).toInt())).use {
                    region.findAll(it, addedTuning.bond.similarity(IMAGE_SIMILARITY))
                }
            }
        }
    }

    private fun popupArrow(): Match? = matches(locations.bond.popupArrow, Images.Bond).maxByOrNull { it.score }

    fun isPopup(): Boolean = popupArrow() != null

    fun isScreen(): Boolean = isPopup() ||
        matches(locations.bond.resultTitle, Images.BondResultTitle).isNotEmpty()

    private fun engineRead(crop: Pattern, kind: BondCrop): Pair<EngineBond?, String?> {
        val why = engine.unavailableReason
        return (if (why == null) engine.readBond(crop, kind) else null) to why
    }

    private fun unknownReason(read: EngineBond?, why: String?): String = if (read == null) {
        EngineUnknownReason.unavailable(checkNotNull(why))
    } else {
        EngineUnknownReason.refused((read.field as EngineBondField.Unknown).reason, read.text, read.detail)
    }

    fun read(readGains: Boolean = true, only: Set<Int>? = null, settled: Map<Int, BondValue> = emptyMap()): BondFrame =
        useSameSnapIn {
            lastColumns = emptyList()
            lastLevelByEngine = false
            lastLevelUnknownReason = null
            val arrow = popupArrow()
            if (arrow != null) {
                var atLeastTen: Boolean? = null
                val level = arrow.let { match ->
                    val region = locations.bond.reachedLevel(match.region)
                    number(region) { pattern ->
                        val started = System.nanoTime()
                        val (engineRead, why) = engineRead(pattern, BondCrop.Level)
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
                            recorder.record(
                                BondCrop.Level, null, region, pattern, engineRead, why,
                                level?.toString(), lastLevelUnknownReason, started,
                            )
                        }
                        atLeastTen = level?.let { it >= 10 } ?: width
                        level
                    }
                }
                if (level == null && lastLevelUnknownReason == null) {
                    lastLevelUnknownReason = CLIPPED_REASON
                }
                val columns =
                    (0..4).filter { matches(locations.bond.levelUpMarker(it), Images.BondLevelUpMarker).isNotEmpty() }
                return@useSameSnapIn BondFrame.LevelUp(level, columns.singleOrNull(), atLeastTen)
            }
            if (matches(
                    locations.bond.resultTitle,
                    Images.BondResultTitle,
                ).isEmpty()
            ) {
                return@useSameSnapIn BondFrame.Other
            }
            val readIndexes = (0..4).filter { only == null || it in only }
            val records = mutableListOf<GainRecord>()
            try {
                val columns = readIndexes.map { index ->
                    var text: String? = null
                    var reason: String? = null
                    val value = if (matches(locations.bond.gain(index), Images.BondMax).isNotEmpty()) {
                        BondValue.Max
                    } else if (!readGains) {
                        BondValue.Unknown.also { reason = "gain reading disabled" }
                    } else if (!recorder.enabled && engine.unavailableReason != null) {
                        BondValue.Unknown.also {
                            reason = EngineUnknownReason.unavailable(checkNotNull(engine.unavailableReason))
                        }
                    } else {
                        val region = locations.bond.gainText(index)
                        val pattern = cut(region)
                        if (pattern == null) {
                            BondValue.Unknown.also { reason = CLIPPED_REASON }
                        } else {
                            val record =
                                if (recorder.enabled) GainRecord(index, region, pattern, System.nanoTime()) else null
                            try {
                                val (engineRead, asked) = engineRead(pattern, BondCrop.Gain)
                                record?.read = engineRead
                                record?.why = asked
                                val gain =
                                    (engineRead?.field as? EngineBondField.Gain)?.let {
                                        BondValue.Gain(it.base, it.bonus)
                                    }
                                reason = when {
                                    gain != null -> ENGINE_REASON

                                    (
                                        engineRead?.field as? EngineBondField.Unknown
                                        )?.reason == EngineBondUnknownReason.Blank ->
                                        BLANK_REASON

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
                    recorder.record(
                        BondCrop.Gain, record.column, record.region, record.crop, record.read, record.why,
                        gain?.let { "${it.base}(${it.bonus})" }, column.reason.takeIf { gain == null }, record.started,
                    )
                }
            } finally {
                records.forEach { it.crop.close() }
            }
            BondFrame.Normal(
                (0..4).map { index -> lastColumns.firstOrNull { it.column == index }?.value ?: BondValue.Unknown },
            )
        }

    private class GainRecord(val column: Int, val region: Region, val crop: Pattern, val started: Long) {
        var read: EngineBond? = null
        var why: String? = null
    }

    private fun cut(region: Region): Pattern? {
        val pattern = region.getPattern("bond_text")
        if (pattern.width * 2 < region.width - 2 || pattern.height * 2 < region.height - 2) {
            pattern.close()
            return null
        }
        return pattern
    }

    private fun <T> number(region: Region, read: (Pattern) -> T?): T? = region.getPattern("bond_text").use { pattern ->
        if (pattern.width * 2 < region.width - 2 || pattern.height * 2 < region.height - 2) {
            null
        } else {
            read(pattern)
        }
    }
}
