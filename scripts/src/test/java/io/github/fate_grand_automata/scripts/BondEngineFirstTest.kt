package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.models.BondFrame
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.models.BondValue
import io.github.fate_grand_automata.scripts.modules.BondCrop
import io.github.fate_grand_automata.scripts.modules.BondEngine
import io.github.fate_grand_automata.scripts.modules.BondEngineRecorder
import io.github.fate_grand_automata.scripts.modules.BondReader
import io.github.fate_grand_automata.scripts.modules.BondTracker
import io.github.fate_grand_automata.scripts.modules.EngineBond
import io.github.fate_grand_automata.scripts.modules.EngineBondField
import io.github.fate_grand_automata.scripts.modules.EngineBondUnknownReason
import io.github.fate_grand_automata.scripts.modules.NoBondEngine
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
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

/**
 * The engine-first bond reads: the engine per crop first, the crop's existing Tesseract path exactly as before
 * whenever it gives no value, never mixed within a crop, and every guard after the read unchanged.
 */
class BondEngineFirstTest {
    private class Recorder : IReaderDiagnostics {
        override val enabled = true
        override val runId = "run"
        val records = mutableListOf<Triple<String, Map<String, Pattern>, String>>()
        override fun record(reader: String, stem: String, images: Map<String, Pattern>, json: String) {
            records += Triple("$reader/$stem", images, json)
        }
    }

    private fun reader(
        f: BondReaderFixture,
        engine: BondEngine,
        recorder: BondEngineRecorder = BondEngineRecorder.off(f.api),
    ) = BondReader(f.api, f.ocr, engine = engine, recorder = recorder)

    private fun gains(vararg answers: EngineBond) = FakeBondEngine(mapOf(BondCrop.Gain to answers.toList()))

    private val tesseractGain = BondValue.Gain(815, 590)

    @Test fun `the engine's gains are the columns' values and Tesseract is not asked`() {
        val f = BondReaderFixture()
        val engine = gains(*Array(5) { FakeBondEngine.gain(815, 600 + it) })
        val reader = reader(f, engine)
        val frame = reader.read()
        assertEquals(BondFrame.Normal((0..4).map { BondValue.Gain(815, 600 + it) }), frame)
        assertEquals(List(5) { BondCrop.Gain }, engine.reads)
        assertTrue(f.ocrCalls.isEmpty())
        assertEquals(List(5) { BondReader.ENGINE_REASON }, reader.lastColumns.map { it.reason })
        assertEquals(listOf(OcrText("+815(+600)", 99)), reader.lastColumns[0].candidates)
        assertTrue(" engine=[+815(+600)@99*1]" in reader.lastColumns[0].compact(), reader.lastColumns[0].compact())
    }

    @Test fun `every refusal but Blank leaves that column to Tesseract exactly as without an engine`() {
        for (refusal in FakeBondEngine.REFUSALS.filter { it.field != EngineBondField.Unknown(EngineBondUnknownReason.Blank) }) {
            val f = BondReaderFixture()
            val none = reader(f, NoBondEngine)
            val expected = none.read()
            val expectedColumns = none.lastColumns
            assertEquals(BondFrame.Normal(List(5) { tesseractGain }), expected)
            val callsWithout = f.ocrCalls.size
            f.ocrCalls.clear()
            val withEngine = reader(f, gains(*Array(5) { refusal }))
            assertEquals(expected, withEngine.read(), "$refusal")
            assertEquals(expectedColumns, withEngine.lastColumns, "$refusal")
            assertEquals(callsWithout, f.ocrCalls.size, "$refusal")
        }
    }

    @Test fun `a column the engine found blank is not read by Tesseract and is reported blank`() {
        val f = BondReaderFixture()
        val blank = FakeBondEngine.refused(EngineBondUnknownReason.Blank, "")
        val engine = gains(FakeBondEngine.gain(1670, 1174), FakeBondEngine.gain(1670, 723), FakeBondEngine.gain(1670, 723),
            FakeBondEngine.gain(1670, 1174), blank)
        val reader = reader(f, engine)
        val frame = reader.read() as BondFrame.Normal
        assertEquals(BondValue.Unknown, frame.values[4])
        assertEquals(BondValue.Gain(1670, 723), frame.values[2])
        assertTrue(f.ocrCalls.isEmpty())
        assertEquals(BondReader.BLANK_REASON, reader.lastColumns[4].reason)
        assertEquals(List(4) { BondReader.ENGINE_REASON }, reader.lastColumns.take(4).map { it.reason })
    }

