package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.FakeSkillEngine.Companion.PANEL_REFUSALS
import io.github.fate_grand_automata.scripts.FakeSkillEngine.Companion.REFUSALS
import io.github.fate_grand_automata.scripts.FakeSkillEngine.Companion.RUN_ENDING_ERRORS
import io.github.fate_grand_automata.scripts.FakeSkillEngine.Companion.cropError
import io.github.fate_grand_automata.scripts.FakeSkillEngine.Companion.level
import io.github.fate_grand_automata.scripts.FakeSkillEngine.Companion.refused
import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.modules.EngineSkillField
import io.github.fate_grand_automata.scripts.modules.EngineSkillLevel
import io.github.fate_grand_automata.scripts.modules.EngineSkillUnknownReason
import io.github.fate_grand_automata.scripts.modules.EngineUnavailableException
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import io.github.fate_grand_automata.scripts.modules.SkillLevelDigits
import io.github.fate_grand_automata.scripts.modules.SkillLevelEngine
import io.github.fate_grand_automata.scripts.modules.SkillLevelEngineRecorder
import io.github.fate_grand_automata.scripts.modules.SkillLevelMode
import io.github.fate_grand_automata.scripts.modules.SkillLevelPanelReader
import io.github.fate_grand_automata.scripts.modules.SkillLevelReading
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

// #811
class SkillLevelEngineOnlyTest {
    private class Recorder : IReaderDiagnostics {
        override val enabled = true
        override val runId = "run"
        val records = mutableListOf<Triple<String, Map<String, Pattern>, String>>()
        override fun record(reader: String, stem: String, images: Map<String, Pattern>, json: String) {
            records += Triple("$reader/$stem", images, json)
        }
    }

    private fun digits(
        f: SkillReaderFixture,
        engine: SkillLevelEngine,
        recorder: SkillLevelEngineRecorder = SkillLevelEngineRecorder.off(f.api),
    ) = SkillLevelDigits(f.api, f.loc, engine, recorder)

    private fun panel(
        f: SkillReaderFixture,
        engine: SkillLevelEngine,
        recorder: SkillLevelEngineRecorder = SkillLevelEngineRecorder.off(f.api),
    ) = SkillLevelPanelReader(f.api, f.loc, engine = engine, recorder = recorder)

    private fun engine(current: List<Any>, next: List<Any>) = FakeSkillEngine(
        mapOf(
            SkillLevelCrop.SkillCurrent to current.map {
                if (it is Int) level(SkillLevelCrop.SkillCurrent, it) else it as EngineSkillLevel
            },
            SkillLevelCrop.SkillNext to next.map {
                if (it is Int) level(SkillLevelCrop.SkillNext, it) else it as EngineSkillLevel
            },
        ),
    )

    private fun reasonOf(read: EngineSkillLevel): String {
        val reason = (read.field as EngineSkillField.Unknown).reason.name
        return if (read.text.isEmpty()) reason else "$reason text='${read.text}'"
    }

    @Test fun `the fake answers only what the reader can`() {
        assertFailsWith<IllegalArgumentException> { level(SkillLevelCrop.SkillNext, 0) }
        assertFailsWith<IllegalArgumentException> { level(SkillLevelCrop.AppendCurrent, 10) }
        assertFailsWith<IllegalArgumentException> { level(SkillLevelCrop.SkillPanel, 0) }
        val range = refused(EngineSkillUnknownReason.Range, "11")
        assertFailsWith<IllegalStateException> {
            FakeSkillEngine(mapOf(SkillLevelCrop.SkillPanel to listOf(range))).readSkillLevel(
                mockk(),
                SkillLevelCrop.SkillPanel,
            )
        }
        val glyph = refused(EngineSkillUnknownReason.Format, "7叶")
        assertFailsWith<IllegalStateException> {
            FakeSkillEngine(mapOf(SkillLevelCrop.SkillCurrent to listOf(glyph))).readSkillLevel(
                mockk(),
                SkillLevelCrop.SkillCurrent,
            )
        }
        val weakText = refused(EngineSkillUnknownReason.Format, "Lv.0/10", confidence = 0.7f)
        assertFailsWith<IllegalStateException> {
            FakeSkillEngine(mapOf(SkillLevelCrop.SkillPanel to listOf(weakText))).readSkillLevel(
                mockk(),
                SkillLevelCrop.SkillPanel,
            )
        }
        val strongText =
            refused(EngineSkillUnknownReason.LowConfidence, "Lv.9/10", confidence = 0.9f, digitConfidence = null)
        assertFailsWith<IllegalStateException> {
            FakeSkillEngine(mapOf(SkillLevelCrop.SkillPanel to listOf(strongText))).readSkillLevel(
                mockk(),
                SkillLevelCrop.SkillPanel,
            )
        }
        assertEquals(0.0f, REFUSALS[0].confidence)
        assertEquals(null, REFUSALS[2].digitConfidence)
    }

