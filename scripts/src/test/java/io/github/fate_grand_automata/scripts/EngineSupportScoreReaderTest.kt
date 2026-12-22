package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.contains
import assertk.assertions.containsExactly
import assertk.assertions.doesNotContain
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.SupportScoreLayout
import io.github.fate_grand_automata.scripts.modules.EngineUnavailableException
import io.github.fate_grand_automata.scripts.supportSelection.EngineDisplay
import io.github.fate_grand_automata.scripts.supportSelection.EngineField
import io.github.fate_grand_automata.scripts.supportSelection.EngineScore
import io.github.fate_grand_automata.scripts.supportSelection.EngineSupportScoreReader
import io.github.fate_grand_automata.scripts.supportSelection.EngineUnknownReason
import io.github.fate_grand_automata.scripts.supportSelection.NoSupportScoreEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportBounds
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreDisplay
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreSelection
import io.github.fate_grand_automata.scripts.supportSelection.SupportScores
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.ScriptAbortException
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.Duration.Companion.milliseconds

// #811
class EngineSupportScoreReaderTest {
    @kotlin.test.AfterTest
    fun releaseMocks() = io.mockk.clearAllMocks()

    private class Recording(override val enabled: Boolean) : IReaderDiagnostics {
        data class Record(val reader: String, val stem: String, val images: Map<String, Pattern>, val json: String)

        override val runId = "run"
        val records = mutableListOf<Record>()

        override fun record(reader: String, stem: String, images: Map<String, Pattern>, json: String) {
            records += Record(reader, stem, images, json)
        }
    }

    private val bounds = SupportBounds(Region(76, 408, 2356, 428))
    private val api = mockk<IFgoAutomataApi>(relaxed = true)
    private val field = mockk<Pattern>(relaxed = true)

    init {
        every { api.prefs.gameServer } returns GameServer.Jp.Original
        every { field.width } returns 60
        every { field.height } returns 30
        every {
            with(api) { SupportScoreLayout.numberRegion(bounds.region).getPattern(EngineSupportScoreReader.FIELD_TAG) }
        } returns field
    }

    private fun reader(engine: SupportScoreEngine, diagnostics: IReaderDiagnostics = Recording(false)) =
        EngineSupportScoreReader(api, engine, diagnostics)

    private fun fieldCuts(times: Int) =
        verify(exactly = times) { with(api) { any<Region>().getPattern(EngineSupportScoreReader.FIELD_TAG) } }

    @Test
    fun `a complete engine answer is the answer`() {
        val engine = FakeSupportScoreEngine { EngineAnswers.compound(62, 16) }
        assertThat(reader(engine).read(bounds, true, true, 2, 3)).isEqualTo(
            SupportScores(62, 16, SupportScoreDisplay.Compound),
        )
        assertThat(engine.reads).containsExactly(field)
        verify(exactly = 1) { field.close() }
    }

    @Test
    fun `a sign corrected engine answer is used like any other and recorded as corrected`() {
        val corrected = EngineAnswers.compound(62, 16).copy(text = "+62/-16", signCorrected = true)
        val diagnostics = Recording(true)
        val scores = reader(FakeSupportScoreEngine { corrected }, diagnostics).read(bounds, true, true, 1, 0)
        assertThat(scores).isEqualTo(SupportScores(62, 16, SupportScoreDisplay.Compound))
        val record = diagnostics.records.single().json
        assertThat(record).contains("\"text\":\"+62/-16\"")
        assertThat(record).contains("\"signCorrected\":true")
        assertThat(record).contains("\"answeredBy\":\"engine\"")
    }

    @Test
    fun `a slash corrected engine answer is used like any other and recorded as corrected`() {
        val repaired = EngineAnswers.compound(57, 16).copy(text = "+571+16", slashCorrected = true)
        val diagnostics = Recording(true)
        val scores = reader(FakeSupportScoreEngine { repaired }, diagnostics).read(bounds, true, true, 1, 0)
        assertThat(scores).isEqualTo(SupportScores(57, 16, SupportScoreDisplay.Compound))
        val record = diagnostics.records.single().json
        assertThat(record).contains("\"text\":\"+571+16\"")
        assertThat(record).contains("\"slashCorrected\":true")
        assertThat(record).contains("\"signCorrected\":false")
    }

