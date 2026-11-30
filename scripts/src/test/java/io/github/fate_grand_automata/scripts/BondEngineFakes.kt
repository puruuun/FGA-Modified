package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.modules.BondCrop
import io.github.fate_grand_automata.scripts.modules.BondEngine
import io.github.fate_grand_automata.scripts.modules.EngineBond
import io.github.fate_grand_automata.scripts.modules.EngineBondField
import io.github.fate_grand_automata.scripts.modules.EngineBondUnknownReason
import io.github.lib_automata.Match
import io.github.lib_automata.OcrService
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/**
 * Answers only what the Rust bond engine can answer: per crop kind a queue of gains or levels with their text,
 * reader refusals with a reason, or an engine error. As in `RustSupportScoreEngine`, a crop without gray pixels
 * ([cropError]) is an engine error for that crop only and the engine stays usable; any other engine error (an error
 * reply, a malformed reply, a library throw) ends it for the rest of the run.
 */
internal class FakeBondEngine(
    answers: Map<BondCrop, List<EngineBond>> = emptyMap(),
    private var why: String? = null,
) : BondEngine {
    private val queues = answers.mapValues { ArrayDeque(it.value) }
    val reads = mutableListOf<BondCrop>()

    override val unavailableReason: String? get() = why
    override val loadTime: Duration? = null

    override fun readBond(crop: Pattern, kind: BondCrop): EngineBond {
        check(why == null) { "read while unavailable" }
        reads += kind
        val answer = queues[kind]?.removeFirstOrNull() ?: error("no scripted answer for $kind")
        if (answer.field == EngineBondField.Unknown(EngineBondUnknownReason.EngineError) && answer.detail != NOT_GRAY) {
            why = "the engine failed in a read and is not used again in this run: ${answer.detail}"
        }
        return answer
    }

    companion object {
        /** The detail `RustSupportScoreEngine` gives a crop without gray pixels. */
        const val NOT_GRAY = "the bond crop is not a grayscale image"

        fun gain(base: Int, bonus: Int, text: String = "+$base(+$bonus)") =
            EngineBond(EngineBondField.Gain(base, bonus), text, 0.99f, 0.98f, 900.microseconds, 800.microseconds)

        fun level(level: Int) =
            EngineBond(EngineBondField.Level(level), "$level", 0.99f, 0.98f, 900.microseconds, 800.microseconds)

        fun refused(reason: EngineBondUnknownReason, text: String) = EngineBond(
            EngineBondField.Unknown(reason), text,
            if (text.isEmpty()) null else 0.8f, if (text.isEmpty()) null else 0.6f, 900.microseconds, 800.microseconds,
        )

        fun engineError(detail: String) = EngineBond.unknown(EngineBondUnknownReason.EngineError, detail)

        fun cropError() = EngineBond.unknown(EngineBondUnknownReason.EngineError, NOT_GRAY)

        /** What the reader can refuse with, each with a text it can come with. */
        val REFUSALS = listOf(
            refused(EngineBondUnknownReason.Blank, ""),
            refused(EngineBondUnknownReason.LowConfidence, "+25(+6)"),
            refused(EngineBondUnknownReason.Format, "+25(+6"),
            refused(EngineBondUnknownReason.Range, "+2147483648(+1)"),
            refused(EngineBondUnknownReason.CropSize, ""),
        )

        /** The run-ending errors: an error reply of the library, a reply the wire refuses, a throw of the library. */
        val RUN_ENDING_ERRORS = listOf(
            engineError("panic: boom"),
            engineError("malformed engine reply: magic 0"),
            engineError("UnsatisfiedLinkError: readBond"),
        )
    }
}

/**
 * A KR api whose bond screen shows a result frame (or the level-up popup) with fixed regions, MAX on the columns
 * in [max], and Tesseract answering [tesseract] for every gain profile and [tesseractLevel] for every level profile.
 */
internal class BondReaderFixture(
    val max: Set<Int> = emptySet(),
    var tesseract: String = "+815(+590)",
    var tesseractLevel: String = "7",
    popup: Boolean = false,
    /** The level crop's gray pixels; all dark by default, which leaves the digit-width rule undecided. */
    levelPixels: ByteArray = ByteArray(90 * 55),
) {
    val api = mockk<IFgoAutomataApi>(relaxed = true)
    val ocr = mockk<OcrService>()
    val gainText = (0..4).map { Region(100 + it * 450, 976, 430, 76) }
    val gain = (0..4).map { Region(100 + it * 450, 976, 430, 92) }
    val levelRegion = Region(2000, 700, 180, 110)
    val crops = (0..4).map { mockk<Pattern>(relaxed = true).also { p -> every { p.width } returns 215; every { p.height } returns 38 } }
    val levelCrop = mockk<Pattern>(relaxed = true).also {
        every { it.width } returns 90
        every { it.height } returns 55
        every { it.grayPixels() } returns levelPixels
    }
    val ocrCalls = mutableListOf<Pattern>()

    init {
        val resultTitle = Region(1, 1, 1, 1)
        val popupTitle = Region(2, 2, 2, 2)
        val popupArrow = Region(3, 3, 3, 3)
        val arrow = Region(1800, 724, 100, 60)
        val template = mockk<Pattern>(relaxed = true).also { every { it.width } returns 40; every { it.height } returns 20 }
        every { api.images[any(), any()] } returns template
        every { api.prefs.gameServer } returns GameServer.Kr
        every { api.useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
        every { api.locations.bond.resultTitle } returns resultTitle
        every { api.locations.bond.popupTitle } returns popupTitle
        every { api.locations.bond.popupArrow } returns popupArrow
        every { api.locations.bond.reachedLevel(arrow) } returns levelRegion
        for (i in 0..4) {
            every { api.locations.bond.gainText(i) } returns gainText[i]
            every { api.locations.bond.gain(i) } returns gain[i]
            every { api.locations.bond.levelUpMarker(i) } returns Region(10 + i, 10, 1, 1)
            every { with(api) { gainText[i].getPattern("bond_text") } } returns crops[i]
        }
        every { with(api) { levelRegion.getPattern("bond_text") } } returns levelCrop
        every { with(api) { any<Region>().findAll(any(), any()) } } returns emptyList()
        if (popup) {
            every { with(api) { popupTitle.findAll(any(), any()) } } returns listOf(Match(popupTitle, 0.99))
            every { with(api) { popupArrow.findAll(any(), any()) } } returns listOf(Match(arrow, 0.99))
        } else {
            every { with(api) { resultTitle.findAll(any(), any()) } } returns listOf(Match(resultTitle, 0.99))
        }
        for (i in max) every { with(api) { gain[i].findAll(any(), any()) } } returns listOf(Match(gain[i], 0.99))
        every { ocr.detectTextLine(any(), any()) } answers {
            val pattern = firstArg<Pattern>()
            ocrCalls += pattern
            OcrText(if (pattern === levelCrop) tesseractLevel else tesseract, 95)
        }
    }
}

/** A 90x55 level crop whose bright digits span [width] columns over 36 rows, as the digit-width rule measures them. */
internal fun levelCropPixels(width: Int): ByteArray = ByteArray(90 * 55).also { pixels ->
    for (y in 10 until 46) for (x in 20 until 20 + width) pixels[y * 90 + x] = 200.toByte()
}
