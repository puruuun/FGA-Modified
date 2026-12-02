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
import io.github.fate_grand_automata.scripts.modules.SpotReading
import io.github.fate_grand_automata.scripts.modules.WeeklyCrop
import io.github.fate_grand_automata.scripts.modules.WeeklyEngine
import io.github.fate_grand_automata.scripts.modules.WeeklyEngineRecorder
import io.github.fate_grand_automata.scripts.modules.WeeklyVaultReader
import io.github.lib_automata.Location
import io.github.lib_automata.OcrService
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.TextLineOcrOptions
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
        check((answer.field == EngineWeeklyField.Text) <= (kind == WeeklyCrop.Name || kind == WeeklyCrop.Spot || kind.isKorean))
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
         * confidence); a low confidence is a text below the 0.90 floor; a format or range refusal comes after that floor.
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
 * The engine-first weekly route reads: AP, and on JP the quest name and the spot ribbon, from the engine first; the
 * existing Tesseract path exactly as before whenever it gives no accepted answer; KR names and spots never asked.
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

    /** One JP or KR panel on a fixed anchor; Tesseract answers [apText], [nameText] and [spotText] for every profile. */
    private class Fixture(server: GameServer = GameServer.Jp.Original, var apText: String = "21",
                          var nameText: String = "赦免の城", var spotText: String = "庵") {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val loc = mockk<QuestPanelLocations>(relaxed = true)
        val ocr = mockk<OcrService>()
        val anchor = QuestPanelAnchor(Location(1300, 300))
        private fun crop(name: String, w: Int, h: Int) = mockk<Pattern>(relaxed = true, name = name).also {
            every { it.width } returns w
            every { it.height } returns h
            every { it.grayPixels() } returns null
            every { it.crop(any()) } returns it
        }
        val apCrop = crop("ap", 50, 38)
        val nameCrop = crop("name", 347, 30)
        val spotCrop = crop("spot", 350, 32)
        val ocrCalls = mutableListOf<Pattern>()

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
            every { ocr.detectTextLine(any(), any<TextLineOcrOptions>()) } answers {
                val pattern = firstArg<Pattern>()
                ocrCalls += pattern
                OcrText(when (pattern) { apCrop -> apText; spotCrop -> spotText; else -> nameText }, 95)
            }
        }

        fun reader(engine: WeeklyEngine, recorder: WeeklyEngineRecorder = WeeklyEngineRecorder.off(api)) =
            QuestPanelReader(api, loc, ocr, engine = engine, recorder = recorder)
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

    @Test fun `the engine's AP, name and spot are the panel's and Tesseract is not asked`() {
        val f = Fixture()
        val e = engine(listOf(FakeWeeklyEngine.ap(9)), listOf(FakeWeeklyEngine.text("千手千眼")), listOf(FakeWeeklyEngine.text("未確認座標X-E")))
        val (panel, spot) = read(f, e)
        assertEquals(9, panel.ap)
        assertEquals("千手千眼", panel.nameText)
        assertEquals("未確認座標X-E", spot.text)
        assertEquals(listOf(OcrText("千手千眼", 99)), panel.rawNames)
        assertTrue(f.ocrCalls.isEmpty())
        assertEquals("quest-name", QuestPanelMatch.matchBy(panel, "千手千眼", "未確認座標X-E", 1))
    }

    @Test fun `every refusal or unmatched text leaves that crop to Tesseract exactly as without an engine`() {
        val expected = Fixture().let { f -> read(f, NoWeeklyEngine) }
        assertEquals(21, expected.first.ap)
        assertEquals("赦免の城", expected.first.nameText)
        for (answers in listOf(
            Triple(FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.LowConfidence, "21"),
                FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.Blank), FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.CropSize)),
            Triple(FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.Format, "2A"),
                FakeWeeklyEngine.text("見知らぬ城"), FakeWeeklyEngine.text("どこか")),
            Triple(FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.Range, "0"),
                FakeWeeklyEngine.text("赦免の城", 0.79f), FakeWeeklyEngine.text("庵", 0.79f)),
        )) {
            val f = Fixture()
            val none = read(Fixture(), NoWeeklyEngine)
            val withEngine = read(f, engine(listOf(answers.first), listOf(answers.second), listOf(answers.third)))
            assertEquals(none, withEngine, "$answers")
        }
    }

    @Test fun `an unavailable engine is not asked, no crop is cut for it, and the read equals a build without it`() {
        val e = FakeWeeklyEngine(why = "this run has no engine")
        val without = Fixture()
        val withEngine = Fixture()
        assertEquals(read(without, NoWeeklyEngine), read(withEngine, e))
        assertTrue(e.reads.isEmpty())
        verify(exactly = 0) { with(withEngine.api) { any<Region>().getPattern("enlarged_spot_name_engine") } }
        for (f in listOf(without, withEngine)) verify(exactly = 1) { f.nameCrop.crop(any()) }
    }

    private val kr = { Fixture(GameServer.Kr, apText = "19", nameText = "피가 끓어오르는 광연", spotText = "광장") }

    @Test fun `KR names and spots go to the Korean recogniser and Tesseract is not asked`() {
        val f = kr()
        val e = krEngine(listOf(FakeWeeklyEngine.text("피가 끓어오르는 광연")), listOf(FakeWeeklyEngine.text("<미확인좌표 X-A>")))
        val (panel, spot) = readKr(f, e)
        assertEquals(19, panel.ap)
        assertEquals("피가끓어오르는광연", panel.nameText)
        assertEquals("미확인좌표X-A", spot.text)
        assertEquals(listOf(WeeklyCrop.KrSpot, WeeklyCrop.PanelAp, WeeklyCrop.KrName), e.reads)
        assertTrue(f.ocrCalls.isEmpty())
        assertEquals("quest-name", QuestPanelMatch.matchBy(panel, "피가 끓어오르는 광연", "미확인좌표 X-A", 1))
    }

    @Test fun `KR names and spots the engine does not answer are read exactly as without it`() {
        val none = kr()
        val expected = readKr(none, NoWeeklyEngine)
        assertEquals("피가끓어오르는광연", expected.first.nameText)
        for (answers in listOf(
            FakeWeeklyEngine.text("피가 끓어오르는 광연", 0.79f) to FakeWeeklyEngine.text("광장", 0.79f),
            FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.Blank) to FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.CropSize),
            FakeWeeklyEngine.text("없는 이름") to FakeWeeklyEngine.text("어딘가"),
        )) {
            val f = kr()
            val actual = readKr(f, krEngine(listOf(answers.first), listOf(answers.second)))
            assertEquals(expected.first.copy(ap = 19), actual.first, "$answers")
            assertEquals(expected.second, actual.second, "$answers")
            assertEquals(none.ocrCalls.filter { it !== none.apCrop }.size, f.ocrCalls.size, "$answers")
        }
    }

    @Test fun `without the Korean recogniser KR names and spots are not asked and read exactly as without an engine`() {
        val none = kr()
        val expected = readKr(none, NoWeeklyEngine)
        val f = kr()
        val e = krEngine(koreanWhy = "the Korean OCR model could not be prepared: FileNotFoundException: ocr/korean-ocr-model.properties")
        val actual = readKr(f, e)
        assertEquals(expected.first.copy(ap = 19), actual.first)
        assertEquals(expected.second, actual.second)
        // The AP still comes from the engine; the Korean kinds were asked about and never read, and no crop was cut.
        assertEquals(listOf(WeeklyCrop.PanelAp), e.reads)
        assertEquals(listOf(WeeklyCrop.KrSpot, WeeklyCrop.KrName), e.asked.filter { it.isKorean })
        verify(exactly = 0) { with(f.api) { any<Region>().getPattern("enlarged_spot_name_engine") } }
        for (fixture in listOf(none, f)) verify(exactly = 1) { fixture.nameCrop.crop(any()) }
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
        // 영역 is 한계영역 with characters cut off at the start, as a crop edge cuts: no answer (owner's exception).
        assertNull(kr("영역", 0.99f, krCatalogue))
        assertEquals("한계영역", kr("한계 영역", 0.99f, krCatalogue))
        // The measured 윅 to 웍 confusion is one edit from its name and three or more from every other.
        assertEquals("윅스아일랜드", kr("웍스 아일랜드", 0.98755f, krCatalogue))
        assertNull(kr("웍스 아일랜드", 0.8999f, krCatalogue))
        // The ribbon's outline marks are trimmed, and X-A against X-B needs the letter's own confidence.
        assertEquals("미확인좌표X-A", kr("<미확인좌표 X-A>", 0.95f, krSpots, normalize = QuestPanelMatch::normalizedSpot))
        val xa = FakeWeeklyEngine.candidatesOf("<미확인좌표 X-A>", List(11) { 0.99f }).toMutableList()
        xa[9] = step('A' to 0.6f, 'B' to 0.38f, null to 0.01f)
        assertNull(kr("<미확인좌표 X-A>", 0.95f, krSpots, List(11) { if (it == 9) 0.6f else 0.99f }, QuestPanelMatch::normalizedSpot, xa))
        // The measured ribbon <쥐라 (쥐 0.873, its rest on 뛰 and 뒤): 리옹 and 파리 are two edits away, and neither
        // 리 nor 파 is a candidate, but the 0.060 the three leave out is against 쥐 on its own: a share of 0.936.
        val jura = listOf(step('<' to 0.883848f, null to 0.085485f, '«' to 0.019421f), step('쥐' to 0.873453f, '뛰' to 0.043113f,
            '뒤' to 0.023718f), step('라' to 0.997579f, '리' to 0.001458f, '락' to 0.000226f))
        val chapter = listOf("쥐라", "리옹", "파리", "광장")
        assertNull(kr("<쥐라", 0.91829f, chapter, jura.map { it[0].probability }, QuestPanelMatch::normalizedSpot, jura))
        assertNull(kr("서쪽 마을", 0.99f, krSpots, normalize = QuestPanelMatch::normalizedSpot))
        // No KR variant fold yet: a JP variant form is not an exact spelling on KR, so below the edit floor it maps onto
        // nothing, where the JP fold takes it from the exact floor.
        assertNull(kr("絕佳峡谷", 0.88f, listOf("絶佳峡谷", "赦免の城")))
        assertEquals("絶佳峡谷", match("絕佳峡谷", 0.88f, listOf("絶佳峡谷", "赦免の城")))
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

    @Test fun `the engine and Tesseract are never mixed within a crop`() {
        // A weak engine name and Tesseract reads that never agree give no name, not the engine's.
        val f = Fixture(nameText = "")
        val (panel, _) = read(f, engine(listOf(FakeWeeklyEngine.ap(21)), listOf(FakeWeeklyEngine.text("千手千眼", 0.5f)),
            listOf(FakeWeeklyEngine.text("庵"))))
        assertNull(panel.nameText)
        assertTrue(panel.rawNames.all { it.text == "" })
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

    @Test fun `the catalogue rule takes an exact spelling or one clear edit, and nothing else`() {
        assertEquals("赦免の城", match("赦免の城", 0.80f, catalogue))
        assertNull(match("赦免の城", 0.7999f, catalogue))
        assertEquals("テリトリー", match("テリトリ", 0.90f, catalogue))
        assertNull(match("テリトリ", 0.8999f, catalogue))
        assertNull(match("テリト", 0.99f, catalogue))
        // 花の is two edits from の城, what a cut leaves of 赦免の城 (and from any one character of another entry).
        assertNull(match("花の", 0.99f, catalogue))
        assertEquals("花の都", match("花の", 0.99f, listOf("花の都")))
        assertNull(match("赦免の城", Float.NaN, catalogue))
        assertNull(match("赦免の城", null, catalogue))
        assertNull(match(" ", 0.99f, catalogue))
        // One edit from an entry shorter than three characters is too little to tell.
        assertNull(match("庵の", 0.99f, listOf("庵", "赦免の城"), QuestPanelMatch::normalizedSpot))
        // One edit from two entries is ambiguous.
        assertNull(match("花の城", 0.99f, listOf("花の都", "花の街", "赦免の城")))
        assertEquals("未確認座標X-A", match("未確認座標Ｘ－Ａ>", 0.95f, spots, QuestPanelMatch::normalizedSpot))
    }

    @Test fun `a character that tells an entry from a close neighbour is weighed against the neighbour's`() {
        val village = listOf("壁の村", "梟の村", "悴む教会")
        // The measured real crop: 梟 0.718, its rest on 泉 (not a catalogue character) and 枭. 壁 is not listed, so the
        // 0.046 the three leave out may all be 壁 (or 獣/獸 of the two-edit 獣の街): a share of 0.940, not taken.
        val real = step('梟' to 0.717785f, '泉' to 0.216018f, '枭' to 0.020648f)
        val (chars, steps) = candidates("梟の村", 0.99f, 0 to real)
        assertNull(matched("梟の村", 0.90581f, village, chars = chars, candidates = steps))
        val (sure, sureSteps) = candidates("梟の村", 0.99f, 0 to step('梟' to 0.96f, '泉' to 0.02f, '枭' to 0.015f))
        assertEquals(QuestPanelMatch.EngineCatalogueMatch("梟の村", QuestPanelMatch.EngineRule.ExactSeparated),
            matched("梟の村", 0.95f, village, chars = sure, candidates = sureSteps))
        // The same character with its rest on the neighbour's 壁, at 0.10 to 0.45, is never taken.
        for (q in listOf(0.10f, 0.20f, 0.30f, 0.45f)) {
            val (c, s) = candidates("梟の村", 0.99f, 0 to step('梟' to 0.99f - q, '壁' to q, '泉' to 0.01f))
            assertNull(match("梟の村", 0.95f, village, chars = c, candidates = s), "$q")
        }
        // 壁 absent: the classes not listed, 1 - (0.75 + 0.20 + 0.01) = 0.04, bound it; a share of 0.949.
        val (c1, s1) = candidates("梟の村", 0.99f, 0 to step('梟' to 0.75f, '泉' to 0.20f, '枭' to 0.01f))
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
        val (c1, s1) = candidates("涙の河", 0.99f, 0 to step('涙' to 0.50f, '淚' to 0.40f, '秋' to 0.10f))
        assertNull(match("涙の河", 0.96f, river, QuestPanelMatch::normalizedSpot, c1, s1))
        // The variant sum is what lifts a character over the own floor: 0.48 + 0.48 with nothing left out.
        val (c2, s2) = candidates("涙の河", 0.99f, 0 to step('涙' to 0.48f, '淚' to 0.48f, '浜' to 0.04f))
        assertEquals("涙の河", match("涙の河", 0.96f, river, QuestPanelMatch::normalizedSpot, c2, s2))
        val (c3, s3) = candidates("涙の河", 0.99f, 0 to step('涙' to 0.48f, '浜' to 0.48f, '〇' to 0.04f))
        assertNull(match("涙の河", 0.96f, river, QuestPanelMatch::normalizedSpot, c3, s3))
        // A variant form of the neighbour's character counts for the neighbour.
        val stairs = listOf("隠れ村", "涙れ村", "森")
        val (c4, s4) = candidates("隠れ村", 0.99f, 0 to step('隠' to 0.90f, '淚' to 0.09f, '浜' to 0.01f))
        assertNull(match("隠れ村", 0.96f, stairs, QuestPanelMatch::normalizedSpot, c4, s4))
        val (c5, s5) = candidates("隠れ村", 0.99f, 0 to step('隠' to 0.90f, '隱' to 0.09f, '隐' to 0.01f))
        assertEquals("隠れ村", match("隠れ村", 0.96f, stairs, QuestPanelMatch::normalizedSpot, c5, s5))
    }

    @Test fun `a character the engine dropped is not weighed, one it added is`() {
        // Owner decision (2026-12-02): a neighbour that is the read with characters added inside it gives nothing to
        // weigh.
        val inside = listOf("黒い森", "黒い杉の森", "赦免の城")
        assertEquals("黒い森", match("黒い森", 0.99f, inside))
        // With another neighbour to weigh (白い森), the inside addition still adds nothing to weigh.
        assertEquals("黒い森", match("黒い森", 0.99f, inside + "白い森"))
        val spots = listOf("西の村", "西の村跡", "隠れ村", "アトラス院")
        // 西の村跡 read where the ribbon is 西の村: at 跡's step 村 (the character before it, which the decoder would
        // merge into its run) at 0.30 emits nothing, so 跡 is weighed against it.
        val merged = candidates("西の村跡", 0.99f, 3 to step('跡' to 0.69f, '村' to 0.30f, null to 0.01f))
        assertNull(match("西の村跡", 0.99f, spots, QuestPanelMatch::normalizedSpot, merged.first, merged.second))
        val sure = candidates("西の村跡", 0.99f, 3 to step('跡' to 0.97f, '路' to 0.02f, '村' to 0.01f))
        assertEquals("西の村跡", match("西の村跡", 0.99f, spots, QuestPanelMatch::normalizedSpot, sure.first, sure.second))
    }

    @Test fun `an entry another entry contains is never spelled out as the answer, however much is cut`() {
        // The owner's exception: what a crop edge cuts off, at the start, the end or both, by any number of characters.
        val spots = listOf("西の村", "西の村跡", "隠れ村", "アトラス院")
        assertNull(match("西の村", 0.99f, spots, QuestPanelMatch::normalizedSpot))
        assertEquals("西の村跡", match("西の村跡", 0.99f, spots, QuestPanelMatch::normalizedSpot))
        assertNull(match("神の空岩", 1.0f, listOf("神の空岩", "神の空岩跡", "森"), QuestPanelMatch::normalizedSpot))
        assertNull(match("テリトリ", 0.99f, listOf("テリトリ", "テリトリー", "赦免の城")))
        assertNull(match("領域", 0.99f, listOf("領域", "限界領域", "赦免の城")))
        // Three characters added: no neighbour within two edits, so the plain exact rule would answer.
        val far = listOf("大穴", "大穴東側口", "赦免の城")
        assertNull(match("大穴", 0.99f, far, QuestPanelMatch::normalizedSpot))
        assertEquals("大穴", match("大穴", 0.99f, listOf("大穴", "大東側口", "赦免の城"), QuestPanelMatch::normalizedSpot))
        assertNull(match("空岩", 0.99f, listOf("空岩", "神の空岩跡", "森"), QuestPanelMatch::normalizedSpot))
        assertEquals("神の空岩跡", match("神の空岩跡", 0.99f, listOf("空岩", "神の空岩跡", "森"), QuestPanelMatch::normalizedSpot))
    }

    @Test fun `an entry another entry contains is never the answer one edit away`() {
        // 서쪽마을옛터 cut to 서쪽마을 and misread 쪽 as 족: one edit from 서쪽마을, three from every other.
        val kr = listOf("서쪽 마을", "서쪽 마을 옛터", "광장")
        val misread = List(5) { 0.99f }
        assertNull(QuestPanelMatch.engineCatalogueMatch("서족 마을", 0.99f, misread, FakeWeeklyEngine.candidatesOf("서족 마을", misread),
            kr, QuestPanelMatch::normalizedSpot, QuestPanelMatch.KR_ENGINE_VARIANTS))
        assertEquals(QuestPanelMatch.EngineCatalogueMatch("서쪽마을", QuestPanelMatch.EngineRule.Edit),
            QuestPanelMatch.engineCatalogueMatch("서족 마을", 0.99f, misread, FakeWeeklyEngine.candidatesOf("서족 마을", misread),
                listOf("서쪽 마을", "동녘 들판 옛터", "광장"), QuestPanelMatch::normalizedSpot, QuestPanelMatch.KR_ENGINE_VARIANTS))
        assertNull(match("オフイス街", 0.99f, listOf("オフィス街", "オフィス街北区", "森"), QuestPanelMatch::normalizedSpot))
        // ループステリトリー cut by four on the left reads テリトリ(ー): neither is answered.
        val territory = listOf("テリトリー", "ループステリトリー", "赦免の城")
        assertNull(match("テリトリ", 0.99f, territory))
        assertNull(match("テリトリー", 0.99f, territory))
        assertEquals("テリトリー", match("テリトリ", 0.99f, listOf("テリトリー", "赦免の城")))
    }

    @Test fun `a read one or two edits from what a cut leaves of another entry is never the answer one edit away`() {
        // 荒涼たる世界 cut by three on the left reads る世界, one edit from 銀世界 and four from its own entry.
        val world = listOf("荒涼たる世界", "銀世界", "赦免の城")
        assertNull(match("る世界", 0.99f, world))
        assertEquals("銀世界", match("る世界", 0.99f, listOf("銀世界", "赦免の城")))
        // Cut, then one character misread: 未確認領域 to 認領域 to 界領域, one edit from 限界領域.
        assertNull(match("界領域", 0.99f, listOf("未確認領域", "限界領域", "赦免の城")))
        assertEquals("限界領域", match("界領域", 0.99f, listOf("未確認座標", "限界領域", "赦免の城")))
        assertNull(QuestPanelMatch.engineCatalogueMatch("빛세계", 0.99f, List(3) { 0.99f }, FakeWeeklyEngine.candidatesOf("빛세계", List(3) { 0.99f }),
            listOf("황량한 세계", "은빛 세계", "광장"), QuestPanelMatch::normalizedName, QuestPanelMatch.KR_ENGINE_VARIANTS))
        // Two edits from a cut image is as close as two from an entry.
        assertNull(match("る出外", 0.99f, listOf("荒涼たる世界", "銀出外", "赦免の城")))
        assertEquals("銀出外", match("る出外", 0.99f, listOf("銀出外", "赦免の城")))
        // Down to one character: 京橋 cut to 京 is two edits from 花の京, so 花の京 is not taken as 花の都.
        assertNull(match("花の京", 0.99f, listOf("花の都", "京橋")))
        assertEquals("花の都", match("花の京", 0.99f, listOf("花の都", "橋梁")))
    }

    @Test fun `a cut image of another entry is weighed like a neighbour when the text spells an entry`() {
        // 銀世界 spelled: 荒涼たる世界 cut to る世界 is one substitution away, so 銀 is weighed against る.
        val world = listOf("荒涼たる世界", "銀世界", "赦免の城")
        val sure = candidates("銀世界", 0.99f, 0 to step('銀' to 0.99f, '鋭' to 0.005f, null to 0.005f))
        assertEquals(QuestPanelMatch.EngineCatalogueMatch("銀世界", QuestPanelMatch.EngineRule.ExactSeparated),
            matched("銀世界", 0.99f, world, chars = sure.first, candidates = sure.second))
        val cut = candidates("銀世界", 0.99f, 0 to step('銀' to 0.89f, 'る' to 0.10f, null to 0.01f))
        assertNull(match("銀世界", 0.95f, world, chars = cut.first, candidates = cut.second))
        // Without the longer entry there is nothing to weigh it against.
        assertEquals(QuestPanelMatch.EngineCatalogueMatch("銀世界", QuestPanelMatch.EngineRule.Exact),
            matched("銀世界", 0.95f, listOf("銀世界", "赦免の城"), chars = cut.first, candidates = cut.second))
    }

    @Test fun `a quest name another one contains is not answered on either side, since bands are cut on the left too`() {
        // Real name text starts 3 px (JP) and 0 px (KR) from the band's left edge: a left cut is as likely as a right one.
        assertNull(match("テリトリー", 0.99f, listOf("テリトリー", "ループステリトリー", "赦免の城")))
        assertNull(match("赦免の城", 0.99f, listOf("赦免の城", "赦免の城塞", "花の都")))
        assertNull(match("の城", 0.99f, listOf("の城", "赦免の城塞", "花の都")))
        assertEquals("赦免の城", match("赦免の城", 0.99f, listOf("赦免の城", "免の城塞", "花の都")))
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
        assertTrue(f.ocrCalls.none { it === f.nameCrop })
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
        val (c3, s3) = candidates("第II", 0.99f, 2 to step('I' to 0.90f, 'Ⅳ' to 0.09f, '〇' to 0.005f))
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
        // Listed siblings add up with what the three leave out: 0.94 against 0.03 + 0.02 + 0.01, 0.94.
        val (c3, s3) = candidates("X-A", 0.99f, 2 to step('A' to 0.94f, 'C' to 0.03f, 'B' to 0.02f))
        assertNull(match("X-A", 0.99f, coordinates, QuestPanelMatch::normalizedSpot, c3, s3))
    }

    @Test fun `what the three candidates leave out bounds every absent rival, however many classes it has`() {
        // The verifier's construction: A 0.855 with its fullwidth Ａ 0.05 and an unrelated R 0.031; B and Ｂ may hold
        // 0.0305 each outside the three. The 0.064 left out bounds both: 0.905 against 0.064, 0.934.
        val xs = listOf("未確認座標X-A", "未確認座標X-B", "未確認座標X-C", "未確認座標X-D", "未確認座標X-E", "未確認座標X-F", "未確認座標X-G")
        val split = candidates("未確認座標X-A", 0.99f, 7 to step('A' to 0.855f, 'Ａ' to 0.05f, 'R' to 0.031f))
        assertNull(match("未確認座標X-A", 0.97f, xs, QuestPanelMatch::normalizedSpot, split.first, split.second))
        val listed = candidates("未確認座標X-A", 0.99f, 7 to step('A' to 0.855f, 'Ａ' to 0.05f, 'B' to 0.031f))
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
        // ウル from ウルル: either ル dropped. Each alone is 0.03 against 0.97; the two together 0.06, a share of 0.942.
        val names = listOf("ウルル", "ウル", "赦免の城")
        val drop = step('ル' to 0.97f, null to 0.03f, '〇' to 0.0f)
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
        val repeat = candidates("梟の村", 0.99f, 0 to step('梟' to 0.90f, 'の' to 0.09f, '泉' to 0.01f))
        assertNull(match("梟の村", 0.95f, village, chars = repeat.first, candidates = repeat.second))
        // A ribbon mark the normalization removes is nothing at an inner character's step too.
        val marks = listOf("神の村岩", "神の岩", "森")
        val inner = candidates("神の村岩", 0.99f, 2 to step('村' to 0.69f, '.' to 0.30f, null to 0.01f))
        assertNull(match("神の村岩", 0.99f, marks, QuestPanelMatch::normalizedSpot, inner.first, inner.second))
        val clear = candidates("神の村岩", 0.99f, 2 to step('村' to 0.98f, '林' to 0.01f, '.' to 0.005f))
        assertEquals("神の村岩", match("神の村岩", 0.99f, marks, QuestPanelMatch::normalizedSpot, clear.first, clear.second))
        // The same mark where the neighbour has another character (天空の林岩跡) rather than none, in a text long
        // enough that no cut image drops that character.
        val swapped = listOf("天空の村岩跡", "天空の林岩跡", "森")
        val mark = candidates("天空の村岩跡", 0.99f, 3 to step('村' to 0.69f, '.' to 0.30f, null to 0.01f))
        assertNull(match("天空の村岩跡", 0.99f, swapped, QuestPanelMatch::normalizedSpot, mark.first, mark.second))
        val plain = candidates("天空の村岩跡", 0.99f, 3 to step('村' to 0.98f, '杉' to 0.015f, '.' to 0.005f))
        assertEquals("天空の村岩跡", match("天空の村岩跡", 0.99f, swapped, QuestPanelMatch::normalizedSpot, plain.first, plain.second))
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
        assertEquals("豊穣祈願", match("豊穰祈願", 0.88f, names, chars = List(4) { 0.99f }))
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

    @Test fun `an engine error ends the engine for every later read of the run`() {
        val f = Fixture()
        val e = engine(listOf(FakeWeeklyEngine.engineError("panic: boom")))
        val reader = f.reader(e)
        assertEquals(21, reader.readAnchored(GameServer.Jp.Original, f.anchor, catalogue).ap)
        assertEquals("赦免の城", reader.readAnchored(GameServer.Jp.Original, f.anchor, catalogue).nameText)
        assertEquals(listOf(WeeklyCrop.PanelAp), e.reads)
    }

    /** One vault panel at a fixed anchor; Tesseract reads "10" for the AP and a name for the name bands. */
    private class VaultFixture {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val loc = mockk<WeeklyRouteLocations>(relaxed = true)
        val ocr = mockk<OcrService>()
        val anchor = WeeklyVaultAnchor(Location(400, 400))
        val apCrop = mockk<Pattern>(relaxed = true, name = "vaultAp").also { every { it.width } returns 35; every { it.height } returns 30 }
        val ocrCalls = mutableListOf<Pattern>()

        init {
            every { api.prefs.gameServer } returns GameServer.Jp.Original
            every { api.useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
            every { api.useColor<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
            every { loc.scriptArea } returns Region(0, 0, 2560, 1440)
            every { loc.listArea } returns Region(100, 200, 1500, 1140)
            every { with(api) { loc.listArea.findAll(any(), any()) } } returns listOf(io.github.lib_automata.Match(Region(400, 400, 40, 40), 0.95))
            every { with(api) { anchor.ap.getPattern(any()) } } returns apCrop
            every { ocr.detectTextLine(any(), any<TextLineOcrOptions>()) } answers {
                val pattern = firstArg<Pattern>()
                ocrCalls += pattern
                OcrText(if (pattern === apCrop) "10" else "", 95)
            }
        }
    }

    @Test fun `the vault AP is the engine's, a refusal leaves it to Tesseract, and a gone engine ends the route`() {
        val f = VaultFixture()
        val e = FakeWeeklyEngine(mapOf(WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.ap(40))))
        assertEquals(listOf(40), WeeklyVaultReader(f.api, f.loc, f.ocr, engine = e).read().map { it.ap })
        assertTrue(f.ocrCalls.none { it === f.apCrop })
        val refused = FakeWeeklyEngine(mapOf(WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.LowConfidence, "40"))))
        assertEquals(listOf(10), WeeklyVaultReader(f.api, f.loc, f.ocr, engine = refused).read().map { it.ap })
        val off = FakeWeeklyEngine(why = "this run has no engine")
        assertFailsWith<io.github.fate_grand_automata.scripts.modules.EngineUnavailableException> { WeeklyVaultReader(f.api, f.loc, f.ocr, engine = off).read() }
        assertTrue(off.reads.isEmpty())
    }

    @Test fun `diagnostics record each crop with who answered, and stop at the run's limit`() {
        val f = Fixture()
        val diagnostics = Recorder()
        val recorder = WeeklyEngineRecorder(f.api, diagnostics)
        read(f, engine(listOf(FakeWeeklyEngine.ap(9)), listOf(FakeWeeklyEngine.text("見知らぬ城")),
            listOf(FakeWeeklyEngine.text("庵"))), recorder = recorder)
        assertEquals(listOf("weekly-engine/1-Spot", "weekly-engine/2-PanelAp", "weekly-engine/3-Name"), diagnostics.records.map { it.first })
        assertTrue("\"answeredBy\":\"engine\"" in diagnostics.records[0].third)
        assertTrue("\"rule\":\"exact-separated\"" in diagnostics.records[0].third, diagnostics.records[0].third)
        assertTrue("\"schema\":2" in diagnostics.records[0].third)
        assertTrue("\"candidates\":[[[24245," in diagnostics.records[0].third, diagnostics.records[0].third)
        assertTrue("\"answeredBy\":\"engine\"" in diagnostics.records[1].third)
        assertTrue("\"rule\":null" in diagnostics.records[1].third)
        // The engine's name maps onto nothing; Tesseract then reads 赦免の城, and the record says so.
        assertTrue("\"answeredBy\":\"kotlin\"" in diagnostics.records[2].third, diagnostics.records[2].third)
        assertTrue("\"value\":\"赦免の城\"" in diagnostics.records[2].third)
        assertTrue("\"tesseract\":[{" in diagnostics.records[2].third)
        assertTrue("\"rule\":null" in diagnostics.records[2].third)
        val n = WeeklyEngineRecorder.MAX_DIAGNOSTIC_CANDIDATES
        repeat(n) { recorder.record(WeeklyCrop.PanelAp, f.apCrop, FakeWeeklyEngine.ap(9), null, null, "9", true, 0L) }
        assertEquals(n, diagnostics.records.size)
    }
}
