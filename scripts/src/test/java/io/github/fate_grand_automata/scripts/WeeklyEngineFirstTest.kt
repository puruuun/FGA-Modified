package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.QuestPanelAnchor
import io.github.fate_grand_automata.scripts.locations.QuestPanelLocations
import io.github.fate_grand_automata.scripts.locations.WeeklyRouteLocations
import io.github.fate_grand_automata.scripts.locations.WeeklyVaultAnchor
import io.github.fate_grand_automata.scripts.modules.EngineCandidate
import io.github.fate_grand_automata.scripts.modules.EngineWeekly
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyField
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyUnknownReason
import io.github.fate_grand_automata.scripts.modules.NoWeeklyEngine
import io.github.fate_grand_automata.scripts.modules.QuestPanel
import io.github.fate_grand_automata.scripts.modules.QuestPanelMatch
import io.github.fate_grand_automata.scripts.modules.QuestPanelReader
import io.github.fate_grand_automata.scripts.modules.EngineUnavailableException
import io.github.fate_grand_automata.scripts.modules.RunEndingWeeklyEngine
import io.github.fate_grand_automata.scripts.modules.SpotReading
import io.github.fate_grand_automata.scripts.modules.WeeklyCrop
import io.github.fate_grand_automata.scripts.modules.WeeklyEngine
import io.github.fate_grand_automata.scripts.modules.WeeklyEngineRecorder
import io.github.fate_grand_automata.scripts.modules.WeeklyVaultReader
import io.github.lib_automata.Location
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/**
 * Answers only what the Rust weekly route engine can answer: per crop kind a queue of APs (AP crops), texts (name
 * and spot crops) or refusals with a reason, or an engine error. As in `RustSupportScoreEngine`, a crop without gray
 * pixels ([cropError]) is an engine error for that crop only; any other engine error ends it for the run.
 */
internal class FakeWeeklyEngine(
    answers: Map<WeeklyCrop, List<EngineWeekly>> = emptyMap(),
    private var why: String? = null,
    /** Why the Korean recogniser cannot load, as `RustSupportScoreEngine` answers for the Korean kinds only. */
    private val koreanWhy: String? = null,
) : WeeklyEngine {
    private val queues = answers.mapValues { ArrayDeque(it.value) }
    val reads = mutableListOf<WeeklyCrop>()

    /** Every kind [unavailableReason] was asked about: a Korean kind there is what loads the Korean recogniser. */
    val asked = mutableListOf<WeeklyCrop>()
    var routesEnded = 0

    override val unavailableReason: String? get() = why
    override val loadTime: Duration? = null

    override fun unavailableReason(kind: WeeklyCrop): String? {
        asked += kind
        return why ?: koreanWhy?.takeIf { kind.isKorean }
    }

    override fun endRoute() {
        routesEnded++
    }

    override fun readWeekly(crop: Pattern, kind: WeeklyCrop): EngineWeekly {
        check((why ?: koreanWhy?.takeIf { kind.isKorean }) == null) { "read while unavailable" }
        reads += kind
        val answer = queues[kind]?.removeFirstOrNull() ?: error("no scripted answer for $kind")
        check((answer.field is EngineWeeklyField.Ap) <= (kind == WeeklyCrop.PanelAp || kind == WeeklyCrop.VaultAp))
        check((answer.field == EngineWeeklyField.Text) <= (kind == WeeklyCrop.Name || kind == WeeklyCrop.Spot || kind == WeeklyCrop.VaultName || kind.isKorean))
        if (answer.field == EngineWeeklyField.Unknown(EngineWeeklyUnknownReason.EngineError) && answer.detail != NOT_GRAY) {
            why = "the engine failed in a read and is not used again in this run: ${answer.detail}"
        }
        return answer
    }

    companion object {
        const val NOT_GRAY = "the weekly crop is not a grayscale image"

        fun ap(ap: Int) = EngineWeekly(EngineWeeklyField.Ap(ap), "$ap", 0.99f, 0.99f, 900.microseconds, 800.microseconds,
            charConfidences = List("$ap".length) { 0.99f })

        /** [chars] is each character's own confidence; by default every one is [confidence]. */
        fun text(text: String, confidence: Float = 0.99f, chars: List<Float> = List(text.codePointCount(0, text.length)) { confidence },
                 candidates: List<List<EngineCandidate>> = candidatesOf(text, chars)) =
            EngineWeekly(EngineWeeklyField.Text, text, confidence, chars.minOrNull(), 900.microseconds, 800.microseconds,
                charConfidences = chars, charCandidates = candidates)

        /**
         * Each character's three candidates as the engine gives them: the character at its confidence first (the
         * decoder emits the most probable class of the step), then the blank and 〇 (a character no catalogue entry
         * holds) with 60 % and 40 % of the rest, neither above the character.
         */
        fun candidatesOf(text: String, chars: List<Float>): List<List<EngineCandidate>> =
            text.codePoints().toArray().zip(chars).map { (codePoint, p) ->
                val blank = minOf((1 - p) * 0.6f, p)
                listOf(EngineCandidate(codePoint, p), EngineCandidate(EngineCandidate.BLANK, blank),
                    EngineCandidate('〇'.code, minOf((1 - p) * 0.4f, blank)))
            }

        /**
         * As Rust refuses an AP: no text is blank (text confidence 0); a crop of another size is not read (no
         * confidence); a low confidence is a text below the 0.80 floor; a format or range refusal comes after that floor.
         */
        fun refused(reason: EngineWeeklyUnknownReason, text: String = ""): EngineWeekly {
            val confidence = when {
                reason == EngineWeeklyUnknownReason.CropSize -> null
                text.isEmpty() -> 0f
                reason == EngineWeeklyUnknownReason.LowConfidence -> 0.8f
                else -> 0.95f
            }
            return EngineWeekly(EngineWeeklyField.Unknown(reason), text, confidence, null, 900.microseconds, 800.microseconds,
                charConfidences = if (confidence == null) emptyList() else List(text.length) { confidence })
        }
        fun engineError(detail: String) = EngineWeekly.unknown(EngineWeeklyUnknownReason.EngineError, detail)
        fun cropError() = EngineWeekly.unknown(EngineWeeklyUnknownReason.EngineError, NOT_GRAY)
    }
}

/**
 * The weekly route reads: AP, the quest name and the spot ribbon (JP and KR) and the vault name come from the engine
 * and from nothing else. A refusal, or a text that maps onto no catalogue entry, gives no value (no tap follows).
 */
class WeeklyEngineFirstTest {
    private class Recorder : IReaderDiagnostics {
        override val enabled = true
        override val runId = "run"
        val records = mutableListOf<Triple<String, Map<String, Pattern>, String>>()
        override fun record(reader: String, stem: String, images: Map<String, Pattern>, json: String) {
            records += Triple("$reader/$stem", images, json)
        }
    }

    private val catalogue = listOf("赦免の城", "骸彷徨う教会", "千手千眼", "テリトリー", "花の都")
    private val spots = listOf("未確認座標X-A", "未確認座標X-E", "庵")

    /** One JP or KR panel on a fixed anchor. */
    private class Fixture(server: GameServer = GameServer.Jp.Original) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val loc = mockk<QuestPanelLocations>(relaxed = true)
        val anchor = QuestPanelAnchor(Location(1300, 300))
        private fun crop(name: String, w: Int, h: Int) = mockk<Pattern>(relaxed = true, name = name).also {
            every { it.width } returns w
            every { it.height } returns h
            every { it.grayPixels() } returns null
            every { it.crop(any()) } returns it
        }
        val apCrop = crop("ap", 50, 38)
        val nameCrop = crop("name", 320, 30)
        val spotCrop = crop("spot", 350, 32)
        init {
            val mark = mockk<Pattern>(relaxed = true).also { every { it.width } returns 100; every { it.height } returns 80 }
            every { api.images[Images.FreeQuestLabel, any()] } returns mark
            every { api.prefs.gameServer } returns server
            every { api.useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
            every { loc.scriptArea } returns Region(0, 0, 2560, 1440)
            every { loc.enlargedSpotName } returns Region(400, 936, 700, 64)
            every { with(api) { any<Region>().exists(any(), any(), any()) } } returns true
            every { with(api) { anchor.ap.getPattern(any()) } } returns apCrop
            every { with(api) { anchor.name.getPattern(any()) } } returns nameCrop
            every { with(api) { Region(400, 936, 700, 64).getPattern(any()) } } returns spotCrop
        }

        fun reader(engine: WeeklyEngine, recorder: WeeklyEngineRecorder = WeeklyEngineRecorder.off(api)) =
            QuestPanelReader(api, loc, engine = engine, recorder = recorder)
    }

    private fun read(f: Fixture, engine: WeeklyEngine, server: GameServer = GameServer.Jp.Original,
                     recorder: WeeklyEngineRecorder = WeeklyEngineRecorder.off(f.api)): Pair<QuestPanel, SpotReading> {
        val reader = f.reader(engine, recorder)
        val spot = reader.readSpot(server, spots)
        return reader.readAnchored(server, f.anchor, catalogue, spot) to spot
    }

    private fun engine(ap: List<EngineWeekly> = emptyList(), name: List<EngineWeekly> = emptyList(),
                       spot: List<EngineWeekly> = emptyList()) =
        FakeWeeklyEngine(mapOf(WeeklyCrop.PanelAp to ap, WeeklyCrop.Name to name, WeeklyCrop.Spot to spot))

    /** A KR catalogue with KR-30's name and close pairs the KR catalogue holds (issue #795). */
    private val krCatalogue = listOf("피가 끓어오르는 광연", "꽃의 도시", "비의 도시", "윅스 아일랜드", "영역", "한계 영역")
    private val krSpots = listOf("미확인좌표 X-A", "미확인좌표 X-B", "광장", "서쪽 마을", "서쪽 마을 옛터")

    private fun readKr(f: Fixture, engine: WeeklyEngine): Pair<QuestPanel, SpotReading> {
        val reader = f.reader(engine)
        val spot = reader.readSpot(GameServer.Kr, krSpots)
        return reader.readAnchored(GameServer.Kr, f.anchor, krCatalogue, spot) to spot
    }

