package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.SupportNpLayout
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpField
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpLevel
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpUnknownReason
import io.github.fate_grand_automata.scripts.supportSelection.NpAgreement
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
import java.io.OutputStream
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/**
 * [SupportNpLevelReader.scan], the reader seam of the owner's NP level scan: the same finder, suffix
 * cut and engine read as [SupportNpLevelReader.read], with Tesseract also reading each suffix the
 * engine was given. The level is the engine's alone (issue #811 step 3a); unlike the selection's
 * read the scan goes on when the engine cannot read. The fake engine answers only what the Rust
 * engine can answer.
 */
class SupportNpLevelScanReadTest {
    private class FakeEngine(answers: List<EngineNpLevel> = emptyList(), private var why: String? = null) : SupportNpLevelEngine {
        private val queue = ArrayDeque(answers)
        override val unavailableReason: String? get() = why
        override val loadTime: Duration? = null

        override fun readNpLevel(suffix: Pattern): EngineNpLevel {
            check(why == null) { "read while unavailable" }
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
        val jsons = mutableListOf<String>()
        override fun record(reader: String, stem: String, images: Map<String, Pattern>, json: String) {
            jsons += json
        }
    }

    private companion object {
        fun level(level: Int) = EngineNpLevel(
            field = EngineNpField.Level(level), text = "Lv.$level", confidence = 0.97f, digitConfidence = 0.999f,
            duration = 900.microseconds, engineTime = 800.microseconds,
        )

        fun refused(reason: EngineNpUnknownReason, text: String) = EngineNpLevel(
            field = EngineNpField.Unknown(reason), text = text,
            confidence = if (text.isEmpty()) null else 0.9f, digitConfidence = if (text.isEmpty()) null else 0.6f,
            duration = 900.microseconds, engineTime = 800.microseconds,
        )

        fun engineError() = EngineNpLevel.unknown(EngineNpUnknownReason.EngineError, "panic: boom")
    }

    /** The KR fast-path setup of SupportNpLevelEngineFirstTest: one white "Lv." at full size, suffix 52x28. */
    private class Fixture(
        val engine: SupportNpLevelEngine = NoSupportNpLevelEngine,
        fast: Boolean = true,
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
            if (fast) every { with(api) { search.findAll(white, any()) } } returns listOf(prefix)
            every { with(api) { any<Region>().getPattern(any()) } } returns captured
            every { captured.width } returns 52
            every { captured.height } returns 28
            every { captured.copy() } answers {
                mockk<Pattern>(relaxed = true).also { copy ->
                    every { copy.save(any<OutputStream>()) } answers { firstArg<OutputStream>().write(byteArrayOf(9, 8, 7)) }
                }
            }
            every { ocr.detectTextLine(captured, SupportNpLevelReader.OCR_OPTIONS) } returns OcrText("Lv.5\n", 90)
        }

        fun fastTesseractFails(recovery: Int?) {
            every { ocr.detectTextLine(captured, any()) } returnsMany listOf(OcrText("Lv.1", 74)) +
                List(4) { if (recovery == null) OcrText("Lv.1", 70) else OcrText("Lv.$recovery", 91) }
        }
    }

    @Test
    fun `an engine level that Tesseract confirms is the answer and both levels are recorded`() {
        val f = Fixture(FakeEngine(listOf(level(5))))
        val read = f.reader.scan(f.bounds)
        assertThat(read.level).isEqualTo(5)
        assertThat(read.answeredBy).isEqualTo("engine")
        assertThat(read.found).isTrue()
        assertThat(read.agreement).isEqualTo(NpAgreement.Agree)
        val attempt = read.attempts.single()
        assertThat(attempt.path).isEqualTo("fast")
        assertThat(attempt.engineLevel).isEqualTo(5)
        assertThat(attempt.tesseractLevel).isEqualTo(5)
        assertThat(attempt.crop!!.toList()).containsExactly(9.toByte(), 8.toByte(), 7.toByte())
        // Tesseract ran on the suffix the engine had answered.
        verify(exactly = 1) { f.ocr.detectTextLine(f.captured, SupportNpLevelReader.OCR_OPTIONS) }
    }