    @Test fun `without an engine an empty column is read by Tesseract as before`() {
        for (engine in listOf(NoBondEngine, FakeBondEngine(why = "this run has no engine"),
            gains(*Array(5) { FakeBondEngine.engineError("panic: boom") }), gains(*Array(5) { FakeBondEngine.cropError() }))) {
            val f = BondReaderFixture(tesseract = "")
            val reader = reader(f, engine)
            val frame = reader.read() as BondFrame.Normal
            assertEquals(List(5) { BondValue.Unknown }, frame.values)
            assertTrue(f.ocrCalls.isNotEmpty())
            assertTrue(reader.lastColumns.none { it.reason == BondReader.BLANK_REASON })
        }
    }

    @Test fun `a Blank column is read only by the columns asked for and the settled gains judge the others`() {
        val f = BondReaderFixture()
        val engine = gains(FakeBondEngine.refused(EngineBondUnknownReason.Blank, ""), FakeBondEngine.gain(830, 2708, "830(+2,708)"))
        val reader = reader(f, engine)
        val settled = mapOf(0 to BondValue.Gain(1830, 1976), 1 to BondValue.Gain(1830, 1000), 2 to BondValue.Gain(1830, 1100))
        val frame = reader.read(true, setOf(3, 4), settled) as BondFrame.Normal
        assertEquals(listOf(3, 4), reader.lastColumns.map { it.column })
        assertEquals(List(5) { BondValue.Unknown }, frame.values)
        assertEquals(BondReader.BLANK_REASON, reader.lastColumns[0].reason)
        assertEquals("base conflict", reader.lastColumns[1].reason)
        assertEquals(2, engine.reads.size)
        assertTrue(f.ocrCalls.isEmpty())
    }

    @Test fun `an empty column in the tracker takes two frames with the engine and no Tesseract`() {
        val f = BondReaderFixture()
        every { f.api.prefs.bondTrackingFeatureEnabled } returns true
        val config = mockk<IBattleConfig>()
        every { config.trackBond } returns true
        every { config.stopOnBondMax } returns false
        val blank = FakeBondEngine.refused(EngineBondUnknownReason.Blank, "")
        val engine = gains(*Array(4) { FakeBondEngine.gain(1670, 1174 + it) }, blank, blank)
        val tracker = BondTracker(f.api, reader(f, engine), BattleState(), config)
        tracker.beginBattle()
        assertEquals(BondFrame.Normal(List(4) { BondValue.Gain(1670, 1174 + it) } + BondValue.Unknown), tracker.process())
        tracker.finishResult()
        assertEquals(6, engine.reads.size)
        assertTrue(f.ocrCalls.isEmpty())
        assertEquals(listOf(0, 0, 0, 0, 1), tracker.summary()!!.slots.map { it.missedRuns })
    }

    @Test fun `with an engine that is unavailable an empty column still takes four Tesseract frames`() {
        val f = BondReaderFixture(tesseract = "")
        every { f.api.prefs.bondTrackingFeatureEnabled } returns true
        val config = mockk<IBattleConfig>()
        every { config.trackBond } returns true
        every { config.stopOnBondMax } returns false
        val tracker = BondTracker(f.api, reader(f, FakeBondEngine(why = "this run has no engine")), BattleState(), config)
        tracker.beginBattle()
        tracker.process()
        // Four frames of five columns, each read by all 18 profiles (no value, so every retry runs).
        assertEquals(4 * 5 * 18, f.ocrCalls.size)
    }

    @Test fun `the engine and Tesseract are never mixed within a column`() {
        // A weak engine read and Tesseract reads that never agree give no value, not the engine's.
        val f = BondReaderFixture(tesseract = "NEXT")
        val weak = FakeBondEngine.refused(EngineBondUnknownReason.LowConfidence, "+815(+590)")
        val reader = reader(f, gains(*Array(5) { weak }))
        assertEquals(BondFrame.Normal(List(5) { BondValue.Unknown }), reader.read())
        assertTrue(reader.lastColumns.all { column -> column.candidates.all { it.text == "NEXT" } })
    }

