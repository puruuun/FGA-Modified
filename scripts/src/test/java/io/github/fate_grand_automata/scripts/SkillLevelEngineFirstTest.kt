package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.FakeSkillEngine.Companion.PANEL_REFUSALS
import io.github.fate_grand_automata.scripts.FakeSkillEngine.Companion.REFUSALS
import io.github.fate_grand_automata.scripts.FakeSkillEngine.Companion.RUN_ENDING_ERRORS
import io.github.fate_grand_automata.scripts.FakeSkillEngine.Companion.cropError
import io.github.fate_grand_automata.scripts.FakeSkillEngine.Companion.level
import io.github.fate_grand_automata.scripts.FakeSkillEngine.Companion.refused
import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.modules.EngineSkillUnknownReason
import io.github.fate_grand_automata.scripts.modules.NoSkillLevelEngine
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import io.github.fate_grand_automata.scripts.modules.SkillLevelDigits
import io.github.fate_grand_automata.scripts.modules.SkillLevelEngine
import io.github.fate_grand_automata.scripts.modules.SkillLevelEngineRecorder
import io.github.fate_grand_automata.scripts.modules.SkillLevelMode
import io.github.fate_grand_automata.scripts.modules.SkillLevelPanelReader
import io.github.fate_grand_automata.scripts.modules.SkillLevelReading
import io.github.lib_automata.OcrService
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The engine-first skill level reads: the engine per crop first, the crop's existing Tesseract path exactly as before
 * whenever it gives no level, never mixed within a crop.
 */
class SkillLevelEngineFirstTest {
    private class Recorder : IReaderDiagnostics {
        override val enabled = true
        override val runId = "run"
        val records = mutableListOf<Triple<String, Map<String, Pattern>, String>>()
        override fun record(reader: String, stem: String, images: Map<String, Pattern>, json: String) {
            records += Triple("$reader/$stem", images, json)
        }
    }

    /** The dialog reader with today's readings scripted per side, as the existing dialog tests script them. */
    private fun digits(
        f: SkillReaderFixture,
        engine: SkillLevelEngine,
        current: List<OcrText> = listOf(OcrText("4", 95), OcrText("4", 95)),
        next: List<OcrText> = listOf(OcrText("5", 95), OcrText("5", 95)),
        recorder: SkillLevelEngineRecorder = SkillLevelEngineRecorder.off(f.api),
    ): SkillLevelDigits = spyk(SkillLevelDigits(f.api, f.loc, mockk(), engine, recorder)).also {
        every { it.readings(f.current, SkillLevelMode.Skill) } returns current
        every { it.readings(f.next, SkillLevelMode.Skill) } returns next
        every { it.templateScores(any(), any()) } returns emptyList()
    }

    private fun engine(current: List<Any>, next: List<Any>) = FakeSkillEngine(mapOf(
        SkillLevelCrop.SkillCurrent to current.map { if (it is Int) level(SkillLevelCrop.SkillCurrent, it) else it as io.github.fate_grand_automata.scripts.modules.EngineSkillLevel },
        SkillLevelCrop.SkillNext to next.map { if (it is Int) level(SkillLevelCrop.SkillNext, it) else it as io.github.fate_grand_automata.scripts.modules.EngineSkillLevel },
    ))