    @Test
    fun `an engine level that Tesseract reads differently still answers and is a disagreement`() {
        val f = Fixture(FakeEngine(listOf(level(3))))
        val read = f.reader.scan(f.bounds)
        assertThat(read.level).isEqualTo(3)
        assertThat(read.answeredBy).isEqualTo("engine")
        assertThat(read.agreement).isEqualTo(NpAgreement.Disagree)
    }

    @Test
    fun `an engine level that Tesseract cannot read is engine only`() {
        val f = Fixture(FakeEngine(listOf(level(4))))
        every { f.ocr.detectTextLine(f.captured, SupportNpLevelReader.OCR_OPTIONS) } returns OcrText("Lv.4", 60)
        val read = f.reader.scan(f.bounds)
        assertThat(read.level).isEqualTo(4)
        assertThat(read.agreement).isEqualTo(NpAgreement.EngineOnly)
        assertThat(read.attempts.single().tesseractLevel).isNull()
    }

    @Test
    fun `an engine refusal is no answer and Tesseract's reads are recorded beside it`() {
        val f = Fixture(FakeEngine(listOf(refused(EngineNpUnknownReason.Format, "Lo.1"), refused(EngineNpUnknownReason.Format, "Lo.1"))))
        f.fastTesseractFails(recovery = 5)
        val read = f.reader.scan(f.bounds)
        assertThat(read.level).isNull()
        assertThat(read.answeredBy).isEqualTo("none")
        assertThat(read.agreement).isEqualTo(NpAgreement.TesseractOnly)
        assertThat(read.attempts.map { it.path }).containsExactly("fast", "recovery")
        val engineJson = read.attempts.first().json["engine"] as Map<*, *>
        assertThat(engineJson["reason"]).isEqualTo("Format")
        assertThat(engineJson["text"]).isEqualTo("Lo.1")
        assertThat(read.attempts[1].tesseractLevel).isEqualTo(5)
    }

    @Test
    fun `an engine error ends the engine for the run, and the scan records it and goes on`() {
        val f = Fixture(FakeEngine(listOf(engineError())))
        f.fastTesseractFails(recovery = 5)
        val first = f.reader.scan(f.bounds)
        assertThat(first.level).isNull()
        assertThat(first.answeredBy).isEqualTo("none")
        assertThat(first.agreement).isEqualTo(NpAgreement.TesseractOnly)
        assertThat((first.attempts[0].json["engine"] as Map<*, *>)["reason"]).isEqualTo("EngineError")
        assertThat(first.attempts[1].json["engineUnavailable"] != null).isTrue()
        val second = f.reader.scan(f.bounds)
        assertThat(second.answeredBy).isEqualTo("none")
        assertThat(second.attempts.first().json["engineUnavailable"] != null).isTrue()
    }

    @Test
    fun `an unavailable engine is recorded and the scan goes on with Tesseract's reads alone`() {
        val f = Fixture()
        f.fastTesseractFails(recovery = 5)
        val read = f.reader.scan(f.bounds)
        assertThat(read.level).isNull()
        assertThat(read.answeredBy).isEqualTo("none")
        assertThat(read.agreement).isEqualTo(NpAgreement.TesseractOnly)
        assertThat(read.attempts.all { it.json["engineUnavailable"] != null }).isTrue()
    }

    @Test
    fun `the recovery suffix is read by both readers where the reader would run them`() {
        val f = Fixture(FakeEngine(listOf(refused(EngineNpUnknownReason.LowConfidence, "Lv.5"), level(4))))
        f.fastTesseractFails(recovery = 4)
        val read = f.reader.scan(f.bounds)
        assertThat(read.attempts.map { it.path }).containsExactly("fast", "recovery")
        assertThat(read.level).isEqualTo(4)
        assertThat(read.answeredBy).isEqualTo("engine")
        // The engine answered on the recovery suffix; Tesseract's four reads ran there too and agree.
        assertThat(read.attempts[1].tesseractLevel).isEqualTo(4)
        assertThat(read.agreement).isEqualTo(NpAgreement.Agree)
        verify(exactly = 5) { f.ocr.detectTextLine(f.captured, any()) }
    }

