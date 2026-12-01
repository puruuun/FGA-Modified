package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.entrypoints.AutoGiftBox
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.modules.EngineGiftCount
import io.github.fate_grand_automata.scripts.modules.EngineGiftField
import io.github.fate_grand_automata.scripts.modules.EngineGiftUnknownReason
import io.github.fate_grand_automata.scripts.modules.GiftCountEngine
import io.github.fate_grand_automata.scripts.modules.GiftCountEngineRecorder
import io.github.fate_grand_automata.scripts.modules.GiftCountReader
import io.github.fate_grand_automata.scripts.modules.GiftCountReader.Reading
import io.github.fate_grand_automata.scripts.modules.NoGiftCountEngine
import io.github.lib_automata.Location
import io.github.lib_automata.Match
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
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
 * Answers only what the Rust gift box count engine can answer: a queue of counts 1..999 with their text, reader
 * refusals with a reason, or an engine error. As in `RustSupportScoreEngine`, a crop without gray pixels
 * ([cropError]) is an engine error for that crop only and the engine stays usable; any other engine error (an
 * error reply, a malformed reply, a library throw) ends it for the rest of the run.
 */
internal class FakeGiftEngine(answers: List<EngineGiftCount> = emptyList(), private var why: String? = null) : GiftCountEngine {
    private val queue = ArrayDeque(answers)
    var reads = 0

    override val unavailableReason: String? get() = why
    override val loadTime: Duration? = null

    override fun readGiftCount(crop: Pattern): EngineGiftCount {
        check(why == null) { "read while unavailable" }
        reads++
        val answer = queue.removeFirstOrNull() ?: error("no scripted answer")
        if (answer.field == EngineGiftField.Unknown(EngineGiftUnknownReason.EngineError) && answer.detail != NOT_GRAY) {
            why = "the engine failed in a read and is not used again in this run: ${answer.detail}"
        }
        return answer
    }

    companion object {
        /** The detail `RustSupportScoreEngine` gives a crop without gray pixels. */
        const val NOT_GRAY = "the gift box count crop is not a grayscale image"

        fun count(value: Int) =
            EngineGiftCount(EngineGiftField.Count(value), "x$value", 0.99f, 0.99f, 900.microseconds, 800.microseconds)

        /**
         * What the reader sends for a refusal (`gift_wire.rs`): `CropSize` comes without a model run, so it has no
         * confidence at all (NaN on the wire); an empty text has the text confidence 0.0; the digits' confidences
         * (weakest, and among the digit classes) come only when the text parses as a sign and digits, which is what
         * `LowConfidence`, `Range` and `Truncated` are decided on; `Format` and `Blank` have none.
         */
        fun refused(reason: EngineGiftUnknownReason, text: String): EngineGiftCount {
            val parsed = reason in listOf(
                EngineGiftUnknownReason.LowConfidence, EngineGiftUnknownReason.Range, EngineGiftUnknownReason.Truncated,
            )
            return EngineGiftCount(
                EngineGiftField.Unknown(reason), text,
                when {
                    reason == EngineGiftUnknownReason.CropSize -> null
                    text.isEmpty() -> 0.0f
                    else -> 0.7f
                },
                if (parsed) 0.7f else null,
                900.microseconds, 800.microseconds,
                digitConfidenceAmongDigits = if (parsed) 0.9f else null,
            )
        }

        fun engineError(detail: String) = EngineGiftCount.unknown(EngineGiftUnknownReason.EngineError, detail)

        fun cropError() = EngineGiftCount.unknown(EngineGiftUnknownReason.EngineError, NOT_GRAY)

        /** What the reader can refuse with, each with a text it can come with. */
        val REFUSALS = listOf(
            refused(EngineGiftUnknownReason.Blank, ""),
            refused(EngineGiftUnknownReason.LowConfidence, "x16"),
            refused(EngineGiftUnknownReason.Format, "10"),
            refused(EngineGiftUnknownReason.Range, "x0"),
            refused(EngineGiftUnknownReason.CropSize, ""),
            refused(EngineGiftUnknownReason.Truncated, "x1"),
        )

        /** The run-ending errors: an error reply of the library, a reply the wire refuses, a throw of the library. */
        val RUN_ENDING_ERRORS = listOf(
            engineError("panic: boom"),
            engineError("malformed engine reply: magic 0"),
            engineError("UnsatisfiedLinkError: readGiftCount"),
        )
    }
}