    @Test fun `the engine's levels are the dialog's`() {
        val f = SkillReaderFixture()
        val engine = engine(listOf(9), listOf(10))
        assertEquals(SkillLevelReading(9, 10), digits(f, engine).read(SkillLevelMode.Skill))
        assertEquals(listOf(SkillLevelCrop.SkillCurrent, SkillLevelCrop.SkillNext), engine.reads)
    }

    @Test fun `every refusal leaves that side unread with the engine's reason`() {
        for (refusal in REFUSALS) {
            val f = SkillReaderFixture()
            val reading = digits(f, engine(listOf(refusal), listOf(refusal))).read(SkillLevelMode.Skill)
            assertEquals(
                SkillLevelReading(null, null, currentUnread = reasonOf(refusal), nextUnread = reasonOf(refusal)),
                reading,
                "$refusal",
            )
        }
    }

    @Test fun `a refusal of one side leaves the other side's level`() {
        val f = SkillReaderFixture()
        val blank = refused(EngineSkillUnknownReason.Blank, "")
        val reading = digits(f, engine(listOf(blank), listOf(5))).read(SkillLevelMode.Skill)
        assertEquals(SkillLevelReading(null, 5, currentUnread = "Blank"), reading)
        val inferred = reading.inferMissing()
        assertEquals(4, inferred.dialogLevel)
        assertEquals("Blank", inferred.currentUnread)
    }

    @Test fun `an unavailable engine is not asked, no crop is cut for it, and the run ends instead of reading`() {
        val f = SkillReaderFixture()
        val engine = FakeSkillEngine(why = "this run has no engine")
        assertFailsWith<EngineUnavailableException> { digits(f, engine).read(SkillLevelMode.Skill) }
        assertTrue(engine.reads.isEmpty())
        verify(exactly = 0) { with(f.api) { any<Region>().getPattern(SkillLevelDigits.ENGINE_TAG) } }
    }

    @Test fun `with diagnostics on an unavailable engine is not asked, the record says why, and the run still ends`() {
        val f = SkillReaderFixture()
        val diagnostics = Recorder()
        val engine = FakeSkillEngine(why = "this run has no engine")
        val d = digits(f, engine, SkillLevelEngineRecorder(f.api, diagnostics))
        assertFailsWith<EngineUnavailableException> { d.read(SkillLevelMode.Skill) }
        assertTrue(engine.reads.isEmpty())
        assertEquals(1, diagnostics.records.size)
        val json = diagnostics.records[0].third
        for (key in listOf(
            "\"engineUnavailable\":\"this run has no engine\"",
            "\"answeredBy\":\"none\"",
            "\"unknownReason\":\"Unavailable: this run has no engine\"",
        )) {
            assertTrue(key in json, "$key in $json")
        }
    }

    @Test fun `an engine error ends the run at that read and at every later read`() {
        for (error in RUN_ENDING_ERRORS) {
            val f = SkillReaderFixture()
            val engine = engine(listOf(error), emptyList())
            val d = digits(f, engine)
            assertFailsWith<EngineUnavailableException>("${error.detail}") { d.read(SkillLevelMode.Skill) }
            assertFailsWith<EngineUnavailableException>("${error.detail}") { d.read(SkillLevelMode.Skill) }
            assertEquals(listOf(SkillLevelCrop.SkillCurrent), engine.reads, "${error.detail}")
            assertFailsWith<EngineUnavailableException> { panel(f, engine).read(SkillLevelMode.Skill, 0) }
            assertEquals(listOf(SkillLevelCrop.SkillCurrent), engine.reads, "${error.detail}")
        }
    }

