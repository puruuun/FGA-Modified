package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.supportSelection.EngineNpField
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpLevel
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpUnknownReason
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelEngine
import io.github.lib_automata.Pattern
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

/**
 * Answers in the shapes `RustSupportScoreEngine.readNpLevel` gives: a level with its `Lv.N` text, a refusal of the
 * reader with a reason (blank and crop size with no text), an engine error with a detail, and `Unavailable` after a
 * failed load, a close or an engine error.
 */
object NpAnswers {
    fun level(level: Int) = EngineNpLevel(
        field = EngineNpField.Level(level),
        text = "Lv.$level",
        confidence = 0.97f,
        digitConfidence = 0.999f,
        duration = 900.microseconds,
        engineTime = 800.microseconds,
    )

    fun refused(reason: EngineNpUnknownReason, text: String = REFUSAL_TEXT.getValue(reason)) = EngineNpLevel(
        field = EngineNpField.Unknown(reason),
        text = text,
        confidence = if (text.isEmpty()) null else 0.9f,
        digitConfidence = if (text.isEmpty()) null else 0.6f,
        duration = 900.microseconds,
        engineTime = 800.microseconds,
    )

    fun engineError(detail: String = "panic: boom") = EngineNpLevel.unknown(EngineNpUnknownReason.EngineError, detail)

    /** What the Rust reader can refuse with, each with a text it can come with. */
    private val REFUSAL_TEXT = mapOf(
        EngineNpUnknownReason.Blank to "",
        EngineNpUnknownReason.LowConfidence to "Lv.5",
        EngineNpUnknownReason.Format to "Lo.1",
        EngineNpUnknownReason.Range to "Lv.6",
        EngineNpUnknownReason.CropSize to "",
    )

    val REFUSALS = REFUSAL_TEXT.keys.map { refused(it) }
}

/**
 * An NP level engine a test scripts: [answers] in order, then [otherwise] for every further read. As the real engine,
 * an engine error ends it for the run: from then on it is unavailable with the reason `RustSupportScoreEngine` gives.
 */
class FakeNpEngine(
    answers: List<EngineNpLevel> = emptyList(),
    var why: String? = null,
    private val otherwise: EngineNpLevel? = null,
) : SupportNpLevelEngine {
    private val queue = ArrayDeque(answers)
    val reads = mutableListOf<Pattern>()

    override val unavailableReason: String? get() = why
    override val loadTime: Duration? = null

    override fun readNpLevel(suffix: Pattern): EngineNpLevel {
        reads += suffix
        why?.let { return EngineNpLevel.unknown(EngineNpUnknownReason.Unavailable, it) }
        val answer = queue.removeFirstOrNull() ?: checkNotNull(otherwise) { "no answer scripted" }
        if (answer.field == EngineNpField.Unknown(EngineNpUnknownReason.EngineError)) {
            why = "the engine failed in a read and is not used again in this run: ${answer.detail}"
        }
        return answer
    }
}