    @Test fun `an unavailable engine is not asked and the frame equals a build without it`() {
        val f = BondReaderFixture()
        val expected = reader(f, NoBondEngine).read()
        val engine = FakeBondEngine(why = "this run has no engine")
        assertEquals(expected, reader(f, engine).read())
        assertTrue(engine.reads.isEmpty())
    }

    @Test fun `MAX columns and disabled gain reading never reach the engine`() {
        val f = BondReaderFixture(max = setOf(1, 3))
        val engine = gains(*Array(3) { FakeBondEngine.gain(815, 590) })
        assertEquals(
            BondFrame.Normal(listOf(tesseractGain, BondValue.Max, tesseractGain, BondValue.Max, tesseractGain)),
            reader(f, engine).read(),
        )
        assertEquals(3, engine.reads.size)
        val off = FakeBondEngine()
        assertEquals(BondFrame.Normal(listOf(BondValue.Unknown, BondValue.Max, BondValue.Unknown, BondValue.Max,
            BondValue.Unknown)), reader(f, off).read(readGains = false))
        assertTrue(off.reads.isEmpty())
    }

    @Test fun `an engine gain whose base two other columns contradict is refused by the base cross-check`() {
        val f = BondReaderFixture()
        // The research's harsh cut: "830" for 1,830 at 0.9999. The others agree on base 1830.
        val engine = gains(
            FakeBondEngine.gain(830, 2708, "830(+2,708)"),
            FakeBondEngine.gain(1830, 1976),
            FakeBondEngine.gain(1830, 1000),
            FakeBondEngine.gain(1830, 1100),
            FakeBondEngine.gain(1830, 1200),
        )
        val reader = reader(f, engine)
        val frame = reader.read() as BondFrame.Normal
        assertEquals(BondValue.Unknown, frame.values[0])
        assertEquals("base conflict", reader.lastColumns[0].reason)
        assertEquals(BondValue.Gain(1830, 1976), frame.values[1])
    }

    @Test fun `an engine error ends the engine for every later read of the run`() {
        for (error in FakeBondEngine.RUN_ENDING_ERRORS) {
            val f = BondReaderFixture()
            val engine = gains(error)
            val reader = reader(f, engine)
            assertEquals(BondFrame.Normal(List(5) { tesseractGain }), reader.read(), "${error.detail}")
            reader.read()
            assertEquals(1, engine.reads.size, "${error.detail}")
        }
    }

    @Test fun `a crop without gray pixels leaves only that column to Tesseract and the engine keeps reading`() {
        val f = BondReaderFixture()
        val engine = gains(FakeBondEngine.cropError(), *Array(4) { FakeBondEngine.gain(815, 700) })
        val reader = reader(f, engine)
        assertEquals(BondFrame.Normal(listOf(tesseractGain) + List(4) { BondValue.Gain(815, 700) }), reader.read())
        assertEquals(5, engine.reads.size)
        assertTrue(f.ocrCalls.all { it === f.crops[0] })
    }

    @Test fun `the popup level is the engine's, and a refusal leaves it to Tesseract`() {
        val f = BondReaderFixture(popup = true)
        val engine = FakeBondEngine(mapOf(BondCrop.Level to listOf(FakeBondEngine.level(11))))
        assertEquals(BondFrame.LevelUp(11, null, true), reader(f, engine).read())
        assertEquals(listOf(BondCrop.Level), engine.reads)
        assertTrue(f.ocrCalls.isEmpty())
        val refused = FakeBondEngine(mapOf(BondCrop.Level to listOf(FakeBondEngine.refused(EngineBondUnknownReason.LowConfidence, "7"))))
        val expected = reader(f, NoBondEngine).read()
        assertEquals(BondFrame.LevelUp(7, null, false), expected)
        assertEquals(expected, reader(f, refused).read())
    }

