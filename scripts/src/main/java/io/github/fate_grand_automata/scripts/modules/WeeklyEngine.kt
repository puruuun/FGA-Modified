package io.github.fate_grand_automata.scripts.modules

import io.github.lib_automata.Pattern
import kotlin.time.Duration

/**
 * The crops the Rust weekly route reader reads (native/fga-sensing `readers::weekly::Crop`), with the code the
 * engine's request names them by (`weekly_crop` in wire-codes.txt), sized as
 * native/fga-sensing/src/readers/weekly/crop-size.txt lists them.
 */
enum class WeeklyCrop(val code: Int) {
    /** A free quest panel's AP, `QuestPanelAnchor.ap`. */
    PanelAp(0),

    /** A Chaldea Gate vault panel's AP, `WeeklyVaultAnchor.ap`. */
    VaultAp(1),

    /** A JP free quest panel's name: the ink bounds inside `QuestPanelAnchor.name`. */
    Name(2),

    /** The JP enlarged spot ribbon: the ink bounds inside `QuestPanelLocations.enlargedSpotName`. */
    Spot(3),

    /** A KR free quest panel's name, cut as [Name]; read by the Korean recogniser (issue #795). */
    KrName(4),

    /** The KR enlarged spot ribbon, cut as [Spot]; read by the Korean recogniser. */
    KrSpot(5),

    /** A JP vault panel's name: the ink bounds inside `WeeklyVaultAnchor.name`. Log-only evidence. */
    VaultName(6),

    /** A KR vault panel's name, cut as [VaultName]; read by the Korean recogniser. */
    KrVaultName(7),
    ;

    /** Read by the Korean recogniser, which the engine loads only for these (Rust `Crop::is_korean`). */
    val isKorean: Boolean get() = this == KrName || this == KrSpot || this == KrVaultName
}

/**
 * The Rust reader of the weekly route's quest list, the only reader of its crops: [QuestPanelReader] and
 * [WeeklyVaultReader] give it each AP crop, the vault name, and on JP and KR the quest name and the spot ribbon
 * (issue #811). An AP comes back decided; a name or spot comes back as text, which
 * [QuestPanelMatch.engineCatalogueMatch] maps onto the catalogue. A plain refusal of one read gives no value, and the
 * route's verdicts treat it as an unread value (nothing is tapped on it). It is the support-score engine's loaded
 * model: the Rust implementation is the same object as the run's support score engine, so it loads, fails and closes
 * with it. Builds without the engine bind [NoWeeklyEngine], and the route does not run on them.
 *
 * The KR kinds ([WeeklyCrop.isKorean]) need a second model, the Korean recogniser (issue #795): the engine loads it at
 * the first [unavailableReason] or [readWeekly] of such a kind, keeps it until [endRoute], and never loads it for any
 * other kind. When it cannot load, those kinds are unavailable for the run and every other kind is not affected, but
 * nothing else can read KR names and ribbons, so the route's engine ([RunEndingWeeklyEngine]) ends a KR route there. A
 * panic inside the Rust load drops the whole engine at the next call; the next read of any kind is then an engine
 * error that ends the route the same way.
 *
 * None of its members throws, short of errors that leave the virtual machine unusable. The first
 * [unavailableReason] or [readWeekly] loads the engine, so neither may run on the main thread.
 */
interface WeeklyEngine {
    /** Why the engine cannot read, or null when it can. Loads the engine the first time. */
    val unavailableReason: String?

    /** How long the first load took, null before it ran. For the log. */
    val loadTime: Duration?

    /**
     * Why the engine cannot read [kind], or null when it can: [unavailableReason], and for a Korean kind also the
     * Korean recogniser's, which the first such ask loads.
     */
    fun unavailableReason(kind: WeeklyCrop): String? = unavailableReason

    /** [crop] is the gray 720p crop of [kind], as the app cuts it. */
    fun readWeekly(crop: Pattern, kind: WeeklyCrop): EngineWeekly

    /** The weekly route ended: unloads the Korean recogniser if it was loaded. The engine itself stays for the run. */
    fun endRoute() = Unit
}

/** The binding of every build that has no engine. */
object NoWeeklyEngine : WeeklyEngine {
    private const val REASON = "this build has no weekly route engine"

    override val unavailableReason = REASON
    override val loadTime: Duration? = null

    override fun readWeekly(crop: Pattern, kind: WeeklyCrop) =
        EngineWeekly.unknown(EngineWeeklyUnknownReason.Unavailable, REASON)
}

/** Why the engine gave no answer. The first five are the reader's own; the last two are the binding's. */
enum class EngineWeeklyUnknownReason {
    Blank,
    LowConfidence,
    Format,
    Range,
    CropSize,

    /** The engine answered something malformed, or failed while reading. */
    EngineError,

    /** No engine: not in this build, not packaged, its model missing, or it (or the Korean recogniser) did not load. */
    Unavailable,
}

/** An AP, a text for the catalogue match, or the reason there is none. */
sealed interface EngineWeeklyField {
    data class Ap(val ap: Int) : EngineWeeklyField
    data object Text : EngineWeeklyField
    data class Unknown(val reason: EngineWeeklyUnknownReason) : EngineWeeklyField
}

/**
 * One of a character's three candidate classes at the model output step it came from (Rust `TextCandidate`, issue
 * #803): a character's [codePoint], or [BLANK] for the CTC blank, or [OTHER] for a class whose text is not one
 * character, with its [probability].
 */
data class EngineCandidate(val codePoint: Int, val probability: Float) {
    companion object {
        const val BLANK = -1
        const val OTHER = -2

        /** Candidates per character (Rust `CANDIDATES`). */
        const val PER_CHARACTER = 3
    }
}

/**
 * One read. For a [EngineWeeklyField.Text] answer [text], [confidence], [charConfidences] (one per code point of
 * [text], in order) and [charCandidates] (per code point, its three candidates, most probable first, the first being
 * that character with its confidence) are what the catalogue match judges; otherwise they and [weakest] (the weakest
 * character's confidence) are for the log. [duration] is the whole call as the caller saw it; [engineTime] is the engine's own
 * reading time, null when the engine did not read.
 */
data class EngineWeekly(
    val field: EngineWeeklyField,
    val text: String,
    val confidence: Float?,
    val weakest: Float?,
    val duration: Duration,
    val engineTime: Duration? = null,
    /** For an [EngineWeeklyUnknownReason.EngineError] or [EngineWeeklyUnknownReason.Unavailable] read: what went wrong. */
    val detail: String? = null,
    val charConfidences: List<Float> = emptyList(),
    val charCandidates: List<List<EngineCandidate>> = emptyList(),
) {
    val apOrNull: Int? get() = (this.field as? EngineWeeklyField.Ap)?.ap

    companion object {
        fun unknown(reason: EngineWeeklyUnknownReason, detail: String?, duration: Duration = Duration.ZERO) =
            EngineWeekly(
                field = EngineWeeklyField.Unknown(reason),
                text = "",
                confidence = null,
                weakest = null,
                duration = duration,
                detail = detail,
            )
    }
}
