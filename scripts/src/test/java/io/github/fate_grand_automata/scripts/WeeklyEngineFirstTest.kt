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
import kotlin.test.Test
import kotlin.test.assertEquals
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
) : WeeklyEngine {
    private val queues = answers.mapValues { ArrayDeque(it.value) }
    val reads = mutableListOf<WeeklyCrop>()

    override val unavailableReason: String? get() = why
    override val loadTime: Duration? = null

    override fun readWeekly(crop: Pattern, kind: WeeklyCrop): EngineWeekly {
        check(why == null) { "read while unavailable" }
        reads += kind
        val answer = queues[kind]?.removeFirstOrNull() ?: error("no scripted answer for $kind")
        check((answer.field is EngineWeeklyField.Ap) <= (kind == WeeklyCrop.PanelAp || kind == WeeklyCrop.VaultAp))
        check((answer.field == EngineWeeklyField.Text) <= (kind == WeeklyCrop.Name || kind == WeeklyCrop.Spot))
        if (answer.field == EngineWeeklyField.Unknown(EngineWeeklyUnknownReason.EngineError) && answer.detail != NOT_GRAY) {
            why = "the engine failed in a read and is not used again in this run: ${answer.detail}"
        }
        return answer
    }

    companion object {
        const val NOT_GRAY = "the weekly crop is not a grayscale image"

        fun ap(ap: Int) = EngineWeekly(EngineWeeklyField.Ap(ap), "$ap", 0.99f, 0.99f, 900.microseconds, 800.microseconds)
        fun text(text: String, confidence: Float = 0.99f) =
            EngineWeekly(EngineWeeklyField.Text, text, confidence, confidence, 900.microseconds, 800.microseconds)
        fun refused(reason: EngineWeeklyUnknownReason, text: String = "") = EngineWeekly(
            EngineWeeklyField.Unknown(reason), text, if (text.isEmpty()) null else 0.8f, if (text.isEmpty()) null else 0.6f,
            900.microseconds, 800.microseconds)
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

    @Test fun `KR names and spots are never given to the engine and read exactly as before`() {
        val kr = { Fixture(GameServer.Kr, nameText = "피가 끓어오르는 광연", spotText = "광장") }
        val none = kr()
        val expected = read(none, NoWeeklyEngine, GameServer.Kr)
        val f = kr()
        val e = engine(ap = listOf(FakeWeeklyEngine.ap(21)))
        val actual = read(f, e, GameServer.Kr)
        assertEquals(expected.first.copy(ap = 21), actual.first)
        assertEquals(expected.second, actual.second)
        assertEquals(listOf(WeeklyCrop.PanelAp), e.reads)
        assertEquals(none.ocrCalls.filter { it !== none.apCrop }.size, f.ocrCalls.size)
    }

    @Test fun `the engine and Tesseract are never mixed within a crop`() {
        // A weak engine name and Tesseract reads that never agree give no name, not the engine's.
        val f = Fixture(nameText = "")
        val (panel, _) = read(f, engine(listOf(FakeWeeklyEngine.ap(21)), listOf(FakeWeeklyEngine.text("千手千眼", 0.5f)),
            listOf(FakeWeeklyEngine.text("庵"))))
        assertNull(panel.nameText)
        assertTrue(panel.rawNames.all { it.text == "" })
    }

    @Test fun `the catalogue rule takes an exact spelling or one clear edit, and nothing else`() {
        val norm = QuestPanelMatch::normalizedName
        assertEquals("赦免の城", QuestPanelMatch.engineCatalogueMatch("赦免の城", 0.80f, catalogue, norm))
        assertNull(QuestPanelMatch.engineCatalogueMatch("赦免の城", 0.7999f, catalogue, norm))
        assertEquals("テリトリー", QuestPanelMatch.engineCatalogueMatch("テリトリ", 0.90f, catalogue, norm))
        assertNull(QuestPanelMatch.engineCatalogueMatch("テリトリ", 0.8999f, catalogue, norm))
        assertNull(QuestPanelMatch.engineCatalogueMatch("テリト", 0.99f, catalogue, norm))
        assertEquals("花の都", QuestPanelMatch.engineCatalogueMatch("花の", 0.99f, catalogue, norm))
        assertNull(QuestPanelMatch.engineCatalogueMatch("赦免の城", Float.NaN, catalogue, norm))
        assertNull(QuestPanelMatch.engineCatalogueMatch("赦免の城", null, catalogue, norm))
        assertNull(QuestPanelMatch.engineCatalogueMatch(" ", 0.99f, catalogue, norm))
        // One edit from an entry shorter than three characters is too little to tell.
        assertNull(QuestPanelMatch.engineCatalogueMatch("庵の", 0.99f, listOf("庵", "赦免の城"), QuestPanelMatch::normalizedSpot))
        // One edit from two entries is ambiguous.
        assertNull(QuestPanelMatch.engineCatalogueMatch("花の城", 0.99f, listOf("花の都", "花の街", "赦免の城"), norm))
        assertEquals("未確認座標X-A", QuestPanelMatch.engineCatalogueMatch("未確認座標Ｘ－Ａ>", 0.95f, spots, QuestPanelMatch::normalizedSpot))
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

    @Test fun `the vault AP is the engine's, and a refusal leaves it to Tesseract`() {
        val f = VaultFixture()
        val e = FakeWeeklyEngine(mapOf(WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.ap(40))))
        assertEquals(listOf(40), WeeklyVaultReader(f.api, f.loc, f.ocr, engine = e).read().map { it.ap })
        assertTrue(f.ocrCalls.none { it === f.apCrop })
        val refused = FakeWeeklyEngine(mapOf(WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.LowConfidence, "40"))))
        assertEquals(listOf(10), WeeklyVaultReader(f.api, f.loc, f.ocr, engine = refused).read().map { it.ap })
        val off = FakeWeeklyEngine(why = "this run has no engine")
        assertEquals(listOf(10), WeeklyVaultReader(f.api, f.loc, f.ocr, engine = off).read().map { it.ap })
        assertTrue(off.reads.isEmpty())
    }

    @Test fun `diagnostics record each crop with who answered, and stop at the run's limit`() {
        val f = Fixture()
        val diagnostics = Recorder()
        val recorder = WeeklyEngineRecorder(f.api, diagnostics)
        read(f, engine(listOf(FakeWeeklyEngine.ap(9)), listOf(FakeWeeklyEngine.text("見知らぬ城")),
            listOf(FakeWeeklyEngine.text("庵"))), recorder = recorder)
        assertEquals(listOf("weekly-engine/1-Spot", "weekly-engine/2-PanelAp", "weekly-engine/3-Name"), diagnostics.records.map { it.first })
        assertTrue("\"answeredBy\":\"engine\"" in diagnostics.records[1].third)
        assertTrue("\"answeredBy\":\"none\"" in diagnostics.records[2].third)
        val n = WeeklyEngineRecorder.MAX_DIAGNOSTIC_CANDIDATES
        repeat(n) { recorder.record(WeeklyCrop.PanelAp, f.apCrop, FakeWeeklyEngine.ap(9), null, null, "9", true, 0L) }
        assertEquals(n, diagnostics.records.size)
    }
}