    @Test fun `a crop without gray pixels ends the run even though the engine stays loaded`() {
        val f = SkillReaderFixture()
        val engine = FakeSkillEngine(
            mapOf(
                SkillLevelCrop.SkillCurrent to listOf(cropError()),
                SkillLevelCrop.SkillPanel to listOf(cropError()),
            ),
        )
        assertFailsWith<EngineUnavailableException> { digits(f, engine).read(SkillLevelMode.Skill) }
        assertEquals(null, engine.unavailableReason)
        assertFailsWith<EngineUnavailableException> { panel(f, engine).read(SkillLevelMode.Skill, 0) }
    }

    @Test fun `an engine zero keeps the visible-zero guard`() {
        val f = SkillReaderFixture()
        val reading = digits(f, engine(listOf(0), listOf(1))).read(SkillLevelMode.Skill)
        assertEquals(SkillLevelReading(0, 1), reading)
        assertEquals(0, reading.inferMissing().current)
    }

    @Test fun `a refused current with a next of 1 infers the zero the unlock guard needs`() {
        val f = SkillReaderFixture()
        val reading = digits(f, engine(listOf(REFUSALS[1]), listOf(1))).read(SkillLevelMode.Skill).inferMissing()
        assertEquals(0, reading.current)
        assertTrue(reading.currentInferred)
        assertNull(reading.dialogLevel)
    }

    @Test fun `append mode asks the append crops`() {
        val f = SkillReaderFixture()
        val engine = FakeSkillEngine(
            mapOf(
                SkillLevelCrop.AppendCurrent to listOf(level(SkillLevelCrop.AppendCurrent, 2)),
                SkillLevelCrop.AppendNext to listOf(level(SkillLevelCrop.AppendNext, 3)),
            ),
        )
        assertEquals(SkillLevelReading(2, 3), digits(f, engine).read(SkillLevelMode.Append))
        assertEquals(listOf(SkillLevelCrop.AppendCurrent, SkillLevelCrop.AppendNext), engine.reads)
    }

    @Test fun `a panel level from the engine is the evidence`() {
        val f = SkillReaderFixture()
        val engine = FakeSkillEngine(mapOf(SkillLevelCrop.SkillPanel to listOf(level(SkillLevelCrop.SkillPanel, 8))))
        val evidence = panel(f, engine).read(SkillLevelMode.Skill, 1)
        assertEquals(8, evidence.level)
        assertEquals(SkillLevelPanelReader.ENGINE_REASON, evidence.reason)
    }

    @Test fun `a panel refusal abstains with the engine's reason and an unavailable engine ends the run`() {
        for (refusal in PANEL_REFUSALS) {
            val f = SkillReaderFixture()
            val evidence = panel(f, FakeSkillEngine(mapOf(SkillLevelCrop.SkillPanel to listOf(refusal)))).read(
                SkillLevelMode.Skill,
                1,
            )
            assertNull(evidence.level, "$refusal")
            assertNull(evidence.candidate, "$refusal")
            assertEquals(SkillLevelPanelReader.REFUSED_PREFIX + reasonOf(refusal), evidence.reason)
        }
        val f = SkillReaderFixture()
        assertFailsWith<EngineUnavailableException> {
            panel(f, FakeSkillEngine(why = "this run has no engine")).read(SkillLevelMode.Skill, 1)
        }
    }

    @Test fun `the append panel is never given to the engine`() {
        val f = SkillReaderFixture()
        val engine = FakeSkillEngine()
        panel(f, engine).read(SkillLevelMode.Append, 0)
        assertTrue(engine.reads.isEmpty())
    }

