package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.modules.EngineNpTurns
import io.github.fate_grand_automata.scripts.modules.EngineTurnsField
import io.github.fate_grand_automata.scripts.modules.EngineTurnsUnknownReason
import io.github.fate_grand_automata.scripts.modules.NoNpTurnsEngine
import io.github.fate_grand_automata.scripts.modules.NpCardTypeReader
import io.github.fate_grand_automata.scripts.modules.NpCardTypeReader.TurnsReading
import io.github.fate_grand_automata.scripts.modules.NpTurnsEngine
import io.github.fate_grand_automata.scripts.modules.NpTurnsEngineRecorder
import io.github.lib_automata.OcrService
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.mockk.every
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
 * Answers only what the Rust NP change turns engine can answer: a queue of turns 1..9 with their text, reader
 * refusals with a reason, or an engine error. As in `RustSupportScoreEngine`, a crop without gray pixels
 * ([cropError]) is an engine error for that crop only and the engine stays usable; any other engine error (an
 * error reply, a malformed reply, a library throw) ends it for the rest of the run.
 */
internal class FakeTurnsEngine(answers: List<EngineNpTurns> = emptyList(), private var why: String? = null) : NpTurnsEngine {
    private val queue = ArrayDeque(answers)
    var reads = 0

    override val unavailableReason: String? get() = why
    override val loadTime: Duration? = null

    override fun readNpTurns(crop: Pattern): EngineNpTurns {
        check(why == null) { "read while unavailable" }
        reads++
        val answer = queue.removeFirstOrNull() ?: error("no scripted answer")
        if (answer.field == EngineTurnsField.Unknown(EngineTurnsUnknownReason.EngineError) && answer.detail != NOT_GRAY) {
            why = "the engine failed in a read and is not used again in this run: ${answer.detail}"
        }
        return answer
    }

    companion object {
        /** The detail `RustSupportScoreEngine` gives a crop without gray pixels. */
        const val NOT_GRAY = "the NP change turns crop is not a grayscale image"

        fun turns(value: Int) =
            EngineNpTurns(EngineTurnsField.Turns(value), "$value", 0.99f, 0.99f, 900.microseconds, 800.microseconds)

        /** Only a refusal for the digit confidence carries one: `Format` and `Range` have none (`np_turns.rs`). */
        fun refused(reason: EngineTurnsUnknownReason, text: String) = EngineNpTurns(
            EngineTurnsField.Unknown(reason), text,
            if (text.isEmpty()) 0.0f else 0.7f,
            if (text.isNotEmpty() && reason == EngineTurnsUnknownReason.LowConfidence) 0.7f else null,
            900.microseconds, 800.microseconds,
        )

        fun engineError(detail: String) = EngineNpTurns.unknown(EngineTurnsUnknownReason.EngineError, detail)

        fun cropError() = EngineNpTurns.unknown(EngineTurnsUnknownReason.EngineError, NOT_GRAY)

        /** What the reader can refuse with, each with a text it can come with. */
        val REFUSALS = listOf(
            refused(EngineTurnsUnknownReason.Blank, ""),
            refused(EngineTurnsUnknownReason.LowConfidence, "1"),
            refused(EngineTurnsUnknownReason.Format, "12"),
            refused(EngineTurnsUnknownReason.Range, "0"),
            refused(EngineTurnsUnknownReason.CropSize, ""),
        )

        /** The run-ending errors: an error reply of the library, a reply the wire refuses, a throw of the library. */
        val RUN_ENDING_ERRORS = listOf(
            engineError("panic: boom"),
            engineError("malformed engine reply: magic 0"),
            engineError("UnsatisfiedLinkError: readNpTurns"),
        )
    }
}

/**
 * The engine-first NP change turns read: the engine first, the existing Tesseract read exactly as before whenever
 * it gives no number, never mixed.
 */
