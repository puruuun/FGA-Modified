package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.models.BondFrame
import io.github.fate_grand_automata.scripts.models.BondValue
import io.github.fate_grand_automata.scripts.models.battle.BattleState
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

// #811
class BondEngineOnlyTest {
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
    ) = BondReader(f.api, engine = engine, recorder = recorder)

    private fun gains(vararg answers: EngineBond) = FakeBondEngine(mapOf(BondCrop.Gain to answers.toList()))

    private fun tracking(
        f: BondReaderFixture,
        stopOnMax: Boolean = false,
    ): Pair<
        IBattleConfig,
        MutableList<ScriptLog>,
        > {
        every { f.api.prefs.bondTrackingFeatureEnabled } returns true
        val config = mockk<IBattleConfig>()
        every { config.trackBond } returns true
        every { config.stopOnBondMax } returns stopOnMax
        every { config.bondMaxIgnoredCharacters } returns emptySet()
        val logs = mutableListOf<ScriptLog>()
        every { f.api.messages.log(capture(logs)) } just Runs
        return config to logs
    }

    private fun List<ScriptLog>.bondLines() = filterIsInstance<ScriptLog.Bond>().map { it.message }

    @Test fun `the engine's gains are the columns' values`() {
        val f = BondReaderFixture()
        val engine = gains(*Array(5) { FakeBondEngine.gain(815, 600 + it) })
        val reader = reader(f, engine)
        val frame = reader.read()
        assertEquals(BondFrame.Normal((0..4).map { BondValue.Gain(815, 600 + it) }), frame)
        assertEquals(List(5) { BondCrop.Gain }, engine.reads)
        assertEquals(List(5) { BondReader.ENGINE_REASON }, reader.lastColumns.map { it.reason })
        assertEquals("+815(+600)", reader.lastColumns[0].text)
        assertEquals("c1=Gain(base=815, bonus=600)(engine) engine='+815(+600)'", reader.lastColumns[0].compact())
    }

    @Test fun `every refusal leaves its column unknown with the engine's reason`() {
        for (refusal in FakeBondEngine.REFUSALS) {
            val f = BondReaderFixture()
            val reader = reader(f, gains(*Array(5) { refusal }))
            assertEquals(BondFrame.Normal(List(5) { BondValue.Unknown }), reader.read(), "$refusal")
            val reason = (refusal.field as EngineBondField.Unknown).reason
            val expected = if (reason == EngineBondUnknownReason.Blank) {
                BondReader.BLANK_REASON
            } else {
                reason.name + if (refusal.text.isEmpty()) "" else " text='${refusal.text}'"
            }
            assertEquals(List(5) { expected }, reader.lastColumns.map { it.reason }, "$refusal")
            assertTrue(reader.lastColumns.all { it.text == null }, "$refusal")
        }
    }

    @Test fun `a column the engine found blank is reported blank`() {
        val f = BondReaderFixture()
        val blank = FakeBondEngine.refused(EngineBondUnknownReason.Blank, "")
        val engine =
            gains(
                FakeBondEngine.gain(1670, 1174),
                FakeBondEngine.gain(1670, 723),
                FakeBondEngine.gain(1670, 723),
                FakeBondEngine.gain(1670, 1174),
                blank,
            )
        val reader = reader(f, engine)
        val frame = reader.read() as BondFrame.Normal
        assertEquals(BondValue.Unknown, frame.values[4])
        assertEquals(BondValue.Gain(1670, 723), frame.values[2])
        assertEquals(BondReader.BLANK_REASON, reader.lastColumns[4].reason)
        assertEquals(List(4) { BondReader.ENGINE_REASON }, reader.lastColumns.take(4).map { it.reason })
    }

    @Test fun `an unavailable engine is not asked and every column is unknown with its reason`() {
        for (engine in listOf(NoBondEngine, FakeBondEngine(why = "this run has no engine"))) {
            val f = BondReaderFixture()
            val reader = reader(f, engine)
            assertEquals(BondFrame.Normal(List(5) { BondValue.Unknown }), reader.read())
            val why = engine.unavailableReason
            assertEquals(List(5) { "Unavailable: $why" }, reader.lastColumns.map { it.reason })
            if (engine is FakeBondEngine) assertTrue(engine.reads.isEmpty())
            verify(exactly = 0) { with(f.api) { any<Region>().getPattern(any()) } }
        }
    }

    @Test fun `without an engine the popup's level crop is still cut for the digit-width rule`() {
        val f = BondReaderFixture(popup = true, levelPixels = levelCropPixels(50))
        assertEquals(BondFrame.LevelUp(null, null, true), reader(f, NoBondEngine).read())
        verify(exactly = 1) { with(f.api) { f.levelRegion.getPattern("bond_text") } }
        verify(exactly = 1) { f.levelCrop.close() }
    }

    @Test fun `an engine error ends the engine for every later read of the run and the run goes on`() {
        for (error in FakeBondEngine.RUN_ENDING_ERRORS) {
            val f = BondReaderFixture()
            val engine = gains(error)
            val reader = reader(f, engine)
            assertEquals(BondFrame.Normal(List(5) { BondValue.Unknown }), reader.read(), "${error.detail}")
            assertEquals("EngineError: ${error.detail}", reader.lastColumns[0].reason)
            assertTrue(
                reader.lastColumns.drop(1).all { it.reason!!.startsWith("Unavailable: the engine failed in a read") },
            )
            reader.read()
            assertEquals(1, engine.reads.size, "${error.detail}")
        }
    }

    @Test fun `a crop without gray pixels leaves only that column unknown and the engine keeps reading`() {
        val f = BondReaderFixture()
        val engine = gains(FakeBondEngine.cropError(), *Array(4) { FakeBondEngine.gain(815, 700) })
        val reader = reader(f, engine)
        assertEquals(BondFrame.Normal(listOf(BondValue.Unknown) + List(4) { BondValue.Gain(815, 700) }), reader.read())
        assertEquals("EngineError: ${FakeBondEngine.NOT_GRAY}", reader.lastColumns[0].reason)
        assertEquals(5, engine.reads.size)
    }

    @Test fun `a Blank column is read only by the columns asked for and the settled gains judge the others`() {
        val f = BondReaderFixture()
        val engine = gains(
            FakeBondEngine.refused(EngineBondUnknownReason.Blank, ""),
            FakeBondEngine.gain(830, 2708, "830(+2,708)"),
        )
        val reader = reader(f, engine)
        val settled =
            mapOf(0 to BondValue.Gain(1830, 1976), 1 to BondValue.Gain(1830, 1000), 2 to BondValue.Gain(1830, 1100))
        val frame = reader.read(true, setOf(3, 4), settled) as BondFrame.Normal
        assertEquals(listOf(3, 4), reader.lastColumns.map { it.column })
        assertEquals(List(5) { BondValue.Unknown }, frame.values)
        assertEquals(BondReader.BLANK_REASON, reader.lastColumns[0].reason)
        assertEquals(BondReader.BASE_CONFLICT_REASON, reader.lastColumns[1].reason)
        assertEquals(2, engine.reads.size)
    }

    @Test fun `an engine gain whose base two other columns contradict is refused by the base cross-check`() {
        val f = BondReaderFixture()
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
        assertEquals(BondReader.BASE_CONFLICT_REASON, reader.lastColumns[0].reason)
        assertEquals(BondValue.Gain(1830, 1976), frame.values[1])
    }

    @Test
    fun `the base cross-check judges a snapshot, refuses every gain under two shared bases and keeps other columns`() {
        fun column(index: Int, base: Int, reason: String = BondReader.ENGINE_REASON) =
            BondReader.ColumnReading(index, BondValue.Gain(base, 805), "+$base(+805)", reason)
        val anchors = listOf(column(0, 1318), column(1, 1318))
        assertEquals(column(2, 18), BondReader.crossCheck(listOf(anchors[0], column(2, 18)))[1])
        val ambiguous = anchors + listOf(column(2, 18), column(3, 18), column(4, 99))
        assertEquals(BondReader.CONFLICTING_BASES_REASON, BondReader.crossCheck(ambiguous)[4].reason)
        assertEquals(BondValue.Unknown, BondReader.crossCheck(ambiguous)[4].value)
        val unknown = BondReader.ColumnReading(2, BondValue.Unknown, null, "LowConfidence text='+18(+805)'")
        assertEquals(unknown, BondReader.crossCheck(anchors + unknown)[2])
        val settled = column(2, 18, "settled")
        assertEquals(settled, BondReader.crossCheck(anchors + settled)[2])
        val all = anchors + column(2, 18)
        assertEquals(BondReader.crossCheck(all).reversed(), BondReader.crossCheck(all.reversed()))
    }

    @Test fun `MAX columns and disabled gain reading never reach the engine`() {
        val f = BondReaderFixture(max = setOf(1, 3))
        val engine = gains(*Array(3) { FakeBondEngine.gain(815, 590) })
        val gain = BondValue.Gain(815, 590)
        assertEquals(BondFrame.Normal(listOf(gain, BondValue.Max, gain, BondValue.Max, gain)), reader(f, engine).read())
        assertEquals(3, engine.reads.size)
        val off = FakeBondEngine()
        assertEquals(
            BondFrame.Normal(
                listOf(
                    BondValue.Unknown,
                    BondValue.Max,
                    BondValue.Unknown,
                    BondValue.Max,
                    BondValue.Unknown,
                ),
            ),
            reader(f, off).read(readGains = false),
        )
        assertTrue(off.reads.isEmpty())
    }

    @Test fun `an empty column in the tracker takes two frames`() {
        val f = BondReaderFixture()
        val (config) = tracking(f)
        val blank = FakeBondEngine.refused(EngineBondUnknownReason.Blank, "")
        val engine = gains(*Array(4) { FakeBondEngine.gain(1670, 1174 + it) }, blank, blank)
        val tracker = BondTracker(f.api, reader(f, engine), BattleState(), config)
        tracker.beginBattle()
        assertEquals(
            BondFrame.Normal(List(4) { BondValue.Gain(1670, 1174 + it) } + BondValue.Unknown),
            tracker.process(),
        )
        tracker.finishResult()
        assertEquals(6, engine.reads.size)
        assertEquals(listOf(0, 0, 0, 0, 1), tracker.summary()!!.slots.map { it.missedRuns })
    }

    @Test fun `an unknown column is read again in the next frame and takes the value that frame reads`() {
        val f = BondReaderFixture()
        val (config, logs) = tracking(f)
        val weak = FakeBondEngine.refused(EngineBondUnknownReason.LowConfidence, "+815(+604)")
        val engine = gains(*Array(4) { FakeBondEngine.gain(815, 600 + it) }, weak, FakeBondEngine.gain(815, 604))
        val tracker = BondTracker(f.api, reader(f, engine), BattleState(), config)
        tracker.beginBattle()
        assertEquals(BondFrame.Normal((0..4).map { BondValue.Gain(815, 600 + it) }), tracker.process())
        assertEquals(6, engine.reads.size)
        assertTrue(
            logs.bondLines().any { "read=0 c5=Unknown(LowConfidence text='+815(+604)')" in it },
            "${logs.bondLines()}",
        )
    }

    @Test fun `a column unknown in every frame is recorded unknown with the last reason, never a guess`() {
        val f = BondReaderFixture()
        val (config, logs) = tracking(f)
        val weak = FakeBondEngine.refused(EngineBondUnknownReason.LowConfidence, "+815(+604)")
        val engine = gains(*Array(4) { FakeBondEngine.gain(815, 600 + it) }, *Array(4) { weak })
        val tracker = BondTracker(f.api, reader(f, engine), BattleState(), config)
        tracker.beginBattle()
        assertEquals(
            BondFrame.Normal((0..3).map { BondValue.Gain(815, 600 + it) } + BondValue.Unknown),
            tracker.process(),
        )
        tracker.finishResult()
        assertEquals(8, engine.reads.size)
        val summary = tracker.summary()!!.slots
        assertEquals(listOf(0, 0, 0, 0, 1), summary.map { it.missedRuns })
        assertEquals(0L, summary[4].total)
        assertEquals(0, summary[4].readRuns)
        assertTrue(
            logs.bondLines().any { "final c5=Unknown reason=unknown: LowConfidence text='+815(+604)' rule=none" in it },
            "${logs.bondLines()}",
        )
    }

    @Test
    fun `with the engine unavailable the tracker reads one frame, asks no engine and records every column unknown`() {
        val f = BondReaderFixture()
        val (config, logs) = tracking(f)
        val engine = FakeBondEngine(why = "this run has no engine")
        val tracker = BondTracker(f.api, reader(f, engine), BattleState(), config)
        tracker.beginBattle()
        assertEquals(BondFrame.Normal(List(5) { BondValue.Unknown }), tracker.process())
        tracker.finishResult()
        assertTrue(engine.reads.isEmpty())
        assertEquals(List(5) { 1 }, tracker.summary()!!.slots.map { it.missedRuns })
        val lines = logs.bondLines()
        assertEquals(1, lines.count { "Normal" in it })
        verify(exactly = 1) { with(f.api) { any<kotlin.time.Duration>().wait(any()) } }
        assertTrue(lines.any { "final c1=Unknown reason=unknown: Unavailable: this run has no engine" in it }, "$lines")
    }

    @Test fun `an engine lost in the first frame ends the frames once every column left is unavailable`() {
        val f = BondReaderFixture()
        val (config, logs) = tracking(f)
        val engine = gains(FakeBondEngine.gain(815, 600), FakeBondEngine.engineError("panic: boom"))
        val tracker = BondTracker(f.api, reader(f, engine), BattleState(), config)
        tracker.beginBattle()
        assertEquals(
            BondFrame.Normal(listOf(BondValue.Gain(815, 600)) + List(4) { BondValue.Unknown }),
            tracker.process(),
        )
        assertEquals(2, logs.bondLines().count { "Normal" in it })
        assertEquals(2, engine.reads.size)
    }

    @Test fun `with the engine unavailable a watched MAX still gets its second frame and stops the run`() {
        val f = BondReaderFixture(max = setOf(1))
        val (config, logs) = tracking(f, stopOnMax = true)
        val state = BattleState()
        val tracker = BondTracker(f.api, reader(f, NoBondEngine), state, config)
        tracker.beginBattle()
        assertFailsWith<AutoBattle.BattleExitException> { tracker.process() }
        assertEquals(1, state.runs)
        assertEquals(2, logs.bondLines().count { "Normal" in it })
    }

    @Test fun `the popup level is the engine's, and a refusal leaves it unknown with the reason`() {
        val f = BondReaderFixture(popup = true)
        val engine = FakeBondEngine(mapOf(BondCrop.Level to listOf(FakeBondEngine.level(11))))
        val reader = reader(f, engine)
        assertEquals(BondFrame.LevelUp(11, null, true), reader.read())
        assertEquals(listOf(BondCrop.Level), engine.reads)
        assertNull(reader.lastLevelUnknownReason)
        val refused = reader(
            f,
            FakeBondEngine(
                mapOf(BondCrop.Level to listOf(FakeBondEngine.refused(EngineBondUnknownReason.LowConfidence, "7"))),
            ),
        )
        assertEquals(BondFrame.LevelUp(null, null, null), refused.read())
        assertEquals("LowConfidence text='7'", refused.lastLevelUnknownReason)
        val none = reader(f, NoBondEngine)
        assertEquals(BondFrame.LevelUp(null, null, null), none.read())
        assertEquals("Unavailable: ${NoBondEngine.unavailableReason}", none.lastLevelUnknownReason)
    }

    @Test fun `an engine level must agree with the digit-width rule on the same crop`() {
        for ((width, level) in listOf(50 to 9, 21 to 12)) {
            val f = BondReaderFixture(popup = true, levelPixels = levelCropPixels(width))
            val engine = FakeBondEngine(mapOf(BondCrop.Level to listOf(FakeBondEngine.level(level))))
            val reader = reader(f, engine)
            assertEquals(BondFrame.LevelUp(null, null, width == 50), reader.read(), "$width px, $level")
            assertTrue(reader.lastLevelUnknownReason!!.startsWith(BondReader.LEVEL_WIDTH_REASON), "$width px, $level")
        }
        for ((width, level) in listOf(50 to 12, 21 to 9)) {
            val f = BondReaderFixture(popup = true, levelPixels = levelCropPixels(width))
            val engine = FakeBondEngine(mapOf(BondCrop.Level to listOf(FakeBondEngine.level(level))))
            assertEquals(BondFrame.LevelUp(level, null, level >= 10), reader(f, engine).read(), "$width px, $level")
        }
    }

    @Test fun `an engine level of ten or more reaches the bond MAX stop`() {
        val f = BondReaderFixture(popup = true)
        val (config) = tracking(f, stopOnMax = true)
        val engine = FakeBondEngine(mapOf(BondCrop.Level to List(2) { FakeBondEngine.level(11) }))
        val state = BattleState()
        val tracker = BondTracker(f.api, reader(f, engine), state, config)
        tracker.beginBattle()
        assertFailsWith<AutoBattle.BattleExitException> { tracker.process() }
        assertEquals(1, state.runs)
    }

    @Test
    fun `without a level the MAX stop follows the digit-width rule of two frames, and logs why the level is unknown`() {
        for ((width, stops) in listOf(50 to true, 21 to false, null to false)) {
            val f =
                BondReaderFixture(popup = true, levelPixels = width?.let { levelCropPixels(it) } ?: ByteArray(90 * 55))
            val (config, logs) = tracking(f, stopOnMax = true)
            val state = BattleState()
            val tracker = BondTracker(f.api, reader(f, NoBondEngine), state, config)
            tracker.beginBattle()
            if (stops) {
                assertFailsWith<AutoBattle.BattleExitException>("$width") { tracker.process() }
            } else {
                tracker.process()
            }
            assertEquals(if (stops) 1 else 0, state.runs, "$width")
            assertTrue(
                logs.bondLines().any {
                    "level=unknown" in it && "unknown: Unavailable: ${NoBondEngine.unavailableReason}" in it
                },
                "${logs.bondLines()}",
            )
        }
    }

    @Test fun `diagnostics record every crop with its answer or its unknown reason, and stop at the run's limit`() {
        val f = BondReaderFixture()
        val diagnostics = Recorder()
        val recorder = BondEngineRecorder(f.api, diagnostics)
        val engine = gains(FakeBondEngine.gain(815, 590), *Array(4) { FakeBondEngine.REFUSALS[1] })
        reader(f, engine, recorder).read()
        assertEquals(5, diagnostics.records.size)
        val (name, images, json) = diagnostics.records[0]
        assertEquals("${BondEngineRecorder.DIAGNOSTIC_READER}/1-c1", name)
        assertEquals(mapOf("" to f.crops[0]), images)
        for (key in listOf(
            "\"schema\":2",
            "\"reader\":\"bondEngine\"",
            "\"answeredBy\":\"engine\"",
            "\"rule\":\"floor\"",
            "\"unknownReason\":null",
        )) {
            assertTrue(key in json, "$key in $json")
        }
        assertTrue("tesseract" !in json, json)
        val unknown = diagnostics.records[1].third
        for (key in listOf(
            "\"answeredBy\":\"none\"",
            "\"reason\":\"LowConfidence\"",
            "\"rule\":null",
            "\"unknownReason\":\"LowConfidence text='+25(+6)'\"",
        )) {
            assertTrue(key in unknown, "$key in $unknown")
        }

        val limited = Recorder()
        val limitedRecorder = BondEngineRecorder(f.api, limited)
        val n = BondEngineRecorder.MAX_DIAGNOSTIC_CANDIDATES
        repeat(n + 3) {
            limitedRecorder.record(
                BondCrop.Gain, 0, f.gainText[0], f.crops[0], FakeBondEngine.gain(815, 590), null,
                "815(590)", null, 0L,
            )
        }
        assertEquals(n, limited.records.size)
    }

    @Test fun `diagnostics record the cross-check's verdict, not the engine's answer before it`() {
        val f = BondReaderFixture()
        val diagnostics = Recorder()
        val engine = gains(
            FakeBondEngine.gain(830, 2708, "830(+2,708)"),
            FakeBondEngine.gain(1830, 1976),
            FakeBondEngine.gain(1830, 1000),
            FakeBondEngine.gain(1830, 1100),
            FakeBondEngine.gain(1830, 1200),
        )
        reader(f, engine, BondEngineRecorder(f.api, diagnostics)).read()
        val (name, images, json) = diagnostics.records[0]
        assertEquals("${BondEngineRecorder.DIAGNOSTIC_READER}/1-c1", name)
        assertEquals(mapOf("" to f.crops[0]), images)
        for (key in listOf(
            "\"answeredBy\":\"none\"",
            "\"value\":null",
            "\"unknownReason\":\"${BondReader.BASE_CONFLICT_REASON}\"",
            "\"base\":830",
        )) {
            assertTrue(key in json, "$key in $json")
        }
        assertTrue("\"answeredBy\":\"engine\"" in diagnostics.records[1].third)
        for (crop in f.crops) verify(exactly = 1) { crop.close() }
    }

    @Test fun `with diagnostics on an unavailable engine is still not asked, and the record says why`() {
        val f = BondReaderFixture()
        val diagnostics = Recorder()
        val engine = FakeBondEngine(why = "this run has no engine")
        reader(f, engine, BondEngineRecorder(f.api, diagnostics)).read()
        assertTrue(engine.reads.isEmpty())
        val json = diagnostics.records.first().third
        for (key in listOf(
            "\"engineUnavailable\":\"this run has no engine\"",
            "\"engine\":null",
            "\"answeredBy\":\"none\"",
        )) {
            assertTrue(key in json, "$key in $json")
        }
    }

    @Test fun `diagnostics say when the among-digits rule accepted the engine's value`() {
        val f = BondReaderFixture()
        val diagnostics = Recorder()
        val recorder = BondEngineRecorder(f.api, diagnostics)
        val read = FakeBondEngine.level(7).copy(
            confidence =
            0.879f,
            digitConfidence = 0.879f,
            digitConfidenceAmongDigits = 0.996f,
            acceptedAmongDigits = true,
        )
        recorder.record(BondCrop.Level, null, f.gainText[0], f.crops[0], read, null, "7", null, 0L)
        val json = diagnostics.records.single().third
        for (key in listOf(
            "\"digitConfidence\":0.879",
            "\"digitConfidenceAmongDigits\":0.996",
            "\"rule\":\"amongDigits\"",
        )) {
            assertTrue(key in json, "$key in $json")
        }
    }

    @Test fun `the tracker's frame carries the engine's gains from one read into the ledger`() {
        val f = BondReaderFixture()
        val (config) = tracking(f)
        val engine = gains(*Array(20) { FakeBondEngine.gain(815, 600 + it % 5) })
        val tracker = BondTracker(f.api, reader(f, engine), BattleState(), config)
        tracker.beginBattle()
        assertEquals(BondFrame.Normal((0..4).map { BondValue.Gain(815, 600 + it) }), tracker.process())
        tracker.finishResult()
        assertEquals((0..4).map { 815L + 600 + it }, tracker.summary()!!.slots.map { it.total })
        assertEquals(5, engine.reads.size)
    }

    @Test fun `a fatal error in the engine is not swallowed and the crop is still closed`() {
        val f = BondReaderFixture()
        val throwing = object : BondEngine by FakeBondEngine() {
            override val unavailableReason: String? = null
            override fun readBond(crop: Pattern, kind: BondCrop) = throw OutOfMemoryError("test")
        }
        assertFailsWith<OutOfMemoryError> { reader(f, throwing).read() }
        verify(exactly = 1) { f.crops[0].close() }
    }

    @Test fun `the fake answers only what the reader can`() {
        assertFailsWith<IllegalArgumentException> { FakeBondEngine.level(1) }
        assertFailsWith<IllegalArgumentException> { FakeBondEngine.level(100) }
        fun read(kind: BondCrop, answer: EngineBond) =
            FakeBondEngine(mapOf(kind to listOf(answer))).readBond(mockk(), kind)
        assertFailsWith<IllegalStateException> { read(BondCrop.Gain, FakeBondEngine.gain(1, 2, "1(+2)x")) }
        assertFailsWith<IllegalStateException> {
            read(BondCrop.Level, FakeBondEngine.refused(EngineBondUnknownReason.Format, "1,2"))
        }
        assertFailsWith<IllegalStateException> { read(BondCrop.Level, FakeBondEngine.gain(1, 2)) }
        assertFailsWith<IllegalStateException> { read(BondCrop.Gain, FakeBondEngine.level(7)) }
        assertFailsWith<IllegalStateException> { read(BondCrop.Gain, FakeBondEngine.gain(-1, 2)) }
        for (reason in listOf(
            EngineBondUnknownReason.Format,
            EngineBondUnknownReason.Range,
            EngineBondUnknownReason.Truncated,
        )) {
            assertNull(FakeBondEngine.refused(reason, "+25(+6)").digitConfidence, "$reason")
            assertFailsWith<IllegalStateException> {
                read(BondCrop.Gain, FakeBondEngine.refused(reason, "+25(+6)", digitConfidence = 0.6f))
            }
        }
        assertFailsWith<IllegalStateException> {
            read(
                BondCrop.Gain,
                FakeBondEngine.refused(
                    EngineBondUnknownReason.LowConfidence,
                    "+25(+6)",
                    confidence = 0.8f,
                    digitConfidence = 0.6f,
                ),
            )
        }
        assertFailsWith<IllegalStateException> {
            read(
                BondCrop.Gain,
                FakeBondEngine.refused(
                    EngineBondUnknownReason.LowConfidence,
                    "+25(+6)",
                    confidence = 0.95f,
                    digitConfidence = null,
                ),
            )
        }
        for (reason in listOf(EngineBondUnknownReason.Format, EngineBondUnknownReason.Range)) {
            for (kind in BondCrop.entries) {
                assertFailsWith<IllegalStateException>("$reason $kind") {
                    read(
                        kind,
                        FakeBondEngine.refused(
                            reason,
                            if (kind == BondCrop.Gain) "+25(+6)" else "12",
                            confidence = 0.8f,
                        ),
                    )
                }
            }
        }
        assertFailsWith<IllegalStateException> {
            read(BondCrop.Gain, FakeBondEngine.refused(EngineBondUnknownReason.Truncated, "+25(+6)", confidence = 0.8f))
        }
        read(BondCrop.Level, FakeBondEngine.refused(EngineBondUnknownReason.Truncated, "6", confidence = 0.8f))
        read(
            BondCrop.Level,
            FakeBondEngine.refused(
                EngineBondUnknownReason.LowConfidence,
                "7",
                confidence = 0.8f,
                digitConfidence = 0.6f,
            ),
        )
        read(
            BondCrop.Level,
            FakeBondEngine.refused(
                EngineBondUnknownReason.LowConfidence,
                "7",
                confidence = 0.8f,
                digitConfidence = null,
            ),
        )
        assertFailsWith<IllegalStateException> {
            read(
                BondCrop.Level,
                FakeBondEngine.refused(
                    EngineBondUnknownReason.LowConfidence,
                    "17",
                    confidence = 0.8f,
                    digitConfidence = 0.6f,
                ),
            )
        }
        assertFailsWith<IllegalStateException> { read(BondCrop.Gain, FakeBondEngine.gain(25, 6, "+26(+6)")) }
        assertFailsWith<IllegalStateException> { read(BondCrop.Gain, FakeBondEngine.gain(1830, 6, "1,83(+6)")) }
        assertFailsWith<IllegalStateException> { read(BondCrop.Gain, FakeBondEngine.gain(25, 6, "+25(+6")) }
        assertFailsWith<IllegalStateException> { read(BondCrop.Level, FakeBondEngine.level(7).copy(text = "8")) }
        assertFailsWith<IllegalStateException> {
            read(BondCrop.Level, FakeBondEngine.level(7).copy(field = EngineBondField.Level(1), text = "1"))
        }
        read(BondCrop.Gain, FakeBondEngine.gain(1830, 2708, "+1,830 (+2,708)"))
        read(BondCrop.Gain, FakeBondEngine.gain(25, 6, "25(6)"))
        assertEquals(0.0f, FakeBondEngine.REFUSALS[0].confidence)
        assertNull(FakeBondEngine.REFUSALS[4].confidence)
        assertFailsWith<IllegalStateException> {
            read(BondCrop.Gain, FakeBondEngine.refused(EngineBondUnknownReason.CropSize, "", confidence = 0.0f))
        }
        read(BondCrop.Gain, FakeBondEngine.REFUSALS[4])
        assertEquals(
            EngineBondUnknownReason.entries.filter {
                it != EngineBondUnknownReason.EngineError && it != EngineBondUnknownReason.Unavailable
            }.toSet(),
            FakeBondEngine.REFUSALS.map { (it.field as EngineBondField.Unknown).reason }.toSet(),
        )
    }

    @Test fun `the tracker logs the engine as the rule of an engine column`() {
        val f = BondReaderFixture()
        val (config, logs) = tracking(f)
        val engine = gains(*Array(20) { FakeBondEngine.gain(815, 600 + it % 5) })
        BondTracker(f.api, reader(f, engine), BattleState(), config).also { it.beginBattle() }.process()
        val lines = logs.bondLines()
        for (column in 1..5) {
            assertTrue(lines.any { "final c$column=" in it && "rule=engine" in it }, "c$column in $lines")
        }
    }

    @Test fun `the reader says whether the popup level is the engine's after the digit-width check`() {
        fun byEngine(width: Int?, answer: EngineBond?): Boolean {
            val f =
                BondReaderFixture(popup = true, levelPixels = width?.let { levelCropPixels(it) } ?: ByteArray(90 * 55))
            val reader = reader(f, answer?.let { FakeBondEngine(mapOf(BondCrop.Level to listOf(it))) } ?: NoBondEngine)
            reader.read()
            return reader.lastLevelByEngine
        }
        assertTrue(byEngine(null, FakeBondEngine.level(11)))
        assertTrue(byEngine(50, FakeBondEngine.level(12)))
        assertEquals(false, byEngine(50, FakeBondEngine.level(9)))
        assertEquals(false, byEngine(null, FakeBondEngine.refused(EngineBondUnknownReason.LowConfidence, "7")))
        assertEquals(false, byEngine(null, null))
    }

    @Test fun `the popup's gray pixels are measured once per read`() {
        val answered = BondReaderFixture(popup = true)
        reader(answered, FakeBondEngine(mapOf(BondCrop.Level to listOf(FakeBondEngine.level(11))))).read()
        verify(exactly = 1) { answered.levelCrop.grayPixels() }
        val unread = BondReaderFixture(popup = true, levelPixels = levelCropPixels(50))
        assertEquals(BondFrame.LevelUp(null, null, true), reader(unread, NoBondEngine).read())
        verify(exactly = 1) { unread.levelCrop.grayPixels() }
    }

    @Test fun `a later frame does not keep the earlier popup level as the engine's`() {
        val f = BondReaderFixture(popup = true)
        val engine = FakeBondEngine(
            mapOf(
                BondCrop.Level to listOf(FakeBondEngine.level(11)),
                BondCrop.Gain to List(5) { FakeBondEngine.gain(815, 590) },
            ),
        )
        val reader = reader(f, engine)
        assertEquals(BondFrame.LevelUp(11, null, true), reader.read())
        assertTrue(reader.lastLevelByEngine)
        val popupArrow = Region(3, 3, 3, 3)
        val resultTitle = Region(1, 1, 1, 1)
        every { with(f.api) { popupArrow.findAll(any(), any()) } } returns emptyList()
        every { with(f.api) { resultTitle.findAll(any(), any()) } } returns listOf(
            io.github.lib_automata.Match(resultTitle, 0.99),
        )
        assertEquals(BondFrame.Normal(List(5) { BondValue.Gain(815, 590) }), reader.read())
        assertEquals(false, reader.lastLevelByEngine)
        assertNull(reader.lastLevelUnknownReason)
    }

    @Test fun `the popup is taken from the arrow alone and a result frame is not taken for it`() {
        val popup = BondReaderFixture(popup = true)
        val popupReader = reader(popup, NoBondEngine)
        assertTrue(popupReader.isPopup())
        assertTrue(popupReader.isScreen())
        assertTrue(popupReader.read() is BondFrame.LevelUp)
        val result = BondReaderFixture(popup = false)
        val resultReader = reader(result, NoBondEngine)
        assertEquals(false, resultReader.isPopup())
        assertTrue(resultReader.isScreen())
        assertTrue(resultReader.read() is BondFrame.Normal)
    }
}
