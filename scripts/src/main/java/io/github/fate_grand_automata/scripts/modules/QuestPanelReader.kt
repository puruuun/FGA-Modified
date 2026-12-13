package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.QuestPanelAnchor
import io.github.fate_grand_automata.scripts.locations.QuestPanelLocations
import io.github.fate_grand_automata.scripts.prefs.IAddedFeatureTuning
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * What the uppermost panel of a spot shows. [nameCells] is the quest name's ink width in full-width glyph cells.
 * [rawNames] is the engine's one reading of the name band, for the log; [spotText] and [rawSpots] come from the
 * enlarged spot ribbon (D-29).
 */
data class QuestPanel(
    val free: Boolean,
    val ap: Int?,
    val nameCells: Double?,
    val nameWidthPx: Int?,
    val nameText: String? = null,
    val rawNames: List<OcrText> = emptyList(),
    val spotText: String? = null,
    val rawSpots: List<OcrText> = emptyList(),
    /**
     * D-37: the tapped spot has two or more free quests and a name was read. The engine maps among every regional
     * name, the spot's own quests included, so its name can be outside them, which then matches nothing.
     */
    val nameBySpot: Boolean = false,
)

/** The enlarged spot ribbon read once per frame: the canonical spot name (normalized) or null, and the engine's one reading. */
data class SpotReading(val text: String?, val raw: List<OcrText>)

sealed class PanelVerdict {
    data object Match : PanelVerdict()
    data object NoPanel : PanelVerdict()
    data object NotFree : PanelVerdict()
    data class ApUnreadable(val expected: Int) : PanelVerdict()
    data class ApMismatch(val read: Int, val expected: Int) : PanelVerdict()
    data class NameMismatch(val cells: Double, val expected: Double) : PanelVerdict()
}

/**
 * Reads the Free Quest emblem, AP and actual JP/KR name text. Glyph widths ([QuestPanel.nameCells]) are a preliminary
 * signal; production navigation requires the exact normalized name from the engine.
 *
 * The anchored panel's AP, and on JP and KR its name and the spot ribbon, are read by the Rust engine ([WeeklyEngine])
 * and by nothing else (issue #811 step 3d). An AP from it is the panel's AP; a name or spot text counts only when
 * [QuestPanelMatch.engineCatalogueMatch] maps it onto exactly one catalogue entry. A plain refusal, or a text that maps
 * onto nothing, gives no value, and the verdicts treat that as an unread value: the AP is only logged (nothing
 * compares it and [QuestPanelMatch.verdict] never returns [PanelVerdict.ApUnreadable]), no name or spot means no match, so the panel is never tapped on a guess. Names and
 * spots go to the engine on JP ([GameServer.Jp], [WeeklyCrop.Name] and [WeeklyCrop.Spot]) and on KR ([GameServer.Kr],
 * [WeeklyCrop.KrName] and [WeeklyCrop.KrSpot], read by the Korean recogniser the engine loads for them, issue #795),
 * the servers the catalogue rule was measured on; on any other server they read as no value. An engine that is gone,
 * or a Korean recogniser that failed, ends the route through the route's engine ([RunEndingWeeklyEngine]), not here.
 * [endRoute] unloads the Korean recogniser when the route ends.
 */