    private fun ambiguousSlash(grand: Int = 16) = EngineScore(
        EngineField.Unknown(EngineUnknownReason.Format),
        EngineField.Value(grand),
        EngineDisplay.Compound,
        "+11+$grand",
        0.98f,
        0.95f,
        33.milliseconds,
        27_000.microseconds,
        slashCorrected = true,
    )

    @Test
    fun `an ambiguous slash answer passes only the Grand condition`() {
        val answer = ambiguousSlash()
        val grandOnly = reader(FakeSupportScoreEngine { answer }).read(bounds, false, true, 1, 0)
        assertThat(grandOnly).isEqualTo(SupportScores(null, 16, SupportScoreDisplay.Compound))
        assertThat(SupportScoreSelection.matches(grandOnly, checkClass = false, checkGrand = true)).isEqualTo(true)
        for ((checkClass, checkGrand) in listOf(true to false, true to true)) {
            val scores = reader(FakeSupportScoreEngine { answer }).read(bounds, checkClass, checkGrand, 1, 0)
            assertThat(scores.classScore).isEqualTo(null)
            assertThat(scores.unknownReason != null).isEqualTo(true)
            assertThat(SupportScoreSelection.matches(scores, checkClass, checkGrand)).isEqualTo(false)
        }
        val sixteenRead = SupportScores(null, 16, SupportScoreDisplay.Compound)
        assertThat(SupportScoreSelection.matches(sixteenRead, checkClass = true, checkGrand = false)).isEqualTo(false)
        assertThat(SupportScoreSelection.matches(sixteenRead, checkClass = true, checkGrand = true)).isEqualTo(false)
        val notSixteen = reader(FakeSupportScoreEngine { ambiguousSlash(0) }).read(bounds, false, true, 1, 0)
        assertThat(SupportScoreSelection.matches(notSixteen, checkClass = false, checkGrand = true)).isEqualTo(false)
    }

    @Test
    fun `an ambiguous slash answer is recorded with no class and the flag`() {
        val diagnostics = Recording(true)
        reader(FakeSupportScoreEngine { ambiguousSlash() }, diagnostics).read(bounds, false, true, 1, 0)
        val record = diagnostics.records.single().json
        assertThat(record).contains("\"text\":\"+11+16\"")
        assertThat(record).contains("\"slashCorrected\":true")
        assertThat(record).contains("\"class\":\"Format\"")
        assertThat(record).contains("\"grand\":16")
    }

    private fun looseSixteen() = EngineScore(
        EngineField.Unknown(EngineUnknownReason.LowConfidence),
        EngineField.Value(16),
        EngineDisplay.Compound,
        "+45/+16",
        0.85142f,
        0.39336f,
        33.milliseconds,
        27_000.microseconds,
    )

    private fun looseSixtyTwo() = EngineScore(
        EngineField.Value(62),
        EngineField.Unknown(EngineUnknownReason.LowConfidence),
        EngineDisplay.Compound,
        "+62/+10",
        0.92406f,
        0.477f,
        33.milliseconds,
        27_000.microseconds,
    )

    @Test
    fun `a weak read that keeps only its Grand 16 passes only the Grand condition`() {
        val grandOnly = reader(FakeSupportScoreEngine { looseSixteen() }).read(bounds, false, true, 1, 0)
        assertThat(grandOnly).isEqualTo(SupportScores(null, 16, SupportScoreDisplay.Compound))
        assertThat(SupportScoreSelection.matches(grandOnly, checkClass = false, checkGrand = true)).isEqualTo(true)
        for ((checkClass, checkGrand) in listOf(true to false, true to true)) {
            val scores = reader(FakeSupportScoreEngine { looseSixteen() }).read(bounds, checkClass, checkGrand, 1, 0)
            assertThat(scores.classScore).isEqualTo(null)
            assertThat(scores.unknownReason != null).isEqualTo(true)
            assertThat(SupportScoreSelection.matches(scores, checkClass, checkGrand)).isEqualTo(false)
        }
    }

