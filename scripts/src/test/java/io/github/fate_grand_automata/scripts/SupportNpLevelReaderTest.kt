package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isNull
import io.github.fate_grand_automata.scripts.enums.GameServer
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
    private class Fixture {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val ocr = mockk<OcrService>()
        val white = mockk<Pattern>()
        val gold = mockk<Pattern>()
        val scaledWhite = mockk<Pattern>(relaxed = true)
        val scaledGold = mockk<Pattern>(relaxed = true)
        // Full-height copies of the squeeze sweep; no uniform scale keeps the height of 24.
        val sweptWhite = mockk<Pattern>(relaxed = true)
        val sweptGold = mockk<Pattern>(relaxed = true)
        val captured = mockk<Pattern>(relaxed = true)
        val bounds = SupportBounds(Region(76, 408, 2356, 428))
        val search = SupportNpLayout.nameRegion(bounds.region)
        val prefix = Match(Region(1300, 680, 62, 48), 0.95)
        val reader = SupportNpLevelReader(api, ocr)
        init {
            every { api.prefs.gameServer } returns GameServer.Kr
            every { api.images[Images.SupportNpLevelPrefix, GameServer.Kr] } returns white
            every { api.images[Images.SupportNpLevelPrefixGold, GameServer.Kr] } returns gold
            every { white.width } returns 31
            every { white.height } returns 24
            every { gold.width } returns 31
            every { gold.height } returns 24
            every { white.resize(any()) } answers { if (firstArg<Size>().height == 24) sweptWhite else scaledWhite }
            every { gold.resize(any()) } answers { if (firstArg<Size>().height == 24) sweptGold else scaledGold }
            every { with(api) { search.findAll(white, any()) } } returns listOf(prefix)
            every { with(api) { search.findAll(gold, any()) } } returns emptyList()
            every { with(api) { search.findAll(scaledWhite, any()) } } returns emptyList()
            every { with(api) { search.findAll(scaledGold, any()) } } returns emptyList()
            every { with(api) { search.findAll(sweptWhite, any()) } } returns emptyList()
            every { with(api) { search.findAll(sweptGold, any()) } } returns emptyList()
            every { with(api) { any<Region>().getPattern(any()) } } returns captured
            every { captured.width } returns 52
            every { captured.height } returns 28
            every { ocr.detectTextLine(captured, SupportNpLevelReader.OCR_OPTIONS) } returns OcrText("Lv.5\n", 90)
        }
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
        verify(exactly = 6) { f.scaledWhite.close() }
        verify(exactly = 6) { f.scaledGold.close() }
        verify(exactly = 15) { f.sweptWhite.close() }
        verify(exactly = 15) { f.sweptGold.close() }
        verify(exactly = 0) { f.white.close() }
        verify(exactly = 0) { f.gold.close() }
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
        val smallPrefix = Match(Region(1440, 694, 54, 40), 0.79)
        every { with(f.api) { f.search.findAll(f.scaledWhite, any()) } } returns listOf(smallPrefix)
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
        every { with(f.api) { f.search.findAll(f.scaledWhite, any()) } } returns listOf(f.prefix.copy(score = 0.79))
        every { with(f.api) { f.search.findAll(f.scaledGold, any()) } } returns
            listOf(Match(f.prefix.region.copy(x = 1100), 0.78))
        assertThat(f.reader.read(f.bounds)).isNull()
        verify(exactly = 0) { f.ocr.detectTextLine(any(), any()) }
        verify(exactly = 6) { f.scaledWhite.close() }
        verify(exactly = 6) { f.scaledGold.close() }
        verify(exactly = 15) { f.sweptWhite.close() }
        verify(exactly = 15) { f.sweptGold.close() }
    }

    @Test
    fun `matching exceptions still release a resized template`() {
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        every { with(f.api) { f.search.findAll(f.scaledWhite, any()) } } throws IllegalStateException("match failed")
        kotlin.test.assertFailsWith<IllegalStateException> { f.reader.read(f.bounds) }
        verify(exactly = 1) { f.scaledWhite.close() }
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
        val f = Fixture()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        val prefixWidth = 58
        val maxInsideX = f.search.right + SupportNpLayout.SUFFIX_RIGHT_OVERHANG -
            (prefixWidth + SupportNpLayout.DIGIT_WIDTH)
        val insidePrefix = Match(Region(maxInsideX, 680, prefixWidth, 46), 0.78)
        every { with(f.api) { f.search.findAll(f.scaledWhite, any()) } } returns listOf(insidePrefix)
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.5", 92)
        assertThat(f.reader.read(f.bounds)).isEqualTo(5)
        verify(exactly = 1) {
            with(f.api) { SupportNpLayout.suffixRegion(insidePrefix.region).getPattern("support_np_level") }
        }

        val outside = Fixture()
        every { with(outside.api) { outside.search.findAll(outside.white, any()) } } returns emptyList()
        val outsidePrefix = Match(Region(maxInsideX + 1, 680, prefixWidth, 46), 0.78)
        every { with(outside.api) { outside.search.findAll(outside.scaledWhite, any()) } } returns listOf(outsidePrefix)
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
        val edgePrefix = Match(Region(1536, 680, 58, 46), 0.78)
        every { with(f.api) { f.search.findAll(f.scaledWhite, any()) } } returns listOf(edgePrefix)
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
        val pastEdgePrefix = Match(Region(1537, 680, 58, 46), 0.78)
        every { with(f.api) { f.search.findAll(f.scaledWhite, any()) } } returns listOf(pastEdgePrefix)
        assertThat(f.reader.read(f.bounds)).isNull()
        verify(exactly = 0) { f.ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `width-only recovery match OCRs unresized crop and closes all resized template copies`() {
        val f = Fixture()
        val widthOnlySize = Size(26, f.white.height)
        val widthScaledWhite = mockk<Pattern>(relaxed = true)
        val templateResizeSizes = mutableListOf<Size>()

        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        every { f.white.resize(any()) } answers {
            val size = firstArg<Size>()
            templateResizeSizes += size
            if (size == widthOnlySize) widthScaledWhite else f.scaledWhite
        }
        val squeezedPrefix = Match(Region(1300, 680, 52, 48), 0.88)
        every { with(f.api) { f.search.findAll(widthScaledWhite, any()) } } returns listOf(squeezedPrefix)
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.4", 91)

        assertThat(f.reader.read(f.bounds)).isEqualTo(4)
        assertThat(templateResizeSizes.contains(widthOnlySize)).isEqualTo(true)
        verify(exactly = 0) { f.captured.resize(any()) }
        SupportNpLevelReader.RECOVERY_OCR_OPTIONS.forEach {
            verify(exactly = 1) { f.ocr.detectTextLine(f.captured, it) }
        }
        verify(exactly = 1) { f.captured.close() }
        // 38 * 26 / 31 = 31.9 at 1440p
        verify(exactly = 1) {
            with(f.api) { SupportNpLayout.suffixRegion(squeezedPrefix.region, 32).getPattern("support_np_level") }
        }
        verify(exactly = 1) { widthScaledWhite.close() }
        verify(exactly = 20) { f.scaledWhite.close() }
        verify(exactly = 6) { f.scaledGold.close() }
        verify(exactly = 15) { f.sweptGold.close() }
        verify(exactly = 0) { f.white.close() }
        verify(exactly = 0) { f.gold.close() }
        assertThat(f.reader.findLevelPrefix(f.bounds)).isEqualTo(squeezedPrefix.region)
    }

    @Test
    fun `weak OCR on a width-only recovery match is rejected`() {
        val f = Fixture()
        val widthOnlySize = Size(28, f.white.height)
        val widthScaledWhite = mockk<Pattern>(relaxed = true)

        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        every { f.white.resize(any()) } answers {
            if (firstArg<Size>() == widthOnlySize) widthScaledWhite else f.scaledWhite
        }
        every { with(f.api) { f.search.findAll(widthScaledWhite, any()) } } returns
            listOf(Match(Region(1300, 680, 56, 48), 0.87))
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.4", 84)

        assertThat(f.reader.read(f.bounds)).isNull()
        verify(exactly = 0) { f.captured.resize(any()) }
        verify(exactly = 1) { f.captured.close() }
        verify(exactly = 1) { widthScaledWhite.close() }
        verify(exactly = 20) { f.scaledWhite.close() }
        verify(exactly = 6) { f.scaledGold.close() }
        verify(exactly = 15) { f.sweptGold.close() }
    }

    @Test
    fun `heavily squeezed prefix at 20 of 31 px scales digit width, OCRs unresized crop and closes copies`() {
        val f = Fixture()
        val targetSize = Size(20, f.gold.height)
        val widthScaledGold = mockk<Pattern>(relaxed = true)
        val templateResizeSizes = mutableListOf<Size>()

        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        every { f.gold.resize(any()) } answers {
            val size = firstArg<Size>()
            templateResizeSizes += size
            if (size == targetSize) widthScaledGold else f.scaledGold
        }
        val squeezedPrefix = Match(Region(1542, 680, 40, 46), 0.78)
        every { with(f.api) { f.search.findAll(widthScaledGold, any()) } } returns listOf(squeezedPrefix)
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.5", 91)

        // 38 * 20 / 31 = 24.5 at 1440p
        val expectedDigitWidth = 25
        val expectedSuffix = SupportNpLayout.suffixRegion(squeezedPrefix.region, expectedDigitWidth)

        assertThat(f.reader.read(f.bounds)).isEqualTo(5)
        assertThat(templateResizeSizes.contains(targetSize)).isEqualTo(true)
        verify(exactly = 1) { with(f.api) { expectedSuffix.getPattern("support_np_level") } }
        verify(exactly = 0) {
            with(f.api) { SupportNpLayout.suffixRegion(squeezedPrefix.region).getPattern(any()) }
        }
        verify(exactly = 0) { f.captured.resize(any()) }
        SupportNpLevelReader.RECOVERY_OCR_OPTIONS.forEach {
            verify(exactly = 1) { f.ocr.detectTextLine(f.captured, it) }
        }
        verify(exactly = 1) { f.captured.close() }
        verify(exactly = 1) { widthScaledGold.close() }
        verify(exactly = 20) { f.scaledGold.close() }
        verify(exactly = 6) { f.scaledWhite.close() }
        verify(exactly = 15) { f.sweptWhite.close() }
        verify(exactly = 0) { f.white.close() }
        verify(exactly = 0) { f.gold.close() }
        assertThat(f.reader.findLevelPrefix(f.bounds)).isEqualTo(squeezedPrefix.region)
    }

    @Test
    fun `width-only recovery match scales digit width to stay within right overhang`() {
        val scaledDigitWidth = 25
        val prefixWidth = 40

        val f = Fixture()
        val targetSize = Size(20, f.gold.height)
        val widthScaledGold = mockk<Pattern>(relaxed = true)
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        every { f.gold.resize(any()) } answers {
            if (firstArg<Size>() == targetSize) widthScaledGold else f.scaledGold
        }
        // Unscaled DIGIT_WIDTH would extend past search.right + SUFFIX_RIGHT_OVERHANG, while scaledDigitWidth fits.
        val maxInsideX = f.search.right + SupportNpLayout.SUFFIX_RIGHT_OVERHANG - (prefixWidth + scaledDigitWidth)
        val insidePrefix = Match(Region(maxInsideX, 680, prefixWidth, 46), 0.78)
        every { with(f.api) { f.search.findAll(widthScaledGold, any()) } } returns listOf(insidePrefix)
        every { f.ocr.detectTextLine(f.captured, any()) } returns OcrText("Lv.5", 92)

        assertThat(f.reader.read(f.bounds)).isEqualTo(5)
        verify(exactly = 0) { f.captured.resize(any()) }
        verify(exactly = 1) {
            with(f.api) {
                SupportNpLayout.suffixRegion(insidePrefix.region, scaledDigitWidth).getPattern("support_np_level")
            }
        }

        val outside = Fixture()
        val outsideScaledGold = mockk<Pattern>(relaxed = true)
        every { with(outside.api) { outside.search.findAll(outside.white, any()) } } returns emptyList()
        every { outside.gold.resize(any()) } answers {
            if (firstArg<Size>() == targetSize) outsideScaledGold else outside.scaledGold
        }
        val outsidePrefix = Match(Region(maxInsideX + 1, 680, prefixWidth, 46), 0.78)
        every { with(outside.api) { outside.search.findAll(outsideScaledGold, any()) } } returns listOf(outsidePrefix)
        assertThat(outside.reader.read(outside.bounds)).isNull()
        verify(exactly = 0) { outside.ocr.detectTextLine(any(), any()) }
    }

    @Test
    fun `weak or conflicting OCR on a heavily squeezed width-only match is rejected`() {
        val weak = Fixture()
        val targetSize = Size(20, weak.gold.height)
        val weakScaledGold = mockk<Pattern>(relaxed = true)
        every { with(weak.api) { weak.search.findAll(weak.white, any()) } } returns emptyList()
        every { weak.gold.resize(any()) } answers {
            if (firstArg<Size>() == targetSize) weakScaledGold else weak.scaledGold
        }
        every { with(weak.api) { weak.search.findAll(weakScaledGold, any()) } } returns
            listOf(Match(Region(1542, 680, 40, 46), 0.78))
        every { weak.ocr.detectTextLine(weak.captured, any()) } returns OcrText("Lv.5", 84)

        assertThat(weak.reader.read(weak.bounds)).isNull()
        verify(exactly = 0) { weak.captured.resize(any()) }
        verify(exactly = 1) { weak.captured.close() }
        verify(exactly = 1) { weakScaledGold.close() }

        val conflicting = Fixture()
        val conflictingScaledGold = mockk<Pattern>(relaxed = true)
        every { with(conflicting.api) { conflicting.search.findAll(conflicting.white, any()) } } returns emptyList()
        every { conflicting.gold.resize(any()) } answers {
            if (firstArg<Size>() == targetSize) conflictingScaledGold else conflicting.scaledGold
        }
        every { with(conflicting.api) { conflicting.search.findAll(conflictingScaledGold, any()) } } returns
            listOf(Match(Region(1542, 680, 40, 46), 0.78))
        every { conflicting.ocr.detectTextLine(conflicting.captured, any()) } returnsMany listOf(
            OcrText("Lv.5", 92),
            OcrText("Lv.5", 91),
            OcrText("Lv.3", 75),
            OcrText("Lv.5", 93)
        )

        assertThat(conflicting.reader.read(conflicting.bounds)).isNull()
        verify(exactly = 0) { conflicting.captured.resize(any()) }
        verify(exactly = 1) { conflicting.captured.close() }
        verify(exactly = 1) { conflictingScaledGold.close() }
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
        val sizes = mutableListOf<Size>()
        every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
        every { f.white.resize(any()) } answers { sizes += firstArg<Size>(); f.scaledWhite }
        assertThat(f.reader.findLevelPrefix(f.bounds)).isNull()
        assertThat(sizes).isEqualTo(
            (30 downTo 16).map { Size(it, 24) } +
                listOf(0.80, 0.85, 0.90, 0.95, 1.05, 1.10).map { Size(31, 24) * it }
        )
    }

    @Test
    fun `the best scoring squeeze width wins at the same place in either order`() {
        for ((wideScore, narrowScore) in listOf(0.80 to 0.90, 0.90 to 0.80)) {
            val f = Fixture()
            val wide = mockk<Pattern>(relaxed = true)
            val narrow = mockk<Pattern>(relaxed = true)
            val wideMatch = Match(Region(1300, 680, 52, 48), wideScore)
            val narrowMatch = Match(Region(1302, 680, 48, 48), narrowScore)
            every { with(f.api) { f.search.findAll(f.white, any()) } } returns emptyList()
            every { f.white.resize(any()) } answers {
                when (firstArg<Size>()) {
                    Size(26, 24) -> wide
                    Size(24, 24) -> narrow
                    else -> f.scaledWhite
                }
            }
            every { with(f.api) { f.search.findAll(wide, any()) } } returns listOf(wideMatch)
            every { with(f.api) { f.search.findAll(narrow, any()) } } returns listOf(narrowMatch)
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
}
