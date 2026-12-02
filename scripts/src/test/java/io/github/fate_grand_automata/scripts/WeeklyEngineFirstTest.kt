package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.QuestPanelAnchor
import io.github.fate_grand_automata.scripts.locations.QuestPanelLocations
import io.github.fate_grand_automata.scripts.locations.WeeklyRouteLocations
import io.github.fate_grand_automata.scripts.locations.WeeklyVaultAnchor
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
        fun text(text: String, confidence: Float = 0.99f, chars: List<Float> = List(text.codePointCount(0, text.length)) { confidence }) =
            EngineWeekly(EngineWeeklyField.Text, text, confidence, chars.minOrNull(), 900.microseconds, 800.microseconds,
                charConfidences = chars)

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
               normalize: (String) -> String = QuestPanelMatch::normalizedName) =
            QuestPanelMatch.engineCatalogueMatch(text, confidence, chars ?: List(text.codePointCount(0, text.length)) { confidence },
                catalogue, normalize, QuestPanelMatch.KR_ENGINE_VARIANTS)
        // 꽃의도시 and 비의도시 differ in one syllable: that syllable must hold the floor on its own.
        assertEquals("꽃의도시", kr("꽃의 도시", 0.95f, krCatalogue))
        assertNull(kr("꽃의 도시", 0.95f, krCatalogue, listOf(0.89f, 0.99f, 0.99f, 0.99f, 0.99f)))
        assertEquals("꽃의도시", kr("꽃의 도시", 0.95f, krCatalogue, listOf(0.90f, 0.99f, 0.99f, 0.5f, 0.99f)))
        // 영역 is 한계영역 with characters left out: a read of 영역 could be a cut 한계 영역.
        assertNull(kr("영역", 0.99f, krCatalogue))
        assertEquals("한계영역", kr("한계 영역", 0.99f, krCatalogue))
        // The measured 윅 to 웍 confusion is one edit from its name and three or more from every other.
        assertEquals("윅스아일랜드", kr("웍스 아일랜드", 0.98755f, krCatalogue))
        assertNull(kr("웍스 아일랜드", 0.8999f, krCatalogue))
        // The ribbon's outline marks are trimmed, and X-A against X-B needs the letter's own confidence.
        assertEquals("미확인좌표X-A", kr("<미확인좌표 X-A>", 0.95f, krSpots, normalize = QuestPanelMatch::normalizedSpot))
        assertNull(kr("<미확인좌표 X-A>", 0.95f, krSpots, List(11) { if (it == 9) 0.6f else 0.99f }, QuestPanelMatch::normalizedSpot))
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

    /** The engine catalogue match of [text] with every character at [confidence] unless [chars] says otherwise. */
    private fun match(text: String, confidence: Float?, catalogue: Collection<String>,
                      normalize: (String) -> String = QuestPanelMatch::normalizedName,
                      chars: List<Float> = List(text.codePointCount(0, text.length)) { confidence ?: 0f }) =
        QuestPanelMatch.engineCatalogueMatch(text, confidence, chars, catalogue, normalize)

    @Test fun `the catalogue rule takes an exact spelling or one clear edit, and nothing else`() {
        assertEquals("赦免の城", match("赦免の城", 0.80f, catalogue))
        assertNull(match("赦免の城", 0.7999f, catalogue))
        assertEquals("テリトリー", match("テリトリ", 0.90f, catalogue))
        assertNull(match("テリトリ", 0.8999f, catalogue))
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

    @Test fun `a character that tells an entry from a close neighbour needs its own confidence`() {
        val village = listOf("壁の村", "梟の村", "悴む教会")
        val weak = listOf(0.75f, 0.99f, 0.99f)
        assertNull(match("梟の村", 0.91f, village, chars = weak))
        assertNull(match("梟の村", 0.91f, village, chars = listOf(0.8999f, 0.99f, 0.99f)))
        assertEquals("梟の村", match("梟の村", 0.91f, village, chars = listOf(0.90f, 0.5f, 0.99f)))
        // Without the neighbour the same weak character tells nothing apart, and the text confidence decides.
        assertEquals("梟の村", match("梟の村", 0.91f, listOf("梟の村", "悴む教会"), chars = weak))
        // An entry two edits from a neighbour holds both differing characters to the floor.
        val two = listOf("花の都", "雨の京", "赦免の城")
        assertNull(match("花の都", 0.95f, two, chars = listOf(0.99f, 0.99f, 0.85f)))
        assertEquals("花の都", match("花の都", 0.95f, two, chars = listOf(0.99f, 0.5f, 0.99f)))
        // Confidences that do not fit the text count as weak wherever a character must be strong.
        assertNull(match("梟の村", 0.99f, village, chars = listOf(0.99f, 0.99f)))
        assertEquals("赦免の城", match("赦免の城", 0.99f, catalogue, chars = emptyList()))
    }

    @Test fun `a text whose neighbour adds characters to it is not answered`() {
        val spots = listOf("西の村", "西の村跡", "隠れ村", "アトラス院")
        assertNull(match("西の村", 0.99f, spots, QuestPanelMatch::normalizedSpot))
        assertEquals("西の村跡", match("西の村跡", 0.99f, spots, QuestPanelMatch::normalizedSpot))
        assertEquals("隠れ村", match("隠れ村", 0.99f, spots, QuestPanelMatch::normalizedSpot))
        val names = listOf("テリトリ", "テリトリー", "赦免の城")
        assertNull(match("テリトリ", 0.99f, names))
        assertEquals("テリトリー", match("テリトリー", 0.99f, names))
        // Two added characters are still a neighbour; three are not.
        assertNull(match("大穴", 0.99f, listOf("大穴", "大穴東側", "赦免の城"), QuestPanelMatch::normalizedSpot))
        assertEquals("大穴", match("大穴", 0.99f, listOf("大穴", "大穴東側口", "赦免の城"), QuestPanelMatch::normalizedSpot))
        assertTrue(QuestPanelMatch.isSubsequence("西の村", "西の村跡"))
        assertTrue(!QuestPanelMatch.isSubsequence("西の村跡", "西の村"))
    }

    @Test fun `the differing positions are every character some optimal alignment changes`() {
        assertEquals(setOf(0), QuestPanelMatch.differingPositions("梟の村", "壁の村"))
        assertEquals(setOf(4), QuestPanelMatch.differingPositions("テリトリー", "テリトリ"))
        assertEquals(emptySet(), QuestPanelMatch.differingPositions("テリトリ", "テリトリー"))
        assertEquals(setOf(0, 1), QuestPanelMatch.differingPositions("aab", "ab"))
        assertEquals(setOf(1, 2), QuestPanelMatch.differingPositions("花の都", "花都京"))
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

    @Test fun `variant kanji the engine reads fold onto the catalogue's spelling`() {
        val names = listOf("絶佳峡谷", "豊穣祈願", "大地と豊穣の都", "赦免の城")
        assertEquals("絶佳峡谷", match("絕佳峡谷", 0.95f, names))
        assertEquals("豊穣祈願", match("豊穰祈願", 0.88f, names))
        assertEquals("大地と豊穣の都", match("大地と豊穰の", 0.95f, names))
        assertEquals("神獣の庭", match("神獸の庭", 0.95f, listOf("神獣の庭", "赦免の城")))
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
        assertTrue("\"answeredBy\":\"engine\"" in diagnostics.records[1].third)
        // The engine's name maps onto nothing; Tesseract then reads 赦免の城, and the record says so.
        assertTrue("\"answeredBy\":\"kotlin\"" in diagnostics.records[2].third, diagnostics.records[2].third)
        assertTrue("\"value\":\"赦免の城\"" in diagnostics.records[2].third)
        assertTrue("\"tesseract\":[{" in diagnostics.records[2].third)
        val n = WeeklyEngineRecorder.MAX_DIAGNOSTIC_CANDIDATES
        repeat(n) { recorder.record(WeeklyCrop.PanelAp, f.apCrop, FakeWeeklyEngine.ap(9), null, null, "9", true, 0L) }
        assertEquals(n, diagnostics.records.size)
    }
}