    @Test
    fun `a weak read that keeps only its class 62 passes only the class condition`() {
        val classOnly = reader(FakeSupportScoreEngine { looseSixtyTwo() }).read(bounds, true, false, 1, 0)
        assertThat(classOnly).isEqualTo(SupportScores(62, null, SupportScoreDisplay.Compound))
        assertThat(SupportScoreSelection.matches(classOnly, checkClass = true, checkGrand = false)).isEqualTo(true)
        for ((checkClass, checkGrand) in listOf(false to true, true to true)) {
            val scores = reader(FakeSupportScoreEngine { looseSixtyTwo() }).read(bounds, checkClass, checkGrand, 1, 0)
            assertThat(scores.grandScore).isEqualTo(null)
            assertThat(scores.unknownReason != null).isEqualTo(true)
            assertThat(SupportScoreSelection.matches(scores, checkClass, checkGrand)).isEqualTo(false)
        }
    }

    @Test
    fun `a weak read that keeps only its Grand 16 is recorded with its confidence and the class reason`() {
        val diagnostics = Recording(true)
        reader(FakeSupportScoreEngine { looseSixteen() }, diagnostics).read(bounds, false, true, 1, 0)
        val record = diagnostics.records.single().json
        assertThat(record).contains("\"text\":\"+45/+16\"")
        assertThat(record).contains("\"class\":\"LowConfidence\"")
        assertThat(record).contains("\"grand\":16")
    }

    @Test
    fun `every refusal of the reader leaves the row without values and with the engine's reason`() {
        for (refusal in EngineAnswers.REFUSALS) {
            val scores = reader(FakeSupportScoreEngine { EngineAnswers.refused(refusal) }).read(bounds, true, true)
            assertThat(scores, "$refusal").isEqualTo(
                SupportScores(unknownReason = "engine class=$refusal grand=$refusal display=Unknown"),
            )
            assertThat(SupportScoreSelection.matches(scores, true, true), "$refusal").isEqualTo(false)
        }
        val outOfRange = reader(FakeSupportScoreEngine { EngineAnswers.ordinaryOutOfRange() }).read(bounds, true, false)
        assertThat(outOfRange.unknownReason).isEqualTo("engine class=Range grand=NotShown display=Unknown")
    }

    @Test
    fun `a partial answer is no answer and names the field it lacks`() {
        val partial = EngineScore(
            EngineField.Value(62),
            EngineField.Unknown(EngineUnknownReason.Range),
            EngineDisplay.Compound,
            "+62/+99",
            0.98f,
            0.95f,
            Duration.ZERO,
        )
        for (checkClass in listOf(false, true)) {
            val scores = reader(FakeSupportScoreEngine { partial }).read(bounds, checkClass, true)
            assertThat(scores).isEqualTo(SupportScores(unknownReason = "engine class=62 grand=Range display=Compound"))
        }
        assertThat(reader(FakeSupportScoreEngine { partial }).read(bounds, true, false))
            .isEqualTo(SupportScores(62, null, SupportScoreDisplay.Compound))
    }

    @Test
    fun `an unavailable engine ends the run before a field is cut or read`() {
        for (engine in listOf<SupportScoreEngine>(
            NoSupportScoreEngine,
            FakeSupportScoreEngine(reason = "libfga_ffi.so did not load: x"),
        )) {
            io.mockk.clearMocks(
                api,
                answers = false,
                recordedCalls = true,
                childMocks = false,
                exclusionRules = false,
                verificationMarks = true,
            )
            val stop = assertFailsWith<EngineUnavailableException> { reader(engine).read(bounds, true, false, 1, 0) }
            assertEquals(engine.unavailableReason, stop.reason)
            fieldCuts(0)
            if (engine is FakeSupportScoreEngine) assertThat(engine.reads).isEmpty()
        }
    }

    @Test
    fun `an engine error in a read ends the run with its detail and frees the field`() {
        val engine = FakeSupportScoreEngine { EngineAnswers.engineError("the score field is not a grayscale image") }
        val stop = assertFailsWith<EngineUnavailableException> { reader(engine).read(bounds, true, true, 0, 0) }
        assertEquals("the score field is not a grayscale image", stop.reason)
        verify(exactly = 1) { field.close() }
    }

