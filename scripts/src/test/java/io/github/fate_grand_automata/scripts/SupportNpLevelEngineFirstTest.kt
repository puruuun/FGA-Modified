package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.SupportNpLayout
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpField
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpLevel
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpUnknownReason
import io.github.fate_grand_automata.scripts.supportSelection.NoSupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportBounds
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelReader
import io.github.lib_automata.Match
import io.github.lib_automata.OcrService
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/**
 * The engine-first read of [SupportNpLevelReader]: the engine on each cut suffix first, Tesseract
 * exactly as before whenever the engine gives no level, never a mix. The fake engine answers only
 * what the Rust engine can answer: a level with its `Lv.N` text, a reader refusal with a reason, an
 * engine error, and after an engine error it is unavailable for the rest of the run.
 */
class SupportNpLevelEngineFirstTest {
    private class FakeEngine(
        answers: List<EngineNpLevel> = emptyList(),
        private var why: String? = null,
    ) : SupportNpLevelEngine {
        private val queue = ArrayDeque(answers)
        val reads = mutableListOf<Pattern>()

        override val unavailableReason: String? get() = why
        override val loadTime: Duration? = null

        override fun readNpLevel(suffix: Pattern): EngineNpLevel {
            check(why == null) { "read while unavailable" }
            reads += suffix
            val answer = queue.removeFirst()
            if (answer.field == EngineNpField.Unknown(EngineNpUnknownReason.EngineError)) {
                why = "the engine failed in a read and is not used again in this run: ${answer.detail}"
            }
            return answer
        }
    }

    private class Recorder : IReaderDiagnostics {
        override val enabled = true
        override val runId = "run"
        val records = mutableListOf<Triple<String, Map<String, Pattern>, String>>()

        override fun record(reader: String, stem: String, images: Map<String, Pattern>, json: String) {
            records += Triple("$reader/$stem", images, json)
        }
    }

    private companion object {
        fun level(level: Int) = EngineNpLevel(
            field = EngineNpField.Level(level),
            text = "Lv.$level",
            confidence = 0.97f,
            digitConfidence = 0.999f,
            duration = 900.microseconds,
            engineTime = 800.microseconds,
        )

        fun refused(reason: EngineNpUnknownReason, text: String) = EngineNpLevel(
            field = EngineNpField.Unknown(reason),
            text = text,
            confidence = if (text.isEmpty()) null else 0.9f,
            digitConfidence = if (text.isEmpty()) null else 0.6f,
            duration = 900.microseconds,
            engineTime = 800.microseconds,
        )

        fun engineError() = EngineNpLevel.unknown(EngineNpUnknownReason.EngineError, "panic: boom")

        /** What the Rust reader can refuse with, each with a text it can come with. */
        val REFUSALS = listOf(
            refused(EngineNpUnknownReason.Blank, ""),
            refused(EngineNpUnknownReason.LowConfidence, "Lv.5"),
            refused(EngineNpUnknownReason.Format, "Lo.1"),
            refused(EngineNpUnknownReason.Range, "Lv.6"),
            refused(EngineNpUnknownReason.CropSize, ""),
        )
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
            every { ocr.detectTextLine(captured, SupportNpLevelReader.OCR_OPTIONS) } returns OcrText("Lv.5\n", 90)
        }

