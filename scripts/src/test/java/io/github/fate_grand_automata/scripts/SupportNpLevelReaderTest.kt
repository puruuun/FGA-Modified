package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.locations.SupportNpLayout
import io.github.fate_grand_automata.scripts.supportSelection.SupportBounds
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelReader
import io.github.lib_automata.Match
import io.github.lib_automata.OcrService
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.Size
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test

class SupportNpLevelReaderTest {
    private class Fixture(server: GameServer = GameServer.Kr, jpHasOwnFiles: Boolean = false) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val ocr = mockk<OcrService>()
        // KR "Lv." templates are 31x24 at 720p, the En ones (used by JP) 38x25.
        val white = template(if (server is GameServer.Kr) 31 else 38, if (server is GameServer.Kr) 24 else 25)
        val gold = template(white.width, white.height)
        /** Resized template copies by (template, 720p size), in the order the reader asked for them. */
        val copies = linkedMapOf<Pair<Pattern, Size>, Pattern>()
        val captured = mockk<Pattern>(relaxed = true)
        val bounds = SupportBounds(Region(76, 408, 2356, 428))
        val search = SupportNpLayout.nameRegion(bounds.region)
        val prefix = match(1300, 680, white.size(), 0.95)
        val reader = SupportNpLevelReader(api, ocr)
        init {
            every { api.prefs.gameServer } returns server
            val templateServer = if (server is GameServer.Jp) GameServers.default else server
            every { api.images[Images.SupportNpLevelPrefix, templateServer] } returns white
            every { api.images[Images.SupportNpLevelPrefixGold, templateServer] } returns gold
            // Without JP files of its own the loader serves the En files under the JP key as well.
            every { api.images[Images.SupportNpLevelPrefix, server] } returns white
            every { api.images[Images.SupportNpLevelPrefixGold, server] } returns gold
            every { api.images.hasOwnImage(any(), any()) } returns jpHasOwnFiles
            every { with(api) { search.findAll(any(), any()) } } returns emptyList()
            every { white.resize(any()) } answers { copy(white, firstArg()) }
            every { gold.resize(any()) } answers { copy(gold, firstArg()) }
            if (server is GameServer.Kr) every { with(api) { search.findAll(white, any()) } } returns listOf(prefix)
            every { with(api) { any<Region>().getPattern(any()) } } returns captured
            // A KR full-width suffix (62 + 38 + 4) x (48 + 8) at 1440p is 52x28 at 720p.
            every { captured.width } returns 52
            every { captured.height } returns 28
            every { ocr.detectTextLine(captured, SupportNpLevelReader.OCR_OPTIONS) } returns OcrText("Lv.5\n", 90)
        }

        fun copy(template: Pattern, size: Size): Pattern = copies.getOrPut(template to size) { mockk(relaxed = true) }
        fun swept(template: Pattern, width: Int) = copy(template, Size(width, template.height))
        fun uniform(template: Pattern, scale: Double) = copy(template, template.size() * scale)

