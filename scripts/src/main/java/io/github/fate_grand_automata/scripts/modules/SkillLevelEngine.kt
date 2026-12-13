package io.github.fate_grand_automata.scripts.modules

import io.github.lib_automata.Pattern
import kotlin.time.Duration

/**
 * The crops the Rust skill level reader reads (native/fga-sensing `readers::skill_level::Crop`),
 * with the code the engine's request names them by (`skill_crop` in wire-codes.txt). Each is cut
 * by [io.github.fate_grand_automata.scripts.locations.SkillLevelLocations] at one size, listed in
 * native/fga-sensing/src/readers/skill_level/crop-size.txt. The append panel is not among them: it
 * is read by [PanelAppendMatcher], without OCR.
 */
enum class SkillLevelCrop(val code: Int) {
    SkillCurrent(0),
    SkillNext(1),
    AppendCurrent(2),
    AppendNext(3),
    SkillPanel(4),
    ;

    companion object {
        fun current(mode: SkillLevelMode) = if (mode == SkillLevelMode.Append) AppendCurrent else SkillCurrent
        fun next(mode: SkillLevelMode) = if (mode == SkillLevelMode.Append) AppendNext else SkillNext
    }
}

/**
 * The Rust reader of the skill level crops. [SkillLevelDigits] and [SkillLevelPanelReader] read
 * every crop with it alone (issue #811 step 3c): a crop it gives no level for is unread, and the
 * flow never confirms on a level no read determined. It is the support-score engine's loaded
 * model: the Rust implementation is the same object as the run's support score engine, so it
 * loads, fails and closes with it. Builds without the engine bind [NoSkillLevelEngine].
 *
 * None of its members throws, short of errors that leave the virtual machine unusable. The first
 * [unavailableReason] or [readSkillLevel] loads the engine, so neither may run on the main thread.
 */
interface SkillLevelEngine {
    /** Why the engine cannot read, or null when it can. Loads the engine the first time. */
    val unavailableReason: String?

    /** How long the first load took, null before it ran. For the log. */
    val loadTime: Duration?

    /** [crop] is the gray 720p crop of [kind], as the app cuts it. */
    fun readSkillLevel(crop: Pattern, kind: SkillLevelCrop): EngineSkillLevel
}

/** The binding of every build that has no engine. */
object NoSkillLevelEngine : SkillLevelEngine {
    private const val REASON = "this build has no skill level engine"

    override val unavailableReason = REASON
    override val loadTime: Duration? = null

    override fun readSkillLevel(crop: Pattern, kind: SkillLevelCrop) =
        EngineSkillLevel.unknown(EngineSkillUnknownReason.Unavailable, REASON)
}

/** Why the engine gave no level. The first five are the reader's own; the last two are the binding's. */
enum class EngineSkillUnknownReason {
    Blank,
    LowConfidence,
    Format,
    Range,
    CropSize,

    /** The engine answered something malformed, or failed while reading. */
    EngineError,

    /** No engine: not in this build, not packaged, its model missing, or it did not load. */
    Unavailable,
}

/** A level or the reason there is none; there is no number that stands for "unknown". A current level of 0 is a level. */
sealed interface EngineSkillField {
    data class Level(val level: Int) : EngineSkillField
    data class Unknown(val reason: EngineSkillUnknownReason) : EngineSkillField

    val levelOrNull: Int? get() = (this as? Level)?.level
}

/**
 * One read. [text], the confidences, [engineTime] and [detail] are for the log only. [duration]
 * is the whole call as the caller saw it; [engineTime] is the engine's own reading time, null when
 * the engine did not read. [digitConfidence] is the weakest level digit's.
 */
data class EngineSkillLevel(
    val field: EngineSkillField,
    val text: String,
    val confidence: Float?,
    val digitConfidence: Float?,
    val duration: Duration,
    val engineTime: Duration? = null,
    /** For an [EngineSkillUnknownReason.EngineError] or [EngineSkillUnknownReason.Unavailable] read: what went wrong. */
    val detail: String? = null,
    /** The weakest level digit's confidence among the digit classes (native/fga-sensing `readers::among_digits`), for the log. */
    val digitConfidenceAmongDigits: Float? = null,
    /**
     * The engine accepted the value by the among-digits rule after its digit floor refused it (the floors alone accepted it
     * when false). For the log only: the value is the engine's answer either way.
     */
    val acceptedAmongDigits: Boolean = false,
) {
    companion object {
        fun unknown(reason: EngineSkillUnknownReason, detail: String?, duration: Duration = Duration.ZERO) =
            EngineSkillLevel(
                field = EngineSkillField.Unknown(reason),
                text = "",
                confidence = null,
                digitConfidence = null,
                duration = duration,
                detail = detail,
            )
    }
}