/**
 * The engine-first gift box count read: the engine first, the existing Tesseract read exactly as before whenever it
 * gives no count, never mixed; and the script's hand-over of each gold ember count crop to it.
 */
class GiftCountEngineFirstTest {
    private class Recorder : IReaderDiagnostics {
        override val enabled = true
        override val runId = "run"
        val records = mutableListOf<Triple<String, Map<String, Pattern>, String>>()
        override fun record(reader: String, stem: String, images: Map<String, Pattern>, json: String) {
            records += Triple("$reader/$stem", images, json)
        }
    }

    private class Fixture(tesseract: String = "x10") {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val region = Region(700, 485, 300, 100)
        val engineCrop = mockk<Pattern>(relaxed = true)

        init {
            every { api.prefs.gameServer } returns GameServer.Kr
            every { with(api) { region.getPattern(GiftCountReader.ENGINE_TAG) } } returns engineCrop
            every { with(api) { region.detectText(true) } } returns tesseract
        }

        fun reader(
            engine: GiftCountEngine,
            recorder: GiftCountEngineRecorder = GiftCountEngineRecorder.off(api),
        ) = GiftCountReader(api, engine, recorder)

        fun tesseractReads() = verify(exactly = 1) { with(api) { region.detectText(true) } }
    }

    @Test fun `the engine's count is the answer and Tesseract is not asked`() {
        val f = Fixture()
        val engine = FakeGiftEngine(listOf(FakeGiftEngine.count(16)))
        assertEquals(Reading("x16", 16, answeredByEngine = true), f.reader(engine).read(f.region))
        assertEquals(1, engine.reads)
        verify(exactly = 0) { with(f.api) { f.region.detectText(any()) } }
        verify(exactly = 1) { f.engineCrop.close() }
    }

    @Test fun `every refusal leaves the crop to Tesseract exactly as without an engine`() {
        for (refusal in FakeGiftEngine.REFUSALS) {
            val f = Fixture()
            val expected = f.reader(NoGiftCountEngine).read(f.region)
            assertEquals(Reading("x10", 10), expected)
            assertEquals(expected, f.reader(FakeGiftEngine(listOf(refusal))).read(f.region), "$refusal")
            verify(exactly = 2) { with(f.api) { f.region.detectText(true) } }
        }
    }

    @Test fun `Tesseract's text keeps its character fixes and its end-anchored count`() {
        for ((text, count) in listOf(
            "x10" to 10, "x 10" to 10, "%10" to 10, "X28" to 28, "xS" to 5, "x1O0" to 100, "く x6" to 6,
            "10" to null, "x" to null, "" to null, "x10 " to null, "x1x" to null,
        )) {
            val f = Fixture(tesseract = text)
            assertEquals(count, f.reader(NoGiftCountEngine).read(f.region).count, text)
        }
        assertNull(GiftCountReader.parseGiftCount("x99999999999"))
    }

    @Test fun `an unavailable engine is not asked, no crop is cut for it, and the read equals a build without it`() {
        val f = Fixture()
        val engine = FakeGiftEngine(why = "this run has no engine")
        assertEquals(f.reader(NoGiftCountEngine).read(f.region), f.reader(engine).read(f.region))
        assertEquals(0, engine.reads)
        verify(exactly = 0) { with(f.api) { any<Region>().getPattern(GiftCountReader.ENGINE_TAG) } }
    }

    @Test fun `a server the engine was not measured on is read by Tesseract alone and the engine is not asked`() {
        for (server in listOf(GameServer.En.Original, GameServer.Jp.BetterFGO, GameServer.Cn, GameServer.Tw)) {
            val f = Fixture()
            every { f.api.prefs.gameServer } returns server
            val engine = FakeGiftEngine(listOf(FakeGiftEngine.count(16)))
            assertEquals(Reading("x10", 10), f.reader(engine).read(f.region), "$server")
            assertEquals(0, engine.reads, "$server")
            verify(exactly = 0) { with(f.api) { any<Region>().getPattern(GiftCountReader.ENGINE_TAG) } }
        }
    }

