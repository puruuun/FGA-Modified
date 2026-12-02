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
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
 * The gift box count read by the engine alone (issue #811 step 3b): its count, or unknown with its reason, and the
 * script's hand-over: a gold ember card whose count is unknown is skipped and logged, never collected on a guess.
 * No OCR: the api's text read fails the test if it is called.
 */
class GiftCountEngineOnlyTest {
    private class Recorder : IReaderDiagnostics {
        override val enabled = true
        override val runId = "run"
        val records = mutableListOf<Triple<String, Map<String, Pattern>, String>>()
        override fun record(reader: String, stem: String, images: Map<String, Pattern>, json: String) {
            records += Triple("$reader/$stem", images, json)
        }
    }

    private class Fixture {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val region = Region(700, 485, 300, 100)
        val engineCrop = mockk<Pattern>(relaxed = true)

        init {
            every { api.prefs.gameServer } returns GameServer.Kr
            every { with(api) { region.getPattern(GiftCountReader.ENGINE_TAG) } } returns engineCrop
            every { with(api) { any<Region>().detectText(any()) } } throws AssertionError("OCR was asked")
        }

        fun reader(
            engine: GiftCountEngine,
            recorder: GiftCountEngineRecorder = GiftCountEngineRecorder.off(api),
        ) = GiftCountReader(api, engine, recorder)
    }

    @Test fun `the engine's count is the answer`() {
        val f = Fixture()
        val engine = FakeGiftEngine(listOf(FakeGiftEngine.count(16)))
        assertEquals(Reading("x16", 16), f.reader(engine).read(f.region))
        assertEquals(1, engine.reads)
        verify(exactly = 1) { f.engineCrop.close() }
    }

    @Test fun `every refusal gives no count with the engine's reason`() {
        for (refusal in FakeGiftEngine.REFUSALS) {
            val f = Fixture()
            val reason = (refusal.field as EngineGiftField.Unknown).reason.name +
                if (refusal.text.isEmpty()) "" else " text='${refusal.text}'"
            assertEquals(Reading(refusal.text, null, reason), f.reader(FakeGiftEngine(listOf(refusal))).read(f.region), "$refusal")
        }
    }

    @Test fun `an unavailable engine is not asked, no crop is cut, and the count is unknown with its reason`() {
        for (engine in listOf(NoGiftCountEngine, FakeGiftEngine(why = "this run has no engine"))) {
            val f = Fixture()
            assertEquals(Reading("", null, "Unavailable: ${engine.unavailableReason}"), f.reader(engine).read(f.region))
            if (engine is FakeGiftEngine) assertEquals(0, engine.reads)
            verify(exactly = 0) { with(f.api) { any<Region>().getPattern(any()) } }
        }
    }

    @Test fun `a server the engine was not measured on gives no count and the engine is not asked`() {
        for (server in listOf(GameServer.En.Original, GameServer.Jp.BetterFGO, GameServer.Cn, GameServer.Tw)) {
            val f = Fixture()
            every { f.api.prefs.gameServer } returns server
            val engine = FakeGiftEngine(listOf(FakeGiftEngine.count(16)))
            assertEquals(Reading("", null, "Unavailable: ${GiftCountReader.NOT_MEASURED}"), f.reader(engine).read(f.region), "$server")
            assertEquals(0, engine.reads, "$server")
            verify(exactly = 0) { with(f.api) { any<Region>().getPattern(GiftCountReader.ENGINE_TAG) } }
        }
    }

    @Test fun `with diagnostics on an unavailable engine is still not asked, and the record says why`() {
        val f = Fixture()
        val diagnostics = Recorder()
        val engine = FakeGiftEngine(why = "this run has no engine")
        val reading = f.reader(engine, GiftCountEngineRecorder(f.api, diagnostics)).read(f.region)
        assertEquals(Reading("", null, "Unavailable: this run has no engine"), reading)
        assertEquals(0, engine.reads)
        val json = diagnostics.records.single().third
        for (key in listOf("\"engineUnavailable\":\"this run has no engine\"", "\"answeredBy\":\"none\"",
            "\"unknownReason\":\"Unavailable: this run has no engine\"")) {
            assertTrue(key in json, "$key in $json")
        }
        verify(exactly = 1) { f.engineCrop.close() }
    }

    @Test fun `the record of an engine answer names the engine and keeps the crop`() {
        val f = Fixture()
        val diagnostics = Recorder()
        val reader = f.reader(FakeGiftEngine(listOf(FakeGiftEngine.count(28))), GiftCountEngineRecorder(f.api, diagnostics))
        reader.read(f.region)
        val (name, images, json) = diagnostics.records.single()
        assertEquals("${GiftCountEngineRecorder.DIAGNOSTIC_READER}/1-count", name)
        assertEquals(mapOf("" to f.engineCrop), images)
        for (key in listOf("\"schema\":2", "\"reader\":\"giftCountEngine\"", "\"answeredBy\":\"engine\"", "\"value\":28")) {
            assertTrue(key in json, "$key in $json")
        }
        assertTrue("tesseract" !in json, json)
    }

    @Test fun `diagnostics stop at the run's limit of 500`() {
        val f = Fixture()
        val diagnostics = Recorder()
        val n = GiftCountEngineRecorder.MAX_DIAGNOSTIC_CANDIDATES
        assertEquals(500, n)
        val reader = f.reader(FakeGiftEngine(List(n + 3) { FakeGiftEngine.count(1) }), GiftCountEngineRecorder(f.api, diagnostics))
        repeat(n + 3) { reader.read(f.region) }
        assertEquals(n, diagnostics.records.size)
    }

    @Test fun `an engine error ends the engine for every later read of the run`() {
        for (error in FakeGiftEngine.RUN_ENDING_ERRORS) {
            val f = Fixture()
            val engine = FakeGiftEngine(listOf(error))
            val reader = f.reader(engine)
            assertEquals(Reading("", null, "EngineError: ${error.detail}"), reader.read(f.region), "${error.detail}")
            val later = reader.read(f.region)
            assertNull(later.count)
            assertTrue(later.unknownReason!!.startsWith("Unavailable: the engine failed in a read"), later.unknownReason)
            assertEquals(1, engine.reads, "${error.detail}")
        }
    }

    @Test fun `a crop without gray pixels leaves only that read unknown and the engine keeps reading`() {
        val f = Fixture()
        val engine = FakeGiftEngine(listOf(FakeGiftEngine.cropError(), FakeGiftEngine.count(5)))
        val reader = f.reader(engine)
        assertEquals(Reading("", null, "EngineError: ${FakeGiftEngine.NOT_GRAY}"), reader.read(f.region))
        assertEquals(Reading("x5", 5), reader.read(f.region))
        assertEquals(2, engine.reads)
    }

    @Test fun `the engine crop is closed when the engine throws a fatal error`() {
        val f = Fixture()
        val throwing = object : GiftCountEngine by FakeGiftEngine() {
            override val unavailableReason: String? = null
            override fun readGiftCount(crop: Pattern) = throw OutOfMemoryError("test")
        }
        assertFailsWith<OutOfMemoryError> { f.reader(throwing).read(f.region) }
        verify(exactly = 1) { f.engineCrop.close() }
    }

    // The script's hand-over: AutoGiftBox gives each gold ember count crop to the engine.

    private class Script(val engine: FakeGiftEngine, server: GameServer = GameServer.Kr) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val checkRegion = Region(1627, 350, 140, 1500)
        val giftRegion = Region(1650, 500, 100, 100)
        val countRegion = AutoGiftBox.countRegion(server, giftRegion.location)
        val iconRegion = Region(-1480, -116, 300, 240) + giftRegion.location
        val engineCrop = mockk<Pattern>(relaxed = true)
        val check = mockk<Pattern>(relaxed = true)
        val gold = mockk<Pattern>(relaxed = true)
        val silver = mockk<Pattern>(relaxed = true)
        val logs = mutableListOf<ScriptLog>()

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
            every { with(api) { any<Region>().detectText(any()) } } throws AssertionError("OCR was asked")
            every { api.messages.log(capture(logs)) } just Runs
        }

        fun box() = AutoGiftBox(
            mockk(relaxed = true), api, mockk(relaxed = true), mockk(relaxed = true), engine, GiftCountEngineRecorder.off(api),
        )

        fun clicks() = verify { with(api) { giftRegion.click(1) } }
        fun noClicks() = verify(exactly = 0) { with(api) { giftRegion.click(any()) } }
        fun giftLines() = logs.filterIsInstance<ScriptLog.GiftBox>().map { it.message }
    }

    @Test fun `the script gives a gold ember count crop to the engine and picks the stack by its count`() {
        for (server in listOf(GameServer.Kr, GameServer.Jp.Original)) {
            val script = Script(FakeGiftEngine(listOf(FakeGiftEngine.count(16))), server)
            val result = script.box().pickGifts(script.checkRegion)
            assertEquals(1, script.engine.reads, "$server")
            assertEquals(listOf(1, 16), listOf(result.pickedStacks, result.pickedGoldEmbers), "$server")
            script.clicks()
            assertTrue(script.giftLines().isEmpty())
        }
    }

    @Test fun `a count above the stack limit is skipped`() {
        val script = Script(FakeGiftEngine(listOf(FakeGiftEngine.count(200))))
        val result = script.box().pickGifts(script.checkRegion)
        assertEquals(listOf(0, 0), listOf(result.pickedStacks, result.pickedGoldEmbers))
        script.noClicks()
    }

    @Test fun `a card whose count is unknown is skipped, counts nothing and is logged with the engine's reason`() {
        for ((engine, reason) in listOf(
            FakeGiftEngine(listOf(FakeGiftEngine.REFUSALS[1])) to "LowConfidence text='x16'",
            FakeGiftEngine(listOf(FakeGiftEngine.cropError())) to "EngineError: ${FakeGiftEngine.NOT_GRAY}",
            FakeGiftEngine(why = "this run has no engine") to "Unavailable: this run has no engine",
        )) {
            val script = Script(engine)
            val result = script.box().pickGifts(script.checkRegion)
            assertEquals(listOf(0, 0), listOf(result.pickedStacks, result.pickedGoldEmbers), reason)
            script.noClicks()
            val line = script.giftLines().single()
            assertTrue(line.endsWith("count unknown: $reason"), line)
        }
    }

    @Test fun `a stack that is not gold is picked without any count read`() {
        val script = Script(FakeGiftEngine())
        every { with(script.api) { script.iconRegion.contains(script.gold) } } returns false
        every { with(script.api) { script.iconRegion.contains(script.silver) } } returns true
        val result = script.box().pickGifts(script.checkRegion)
        assertEquals(listOf(1, 0), listOf(result.pickedStacks, result.pickedGoldEmbers))
        assertEquals(0, script.engine.reads)
    }

    @Test fun `reading a count adds no tap and no wait to the script`() {
        val script = Script(FakeGiftEngine(listOf(FakeGiftEngine.count(7))))
        script.box().pickGifts(script.checkRegion)
        verify(exactly = 0) { with(script.api) { any<Duration>().wait(any()) } }
        verify(exactly = 0) { with(script.api) { any<Location>().click(any()) } }
        verify(exactly = 1) { with(script.api) { script.giftRegion.click(any()) } }
    }
}