class NpTurnsEngineFirstTest {
    private class Recorder : IReaderDiagnostics {
        override val enabled = true
        override val runId = "run"
        val records = mutableListOf<Triple<String, Map<String, Pattern>, String>>()
        override fun record(reader: String, stem: String, images: Map<String, Pattern>, json: String) {
            records += Triple("$reader/$stem", images, json)
        }
    }

    private class Fixture(tesseract: String = "2") {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val region = Region(670, 764, 26, 34)
        val engineCrop = mockk<Pattern>(relaxed = true)
        val tesseractCrop = mockk<Pattern>(relaxed = true)
        val ocr = mockk<OcrService>()

        init {
            every { api.prefs.gameServer } returns GameServer.Kr
            every { api.locations.battle.servantNpChangeTurnsRegion } returns region
            every { with(api) { region.getPattern(NpCardTypeReader.ENGINE_TAG) } } returns engineCrop
            every { with(api) { region.getPattern("NP change turns") } } returns tesseractCrop
            every { ocr.detectTextLine(tesseractCrop, NpCardTypeReader.TURN_DIGIT_OCR) } returns OcrText(tesseract, 90)
        }

        fun reader(
            engine: NpTurnsEngine,
            ocr: OcrService? = this.ocr,
            recorder: NpTurnsEngineRecorder = NpTurnsEngineRecorder.off(api),
        ) = NpCardTypeReader(api, ocr, engine, recorder)
    }

    @Test fun `the engine's number is the answer and Tesseract is not asked`() {
        val f = Fixture()
        val engine = FakeTurnsEngine(listOf(FakeTurnsEngine.turns(3)))
        assertEquals(TurnsReading("3", 3, answeredByEngine = true), f.reader(engine).readChangeTurns())
        assertEquals(1, engine.reads)
        verify(exactly = 0) { f.ocr.detectTextLine(any(), any()) }
        verify(exactly = 1) { f.engineCrop.close() }
    }

    @Test fun `every refusal leaves the crop to Tesseract exactly as without an engine`() {
        for (refusal in FakeTurnsEngine.REFUSALS) {
            val f = Fixture()
            val expected = f.reader(NoNpTurnsEngine).readChangeTurns()
            assertEquals(TurnsReading("2", 2), expected)
            assertEquals(expected, f.reader(FakeTurnsEngine(listOf(refusal))).readChangeTurns(), "$refusal")
            verify(exactly = 2) { f.ocr.detectTextLine(f.tesseractCrop, NpCardTypeReader.TURN_DIGIT_OCR) }
        }
    }

    @Test fun `an unavailable engine is not asked, no crop is cut for it, and the read equals a build without it`() {
        val f = Fixture()
        val engine = FakeTurnsEngine(why = "this run has no engine")
        assertEquals(f.reader(NoNpTurnsEngine).readChangeTurns(), f.reader(engine).readChangeTurns())
        assertEquals(0, engine.reads)
        verify(exactly = 0) { with(f.api) { any<Region>().getPattern(NpCardTypeReader.ENGINE_TAG) } }
    }

    @Test fun `with diagnostics on an unavailable engine is still not asked, and the record says why`() {
        val f = Fixture()
        val diagnostics = Recorder()
        val engine = FakeTurnsEngine(why = "this run has no engine")
        val reading = f.reader(engine, recorder = NpTurnsEngineRecorder(f.api, diagnostics)).readChangeTurns()
        assertEquals(TurnsReading("2", 2), reading)
        assertEquals(0, engine.reads)
        val json = diagnostics.records.single().third
        assertTrue("\"engineUnavailable\":\"this run has no engine\"" in json, json)
        assertTrue("\"answeredBy\":\"kotlin\"" in json, json)
        assertTrue("\"tesseract\":\"2\"" in json, json)
    }

