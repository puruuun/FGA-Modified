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

        /**
         * Only a refusal for the digit confidence carries one: `Format` and `Range` have none (`np_turns.rs`). A size
         * refusal comes before the model runs, so it has no confidence at all (NaN on the wire).
         */
        fun refused(reason: EngineTurnsUnknownReason, text: String) = EngineNpTurns(
            EngineTurnsField.Unknown(reason), text,
            when {
                reason == EngineTurnsUnknownReason.CropSize -> null
                text.isEmpty() -> 0.0f
                else -> 0.7f
            },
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

/** The NP change turns read by the engine alone (issue #811 step 3b): its number, or unknown with its reason. */
class NpTurnsEngineOnlyTest {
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
        val region = Region(670, 764, 26, 34)
        val engineCrop = mockk<Pattern>(relaxed = true)

        init {
            every { api.prefs.gameServer } returns GameServer.Kr
            every { api.locations.battle.servantNpChangeTurnsRegion } returns region
            every { with(api) { region.getPattern(NpCardTypeReader.ENGINE_TAG) } } returns engineCrop
        }

        fun reader(
            engine: NpTurnsEngine,
            recorder: NpTurnsEngineRecorder = NpTurnsEngineRecorder.off(api),
        ) = NpCardTypeReader(api, engine, recorder)

        /** The reader cuts no crop but the engine's: no other reader reads the banner. */
        fun onlyEngineCrops() = verify(exactly = 0) { with(api) { any<Region>().getPattern(neq(NpCardTypeReader.ENGINE_TAG)) } }
    }

    @Test fun `the engine's number is the answer`() {
        val f = Fixture()
        val engine = FakeTurnsEngine(listOf(FakeTurnsEngine.turns(3)))
        assertEquals(TurnsReading("3", 3), f.reader(engine).readChangeTurns())
        assertEquals(1, engine.reads)
        verify(exactly = 1) { f.engineCrop.close() }
        f.onlyEngineCrops()
    }

    @Test fun `every refusal gives unknown turns with the engine's reason`() {
        for (refusal in FakeTurnsEngine.REFUSALS) {
            val f = Fixture()
            val reason = (refusal.field as EngineTurnsField.Unknown).reason.name +
                if (refusal.text.isEmpty()) "" else " text='${refusal.text}'"
            assertEquals(TurnsReading(refusal.text, null, reason), f.reader(FakeTurnsEngine(listOf(refusal))).readChangeTurns())
            f.onlyEngineCrops()
        }
    }

    @Test fun `an unavailable engine is not asked, no crop is cut, and the turns are unknown with its reason`() {
        for (engine in listOf(NoNpTurnsEngine, FakeTurnsEngine(why = "this run has no engine"))) {
            val f = Fixture()
            assertEquals(TurnsReading("", null, "Unavailable: ${engine.unavailableReason}"), f.reader(engine).readChangeTurns())
            if (engine is FakeTurnsEngine) assertEquals(0, engine.reads)
            verify(exactly = 0) { with(f.api) { any<Region>().getPattern(any()) } }
        }
    }

    @Test fun `with diagnostics on an unavailable engine is still not asked, and the record says why`() {
        val f = Fixture()
        val diagnostics = Recorder()
        val engine = FakeTurnsEngine(why = "this run has no engine")
        val reading = f.reader(engine, NpTurnsEngineRecorder(f.api, diagnostics)).readChangeTurns()
        assertEquals(TurnsReading("", null, "Unavailable: this run has no engine"), reading)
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
        val reader = f.reader(FakeTurnsEngine(listOf(FakeTurnsEngine.turns(4))), NpTurnsEngineRecorder(f.api, diagnostics))
        reader.readChangeTurns()
        val (name, images, json) = diagnostics.records.single()
        assertEquals("${NpTurnsEngineRecorder.DIAGNOSTIC_READER}/1-turns", name)
        assertEquals(mapOf("" to f.engineCrop), images)
        for (key in listOf("\"schema\":2", "\"reader\":\"npTurnsEngine\"", "\"answeredBy\":\"engine\"", "\"value\":4")) {
            assertTrue(key in json, "$key in $json")
        }
        assertTrue("tesseract" !in json, json)
    }

    @Test fun `diagnostics stop at the run's limit`() {
        val f = Fixture()
        val diagnostics = Recorder()
        val n = NpTurnsEngineRecorder.MAX_DIAGNOSTIC_CANDIDATES
        val reader = f.reader(FakeTurnsEngine(List(n + 3) { FakeTurnsEngine.turns(1) }), NpTurnsEngineRecorder(f.api, diagnostics))
        repeat(n + 3) { reader.readChangeTurns() }
        assertEquals(n, diagnostics.records.size)
    }

    @Test fun `an engine error ends the engine for every later read of the run`() {
        for (error in FakeTurnsEngine.RUN_ENDING_ERRORS) {
            val f = Fixture()
            val engine = FakeTurnsEngine(listOf(error))
            val reader = f.reader(engine)
            assertEquals(TurnsReading("", null, "EngineError: ${error.detail}"), reader.readChangeTurns(), "${error.detail}")
            val later = reader.readChangeTurns()
            assertNull(later.turns)
            assertTrue(later.unknownReason!!.startsWith("Unavailable: the engine failed in a read"), later.unknownReason)
            assertEquals(1, engine.reads, "${error.detail}")
        }
    }

    @Test fun `a crop without gray pixels leaves only that read unknown and the engine keeps reading`() {
        val f = Fixture()
        val engine = FakeTurnsEngine(listOf(FakeTurnsEngine.cropError(), FakeTurnsEngine.turns(5)))
        val reader = f.reader(engine)
        assertEquals(TurnsReading("", null, "EngineError: ${FakeTurnsEngine.NOT_GRAY}"), reader.readChangeTurns())
        assertEquals(TurnsReading("5", 5), reader.readChangeTurns())
        assertEquals(2, engine.reads)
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