    private fun krEngine(name: List<EngineWeekly> = emptyList(), spot: List<EngineWeekly> = emptyList(), koreanWhy: String? = null) =
        FakeWeeklyEngine(mapOf(WeeklyCrop.PanelAp to listOf(FakeWeeklyEngine.ap(19)), WeeklyCrop.KrName to name,
            WeeklyCrop.KrSpot to spot), koreanWhy = koreanWhy)

    @Test fun `the engine's AP, name and spot are the panel's`() {
        val f = Fixture()
        val e = engine(listOf(FakeWeeklyEngine.ap(9)), listOf(FakeWeeklyEngine.text("千手千眼")), listOf(FakeWeeklyEngine.text("未確認座標X-E")))
        val (panel, spot) = read(f, e)
        assertEquals(9, panel.ap)
        assertEquals("千手千眼", panel.nameText)
        assertEquals("未確認座標X-E", spot.text)
        assertEquals(listOf(OcrText("千手千眼", 99)), panel.rawNames)
        assertEquals("quest-name", QuestPanelMatch.matchBy(panel, "千手千眼", "未確認座標X-E", 1))
    }

    @Test fun `every refusal or unmatched text gives no value, and a panel with none is never matched`() {
        for (answers in listOf(
            Triple(FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.LowConfidence, "21"),
                FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.Blank), FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.CropSize)),
            Triple(FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.Format, "2A"),
                FakeWeeklyEngine.text("見知らぬ城"), FakeWeeklyEngine.text("どこか")),
            Triple(FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.Range, "0"),
                FakeWeeklyEngine.text("赦免の城", 0.79f), FakeWeeklyEngine.text("庵", 0.79f)),
        )) {
            val (panel, spot) = read(Fixture(), engine(listOf(answers.first), listOf(answers.second), listOf(answers.third)))
            assertNull(panel.ap, "$answers")
            assertNull(panel.nameText, "$answers")
            assertNull(spot.text, "$answers")
            // The panel's verdicts: no name and no spot is no match, whatever the target.
            for (target in catalogue) {
                assertNull(QuestPanelMatch.matchBy(panel, target, "庵", 1), target)
                assertEquals("NameMismatch", QuestPanelMatch.label(QuestPanelMatch.strictVerdict(panel, 21, target, GameServer.Jp.Original)))
            }
        }
    }

    @Test fun `an unavailable engine is not asked and every value is empty`() {
        val e = FakeWeeklyEngine(why = "this run has no engine")
        val (panel, spot) = read(Fixture(), e)
        assertEquals(QuestPanel(true, null, null, null), panel.copy(nameCells = null, nameWidthPx = null))
        assertNull(spot.text)
        assertTrue(e.reads.isEmpty())
    }

    private val kr = { Fixture(GameServer.Kr) }

    @Test fun `KR names and spots go to the Korean recogniser`() {
        val f = kr()
        val e = krEngine(listOf(FakeWeeklyEngine.text("피가 끓어오르는 광연")), listOf(FakeWeeklyEngine.text("<미확인좌표 X-A>")))
        val (panel, spot) = readKr(f, e)
        assertEquals(19, panel.ap)
        assertEquals("피가끓어오르는광연", panel.nameText)
        assertEquals("미확인좌표X-A", spot.text)
        assertEquals(listOf(WeeklyCrop.KrSpot, WeeklyCrop.PanelAp, WeeklyCrop.KrName), e.reads)
        assertEquals("quest-name", QuestPanelMatch.matchBy(panel, "피가 끓어오르는 광연", "미확인좌표 X-A", 1))
    }

    @Test fun `KR names and spots the engine does not answer give no value`() {
        for (answers in listOf(
            FakeWeeklyEngine.text("피가 끓어오르는 광연", 0.79f) to FakeWeeklyEngine.text("광장", 0.79f),
            FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.Blank) to FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.CropSize),
            FakeWeeklyEngine.text("없는 이름") to FakeWeeklyEngine.text("어딘가"),
        )) {
            val (panel, spot) = readKr(kr(), krEngine(listOf(answers.first), listOf(answers.second)))
            assertEquals(19, panel.ap, "$answers")
            assertNull(panel.nameText, "$answers")
            assertNull(spot.text, "$answers")
        }
    }

    @Test fun `without the Korean recogniser KR names and spots are not asked and give no value`() {
        val e = krEngine(koreanWhy = "the Korean OCR model could not be prepared: FileNotFoundException: ocr/korean-ocr-model.properties")
        val (panel, spot) = readKr(kr(), e)
        // The AP still comes from the engine; the Korean kinds were asked about and never read.
        assertEquals(19, panel.ap)
        assertNull(panel.nameText)
        assertNull(spot.text)
        assertEquals(listOf(WeeklyCrop.PanelAp), e.reads)
        assertEquals(listOf(WeeklyCrop.KrSpot, WeeklyCrop.KrName), e.asked.filter { it.isKorean })
    }

    @Test fun `with the route's engine a failed Korean recogniser ends the KR read before any value is used`() {
        val why = "the Korean OCR model could not be prepared"
        val e = RunEndingWeeklyEngine(krEngine(koreanWhy = why))
        val f = kr()
        assertEquals(why, assertFailsWith<EngineUnavailableException> { f.reader(e).readSpot(GameServer.Kr, krSpots) }.reason)
        assertEquals(why, assertFailsWith<EngineUnavailableException> { f.reader(e).readAnchored(GameServer.Kr, f.anchor, krCatalogue) }.reason)
    }

    @Test fun `the KR catalogue rule keeps close KR names apart`() {
        fun kr(text: String, confidence: Float, catalogue: Collection<String>, chars: List<Float>? = null,
               normalize: (String) -> String = QuestPanelMatch::normalizedName,
               candidates: List<List<EngineCandidate>>? = null): String? {
            val c = chars ?: List(text.codePointCount(0, text.length)) { confidence }
            return QuestPanelMatch.engineCatalogueMatch(text, confidence, c, candidates ?: FakeWeeklyEngine.candidatesOf(text, c),
                catalogue, normalize, QuestPanelMatch.KR_ENGINE_VARIANTS)?.entry
        }
        // 꽃의도시 and 비의도시 differ in one syllable: that syllable is weighed against 비 at its step.
        assertEquals("꽃의도시", kr("꽃의 도시", 0.95f, krCatalogue))
        val flower = FakeWeeklyEngine.candidatesOf("꽃의 도시", List(5) { 0.99f })
        assertNull(kr("꽃의 도시", 0.95f, krCatalogue, listOf(0.89f, 0.99f, 0.99f, 0.99f, 0.99f),
            candidates = listOf(step('꽃' to 0.89f, '비' to 0.10f, null to 0.01f)) + flower.drop(1)))
        val weakDo = listOf(0.89f, 0.99f, 0.99f, 0.5f, 0.99f)
        assertEquals("꽃의도시", kr("꽃의 도시", 0.95f, krCatalogue, weakDo,
            candidates = listOf(step('꽃' to 0.89f, '꽂' to 0.10f, null to 0.01f)) +
                FakeWeeklyEngine.candidatesOf("꽃의 도시", weakDo).drop(1)))
        // The jamo pairs of one KR chapter (해적선 / 해적섬): the neighbour's syllable as the second candidate at
        // 0.10 to 0.45 is never taken, at any own probability left.
        val ships = listOf("해적선", "해적섬", "광장")
        for (q in listOf(0.10f, 0.25f, 0.45f)) {
            val (chars, steps) = candidates("해적선", 0.99f, 2 to step('선' to 0.99f - q, '섬' to q, null to 0.01f))
            assertNull(kr("해적선", 0.99f, ships, chars, QuestPanelMatch::normalizedSpot, steps), "$q")
        }
        val (shipChars, shipSteps) = candidates("해적선", 0.99f, 2 to step('선' to 0.95f, '신' to 0.04f, '섬' to 0.005f))
        assertEquals("해적선", kr("해적선", 0.99f, ships, shipChars, QuestPanelMatch::normalizedSpot, shipSteps))
        // 영역 is 한계영역 with characters left out; dropped characters are not guarded (owner, 2026-12-02).
        assertEquals("영역", kr("영역", 0.99f, krCatalogue))
        assertEquals("한계영역", kr("한계 영역", 0.99f, krCatalogue))
        // The measured 윅 to 웍 confusion is one edit from its name and three or more from every other.
        assertEquals("윅스아일랜드", kr("웍스 아일랜드", 0.98755f, krCatalogue))
        assertNull(kr("웍스 아일랜드", 0.7999f, krCatalogue))
        // The ribbon's outline marks are trimmed, and X-A against X-B needs the letter's own confidence.
        assertEquals("미확인좌표X-A", kr("<미확인좌표 X-A>", 0.95f, krSpots, normalize = QuestPanelMatch::normalizedSpot))
        val xa = FakeWeeklyEngine.candidatesOf("<미확인좌표 X-A>", List(11) { 0.99f }).toMutableList()
        xa[9] = step('A' to 0.6f, 'B' to 0.38f, null to 0.01f)
        assertNull(kr("<미확인좌표 X-A>", 0.95f, krSpots, List(11) { if (it == 9) 0.6f else 0.99f }, QuestPanelMatch::normalizedSpot, xa))
        // The measured ribbon <쥐라 (쥐 0.873, its rest on 뛰 and 뒤): 리옹 and 파리 are two edits away, and neither
        // 리 nor 파 is a candidate; the 0.060 the three leave out is against 쥐 on its own: a share of 0.936, taken.
        val jura = listOf(step('<' to 0.883848f, null to 0.085485f, '«' to 0.019421f), step('쥐' to 0.873453f, '뛰' to 0.043113f,
            '뒤' to 0.023718f), step('라' to 0.997579f, '리' to 0.001458f, '락' to 0.000226f))
        val chapter = listOf("쥐라", "리옹", "파리", "광장")
        assertEquals("쥐라", kr("<쥐라", 0.91829f, chapter, jura.map { it[0].probability }, QuestPanelMatch::normalizedSpot, jura))
        val weakJura = listOf(jura[0], step('쥐' to 0.80f, '뛰' to 0.06f, '뒤' to 0.04f), jura[2])
        assertNull(kr("<쥐라", 0.9f, chapter, weakJura.map { it[0].probability }, QuestPanelMatch::normalizedSpot, weakJura))
        assertEquals("서쪽마을", kr("서쪽 마을", 0.99f, krSpots, normalize = QuestPanelMatch::normalizedSpot))
        // No KR variant fold yet: a JP variant form is not an exact spelling on KR, so it is one edit from its entry
        // (the edit rule); the JP fold spells it exactly.
        val variantCatalogue = listOf("絶佳峡谷", "赦免の城")
        val variantChars = List(4) { 0.88f }
        val variantSteps = FakeWeeklyEngine.candidatesOf("絕佳峡谷", variantChars)
        assertEquals(QuestPanelMatch.EngineRule.Edit, QuestPanelMatch.engineCatalogueMatch("絕佳峡谷", 0.88f, variantChars,
            variantSteps, variantCatalogue, QuestPanelMatch::normalizedName, QuestPanelMatch.KR_ENGINE_VARIANTS)?.rule)
        assertEquals("絶佳峡谷", match("絕佳峡谷", 0.88f, variantCatalogue))
        assertEquals(emptyMap(), QuestPanelMatch.KR_ENGINE_VARIANTS)
    }

    @Test fun `no two KR quest names collide after normalization`() {
        val root = File(System.getProperty("fga.referenceImages")!!)
        val json = Json { ignoreUnknownKeys = true }
        val names = json.parseToJsonElement(File(root, "atlas/weekly-route/KR-quest-names.json").readText()).jsonArray.map { it.jsonPrimitive.content }
        assertTrue(names.size >= 280, "${names.size} KR names")
        val normalized = names.map(QuestPanelMatch::normalizedName).distinct()
        assertEquals(normalized.size, normalized.map { QuestPanelMatch.engineFold(it, QuestPanelMatch.KR_ENGINE_VARIANTS) }.distinct().size)
        assertTrue("피가끓어오르는광연" in normalized)
    }

    @Test fun `the route driver's close ends the route on the reader before anything that can fail`() {
        val reader = mockk<QuestPanelReader>(relaxed = true)
        val diagnostics = mockk<io.github.fate_grand_automata.scripts.weekly.IWeeklyPanelDiagnostics>(relaxed = true)
        every { diagnostics.flushMapLog() } throws IllegalStateException("disk full")
        val driver = io.github.fate_grand_automata.scripts.modules.WeeklyRouteDriver(mockk(relaxed = true), mockk(relaxed = true),
            mockk(relaxed = true), reader, mockk(relaxed = true), mockk(relaxed = true),
            io.github.fate_grand_automata.scripts.models.battle.BattleState(), mockk(relaxed = true), mockk(relaxed = true),
            diagnostics, mockk(relaxed = true))
        kotlin.test.assertFailsWith<IllegalStateException> { driver.close() }
        verify(exactly = 1) { reader.endRoute() }
    }

    @Test fun `the route's end reaches the engine through the reader`() {
        val e = krEngine()
        kr().reader(e).endRoute()
        assertEquals(1, e.routesEnded)
    }

    @Test fun `a weak engine name gives no name, and its text stays in the reading for the log`() {
        val (panel, _) = read(Fixture(), engine(listOf(FakeWeeklyEngine.ap(21)), listOf(FakeWeeklyEngine.text("千手千眼", 0.5f)),
            listOf(FakeWeeklyEngine.text("庵"))))
        assertNull(panel.nameText)
        assertEquals(listOf(OcrText("千手千眼", 50)), panel.rawNames)
    }

    /**
     * The engine catalogue match of [text] with every character at [confidence] unless [chars] says otherwise, and
     * the candidates the engine gives with them unless [candidates] says otherwise.
     */
    private fun matched(text: String, confidence: Float?, catalogue: Collection<String>,
                        normalize: (String) -> String = QuestPanelMatch::normalizedName,
                        chars: List<Float> = List(text.codePointCount(0, text.length)) { confidence ?: 0f },
                        candidates: List<List<EngineCandidate>> = FakeWeeklyEngine.candidatesOf(text, chars)) =
        QuestPanelMatch.engineCatalogueMatch(text, confidence, chars, candidates, catalogue, normalize)

    private fun match(text: String, confidence: Float?, catalogue: Collection<String>,
                      normalize: (String) -> String = QuestPanelMatch::normalizedName,
                      chars: List<Float> = List(text.codePointCount(0, text.length)) { confidence ?: 0f },
                      candidates: List<List<EngineCandidate>> = FakeWeeklyEngine.candidatesOf(text, chars)) =
        matched(text, confidence, catalogue, normalize, chars, candidates)?.entry

    /** One character's candidates: [own] first, then [rest] (a character, or null for the blank). */
    private fun step(own: Pair<Char, Float>, vararg rest: Pair<Char?, Float>) =
        listOf(EngineCandidate(own.first.code, own.second)) + rest.map { (c, p) -> EngineCandidate(c?.code ?: EngineCandidate.BLANK, p) }

    /** [text]'s candidates as [candidatesOf] gives them, with the steps of [at] replaced. */
    private fun candidates(text: String, confidence: Float, vararg at: Pair<Int, List<EngineCandidate>>): Pair<List<Float>, List<List<EngineCandidate>>> {
        val replaced = at.toMap()
        val base = FakeWeeklyEngine.candidatesOf(text, List(text.length) { confidence })
        val steps = base.indices.map { replaced[it] ?: base[it] }
        return steps.map { it[0].probability } to steps
    }

    /**
     * The real MuMu KR read of the 93020309 name (1.8.3-beta.5, record 367-KrName): 전전긍긍 read as 전전긍금 twelve times at
     * 0.827 over its four characters. The first 긍 is 0.527 against 금 at 0.457, the last 긍 is 0.782 against 긍 at 0.167.
     */
    private val jeonjeonChars = listOf(0.99962807f, 0.9993819f, 0.52737266f, 0.78155094f)
    private val jeonjeonSteps = listOf(
        listOf(EngineCandidate(51204, 0.99962807f), EngineCandidate(51200, 1.1063395E-4f), EngineCandidate(51652, 6.8525165E-5f)),
        listOf(EngineCandidate(51204, 0.9993819f), EngineCandidate(51652, 1.5077612E-4f), EngineCandidate(51312, 9.469123E-5f)),
        listOf(EngineCandidate(44557, 0.52737266f), EngineCandidate(44552, 0.45700052f), EngineCandidate(44277, 0.006670086f)),
        listOf(EngineCandidate(44552, 0.78155094f), EngineCandidate(44557, 0.16718182f), EngineCandidate(44277, 0.045790836f)),
    )

    @Test fun `the edit floor 0 point 80 takes the real read that 0 point 90 refused, and keeps its other refusals`() {
        val names = krCatalogue + "전전긍긍"
        fun read(text: String, chars: List<Float>, catalogue: Collection<String> = names): QuestPanelMatch.EngineCatalogueMatch? =
            QuestPanelMatch.engineCatalogueMatch(text, chars.average().toFloat(), chars, jeonjeonSteps, catalogue,
                QuestPanelMatch::normalizedName, QuestPanelMatch.KR_ENGINE_VARIANTS)
        assertEquals(QuestPanelMatch.EngineCatalogueMatch("전전긍긍", QuestPanelMatch.EngineRule.Edit), read("전전긍금", jeonjeonChars))
        // Under the floor the same read is refused: the compared mean is 0.79 here.
        assertNull(read("전전긍금", listOf(0.99962807f, 0.9993819f, 0.4f, 0.76f)))
        // A second entry two edits from the read is a near neighbour: the one-edit rule does not choose between them.
        assertNull(read("전전긍금", jeonjeonChars, names + "전진긍극"))
        // An entry three edits away is not near.
        assertEquals("전전긍긍", read("전전긍금", jeonjeonChars, names + "전진긍극해")?.entry)
    }

    @Test fun `the catalogue rule takes an exact spelling or one clear edit, and nothing else`() {
        assertEquals("赦免の城", match("赦免の城", 0.80f, catalogue))
        assertNull(match("赦免の城", 0.7999f, catalogue))
        assertEquals("テリトリー", match("テリトリ", 0.80f, catalogue))
        assertNull(match("テリトリ", 0.7999f, catalogue))
        assertNull(match("テリト", 0.99f, catalogue))
        assertEquals("花の都", match("花の", 0.99f, catalogue))
        assertNull(match("赦免の城", Float.NaN, catalogue))
        assertNull(match("赦免の城", null, catalogue))
        assertNull(match(" ", 0.99f, catalogue))
        // One edit from an entry shorter than three characters is too little to tell.
        assertNull(match("庵の", 0.99f, listOf("庵", "赦免の城"), QuestPanelMatch::normalizedSpot))
        // One edit from two entries is ambiguous.
        assertNull(match("花の城", 0.99f, listOf("花の都", "花の街", "赦免の城")))
        assertEquals("未確認座標X-A", match("未確認座標Ｘ－Ａ>", 0.95f, spots, QuestPanelMatch::normalizedSpot))
    }

    @Test fun `the text floors see the compared characters, not the blanks and ribbon glyphs the comparison drops`() {
        // Issue #836, the tablet's 93000703 (real reads): 마수의 둥지 read as 등지 at 0.897 over all six code points, 0.902
        // over the five that stay after the blank goes; the ribbon <검은삼나무숲 at 0.790 over seven, 0.833 over the six.
        val name = "마수의 등지"
        val nameChars = listOf(0.9984995f, 0.9995352f, 0.9999788f, 0.8740213f, 0.5128368f, 0.99901235f)
        assertEquals("마수의둥지", match(name, 0.89732f, listOf("마수의둥지", "검은삼나무숲", "고요한숲"), chars = nameChars))
        val ribbon = "<검은삼나무숲"
        val ribbonChars = listOf(0.53349626f, 0.9853871f, 0.98425424f, 0.7788888f, 0.97452843f, 0.9921258f, 0.28044412f)
        assertEquals("검은삼나무숲", match(ribbon, 0.78988f, listOf("검은삼나무숲", "고요한숲"), QuestPanelMatch::normalizedSpot, ribbonChars))
        // A glyph or blank that scores low no longer holds a good read back, and one that scores high no longer lifts a weak one.
        assertEquals("赦免の城", match("<赦免の城>", 0.767f, catalogue, QuestPanelMatch::normalizedSpot,
            listOf(0.5f, 0.9f, 0.9f, 0.9f, 0.9f, 0.5f)))
        assertNull(match("<赦免の城>", 0.85f, catalogue, QuestPanelMatch::normalizedSpot,
            listOf(0.99f, 0.78f, 0.78f, 0.78f, 0.78f, 0.99f)))
        // The edit floor (0.80) reads the same base: 0.78 over the characters that stay, with a blank at 0.99 around them.
        assertNull(match("テリトリ ", 0.91f, catalogue, chars = listOf(0.78f, 0.78f, 0.78f, 0.78f, 0.99f)))
        assertEquals("テリトリー", match("テリトリ ", 0.85f, catalogue, chars = listOf(0.92f, 0.92f, 0.92f, 0.92f, 0.1f)))
        // A dash fold maps the character onto another one; it does not drop it from the mean (0.742 with it, 0.82 without).
        assertNull(match("未確認座標Ｘ－Ａ", 0.80f, listOf("未確認座標X-A", "庵"), QuestPanelMatch::normalizedSpot,
            listOf(0.82f, 0.82f, 0.82f, 0.82f, 0.82f, 0.82f, 0.2f, 0.82f)))
    }

    @Test fun `without per-character confidences that line up with the text the whole-text confidence stays`() {
        // A list of another length is no per-character reading: neither rescues a low read nor sinks a good one.
        assertEquals("赦免の城", match("赦免の城", 0.85f, catalogue, chars = listOf(0.1f, 0.1f, 0.1f)))
        assertNull(match("赦免の城", 0.75f, catalogue, chars = listOf(0.99f, 0.99f, 0.99f)))
        assertEquals("赦免の城", match("赦免の城", 0.85f, catalogue, chars = emptyList()))
        assertNull(match("赦免の城", 0.75f, catalogue, chars = emptyList()))
    }

    @Test fun `the compared base moves only the text floors, and a jamo pair still has to be separated`() {
        // KR spots one jamo apart (war 103). The compared mean of 해적섬 below is 0.86, over the exact floor, so only the
        // separating rule is left to refuse it: 섬 0.60 against 선 0.35 is a share of 0.63.
        val pair = listOf("해적선", "해적섬")
        val (weakChars, weakSteps) = candidates("해적섬", 0.99f, 2 to step('섬' to 0.60f, '선' to 0.35f, '샘' to 0.02f))
        assertNull(match("<해적섬", 0.80f, pair, QuestPanelMatch::normalizedSpot, listOf(0.3f) + weakChars, listOf(step('<' to 0.3f, null to 0.3f)) + weakSteps))
        // The real read of 해적선 (선 0.976, 신 0.0136, 션 0.0033) is taken, with the glyph at 0.752 left out of the mean.
        val real = listOf(0.7523f, 0.9932f, 0.9763f, 0.976f)
        val realSteps = listOf(step('<' to 0.7523f, null to 0.1513f, '«' to 0.0783f), step('해' to 0.9932f, 'H' to 0.0031f, '행' to 0.0011f),
            step('적' to 0.9763f, '직' to 0.0044f, null to 0.0041f), step('선' to 0.976f, '신' to 0.0136f, '션' to 0.0033f))
        assertEquals("해적선", match("<해적선", 0.92446f, pair, QuestPanelMatch::normalizedSpot, real, realSteps))
    }

    @Test fun `a character that tells an entry from a close neighbour is weighed against the neighbour's`() {
        val village = listOf("壁の村", "梟の村", "悴む教会")
        // The measured real crop: 梟 0.718, its rest on 泉 (not a catalogue character) and 枭. 壁 is not listed, so the
        // 0.046 the three leave out may all be 壁 (or 獣/獸 of the two-edit 獣の街): a share of 0.940, taken.
        val real = step('梟' to 0.717785f, '泉' to 0.216018f, '枭' to 0.020648f)
        val (chars, steps) = candidates("梟の村", 0.99f, 0 to real)
        assertEquals(QuestPanelMatch.EngineCatalogueMatch("梟の村", QuestPanelMatch.EngineRule.ExactSeparated),
            matched("梟の村", 0.90581f, village, chars = chars, candidates = steps))
        val (sure, sureSteps) = candidates("梟の村", 0.99f, 0 to step('梟' to 0.96f, '泉' to 0.02f, '枭' to 0.015f))
        assertEquals(QuestPanelMatch.EngineCatalogueMatch("梟の村", QuestPanelMatch.EngineRule.ExactSeparated),
            matched("梟の村", 0.95f, village, chars = sure, candidates = sureSteps))
        // The same character with its rest on the neighbour's 壁, at 0.10 to 0.45, is never taken.
        for (q in listOf(0.10f, 0.20f, 0.30f, 0.45f)) {
            val (c, s) = candidates("梟の村", 0.99f, 0 to step('梟' to 0.99f - q, '壁' to q, '泉' to 0.01f))
            assertNull(match("梟の村", 0.95f, village, chars = c, candidates = s), "$q")
        }
        // 壁 absent: the classes not listed, 1 - (0.70 + 0.21 + 0.01) = 0.08, bound it; a share of 0.897.
        val (c1, s1) = candidates("梟の村", 0.99f, 0 to step('梟' to 0.70f, '泉' to 0.21f, '枭' to 0.01f))
        assertNull(match("梟の村", 0.95f, village, chars = c1, candidates = s1))
        // The same three summing to one leave nothing out.
        val (c1b, s1b) = candidates("梟の村", 0.99f, 0 to step('梟' to 0.75f, '泉' to 0.24f, '枭' to 0.01f))
        assertEquals("梟の村", match("梟の村", 0.95f, village, chars = c1b, candidates = s1b))
        // Its own probability below 0.5 is not taken even when the share would hold.
        val (c2, s2) = candidates("梟の村", 0.99f, 0 to step('梟' to 0.49f, '泉' to 0.48f, '枭' to 0.01f))
        assertNull(match("梟の村", 0.95f, village, chars = c2, candidates = s2))
        val (c3, s3) = candidates("梟の村", 0.99f, 0 to step('梟' to 0.51f, '泉' to 0.48f, '枭' to 0.01f))
        assertEquals("梟の村", match("梟の村", 0.95f, village, chars = c3, candidates = s3))
        // Without the neighbour the same weak character tells nothing apart, and the text confidence decides.
        assertEquals(QuestPanelMatch.EngineCatalogueMatch("梟の村", QuestPanelMatch.EngineRule.Exact),
            matched("梟の村", 0.91f, listOf("梟の村", "悴む教会"), chars = c1, candidates = s1))
        // A neighbour two edits away is weighed at each of its positions on its own as well: one weak position fails.
        val two = listOf("花の都", "雨の京", "赦免の城")
        val (c4, s4) = candidates("花の都", 0.99f, 2 to step('都' to 0.60f, '京' to 0.39f, null to 0.01f))
        assertNull(match("花の都", 0.95f, two, chars = c4, candidates = s4))
        val (c5, s5) = candidates("花の都", 0.99f, 0 to step('花' to 0.60f, '雨' to 0.39f, null to 0.01f),
            2 to step('都' to 0.60f, '京' to 0.39f, null to 0.01f))
        assertNull(match("花の都", 0.95f, two, chars = c5, candidates = s5))
        // Where the neighbour lacks the character (花の都 against 花都), the blank is its rival.
        val short = listOf("花の都", "花都", "赦免の城")
        val (c6, s6) = candidates("花の都", 0.99f, 1 to step('の' to 0.80f, null to 0.19f, 'ノ' to 0.01f))
        assertNull(match("花の都", 0.95f, short, chars = c6, candidates = s6))
        val (c7, s7) = candidates("花の都", 0.99f, 1 to step('の' to 0.80f, 'ノ' to 0.19f, null to 0.01f))
        assertEquals("花の都", match("花の都", 0.95f, short, chars = c7, candidates = s7))
        // Confidences or candidates that do not fit the text never separate.
        assertNull(match("梟の村", 0.99f, village, chars = listOf(0.99f, 0.99f)))
        assertNull(match("梟の村", 0.99f, village, candidates = emptyList()))
        assertNull(match("梟の村", 0.99f, village, candidates = steps.take(2)))
        // Two candidates leave nothing to bound the classes not listed: 0.99 against 0.009 is not taken.
        val twoSteps = listOf(step('梟' to 0.99f, '泉' to 0.009f)) + steps.drop(1)
        assertNull(match("梟の村", 0.99f, village, chars = twoSteps.map { it[0].probability }, candidates = twoSteps))
        val threeSteps = listOf(step('梟' to 0.99f, '泉' to 0.009f, '枭' to 0.001f)) + steps.drop(1)
        assertEquals("梟の村", match("梟の村", 0.99f, village, chars = threeSteps.map { it[0].probability }, candidates = threeSteps))
        assertEquals("赦免の城", match("赦免の城", 0.99f, catalogue, chars = emptyList(), candidates = emptyList()))
    }

    @Test fun `a variant form among the candidates counts as the character itself`() {
        // The measured real ribbon 涙の河: 涙 0.881, 淚 0.095. Its chapter neighbour 秋の河 is one edit away.
        val river = listOf("涙の河", "秋の河", "森")
        val real = step('涙' to 0.881403f, '淚' to 0.095184f, '浜' to 0.010447f)
        val (chars, steps) = candidates("涙の河", 0.99f, 0 to real)
        assertEquals("涙の河", match("涙の河", 0.96046f, river, QuestPanelMatch::normalizedSpot, chars, steps))
        // With its rest on the neighbour's 秋 it is not taken, whatever its variant form adds.
        val (c1, s1) = candidates("涙の河", 0.99f, 0 to step('涙' to 0.50f, '淚' to 0.39f, '秋' to 0.11f))
        assertNull(match("涙の河", 0.96f, river, QuestPanelMatch::normalizedSpot, c1, s1))
        // The variant sum is what lifts a character over the own floor: 0.48 + 0.48 with nothing left out.
        val (c2, s2) = candidates("涙の河", 0.99f, 0 to step('涙' to 0.48f, '淚' to 0.48f, '浜' to 0.04f))
        assertEquals("涙の河", match("涙の河", 0.96f, river, QuestPanelMatch::normalizedSpot, c2, s2))
        val (c3, s3) = candidates("涙の河", 0.99f, 0 to step('涙' to 0.48f, '浜' to 0.48f, '〇' to 0.04f))
        assertNull(match("涙の河", 0.96f, river, QuestPanelMatch::normalizedSpot, c3, s3))
        // A variant form of the neighbour's character counts for the neighbour.
        val stairs = listOf("隠れ村", "涙れ村", "森")
        val (c4, s4) = candidates("隠れ村", 0.99f, 0 to step('隠' to 0.85f, '淚' to 0.14f, '浜' to 0.01f))
        assertNull(match("隠れ村", 0.96f, stairs, QuestPanelMatch::normalizedSpot, c4, s4))
        val (c5, s5) = candidates("隠れ村", 0.99f, 0 to step('隠' to 0.90f, '隱' to 0.09f, '隐' to 0.01f))
        assertEquals("隠れ村", match("隠れ村", 0.96f, stairs, QuestPanelMatch::normalizedSpot, c5, s5))
    }

    @Test fun `a character the engine dropped is not weighed, one it added is`() {
        // Owner decision (2026-12-02): a neighbour that is the read with characters added gives nothing to weigh.
        val inside = listOf("黒い森", "黒い杉の森", "赦免の城")
        assertEquals("黒い森", match("黒い森", 0.99f, inside))
        // With another neighbour to weigh (白い森), the added characters still add nothing to weigh.
        assertEquals("黒い森", match("黒い森", 0.99f, inside + "白い森"))
        val spots = listOf("西の村", "西の村跡", "隠れ村", "アトラス院")
        assertEquals("西の村", match("西の村", 0.99f, spots, QuestPanelMatch::normalizedSpot))
        assertEquals("西の村跡", match("西の村跡", 0.99f, spots, QuestPanelMatch::normalizedSpot))
        val names = listOf("テリトリ", "テリトリー", "赦免の城")
        assertEquals("テリトリ", match("テリトリ", 0.99f, names))
        assertEquals("大穴", match("大穴", 0.99f, listOf("大穴", "大穴東側", "赦免の城"), QuestPanelMatch::normalizedSpot))
        // 西の村跡 read where the ribbon is 西の村: at 跡's step 村 (the character before it, which the decoder would
        // merge into its run) at 0.30 emits nothing, so 跡 is weighed against it.
        val merged = candidates("西の村跡", 0.99f, 3 to step('跡' to 0.69f, '村' to 0.30f, null to 0.01f))
        assertNull(match("西の村跡", 0.99f, spots, QuestPanelMatch::normalizedSpot, merged.first, merged.second))
        val sure = candidates("西の村跡", 0.99f, 3 to step('跡' to 0.97f, '路' to 0.02f, '村' to 0.01f))
        assertEquals("西の村跡", match("西の村跡", 0.99f, spots, QuestPanelMatch::normalizedSpot, sure.first, sure.second))
    }

    @Test fun `the differing positions are every character some optimal alignment changes`() {
        assertEquals(setOf(0), QuestPanelMatch.differingPositions("梟の村", "壁の村"))
        assertEquals(setOf(4), QuestPanelMatch.differingPositions("テリトリー", "テリトリ"))
        assertEquals(emptySet(), QuestPanelMatch.differingPositions("テリトリ", "テリトリー"))
        assertEquals(setOf(0, 1), QuestPanelMatch.differingPositions("aab", "ab"))
        assertEquals(setOf(1, 2), QuestPanelMatch.differingPositions("花の都", "花都京"))
        assertEquals(mapOf(0 to setOf<Char?>('壁')), QuestPanelMatch.separatingRivals("梟の村", "壁の村"))
        assertEquals(mapOf(4 to setOf<Char?>(null)), QuestPanelMatch.separatingRivals("テリトリー", "テリトリ"))
        assertEquals(mapOf(0 to setOf<Char?>(null), 1 to setOf<Char?>(null)), QuestPanelMatch.separatingRivals("aab", "ab"))
        // A mixed alignment: の dropped or read as 都, then 都 read as 京.
        assertEquals(mapOf(1 to setOf<Char?>(null, '都'), 2 to setOf<Char?>('京')), QuestPanelMatch.separatingRivals("花の都", "花都京"))
        // A transposition is two edits: each character substituted, or dropped and added again elsewhere.
        assertEquals(mapOf(0 to setOf<Char?>(null, 'b'), 1 to setOf<Char?>(null, 'a')), QuestPanelMatch.separatingRivals("ab", "ba"))
        assertEquals(mapOf(0 to setOf<Char?>('村'), 2 to setOf<Char?>('梟')), QuestPanelMatch.separatingRivals("梟の村", "村の梟"))
    }

    @Test fun `a text that spells an entry outside a spot's scope stays that entry and is a mismatch`() {
        val scope = listOf("壁の村", "悴む教会")
        val whole = listOf("壁の村", "悴む教会", "梟の村", "赦免の城")
        val f = Fixture()
        val reader = f.reader(engine(listOf(FakeWeeklyEngine.ap(21)), listOf(FakeWeeklyEngine.text("梟の村", 0.95f))))
        val panel = reader.readAnchored(GameServer.Jp.Original, f.anchor, whole, null, scope)
        assertEquals("梟の村", panel.nameText)
        assertNull(QuestPanelMatch.matchBy(panel, "壁の村", "", 2))
        assertEquals("NameMismatch", QuestPanelMatch.label(QuestPanelMatch.strictVerdict(panel, 21, "壁の村", GameServer.Jp.Original)))
        // The edit rule's margin counts the entries outside the scope too: 花の is one edit from 花の都 in the scope
        // and two from 雨の都 outside it, so it maps onto neither.
        assertNull(match("花の", 0.99f, listOf("花の都", "赦免の城", "雨の都")))
    }

    @Test fun `where a neighbour lacks the character, a class the normalization removes counts as nothing emitted`() {
        // The ribbon <ウル> with its edge > read as ク: the second candidate > emits nothing after the normalization.
        val chapter = listOf("ウル", "ウルク", "森")
        val edge = candidates("<ウルク", 0.99f, 3 to step('ク' to 0.55f, '>' to 0.44f, 'ケ' to 0.005f))
        assertNull(match("<ウルク", 0.99f, chapter, QuestPanelMatch::normalizedSpot, edge.first, edge.second))
        val sure = candidates("<ウルク", 0.99f, 3 to step('ク' to 0.97f, 'ケ' to 0.02f, '>' to 0.005f))
        assertEquals("ウルク", match("<ウルク", 0.99f, chapter, QuestPanelMatch::normalizedSpot, sure.first, sure.second))
        // A space is removed from names: 花の都 against 花都 with a space as the second candidate.
        val names = listOf("花の都", "花都", "赦免の城")
        val space = candidates("花の都", 0.99f, 1 to step('の' to 0.55f, ' ' to 0.44f, 'ノ' to 0.005f))
        assertNull(match("花の都", 0.99f, names, chars = space.first, candidates = space.second))
    }

    @Test fun `the variant sum holds whichever form the engine put first`() {
        val river = listOf("涙の河", "秋の河", "森")
        for ((first, second) in listOf('淚' to '涙', '涙' to '淚')) {
            val text = "${first}の河"
            val (c1, s1) = candidates(text, 0.99f, 0 to step(first to 0.48f, second to 0.48f, '浜' to 0.01f))
            assertEquals("涙の河", match(text, 0.96f, river, QuestPanelMatch::normalizedSpot, c1, s1), "$first")
            val (c2, s2) = candidates(text, 0.99f, 0 to step(first to 0.70f, second to 0.25f, '浜' to 0.04f))
            assertEquals("涙の河", match(text, 0.96f, river, QuestPanelMatch::normalizedSpot, c2, s2), "$first")
            val (c3, s3) = candidates(text, 0.99f, 0 to step(first to 0.48f, '浜' to 0.48f, '〇' to 0.04f))
            assertNull(match(text, 0.96f, river, QuestPanelMatch::normalizedSpot, c3, s3), "$first")
        }
        val (c4, s4) = candidates("古戰場", 0.99f, 1 to step('戰' to 0.6f, '戦' to 0.39f, '〇' to 0.005f))
        assertEquals("古戦場", match("古戰場", 0.95f, listOf("古戦場", "古城場", "赦免の城"), chars = c4, candidates = s4))
    }

    @Test fun `a code point that does not stay one character never separates`() {
        // Ⅱ expands to II under NFKC: its one candidate list cannot be told apart per character.
        val numerals = listOf("第II", "第IV", "赦免の城")
        val (c1, s1) = candidates("第Ⅱ", 0.99f, 1 to step('Ⅱ' to 0.55f, 'Ⅳ' to 0.44f, 'Ⅰ' to 0.005f))
        assertNull(match("第Ⅱ", 0.99f, numerals, chars = c1, candidates = s1))
        assertNull(match("第Ⅱ", 0.99f, numerals))
        // The same entry read in plain letters separates when its letters are sure, and a candidate that expands
        // (Ⅳ) counts against every rival.
        val (c2, s2) = candidates("第II", 0.99f, 2 to step('I' to 0.97f, 'V' to 0.02f, '〇' to 0.005f))
        assertEquals("第II", match("第II", 0.99f, numerals, chars = c2, candidates = s2))
        val (c3, s3) = candidates("第II", 0.99f, 2 to step('I' to 0.85f, 'Ⅳ' to 0.14f, '〇' to 0.005f))
        assertNull(match("第II", 0.99f, numerals, chars = c3, candidates = s3))
        // A character outside the Basic Multilingual Plane is two chars in a Kotlin string.
        val wide = "𠮷の村"
        val chars = List(wide.codePointCount(0, wide.length)) { 0.99f }
        val steps = wide.codePoints().toArray().map { listOf(EngineCandidate(it, 0.99f), EngineCandidate(EngineCandidate.BLANK, 0.005f),
            EngineCandidate('〇'.code, 0.004f)) }
        assertNull(match(wide, 0.99f, listOf("𠮷の村", "吉の村", "森"), chars = chars, candidates = steps))
    }

    @Test fun `a character with several neighbours holds against all of them together`() {
        // Seven ribbons X-A to X-G: A at 0.51 with no sibling above 0.026 passes each pair, not all of them together.
        val coordinates = listOf("X-A", "X-B", "X-C", "X-D", "X-E", "X-F", "X-G")
        val (c1, s1) = candidates("X-A", 0.99f, 2 to step('A' to 0.51f, '〇' to 0.30f, 'B' to 0.026f))
        assertNull(match("X-A", 0.99f, coordinates, QuestPanelMatch::normalizedSpot, c1, s1))
        val (c2, s2) = candidates("X-A", 0.99f, 2 to step('A' to 0.97f, 'B' to 0.02f, 'C' to 0.005f))
        assertEquals("X-A", match("X-A", 0.99f, coordinates, QuestPanelMatch::normalizedSpot, c2, s2))
        // Listed siblings add up with what the three leave out: 0.88 against 0.06 + 0.03 + 0.03, 0.88.
        val (c3, s3) = candidates("X-A", 0.99f, 2 to step('A' to 0.88f, 'C' to 0.06f, 'B' to 0.03f))
        assertNull(match("X-A", 0.99f, coordinates, QuestPanelMatch::normalizedSpot, c3, s3))
    }

    @Test fun `what the three candidates leave out bounds every absent rival, however many classes it has`() {
        // The verifier's construction: A 0.80 with its fullwidth Ａ 0.05 and an unrelated R 0.03; B and Ｂ may hold
        // 0.06 each outside the three. The 0.12 left out bounds both: 0.85 against 0.12, 0.876.
        val xs = listOf("未確認座標X-A", "未確認座標X-B", "未確認座標X-C", "未確認座標X-D", "未確認座標X-E", "未確認座標X-F", "未確認座標X-G")
        val split = candidates("未確認座標X-A", 0.99f, 7 to step('A' to 0.80f, 'Ａ' to 0.05f, 'R' to 0.03f))
        assertNull(match("未確認座標X-A", 0.97f, xs, QuestPanelMatch::normalizedSpot, split.first, split.second))
        val listed = candidates("未確認座標X-A", 0.99f, 7 to step('A' to 0.80f, 'Ａ' to 0.05f, 'B' to 0.03f))
        assertNull(match("未確認座標X-A", 0.97f, xs, QuestPanelMatch::normalizedSpot, listed.first, listed.second))
        // A, Ａ and the blank make up the whole step: nothing is left out, B holds 0.
        val whole = candidates("未確認座標X-A", 0.99f, 7 to step('A' to 0.90f, 'Ａ' to 0.06f, null to 0.04f))
        assertEquals("未確認座標X-A", match("未確認座標X-A", 0.97f, xs, QuestPanelMatch::normalizedSpot, whole.first, whole.second))
    }

    @Test fun `nothing emitted is the blank or any class the normalization removes`() {
        // 西の村跡 against 西の村: 跡's step with a space, an ideographic space or an end mark at 0.18 could be 西の村.
        val chapter = listOf("西の村", "西の村跡", "東の村", "隠れ村", "アトラス院")
        for (removed in listOf(' '.code, 0x3000, '.'.code)) {
            val steps = FakeWeeklyEngine.candidatesOf("西の村跡", List(4) { 0.99f }).toMutableList()
            steps[3] = listOf(EngineCandidate('跡'.code, 0.80f), EngineCandidate(removed, 0.18f), EngineCandidate(EngineCandidate.BLANK, 0.01f))
            assertNull(match("西の村跡", 0.94f, chapter, QuestPanelMatch::normalizedSpot, steps.map { it[0].probability }, steps), "$removed")
        }
        val steps = FakeWeeklyEngine.candidatesOf("西の村跡", List(4) { 0.99f }).toMutableList()
        steps[3] = listOf(EngineCandidate('跡'.code, 0.97f), EngineCandidate('路'.code, 0.02f), EngineCandidate(' '.code, 0.01f))
        assertEquals("西の村跡", match("西の村跡", 0.99f, chapter, QuestPanelMatch::normalizedSpot, steps.map { it[0].probability }, steps))
    }

    @Test fun `a neighbour that can be read in several ways counts every way`() {
        // ウル from ウルル: either ル dropped. Each alone is 0.08 against 0.92; the two together 0.16, a share of 0.852.
        val names = listOf("ウルル", "ウル", "赦免の城")
        val drop = step('ル' to 0.92f, null to 0.08f, '〇' to 0.0f)
        val either = candidates("ウルル", 0.99f, 1 to drop, 2 to drop)
        assertNull(match("ウルル", 0.99f, names, chars = either.first, candidates = either.second))
        val one = candidates("ウルル", 0.99f, 2 to drop)
        assertEquals("ウルル", match("ウルル", 0.99f, names, chars = one.first, candidates = one.second))
        assertEquals(setOf(setOf(1), setOf(2)), QuestPanelMatch.alignmentPositions("ウルル", "ウル"))
    }

    @Test fun `a neighbour with an added character is weighed at the read's positions only`() {
        // 壁の村 becomes 辺境の村 with 壁 read as 境 (or 辺) and the other character added: weighed at 壁 only.
        val names = listOf("壁の村", "辺境の村", "赦免の城")
        val firm = candidates("壁の村", 0.99f, 0 to step('壁' to 0.89f, '璧' to 0.10f, null to 0.01f))
        assertEquals("壁の村", match("壁の村", 0.95f, names, chars = firm.first, candidates = firm.second))
        val weak = candidates("壁の村", 0.99f, 0 to step('壁' to 0.80f, '境' to 0.19f, null to 0.01f))
        assertNull(match("壁の村", 0.95f, names, chars = weak.first, candidates = weak.second))
        assertEquals(setOf(setOf(1), setOf(1, 2)), QuestPanelMatch.alignmentPositions("花の都", "花都京"))
        assertEquals(setOf(setOf(0), setOf(1), setOf(0, 1)), QuestPanelMatch.alignmentPositions("ab", "ba"))
        assertEquals(setOf(setOf(0, 2)), QuestPanelMatch.alignmentPositions("梟の村", "獣の街"))
        assertEquals(setOf(setOf(0)), QuestPanelMatch.alignmentPositions("壁の村", "辺境の村"))
        assertEquals(setOf(emptySet<Int>()), QuestPanelMatch.alignmentPositions("西の村", "西の村跡"))
    }

    @Test fun `nothing emitted counts against a substituted character too`() {
        // 梟 0.51 with the blank 0.48: a step next to it that the blank won may hold 壁, so the share is 0.51.
        val village = listOf("壁の村", "梟の村", "悴む教会")
        val blank = candidates("梟の村", 0.99f, 0 to step('梟' to 0.51f, null to 0.48f, '泉' to 0.01f))
        assertNull(match("梟の村", 0.95f, village, chars = blank.first, candidates = blank.second))
        // The character next to it (の) as a candidate is a repeat the decoder would merge: nothing as well.
        val repeat = candidates("梟の村", 0.99f, 0 to step('梟' to 0.85f, 'の' to 0.14f, '泉' to 0.01f))
        assertNull(match("梟の村", 0.95f, village, chars = repeat.first, candidates = repeat.second))
        // A ribbon mark the normalization removes is nothing at an inner character's step too.
        val marks = listOf("神の村岩", "神の岩", "森")
        val inner = candidates("神の村岩", 0.99f, 2 to step('村' to 0.69f, '.' to 0.30f, null to 0.01f))
        assertNull(match("神の村岩", 0.99f, marks, QuestPanelMatch::normalizedSpot, inner.first, inner.second))
        val clear = candidates("神の村岩", 0.99f, 2 to step('村' to 0.98f, '林' to 0.01f, '.' to 0.005f))
        assertEquals("神の村岩", match("神の村岩", 0.99f, marks, QuestPanelMatch::normalizedSpot, clear.first, clear.second))
        // The same mark where the neighbour has another character there (神の林岩) rather than none.
        val swapped = listOf("神の村岩", "神の林岩", "森")
        assertNull(match("神の村岩", 0.99f, swapped, QuestPanelMatch::normalizedSpot, inner.first, inner.second))
        val plain = candidates("神の村岩", 0.99f, 2 to step('村' to 0.98f, '杉' to 0.015f, '.' to 0.005f))
        assertEquals("神の村岩", match("神の村岩", 0.99f, swapped, QuestPanelMatch::normalizedSpot, plain.first, plain.second))
    }

    @Test fun `every position holds on its own as well as jointly`() {
        // Two positions against 雨の京: (0.95, 0.51) passes the product barely, (0.82, 0.82) passes it at 0.954; each
        // position alone does not.
        val two = listOf("花の都", "雨の京", "赦免の城")
        val a = candidates("花の都", 0.99f, 0 to step('花' to 0.95f, '雨' to 0.04f, null to 0.01f), 2 to step('都' to 0.51f, '京' to 0.48f, null to 0.01f))
        assertNull(match("花の都", 0.95f, two, chars = a.first, candidates = a.second))
        val b = candidates("花の都", 0.99f, 0 to step('花' to 0.82f, '雨' to 0.18f, '〇' to 0.0f), 2 to step('都' to 0.82f, '京' to 0.18f, '〇' to 0.0f))
        assertNull(match("花の都", 0.95f, two, chars = b.first, candidates = b.second))
        val c = candidates("花の都", 0.99f, 0 to step('花' to 0.96f, '雨' to 0.04f, '〇' to 0.0f), 2 to step('都' to 0.96f, '京' to 0.04f, '〇' to 0.0f))
        assertEquals("花の都", match("花の都", 0.95f, two, chars = c.first, candidates = c.second))
    }

    @Test fun `candidates that are not a distribution give no answer`() {
        val village = listOf("壁の村", "梟の村", "悴む教会")
        val above = candidates("梟の村", 0.99f, 0 to step('梟' to 0.60f, '泉' to 0.50f, '枭' to 0.10f))
        assertNull(match("梟の村", 0.95f, village, chars = above.first, candidates = above.second))
        val negative = candidates("梟の村", 0.99f, 0 to step('梟' to 0.99f, '泉' to 0.02f, '枭' to -0.01f))
        assertNull(match("梟の村", 0.95f, village, chars = negative.first, candidates = negative.second))
        // Float rounding just above 1 is a distribution, and nothing is left out.
        val rounding = candidates("梟の村", 0.99f, 0 to step('梟' to 0.97f, '泉' to 0.0305f, '枭' to 0.0f))
        assertEquals("梟の村", match("梟の村", 0.95f, village, chars = rounding.first, candidates = rounding.second))
    }

    @Test fun `variant kanji the engine reads fold onto the catalogue's spelling`() {
        val names = listOf("絶佳峡谷", "豊穣祈願", "大地と豊穣の都", "赦免の城")
        assertEquals("絶佳峡谷", match("絕佳峡谷", 0.95f, names))
        assertEquals("豊穣祈願", match("豊穰祈願", 0.88f, names))
        assertEquals("大地と豊穣の都", match("大地と豊穰の", 0.95f, names))
        assertEquals("神獣の庭", match("神獸の庭", 0.95f, listOf("神獣の庭", "赦免の城")))
        assertEquals("涙の河", match("淚の河", 0.95f, listOf("涙の河", "森"), QuestPanelMatch::normalizedSpot))
        assertEquals("隠れ村", match("隱れ村", 0.95f, listOf("隠れ村", "森"), QuestPanelMatch::normalizedSpot))
        assertEquals("古戦場", match("古戰場", 0.95f, listOf("古戦場", "赦免の城")))
        assertEquals(mapOf('絕' to '絶', '穰' to '穣', '獸' to '獣', '淚' to '涙', '隱' to '隠', '戰' to '戦'), QuestPanelMatch.ENGINE_VARIANTS)
    }

    @Test fun `no two JP quest or spot names fold onto the same spelling`() {
        val root = File(System.getProperty("fga.referenceImages")!!)
        val json = Json { ignoreUnknownKeys = true }
        val names = json.parseToJsonElement(File(root, "atlas/weekly-route/JP-quest-names.json").readText()).jsonArray.map { it.jsonPrimitive.content }
        assertEquals(302, names.size)
        val spots = mutableSetOf<String>()
        fun collect(e: JsonElement) {
            when (e) {
                is JsonObject -> e.forEach { (key, value) ->
                    if (key == "spotNames") spots += value.jsonArray.map { it.jsonPrimitive.content } else collect(value)
                }
                is JsonArray -> e.forEach(::collect)
                else -> Unit
            }
        }
        collect(json.parseToJsonElement(File(root, "cases/weeklyRoute.json").readText()))
        assertTrue(spots.size >= 30, "${spots.size} spot names")
        for ((list, normalize) in listOf(names to QuestPanelMatch::normalizedName, spots to QuestPanelMatch::normalizedSpot)) {
            val normalized = list.map(normalize).distinct()
            assertEquals(normalized.size, normalized.map(QuestPanelMatch::engineFold).distinct().size)
        }
    }

    @Test fun `a panel matches by its name or its ribbon only, never by a picture`() {
        val driver = io.github.fate_grand_automata.scripts.modules.WeeklyRouteDriver
        fun quest(id: Int, name: String, spot: String, ap: Int, free: Int) =
            io.github.fate_grand_automata.scripts.weekly.RouteQuest(id, 303, 303, "", spot, name, ap, "free", "repeatLast", spotFreeQuests = free)
        val senju = quest(93020303, "千手千眼", "庵", 21, 1)
        val others = listOf(quest(93020305, "合戦場", "合戦場", 21, 1), quest(93000709, "豊穣祈願", "豊かな海", 9, 2),
            quest(93031004, "涙の河", "涙の河", 40, 1))
        val panels = listOf(QuestPanel(true, 21, null, null), QuestPanel(true, null, null, null),
            QuestPanel(true, 21, 4.0, 73, spotText = "庵"), QuestPanel(true, 20, 4.0, 73, nameText = "千手千眼"),
            QuestPanel(false, 21, 4.0, 73, nameText = "千手千眼"), QuestPanel(true, 40, 3.0, 55, nameText = "涙の河"),
            QuestPanel(true, 9, 4.0, 73, nameText = "豊穣祈願", nameBySpot = true), QuestPanel(true, 21, 4.0, 73, nameText = "戦戦恐恐"))
        for (q in others + senju) for (panel in panels) {
            assertEquals(QuestPanelMatch.matchBy(panel, q.name, q.spot, q.spotFreeQuests), driver.panelMatchBy(panel, q), "${q.id} $panel")
        }
        // The panel the D-42 picture matched: 千手千眼, name unread, AP 21, no ribbon read. Now nothing matches it.
        assertNull(driver.panelMatchBy(QuestPanel(true, 21, 4.0, 73), senju))
        assertEquals("quest-name", driver.panelMatchBy(QuestPanel(true, 20, 4.0, 73, nameText = "千手千眼"), senju))
    }

    @Test fun `names and spots go to the engine on JP and KR only`() {
        for (server in listOf(GameServer.Cn, GameServer.Tw, GameServer.En.Original)) {
            val f = Fixture(server)
            val e = engine(ap = listOf(FakeWeeklyEngine.ap(21)))
            read(f, e, server)
            assertEquals(listOf(WeeklyCrop.PanelAp), e.reads, "$server")
        }
        val e = engine(listOf(FakeWeeklyEngine.ap(21)), listOf(FakeWeeklyEngine.text("赦免の城")), listOf(FakeWeeklyEngine.text("庵")))
        read(Fixture(GameServer.Jp.BetterFGO), e, GameServer.Jp.BetterFGO)
        assertEquals(listOf(WeeklyCrop.Spot, WeeklyCrop.PanelAp, WeeklyCrop.Name), e.reads)
    }

    @Test fun `a spot-scoped panel maps the engine's name among the spot's own quests`() {
        val f = Fixture()
        val reader = f.reader(engine(listOf(FakeWeeklyEngine.ap(21)), listOf(FakeWeeklyEngine.text("骸彷徨う教会"))))
        val panel = reader.readAnchored(GameServer.Jp.Original, f.anchor, catalogue, null, listOf("骸彷徨う教会", "赦免の城"))
        assertEquals("骸彷徨う教会", panel.nameText)
        assertTrue(panel.nameBySpot)
    }

    @Test fun `an engine error ends the engine for every later read of the run, and no value follows`() {
        val f = Fixture()
        val e = engine(listOf(FakeWeeklyEngine.engineError("panic: boom")))
        val reader = f.reader(e)
        assertNull(reader.readAnchored(GameServer.Jp.Original, f.anchor, catalogue).ap)
        assertNull(reader.readAnchored(GameServer.Jp.Original, f.anchor, catalogue).nameText)
        assertEquals(listOf(WeeklyCrop.PanelAp), e.reads)
        // With the route's engine the same error ends the route at the read.
        val ended = engine(listOf(FakeWeeklyEngine.engineError("panic: boom")))
        assertFailsWith<EngineUnavailableException> { f.reader(RunEndingWeeklyEngine(ended)).readAnchored(GameServer.Jp.Original, f.anchor, catalogue) }
    }

    /** One vault panel at a fixed anchor. */
    private class VaultFixture(server: GameServer = GameServer.Jp.Original) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val loc = mockk<WeeklyRouteLocations>(relaxed = true)
        val anchor = WeeklyVaultAnchor(Location(400, 400))
        val apCrop = mockk<Pattern>(relaxed = true, name = "vaultAp").also { every { it.width } returns 35; every { it.height } returns 30 }
        val nameBand = mockk<Pattern>(relaxed = true, name = "vaultName").also {
            every { it.width } returns 330; every { it.height } returns 28
            every { it.grayPixels() } returns null
            every { it.crop(any()) } returns it
        }

        init {
            every { api.prefs.gameServer } returns server
            every { api.useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
            every { api.useColor<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
            every { loc.scriptArea } returns Region(0, 0, 2560, 1440)
            every { loc.listArea } returns Region(100, 200, 1500, 1140)
            every { with(api) { loc.listArea.findAll(any(), any()) } } returns listOf(io.github.lib_automata.Match(Region(400, 400, 40, 40), 0.95))
            every { with(api) { anchor.ap.getPattern(any()) } } returns apCrop
            every { with(api) { anchor.name.getPattern(any()) } } returns nameBand
        }

        fun reader(engine: WeeklyEngine, exitManager: io.github.lib_automata.ExitManager = io.github.lib_automata.ExitManager()) =
            WeeklyVaultReader(api, loc, exitManager, engine = engine)
    }

    @Test fun `the vault AP and name are the engine's, a refusal leaves them empty, and a gone engine ends the route`() {
        val f = VaultFixture()
        val e = FakeWeeklyEngine(mapOf(WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.ap(40)),
            WeeklyCrop.VaultName to listOf(FakeWeeklyEngine.text("宝物庫の扉を開け 極級", 0.97f))))
        val panel = f.reader(e).read().single()
        assertEquals(40, panel.ap)
        assertEquals("宝物庫の扉を開け 極級", panel.name)
        assertEquals(listOf(OcrText("宝物庫の扉を開け 極級", 97)), panel.rawNames)
        assertEquals(listOf(WeeklyCrop.VaultName, WeeklyCrop.VaultAp), e.reads)
        val refused = FakeWeeklyEngine(mapOf(WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.LowConfidence, "40")),
            WeeklyCrop.VaultName to listOf(FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.Blank))))
        val none = f.reader(refused).read().single()
        assertNull(none.ap)
        assertNull(none.name)
        assertTrue(none.rawNames.isEmpty())
        val off = FakeWeeklyEngine(why = "this run has no engine")
        assertFailsWith<EngineUnavailableException> { f.reader(off).read() }
        assertTrue(off.reads.isEmpty())
    }

    @Test fun `the vault is accepted by colour whatever the engine read`() {
        val f = VaultFixture()
        val yellow = io.github.lib_automata.MeanColor(255.0, 190.0, 0.0)
        every { with(f.api) { f.anchor.color.getPattern(any()) } } returns mockk<Pattern>(relaxed = true).also { every { it.meanColor() } returns yellow }
        val refused = FakeWeeklyEngine(mapOf(WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.Blank)),
            WeeklyCrop.VaultName to listOf(FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.Blank))))
        assertTrue(f.reader(refused).read().single().accepted)
    }

    @Test fun `a KR vault name goes to the Korean recogniser`() {
        val f = VaultFixture(GameServer.Kr)
        val e = FakeWeeklyEngine(mapOf(WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.ap(10)),
            WeeklyCrop.KrVaultName to listOf(FakeWeeklyEngine.text("보물창고의 문을 열어라《초급》"))))
        assertEquals("보물창고의 문을 열어라《초급》", f.reader(e).read().single().name)
        assertEquals(listOf(WeeklyCrop.KrVaultName, WeeklyCrop.VaultAp), e.reads)
    }

    @Test fun `a failed Korean recogniser leaves a KR vault without a name, and its AP and colour acceptance go on`() {
        val f = VaultFixture(GameServer.Kr)
        val yellow = io.github.lib_automata.MeanColor(255.0, 190.0, 0.0)
        every { with(f.api) { f.anchor.color.getPattern(any()) } } returns mockk<Pattern>(relaxed = true).also { every { it.meanColor() } returns yellow }
        val why = "the Korean OCR model could not be prepared"
        val diagnostics = Recorder()
        val recorder = WeeklyEngineRecorder(f.api, diagnostics)
        val e = RunEndingWeeklyEngine(FakeWeeklyEngine(mapOf(WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.ap(10))), koreanWhy = why))
        val panel = WeeklyVaultReader(f.api, f.loc, io.github.lib_automata.ExitManager(), engine = e, recorder = recorder).read().single()
        assertNull(panel.name)
        assertEquals(10, panel.ap)
        assertTrue(panel.accepted)
        assertEquals(listOf("weekly-engine/1-KrVaultName", "weekly-engine/2-VaultAp"), diagnostics.records.map { it.first })
        assertTrue(why in diagnostics.records[0].third)
    }

    @Test fun `an error answer on the vault name gives no name, and the AP read then ends the route`() {
        val f = VaultFixture()
        val fake = FakeWeeklyEngine(mapOf(WeeklyCrop.VaultName to listOf(FakeWeeklyEngine.engineError("panic: boom")),
            WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.ap(10))))
        assertFailsWith<EngineUnavailableException> { f.reader(RunEndingWeeklyEngine(fake)).read() }
        assertEquals(listOf(WeeklyCrop.VaultName), fake.reads)
    }

    @Test fun `an error answer on the vault AP through the route's engine ends the read after its record`() {
        val f = VaultFixture()
        val diagnostics = Recorder()
        val recorder = WeeklyEngineRecorder(f.api, diagnostics)
        val fake = FakeWeeklyEngine(mapOf(WeeklyCrop.VaultName to listOf(FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.Blank)),
            WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.engineError("panic: boom"))))
        assertFailsWith<EngineUnavailableException> {
            WeeklyVaultReader(f.api, f.loc, io.github.lib_automata.ExitManager(), engine = RunEndingWeeklyEngine(fake), recorder = recorder).read()
        }
        assertEquals(listOf("weekly-engine/1-VaultName", "weekly-engine/2-VaultAp"), diagnostics.records.map { it.first })
        assertTrue("panic: boom" in diagnostics.records[1].third, diagnostics.records[1].third)
    }

    @Test fun `a gone engine gives the vault name nothing, and the AP read ends the route after both records`() {
        val f = VaultFixture()
        val diagnostics = Recorder()
        val recorder = WeeklyEngineRecorder(f.api, diagnostics)
        val gone = RunEndingWeeklyEngine(FakeWeeklyEngine(why = "the engine is gone"))
        assertFailsWith<EngineUnavailableException> { WeeklyVaultReader(f.api, f.loc, io.github.lib_automata.ExitManager(), engine = gone, recorder = recorder).read() }
        assertEquals(listOf("weekly-engine/1-VaultName", "weekly-engine/2-VaultAp"), diagnostics.records.map { it.first })
    }

    @Test fun `a user stop or an interrupt while the vault name crop is cut ends the read`() {
        for (stop in listOf<Throwable>(io.github.lib_automata.ScriptAbortException(), InterruptedException())) {
            val f = VaultFixture()
            every { with(f.api) { f.anchor.name.getPattern(any()) } } throws stop
            val e = FakeWeeklyEngine(mapOf(WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.ap(10))))
            val thrown = assertFailsWith<Throwable> { f.reader(e).read() }
            assertEquals(stop::class, thrown::class)
            assertTrue(e.reads.isEmpty())
        }
    }

    @Test fun `a stop while the engine loads leaves it unavailable, and the vault AP read raises that`() {
        // The route turns it into the user's stop (AutoWeeklyRoute, `isExitRequested`).
        val stopped = RunEndingWeeklyEngine(FakeWeeklyEngine(why = "the run was stopped before the engine loaded"))
        assertFailsWith<EngineUnavailableException> { VaultFixture().reader(stopped).read() }
    }

    @Test fun `a user stop during the Korean recogniser's load on a vault name ends the run before any AP read`() {
        val f = VaultFixture(GameServer.Kr)
        val diagnostics = Recorder()
        val stopped = "the run was stopped before the Korean recogniser loaded; nothing was loaded"
        val fake = FakeWeeklyEngine(mapOf(WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.ap(10))), koreanWhy = stopped)
        val exit = io.github.lib_automata.ExitManager().also { it.exit() }
        assertFailsWith<io.github.lib_automata.ScriptAbortException> {
            WeeklyVaultReader(f.api, f.loc, exit, engine = RunEndingWeeklyEngine(fake), recorder = WeeklyEngineRecorder(f.api, diagnostics)).read()
        }
        assertTrue(fake.reads.isEmpty())
        assertEquals(listOf("weekly-engine/1-KrVaultName"), diagnostics.records.map { it.first })
    }

    @Test fun `a crop error on the vault name that the engine survives gives no name, and the AP is read and the panel accepted`() {
        val f = VaultFixture()
        val yellow = io.github.lib_automata.MeanColor(255.0, 190.0, 0.0)
        every { with(f.api) { f.anchor.color.getPattern(any()) } } returns mockk<Pattern>(relaxed = true).also { every { it.meanColor() } returns yellow }
        val fake = FakeWeeklyEngine(mapOf(WeeklyCrop.VaultName to listOf(FakeWeeklyEngine.cropError()),
            WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.ap(10))))
        val panel = f.reader(RunEndingWeeklyEngine(fake)).read().single()
        assertNull(panel.name)
        assertEquals(10, panel.ap)
        assertTrue(panel.accepted)
        assertEquals(listOf(WeeklyCrop.VaultName, WeeklyCrop.VaultAp), fake.reads)
    }

    @Test fun `no other server has a vault name kind`() {
        val f = VaultFixture(GameServer.Cn)
        val e = FakeWeeklyEngine(mapOf(WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.ap(10))))
        assertNull(f.reader(e).read().single().name)
        assertEquals(listOf(WeeklyCrop.VaultAp), e.reads)
    }

    @Test fun `diagnostics record each crop with its value, and stop at the run's limit`() {
        val f = Fixture()
        val diagnostics = Recorder()
        val recorder = WeeklyEngineRecorder(f.api, diagnostics)
        read(f, engine(listOf(FakeWeeklyEngine.ap(9)), listOf(FakeWeeklyEngine.text("見知らぬ城")),
            listOf(FakeWeeklyEngine.text("庵"))), recorder = recorder)
        assertEquals(listOf("weekly-engine/1-Spot", "weekly-engine/2-PanelAp", "weekly-engine/3-Name"), diagnostics.records.map { it.first })
        assertTrue("\"answeredBy\":\"engine\"" in diagnostics.records[0].third)
        assertTrue("\"rule\":\"exact\"" in diagnostics.records[0].third, diagnostics.records[0].third)
        assertTrue("\"schema\":3" in diagnostics.records[0].third)
        assertTrue("\"candidates\":[[[24245," in diagnostics.records[0].third, diagnostics.records[0].third)
        assertTrue("\"answeredBy\":\"engine\"" in diagnostics.records[1].third)
        assertTrue("\"rule\":null" in diagnostics.records[1].third)
        // The engine's name maps onto nothing: no value, and the record says so.
        assertTrue("\"answeredBy\":\"none\"" in diagnostics.records[2].third, diagnostics.records[2].third)
        assertTrue("\"value\":null" in diagnostics.records[2].third)
        assertTrue("tesseract" !in diagnostics.records[2].third)
        val n = WeeklyEngineRecorder.MAX_DIAGNOSTIC_CANDIDATES
        repeat(n) { recorder.record(WeeklyCrop.PanelAp, f.apCrop, FakeWeeklyEngine.ap(9), null, "9", 0L) }
        assertEquals(n, diagnostics.records.size)
    }
}