        /** The fast Tesseract read fails (confidence 74), so the recovery path's four reads decide. */
        fun fastTesseractFails(recovery: Int?) {
            every { ocr.detectTextLine(captured, any()) } returnsMany listOf(OcrText("Lv.1", 74)) +
                List(4) { if (recovery == null) OcrText("Lv.1", 70) else OcrText("Lv.$recovery", 91) }
        }
    }

    @Test
    fun `an engine level is the answer and Tesseract is not asked`() {
        val engine = FakeEngine(listOf(level(3)))
        val f = Fixture(engine)
        assertThat(f.reader.read(f.bounds)).isEqualTo(3)
        assertThat(engine.reads).containsExactly(f.captured)
        verify(exactly = 0) { f.ocr.detectTextLine(any(), any()) }
        verify(exactly = 1) { f.captured.close() }
    }

    @Test
    fun `every engine refusal leaves the fast read to Tesseract exactly as without an engine`() {
        for (refusal in REFUSALS) {
            val engine = FakeEngine(listOf(refusal))
            val f = Fixture(engine)
            val none = Fixture()
            assertThat(f.reader.read(f.bounds)).isEqualTo(none.reader.read(none.bounds))
            assertThat(engine.reads.size).isEqualTo(1)
            verify(exactly = 1) { f.ocr.detectTextLine(f.captured, SupportNpLevelReader.OCR_OPTIONS) }
            verify(exactly = 1) { none.ocr.detectTextLine(none.captured, SupportNpLevelReader.OCR_OPTIONS) }
            verify(exactly = 1) { f.ocr.detectTextLine(any(), any()) }
        }
    }

    @Test
    fun `the recovery suffix is asked again and its refusal leaves the four reads to Tesseract`() {
        for (recovery in listOf(1, null)) {
            val engine = FakeEngine(listOf(REFUSALS[1], REFUSALS[2]))
            val f = Fixture(engine).also { it.fastTesseractFails(recovery) }
            val none = Fixture().also { it.fastTesseractFails(recovery) }
            assertThat(f.reader.read(f.bounds)).isEqualTo(none.reader.read(none.bounds))
            assertThat(engine.reads.size).isEqualTo(2)
            for (fixture in listOf(f, none)) {
                verify(exactly = 2) { fixture.ocr.detectTextLine(fixture.captured, SupportNpLevelReader.OCR_OPTIONS) }
                verify(exactly = 5) { fixture.ocr.detectTextLine(any(), any()) }
            }
        }
    }

    @Test
    fun `an engine level on the recovery suffix ends the read without the recovery Tesseract reads`() {
        val engine = FakeEngine(listOf(REFUSALS[1], level(4)))
        val f = Fixture(engine).also { it.fastTesseractFails(recovery = 1) }
        assertThat(f.reader.read(f.bounds)).isEqualTo(4)
        verify(exactly = 1) { f.ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `the engine and Tesseract are never mixed`() {
        // The engine's level stands even where Tesseract would read another one.
        val f = Fixture(FakeEngine(listOf(level(2))))
        assertThat(f.reader.read(f.bounds)).isEqualTo(2)
        // A refusal carries no level into Tesseract's consensus: one weak engine "Lv.1" and one
        // strong Tesseract "Lv.1" do not make the two agreeing reads the recovery needs.
        val weak = refused(EngineNpUnknownReason.LowConfidence, "Lv.1")
        val g = Fixture(FakeEngine(listOf(weak, weak)))
        every { g.ocr.detectTextLine(g.captured, any()) } returnsMany listOf(
            OcrText("Lv.1", 74), OcrText("Lv.1", 91), OcrText("Lv.1", 70), OcrText("Lv.1", 70), OcrText("Lv.1", 70),
        )
        assertThat(g.reader.read(g.bounds)).isNull()
    }

    @Test
    fun `an unavailable engine is not asked and the OCR calls equal a build without an engine`() {
        for (recovery in listOf(null, 1)) {
            val engine = FakeEngine(why = "this run has no engine")
            val f = Fixture(engine)
            val none = Fixture()
            if (recovery != null) {
                f.fastTesseractFails(recovery)
                none.fastTesseractFails(recovery)
            }
            assertThat(f.reader.read(f.bounds)).isEqualTo(none.reader.read(none.bounds))
            assertThat(engine.reads).isEmpty()
            val calls = if (recovery == null) 1 else 5
            verify(exactly = calls) { f.ocr.detectTextLine(any(), any()) }
            verify(exactly = calls) { none.ocr.detectTextLine(any(), any()) }
        }
    }

    @Test
    fun `an engine error mid-run sends this and every later row to Tesseract alone`() {
        val engine = FakeEngine(listOf(level(3), engineError()))
        val f = Fixture(engine)
        assertThat(f.reader.read(f.bounds)).isEqualTo(3)
        assertThat(f.reader.read(f.bounds)).isEqualTo(5)
        assertThat(f.reader.read(f.bounds)).isEqualTo(5)
        assertThat(engine.reads.size).isEqualTo(2)
        verify(exactly = 2) { f.ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `a suffix that cannot be cut whole is given to neither reader`() {
        val engine = FakeEngine(listOf(level(3)))
        val f = Fixture(engine)
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns
            listOf(Match(f.prefix.region.copy(x = f.search.right - 70), 0.95))
        assertThat(f.reader.read(f.bounds)).isNull()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns listOf(f.prefix)
        every { f.captured.width } returns 20
        assertThat(f.reader.read(f.bounds)).isNull()
        assertThat(engine.reads).isEmpty()
        verify(exactly = 0) { f.ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `diagnostics record one row per read with the engine answer and the suffix crop`() {
        val diagnostics = Recorder()
        val engine = FakeEngine(listOf(level(3), REFUSALS[2]))
        val f = Fixture(engine, diagnostics)
        val copies = mutableListOf<Pattern>()
        every { f.captured.copy() } answers { mockk<Pattern>(relaxed = true).also { copies += it } }
        assertThat(f.reader.read(f.bounds, screen = 2, row = 1)).isEqualTo(3)
        assertThat(f.reader.read(f.bounds, screen = 2, row = 2)).isEqualTo(5)

        assertThat(diagnostics.records.map { it.first }).containsExactly(
            "${SupportNpLevelReader.DIAGNOSTIC_READER}/2-1",
            "${SupportNpLevelReader.DIAGNOSTIC_READER}/2-2",
        )
        val (_, images, engineJson) = diagnostics.records[0]
        assertThat(images.keys.toList()).containsExactly("-fast")
        for (key in listOf(
            "\"schema\":1", "\"reader\":\"supportNpLevelEngineFirst\"", "\"screen\":2", "\"row\":1",
            "\"rowY1440\":408", "\"path\":\"fast\"", "\"score\":0.95", "\"template\":\"Kr/support_np_lv\"",
            "\"how\":\"fast\"", "\"digitWidth1440\":38", "\"cut\":\"ok\"", "\"cropSize\":[52,28]",
            "\"level\":3,\"reason\":null,\"text\":\"Lv.3\"", "\"digitConfidence\":0.999",
            "\"tesseract\":null", "\"answeredBy\":\"engine\"", "\"rule\":\"floor\"",
        )) assertTrue(key in engineJson, "$key in $engineJson")
        val kotlinJson = diagnostics.records[1].third
        for (key in listOf(
            "\"reason\":\"Format\"", "\"text\":\"Lo.1\"", "\"tesseract\":[{\"text\":\"Lv.5\\n\",\"confidence\":90}]",
            "\"answeredBy\":\"kotlin\"", "\"level\":5", "\"rule\":null",
        )) assertTrue(key in kotlinJson, "$key in $kotlinJson")
        // The reader owns the copies it saved and closes each once; the screenshot crop is closed as before.
        assertThat(copies.size).isEqualTo(2)
        copies.forEach { verify(exactly = 1) { it.close() } }
        verify(exactly = 2) { f.captured.close() }
    }

    @Test
    fun `diagnostics say when the among-digits rule accepted the engine's level`() {
        val diagnostics = Recorder()
        // Text above the 0.78 text floor, the digit under its 0.90 floor with the rest of its probability on the blank.
        val recovered = level(4).copy(
            confidence = 0.92f, digitConfidence = 0.7f, digitConfidenceAmongDigits = 0.998f, acceptedAmongDigits = true,
        )
        val f = Fixture(FakeEngine(listOf(recovered)), diagnostics)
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
        val f = Fixture(FakeEngine(List(SupportNpLevelReader.MAX_DIAGNOSTIC_CANDIDATES + 3) { level(4) }), diagnostics)
        repeat(SupportNpLevelReader.MAX_DIAGNOSTIC_CANDIDATES + 3) { f.reader.read(f.bounds) }
        assertThat(diagnostics.records.size).isEqualTo(SupportNpLevelReader.MAX_DIAGNOSTIC_CANDIDATES)

        val off = Fixture(FakeEngine(listOf(level(4))))
        assertThat(off.reader.read(off.bounds)).isEqualTo(4)
        verify(exactly = 0) { off.captured.copy() }
        verify(exactly = 0) { off.white.tag }
    }

    @Test
    fun `diagnostics name who answered after a failed fast read`() {
        // The engine on the recovery suffix after the fast Tesseract read failed: the engine.
        val engineAnswers = Recorder()
        Fixture(FakeEngine(listOf(REFUSALS[1], level(4))), engineAnswers).also { f ->
            f.fastTesseractFails(recovery = 1)
            assertThat(f.reader.read(f.bounds)).isEqualTo(4)
        }
        // Both refused: Tesseract's recovery reads answer.
        val kotlinAnswers = Recorder()
        Fixture(FakeEngine(listOf(REFUSALS[1], REFUSALS[2])), kotlinAnswers).also { f ->
            f.fastTesseractFails(recovery = 1)
            assertThat(f.reader.read(f.bounds)).isEqualTo(1)
        }
        // Nobody reads a level.
        val noAnswer = Recorder()
        Fixture(FakeEngine(listOf(REFUSALS[1], REFUSALS[2])), noAnswer).also { f ->
            f.fastTesseractFails(recovery = null)
            assertThat(f.reader.read(f.bounds)).isNull()
        }
        for ((recorder, answeredBy) in listOf(engineAnswers to "engine", kotlinAnswers to "kotlin", noAnswer to "none")) {
            val json = recorder.records.single().third
            assertTrue("\"answeredBy\":\"$answeredBy\"" in json, json)
            assertTrue("\"path\":\"recovery\"" in json, json)
        }
    }

    @Test
    fun `the saved crops are closed when Tesseract throws with diagnostics on`() {
        val f = Fixture(FakeEngine(listOf(REFUSALS[1])), Recorder())
        val copies = mutableListOf<Pattern>()
        every { f.captured.copy() } answers { mockk<Pattern>(relaxed = true).also { copies += it } }
        every { f.ocr.detectTextLine(f.captured, any()) } throws IllegalStateException("OCR failed")
        kotlin.test.assertFailsWith<IllegalStateException> { f.reader.read(f.bounds) }
        assertThat(copies.size).isEqualTo(1)
        copies.forEach { verify(exactly = 1) { it.close() } }
        verify(exactly = 1) { f.captured.close() }
    }
}