    @Test fun `an engine level must agree with the digit-width rule on the same crop`() {
        // Two digits wide (50 px) but a one-digit level, and one digit wide (21 px) but a two-digit level: refused.
        for ((width, level) in listOf(50 to 9, 21 to 12)) {
            val f = BondReaderFixture(popup = true, levelPixels = levelCropPixels(width))
            val engine = FakeBondEngine(mapOf(BondCrop.Level to listOf(FakeBondEngine.level(level))))
            assertEquals(BondFrame.LevelUp(7, null, false), reader(f, engine).read(), "$width px, $level")
            assertTrue(f.ocrCalls.isNotEmpty(), "$width px, $level")
        }
        // Agreeing: taken.
        for ((width, level) in listOf(50 to 12, 21 to 9)) {
            val f = BondReaderFixture(popup = true, levelPixels = levelCropPixels(width))
            val engine = FakeBondEngine(mapOf(BondCrop.Level to listOf(FakeBondEngine.level(level))))
            assertEquals(BondFrame.LevelUp(level, null, level >= 10), reader(f, engine).read(), "$width px, $level")
            assertTrue(f.ocrCalls.isEmpty(), "$width px, $level")
        }
    }

    @Test fun `an engine level of ten or more reaches the bond MAX stop`() {
        val f = BondReaderFixture(popup = true)
        every { f.api.prefs.bondTrackingFeatureEnabled } returns true
        val config = mockk<IBattleConfig>()
        every { config.trackBond } returns true
        every { config.stopOnBondMax } returns true
        every { config.bondMaxIgnoredCharacters } returns emptySet()
        val engine = FakeBondEngine(mapOf(BondCrop.Level to List(2) { FakeBondEngine.level(11) }))
        val state = BattleState()
        val tracker = BondTracker(f.api, reader(f, engine), state, config)
        tracker.beginBattle()
        assertFailsWith<io.github.fate_grand_automata.scripts.entrypoints.AutoBattle.BattleExitException> { tracker.process() }
        assertEquals(1, state.runs)
        assertTrue(f.ocrCalls.isEmpty())
    }

    @Test fun `diagnostics record every crop with who answered, and stop at the run's limit`() {
        val f = BondReaderFixture()
        val diagnostics = Recorder()
        val recorder = BondEngineRecorder(f.api, diagnostics)
        val engine = gains(FakeBondEngine.gain(815, 590), *Array(4) { FakeBondEngine.REFUSALS[1] })
        reader(f, engine, recorder).read()
        assertEquals(5, diagnostics.records.size)
        val (name, images, json) = diagnostics.records[0]
        assertEquals("${BondEngineRecorder.DIAGNOSTIC_READER}/1-c1", name)
        assertEquals(mapOf("" to f.crops[0]), images)
        assertTrue("\"answeredBy\":\"engine\"" in json, json)
        assertTrue("\"tesseract\":null" in json, json)
        assertTrue("\"rule\":\"floor\"" in json, json)
        val kotlin = diagnostics.records[1].third
        assertTrue("\"answeredBy\":\"kotlin\"" in kotlin, kotlin)
        assertTrue("\"reason\":\"LowConfidence\"" in kotlin, kotlin)
        assertTrue("\"rule\":null" in kotlin, kotlin)

        // The limit is the recorder's; a reader per frame would only repeat the screen mocks 100 times.
        val limited = Recorder()
        val limitedRecorder = BondEngineRecorder(f.api, limited)
        val n = BondEngineRecorder.MAX_DIAGNOSTIC_CANDIDATES
        reader(f, gains(*Array(5) { FakeBondEngine.gain(815, 590) }), limitedRecorder).read()
        repeat(n) {
            limitedRecorder.record(BondCrop.Gain, 0, f.gainText[0], f.crops[0], FakeBondEngine.gain(815, 590), null, null,
                "815(590)", true, 0L)
        }
        assertEquals(n, limited.records.size)
    }