    @Test fun `the record of an engine answer names the engine and keeps the crop`() {
        val f = Fixture()
        val diagnostics = Recorder()
        val reader = f.reader(FakeTurnsEngine(listOf(FakeTurnsEngine.turns(4))), recorder = NpTurnsEngineRecorder(f.api, diagnostics))
        reader.readChangeTurns()
        val (name, images, json) = diagnostics.records.single()
        assertEquals("${NpTurnsEngineRecorder.DIAGNOSTIC_READER}/1-turns", name)
        assertEquals(mapOf("" to f.engineCrop), images)
        assertTrue("\"answeredBy\":\"engine\"" in json, json)
        assertTrue("\"tesseract\":null" in json, json)
        assertTrue("\"value\":4" in json, json)
    }

    @Test fun `diagnostics stop at the run's limit`() {
        val f = Fixture()
        val diagnostics = Recorder()
        val n = NpTurnsEngineRecorder.MAX_DIAGNOSTIC_CANDIDATES
        val reader = f.reader(
            FakeTurnsEngine(List(n + 3) { FakeTurnsEngine.turns(1) }),
            recorder = NpTurnsEngineRecorder(f.api, diagnostics),
        )
        repeat(n + 3) { reader.readChangeTurns() }
        assertEquals(n, diagnostics.records.size)
    }

    @Test fun `an engine error ends the engine for every later read of the run`() {
        for (error in FakeTurnsEngine.RUN_ENDING_ERRORS) {
            val f = Fixture()
            val engine = FakeTurnsEngine(listOf(error))
            val reader = f.reader(engine)
            assertEquals(TurnsReading("2", 2), reader.readChangeTurns(), "${error.detail}")
            assertEquals(TurnsReading("2", 2), reader.readChangeTurns(), "${error.detail}")
            assertEquals(1, engine.reads, "${error.detail}")
        }
    }

    @Test fun `a crop without gray pixels leaves only that read to Tesseract and the engine keeps reading`() {
        val f = Fixture()
        val engine = FakeTurnsEngine(listOf(FakeTurnsEngine.cropError(), FakeTurnsEngine.turns(5)))
        val reader = f.reader(engine)
        assertEquals(TurnsReading("2", 2), reader.readChangeTurns())
        assertEquals(TurnsReading("5", 5, answeredByEngine = true), reader.readChangeTurns())
        assertEquals(2, engine.reads)
        verify(exactly = 1) { f.ocr.detectTextLine(any(), any()) }
    }

    @Test fun `the engine and Tesseract are never mixed`() {
        // A weak engine "3" and a Tesseract text that is no number give no turns, not the engine's 3.
        val f = Fixture(tesseract = "턴")
        val weak = FakeTurnsEngine.refused(EngineTurnsUnknownReason.LowConfidence, "3")
        assertEquals(TurnsReading("턴", null), f.reader(FakeTurnsEngine(listOf(weak))).readChangeTurns())
    }

    @Test fun `without OCR the engine's number is still the answer, and a refusal gives null as before`() {
        val f = Fixture()
        assertEquals(TurnsReading("6", 6, answeredByEngine = true), f.reader(FakeTurnsEngine(listOf(FakeTurnsEngine.turns(6))), ocr = null).readChangeTurns())
        val refusal = FakeTurnsEngine.REFUSALS[1]
        assertNull(f.reader(FakeTurnsEngine(listOf(refusal)), ocr = null).readChangeTurns())
        assertNull(f.reader(NoNpTurnsEngine, ocr = null).readChangeTurns())
    }

    @Test fun `the engine crop is closed when the engine throws a fatal error`() {
        val f = Fixture()
        val throwing = object : NpTurnsEngine by FakeTurnsEngine() {
            override val unavailableReason: String? = null
            override fun readNpTurns(crop: Pattern) = throw OutOfMemoryError("test")
        }
        assertFailsWith<OutOfMemoryError> { f.reader(throwing).readChangeTurns() }
        verify(exactly = 1) { f.engineCrop.close() }
    }
}