    @Test fun `the fake answers only what the reader can`() {
        assertFailsWith<IllegalArgumentException> { level(SkillLevelCrop.SkillNext, 0) }
        assertFailsWith<IllegalArgumentException> { level(SkillLevelCrop.AppendCurrent, 10) }
        assertFailsWith<IllegalArgumentException> { level(SkillLevelCrop.SkillPanel, 0) }
        val range = refused(EngineSkillUnknownReason.Range, "11")
        assertFailsWith<IllegalStateException> {
            FakeSkillEngine(mapOf(SkillLevelCrop.SkillPanel to listOf(range))).readSkillLevel(mockk(), SkillLevelCrop.SkillPanel)
        }
        val glyph = refused(EngineSkillUnknownReason.Format, "7叶")
        assertFailsWith<IllegalStateException> {
            FakeSkillEngine(mapOf(SkillLevelCrop.SkillCurrent to listOf(glyph))).readSkillLevel(mockk(), SkillLevelCrop.SkillCurrent)
        }
        // A panel's text confidence is checked first: these pairs are impossible.
        val weakText = refused(EngineSkillUnknownReason.Format, "Lv.0/10", confidence = 0.7f)
        assertFailsWith<IllegalStateException> {
            FakeSkillEngine(mapOf(SkillLevelCrop.SkillPanel to listOf(weakText))).readSkillLevel(mockk(), SkillLevelCrop.SkillPanel)
        }
        val strongText = refused(EngineSkillUnknownReason.LowConfidence, "Lv.9/10", confidence = 0.9f, digitConfidence = null)
        assertFailsWith<IllegalStateException> {
            FakeSkillEngine(mapOf(SkillLevelCrop.SkillPanel to listOf(strongText))).readSkillLevel(mockk(), SkillLevelCrop.SkillPanel)
        }
        assertEquals(0.0f, REFUSALS[0].confidence)
        assertEquals(null, REFUSALS[2].digitConfidence)
    }

    @Test fun `the engine's levels are the dialog's and Tesseract is not asked`() {
        val f = SkillReaderFixture()
        val engine = engine(listOf(9), listOf(10))
        val d = digits(f, engine)
        assertEquals(SkillLevelReading(9, 10), d.read(SkillLevelMode.Skill))
        assertEquals(listOf(SkillLevelCrop.SkillCurrent, SkillLevelCrop.SkillNext), engine.reads)
        verify(exactly = 0) { d.readings(any(), any()) }
    }

    @Test fun `every refusal leaves that side to Tesseract exactly as without an engine`() {
        for (refusal in REFUSALS) {
            val f = SkillReaderFixture()
            val withEngine = digits(f, engine(listOf(refusal), listOf(refusal)))
            val none = digits(f, NoSkillLevelEngine)
            val expected = none.read(SkillLevelMode.Skill)
            assertEquals(SkillLevelReading(4, 5), expected)
            assertEquals(expected, withEngine.read(SkillLevelMode.Skill), "$refusal")
            verify(exactly = 1) { withEngine.readings(f.current, SkillLevelMode.Skill) }
            verify(exactly = 1) { withEngine.readings(f.next, SkillLevelMode.Skill) }
        }
    }

    @Test fun `an unavailable engine is not asked, no crop is cut for it, and the reads equal a build without it`() {
        val f = SkillReaderFixture()
        val engine = FakeSkillEngine(why = "this run has no engine")
        val withEngine = digits(f, engine, current = listOf(OcrText("", 0)))
        val none = digits(f, NoSkillLevelEngine, current = listOf(OcrText("", 0)))
        assertEquals(none.read(SkillLevelMode.Skill), withEngine.read(SkillLevelMode.Skill))
        assertTrue(engine.reads.isEmpty())
        verify(exactly = 0) { with(f.api) { any<Region>().getPattern(SkillLevelDigits.ENGINE_TAG) } }
        verify(exactly = 1) { withEngine.templateScores(f.current, any()) }
        verify(exactly = 1) { none.templateScores(f.current, any()) }
    }

    @Test fun `with diagnostics on an unavailable engine is still not asked, and the record says why`() {
        val f = SkillReaderFixture()
        val diagnostics = Recorder()
        val engine = FakeSkillEngine(why = "this run has no engine")
        val d = digits(f, engine, recorder = SkillLevelEngineRecorder(f.api, diagnostics))
        assertEquals(SkillLevelReading(4, 5), d.read(SkillLevelMode.Skill))
        assertTrue(engine.reads.isEmpty())
        assertEquals(2, diagnostics.records.size)
        assertTrue("\"engineUnavailable\":\"this run has no engine\"" in diagnostics.records[0].third, diagnostics.records[0].third)
    }