class QuestPanelReader @Inject constructor(
    api: IFgoAutomataApi,
    private val loc: QuestPanelLocations,
    private val addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default,
    private val engine: WeeklyEngine = NoWeeklyEngine,
    private val recorder: WeeklyEngineRecorder = WeeklyEngineRecorder.off(api),
) : IFgoAutomataApi by api {
    companion object {
        const val FREE_SIMILARITY = 0.75
    }

    private fun label(): Pattern? = runCatching { images[Images.FreeQuestLabel] }.getOrNull()

    /** The engine's read of [crop], or null when it is unavailable for [kind] (it is then not asked), with the reason. */
    private fun engineRead(crop: Pattern, kind: WeeklyCrop): Pair<EngineWeekly?, String?> {
        val why = engine.unavailableReason(kind)
        return (if (why == null) engine.readWeekly(crop, kind) else null) to why
    }

    /**
     * The engine's kind for a name ([WeeklyCrop.Name]) or spot ([WeeklyCrop.Spot]) crop on [server], or null where
     * names and spots are not given to the engine. KR reads them on the Korean recogniser (issue #795).
     */
    private fun textKind(server: GameServer, jp: WeeklyCrop): WeeklyCrop? = when (server) {
        is GameServer.Jp -> jp
        is GameServer.Kr -> if (jp == WeeklyCrop.Name) WeeklyCrop.KrName else WeeklyCrop.KrSpot
        else -> null
    }

    /** The route ended: the engine drops the Korean recogniser it may have loaded for KR names and spots. */
    fun endRoute() = engine.endRoute()

    /** The engine's AP of [image], or null when it gives none. */
    private fun apOf(image: Pattern, kind: WeeklyCrop): Int? {
        val started = System.nanoTime()
        val (read, why) = engineRead(image, kind)
        val ap = read?.apOrNull
        if (recorder.enabled) recorder.record(kind, image, read, why, ap?.toString(), started)
        return ap
    }

    /**
     * A name or spot crop through the engine: the catalogue entry its text maps onto with
     * [QuestPanelMatch.engineCatalogueMatch] (null when it maps onto none, or the engine gave no text), and the
     * engine's text as the crop's one reading for the log.
     */
    private fun engineText(
        crop: Pattern,
        kind: WeeklyCrop,
        catalogue: Collection<String>,
        normalize: (String) -> String,
    ): Pair<String?, List<OcrText>> {
        val started = System.nanoTime()
        val (read, why) = engineRead(crop, kind)
        val variants = if (kind.isKorean) QuestPanelMatch.KR_ENGINE_VARIANTS else QuestPanelMatch.ENGINE_VARIANTS
        val text = read?.takeIf { it.field == EngineWeeklyField.Text }
        val match = text?.let {
            QuestPanelMatch.engineCatalogueMatch(
                it.text,
                it.confidence,
                it.charConfidences,
                it.charCandidates,
                catalogue,
                normalize,
                variants,
            )
        }
        if (recorder.enabled) recorder.record(kind, crop, read, why, match?.entry, started, match?.rule?.label)
        return match?.entry to listOfNotNull(text?.let { OcrText(it.text, ((it.confidence ?: 0f) * 100).roundToInt()) })
    }

    /** Fresh emblem positions, independent of panel slots or horizontal placement. */
    fun anchors(): List<QuestPanelAnchor> = label()?.let { pattern ->
        loc.freeSearchBand.findAll(pattern, addedTuning.weekly.similarity(FREE_SIMILARITY))
            .sortedWith(compareBy({ it.region.y }, { it.region.x }))
            .map { QuestPanelAnchor(it.region.location) }.filter { it.fits(loc.scriptArea) }.take(8)
    }.orEmpty()

    /** A clipped emblem may guide a recovery drag, but never authorizes a quest tap. */
    fun resetAnchor(): QuestPanelAnchor? = anchors().firstOrNull() ?: label()?.let { full ->
        val half = full.height / 2
        full.crop(Region(0, half, full.width, full.height - half)).use { bottom ->
            loc.freeSearchBand.findAll(bottom, addedTuning.weekly.similarity(0.85)).maxByOrNull {
                it.score
            }?.let { match ->
                QuestPanelAnchor(match.region.location + io.github.lib_automata.Location(0, -half * 2))
            }
        }
    }?.takeIf { anchor ->
        listOf(anchor.resetStart, anchor.resetEnd).all {
            it.x >= loc.scriptArea.x && it.x < loc.scriptArea.right && it.y >= loc.scriptArea.y &&
                it.y < loc.scriptArea.bottom
        }
    }

    fun readAnchored(
        server: GameServer,
        anchor: QuestPanelAnchor,
        questNames: Collection<String>,
        spot: SpotReading? = null,
        spotQuestNames: Collection<String> = emptyList(),
    ): QuestPanel = useSameSnapIn {
        if (!anchor.fits(loc.scriptArea)) return@useSameSnapIn QuestPanel(false, null, null, null)
        val mark = label() ?: return@useSameSnapIn QuestPanel(false, null, null, null)
        if (!Region(anchor.mark.x, anchor.mark.y, mark.width * 2, mark.height * 2)
                .exists(mark, similarity = addedTuning.weekly.similarity(FREE_SIMILARITY))
        ) {
            return@useSameSnapIn QuestPanel(false, null, null, null)
        }
        val ap = anchor.ap.getPattern("anchored_panel_ap").use { image -> apOf(image, WeeklyCrop.PanelAp) }
        anchor.name.getPattern("anchored_panel_name").use { band ->
            val width = band.grayPixels()?.let { QuestPanelMatch.inkExtent(it, band.width, band.height) }
            // D-37: a spot with several free quests maps the name among its own quests first.
            val scoped = QuestPanelMatch.spotScoped(spotQuestNames)
            // The engine's margins are measured against every name the panel may show, the spot's scope included: a
            // read of another spot's quest stays that quest (a mismatch) instead of becoming its in-scope neighbour.
            val nameCatalogue = (questNames + scoped).distinct()
            val kind = textKind(server, WeeklyCrop.Name)
            val (name, reads) = if (kind == null || nameCatalogue.isEmpty()) {
                null to emptyList()
            } else {
                QuestPanelMatch.inkCrop(band).use { crop ->
                    engineText(crop, kind, nameCatalogue, QuestPanelMatch::normalizedName)
                }
            }
            QuestPanel(
                true, ap, width?.let { QuestPanelMatch.cellsOf(it, server) }, width, name,
                reads, spot?.text, spot?.raw.orEmpty(), nameBySpot = scoped.isNotEmpty() && name != null,
            )
        }
    }

    /** D-29: the spot ribbon, mapped onto the spot names of the quest's own chapter; null text where there is no entry. */
    fun readSpot(server: GameServer, spotNames: Collection<String>): SpotReading {
        val kind = textKind(server, WeeklyCrop.Spot)
        if (kind == null || spotNames.isEmpty()) return SpotReading(null, emptyList())
        val (spot, raw) = loc.enlargedSpotName.getPattern("enlarged_spot_name_engine").use { band ->
            QuestPanelMatch.inkCrop(band).use { crop ->
                engineText(crop, kind, spotNames, QuestPanelMatch::normalizedSpot)
            }
        }
        return SpotReading(spot, raw)
    }

    /**
     * D-30: the panel name band above the spot ribbon, doubled in size, as the evidence picture of a success.
     * Call inside the same colour mode as the frame that was read (the probe uses colour).
     */
    fun evidence(anchor: QuestPanelAnchor): Pattern? = runCatching {
        anchor.name.getPattern("evidence_name").use { name ->
            loc.enlargedSpotName.getPattern("evidence_spot").use { spot ->
                name.stackedWith(spot).use { stacked ->
                    stacked.resize(
                        io.github.lib_automata.Size(
                            stacked.width * 2,
                            stacked.height * 2,
                        ),
                    )
                }
            }
        }
    }.getOrNull()

    /** [slot] is the panel's place in the spot's panel list, 0 for the uppermost. */
    fun isFree(slot: Int = 0): Boolean = label()?.let {
        loc.slot(loc.freeLabel, slot).exists(it, similarity = addedTuning.weekly.similarity(FREE_SIMILARITY))
    } ==
        true
}