        /** Every copy the reader made is closed exactly once: 15 or 19 squeeze widths plus 6 uniform scales per template. */
        fun verifyCopiesClosedOnce(expected: Int) {
            assertThat(copies.size).isEqualTo(expected)
            copies.values.forEach { verify(exactly = 1) { it.close() } }
            verify(exactly = 0) { white.close() }
            verify(exactly = 0) { gold.close() }
        }
    }

    private companion object {
        fun template(width: Int, height: Int) = mockk<Pattern>().also {
            every { it.width } returns width
            every { it.height } returns height
        }

        fun Pattern.size() = Size(width, height)

        /** A match as `findAll` returns it: the 720p template size doubled at 1440p. */
        fun match(x: Int, y: Int, templateSize: Size, score: Double) =
            Match(Region(x, y, templateSize.width * 2, templateSize.height * 2), score)
    }

    @Test
    fun `all five NP levels parse while invalid or low confidence text stays unknown`() {
        for (level in 1..5) {
            assertThat(SupportNpLevelReader.parse(OcrText("Lv.$level\n", 90))).isEqualTo(level)
        }
        for (text in listOf("", "Lv.0", "Lv.6", "Lv.10", "Lv.124", "Lv.I", "Lv.S", "name Lv.5", "Lv.5 Lv.1")) {
            assertThat(SupportNpLevelReader.parse(OcrText(text, 95))).isNull()
        }
        assertThat(SupportNpLevelReader.parse(OcrText("Lv.5", 74))).isNull()
        assertThat(SupportNpLevelReader.parse(OcrText("lv 3", 75))).isEqualTo(3)
    }

    @Test
    fun `suffix follows the moving Lv marker and cropped patterns are always closed`() {
        val f = Fixture()
        for (x in listOf(900, 1300, 1450)) {
            val prefix = Match(f.prefix.region.copy(x = x), 0.95)
            every { with(f.api) { f.search.findAll(f.white, any()) } } returns listOf(prefix)
            assertThat(f.reader.read(f.bounds)).isEqualTo(5)
            verify(exactly = 1) { with(f.api) { SupportNpLayout.suffixRegion(prefix.region).getPattern("support_np_level") } }
        }
        verify(exactly = 3) { f.captured.close() }
        verify(exactly = 0) { with(f.api) { any<Region>().detectText(any()) } }
    }

    @Test
    fun `missing Lv marker avoids OCR entirely`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        assertThat(f.reader.read(f.bounds)).isNull()
        verify(exactly = 0) { f.ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `two nearby color templates identify one prefix but competing prefixes fail closed`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.gold, any()) } } returns listOf(Match(f.prefix.region.copy(x = 1302), 0.94))
        assertThat(f.reader.read(f.bounds)).isEqualTo(5)
        every { with(f.api) { f.search.findAll(f.gold, any()) } } returns listOf(Match(f.prefix.region.copy(x = 1100), 0.94))
        assertThat(f.reader.read(f.bounds)).isNull()
        verify(exactly = 1) { f.ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `a suffix cut off by the candidate region is not read as another level`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns listOf(Match(f.prefix.region.copy(x = f.search.right - 70), 0.95))
        assertThat(f.reader.read(f.bounds)).isNull()
        verify(exactly = 0) { f.ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `NP region stays in the name panel and follows wide screen and scrolled row offsets`() {
        assertThat(SupportNpLayout.nameRegion(Region(76,408,2356,428)))
            .isEqualTo(Region(724,668,896,104))
        assertThat(SupportNpLayout.nameRegion(Region(287,808,2356,428)))
            .isEqualTo(Region(935,1068,896,104))
    }

    @Test
    fun `OCR exceptions still release the screenshot crop`() {
        val f = Fixture()
        every { f.ocr.detectTextLine(any(), any()) } throws IllegalStateException("OCR failed")
        kotlin.test.assertFailsWith<IllegalStateException> { f.reader.read(f.bounds) }
        verify(exactly = 1) { f.captured.close() }
    }

    @Test
    fun `screen edge clipping after a prefix match rejects the candidate without OCR`() {
        val f = Fixture()
        every { f.captured.height } returns 24
        assertThat(f.reader.read(f.bounds)).isNull()
        verify(exactly = 0) { f.ocr.detectTextLine(any(), any()) }
        verify(exactly = 1) { f.captured.close() }
    }

    @Test
    fun `successful fast reads skip recovery and never release borrowed templates`() {
        val f = Fixture()
        assertThat(f.reader.read(f.bounds)).isEqualTo(5)
        verify(exactly = 1) { f.ocr.detectTextLine(any(), any()) }
        verify(exactly = 0) { f.white.resize(any()) }
        verify(exactly = 0) { f.gold.resize(any()) }
        verify(exactly = 0) { f.captured.resize(any()) }
        verify(exactly = 1) { f.captured.close() }
        verify(exactly = 0) { f.white.close() }
        verify(exactly = 0) { f.gold.close() }
    }

    @Test
    fun `weak prefix requires multiple confident OCR profiles before recovery accepts it`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, SupportNpLevelReader.PREFIX_SIMILARITY) } } returns emptyList()
        every { with(f.api) { f.search.findAll(f.white, SupportNpLevelReader.KR_RECOVERY_PREFIX_SIMILARITY) } } returns
            listOf(f.prefix.copy(score = 0.73))
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.3", 92)
        assertThat(f.reader.read(f.bounds)).isEqualTo(3)
        SupportNpLevelReader.RECOVERY_OCR_OPTIONS.forEach {
            verify(exactly = 1) { f.ocr.detectTextLine(f.captured, it) }
        }
        verify(exactly = 1) { f.captured.close() }
        f.verifyCopiesClosedOnce(42)
    }

    @Test
    fun `KR white marker recovery never accepts weak OCR consensus`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, SupportNpLevelReader.PREFIX_SIMILARITY) } } returns emptyList()
        every { with(f.api) { f.search.findAll(f.white, SupportNpLevelReader.KR_RECOVERY_PREFIX_SIMILARITY) } } returns
            listOf(f.prefix.copy(score = 0.73))
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.1", 84)
        assertThat(f.reader.read(f.bounds)).isNull()
        verify(exactly = 1) { f.captured.close() }
    }

    @Test
    fun `smaller matched prefix moves and sizes the OCR crop without changing row layout`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        val smallPrefix = match(1440, 694, Size(26, 20), 0.79)
        f.uniform(f.white, 0.85).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns listOf(smallPrefix) }
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.5", 91)
        assertThat(f.reader.read(f.bounds)).isEqualTo(5)
        verify(exactly = 1) {
            with(f.api) { SupportNpLayout.suffixRegion(smallPrefix.region).getPattern("support_np_level") }
        }
    }

    @Test
    fun `low confidence fast OCR is recovered with agreeing alternative preprocessing`() {
        val f = Fixture()
        every { f.ocr.detectTextLine(f.captured, any()) } returnsMany listOf(
            OcrText("Lv.1", 74), // fast read
            OcrText("Lv.1", 74), OcrText("Lv.1", 91), OcrText("Lv.1", 90), OcrText("Lv.1", 85)
        )
        assertThat(f.reader.read(f.bounds)).isEqualTo(1)
        verify(exactly = 5) { f.ocr.detectTextLine(f.captured, any()) }
        verify(exactly = 2) { f.captured.close() }
    }

    @Test
    fun `recovery consensus rejects conflicting levels even after two strong agreeing reads`() {
        assertThat(SupportNpLevelReader.recoveryLevel(listOf(
            OcrText("Lv.3", 92), OcrText("Lv.3", 91), OcrText("Lv.5", 75), OcrText("Lv.3", 93)
        ))).isNull()
        assertThat(SupportNpLevelReader.recoveryLevel(listOf(
            OcrText("Lv.3", 92), OcrText("Lv.3", 91), OcrText("Lv.5", 74)
        ))).isEqualTo(3)
    }

    @Test
    fun `a single confident read or agreement below recovery confidence stays unknown`() {
        for (results in listOf(
            listOf(OcrText("Lv.4", 95)),
            listOf(OcrText("Lv.4", 95), OcrText("Lv.4", 84)),
            listOf(OcrText("Lv.4", 84), OcrText("Lv.4", 84)),
            listOf(OcrText("Lv.124", 95), OcrText("Lv.124", 95))
        )) assertThat(SupportNpLevelReader.recoveryLevel(results)).isNull()
        assertThat(SupportNpLevelReader.recoveryLevel(listOf(OcrText("Lv.4", 85), OcrText("lv 4", 85))))
            .isEqualTo(4)
    }

    @Test
    fun `a late recovery disagreement does not accept an incorrect higher level`() {
        val f = Fixture()
        every { f.ocr.detectTextLine(f.captured, any()) } returnsMany listOf(
            OcrText("Lv.5", 74),
            OcrText("Lv.5", 92), OcrText("Lv.5", 91), OcrText("Lv.5", 90), OcrText("Lv.2", 88)
        )
        assertThat(f.reader.read(f.bounds)).isNull()
        verify(exactly = 5) { f.ocr.detectTextLine(f.captured, any()) }
        verify(exactly = 2) { f.captured.close() }
    }

    @Test
    fun `competitive recovery markers skip OCR and release scaled templates`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        f.uniform(f.white, 0.95).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns
            listOf(match(1300, 680, Size(29, 23), 0.79)) }
        f.uniform(f.gold, 0.95).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns
            listOf(match(1100, 680, Size(29, 23), 0.78)) }
        assertThat(f.reader.read(f.bounds)).isNull()
        verify(exactly = 0) { f.ocr.detectTextLine(any(), any()) }
        f.verifyCopiesClosedOnce(42)
    }

    @Test
    fun `matching exceptions in the squeeze sweep and in the uniform scales release that resized template once`() {
        for (failing in listOf<(Fixture) -> Pattern>({ it.swept(it.white, 30) }, { it.uniform(it.white, 0.80) })) {
            val f = Fixture()
            every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
            val copy = failing(f)
            every { with(f.api) { f.search.findAll(copy, any()) } } throws IllegalStateException("match failed")
            kotlin.test.assertFailsWith<IllegalStateException> { f.reader.read(f.bounds) }
            verify(exactly = 1) { copy.close() }
        }
    }

    @Test
    fun `recovery OCR exceptions still release the suffix crop`() {
        val f = Fixture()
        every { f.ocr.detectTextLine(f.captured, SupportNpLevelReader.OCR_OPTIONS) } returns OcrText("Lv.1", 74)
        every { f.ocr.detectTextLine(f.captured, SupportNpLevelReader.RECOVERY_OCR_OPTIONS[1]) } throws
            IllegalStateException("recovery OCR failed")
        kotlin.test.assertFailsWith<IllegalStateException> { f.reader.read(f.bounds) }
        verify(exactly = 2) { f.captured.close() }
    }

    @Test
    fun `recovery suffix within right overhang is read while 1px past overhang is rejected without OCR`() {
        // The 0.95 uniform copy of the 31x24 template is 29x23: 58x46 at 1440p, read with the full digit width.
        val prefixSize = Size(29, 23)
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        val maxInsideX = f.search.right + SupportNpLayout.SUFFIX_RIGHT_OVERHANG -
            (prefixSize.width * 2 + SupportNpLayout.DIGIT_WIDTH)
        val insidePrefix = match(maxInsideX, 680, prefixSize, 0.78)
        f.uniform(f.white, 0.95).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns listOf(insidePrefix) }
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.5", 92)
        assertThat(f.reader.read(f.bounds)).isEqualTo(5)
        verify(exactly = 1) {
            with(f.api) { SupportNpLayout.suffixRegion(insidePrefix.region).getPattern("support_np_level") }
        }

        val outside = Fixture()
        every { with(outside.api) { outside.search.findAll(outside.white, any()) } } returns emptyList()
        val outsidePrefix = match(maxInsideX + 1, 680, prefixSize, 0.78)
        outside.uniform(outside.white, 0.95).let { copy -> every { with(outside.api) { outside.search.findAll(copy, any()) } } returns
            listOf(outsidePrefix) }
        assertThat(outside.reader.read(outside.bounds)).isNull()
        verify(exactly = 0) { outside.ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `NP suffix right overhang is pinned at 12 px at 1440p`() {
        assertThat(SupportNpLayout.SUFFIX_RIGHT_OVERHANG).isEqualTo(12)
    }

    @Test
    fun `suffix ending exactly 12 px past the NP search right edge is read`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        // Search right is 1620 at 1440p. Suffix right = prefix.x + 58 + 38 = 1536 + 96 = 1632 = 1620 + 12.
        val edgePrefix = match(1536, 680, Size(29, 23), 0.78)
        f.uniform(f.white, 0.95).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns listOf(edgePrefix) }
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.5", 92)
        assertThat(f.reader.read(f.bounds)).isEqualTo(5)
        verify(exactly = 1) {
            with(f.api) { SupportNpLayout.suffixRegion(edgePrefix.region).getPattern("support_np_level") }
        }
    }

    @Test
    fun `suffix ending 13 px past the NP search right edge is rejected without OCR`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        // Suffix right = 1537 + 58 + 38 = 1633 = 1620 + 13.
        val pastEdgePrefix = match(1537, 680, Size(29, 23), 0.78)
        f.uniform(f.white, 0.95).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns listOf(pastEdgePrefix) }
        assertThat(f.reader.read(f.bounds)).isNull()
        verify(exactly = 0) { f.ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `width-only recovery match OCRs unresized crop and closes all resized template copies`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        val squeezedPrefix = match(1300, 680, Size(26, 24), 0.88)
        f.swept(f.white, 26).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns listOf(squeezedPrefix) }
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.4", 91)

        assertThat(f.reader.read(f.bounds)).isEqualTo(4)
        verify(exactly = 0) { f.captured.resize(any()) }
        SupportNpLevelReader.RECOVERY_OCR_OPTIONS.forEach {
            verify(exactly = 1) { f.ocr.detectTextLine(f.captured, it) }
        }
        // 38 * 26 / 31 = 31.9 at 1440p
        verify(exactly = 1) {
            with(f.api) { SupportNpLayout.suffixRegion(squeezedPrefix.region, 32).getPattern("support_np_level") }
        }
        verify(exactly = 1) { f.captured.close() }
        f.verifyCopiesClosedOnce(42)
        assertThat(f.reader.findLevelPrefix(f.bounds)).isEqualTo(squeezedPrefix.region)
    }

    @Test
    fun `weak OCR on a width-only recovery match is rejected`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        f.swept(f.white, 28).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns
            listOf(match(1300, 680, Size(28, 24), 0.87)) }
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.4", 84)

        assertThat(f.reader.read(f.bounds)).isNull()
        verify(exactly = 0) { f.captured.resize(any()) }
        verify(exactly = 1) { f.captured.close() }
        f.verifyCopiesClosedOnce(42)
    }

    @Test
    fun `heavily squeezed prefix at 20 of 31 px scales digit width, OCRs unresized crop and closes copies`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        val squeezedPrefix = match(1542, 680, Size(20, 24), 0.78)
        f.swept(f.gold, 20).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns listOf(squeezedPrefix) }
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.5", 91)

        // 38 * 20 / 31 = 24.5 at 1440p
        val expectedSuffix = SupportNpLayout.suffixRegion(squeezedPrefix.region, 25)

        assertThat(f.reader.read(f.bounds)).isEqualTo(5)
        verify(exactly = 1) { with(f.api) { expectedSuffix.getPattern("support_np_level") } }
        verify(exactly = 0) {
            with(f.api) { SupportNpLayout.suffixRegion(squeezedPrefix.region).getPattern(any()) }
        }
        verify(exactly = 0) { f.captured.resize(any()) }
        SupportNpLevelReader.RECOVERY_OCR_OPTIONS.forEach {
            verify(exactly = 1) { f.ocr.detectTextLine(f.captured, it) }
        }
        verify(exactly = 1) { f.captured.close() }
        f.verifyCopiesClosedOnce(42)
        assertThat(f.reader.findLevelPrefix(f.bounds)).isEqualTo(squeezedPrefix.region)
    }

    @Test
    fun `width-only recovery match scales digit width to stay within right overhang`() {
        val scaledDigitWidth = 25
        val prefixSize = Size(20, 24)

        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        // Unscaled DIGIT_WIDTH would extend past search.right + SUFFIX_RIGHT_OVERHANG, while scaledDigitWidth fits.
        val maxInsideX = f.search.right + SupportNpLayout.SUFFIX_RIGHT_OVERHANG - (prefixSize.width * 2 + scaledDigitWidth)
        val insidePrefix = match(maxInsideX, 680, prefixSize, 0.78)
        f.swept(f.gold, 20).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns listOf(insidePrefix) }
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.5", 92)

        assertThat(f.reader.read(f.bounds)).isEqualTo(5)
        verify(exactly = 0) { f.captured.resize(any()) }
        verify(exactly = 1) {
            with(f.api) {
                SupportNpLayout.suffixRegion(insidePrefix.region, scaledDigitWidth).getPattern("support_np_level")
            }
        }

        val outside = Fixture()
        every { with(outside.api) { outside.search.findAll(outside.white, any()) } } returns emptyList()
        val outsidePrefix = match(maxInsideX + 1, 680, prefixSize, 0.78)
        outside.swept(outside.gold, 20).let { copy -> every { with(outside.api) { outside.search.findAll(copy, any()) } } returns
            listOf(outsidePrefix) }
        assertThat(outside.reader.read(outside.bounds)).isNull()
        verify(exactly = 0) { outside.ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `weak or conflicting OCR on a heavily squeezed width-only match is rejected`() {
        val weak = Fixture()
        every { with(weak.api) { weak.search.findAll(weak.white, any()) } } returns emptyList()
        weak.swept(weak.gold, 20).let { copy -> every { with(weak.api) { weak.search.findAll(copy, any()) } } returns
            listOf(match(1542, 680, Size(20, 24), 0.78)) }
        every { weak.ocr.detectTextLine(weak.captured, any()) } returns OcrText("Lv.5", 84)

        assertThat(weak.reader.read(weak.bounds)).isNull()
        verify(exactly = 0) { weak.captured.resize(any()) }
        verify(exactly = 1) { weak.captured.close() }
        weak.verifyCopiesClosedOnce(42)

        val conflicting = Fixture()
        every { with(conflicting.api) { conflicting.search.findAll(conflicting.white, any()) } } returns emptyList()
        conflicting.swept(conflicting.gold, 20).let { copy -> every { with(conflicting.api) { conflicting.search.findAll(copy, any()) } } returns
            listOf(match(1542, 680, Size(20, 24), 0.78)) }
        every { conflicting.ocr.detectTextLine(conflicting.captured, any()) } returnsMany listOf(
            OcrText("Lv.5", 92),
            OcrText("Lv.5", 91),
            OcrText("Lv.3", 75),
            OcrText("Lv.5", 93)
        )

        assertThat(conflicting.reader.read(conflicting.bounds)).isNull()
        verify(exactly = 0) { conflicting.captured.resize(any()) }
        verify(exactly = 1) { conflicting.captured.close() }
        conflicting.verifyCopiesClosedOnce(42)
    }

    @Test
    fun `the squeeze sweep covers every integer width from the full template down to half of it`() {
        assertThat(SupportNpLevelReader.squeezeWidths(38)).isEqualTo((38 downTo 19).toList())
        assertThat(SupportNpLevelReader.squeezeWidths(31)).isEqualTo((31 downTo 16).toList())
    }

    @Test
    fun `squeezed digit width is the matched width ratio of 38 px rounded`() {
        for (width in 19..38) assertThat(SupportNpLevelReader.squeezedDigitWidth(38, width)).isEqualTo(width)
        // 38 * w / 31 for w = 16..31
        assertThat((16..31).map { SupportNpLevelReader.squeezedDigitWidth(31, it) })
            .isEqualTo(listOf(20, 21, 22, 23, 25, 26, 27, 28, 29, 31, 32, 33, 34, 36, 37, 38))
    }

    @Test
    fun `every squeeze width is searched at full height and the uniform scales stay`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        assertThat(f.reader.findLevelPrefix(f.bounds)).isNull()
        assertThat(f.copies.keys.filter { it.first == f.white }.map { it.second }).isEqualTo(
            (30 downTo 16).map { Size(it, 24) } +
                listOf(0.80, 0.85, 0.90, 0.95, 1.05, 1.10).map { Size(31, 24) * it }
        )
    }

    @Test
    fun `the best scoring squeeze width wins at the same place in either order`() {
        for ((wideScore, narrowScore) in listOf(0.80 to 0.90, 0.90 to 0.80)) {
            val f = Fixture()
            val wideMatch = match(1300, 680, Size(26, 24), wideScore)
            val narrowMatch = match(1302, 680, Size(24, 24), narrowScore)
            every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
            f.swept(f.white, 26).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns listOf(wideMatch) }
            f.swept(f.white, 24).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns listOf(narrowMatch) }
            every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.3", 92)

            assertThat(f.reader.read(f.bounds)).isEqualTo(3)
            // 38 * 24 / 31 = 29.4 and 38 * 26 / 31 = 31.9 at 1440p
            val (winner, digitWidth) = if (narrowScore > wideScore) narrowMatch to 29 else wideMatch to 32
            verify(exactly = 1) {
                with(f.api) { SupportNpLayout.suffixRegion(winner.region, digitWidth).getPattern("support_np_level") }
            }
            assertThat(f.reader.findLevelPrefix(f.bounds)).isEqualTo(winner.region)
        }
    }

    @Test
    fun `a uniform scale that beats the squeeze widths keeps the full digit width`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        val uniformMatch = match(1300, 680, Size(29, 23), 0.90)
        f.swept(f.white, 29).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns
            listOf(match(1301, 680, Size(29, 24), 0.85)) }
        f.uniform(f.white, 0.95).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns listOf(uniformMatch) }
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.2", 92)

        assertThat(f.reader.read(f.bounds)).isEqualTo(2)
        verify(exactly = 1) {
            with(f.api) {
                SupportNpLayout.suffixRegion(uniformMatch.region, SupportNpLayout.DIGIT_WIDTH).getPattern("support_np_level")
            }
        }
    }

    @Test
    fun `white and gold squeeze matches at one place compete by score`() {
        for ((whiteScore, goldScore) in listOf(0.80 to 0.90, 0.90 to 0.80)) {
            val f = Fixture()
            val whiteMatch = match(1300, 680, Size(26, 24), whiteScore)
            val goldMatch = match(1302, 680, Size(27, 24), goldScore)
            every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
            f.swept(f.white, 26).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns listOf(whiteMatch) }
            f.swept(f.gold, 27).let { copy -> every { with(f.api) { f.search.findAll(copy, any()) } } returns listOf(goldMatch) }
            every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.5", 92)

            assertThat(f.reader.read(f.bounds)).isEqualTo(5)
            // 38 * 27 / 31 = 33.1 and 38 * 26 / 31 = 31.9 at 1440p
            val (winner, digitWidth) = if (goldScore > whiteScore) goldMatch to 33 else whiteMatch to 32
            verify(exactly = 1) {
                with(f.api) { SupportNpLayout.suffixRegion(winner.region, digitWidth).getPattern("support_np_level") }
            }
        }
    }

    @Test
    fun `JP reads a squeezed line with the En templates once each at the JP recovery threshold`() {
        val f = Fixture(GameServer.Jp.Original)
        val squeezedPrefix = match(1300, 680, Size(26, 25), 0.80)
        f.swept(f.white, 26).let { copy -> every { with(f.api) { f.search.findAll(copy, SupportNpLevelReader.RECOVERY_PREFIX_SIMILARITY) } } returns
            listOf(squeezedPrefix) }
        // A JP suffix (52 + 26 + 4) x (50 + 8) at 1440p is 41x29 at 720p.
        every { f.captured.width } returns 41
        every { f.captured.height } returns 29
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.4", 92)

        assertThat(f.reader.read(f.bounds)).isEqualTo(4)
        verify(exactly = 1) {
            with(f.api) { SupportNpLayout.suffixRegion(squeezedPrefix.region, 26).getPattern("support_np_level") }
        }
        // Fast path: 2 templates. Recovery: 2 x (20 squeeze widths + 6 uniform scales).
        verify(exactly = 2 + 52) { with(f.api) { f.search.findAll(any(), any()) } }
        val images = f.api.images
        verify(exactly = 0) { images[any(), GameServer.Jp.Original] }
        f.verifyCopiesClosedOnce(2 * (19 + 6))
    }

    @Test
    fun `JP also searches its own Lv files when it has them`() {
        val f = Fixture(GameServer.Jp.Original, jpHasOwnFiles = true)
        assertThat(f.reader.findLevelPrefix(f.bounds)).isNull()
        val images = f.api.images
        verify(exactly = 1) { images[Images.SupportNpLevelPrefix, GameServer.Jp.Original] }
        verify(exactly = 1) { images[Images.SupportNpLevelPrefixGold, GameServer.Jp.Original] }
        verify(exactly = 4 + 4 * 26) { with(f.api) { f.search.findAll(any(), any()) } }
    }
}