    @Test fun `an engine error ends the engine for every later read of the run`() {
        for (error in RUN_ENDING_ERRORS) {
            val f = SkillReaderFixture()
            val engine = engine(listOf(error), emptyList())
            val d = digits(f, engine)
            assertEquals(SkillLevelReading(4, 5), d.read(SkillLevelMode.Skill), "${error.detail}")
            assertEquals(SkillLevelReading(4, 5), d.read(SkillLevelMode.Skill), "${error.detail}")
            assertEquals(listOf(SkillLevelCrop.SkillCurrent), engine.reads, "${error.detail}")
            val panel = SkillLevelPanelReader(f.api, f.loc, panelOcr("Lv.6/10"), engine = engine)
            assertEquals(6, panel.read(SkillLevelMode.Skill, 0).level)
            assertEquals(listOf(SkillLevelCrop.SkillCurrent), engine.reads, "${error.detail}")
        }
    }

    @Test fun `a crop without gray pixels leaves only that crop to Tesseract and the engine keeps reading`() {
        val f = SkillReaderFixture()
        val engine = FakeSkillEngine(mapOf(
            SkillLevelCrop.SkillCurrent to listOf(cropError(), level(SkillLevelCrop.SkillCurrent, 6)),
            SkillLevelCrop.SkillNext to listOf(level(SkillLevelCrop.SkillNext, 7), level(SkillLevelCrop.SkillNext, 7)),
            SkillLevelCrop.SkillPanel to listOf(cropError(), level(SkillLevelCrop.SkillPanel, 8)),
        ))
        val d = digits(f, engine)
        assertEquals(SkillLevelReading(4, 7), d.read(SkillLevelMode.Skill))
        assertEquals(SkillLevelReading(6, 7), d.read(SkillLevelMode.Skill))
        verify(exactly = 1) { d.readings(f.current, SkillLevelMode.Skill) }
        verify(exactly = 0) { d.readings(f.next, SkillLevelMode.Skill) }
        val panel = SkillLevelPanelReader(f.api, f.loc, panelOcr("Lv.6/10"), engine = engine)
        assertEquals(6, panel.read(SkillLevelMode.Skill, 0).level)
        assertEquals(8, panel.read(SkillLevelMode.Skill, 0).level)
        assertEquals(
            listOf(SkillLevelCrop.SkillCurrent, SkillLevelCrop.SkillNext, SkillLevelCrop.SkillCurrent, SkillLevelCrop.SkillNext,
                SkillLevelCrop.SkillPanel, SkillLevelCrop.SkillPanel),
            engine.reads,
        )
    }

    @Test fun `the engine and Tesseract are never mixed within a side`() {
        val f = SkillReaderFixture()
        // One weak engine "7" and one confident Tesseract "7" do not make the two agreeing reads the consensus needs.
        val weak = refused(EngineSkillUnknownReason.LowConfidence, "7")
        val d = digits(f, engine(listOf(weak), listOf(8)), current = listOf(OcrText("7", 95), OcrText("", 0)))
        assertEquals(SkillLevelReading(null, 8), d.read(SkillLevelMode.Skill))
    }

    @Test fun `an engine zero keeps the visible-zero guard`() {
        val f = SkillReaderFixture()
        val d = digits(f, engine(listOf(0), listOf(1)))
        val reading = d.read(SkillLevelMode.Skill)
        assertEquals(SkillLevelReading(0, 1), reading)
        assertEquals(0, reading.inferMissing().current)
        verify(exactly = 0) { d.readings(any(), any()) }
    }