    @Test
    fun `nobody reading a level is neither`() {
        val f = Fixture(FakeEngine(listOf(refused(EngineNpUnknownReason.LowConfidence, "Lv.5"), refused(EngineNpUnknownReason.Blank, ""))))
        f.fastTesseractFails(recovery = null)
        val read = f.reader.scan(f.bounds)
        assertThat(read.level).isNull()
        assertThat(read.answeredBy).isEqualTo("none")
        assertThat(read.agreement).isEqualTo(NpAgreement.Neither)
        assertThat(read.found).isTrue()
    }

    @Test
    fun `a row without any Lv marker is not found and neither reader is asked`() {
        val f = Fixture(FakeEngine(), fast = false)
        val read = f.reader.scan(f.bounds)
        assertThat(read.found).isFalse()
        assertThat(read.stopped).isEqualTo("noRecoveryMatch")
        assertThat(read.attempts.size).isEqualTo(0)
        assertThat(read.level).isNull()
        assertThat(read.answeredBy).isEqualTo("none")
        assertThat(read.agreement).isEqualTo(NpAgreement.Neither)
        verify(exactly = 0) { f.ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `the scan gives the level and reader the selection would use`() {
        val scenarios = listOf<(IReaderDiagnostics?) -> Fixture>(
            { d -> Fixture(FakeEngine(listOf(level(2))), diagnostics = d) },
            { d ->
                Fixture(FakeEngine(listOf(refused(EngineNpUnknownReason.Range, "Lv.6"), refused(EngineNpUnknownReason.Range, "Lv.6"))), diagnostics = d)
                    .also { it.fastTesseractFails(5) }
            },
            { d ->
                Fixture(FakeEngine(listOf(refused(EngineNpUnknownReason.LowConfidence, "Lv.5"), level(3))), diagnostics = d)
                    .also { it.fastTesseractFails(3) }
            },
            { d ->
                Fixture(FakeEngine(listOf(refused(EngineNpUnknownReason.LowConfidence, "Lv.5"), refused(EngineNpUnknownReason.Blank, ""))), diagnostics = d)
                    .also { it.fastTesseractFails(null) }
            },
        )
        val answeredBy = Regex("\"answeredBy\":\"([a-z]+)\"")
        for (make in scenarios) {
            val scanned = make(null).let { it.reader.scan(it.bounds) }
            // The selection's own read: its diagnostics record names who answered.
            val recorder = Recorder()
            val selected = make(recorder).let { it.reader.read(it.bounds) }
            assertThat(scanned.level).isEqualTo(selected)
            assertThat(scanned.answeredBy).isEqualTo(answeredBy.find(recorder.jsons.single())!!.groupValues[1])
        }
    }

    @Test
    fun `the selection read never asks Tesseract, also where the scan would`() {
        val f = Fixture(FakeEngine(listOf(refused(EngineNpUnknownReason.LowConfidence, "Lv.5"), refused(EngineNpUnknownReason.Blank, ""))))
        assertThat(f.reader.read(f.bounds)).isNull()
        verify(exactly = 0) { f.ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `the selection read does not ask Tesseract after the engine answers, with diagnostics on too`() {
        val recorder = Recorder()
        val f = Fixture(FakeEngine(listOf(level(5))), diagnostics = recorder)
        assertThat(f.reader.read(f.bounds)).isEqualTo(5)
        assertThat(recorder.jsons.size).isEqualTo(1)
        verify(exactly = 0) { f.ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `the selection read still does not ask Tesseract when the engine answers`() {
        val f = Fixture(FakeEngine(listOf(level(5))))
        assertThat(f.reader.read(f.bounds)).isEqualTo(5)
        verify(exactly = 0) { f.ocr.detectTextLine(any(), any()) }
    }
}