    @Test fun `diagnostics say when the among-digits rule accepted the engine's value`() {
        val f = BondReaderFixture()
        val diagnostics = Recorder()
        val recorder = BondEngineRecorder(f.api, diagnostics)
        val read = FakeBondEngine.level(7).copy(
            confidence = 0.879f, digitConfidence = 0.879f, digitConfidenceAmongDigits = 0.996f, acceptedAmongDigits = true,
        )
        recorder.record(BondCrop.Level, null, f.gainText[0], f.crops[0], read, null, null, "7", true, 0L)
        val json = diagnostics.records.single().third
        for (key in listOf("\"digitConfidence\":0.879", "\"digitConfidenceAmongDigits\":0.996", "\"rule\":\"amongDigits\"")) {
            assertTrue(key in json, "$key in $json")
        }
    }

    @Test fun `the tracker's frame carries the engine's gains from one read into the ledger`() {
        val f = BondReaderFixture()
        every { f.api.prefs.bondTrackingFeatureEnabled } returns true
        val config = mockk<IBattleConfig>()
        every { config.trackBond } returns true
        every { config.stopOnBondMax } returns false
        val engine = gains(*Array(20) { FakeBondEngine.gain(815, 600 + it % 5) })
        val tracker = BondTracker(f.api, reader(f, engine), BattleState(), config)
        tracker.beginBattle()
        assertEquals(BondFrame.Normal((0..4).map { BondValue.Gain(815, 600 + it) }), tracker.process())
        tracker.finishResult()
        assertEquals((0..4).map { 815L + 600 + it }, tracker.summary()!!.slots.map { it.total })
        assertEquals(5, engine.reads.size)
        assertTrue(f.ocrCalls.isEmpty())
    }

    @Test fun `a fatal error in the engine is not swallowed and the crop is still closed`() {
        val f = BondReaderFixture()
        val throwing = object : BondEngine by FakeBondEngine() {
            override val unavailableReason: String? = null
            override fun readBond(crop: Pattern, kind: BondCrop) = throw OutOfMemoryError("test")
        }
        assertFailsWith<OutOfMemoryError> { reader(f, throwing).read() }
        verify(exactly = 1) { f.crops[0].close() }
        assertNull(f.ocrCalls.firstOrNull())
    }