    @Test fun `append mode asks the append crops`() {
        val f = SkillReaderFixture()
        val engine = FakeSkillEngine(mapOf(
            SkillLevelCrop.AppendCurrent to listOf(level(SkillLevelCrop.AppendCurrent, 2)),
            SkillLevelCrop.AppendNext to listOf(level(SkillLevelCrop.AppendNext, 3)),
        ))
        val d = SkillLevelDigits(f.api, f.loc, mockk(), engine)
        assertEquals(SkillLevelReading(2, 3), d.read(SkillLevelMode.Append))
        assertEquals(listOf(SkillLevelCrop.AppendCurrent, SkillLevelCrop.AppendNext), engine.reads)
    }

    private fun panelOcr(text: String) = mockk<OcrService>().also {
        every { it.detectTextLine(any(), any()) } returns OcrText(text, 90)
    }

    @Test fun `a panel level from the engine is the evidence and Tesseract is not asked`() {
        val f = SkillReaderFixture()
        val ocr = panelOcr("Lv.6/10")
        val engine = FakeSkillEngine(mapOf(SkillLevelCrop.SkillPanel to listOf(level(SkillLevelCrop.SkillPanel, 8))))
        val evidence = SkillLevelPanelReader(f.api, f.loc, ocr, engine = engine).read(SkillLevelMode.Skill, 1)
        assertEquals(8, evidence.level)
        assertEquals(SkillLevelPanelReader.ENGINE_REASON, evidence.reason)
        verify(exactly = 0) { ocr.detectTextLine(any(), any()) }
    }

    @Test fun `a panel refusal or an unavailable engine leaves the panel to Tesseract exactly as without an engine`() {
        for (engine in PANEL_REFUSALS.map { FakeSkillEngine(mapOf(SkillLevelCrop.SkillPanel to listOf(it))) } +
            FakeSkillEngine(why = "this run has no engine")) {
            val f = SkillReaderFixture()
            val ocr = panelOcr("Lv.6/10")
            val noneOcr = panelOcr("Lv.6/10")
            val withEngine = SkillLevelPanelReader(f.api, f.loc, ocr, engine = engine).read(SkillLevelMode.Skill, 1)
            val none = SkillLevelPanelReader(f.api, f.loc, noneOcr).read(SkillLevelMode.Skill, 1)
            assertEquals(none, withEngine)
            verify(exactly = SkillLevelPanelReader.skillProfiles.size) { ocr.detectTextLine(any(), any()) }
            verify(exactly = SkillLevelPanelReader.skillProfiles.size) { noneOcr.detectTextLine(any(), any()) }
        }
    }

    @Test fun `the append panel is never given to the engine`() {
        val f = SkillReaderFixture()
        val engine = FakeSkillEngine()
        SkillLevelPanelReader(f.api, f.loc, panelOcr("Lv.6/10"), engine = engine).read(SkillLevelMode.Append, 0)
        assertTrue(engine.reads.isEmpty())
    }

    @Test fun `diagnostics record each crop with the engine answer, who answered and the crop`() {
        val f = SkillReaderFixture()
        val diagnostics = Recorder()
        val recorder = SkillLevelEngineRecorder(f.api, diagnostics)
        val copies = mutableListOf<Pattern>()
        every { with(f.api) { any<Region>().getPattern(SkillLevelDigits.ENGINE_TAG) } } answers {
            mockk<Pattern>(relaxed = true).also { copies += it }
        }
        val d = digits(f, engine(listOf(REFUSALS[2]), listOf(10)), recorder = recorder)
        d.read(SkillLevelMode.Skill)
        assertEquals(
            listOf("skill-level-engine/1-SkillCurrent", "skill-level-engine/2-SkillNext"),
            diagnostics.records.map { it.first },
        )
        val (_, images, kotlin) = diagnostics.records[0]
        assertEquals(setOf(""), images.keys)
        for (key in listOf("\"reader\":\"skillLevelEngineFirst\"", "\"crop\":\"SkillCurrent\"", "\"reason\":\"Format\"",
            "\"text\":\"05\"", "\"tesseract\":[{\"text\":\"4\",\"confidence\":95}", "\"answeredBy\":\"kotlin\"", "\"value\":4",
            "\"rule\":null")) {
            assertTrue(key in kotlin, "$key in $kotlin")
        }
        val engineJson = diagnostics.records[1].third
        for (key in listOf("\"level\":10", "\"tesseract\":null", "\"answeredBy\":\"engine\"", "\"value\":10", "\"rule\":\"floor\"")) {
            assertTrue(key in engineJson, "$key in $engineJson")
        }
        assertEquals(2, copies.size)
        copies.forEach { verify(exactly = 1) { it.close() } }
    }