    @Test fun `with diagnostics on an unavailable engine is still not asked, and the record says why`() {
        val f = Fixture()
        val diagnostics = Recorder()
        val engine = FakeGiftEngine(why = "this run has no engine")
        val reading = f.reader(engine, GiftCountEngineRecorder(f.api, diagnostics)).read(f.region)
        assertEquals(Reading("x10", 10), reading)
        assertEquals(0, engine.reads)
        val json = diagnostics.records.single().third
        assertTrue("\"engineUnavailable\":\"this run has no engine\"" in json, json)
        assertTrue("\"answeredBy\":\"kotlin\"" in json, json)
        assertTrue("\"tesseract\":\"x10\"" in json, json)
    }

    @Test fun `the record of an engine answer names the engine and keeps the crop`() {
        val f = Fixture()
        val diagnostics = Recorder()
        val reader = f.reader(FakeGiftEngine(listOf(FakeGiftEngine.count(28))), GiftCountEngineRecorder(f.api, diagnostics))
        reader.read(f.region)
        val (name, images, json) = diagnostics.records.single()
        assertEquals("${GiftCountEngineRecorder.DIAGNOSTIC_READER}/1-count", name)
        assertEquals(mapOf("" to f.engineCrop), images)
        assertTrue("\"answeredBy\":\"engine\"" in json, json)
        assertTrue("\"tesseract\":null" in json, json)
        assertTrue("\"value\":28" in json, json)
    }

    @Test fun `diagnostics stop at the run's limit of 500`() {
        val f = Fixture()
        val diagnostics = Recorder()
        val n = GiftCountEngineRecorder.MAX_DIAGNOSTIC_CANDIDATES
        assertEquals(500, n)
        val reader = f.reader(
            FakeGiftEngine(List(n + 3) { FakeGiftEngine.count(1) }),
            GiftCountEngineRecorder(f.api, diagnostics),
        )
        repeat(n + 3) { reader.read(f.region) }
        assertEquals(n, diagnostics.records.size)
    }

    @Test fun `an engine error ends the engine for every later read of the run`() {
        for (error in FakeGiftEngine.RUN_ENDING_ERRORS) {
            val f = Fixture()
            val engine = FakeGiftEngine(listOf(error))
            val reader = f.reader(engine)
            assertEquals(Reading("x10", 10), reader.read(f.region), "${error.detail}")
            assertEquals(Reading("x10", 10), reader.read(f.region), "${error.detail}")
            assertEquals(1, engine.reads, "${error.detail}")
        }
    }

    @Test fun `a crop without gray pixels leaves only that read to Tesseract and the engine keeps reading`() {
        val f = Fixture()
        val engine = FakeGiftEngine(listOf(FakeGiftEngine.cropError(), FakeGiftEngine.count(5)))
        val reader = f.reader(engine)
        assertEquals(Reading("x10", 10), reader.read(f.region))
        assertEquals(Reading("x5", 5, answeredByEngine = true), reader.read(f.region))
        assertEquals(2, engine.reads)
        f.tesseractReads()
    }

    @Test fun `the engine and Tesseract are never mixed`() {
        // A weak engine "x16" and a Tesseract text that holds no count give no count, not the engine's 16.
        val f = Fixture(tesseract = "개")
        val weak = FakeGiftEngine.refused(EngineGiftUnknownReason.LowConfidence, "x16")
        assertEquals(Reading("개", null), f.reader(FakeGiftEngine(listOf(weak))).read(f.region))
    }

    @Test fun `the engine crop is closed when the engine throws a fatal error`() {
        val f = Fixture()
        val throwing = object : GiftCountEngine by FakeGiftEngine() {
            override val unavailableReason: String? = null
            override fun readGiftCount(crop: Pattern) = throw OutOfMemoryError("test")
        }
        try {
            f.reader(throwing).read(f.region)
        } catch (_: OutOfMemoryError) {
        }
        verify(exactly = 1) { f.engineCrop.close() }
    }

    // The script's hand-over: AutoGiftBox gives each gold ember count crop to the engine.

    private class Script(tesseract: String, val engine: FakeGiftEngine, server: GameServer = GameServer.Kr) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val checkRegion = Region(1627, 350, 140, 1500)
        val giftRegion = Region(1650, 500, 100, 100)
        val countRegion = AutoGiftBox.countRegion(server, giftRegion.location)
        val iconRegion = Region(-1480, -116, 300, 240) + giftRegion.location
        val engineCrop = mockk<Pattern>(relaxed = true)
        val check = mockk<Pattern>(relaxed = true)
        val gold = mockk<Pattern>(relaxed = true)
        val silver = mockk<Pattern>(relaxed = true)