    @Test fun `the fake answers only what the reader can`() {
        assertFailsWith<IllegalArgumentException> { FakeBondEngine.level(1) }
        assertFailsWith<IllegalArgumentException> { FakeBondEngine.level(100) }
        fun read(kind: BondCrop, answer: EngineBond) =
            FakeBondEngine(mapOf(kind to listOf(answer))).readBond(mockk(), kind)
        // The characters of the profile, per kind.
        assertFailsWith<IllegalStateException> { read(BondCrop.Gain, FakeBondEngine.gain(1, 2, "1(+2)x")) }
        assertFailsWith<IllegalStateException> { read(BondCrop.Level, FakeBondEngine.refused(EngineBondUnknownReason.Format, "1,2")) }
        // A gain is not a level crop's answer and the reverse.
        assertFailsWith<IllegalStateException> { read(BondCrop.Level, FakeBondEngine.gain(1, 2)) }
        assertFailsWith<IllegalStateException> { read(BondCrop.Gain, FakeBondEngine.level(7)) }
        assertFailsWith<IllegalStateException> { read(BondCrop.Gain, FakeBondEngine.gain(-1, 2)) }
        // Only a LowConfidence with a digit has a digit confidence, and then its text passed the text floor.
        for (reason in listOf(EngineBondUnknownReason.Format, EngineBondUnknownReason.Range, EngineBondUnknownReason.Truncated)) {
            assertNull(FakeBondEngine.refused(reason, "+25(+6)").digitConfidence, "$reason")
            assertFailsWith<IllegalStateException> { read(BondCrop.Gain, FakeBondEngine.refused(reason, "+25(+6)", digitConfidence = 0.6f)) }
        }
        assertFailsWith<IllegalStateException> {
            read(BondCrop.Gain, FakeBondEngine.refused(EngineBondUnknownReason.LowConfidence, "+25(+6)", confidence = 0.8f, digitConfidence = 0.6f))
        }
        assertFailsWith<IllegalStateException> {
            read(BondCrop.Gain, FakeBondEngine.refused(EngineBondUnknownReason.LowConfidence, "+25(+6)", confidence = 0.95f, digitConfidence = null))
        }
        // Format, Range and a gain's Truncated come after the text-confidence check: below the floor they are not given.
        for (reason in listOf(EngineBondUnknownReason.Format, EngineBondUnknownReason.Range)) {
            for (kind in BondCrop.entries) {
                assertFailsWith<IllegalStateException>("$reason $kind") {
                    read(kind, FakeBondEngine.refused(reason, if (kind == BondCrop.Gain) "+25(+6)" else "12", confidence = 0.8f))
                }
            }
        }
        assertFailsWith<IllegalStateException> {
            read(BondCrop.Gain, FakeBondEngine.refused(EngineBondUnknownReason.Truncated, "+25(+6)", confidence = 0.8f))
        }
        // A level's left cut is checked before it, so a low text confidence comes with it.
        read(BondCrop.Level, FakeBondEngine.refused(EngineBondUnknownReason.Truncated, "6", confidence = 0.8f))
        // A one-digit level below the text floor can still carry its digit's confidence (second pass failed the digit
        // rule); a two-digit level or a gain cannot.
        read(BondCrop.Level, FakeBondEngine.refused(EngineBondUnknownReason.LowConfidence, "7", confidence = 0.8f, digitConfidence = 0.6f))
        read(BondCrop.Level, FakeBondEngine.refused(EngineBondUnknownReason.LowConfidence, "7", confidence = 0.8f, digitConfidence = null))
        assertFailsWith<IllegalStateException> {
            read(BondCrop.Level, FakeBondEngine.refused(EngineBondUnknownReason.LowConfidence, "17", confidence = 0.8f, digitConfidence = 0.6f))
        }
        // The text of a value is the value.
        assertFailsWith<IllegalStateException> { read(BondCrop.Gain, FakeBondEngine.gain(25, 6, "+26(+6)")) }
        assertFailsWith<IllegalStateException> { read(BondCrop.Gain, FakeBondEngine.gain(1830, 6, "1,83(+6)")) }
        assertFailsWith<IllegalStateException> { read(BondCrop.Gain, FakeBondEngine.gain(25, 6, "+25(+6")) }
        assertFailsWith<IllegalStateException> { read(BondCrop.Level, FakeBondEngine.level(7).copy(text = "8")) }
        assertFailsWith<IllegalStateException> { read(BondCrop.Level, FakeBondEngine.level(7).copy(field = EngineBondField.Level(1), text = "1")) }
        read(BondCrop.Gain, FakeBondEngine.gain(1830, 2708, "+1,830 (+2,708)"))
        read(BondCrop.Gain, FakeBondEngine.gain(25, 6, "25(6)"))
        // A refusal after a read always has a text confidence: blank and size give 0.0.
        assertEquals(0.0f, FakeBondEngine.REFUSALS[0].confidence)
        assertEquals(0.0f, FakeBondEngine.REFUSALS[4].confidence)
        assertEquals(
            EngineBondUnknownReason.entries.filter { it != EngineBondUnknownReason.EngineError && it != EngineBondUnknownReason.Unavailable }.toSet(),
            FakeBondEngine.REFUSALS.map { (it.field as io.github.fate_grand_automata.scripts.modules.EngineBondField.Unknown).reason }.toSet(),
        )
    }

    @Test fun `the tracker logs the engine as the rule of an engine column`() {
        val f = BondReaderFixture()
        every { f.api.prefs.bondTrackingFeatureEnabled } returns true
        val config = mockk<IBattleConfig>()
        every { config.trackBond } returns true
        every { config.stopOnBondMax } returns false
        val logs = mutableListOf<ScriptLog>()
        every { f.api.messages.log(capture(logs)) } just Runs
        val engine = gains(*Array(20) { FakeBondEngine.gain(815, 600 + it % 5) })
        BondTracker(f.api, reader(f, engine), BattleState(), config).also { it.beginBattle() }.process()
        val lines = logs.filterIsInstance<ScriptLog.Bond>().map { it.message }
        for (column in 1..5) {
            assertTrue(lines.any { "final c$column=" in it && "rule=engine" in it }, "c$column in $lines")
        }
    }