    @Test fun `diagnostics say when the among-digits rule accepted the engine's level`() {
        val f = SkillReaderFixture()
        val diagnostics = Recorder()
        val recorder = SkillLevelEngineRecorder(f.api, diagnostics)
        every { with(f.api) { any<Region>().getPattern(SkillLevelDigits.ENGINE_TAG) } } answers { mockk<Pattern>(relaxed = true) }
        // The measured recovery: a dialog `9` at 0.897 (a dialog crop has no text floor, so the text confidence is the digit's).
        val recovered = level(SkillLevelCrop.SkillCurrent, 9).copy(
            confidence = 0.897f, digitConfidence = 0.897f, digitConfidenceAmongDigits = 0.999f, acceptedAmongDigits = true,
        )
        assertEquals(SkillLevelReading(9, 10), digits(f, engine(listOf(recovered), listOf(10)), recorder = recorder).read(SkillLevelMode.Skill))
        val json = diagnostics.records[0].third
        for (key in listOf("\"level\":9", "\"digitConfidence\":0.897", "\"digitConfidenceAmongDigits\":0.999",
            "\"answeredBy\":\"engine\"", "\"rule\":\"amongDigits\"")) {
            assertTrue(key in json, "$key in $json")
        }
        assertTrue("\"rule\":\"floor\"" in diagnostics.records[1].third, diagnostics.records[1].third)
    }

    @Test fun `diagnostics stop at the run's limit, shared by the dialog and the panel`() {
        val f = SkillReaderFixture()
        val diagnostics = Recorder()
        val recorder = SkillLevelEngineRecorder(f.api, diagnostics)
        val n = SkillLevelEngineRecorder.MAX_DIAGNOSTIC_CANDIDATES
        val engine = FakeSkillEngine(mapOf(
            SkillLevelCrop.SkillCurrent to List(n) { level(SkillLevelCrop.SkillCurrent, 4) },
            SkillLevelCrop.SkillNext to List(n) { level(SkillLevelCrop.SkillNext, 5) },
            SkillLevelCrop.SkillPanel to List(3) { level(SkillLevelCrop.SkillPanel, 4) },
        ))
        val d = digits(f, engine, recorder = recorder)
        repeat(n / 2) { d.read(SkillLevelMode.Skill) }
        val panel = SkillLevelPanelReader(f.api, f.loc, panelOcr("Lv.6/10"), engine = engine, recorder = recorder)
        repeat(3) { panel.read(SkillLevelMode.Skill, 0) }
        assertEquals(n, diagnostics.records.size)
    }

    @Test fun `the crop copy is closed when the engine throws a fatal error`() {
        val f = SkillReaderFixture()
        val copy = mockk<Pattern>(relaxed = true)
        every { with(f.api) { any<Region>().getPattern(SkillLevelDigits.ENGINE_TAG) } } returns copy
        val throwing = object : SkillLevelEngine by FakeSkillEngine() {
            override val unavailableReason: String? = null
            override fun readSkillLevel(crop: Pattern, kind: SkillLevelCrop) = throw OutOfMemoryError("test")
        }
        assertFailsWith<OutOfMemoryError> { digits(f, throwing).read(SkillLevelMode.Skill) }
        verify(exactly = 1) { copy.close() }
    }
}