        init {
            every { api.prefs.gameServer } returns server
            every { api.prefs.maxGoldEmberStackSize } returns 100
            every { api.prefs.maxGoldEmberTotalCount } returns 600
            every { api.images[Images.GiftBoxCheck] } returns check
            every { api.images[Images.GoldXP] } returns gold
            every { api.images[Images.SilverXP] } returns silver
            every { with(api) { checkRegion.findAll(check, any()) } } returns listOf(Match(giftRegion, 0.9))
            every { with(api) { iconRegion.contains(gold) } } returns true
            every { with(api) { countRegion.getPattern(GiftCountReader.ENGINE_TAG) } } returns engineCrop
            every { with(api) { countRegion.detectText(true) } } returns tesseract
        }

        fun box() = AutoGiftBox(
            mockk(relaxed = true), api, mockk(relaxed = true), mockk(relaxed = true), engine, GiftCountEngineRecorder.off(api),
        )

        fun clicks() = verify { with(api) { giftRegion.click(1) } }
        fun noClicks() = verify(exactly = 0) { with(api) { giftRegion.click(any()) } }
    }

    @Test fun `the script gives a gold ember count crop to the engine and picks the stack by its count`() {
        for (server in listOf(GameServer.Kr, GameServer.Jp.Original)) {
            val script = Script("unused", FakeGiftEngine(listOf(FakeGiftEngine.count(16))), server)
            val result = script.box().pickGifts(script.checkRegion)
            assertEquals(1, script.engine.reads, "$server")
            assertEquals(listOf(1, 16), listOf(result.pickedStacks, result.pickedGoldEmbers), "$server")
            script.clicks()
            verify(exactly = 0) { with(script.api) { script.countRegion.detectText(any()) } }
        }
    }

    @Test fun `a count above the stack limit is skipped whoever read it`() {
        val script = Script("x10", FakeGiftEngine(listOf(FakeGiftEngine.count(200))))
        val result = script.box().pickGifts(script.checkRegion)
        assertEquals(listOf(0, 0), listOf(result.pickedStacks, result.pickedGoldEmbers))
        script.noClicks()
    }

    @Test fun `an unknown count skips the card as before, after Tesseract had its turn`() {
        val script = Script("a stray text", FakeGiftEngine(listOf(FakeGiftEngine.REFUSALS[1])))
        val result = script.box().pickGifts(script.checkRegion)
        assertEquals(listOf(0, 0), listOf(result.pickedStacks, result.pickedGoldEmbers))
        script.noClicks()
        verify(exactly = 1) { with(script.api) { script.countRegion.detectText(true) } }
    }

    @Test fun `when the engine gives no answer the Tesseract count picks the card as before`() {
        for (engine in listOf(FakeGiftEngine(listOf(FakeGiftEngine.REFUSALS[0])), FakeGiftEngine(why = "no engine"))) {
            val script = Script("x7", engine)
            val result = script.box().pickGifts(script.checkRegion)
            assertEquals(listOf(1, 7), listOf(result.pickedStacks, result.pickedGoldEmbers))
            script.clicks()
        }
    }

    @Test fun `a stack that is not gold is picked without any count read`() {
        val script = Script("x7", FakeGiftEngine())
        every { with(script.api) { script.iconRegion.contains(script.gold) } } returns false
        every { with(script.api) { script.iconRegion.contains(script.silver) } } returns true
        val result = script.box().pickGifts(script.checkRegion)
        assertEquals(listOf(1, 0), listOf(result.pickedStacks, result.pickedGoldEmbers))
        assertEquals(0, script.engine.reads)
        verify(exactly = 0) { with(script.api) { script.countRegion.detectText(any()) } }
    }

    @Test fun `reading a count adds no tap and no wait to the script`() {
        val script = Script("x7", FakeGiftEngine(listOf(FakeGiftEngine.count(7))))
        script.box().pickGifts(script.checkRegion)
        verify(exactly = 0) { with(script.api) { any<Duration>().wait(any()) } }
        verify(exactly = 0) { with(script.api) { any<Location>().click(any()) } }
        verify(exactly = 1) { with(script.api) { script.giftRegion.click(any()) } }
    }
}
