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
 * Answers only what the Rust skill level engine can answer: per crop kind a queue of levels in the crop's range
 * (a current 0 included) with their text, reader refusals with a reason, or an engine error. As in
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
        if (answer.field == EngineSkillField.Unknown(EngineSkillUnknownReason.EngineError) && answer.detail != NOT_GRAY) {
            why = "the engine failed in a read and is not used again in this run: ${answer.detail}"
        }
        return answer
    }

    companion object {
        fun level(kind: SkillLevelCrop, value: Int): EngineSkillLevel {
            val text = if (kind == SkillLevelCrop.SkillPanel) "Lv.$value/10" else "$value"
            return EngineSkillLevel(EngineSkillField.Level(value), text, 0.99f, 0.995f, 900.microseconds, 800.microseconds)
        }

        fun refused(reason: EngineSkillUnknownReason, text: String) = EngineSkillLevel(
            EngineSkillField.Unknown(reason), text,
            if (text.isEmpty()) null else 0.8f, if (text.isEmpty()) null else 0.6f, 900.microseconds, 800.microseconds,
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

        /** What the reader can refuse with, each with a text it can come with. */
        val REFUSALS = listOf(
            refused(EngineSkillUnknownReason.Blank, ""),
            refused(EngineSkillUnknownReason.LowConfidence, "9"),
            refused(EngineSkillUnknownReason.Format, "7叶"),
            refused(EngineSkillUnknownReason.Range, "11"),
            refused(EngineSkillUnknownReason.CropSize, ""),
        )
    }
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
