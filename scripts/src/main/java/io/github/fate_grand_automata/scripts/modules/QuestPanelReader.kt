package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.prefs.IAddedFeatureTuning
import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.QuestPanelLocations
import io.github.fate_grand_automata.scripts.locations.QuestPanelAnchor
import io.github.lib_automata.OcrService
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.TextLineOcrOptions
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * What the uppermost panel of a spot shows. [nameCells] is the quest name's ink width in full-width glyph cells.
 * [rawNames] are all OCR candidates of the name band; [spotText] and [rawSpots] come from the enlarged spot ribbon (D-29).
 */
data class QuestPanel(val free: Boolean, val ap: Int?, val nameCells: Double?, val nameWidthPx: Int?, val nameText: String? = null,
    val rawNames: List<OcrText> = emptyList(), val spotText: String? = null, val rawSpots: List<OcrText> = emptyList(),
    /**
     * D-37: the tapped spot has two or more free quests and a name was read. Tesseract chooses that name among the
     * spot's own quests; the engine maps among every regional name too, so its name can be outside them, which then
     * matches nothing.
     */
    val nameBySpot: Boolean = false)

/** The enlarged spot ribbon read once per frame: the canonical spot name (normalized) or null, and every OCR candidate. */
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
 * Reads the Free Quest emblem, AP and actual JP/KR name text. Glyph widths remain a preliminary/legacy QA signal;
 * production navigation also requires exact normalized name characters supported by multiple OCR reads.
 *
 * The anchored panel's AP, and on JP and KR its name and the spot ribbon, are first given to the Rust engine
 * ([WeeklyEngine]) on the very crop Tesseract reads. An AP from it is the panel's AP; a name or spot text from it
 * counts only when [QuestPanelMatch.engineCatalogueMatch] maps it onto exactly one catalogue entry. Otherwise the
 * crop is read exactly as without an engine, and the two are never mixed within a crop (design 0026, D-1). Names and
 * spots go to the engine on JP ([GameServer.Jp], [WeeklyCrop.Name] and [WeeklyCrop.Spot]) and on KR
 * ([GameServer.Kr], [WeeklyCrop.KrName] and [WeeklyCrop.KrSpot], read by the Korean recogniser the engine loads for
 * them, issue #795), the servers the catalogue rule was measured on; no other server was measured. Every verdict
 * after the read is unchanged. [endRoute] unloads the Korean recogniser when the route ends.
 */
class QuestPanelReader @Inject constructor(
    api: IFgoAutomataApi,
    private val loc: QuestPanelLocations,
    private val ocr: OcrService,
    private val addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default,
    private val engine: WeeklyEngine = NoWeeklyEngine,
    private val recorder: WeeklyEngineRecorder = WeeklyEngineRecorder.off(api),
) : IFgoAutomataApi by api {
    companion object {
        const val FREE_SIMILARITY = 0.75

        /** Primary reads of the gray "AP" number: light digits on a gray bar, several thresholds, both polarities. */
        val AP_PROFILES = listOf(0.45, 0.5, 0.55, 0.6, 0.65, 0.7).flatMap { threshold ->
            listOf(false, true).map { invert ->
                TextLineOcrOptions(scale = 3, threshold = threshold, invert = invert, padding = 8, allowedCharacters = "0123456789")
            }
        }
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

    /** The engine's AP of [image] or, when it gives none, today's Tesseract consensus. */
    private fun apOf(image: Pattern, kind: WeeklyCrop, profiles: List<TextLineOcrOptions>): Int? {
        val started = System.nanoTime()
        val (read, why) = engineRead(image, kind)
        read?.apOrNull?.let { ap ->
            if (recorder.enabled) recorder.record(kind, image, read, null, null, "$ap", true, started)
            return ap
        }
        val reads = profiles.map { ocr.detectTextLine(image, it) }
        val ap = QuestPanelMatch.apConsensus(reads)
        if (recorder.enabled) recorder.record(kind, image, read, why, reads, ap?.toString(), false, started)
        return ap
    }

    /**
     * Whether a name or spot crop of [kind] is cut for the engine: only when it can read that kind (for a Korean kind
     * this asks for, and so loads, the Korean recogniser), or the read is recorded.
     */
    private fun engineWanted(kind: WeeklyCrop): Boolean = engine.unavailableReason(kind) == null || recorder.enabled

    /**
     * A name or spot crop through the engine: the catalogue entry its text maps onto with
     * [QuestPanelMatch.engineCatalogueMatch], and the engine's text as the crop's one reading. When the engine is
     * unavailable or its text maps onto no single entry, [tesseract] reads the crop (from the band, which it may cut
     * otherwise) and gives its readings and answer; the diagnostics record shows both.
     */
    private fun engineFirstText(crop: Pattern, kind: WeeklyCrop, catalogue: Collection<String>, normalize: (String) -> String,
                                tesseract: () -> Pair<String?, List<OcrText>>): Pair<String?, List<OcrText>> {
        val started = System.nanoTime()
        val (read, why) = engineRead(crop, kind)
        val variants = if (kind.isKorean) QuestPanelMatch.KR_ENGINE_VARIANTS else QuestPanelMatch.ENGINE_VARIANTS
        val match = read?.takeIf { it.field == EngineWeeklyField.Text }?.let {
            QuestPanelMatch.engineCatalogueMatch(it.text, it.confidence, it.charConfidences, it.charCandidates, catalogue, normalize, variants)
        }
        if (match != null) {
            if (recorder.enabled) recorder.record(kind, crop, read, why, null, match.entry, true, started, match.rule.label)
            return match.entry to listOf(OcrText(read.text, ((read.confidence ?: 0f) * 100).roundToInt()))
        }
        val (value, reads) = tesseract()
        if (recorder.enabled) recorder.record(kind, crop, read, why, reads, value, false, started)
        return value to reads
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
            loc.freeSearchBand.findAll(bottom, addedTuning.weekly.similarity(0.85)).maxByOrNull { it.score }?.let { match ->
                QuestPanelAnchor(match.region.location + io.github.lib_automata.Location(0, -half * 2))
            }
        }
    }?.takeIf { anchor ->
        listOf(anchor.resetStart, anchor.resetEnd).all {
            it.x >= loc.scriptArea.x && it.x < loc.scriptArea.right && it.y >= loc.scriptArea.y && it.y < loc.scriptArea.bottom
        }
    }

    fun readAnchored(server: GameServer, anchor: QuestPanelAnchor, questNames: Collection<String>, spot: SpotReading? = null,
                     spotQuestNames: Collection<String> = emptyList()): QuestPanel = useSameSnapIn {
        if (!anchor.fits(loc.scriptArea)) return@useSameSnapIn QuestPanel(false, null, null, null)
        val mark = label() ?: return@useSameSnapIn QuestPanel(false, null, null, null)
        if (!Region(anchor.mark.x, anchor.mark.y, mark.width * 2, mark.height * 2)
                .exists(mark, similarity = addedTuning.weekly.similarity(FREE_SIMILARITY))) return@useSameSnapIn QuestPanel(false, null, null, null)
        val ap = anchor.ap.getPattern("anchored_panel_ap").use { image -> apOf(image, WeeklyCrop.PanelAp, AP_PROFILES) }
        anchor.name.getPattern("anchored_panel_name").use { band ->
            val width = band.grayPixels()?.let { QuestPanelMatch.inkExtent(it, band.width, band.height) }
            val lang = if (server is GameServer.Kr) "kor_weekly" else "jpn_weekly"
            // D-37: a spot with several free quests is voted among its own quests only.
            val scoped = QuestPanelMatch.spotScoped(spotQuestNames)
            fun choose(reads: List<OcrText>) = if (scoped.isNotEmpty()) QuestPanelMatch.canonicalSpotQuestName(reads, scoped)
                else if (questNames.isEmpty()) QuestPanelMatch.nameConsensus(reads) else QuestPanelMatch.canonicalName(reads, questNames)
            // The engine's margins are measured against every name the panel may show, the spot's scope included: a
            // read of another spot's quest stays that quest (a mismatch) instead of becoming its in-scope neighbour.
            val nameCatalogue = (questNames + scoped).distinct()
            val tesseract = { panelNameReadings(band, lang, ::choose).let { reads -> choose(reads) to reads } }
            val kind = textKind(server, WeeklyCrop.Name)
            val (name, reads) = if (kind == null || nameCatalogue.isEmpty() || !engineWanted(kind)) tesseract()
                else inkCrop(band).use { crop ->
                    engineFirstText(crop, kind, nameCatalogue, QuestPanelMatch::normalizedName, tesseract)
                }
            QuestPanel(true, ap, width?.let { QuestPanelMatch.cellsOf(it, server) }, width, name,
                reads, spot?.text, spot?.raw.orEmpty(), nameBySpot = scoped.isNotEmpty() && name != null)
        }
    }

    private fun textReadings(image: Pattern, lang: String): List<OcrText> =
        listOf(
            TextLineOcrOptions(scale = 2, threshold = 0.6, invert = true, padding = 12, language = lang),
            TextLineOcrOptions(scale = 3, threshold = 0.6, invert = true, padding = 12, language = lang),
            TextLineOcrOptions(scale = 4, rawGrayscale = true, invert = true, padding = 12, language = lang),
            TextLineOcrOptions(scale = 4, threshold = 0.5, invert = true, padding = 12, language = lang)
        ).map { ocr.detectTextLine(image, it) }

    /** The band cut to its ink bounds, the crop the primary Tesseract reads and the engine take. */
    private fun inkCrop(band: Pattern): Pattern {
        val bounds = band.grayPixels()?.let { QuestPanelMatch.inkBounds(it, band.width, band.height) }
            ?: Region(0, 0, band.width, band.height)
        return band.crop(bounds)
    }

    /** Issue #103: tight crops lose thin kanji strokes. Retry unresolved JP names with a little more context.
     * Keep every primary vote: additional profiles cannot override a contradictory readable name. */
    private fun panelNameReadings(band: Pattern, lang: String, choose: (List<OcrText>) -> String?): List<OcrText> {
        val bounds = band.grayPixels()?.let { QuestPanelMatch.inkBounds(it, band.width, band.height) }
            ?: Region(0, 0, band.width, band.height)
        val primary = band.crop(bounds).use { textReadings(it, lang) }
        if (lang != "jpn_weekly" || choose(primary) != null) return primary
        val left = maxOf(0, bounds.x - 4); val top = maxOf(0, bounds.y - 4)
        val padded = Region(left, top, minOf(band.width, bounds.right + 4) - left, minOf(band.height, bounds.bottom + 4) - top)
        return primary + band.crop(padded).use { image ->
            listOf(
                TextLineOcrOptions(scale = 1, threshold = 0.55, invert = true, padding = 12, language = lang),
                TextLineOcrOptions(scale = 3, threshold = 0.55, invert = true, padding = 12, language = lang),
                TextLineOcrOptions(scale = 3, rawGrayscale = true, invert = true, padding = 12, language = lang)
            ).map { ocr.detectTextLine(image, it) }
        }
    }

    fun spotReadings(server: GameServer): List<OcrText> = loc.enlargedSpotName.getPattern("enlarged_spot_name").use { band ->
        spotReadingsOf(band, server)
    }

    private fun spotReadingsOf(band: Pattern, server: GameServer): List<OcrText> {
        val lang = if (server is GameServer.Kr) "kor_weekly" else "jpn_weekly"
        val bounds = band.grayPixels()?.let { QuestPanelMatch.inkBounds(it, band.width, band.height) }
        return band.crop(bounds ?: Region(0, 0, band.width, band.height)).use { textReadings(it, lang) }
    }

    /** D-29: the spot ribbon, canonicalized against the spot names of the quest's own chapter. */
    fun readSpot(server: GameServer, spotNames: Collection<String>): SpotReading {
        fun vote(raw: List<OcrText>) = (if (spotNames.isEmpty()) null else QuestPanelMatch.canonicalSpot(raw, spotNames)) to raw
        val kind = textKind(server, WeeklyCrop.Spot)
        val (spot, raw) = if (kind == null || spotNames.isEmpty() || !engineWanted(kind)) vote(spotReadings(server))
            else loc.enlargedSpotName.getPattern("enlarged_spot_name_engine").use { band ->
                inkCrop(band).use { crop ->
                    engineFirstText(crop, kind, spotNames, QuestPanelMatch::normalizedSpot) { vote(spotReadingsOf(band, server)) }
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
                name.stackedWith(spot).use { stacked -> stacked.resize(io.github.lib_automata.Size(stacked.width * 2, stacked.height * 2)) }
            }
        }
    }.getOrNull()

    /** [slot] is the panel's place in the spot's panel list, 0 for the uppermost. */
    fun isFree(slot: Int = 0): Boolean =
        label()?.let { loc.slot(loc.freeLabel, slot).exists(it, similarity = addedTuning.weekly.similarity(FREE_SIMILARITY)) } == true

    /** Raw OCR readings of the AP number, kept for the QA report. */
    fun apReadings(slot: Int = 0): List<OcrText> = loc.slot(loc.apDigits, slot).getPattern("quest_panel_ap").use { pattern ->
        AP_PROFILES.map { ocr.detectTextLine(pattern, it) }
    }

    fun readAp(slot: Int = 0): Int? = QuestPanelMatch.apConsensus(apReadings(slot))

    fun nameWidthPx(slot: Int = 0): Int? = loc.slot(loc.name, slot).getPattern("quest_panel_name").use { pattern ->
        val gray = pattern.grayPixels() ?: return null
        QuestPanelMatch.inkExtent(gray, pattern.width, pattern.height)
    }

    fun nameReadings(server: GameServer, slot: Int = 0, questNames: Collection<String> = emptyList()): List<OcrText> =
        loc.slot(loc.name, slot).getPattern("quest_name").use { band ->
            val lang = if (server is GameServer.Kr) "kor_weekly" else "jpn_weekly"
            if (server is GameServer.Jp) return@use panelNameReadings(band, lang) { reads ->
                if (questNames.isEmpty()) QuestPanelMatch.nameConsensus(reads) else QuestPanelMatch.canonicalName(reads, questNames)
            }
            val width=(nameWidthPx(slot) ?: band.width)+8
            band.crop(Region(0,0,minOf(width,band.width),band.height)).use { pattern ->
                listOf(2,3).map { scale -> ocr.detectTextLine(pattern,
                    TextLineOcrOptions(scale=scale,threshold=0.6,invert=true,padding=12,language=lang)) }
            }
        }

    fun readName(server: GameServer, slot: Int = 0, questNames: Collection<String> = emptyList()): String? {
        val reads=nameReadings(server,slot,questNames)
        return if(questNames.isEmpty()) QuestPanelMatch.nameConsensus(reads) else QuestPanelMatch.canonicalName(reads,questNames)
    }

    fun read(server: GameServer, slot: Int = 0, questNames: Collection<String> = emptyList()): QuestPanel = useSameSnapIn {
        val free = isFree(slot)
        if (!free) return@useSameSnapIn QuestPanel(false, null, null, null)
        val width = nameWidthPx(slot)
        QuestPanel(true, readAp(slot), width?.let { QuestPanelMatch.cellsOf(it, server) }, width, readName(server,slot,questNames))
    }
}

object QuestPanelMatch {
    fun label(verdict: PanelVerdict): String = when(verdict) {
        PanelVerdict.Match -> "Match"
        PanelVerdict.NotFree -> "NotFree"
        PanelVerdict.NoPanel -> "NoPanel"
        is PanelVerdict.ApUnreadable -> "ApUnreadable"
        is PanelVerdict.ApMismatch -> "ApMismatch"
        is PanelVerdict.NameMismatch -> "NameMismatch"
    }

    /** A read that spells a catalogue name exactly is a vote from this confidence: no edit-distance margin can apply to it. */
    const val EXACT_MIN_CONFIDENCE = 50

    fun normalizedName(s: String): String = java.text.Normalizer.normalize(s,java.text.Normalizer.Form.NFKC).filterNot { it.isWhitespace() }
    fun nameConsensus(readings: List<OcrText>): String? {
        val confident=readings.filter { it.confidence>=65 && it.text.isNotBlank() }.map { normalizedName(it.text) }
        return confident.distinct().singleOrNull()?.takeIf { confident.size>=2 && it.isNotEmpty() }
    }
    /**
     * Domain-constrained OCR, against ALL regional quest names rather than the target. At most two character edits,
     * <= one third of the word, a two-edit margin to every runner-up, and two agreeing readings are required. Unknown
     * names and close legitimate alternatives are not forced to match the route. AP and glyph width are diagnostic only.
     */
    fun canonicalName(readings: List<OcrText>, questNames: Collection<String>): String? {
        val names=questNames.map(::normalizedName).filter { it.isNotEmpty() }.distinct()
        if(names.isEmpty()) return null
        fun distance(a: String,b: String): Int {
            if(kotlin.math.abs(a.length-b.length)>3) return 4
            var row=IntArray(b.length+1) { it }
            for(i in a.indices) {
                val next=IntArray(b.length+1);next[0]=i+1
                for(j in b.indices) next[j+1]=minOf(next[j]+1,row[j+1]+1,row[j]+if(a[i]==b[j]) 0 else 1)
                row=next
            }
            return row.last()
        }
        val votes=readings.filter { it.confidence>=45 && it.text.isNotBlank() }.mapNotNull { read ->
            val text=normalizedName(read.text)
            if (read.confidence >= EXACT_MIN_CONFIDENCE && text in names) return@mapNotNull text
            val ranked=names.map { it to distance(text,it) }.sortedBy { it.second }
            val best=ranked.first()
            best.first.takeIf { best.second<=2 && best.second*3<=best.first.length &&
                (ranked.size==1 || ranked[1].second-best.second>=2) }
        }
        return votes.distinct().singleOrNull()?.takeIf { votes.size>=2 }
    }

    /** Production navigation requires actual name characters, never just a matching glyph count. */
    fun strictVerdict(panel: QuestPanel, expectedAp: Int, expectedName: String, server: GameServer): PanelVerdict {
        return verdict(panel, expectedAp, expectedName, server)
    }

    /** Dash-like characters OCR swaps for each other in spot names (long vowel mark, minus, hyphens). */
    private const val DASHES = "ー－−–—‐―-"
    /** Ribbon outline pieces OCR reads as stray symbols at either end of a spot name. */
    private const val NOISE_ENDS = "_^<>,.~|'\"ゝヽ、。:;"

    /** Spot names compare after NFKC, without blanks, dash look-alikes folded to one hyphen and stray symbols trimmed from both ends. */
    fun normalizedSpot(s: String): String =
        normalizedName(s).map { if (it in DASHES) '-' else it }.joinToString("").trim { it in NOISE_ENDS }

    /**
     * D-29: the enlarged spot ribbon against the spot names of one chapter. Same voting as [canonicalName] (two agreeing
     * readings, no contradicting one), but a verbatim catalogue spelling counts from confidence 50 (one-character neighbours
     * such as X-A and X-B can never pass the edit margin) and an edit match needs a margin of two edits to the runner-up.
     * Returns the normalized ([normalizedSpot]) name.
     */
    fun canonicalSpot(readings: List<OcrText>, spotNames: Collection<String>): String? {
        val names = spotNames.map(::normalizedSpot).filter { it.isNotEmpty() }.distinct()
        if (names.isEmpty()) return null
        val votes = readings.filter { it.confidence >= 45 && it.text.isNotBlank() }.mapNotNull { read ->
            val text = normalizedSpot(read.text)
            if (text.isEmpty()) return@mapNotNull null
            if (read.confidence >= EXACT_MIN_CONFIDENCE && text in names) return@mapNotNull text
            val ranked = names.map { it to editDistance(text, it) }.sortedBy { it.second }
            val best = ranked.first()
            best.first.takeIf { best.second <= 2 && best.second * 3 <= best.first.length &&
                (ranked.size == 1 || ranked[1].second - best.second >= 2) }
        }
        return votes.distinct().singleOrNull()?.takeIf { votes.size >= 2 }
    }

    /** D-37: below this a spot-scoped read is ignored. Lower than the chapter-wide 45 because only 2-3 names compete. */
    const val SPOT_QUEST_MIN_CONFIDENCE = 35

    /** The distinct normalized free quest names of a spot when there are two or more; fewer means the chapter-wide rule applies. */
    fun spotScoped(spotQuestNames: Collection<String>): List<String> =
        spotQuestNames.map(::normalizedName).filter { it.isNotEmpty() }.distinct().takeIf { it.size >= 2 }.orEmpty()

    private fun fullEditDistance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val next = IntArray(b.length + 1); next[0] = i + 1
            for (j in b.indices) next[j + 1] = minOf(next[j] + 1, row[j + 1] + 1, row[j] + if (a[i] == b[j]) 0 else 1)
            row = next
        }
        return row.last()
    }

    /**
     * D-37: the quest name read among the free quests of the tapped spot only ([candidates], two or more, see [spotScoped]).
     * A read votes for its nearest candidate when that is at most half the candidate's length away and the runner-up is at
     * least two edits farther (a verbatim spelling from [EXACT_MIN_CONFIDENCE] on always votes). Two agreeing votes and no
     * contradicting one are required. A read of the sibling quest therefore never becomes the target.
     */
    fun canonicalSpotQuestName(readings: List<OcrText>, candidates: List<String>): String? {
        val names = candidates.map(::normalizedName).filter { it.isNotEmpty() }.distinct()
        if (names.size < 2) return null
        val votes = readings.filter { it.confidence >= SPOT_QUEST_MIN_CONFIDENCE && it.text.isNotBlank() }.mapNotNull { read ->
            val text = normalizedName(read.text)
            if (text.isEmpty()) return@mapNotNull null
            if (read.confidence >= EXACT_MIN_CONFIDENCE && text in names) return@mapNotNull text
            val ranked = names.map { it to fullEditDistance(text, it) }.sortedBy { it.second }
            val best = ranked[0]
            best.first.takeIf { best.second * 2 <= best.first.length && ranked[1].second - best.second >= 2 }
        }
        return votes.distinct().singleOrNull()?.takeIf { votes.size >= 2 }
    }

    internal fun editDistance(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 3) return 4
        var row = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val next = IntArray(b.length + 1); next[0] = i + 1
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
        if (panel.nameText != null) return (if (panel.nameBySpot) "quest-name-spot" else "quest-name")
            .takeIf { normalizedName(panel.nameText) == normalizedName(expectedName) }
        if (freeQuests != 1 || expectedSpot.isBlank() || panel.spotText == null ||
            normalizedSpot(panel.spotText) != normalizedSpot(expectedSpot)) return null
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

    const val MIN_CONFIDENCE = 60
    private const val MIN_AP = 1
    private const val MAX_AP = 99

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
        val columns = (0 until width).filter { x -> (0 until height).count { y -> values[y * width + x] >= threshold } >= 2 }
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
        val xs = (0 until width).filter { x -> (0 until height).count { y -> (gray[y * width + x].toInt() and 255) >= threshold } >= 2 }
        if (xs.isEmpty()) return null
        val ys = (0 until height).filter { y -> xs.count { x -> (gray[y * width + x].toInt() and 255) >= threshold } >= 2 }
        if (ys.isEmpty()) return null
        val left = maxOf(0, xs.first() - 2); val top = maxOf(0, ys.first() - 2)
        return Region(left, top, minOf(width, xs.last() + 3) - left, minOf(height, ys.last() + 3) - top)
    }

    /** An engine name or spot text that spells a catalogue entry counts from this text confidence. */
    const val ENGINE_EXACT_MIN_CONFIDENCE = 0.80f

    /** An engine text one edit from a catalogue entry counts from this text confidence (see [engineCatalogueMatch]). */
    const val ENGINE_EDIT_MIN_CONFIDENCE = 0.90f

    /** Entries at most this many edits apart are neighbours: the characters that tell them apart are weighed. */
    const val ENGINE_NEIGHBOUR_EDITS = 2

    /**
     * The shortest cut image [engineCatalogueMatch] counts: a part of another entry a crop edge can leave, down to one
     * character, since a crop cut that far cannot be told from whole text either (PR #812, round 7).
     */
    const val ENGINE_CUT_IMAGE_MIN_LENGTH = 1

    /**
     * Issue #803: a character that tells an entry from a neighbour counts when its own probability (with its variant
     * forms, [engineCatalogueMatch]) is at least this.
     */
    const val ENGINE_SEPARATING_MIN_OWN = 0.5f

    /**
     * The share a read must hold against each neighbour, own / (own + rival): at every position that tells them apart
     * on its own, and over all of a way's positions together (the products of own and rival, the rivals summed over
     * the ways the neighbour could have been read). A one-edit neighbour's character as the second candidate at 0.10
     * or more always falls below it (docs/qa/weekly-engine.md, issue #803).
     */
    const val ENGINE_SEPARATING_MIN_SHARE = 0.95f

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
    fun engineFold(s: String, variants: Map<Char, Char> = ENGINE_VARIANTS): String = s.map { variants[it] ?: it }.joinToString("")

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
    private fun normalizedPieces(text: String, confidences: List<Float>, candidates: List<List<EngineCandidate>>,
                                 normalize: (String) -> String, variants: Map<Char, Char>): List<Piece>? {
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
     * For each position of [entry] that some optimal alignment to [other] (by edit distance) substitutes or deletes,
     * what [other] has there: its character for a substitution, null (the CTC blank: nothing emitted) for a deletion.
     * These are the characters a misread of [entry] could turn into [other].
     */
    internal fun separatingRivals(entry: String, other: String): Map<Int, Set<Char?>> {
        val (forward, backward, total) = alignmentTables(entry, other)
        val rivals = sortedMapOf<Int, MutableSet<Char?>>()
        for (i in entry.indices) for (j in 0..other.length) {
            if (forward[i][j] + 1 + backward[i + 1][j] == total) rivals.getOrPut(i) { mutableSetOf() } += null
            if (j < other.length && entry[i] != other[j] && forward[i][j] + 1 + backward[i + 1][j + 1] == total) {
                rivals.getOrPut(i) { mutableSetOf() } += other[j]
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
        for (i in 0..n) for (j in 0..m) forward[i][j] = when {
            i == 0 -> j
            j == 0 -> i
            else -> minOf(forward[i - 1][j] + 1, forward[i][j - 1] + 1, forward[i - 1][j - 1] + if (entry[i - 1] == other[j - 1]) 0 else 1)
        }
        val backward = Array(n + 1) { IntArray(m + 1) }
        for (i in n downTo 0) for (j in m downTo 0) backward[i][j] = when {
            i == n -> m - j
            j == m -> n - i
            else -> minOf(backward[i + 1][j] + 1, backward[i][j + 1] + 1, backward[i + 1][j + 1] + if (entry[i] == other[j]) 0 else 1)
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
            if (i < entry.length && j < other.length && here + backward[i + 1][j + 1] + (if (entry[i] == other[j]) 0 else 1) == total) {
                out += walk(i + 1, j + 1).map { if (entry[i] == other[j]) it else it + i }
            }
            if (i < entry.length && here + 1 + backward[i + 1][j] == total) out += walk(i + 1, j).map { it + i }
            if (j < other.length && here + 1 + backward[i][j + 1] == total) out += walk(i, j + 1)
            out
        }
        return walk(0, 0)
    }

    /**
     * The cut images of the [keys] other than [except] within [ENGINE_NEIGHBOUR_EDITS] edits of [read]: each a proper
     * contiguous part of an entry, at least [ENGINE_CUT_IMAGE_MIN_LENGTH] long, as a crop cut on the left, the right or
     * both leaves it.
     */
    private fun nearCutImages(read: String, keys: Collection<String>, except: String): Set<String> {
        val near = mutableSetOf<String>()
        for (key in keys) {
            if (key == except) continue
            for (length in maxOf(ENGINE_CUT_IMAGE_MIN_LENGTH, read.length - ENGINE_NEIGHBOUR_EDITS)..minOf(key.length - 1, read.length + ENGINE_NEIGHBOUR_EDITS)) {
                for (start in 0..key.length - length) {
                    val image = key.substring(start, start + length)
                    if (image !in near && fullEditDistance(read, image) <= ENGINE_NEIGHBOUR_EDITS) near += image
                }
            }
        }
        return near
    }

    /** How [engineCatalogueMatch] accepted a text, for the diagnostics. */
    enum class EngineRule(val label: String) {
        /**
         * The text spells an entry and no neighbour (an entry or a cut image of one) differs from it at one of its
         * characters: none is within [ENGINE_NEIGHBOUR_EDITS] edits, or every one only has characters added inside it.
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
    private fun candidateForm(candidate: EngineCandidate, normalize: (String) -> String, variants: Map<Char, Char>): String? = when {
        candidate.codePoint == EngineCandidate.BLANK -> ""
        candidate.codePoint < 0 -> null
        else -> engineFold(normalize(String(Character.toChars(candidate.codePoint))), variants).takeIf { it.length <= 1 }
    }

    /**
     * Whether [candidates] are a probability distribution's three largest values: none below 0 and together not above
     * 1 beyond [ENGINE_CANDIDATE_SUM_TOLERANCE].
     */
    private fun distribution(candidates: List<EngineCandidate>): Boolean =
        candidates.all { it.probability >= 0f } && candidates.sumOf { it.probability.toDouble() } <= 1.0 + ENGINE_CANDIDATE_SUM_TOLERANCE

    /**
     * Whether a candidate of form [form] (see [candidateForm]) at the step of the read's character [i] emits nothing:
     * the blank or a class the normalization removes (""), or the character next to it in [read], which the CTC
     * decoder merges into that character's run.
     */
    private fun emitsNothing(form: String?, read: String, i: Int): Boolean =
        form == "" || (form != null && ((i > 0 && form == read[i - 1].toString()) || (i + 1 < read.length && form == read[i + 1].toString())))

    /**
     * The probability [piece] (the read's character [i]) has as its own character: its confidence plus every other
     * candidate that is the same character after [normalize] and [variants] (涙 with 淚, whichever of the two the
     * engine put first), unless that is also the character next to it, which [rivalProbability] counts instead.
     */
    private fun ownProbability(piece: Piece, candidates: List<EngineCandidate>, read: String, i: Int,
                               normalize: (String) -> String, variants: Map<Char, Char>): Double =
        piece.confidence.toDouble() + candidates.drop(1).filter {
            candidateForm(it, normalize, variants).let { form -> form == piece.char.toString() && !emitsNothing(form, read, i) }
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
    private fun rivalProbability(candidates: List<EngineCandidate>, rivals: Set<Char?>, read: String, i: Int,
                                 normalize: (String) -> String, variants: Map<Char, Char>): Double {
        val targets = rivals.filterNotNull().map { it.toString() }.toSet()
        val listed = candidates.drop(1).filter {
            candidateForm(it, normalize, variants).let { form -> form == null || form in targets || emitsNothing(form, read, i) }
        }.sumOf { it.probability.toDouble() }
        // Within the tolerance [distribution] allows, the three may sum just above 1: then nothing is left out.
        val residual = maxOf(0.0, 1.0 - candidates.sumOf { it.probability.toDouble() })
        return listed + residual
    }

    /**
     * The catalogue entry (normalized by [normalize]) one engine read of a JP or KR name or spot maps onto, with the
     * rule that took it, or null. Unlike the Tesseract votes this is a single read, so the rule is stricter than
     * [canonicalName]. Both sides are compared after [engineFold] with [variants] ([ENGINE_VARIANTS] for JP,
     * [KR_ENGINE_VARIANTS] for KR).
     * - The text spells an entry: that entry, at text confidence [ENGINE_EXACT_MIN_CONFIDENCE] or more, when it holds
     *   against every neighbour of at most [ENGINE_NEIGHBOUR_EDITS] edits (issue #803). At each position that tells
     *   it from one ([separatingRivals]) its own probability, with the candidates that are the same character after
     *   the fold added, is at least [ENGINE_SEPARATING_MIN_OWN], and the rival probability there
     *   ([rivalProbability]) is every neighbour's character at that position together with nothing emitted. Against
     *   each neighbour, every position of every way it could have been read ([alignmentPositions]) holds a share of
     *   at least [ENGINE_SEPARATING_MIN_SHARE] on its own, and the product of the own probabilities over a way's
     *   positions, set against the rivals' products summed over the ways, holds it too. A cut image within
     *   [ENGINE_NEIGHBOUR_EDITS] edits (see below) is a neighbour like an entry.
     * - A neighbour that is the text with characters added inside it (黒い森 and 黒い杉の森; 梟の村 and 辺境の村
     *   beyond its 梟) is weighed only at the read's positions it changes: a character the engine dropped leaves no
     *   step to weigh. Owner decision (2026-12-02): characters dropped inside the crop are not guarded; on the
     *   measured crops 614 reads dropped a character and none spelled another entry, and the full weekly scan on KR
     *   and JP before a stable release is the check. The opposite, a character the engine added, is a position of
     *   the read and is weighed.
     * - Otherwise, at [ENGINE_EDIT_MIN_CONFIDENCE] or more, it is exactly one edit from an entry of at least three
     *   characters while every other entry, and every cut image of another entry, is at least three edits away.
     * A text that spells an entry is never mapped onto another one.
     * - The owner's exception, text that runs out of the crop: an entry that another entry contains as a contiguous
     *   substring, at the start, the end or both sides, by any number of characters (西の村 in 西の村跡, 영역 in
     *   한계영역, テリトリー in ループステリトリー), is never the answer, by any of the three rules, since a band or
     *   ribbon cut at its edge drops exactly those characters (神の空岩跡 cut on the right reads 神の空岩 at 1.0) and a
     *   misread can follow the cut (서쪽마을옛터 cut to 서족마을). Every other entry's proper contiguous parts, its cut
     *   images ([nearCutImages]), are what a cut leaves of it, and count as above: a cut that lands near another entry
     *   without being part of it (荒涼たる世界 cut to る世界, one edit from 銀世界) gives no answer either. The crop alone does not tell a cut from whole text: ink reaches the crop
     *   edge on whole crops and stays clear of it on cut ones, and name bands are cut on the left as well as the right
     *   (real name text starts as close as 3 px, JP, and 0 px, KR, to the band's left edge, so a left cut leaves no
     *   margin to tell it by; measured in docs/qa/weekly-engine.md). Such an entry stays with Tesseract.
     * [catalogue] is every name the panel may show, the scope of a spot included: the margins are measured against all
     * of them, and the answer can be outside a spot's scope (the caller then sees a different name and stops). A NaN or
     * missing confidence never counts; a character without its three candidates never separates.
     */
    fun engineCatalogueMatch(text: String, confidence: Float?, charConfidences: List<Float>,
                             charCandidates: List<List<EngineCandidate>>, catalogue: Collection<String>,
                             normalize: (String) -> String, variants: Map<Char, Char> = ENGINE_VARIANTS): EngineCatalogueMatch? {
        if (confidence == null) return null
        val read = engineFold(normalize(text), variants)
        if (read.isEmpty()) return null
        val entries = catalogue.map(normalize).filter { it.isNotEmpty() }.distinct().groupBy { engineFold(it, variants) }
        val keys = entries.keys.toList()
        fun cutFromAnother(key: String) = keys.any { it.length > key.length && it.contains(key) }
        val spelled = entries[read]
        if (spelled != null) {
            if (spelled.size != 1 || !(confidence >= ENGINE_EXACT_MIN_CONFIDENCE) || cutFromAnother(read)) return null
            val near = keys.filter { it != read && fullEditDistance(read, it) <= ENGINE_NEIGHBOUR_EDITS }
            val neighbours = near + (nearCutImages(read, keys, read) - near.toSet() - read)
            val rivals = mutableMapOf<Int, MutableSet<Char?>>()
            for (neighbour in neighbours) for ((i, chars) in separatingRivals(read, neighbour)) rivals.getOrPut(i) { mutableSetOf() } += chars
            if (rivals.isEmpty()) return EngineCatalogueMatch(spelled.single(), EngineRule.Exact)
            val pieces = normalizedPieces(text, charConfidences, charCandidates, normalize, variants)
            if (pieces == null || pieces.size != read.length) return null
            val own = HashMap<Int, Double>()
            val rival = HashMap<Int, Double>()
            for ((i, chars) in rivals) {
                val candidates = pieces[i].candidates ?: return null
                if (!distribution(candidates)) return null
                own[i] = ownProbability(pieces[i], candidates, read, i, normalize, variants)
                if (!(own.getValue(i) >= ENGINE_SEPARATING_MIN_OWN)) return null
                rival[i] = rivalProbability(candidates, chars, read, i, normalize, variants)
                if (!(own.getValue(i) / (own.getValue(i) + rival.getValue(i)) >= ENGINE_SEPARATING_MIN_SHARE)) return null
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
        if (!(confidence >= ENGINE_EDIT_MIN_CONFIDENCE)) return null
        val ranked = keys.map { it to fullEditDistance(read, it) }.sortedBy { it.second }
        val best = ranked.firstOrNull() ?: return null
        val entry = entries[best.first]?.singleOrNull() ?: return null
        // An answer another entry contains is one of that entry's cut images, so this refuses it as well.
        if (nearCutImages(read, keys, best.first).isNotEmpty()) return null
        return EngineCatalogueMatch(entry, EngineRule.Edit)
            .takeIf { best.second == 1 && best.first.length >= 3 && (ranked.size == 1 || ranked[1].second >= 3) }
    }

    /** One value supported by at least two confident readings and contradicted by none. */
    fun apConsensus(readings: List<OcrText>): Int? {
        val values = readings.filter { it.confidence >= MIN_CONFIDENCE }
            .mapNotNull { r -> r.text.trim().takeIf { it.matches(Regex("[0-9]{1,2}")) }?.toIntOrNull() }
        if (values.any { it !in MIN_AP..MAX_AP }) return null
        return values.distinct().singleOrNull()?.takeIf { values.size >= 2 }
    }

    fun verdict(panel: QuestPanel, expectedAp: Int, expectedName: String, server: GameServer): PanelVerdict {
        if (!panel.free) return PanelVerdict.NotFree
        return if (panel.nameText != null && normalizedName(panel.nameText) == normalizedName(expectedName)) PanelVerdict.Match
        else PanelVerdict.NameMismatch(panel.nameCells ?: 0.0, nameCells(expectedName))
    }
}
