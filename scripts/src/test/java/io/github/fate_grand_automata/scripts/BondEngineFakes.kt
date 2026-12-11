package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.modules.BondCrop
import io.github.fate_grand_automata.scripts.modules.BondEngine
import io.github.fate_grand_automata.scripts.modules.EngineBond
import io.github.fate_grand_automata.scripts.modules.EngineBondField
import io.github.fate_grand_automata.scripts.modules.EngineBondUnknownReason
import io.github.lib_automata.Match
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

internal class FakeBondEngine(answers: Map<BondCrop, List<EngineBond>> = emptyMap(), private var why: String? = null) :
    BondEngine {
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
            check(
                answer.text.all {
                    it in characters
                },
            ) { "a $kind crop is read with '$characters' only: '${answer.text}'" }
        }
        when (field) {
            is EngineBondField.Gain -> {
                check(kind == BondCrop.Gain && field.base >= 0 && field.bonus >= 0) {
                    "a $kind crop never reads $field"
                }
                check(parseGain(answer.text) == field.base to field.bonus) {
                    "the text '${answer.text}' is not the gain $field"
                }
            }

            is EngineBondField.Level -> {
                check(kind == BondCrop.Level && field.level in LEVELS) { "a $kind crop never reads $field" }
                check(answer.text == field.level.toString()) { "the text '${answer.text}' is not the level $field" }
            }

            is EngineBondField.Unknown -> if (field.reason == EngineBondUnknownReason.CropSize) {
                check(answer.text.isEmpty() && answer.confidence == null && answer.digitConfidence == null) {
                    "a crop_size refusal has no text and no confidence"
                }
            } else if (field.reason != EngineBondUnknownReason.EngineError) {
                val digits = answer.digitConfidence != null
                val confidence = answer.confidence
                check(confidence != null && confidence.isFinite()) { "a refusal after a read has a text confidence" }
                val message = "a $kind refusal ${field.reason} with text confidence $confidence and digit confidence " +
                    "${answer.digitConfidence} is not one the reader gives"
                val pastTextFloor = field.reason == EngineBondUnknownReason.Format ||
                    field.reason == EngineBondUnknownReason.Range ||
                    (field.reason == EngineBondUnknownReason.Truncated && kind == BondCrop.Gain)
                when {
                    pastTextFloor -> check(confidence >= TEXT_FLOOR && !digits) { message }

                    field.reason == EngineBondUnknownReason.LowConfidence && answer.text.isNotEmpty() -> {
                        val oneDigitLevel = kind == BondCrop.Level && answer.text.length == 1
                        check(if (confidence >= TEXT_FLOOR) digits else !digits || oneDigitLevel) { message }
                    }

                    else -> check(!digits) { message }
                }
            }
        }
        if (answer.field == EngineBondField.Unknown(EngineBondUnknownReason.EngineError) && answer.detail != NOT_GRAY) {
            why = reasonAfterEngineError(answer.detail)
        }
        return answer
    }

    companion object {
        private val GAIN_TEXT = Regex("""\+?([0-9]+(?:,[0-9]{3})*)\(\+?([0-9]+(?:,[0-9]{3})*)\)""")

        fun parseGain(text: String): Pair<Int, Int>? {
            val match = GAIN_TEXT.matchEntire(text.filterNot { it.isWhitespace() }) ?: return null
            val (base, bonus) = match.destructured
            return (base.replace(",", "").toIntOrNull() ?: return null) to
                (bonus.replace(",", "").toIntOrNull() ?: return null)
        }

        const val TEXT_FLOOR = 0.9f
        const val GAIN_CHARACTERS = "+(),0123456789 "
        const val LEVEL_CHARACTERS = "0123456789"
        val LEVELS = 2..99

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
            confidence: Float? = when {
                reason == EngineBondUnknownReason.CropSize -> null
                text.isEmpty() -> 0.0f
                else -> 0.95f
            },
            digitConfidence: Float? = if (reason == EngineBondUnknownReason.LowConfidence &&
                text.isNotEmpty()
            ) {
                0.6f
            } else {
                null
            },
        ) = EngineBond(
            EngineBondField.Unknown(reason),
            text,
            confidence,
            digitConfidence,
            900.microseconds,
            800.microseconds,
        )

        fun engineError(detail: String) = EngineBond.unknown(EngineBondUnknownReason.EngineError, detail)

        fun cropError() = EngineBond.unknown(EngineBondUnknownReason.EngineError, NOT_GRAY)

        val REFUSALS = listOf(
            refused(EngineBondUnknownReason.Blank, ""),
            refused(EngineBondUnknownReason.LowConfidence, "+25(+6)"),
            refused(EngineBondUnknownReason.Format, "+25(+6"),
            refused(EngineBondUnknownReason.Range, "+2147483648(+1)"),
            refused(EngineBondUnknownReason.CropSize, ""),
            refused(EngineBondUnknownReason.Truncated, "830(+2,708)"),
        )

        val RUN_ENDING_ERRORS = listOf(
            engineError("panic: boom"),
            engineError("malformed engine reply: magic 0"),
            engineError("UnsatisfiedLinkError: readBond"),
        )
    }
}

internal class BondReaderFixture(
    val max: Set<Int> = emptySet(),
    popup: Boolean = false,
    levelPixels: ByteArray = ByteArray(90 * 55),
) {
    val api = mockk<IFgoAutomataApi>(relaxed = true)
    val gainText = (0..4).map { Region(100 + it * 450, 976, 430, 76) }
    val gain = (0..4).map { Region(100 + it * 450, 976, 430, 92) }
    val levelRegion = Region(2000, 700, 180, 110)
    val crops = (0..4).map {
        mockk<Pattern>(relaxed = true).also { p ->
            every { p.width } returns 215
            every {
                p.height
            } returns 38
        }
    }
    val levelCrop = mockk<Pattern>(relaxed = true).also {
        every { it.width } returns 90
        every { it.height } returns 55
        every { it.grayPixels() } returns levelPixels
    }

    init {
        val resultTitle = Region(1, 1, 1, 1)
        val popupArrow = Region(3, 3, 3, 3)
        val arrow = Region(1800, 724, 100, 60)
        val template = mockk<Pattern>(relaxed = true).also {
            every { it.width } returns 40
            every { it.height } returns
                20
        }
        every { api.images[any(), any()] } returns template
        every { api.prefs.gameServer } returns GameServer.Kr
        every { api.useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
        every { api.locations.bond.resultTitle } returns resultTitle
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
            every { with(api) { popupArrow.findAll(any(), any()) } } returns listOf(Match(arrow, 0.99))
        } else {
            every { with(api) { resultTitle.findAll(any(), any()) } } returns listOf(Match(resultTitle, 0.99))
        }
        for (i in max) every { with(api) { gain[i].findAll(any(), any()) } } returns listOf(Match(gain[i], 0.99))
    }
}

internal fun levelCropPixels(width: Int): ByteArray = ByteArray(90 * 55).also { pixels ->
    for (y in 10 until 46) for (x in 20 until 20 + width) pixels[y * 90 + x] = 200.toByte()
}