    @Test fun `the reader says whether the popup level is the engine's after the digit-width check`() {
        fun byEngine(width: Int?, answer: EngineBond?): Boolean {
            val f = BondReaderFixture(popup = true, levelPixels = width?.let { levelCropPixels(it) } ?: ByteArray(90 * 55))
            val reader = reader(f, answer?.let { FakeBondEngine(mapOf(BondCrop.Level to listOf(it))) } ?: NoBondEngine)
            reader.read()
            return reader.lastLevelByEngine
        }
        assertTrue(byEngine(null, FakeBondEngine.level(11)))
        assertTrue(byEngine(50, FakeBondEngine.level(12)))
        // A one-digit level on a two-digit width is the width rule's refusal: Tesseract answers.
        assertEquals(false, byEngine(50, FakeBondEngine.level(9)))
        assertEquals(false, byEngine(null, FakeBondEngine.refused(EngineBondUnknownReason.LowConfidence, "7")))
        assertEquals(false, byEngine(null, null))
    }

    @Test fun `the popup's gray pixels are measured once, and only when the width is needed`() {
        // No engine and a level from Tesseract: the width is not needed.
        val plain = BondReaderFixture(popup = true)
        assertEquals(BondFrame.LevelUp(7, null, false), reader(plain, NoBondEngine).read())
        verify(exactly = 0) { plain.levelCrop.grayPixels() }
        // An engine level is checked against the width, once.
        val answered = BondReaderFixture(popup = true)
        reader(answered, FakeBondEngine(mapOf(BondCrop.Level to listOf(FakeBondEngine.level(11))))).read()
        verify(exactly = 1) { answered.levelCrop.grayPixels() }
        // Neither reader gives a level: the width decides the stop, from the one measurement.
        val unread = BondReaderFixture(popup = true, tesseractLevel = "NEXT", levelPixels = levelCropPixels(50))
        val refused = FakeBondEngine(mapOf(BondCrop.Level to listOf(FakeBondEngine.refused(EngineBondUnknownReason.LowConfidence, "7"))))
        assertEquals(BondFrame.LevelUp(null, null, true), reader(unread, refused).read())
        verify(exactly = 1) { unread.levelCrop.grayPixels() }
        val noEngine = BondReaderFixture(popup = true, tesseractLevel = "NEXT", levelPixels = levelCropPixels(50))
        assertEquals(BondFrame.LevelUp(null, null, true), reader(noEngine, NoBondEngine).read())
        verify(exactly = 1) { noEngine.levelCrop.grayPixels() }
        // The engine's two-digit level on a one-digit width is refused by the width check, Tesseract reads nothing,
        // and the stop is decided from that same measurement.
        val refusedByWidth = BondReaderFixture(popup = true, tesseractLevel = "NEXT", levelPixels = levelCropPixels(21))
        val twelve = FakeBondEngine(mapOf(BondCrop.Level to listOf(FakeBondEngine.level(12))))
        assertEquals(BondFrame.LevelUp(null, null, false), reader(refusedByWidth, twelve).read())
        assertTrue(refusedByWidth.ocrCalls.isNotEmpty())
        verify(exactly = 1) { refusedByWidth.levelCrop.grayPixels() }
    }

    @Test fun `a later frame does not keep the earlier popup level as the engine's`() {
        val f = BondReaderFixture(popup = true)
        val engine = FakeBondEngine(mapOf(
            BondCrop.Level to listOf(FakeBondEngine.level(11)),
            BondCrop.Gain to List(5) { FakeBondEngine.gain(815, 590) },
        ))
        val reader = reader(f, engine)
        assertEquals(BondFrame.LevelUp(11, null, true), reader.read())
        assertTrue(reader.lastLevelByEngine)
        // The same reader meets the result screen next.
        val popupTitle = io.github.lib_automata.Region(2, 2, 2, 2)
        val resultTitle = io.github.lib_automata.Region(1, 1, 1, 1)
        every { with(f.api) { popupTitle.findAll(any(), any()) } } returns emptyList()
        every { with(f.api) { resultTitle.findAll(any(), any()) } } returns listOf(io.github.lib_automata.Match(resultTitle, 0.99))
        assertEquals(BondFrame.Normal(List(5) { BondValue.Gain(815, 590) }), reader.read())
        assertEquals(false, reader.lastLevelByEngine)
    }
}
