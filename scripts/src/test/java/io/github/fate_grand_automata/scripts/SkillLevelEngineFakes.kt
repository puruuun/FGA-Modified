package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.SkillLevelLocations
import io.github.fate_grand_automata.scripts.modules.EngineSkillField
import io.github.fate_grand_automata.scripts.modules.EngineSkillLevel
import io.github.fate_grand_automata.scripts.modules.EngineSkillUnknownReason
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import io.github.fate_grand_automata.scripts.modules.SkillLevelEngine
import io.github.fate_grand_automata.scripts.modules.SkillLevelMode
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/**
 * Answers only what the Rust skill level engine can answer (`native/fga-sensing/src/readers/skill_level.rs`): per
 * crop kind a queue of levels in the crop's range (a current 0 included) with their text, reader refusals that
 * the kind can have, or an engine error. A dialog crop is read with the digit set, so its text is digits only; a
 * panel never refuses as `Range`; only a refusal for the digit confidence carries one. As in
 * `RustSupportScoreEngine`, a crop without gray pixels ([cropError]) is an engine error for that crop only and the
 * engine stays usable; any other engine error (an error reply, a malformed reply, a library throw) ends it for the
 * rest of the run.
 */
internal class FakeSkillEngine(
    answers: Map<SkillLevelCrop, List<EngineSkillLevel>> = emptyMap(),
    private var why: String? = null,
) : SkillLevelEngine {
    private val queues = answers.mapValues { ArrayDeque(it.value) }
    val reads = mutableListOf<SkillLevelCrop>()

    override val unavailableReason: String? get() = why
    override val loadTime: Duration? = null

    override fun readSkillLevel(crop: Pattern, kind: SkillLevelCrop): EngineSkillLevel {
        check(why == null) { "read while unavailable" }
        reads += kind
        val answer = queues[kind]?.removeFirstOrNull() ?: error("no scripted answer for $kind")
        val field = answer.field
        if (field is EngineSkillField.Unknown && field.reason != EngineSkillUnknownReason.EngineError) {
            check(kind != SkillLevelCrop.SkillPanel || field.reason != EngineSkillUnknownReason.Range) { "a panel is never refused as Range" }
            check(kind == SkillLevelCrop.SkillPanel || answer.text.all { it in '0'..'9' }) { "a dialog crop reads digits only: '${answer.text}'" }
            if (kind == SkillLevelCrop.SkillPanel && field.reason in PANEL_TEXT_RULES) {
                // `level_of` checks a panel's text confidence first: below the floor it is LowConfidence without a
                // digit confidence, and every other refusal got past it.
                val textRefused = field.reason == EngineSkillUnknownReason.LowConfidence && answer.digitConfidence == null
                val confidence = checkNotNull(answer.confidence) { "a panel refusal after a read has a text confidence" }
                check(textRefused == (confidence < PANEL_TEXT_FLOOR)) {
                    "a panel refusal ${field.reason} with text confidence $confidence and digit confidence ${answer.digitConfidence} is not one the reader gives"
                }
            }
        }
        if (answer.field == EngineSkillField.Unknown(EngineSkillUnknownReason.EngineError) && answer.detail != NOT_GRAY) {
            why = "the engine failed in a read and is not used again in this run: ${answer.detail}"
        }
        return answer
    }

    companion object {
        /** `DEFAULT_MIN_PANEL_CONFIDENCE` of the Rust reader. */
        const val PANEL_TEXT_FLOOR = 0.85f

        private val PANEL_TEXT_RULES = setOf(
            EngineSkillUnknownReason.LowConfidence, EngineSkillUnknownReason.Format, EngineSkillUnknownReason.Range,
        )

        /** The levels `Crop::levels` of the Rust reader accepts per kind. */
        fun levelsOf(kind: SkillLevelCrop): IntRange = when (kind) {
            SkillLevelCrop.SkillCurrent, SkillLevelCrop.AppendCurrent -> 0..9
            SkillLevelCrop.SkillNext, SkillLevelCrop.AppendNext, SkillLevelCrop.SkillPanel -> 1..10
        }

        fun level(kind: SkillLevelCrop, value: Int): EngineSkillLevel {
            require(value in levelsOf(kind)) { "$kind never reads $value" }
            val text = if (kind == SkillLevelCrop.SkillPanel) "Lv.$value/10" else "$value"
            return EngineSkillLevel(EngineSkillField.Level(value), text, 0.99f, 0.995f, 900.microseconds, 800.microseconds)
        }

        /**
         * A reader refusal. An empty text has confidence 0.0 (never null); only a refusal for the digit confidence
         * carries one (`LowConfidence` with a text; a panel refused for its text confidence has none).
         */
        fun refused(
            reason: EngineSkillUnknownReason,
            text: String,
            confidence: Float = if (text.isEmpty()) 0.0f else 0.9f,
            digitConfidence: Float? = if (reason == EngineSkillUnknownReason.LowConfidence && text.isNotEmpty()) 0.6f else null,
        ) = EngineSkillLevel(
            EngineSkillField.Unknown(reason), text, confidence, digitConfidence, 900.microseconds, 800.microseconds,
        )

        /** The detail `RustSupportScoreEngine` gives a crop without gray pixels. */
        const val NOT_GRAY = "the skill level crop is not a grayscale image"

        fun engineError(detail: String = "panic: boom") = EngineSkillLevel.unknown(EngineSkillUnknownReason.EngineError, detail)

        /** The run-ending errors: an error reply of the library, a reply the wire refuses, a throw of the library. */
        val RUN_ENDING_ERRORS = listOf(
            engineError("panic: boom"),
            engineError("malformed engine reply: magic 0"),
            engineError("UnsatisfiedLinkError: readSkillLevel"),
        )

        fun cropError() = EngineSkillLevel.unknown(EngineSkillUnknownReason.EngineError, NOT_GRAY)

        /** What a dialog crop can be refused with, each with a text it can come with (digits only). */
        val REFUSALS = listOf(
            refused(EngineSkillUnknownReason.Blank, ""),
            refused(EngineSkillUnknownReason.LowConfidence, "9"),
            refused(EngineSkillUnknownReason.Format, "05"),
            refused(EngineSkillUnknownReason.Range, "11"),
            refused(EngineSkillUnknownReason.CropSize, ""),
        )

        /** What the skill panel crop can be refused with: its grammar leaves no `Range`. */
        val PANEL_REFUSALS = listOf(
            refused(EngineSkillUnknownReason.Blank, ""),
            refused(EngineSkillUnknownReason.LowConfidence, "Lv.9/10", confidence = 0.7f, digitConfidence = null),
            refused(EngineSkillUnknownReason.LowConfidence, "Lv.9/10", confidence = 0.9f, digitConfidence = 0.6f),
            refused(EngineSkillUnknownReason.Format, "Lv.0/10"),
            refused(EngineSkillUnknownReason.CropSize, ""),
        )
    }
}

/** An engine that is up and reads nothing: every crop is refused as blank, so the reader falls to its own path. */
internal object RefusingSkillEngine : SkillLevelEngine {
    override val unavailableReason: String? = null
    override val loadTime: Duration? = null
    override fun readSkillLevel(crop: Pattern, kind: SkillLevelCrop): EngineSkillLevel =
        FakeSkillEngine.refused(EngineSkillUnknownReason.Blank, "")
}

/** A KR skill-mode api and locations whose regions are fixed, with snapshots that just run their block. */
internal class SkillReaderFixture {
    val api = mockk<IFgoAutomataApi>(relaxed = true)
    val loc = mockk<SkillLevelLocations>(relaxed = true)
    val current = Region(1, 2, 104, 120)
    val next = Region(5, 6, 164, 120)
    val panel = Region(9, 10, 290, 68)

    init {
        every { api.prefs.gameServer } returns GameServer.Kr
        every { api.useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
        every { loc.currentLevel(SkillLevelMode.Skill) } returns current
        every { loc.nextLevel(SkillLevelMode.Skill) } returns next
        every { loc.panelLevel(SkillLevelMode.Skill, any()) } returns panel
    }
}
