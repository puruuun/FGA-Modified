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
 * Answers only what the Rust bond engine can answer: per crop kind a queue of gains or levels (a gain's sides not
 * negative, a level in 2..99) with their text, reader refusals with a reason, or an engine error. A gain crop's text
 * has only the characters of its profile and a level's only digits; a refusal carries a digit confidence only when
 * it is a `LowConfidence` of a digit, which is also the only refusal whose text confidence is below the floor. As in
 * `RustSupportScoreEngine`, a crop without gray pixels ([cropError]) is an engine error for that crop only and the
 * engine stays usable; any other engine error (an error reply, a malformed reply, a library throw) ends it for the
 * rest of the run.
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
        val field = answer.field
        if (field !is EngineBondField.Unknown || field.reason != EngineBondUnknownReason.EngineError) {
            val characters = if (kind == BondCrop.Gain) GAIN_CHARACTERS else LEVEL_CHARACTERS
            check(answer.text.all { it in characters }) { "a $kind crop is read with '$characters' only: '${answer.text}'" }
        }
        when (field) {
            is EngineBondField.Gain -> {
                check(kind == BondCrop.Gain && field.base >= 0 && field.bonus >= 0) { "a $kind crop never reads $field" }
                check(parseGain(answer.text) == field.base to field.bonus) { "the text '${answer.text}' is not the gain $field" }
            }
            is EngineBondField.Level -> {
                // `level()` refuses a level outside 2..99 too; this catches an `EngineBond` built by hand.
                check(kind == BondCrop.Level && field.level in LEVELS) { "a $kind crop never reads $field" }
                check(answer.text == field.level.toString()) { "the text '${answer.text}' is not the level $field" }
            }
            is EngineBondField.Unknown -> if (field.reason != EngineBondUnknownReason.EngineError) {
                // The rules run in a fixed order, so what got past the text confidence has at least the floor.
                val digits = answer.digitConfidence != null
                val confidence = answer.confidence
                check(confidence != null && confidence.isFinite()) { "a refusal after a read has a text confidence" }
                val message = "a $kind refusal ${field.reason} with text confidence $confidence and digit confidence " +
                    "${answer.digitConfidence} is not one the reader gives"
                val pastTextFloor = field.reason == EngineBondUnknownReason.Format ||
                    field.reason == EngineBondUnknownReason.Range ||
                    // A level's left cut is checked before the text confidence, a gain's truncation after it.
                    (field.reason == EngineBondUnknownReason.Truncated && kind == BondCrop.Gain)
                when {
                    pastTextFloor -> check(confidence >= TEXT_FLOOR && !digits) { message }
                    field.reason == EngineBondUnknownReason.LowConfidence && answer.text.isNotEmpty() -> {
                        // A one-digit level below the text floor is decided again with its digit's share as the text
                        // confidence; passing that and failing the digit rule keeps the second pass's digit confidence.
                        val oneDigitLevel = kind == BondCrop.Level && answer.text.length == 1
                        check(if (confidence >= TEXT_FLOOR) digits else !digits || oneDigitLevel) { message }
                    }
                    else -> check(!digits) { message }
                }
            }
        }
        if (answer.field == EngineBondField.Unknown(EngineBondUnknownReason.EngineError) && answer.detail != NOT_GRAY) {
            why = "the engine failed in a read and is not used again in this run: ${answer.detail}"
        }
        return answer
    }

    companion object {
        /** The sides of a gain text as the reader's grammar allows, `+base(+bonus)` with thousands separators. */
        private val GAIN_TEXT = Regex("""\+?([0-9]+(?:,[0-9]{3})*)\(\+?([0-9]+(?:,[0-9]{3})*)\)""")

        fun parseGain(text: String): Pair<Int, Int>? {
            val match = GAIN_TEXT.matchEntire(text.filterNot { it.isWhitespace() }) ?: return null
            val (base, bonus) = match.destructured
            return (base.replace(",", "").toIntOrNull() ?: return null) to (bonus.replace(",", "").toIntOrNull() ?: return null)
        }

        /** `DEFAULT_MIN_TEXT_CONFIDENCE` of the Rust reader. */
        const val TEXT_FLOOR = 0.9f
        const val GAIN_CHARACTERS = "+(),0123456789 "
        const val LEVEL_CHARACTERS = "0123456789"
        val LEVELS = 2..99

        /** The detail `RustSupportScoreEngine` gives a crop without gray pixels. */
        const val NOT_GRAY = "the bond crop is not a grayscale image"

        fun gain(base: Int, bonus: Int, text: String = "+$base(+$bonus)") =
            EngineBond(EngineBondField.Gain(base, bonus), text, 0.99f, 0.98f, 900.microseconds, 800.microseconds)

        fun level(level: Int): EngineBond {
            require(level in LEVELS) { "a level crop never reads $level" }
            return EngineBond(EngineBondField.Level(level), "$level", 0.99f, 0.98f, 900.microseconds, 800.microseconds)
        }

        fun refused(
            reason: EngineBondUnknownReason,
            text: String,
            confidence: Float = if (text.isEmpty()) 0.0f else 0.95f,
            digitConfidence: Float? = if (reason == EngineBondUnknownReason.LowConfidence && text.isNotEmpty()) 0.6f else null,
        ) = EngineBond(
            EngineBondField.Unknown(reason), text, confidence, digitConfidence, 900.microseconds, 800.microseconds,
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
            refused(EngineBondUnknownReason.Truncated, "830(+2,708)"),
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