object QuestPanelMatch {
    fun label(verdict: PanelVerdict): String = when (verdict) {
        PanelVerdict.Match -> "Match"
        PanelVerdict.NotFree -> "NotFree"
        PanelVerdict.NoPanel -> "NoPanel"
        is PanelVerdict.ApUnreadable -> "ApUnreadable"
        is PanelVerdict.ApMismatch -> "ApMismatch"
        is PanelVerdict.NameMismatch -> "NameMismatch"
    }

    fun normalizedName(s: String): String =
        java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC).filterNot {
            it.isWhitespace()
        }

    /** Production navigation requires actual name characters, never just a matching glyph count. */
    fun strictVerdict(panel: QuestPanel, expectedAp: Int, expectedName: String, server: GameServer): PanelVerdict =
        verdict(panel, expectedAp, expectedName, server)

    /** Dash-like characters the recogniser swaps for each other in spot names (long vowel mark, minus, hyphens). */
    private const val DASHES = "ー－−–—‐―-"

    /** Ribbon outline pieces the recogniser reads as stray symbols at either end of a spot name. */
    private const val NOISE_ENDS = "_^<>,.~|'\"ゝヽ、。:;"

    /** Spot names compare after NFKC, without blanks, dash look-alikes folded to one hyphen and stray symbols trimmed from both ends. */
    fun normalizedSpot(s: String): String =
        normalizedName(s).map { if (it in DASHES) '-' else it }.joinToString("").trim { it in NOISE_ENDS }

    /** The distinct normalized free quest names of a spot when there are two or more; fewer means the chapter-wide rule applies. */
    fun spotScoped(spotQuestNames: Collection<String>): List<String> =
        spotQuestNames.map(::normalizedName).filter { it.isNotEmpty() }.distinct().takeIf { it.size >= 2 }.orEmpty()

    private fun fullEditDistance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val next = IntArray(b.length + 1)
            next[0] = i + 1
            for (j in b.indices) next[j + 1] = minOf(next[j] + 1, row[j + 1] + 1, row[j] + if (a[i] == b[j]) 0 else 1)
            row = next
        }
        return row.last()
    }

    /**
     * D-29 verdict with its rule. The quest name stays primary: a readable name decides alone, and a readable different
     * name is never overridden. An unreadable name matches only on the spot ribbon, when the spot has exactly one Atlas free
     * quest, the Free Quest emblem is present and the name's ink width fits. Returns "quest-name", "spot-name+cells" or null.
     */
    fun matchBy(panel: QuestPanel, expectedName: String, expectedSpot: String, freeQuests: Int): String? {
        if (!panel.free) return null
        if (panel.nameText != null) {
            return (if (panel.nameBySpot) "quest-name-spot" else "quest-name")
                .takeIf { normalizedName(panel.nameText) == normalizedName(expectedName) }
        }
        if (freeQuests != 1 || expectedSpot.isBlank() || panel.spotText == null ||
            normalizedSpot(panel.spotText) != normalizedSpot(expectedSpot)
        ) {
            return null
        }
        val cells = panel.nameCells ?: return null
        val expected = nameCells(expectedName)
        return "spot-name+cells".takeIf { kotlin.math.abs(cells - expected) <= nameTolerance(expected) }
    }

    /** Ink width of one full-width glyph at 720p: JP kana and kanji, KR hangul. Measured on the owner captures. */
    private const val JP_CELL_PX = 18.3
    private const val KR_CELL_PX = 16.5

    /** A space is about half a glyph; Latin letters, digits and symbols are narrower than a CJK glyph. */
    private const val SPACE_CELLS = 0.45
    private const val NARROW_CELLS = 0.6

    fun cellPx(server: GameServer) = if (server is GameServer.Kr) KR_CELL_PX else JP_CELL_PX

    fun cellsOf(widthPx: Int, server: GameServer) = widthPx / cellPx(server)

    /** Expected glyph cells of an official quest name. */
    fun nameCells(name: String): Double = name.sumOf { c ->
        when {
            c == ' ' || c == '　' -> SPACE_CELLS
            c.code < 0x2E80 || c == '・' -> NARROW_CELLS
            else -> 1.0
        }
    }

    /** Name tolerance: half a glyph of slack per six glyphs, at least a glyph and a half. */
    fun nameTolerance(expected: Double) = maxOf(1.5, expected * 0.2)

    /**
     * First to last bright column of the band. The threshold is relative to the band itself (median and 99.5th percentile),
     * because KR text is thinner and dimmer than JP text and a fixed threshold loses it.
     */
    fun inkExtent(gray: ByteArray, width: Int, height: Int): Int? {
        if (width <= 0 || height <= 0 || gray.size < width * height) return null
        val values = IntArray(width * height) { gray[it].toInt() and 0xFF }
        val sorted = values.sorted()
        val median = sorted[sorted.size / 2]
        val high = sorted[(sorted.size * 0.995).toInt().coerceAtMost(sorted.size - 1)]
        if (high - median < 40) return null
        val threshold = median + 0.6 * (high - median)
        val columns = (0 until width).filter { x ->
            (0 until height).count { y -> values[y * width + x] >= threshold } >=
                2
        }
        return if (columns.isEmpty()) null else columns.last() - columns.first() + 1
    }

    /** Tight bright-glyph bounds, excluding the spot ribbon's dim outline and padding. No target-name geometry. */
    fun inkBounds(gray: ByteArray, width: Int, height: Int): Region? {
        if (width <= 0 || height <= 0 || gray.size < width * height) return null
        val sorted = gray.map { it.toInt() and 255 }.sorted()
        val median = sorted[sorted.size / 2]
        val high = sorted[(sorted.size * 0.995).toInt().coerceAtMost(sorted.lastIndex)]
        if (high - median < 40) return null
        val threshold = median + 0.6 * (high - median)
        val xs = (0 until width).filter { x ->
            (0 until height).count { y ->
                (gray[y * width + x].toInt() and 255) >=
                    threshold
            } >=
                2
        }
        if (xs.isEmpty()) return null
        val ys = (0 until height).filter { y ->
            xs.count { x -> (gray[y * width + x].toInt() and 255) >= threshold } >=
                2
        }
        if (ys.isEmpty()) return null
        val left = maxOf(0, xs.first() - 2)
        val top = maxOf(0, ys.first() - 2)
        return Region(left, top, minOf(width, xs.last() + 3) - left, minOf(height, ys.last() + 3) - top)
    }

    /** [band] cut to its ink bounds ([inkBounds]), the crop the engine reads for a name, a spot or a vault name. */
    fun inkCrop(band: Pattern): Pattern {
        val bounds = band.grayPixels()?.let { inkBounds(it, band.width, band.height) }
            ?: Region(0, 0, band.width, band.height)
        return band.crop(bounds)
    }

    /** An engine name or spot text that spells a catalogue entry counts from this confidence over its compared characters ([comparedConfidence]). */
    const val ENGINE_EXACT_MIN_CONFIDENCE = 0.80f

    /**
     * An engine text one edit from a catalogue entry counts from this confidence over its compared characters (see
     * [engineCatalogueMatch]). Owner decision (2026-12-04), down from 0.90: the real MuMu KR 전전긍금 for 전전긍긍 (0.827) was
     * refused. Replayed on every real set at 0.90, 0.85, 0.80 and 0.0, no read was wrong at any floor; the rule's
     * structural conditions (one edit, three characters, no entry within two edits) are what keep it safe.
     */
    const val ENGINE_EDIT_MIN_CONFIDENCE = 0.80f

    /** Entries at most this many edits apart are neighbours: the characters that tell them apart are weighed. */
    const val ENGINE_NEIGHBOUR_EDITS = 2

    /**
     * Issue #803: a character that tells an entry from a neighbour counts when its own probability (with its variant
     * forms, [engineCatalogueMatch]) is at least this.
     */
    const val ENGINE_SEPARATING_MIN_OWN = 0.5f

    /**
     * The share a read must hold against each neighbour, own / (own + rival): at every position that tells them apart
     * on its own, and over all of a way's positions together (the products of own and rival, the rivals summed over
     * the ways the neighbour could have been read). Owner decision (2026-12-02): the clearly higher-scoring entry
     * wins, own at least nine times its rival bound; the real captures are the pass criterion (梟の村 at 0.940 and the
     * KR ribbon <쥐라 at 0.936 are taken). A share of exactly 0.90 is taken: a one-edit neighbour's character as the
     * second candidate at 0.10 with nothing left (0.90 / 0.10) passes, at 0.10 with 0.01 left (0.89 / 0.10 / 0.01) or
     * more it does not (docs/qa/weekly-engine.md, issue #803).
     */
    const val ENGINE_SEPARATING_MIN_SHARE = 0.90f

    /**
     * How far above 1 the three candidates of a character may sum, for float rounding: more, or a value below 0, is
     * not a probability distribution, and the rule gives no answer rather than bound the classes it is not sent by
     * 1 minus them (the engine refuses such a row before it sends it; issue #803).
     */
    const val ENGINE_CANDIDATE_SUM_TOLERANCE = 1e-3

    /**
     * Variant kanji the engine reads for the form the catalogue (Atlas) spells. Measured on the research and the
     * verifiers' crops: 絶佳峡谷 read as 絕佳峡谷 and 豊穣祈願 as 豊穰祈願 (every time, with that one character), and
     * 獣 as 獸; issue #803 added the forms that the candidates show beside the catalogue's (涙 with 淚 up to 0.43, 隠
     * with 隱 up to 0.35, 戦 with 戰 up to 0.35 and read as 戰 three times). No two JP quest or spot names differ
     * only by these (WeeklyEngineFirstTest checks the catalogue).
     */
    val ENGINE_VARIANTS = mapOf('絕' to '絶', '穰' to '穣', '獸' to '獣', '淚' to '涙', '隱' to '隠', '戰' to '戦')

    /**
     * The same table for the Korean recogniser's KR reads (issue #795): empty, since neither the research crops nor
     * the candidates of issue #803 showed a variant form (its one systematic confusion, 윅 read as 웍, is a different
     * syllable, which the one-edit rule handles). A measured variant goes here, after checking that no two KR quest
     * or spot names collide after it.
     */
    val KR_ENGINE_VARIANTS: Map<Char, Char> = emptyMap()

    /** [s] with [variants] folded: the form the engine match compares. */
    fun engineFold(s: String, variants: Map<Char, Char> = ENGINE_VARIANTS): String =
        s.map { variants[it] ?: it }.joinToString("")

    /**
     * One character of a normalized and folded engine text, with the confidence and candidates of the code point it
     * came from.
     */
    private class Piece(val char: Char, val confidence: Float, val candidates: List<EngineCandidate>?)

    /**
     * [normalize] and [engineFold] of [text] as [Piece]s, from one confidence (and, when given, one candidate list) per
     * code point of [text]; null when they do not fit [text] or the normalization does not map each code point onto at
     * most one character on its own (NFKC composing two characters or expanding one into several, Ⅱ to II; a
     * character outside the Basic Multilingual Plane that NFKC keeps as two chars; a stray symbol inside a spot name):
     * one code point's candidates then cannot be told apart per character. One that NFKC maps onto a single character
     * (𝑢 to u) lines up like any other. A code point's candidates count only when there are
     * [EngineCandidate.PER_CHARACTER] of them, the classes the residual bound of [rivalProbability] leaves out.
     */
    private fun normalizedPieces(
        text: String,
        confidences: List<Float>,
        candidates: List<List<EngineCandidate>>,
        normalize: (String) -> String,
        variants: Map<Char, Char>,
    ): List<Piece>? {
        val codePoints = text.codePoints().toArray()
        if (codePoints.size != confidences.size) return null
        val withCandidates = candidates.size == codePoints.size
        val pieces = mutableListOf<Piece>()
        for (i in codePoints.indices) {
            // A surrogate pair is two chars too.
            val form = engineFold(normalize(String(Character.toChars(codePoints[i]))), variants)
            if (form.length > 1) return null
            val steps = candidates.getOrNull(i)?.takeIf { withCandidates && it.size == EngineCandidate.PER_CHARACTER }
            form.forEach { pieces += Piece(it, confidences[i], steps) }
        }
        return pieces.takeIf { it.map { p -> p.char }.joinToString("") == engineFold(normalize(text), variants) }
    }

    /**
     * The confidence the text floors ([ENGINE_EXACT_MIN_CONFIDENCE], [ENGINE_EDIT_MIN_CONFIDENCE]) see: the mean of the
     * confidences of the characters that survive the comparison's normalization (blanks, and the ribbon glyphs
     * `normalizedSpot` trims, are not compared), not the engine's whole-text confidence, which also counts them (issue
     * #836: 마수의 둥지 read 0.897 in all, 0.902 over its compared characters). A dash fold maps a character onto another
     * one and keeps it. Without [pieces] (the confidences do not line up with the text, or one code point does not
     * normalize on its own) the whole-text [confidence] stays.
     */
    private fun comparedConfidence(pieces: List<Piece>?, confidence: Float): Float =
        if (pieces.isNullOrEmpty()) confidence else (pieces.sumOf { it.confidence.toDouble() } / pieces.size).toFloat()

    /**
     * For each position of [entry] that some optimal alignment to [other] (by edit distance) substitutes or deletes,
     * what [other] has there: its character for a substitution, null (the CTC blank: nothing emitted) for a deletion.
     * These are the characters a misread of [entry] could turn into [other].
     */
    internal fun separatingRivals(entry: String, other: String): Map<Int, Set<Char?>> {
        val (forward, backward, total) = alignmentTables(entry, other)
        val rivals = sortedMapOf<Int, MutableSet<Char?>>()
        for (i in entry.indices) {
            for (j in 0..other.length) {
                if (forward[i][j] + 1 + backward[i + 1][j] == total) rivals.getOrPut(i) { mutableSetOf() } += null
                if (j < other.length && entry[i] != other[j] && forward[i][j] + 1 + backward[i + 1][j + 1] == total) {
                    rivals.getOrPut(i) { mutableSetOf() } += other[j]
                }
            }
        }
        return rivals
    }

    /** The positions of [entry] that tell it from [other] ([separatingRivals]). */
    internal fun differingPositions(entry: String, other: String): Set<Int> = separatingRivals(entry, other).keys

    private fun alignmentTables(entry: String, other: String): Triple<Array<IntArray>, Array<IntArray>, Int> {
        val n = entry.length
        val m = other.length
        val forward = Array(n + 1) { IntArray(m + 1) }
        for (i in 0..n) {
            for (j in 0..m) {
                forward[i][j] = when {
                    i == 0 -> j

                    j == 0 -> i

                    else -> minOf(
                        forward[i - 1][j] + 1,
                        forward[i][j - 1] + 1,
                        forward[i - 1][j - 1] + if (entry[i - 1] == other[j - 1]) 0 else 1,
                    )
                }
            }
        }
        val backward = Array(n + 1) { IntArray(m + 1) }
        for (i in n downTo 0) {
            for (j in m downTo 0) {
                backward[i][j] = when {
                    i == n -> m - j

                    j == m -> n - i

                    else -> minOf(
                        backward[i + 1][j] + 1,
                        backward[i][j + 1] + 1,
                        backward[i + 1][j + 1] + if (entry[i] == other[j]) 0 else 1,
                    )
                }
            }
        }
        return Triple(forward, backward, forward[n][m])
    }

    /**
     * Every optimal alignment of [entry] to [other] as the set of [entry]'s positions it substitutes or deletes: the
     * steps that must all be misread for that alignment. 花の都 to 花都京 is {1} (の dropped, 京 added) or {1, 2}.
     */
    internal fun alignmentPositions(entry: String, other: String): Set<Set<Int>> {
        val (forward, backward, total) = alignmentTables(entry, other)
        val memo = HashMap<Pair<Int, Int>, Set<Set<Int>>>()
        fun walk(i: Int, j: Int): Set<Set<Int>> = memo.getOrPut(i to j) {
            if (i == entry.length && j == other.length) return@getOrPut setOf(emptySet())
            val here = forward[i][j]
            val out = mutableSetOf<Set<Int>>()
            if (i < entry.length && j < other.length &&
                here + backward[i + 1][j + 1] + (if (entry[i] == other[j]) 0 else 1) == total
            ) {
                out += walk(i + 1, j + 1).map { if (entry[i] == other[j]) it else it + i }
            }
            if (i < entry.length && here + 1 + backward[i + 1][j] == total) out += walk(i + 1, j).map { it + i }
            if (j < other.length && here + 1 + backward[i][j + 1] == total) out += walk(i, j + 1)
            out
        }
        return walk(0, 0)
    }

    /** How [engineCatalogueMatch] accepted a text, for the diagnostics. */
    enum class EngineRule(val label: String) {
        /**
         * The text spells an entry and no neighbour differs from it at one of its characters: none is within
         * [ENGINE_NEIGHBOUR_EDITS] edits, or every one only has characters added to it.
         */
        Exact("exact"),

        /** The text spells an entry, and every character that tells it from a neighbour is weighed against it. */
        ExactSeparated("exact-separated"),

        /** The text is one edit from an entry and three or more from every other. */
        Edit("edit"),
    }

    data class EngineCatalogueMatch(val entry: String, val rule: EngineRule)

    /**
     * What [candidate] reads as after [normalize] and [variants]: one character; "" for the blank and for a class the
     * normalization removes (a space, U+3000, a ribbon edge such as `<`), which emit nothing; null for a class that may
     * stand for more than one character (a class whose text is not one character, or one that NFKC expands, Ⅳ to IV),
     * which counts against every rival.
     */
    private fun candidateForm(
        candidate: EngineCandidate,
        normalize: (String) -> String,
        variants: Map<Char, Char>,
    ): String? = when {
        candidate.codePoint == EngineCandidate.BLANK -> ""

        candidate.codePoint < 0 -> null

        else -> engineFold(normalize(String(Character.toChars(candidate.codePoint))), variants).takeIf {
            it.length <= 1
        }
    }

    /**
     * Whether [candidates] are a probability distribution's three largest values: none below 0 and together not above
     * 1 beyond [ENGINE_CANDIDATE_SUM_TOLERANCE].
     */
    private fun distribution(candidates: List<EngineCandidate>): Boolean = candidates.all { it.probability >= 0f } &&
        candidates.sumOf { it.probability.toDouble() } <= 1.0 + ENGINE_CANDIDATE_SUM_TOLERANCE

    /**
     * Whether a candidate of form [form] (see [candidateForm]) at the step of the read's character [i] emits nothing:
     * the blank or a class the normalization removes (""), or the character next to it in [read], which the CTC
     * decoder merges into that character's run.
     */
    private fun emitsNothing(form: String?, read: String, i: Int): Boolean = form == "" ||
        (
            form != null &&
                ((i > 0 && form == read[i - 1].toString()) || (i + 1 < read.length && form == read[i + 1].toString()))
            )

    /**
     * The probability [piece] (the read's character [i]) has as its own character: its confidence plus every other
     * candidate that is the same character after [normalize] and [variants] (涙 with 淚, whichever of the two the
     * engine put first), unless that is also the character next to it, which [rivalProbability] counts instead.
     */
    private fun ownProbability(
        piece: Piece,
        candidates: List<EngineCandidate>,
        read: String,
        i: Int,
        normalize: (String) -> String,
        variants: Map<Char, Char>,
    ): Double = piece.confidence.toDouble() + candidates.drop(1).filter {
        candidateForm(it, normalize, variants).let { form ->
            form == piece.char.toString() &&
                !emitsNothing(form, read, i)
        }
    }.sumOf { it.probability.toDouble() }

    /**
     * The probability that the step of the read's character [i] reads as one of [rivals] (the neighbours' characters
     * there) or as nothing at all, each listed candidate counted once: a rival character; a class that emits nothing
     * ([emitsNothing]); a class that may stand for more than one character; and the residual, 1 minus the three
     * listed, the whole mass of the classes not listed, which bounds an absent rival however many classes it has (A
     * and Ａ, ン and ﾝ, a variant form).
     *
     * Nothing counts at every position, a substitution as well as a deletion, because only the emitting step's
     * candidates are sent: the decoder may also have read the neighbour's character at a step next to it that the
     * blank or a repeat won. For one such step next to the emitting one, and one class there, that class's
     * probability is at most the winner's, so the path through it is at most p(nothing here) / p(own) of the read's,
     * and counting the nothing mass bounds it (issue #803, PR #812 review). That is all it bounds: several blank or
     * repeat steps, or the rival spread over several classes, can exceed it, and the three candidates per character
     * do not show those steps. Counting nothing at every position is the best guard one step's candidates give.
     */
    private fun rivalProbability(
        candidates: List<EngineCandidate>,
        rivals: Set<Char?>,
        read: String,
        i: Int,
        normalize: (String) -> String,
        variants: Map<Char, Char>,
    ): Double {
        val targets = rivals.filterNotNull().map { it.toString() }.toSet()
        val listed = candidates.drop(1).filter {
            candidateForm(it, normalize, variants).let { form ->
                form == null || form in targets ||
                    emitsNothing(form, read, i)
            }
        }.sumOf { it.probability.toDouble() }
        // Within the tolerance [distribution] allows, the three may sum just above 1: then nothing is left out.
        val residual = maxOf(0.0, 1.0 - candidates.sumOf { it.probability.toDouble() })
        return listed + residual
    }

    /**
     * The catalogue entry (normalized by [normalize]) one engine read of a JP or KR name or spot maps onto, with the
     * rule that took it, or null. It is one read, so no second reading can confirm it: the margins below decide. Both
     * sides are compared after [engineFold] with [variants] ([ENGINE_VARIANTS] for JP,
     * [KR_ENGINE_VARIANTS] for KR).
     * - The text spells an entry: that entry, at confidence [ENGINE_EXACT_MIN_CONFIDENCE] over the compared characters or more, when it holds
     *   against every neighbour of at most [ENGINE_NEIGHBOUR_EDITS] edits (issue #803). At each position that tells
     *   it from one ([separatingRivals]) its own probability, with the candidates that are the same character after
     *   the fold added, is at least [ENGINE_SEPARATING_MIN_OWN], and the rival probability there
     *   ([rivalProbability]) is every neighbour's character at that position together with nothing emitted. Against
     *   each neighbour, every position of every way it could have been read ([alignmentPositions]) holds a share of
     *   at least [ENGINE_SEPARATING_MIN_SHARE] on its own, and the product of the own probabilities over a way's
     *   positions, set against the rivals' products summed over the ways, holds it too.
     * - A neighbour that is the text with characters added (西の村 and 西の村跡; 梟の村 and 辺境の村 beyond its 梟)
     *   is weighed only at the read's positions it changes: a character the engine dropped leaves no step to weigh.
     *   Owner decision (2026-12-02): dropped characters are not guarded; on the measured crops 614 reads dropped a
     *   character and none spelled another entry, and the full weekly scan on KR and JP before a stable release is
     *   the check. The opposite, a character the engine added, is a position of the read and is weighed.
     * - Otherwise, at [ENGINE_EDIT_MIN_CONFIDENCE] or more, it is exactly one edit from an entry of at least three
     *   characters while every other entry is at least three edits away.
     * A text that spells an entry is never mapped onto another one. Text running out of the crop is not guarded (owner
     * decision, 2026-12-02): the name band and the enlarged ribbon are the crops that read every weekly quest before
     * the engine, sized against all quests when the feature was built, and the ribbon grows and shrinks with its
     * text, so an entry another contains (西の村 in 西の村跡) is answered like any other.
     * [catalogue] is every name the panel may show, the scope of a spot included: the margins are measured against all
     * of them, and the answer can be outside a spot's scope (the caller then sees a different name and stops). A NaN or
     * missing confidence never counts; a character without its three candidates never separates.
     */
    fun engineCatalogueMatch(
        text: String,
        confidence: Float?,
        charConfidences: List<Float>,
        charCandidates: List<List<EngineCandidate>>,
        catalogue: Collection<String>,
        normalize: (String) -> String,
        variants: Map<Char, Char> = ENGINE_VARIANTS,
    ): EngineCatalogueMatch? {
        if (confidence == null) return null
        val read = engineFold(normalize(text), variants)
        if (read.isEmpty()) return null
        val entries = catalogue.map(normalize).filter {
            it.isNotEmpty()
        }.distinct().groupBy { engineFold(it, variants) }
        val keys = entries.keys.toList()
        val spelled = entries[read]
        val pieces = normalizedPieces(text, charConfidences, charCandidates, normalize, variants)
        val compared = comparedConfidence(pieces, confidence)
        if (spelled != null) {
            if (spelled.size != 1 || !(compared >= ENGINE_EXACT_MIN_CONFIDENCE)) return null
            val neighbours = keys.filter { it != read && fullEditDistance(read, it) <= ENGINE_NEIGHBOUR_EDITS }
            val rivals = mutableMapOf<Int, MutableSet<Char?>>()
            for (neighbour in neighbours) {
                for ((i, chars) in separatingRivals(read, neighbour)) {
                    rivals.getOrPut(i) { mutableSetOf() } +=
                        chars
                }
            }
            if (rivals.isEmpty()) return EngineCatalogueMatch(spelled.single(), EngineRule.Exact)
            if (pieces == null || pieces.size != read.length) return null
            val own = HashMap<Int, Double>()
            val rival = HashMap<Int, Double>()
            for ((i, chars) in rivals) {
                val candidates = pieces[i].candidates ?: return null
                if (!distribution(candidates)) return null
                own[i] = ownProbability(pieces[i], candidates, read, i, normalize, variants)
                if (!(own.getValue(i) >= ENGINE_SEPARATING_MIN_OWN)) return null
                rival[i] = rivalProbability(candidates, chars, read, i, normalize, variants)
                if (!(
                        own.getValue(
                            i,
                        ) / (own.getValue(i) + rival.getValue(i)) >= ENGINE_SEPARATING_MIN_SHARE
                        )
                ) {
                    return null
                }
            }
            for (neighbour in neighbours) {
                // Only insertions (the text with characters added) leave nothing of the read to weigh; see above.
                val ways = alignmentPositions(read, neighbour).filter { it.isNotEmpty() }
                if (ways.isEmpty()) continue
                if (ways.any { way -> way.any { i -> i !in rival } }) return null
                val ownJoint = ways.minOf { way -> way.fold(1.0) { p, i -> p * own.getValue(i) } }
                val rivalJoint = ways.sumOf { way -> way.fold(1.0) { p, i -> p * rival.getValue(i) } }
                if (!(ownJoint / (ownJoint + rivalJoint) >= ENGINE_SEPARATING_MIN_SHARE)) return null
            }
            return EngineCatalogueMatch(spelled.single(), EngineRule.ExactSeparated)
        }
        if (!(compared >= ENGINE_EDIT_MIN_CONFIDENCE)) return null
        val ranked = keys.map { it to fullEditDistance(read, it) }.sortedBy { it.second }
        val best = ranked.firstOrNull() ?: return null
        val entry = entries[best.first]?.singleOrNull() ?: return null
        return EngineCatalogueMatch(entry, EngineRule.Edit)
            .takeIf { best.second == 1 && best.first.length >= 3 && (ranked.size == 1 || ranked[1].second >= 3) }
    }

    fun verdict(panel: QuestPanel, expectedAp: Int, expectedName: String, server: GameServer): PanelVerdict {
        if (!panel.free) return PanelVerdict.NotFree
        return if (panel.nameText != null &&
            normalizedName(panel.nameText) == normalizedName(expectedName)
        ) {
            PanelVerdict.Match
        } else {
            PanelVerdict.NameMismatch(panel.nameCells ?: 0.0, nameCells(expectedName))
        }
    }
}