    @Test
    fun `after an engine error the next row ends the run without a cut or a read`() {
        val engine = FakeSupportScoreEngine { EngineAnswers.engineError("panic: boom") }
        val reader = reader(engine)
        assertFailsWith<EngineUnavailableException> { reader.read(bounds, true, true, 0, 0) }
        val next = assertFailsWith<EngineUnavailableException> { reader.read(bounds, true, true, 0, 1) }
        assertEquals("the engine failed in a read and is not used again in this run: panic: boom", next.reason)
        assertThat(engine.reads.size).isEqualTo(1)
        fieldCuts(1)
    }

    @Test
    fun `an engine closed between the availability ask and the read ends the run too`() {
        val engine = FakeSupportScoreEngine { EngineAnswers.unavailable() }
        val stop = assertFailsWith<EngineUnavailableException> { reader(engine).read(bounds, true, true, 0, 0) }
        assertEquals("the engine was closed at the end of the run", stop.reason)
    }

    @Test
    fun `a field of another size never reaches the engine and is not matched`() {
        every { field.height } returns 22
        val engine = FakeSupportScoreEngine { EngineAnswers.compound(62, 16) }
        assertThat(reader(engine).read(bounds, true, true)).isEqualTo(SupportScores(unknownReason = "crop_size 60x22"))
        assertThat(engine.reads).isEmpty()
        verify(exactly = 1) { field.close() }
    }

    @Test
    fun `no condition reads nothing and asks no engine`() {
        val engine = FakeSupportScoreEngine { EngineAnswers.compound(62, 16) }
        assertThat(reader(engine).read(bounds, false, false)).isEqualTo(SupportScores())
        assertThat(engine.reasonAsks).isEqualTo(0)
        fieldCuts(0)
    }

    @Test
    fun `a stop thrown while the field is cut reaches no engine`() {
        every {
            with(
                api,
            ) { any<Region>().getPattern(EngineSupportScoreReader.FIELD_TAG) }
        } throws ScriptAbortException()
        val engine = FakeSupportScoreEngine { EngineAnswers.compound(62, 16) }
        assertFailsWith<ScriptAbortException> { reader(engine).read(bounds, true, true) }
        assertThat(engine.reads).isEmpty()
    }

    private fun fieldAt(y: Int, height: Int = 30): Pair<SupportBounds, Pattern> {
        val at = SupportBounds(Region(76, y, 2356, 428))
        val cut = mockk<Pattern>(relaxed = true)
        every { cut.width } returns 60
        every { cut.height } returns height
        every {
            with(api) { SupportScoreLayout.numberRegion(at.region).getPattern(EngineSupportScoreReader.FIELD_TAG) }
        } returns cut
        return at to cut
    }

    @Test
    fun `a row at bounds y 1056 is read by the engine`() {
        val (at, cut) = fieldAt(1056)
        val engine = FakeSupportScoreEngine { EngineAnswers.compound(62, 16) }
        assertThat(reader(engine).read(at, true, true, 1, 2)).isEqualTo(
            SupportScores(62, 16, SupportScoreDisplay.Compound),
        )
        assertThat(engine.reads).containsExactly(cut)
    }

    @Test
    fun `a row under the bottom band never reaches the engine and is not matched`() {
        for (y in listOf(1058, 1064, 1070)) {
            val (at, cut) = fieldAt(y)
            val engine = FakeSupportScoreEngine { EngineAnswers.compound(62, 16) }
            val scores = reader(engine).read(at, true, true, 1, 2)
            assertThat(scores.unknownReason, "$y").isEqualTo(
                "bottom_band recognisedEndY1440=${y + 362} bandTopY1440=1418",
            )
            assertThat(SupportScoreSelection.matches(scores, true, true), "$y").isEqualTo(false)
            assertThat(engine.reads, "$y").isEmpty()
            verify(exactly = 1) { cut.close() }
        }
    }

    @Test
    fun `diagnostics off record nothing and ask nothing extra`() {
        val diagnostics = Recording(false)
        reader(FakeSupportScoreEngine { EngineAnswers.compound(62, 16) }, diagnostics).read(bounds, true, true)
        assertThat(diagnostics.records).isEmpty()
        verify(exactly = 0) { api.prefs }
    }