    @Test fun `diagnostics record each crop with the engine answer, its reason and the crop`() {
        val f = SkillReaderFixture()
        val diagnostics = Recorder()
        val recorder = SkillLevelEngineRecorder(f.api, diagnostics)
        val copies = mutableListOf<Pattern>()
        every { with(f.api) { any<Region>().getPattern(SkillLevelDigits.ENGINE_TAG) } } answers {
            mockk<Pattern>(relaxed = true).also { copies += it }
        }
        digits(f, engine(listOf(REFUSALS[2]), listOf(10)), recorder).read(SkillLevelMode.Skill)
        assertEquals(
            listOf("skill-level-engine/1-SkillCurrent", "skill-level-engine/2-SkillNext"),
            diagnostics.records.map { it.first },
        )
        val (_, images, refusedJson) = diagnostics.records[0]
        assertEquals(setOf(""), images.keys)
        for (key in listOf(
            "\"schema\":2",
            "\"reader\":\"skillLevelEngine\"",
            "\"crop\":\"SkillCurrent\"",
            "\"reason\":\"Format\"",
            "\"text\":\"05\"",
            "\"answeredBy\":\"none\"",
            "\"value\":null",
            "\"unknownReason\":\"Format text='05'\"",
            "\"rule\":null",
        )) {
            assertTrue(key in refusedJson, "$key in $refusedJson")
        }
        assertTrue("tesseract" !in refusedJson && "template" !in refusedJson, refusedJson)
        val engineJson = diagnostics.records[1].third
        for (key in listOf(
            "\"level\":10",
            "\"answeredBy\":\"engine\"",
            "\"value\":10",
            "\"unknownReason\":null",
            "\"rule\":\"floor\"",
        )) {
            assertTrue(key in engineJson, "$key in $engineJson")
        }
        assertEquals(2, copies.size)
        copies.forEach { verify(exactly = 1) { it.close() } }
    }

    @Test fun `diagnostics say when the among-digits rule accepted the engine's level`() {
        val f = SkillReaderFixture()
        val diagnostics = Recorder()
        val recorder = SkillLevelEngineRecorder(f.api, diagnostics)
        every { with(f.api) { any<Region>().getPattern(SkillLevelDigits.ENGINE_TAG) } } answers {
            mockk<Pattern>(relaxed = true)
        }
        // docs/qa/engine-digit-recovery.md
        val recovered = level(SkillLevelCrop.SkillCurrent, 9).copy(
            confidence =
            0.897f,
            digitConfidence = 0.897f,
            digitConfidenceAmongDigits = 0.999f,
            acceptedAmongDigits = true,
        )
        assertEquals(
            SkillLevelReading(9, 10),
            digits(f, engine(listOf(recovered), listOf(10)), recorder).read(SkillLevelMode.Skill),
        )
        val json = diagnostics.records[0].third
        for (key in listOf(
            "\"level\":9",
            "\"digitConfidence\":0.897",
            "\"digitConfidenceAmongDigits\":0.999",
            "\"answeredBy\":\"engine\"",
            "\"rule\":\"amongDigits\"",
        )) {
            assertTrue(key in json, "$key in $json")
        }
        assertTrue("\"rule\":\"floor\"" in diagnostics.records[1].third, diagnostics.records[1].third)
    }

    @Test fun `diagnostics stop at the run's limit, shared by the dialog and the panel`() {
        val f = SkillReaderFixture()
        val diagnostics = Recorder()
        val recorder = SkillLevelEngineRecorder(f.api, diagnostics)
        val n = SkillLevelEngineRecorder.MAX_DIAGNOSTIC_CANDIDATES
        val engine = FakeSkillEngine(
            mapOf(
                SkillLevelCrop.SkillCurrent to List(n) { level(SkillLevelCrop.SkillCurrent, 4) },
                SkillLevelCrop.SkillNext to List(n) { level(SkillLevelCrop.SkillNext, 5) },
                SkillLevelCrop.SkillPanel to List(3) { level(SkillLevelCrop.SkillPanel, 4) },
            ),
        )
        val d = digits(f, engine, recorder)
        repeat(n / 2) { d.read(SkillLevelMode.Skill) }
        val p = panel(f, engine, recorder)
        repeat(3) { p.read(SkillLevelMode.Skill, 0) }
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
