package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.SupportNpLayout
import io.github.fate_grand_automata.scripts.modules.EngineUnavailableException
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpLevel
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpUnknownReason
import io.github.fate_grand_automata.scripts.supportSelection.NoSupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.NpLevelRead
import io.github.fate_grand_automata.scripts.supportSelection.SupportBounds
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelReader
import io.github.lib_automata.Match
import io.github.lib_automata.OcrService
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * [SupportNpLevelReader.read] with the engine alone (issue #811 step 3a): an engine level is the answer, a refusal
 * sends the read to the recovery suffix and then leaves the row without a level, and an engine that cannot read ends
 * the run. Tesseract is never asked: the OCR mock is strict, so any call fails the test.
 */
class SupportNpLevelEngineOnlyTest {
    private class Recorder : IReaderDiagnostics {
        override val enabled = true
        override val runId = "run"
        val records = mutableListOf<Triple<String, Map<String, Pattern>, String>>()

        override fun record(reader: String, stem: String, images: Map<String, Pattern>, json: String) {
            records += Triple("$reader/$stem", images, json)
        }
    }

    /** The KR fast-path setup of SupportNpLevelReaderTest: one white "Lv." at full size, suffix 52x28. */
    private class Fixture(
        val engine: SupportNpLevelEngine = NoSupportNpLevelEngine,
        diagnostics: IReaderDiagnostics? = null,
    ) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val ocr = mockk<OcrService>()
        val white = mockk<Pattern>(relaxed = true)
        val gold = mockk<Pattern>(relaxed = true)
        val captured = mockk<Pattern>(relaxed = true)
        val bounds = SupportBounds(Region(76, 408, 2356, 428))
        val search = SupportNpLayout.nameRegion(bounds.region)
        val prefix = Match(Region(1300, 680, 62, 48), 0.95)
        val reader = if (diagnostics == null) SupportNpLevelReader(api, ocr, engine = engine)
            else SupportNpLevelReader(api, ocr, engine = engine, diagnostics = diagnostics)
        init {
            every { api.prefs.gameServer } returns GameServer.Kr
            every { api.images[Images.SupportNpLevelPrefix, GameServer.Kr] } returns white
            every { api.images[Images.SupportNpLevelPrefixGold, GameServer.Kr] } returns gold
            every { white.width } returns 31
            every { white.height } returns 24
            every { gold.width } returns 31
            every { gold.height } returns 24
            every { white.tag } returns "Kr/support_np_lv"
            every { with(api) { search.findAll(any(), any()) } } returns emptyList()
            every { with(api) { search.findAll(white, any()) } } returns listOf(prefix)
            every { with(api) { any<Region>().getPattern(any()) } } returns captured
            every { captured.width } returns 52
            every { captured.height } returns 28
        }

        fun noOcr() = verify(exactly = 0) { ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `an engine level is the answer`() {
        val engine = FakeNpEngine(listOf(NpAnswers.level(3)))
        val f = Fixture(engine)
        assertThat(f.reader.readLevel(f.bounds)).isEqualTo(NpLevelRead(3, null))
        assertThat(engine.reads).containsExactly(f.captured)
        f.noOcr()
        verify(exactly = 1) { f.captured.close() }
    }

    @Test
    fun `a refusal on both suffixes leaves the row without a level and with both reasons`() {
        for (fast in NpAnswers.REFUSALS) for (recovery in NpAnswers.REFUSALS) {
            val engine = FakeNpEngine(listOf(fast, recovery))
            val f = Fixture(engine)
            val reason = "fast=${(fast.field as io.github.fate_grand_automata.scripts.supportSelection.EngineNpField.Unknown).reason} " +
                "recovery=${(recovery.field as io.github.fate_grand_automata.scripts.supportSelection.EngineNpField.Unknown).reason}"
            assertThat(f.reader.readLevel(f.bounds)).isEqualTo(NpLevelRead(null, reason))
            assertThat(engine.reads.size).isEqualTo(2)
            f.noOcr()
        }
    }

    @Test
    fun `an engine level on the recovery suffix is the answer`() {
        val engine = FakeNpEngine(listOf(NpAnswers.refused(EngineNpUnknownReason.LowConfidence), NpAnswers.level(4)))
        val f = Fixture(engine)
        assertThat(f.reader.read(f.bounds)).isEqualTo(4)
        f.noOcr()
    }

    @Test
    fun `an unavailable engine ends the run at the first suffix without a read`() {
        for (engine in listOf<SupportNpLevelEngine>(NoSupportNpLevelEngine, FakeNpEngine(why = "the engine was closed at the end of the run"))) {
            val f = Fixture(engine)
            val stop = assertFailsWith<EngineUnavailableException> { f.reader.read(f.bounds) }
            assertEquals(engine.unavailableReason, stop.reason)
            if (engine is FakeNpEngine) assertThat(engine.reads).isEmpty()
            f.noOcr()
        }
    }

    @Test
    fun `an engine error in a read ends the run on that row, on either suffix`() {
        for (answers in listOf(
            listOf(NpAnswers.engineError("panic: boom")),
            listOf(NpAnswers.refused(EngineNpUnknownReason.Format), NpAnswers.engineError("panic: boom")),
        )) {
            val engine = FakeNpEngine(answers)
            val f = Fixture(engine)
            assertEquals("panic: boom", assertFailsWith<EngineUnavailableException> { f.reader.read(f.bounds) }.reason)
            // The engine ended itself for the run, so the next row ends it at once with its reason.
            val next = assertFailsWith<EngineUnavailableException> { f.reader.read(f.bounds) }
            assertEquals("the engine failed in a read and is not used again in this run: panic: boom", next.reason)
            assertThat(engine.reads.size).isEqualTo(answers.size)
            f.noOcr()
        }
    }

    @Test
    fun `a closed engine that answers Unavailable to a read ends the run too`() {
        val engine = object : SupportNpLevelEngine by FakeNpEngine() {
            override val unavailableReason: String? = null
            override fun readNpLevel(suffix: Pattern) =
                EngineNpLevel.unknown(EngineNpUnknownReason.Unavailable, "the engine was closed at the end of the run")
        }
        val f = Fixture(engine)
        assertEquals("the engine was closed at the end of the run", assertFailsWith<EngineUnavailableException> { f.reader.read(f.bounds) }.reason)
    }

    @Test
    fun `a suffix that cannot be cut whole is not read`() {
        val engine = FakeNpEngine(listOf(NpAnswers.level(3)))
        val f = Fixture(engine)
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns
            listOf(Match(f.prefix.region.copy(x = f.search.right - 70), 0.95))
        assertThat(f.reader.readLevel(f.bounds).level).isEqualTo(null)
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns listOf(f.prefix)
        every { f.captured.width } returns 20
        assertThat(f.reader.readLevel(f.bounds)).isEqualTo(NpLevelRead(null, "fast=screenEdge stopped=suffixCutFast"))
        assertThat(engine.reads).isEmpty()
        f.noOcr()
    }

    @Test
    fun `diagnostics record one row per read with the engine answer and the suffix crop`() {
        val diagnostics = Recorder()
        val engine = FakeNpEngine(listOf(NpAnswers.level(3), NpAnswers.refused(EngineNpUnknownReason.Format), NpAnswers.refused(EngineNpUnknownReason.Blank)))
        val f = Fixture(engine, diagnostics)
        val copies = mutableListOf<Pattern>()
        every { f.captured.copy() } answers { mockk<Pattern>(relaxed = true).also { copies += it } }
        assertThat(f.reader.read(f.bounds, screen = 2, row = 1)).isEqualTo(3)
        assertThat(f.reader.read(f.bounds, screen = 2, row = 2)).isEqualTo(null)

        assertThat(diagnostics.records.map { it.first }).containsExactly(
            "${SupportNpLevelReader.DIAGNOSTIC_READER}/2-1",
            "${SupportNpLevelReader.DIAGNOSTIC_READER}/2-2",
        )
        val (_, images, engineJson) = diagnostics.records[0]
        assertThat(images.keys.toList()).containsExactly("-fast")
        for (key in listOf(
            "\"schema\":2", "\"reader\":\"supportNpLevelEngine\"", "\"screen\":2", "\"row\":1",
            "\"rowY1440\":408", "\"path\":\"fast\"", "\"score\":0.95", "\"template\":\"Kr/support_np_lv\"",
            "\"how\":\"fast\"", "\"digitWidth1440\":38", "\"cut\":\"ok\"", "\"cropSize\":[52,28]",
            "\"level\":3,\"reason\":null,\"text\":\"Lv.3\"", "\"digitConfidence\":0.999",
            "\"tesseract\":null", "\"stopsRun\":false", "\"answeredBy\":\"engine\"", "\"rule\":\"floor\"",
            "\"unknownReason\":null",
        )) assertTrue(key in engineJson, "$key in $engineJson")
        val (_, refusedImages, refusedJson) = diagnostics.records[1]
        assertThat(refusedImages.keys.toList()).containsExactly("-fast", "-recovery")
        for (key in listOf(
            "\"reason\":\"Format\"", "\"text\":\"Lo.1\"", "\"reason\":\"Blank\"", "\"tesseract\":null",
            "\"answeredBy\":\"none\"", "\"level\":null", "\"unknownReason\":\"fast=Format recovery=Blank\"",
        )) assertTrue(key in refusedJson, "$key in $refusedJson")
        // The reader owns the copies it saved and closes each once; the screenshot crop is closed as before.
        assertThat(copies.size).isEqualTo(3)
        copies.forEach { verify(exactly = 1) { it.close() } }
        verify(exactly = 3) { f.captured.close() }
        f.noOcr()
    }

    @Test
    fun `a read that ends the run is recorded first and its saved crops are closed`() {
        val diagnostics = Recorder()
        val f = Fixture(FakeNpEngine(listOf(NpAnswers.refused(EngineNpUnknownReason.LowConfidence), NpAnswers.engineError())), diagnostics)
        val copies = mutableListOf<Pattern>()
        every { f.captured.copy() } answers { mockk<Pattern>(relaxed = true).also { copies += it } }
        assertFailsWith<EngineUnavailableException> { f.reader.read(f.bounds, screen = 1, row = 0) }
        val json = diagnostics.records.single().third
        for (key in listOf("\"stopsRun\":true", "\"level\":null", "\"unknownReason\":null", "\"reason\":\"EngineError\"", "\"detail\":\"panic: boom\"")) {
            assertTrue(key in json, "$key in $json")
        }
        assertThat(copies.size).isEqualTo(2)
        copies.forEach { verify(exactly = 1) { it.close() } }
        verify(exactly = 2) { f.captured.close() }

        val unavailable = Recorder()
        val g = Fixture(FakeNpEngine(why = "this build has no NP level engine"), unavailable)
        every { g.captured.copy() } answers { mockk<Pattern>(relaxed = true) }
        assertFailsWith<EngineUnavailableException> { g.reader.read(g.bounds) }
        val gJson = unavailable.records.single().third
        assertTrue("\"engineUnavailable\":\"this build has no NP level engine\"" in gJson, gJson)
        assertTrue("\"stopsRun\":true" in gJson, gJson)
    }

    @Test
    fun `diagnostics say when the among-digits rule accepted the engine's level`() {
        val diagnostics = Recorder()
        // Text above the 0.78 text floor, the digit under its 0.90 floor with the rest of its probability on the blank.
        val recovered = NpAnswers.level(4).copy(
            confidence = 0.92f, digitConfidence = 0.7f, digitConfidenceAmongDigits = 0.998f, acceptedAmongDigits = true,
        )
        val f = Fixture(FakeNpEngine(listOf(recovered)), diagnostics)
        every { f.captured.copy() } answers { mockk<Pattern>(relaxed = true) }
        assertThat(f.reader.read(f.bounds, screen = 2, row = 1)).isEqualTo(4)
        val json = diagnostics.records.single().third
        for (key in listOf(
            "\"level\":4", "\"digitConfidence\":0.7", "\"digitConfidenceAmongDigits\":0.998",
            "\"answeredBy\":\"engine\"", "\"rule\":\"amongDigits\"",
        )) assertTrue(key in json, "$key in $json")
    }

    @Test
    fun `diagnostics stop at the run limit and cost nothing while off`() {
        val diagnostics = Recorder()
        val f = Fixture(FakeNpEngine(otherwise = NpAnswers.level(4)), diagnostics)
        repeat(SupportNpLevelReader.MAX_DIAGNOSTIC_CANDIDATES + 3) { f.reader.read(f.bounds) }
        assertThat(diagnostics.records.size).isEqualTo(SupportNpLevelReader.MAX_DIAGNOSTIC_CANDIDATES)

        val off = Fixture(FakeNpEngine(listOf(NpAnswers.level(4))))
        assertThat(off.reader.read(off.bounds)).isEqualTo(4)
        verify(exactly = 0) { off.captured.copy() }
        verify(exactly = 0) { off.white.tag }
    }
}