    @Test
    fun `diagnostics say whether the engine answered and why not`() {
        val diagnostics = Recording(true)
        val answers =
            ArrayDeque(listOf(EngineAnswers.compound(62, 16), EngineAnswers.refused(EngineUnknownReason.Clipped)))
        val reader = reader(FakeSupportScoreEngine { answers.removeFirst() }, diagnostics)
        repeat(2) { reader.read(bounds, true, true, 4, it) }
        every { field.height } returns 22
        reader.read(bounds, true, true, 4, 2)

        assertThat(diagnostics.records.map { it.reader }.distinct()).containsExactly(
            EngineSupportScoreReader.DIAGNOSTIC_READER,
        )
        assertThat(diagnostics.records.map { it.stem }).containsExactly("4-0", "4-1", "4-2")
        val (answered, clipped, size) = diagnostics.records
        assertThat(answered.images).isEqualTo(mapOf("" to field))
        for (key in listOf(
            "\"schema\":2", "\"reader\":\"supportScoreEngine\"", "\"answeredBy\":\"engine\"", "\"unknown\":null",
            "\"stopsRun\":false", "\"text\":\"+62/+16\"", "\"engineTimeUs\":27000", "\"signCorrected\":false",
            "\"slashCorrected\":false",
            "\"engineLoadMs\":120",
            "\"result\":{\"class\":62,\"grand\":16,\"display\":\"Compound\",\"unknownReason\":null}",
            "\"matched\":true",
        )) {
            assertThat(answered.json).contains(key)
        }
        assertThat(clipped.images).isEqualTo(mapOf("" to field))
        for (key in listOf(
            "\"answeredBy\":\"none\"",
            "\"unknown\":{\"why\":\"incomplete\",\"class\":\"Clipped\",\"grand\":\"Clipped\",\"display\":\"Unknown\",\"detail\":null}",
            "\"unknownReason\":\"engine class=Clipped grand=Clipped display=Unknown\"",
            "\"matched\":false",
        )) {
            assertThat(clipped.json).contains(key)
        }
        assertThat(size.images).isEqualTo(emptyMap())
        assertThat(size.json).contains("\"unknown\":{\"why\":\"fieldSize\",\"size\":[60,22]}")
        assertThat(size.json).contains("\"engine\":null")
        assertThat(size.json).doesNotContain("engineTimeUs")
    }

    @Test
    fun `a read that ends the run is recorded first`() {
        val unavailable = Recording(true)
        assertFailsWith<EngineUnavailableException> {
            reader(FakeSupportScoreEngine(reason = "the engine was closed at the end of the run"), unavailable).read(
                bounds,
                true,
                true,
                3,
                1,
            )
        }
        val record = unavailable.records.single()
        assertThat(record.stem).isEqualTo("3-1")
        assertThat(record.json).contains(
            "\"unknown\":{\"why\":\"unavailable\",\"detail\":\"the engine was closed at the end of the run\"}",
        )
        assertThat(record.json).contains("\"stopsRun\":true")
        assertThat(record.json).contains("\"result\":null")

        val failed = Recording(true)
        assertFailsWith<EngineUnavailableException> {
            reader(FakeSupportScoreEngine { EngineAnswers.engineError("panic: boom") }, failed).read(
                bounds,
                true,
                true,
                3,
                2,
            )
        }
        val error = failed.records.single()
        assertThat(error.json).contains("\"unknown\":{\"why\":\"engineFailure\",\"detail\":\"panic: boom\"}")
        assertThat(error.json).contains("\"stopsRun\":true")
        assertThat(error.images).isEqualTo(mapOf("" to field))
    }

    @Test
    fun `diagnostics stop at the run's cap`() {
        val diagnostics = Recording(true)
        val reader = reader(FakeSupportScoreEngine { EngineAnswers.compound(62, 16) }, diagnostics)
        repeat(EngineSupportScoreReader.MAX_DIAGNOSTIC_CANDIDATES + 2) { reader.read(bounds, true, true, 0, it) }
        assertThat(diagnostics.records.size).isEqualTo(EngineSupportScoreReader.MAX_DIAGNOSTIC_CANDIDATES)
    }
}
