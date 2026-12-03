package io.github.fate_grand_automata.scripts.supportSelection

/**
 * One row of the owner's NP level scan (the beta and rust build types): what [SupportNpLevelReader]
 * went through on the row, with the engine's answer on every suffix it cut. [level] and [answeredBy]
 * are what the support selection would use. [found] is false only when no "Lv." marker was found at all:
 * a marker that was found but is ambiguous counts as found, and [stopped] then says so.
 */
data class NpLevelScanRead(
    val found: Boolean,
    /** Where the read ended without a suffix (`ambiguousFast`, `suffixCutRecovery`, `noRecoveryMatch`...), else null. */
    val stopped: String?,
    val attempts: List<NpScanAttempt>,
    val level: Int?,
    /** `engine` or `none`. */
    val answeredBy: String,
    val elapsedMs: Long,
)

/** One suffix: its crop as the reader cut it (PNG), the engine's level and the diagnostics description. */
class NpScanAttempt(
    /** `fast` or `recovery`. */
    val path: String,
    val crop: ByteArray?,
    val engineLevel: Int?,
    /** The same description the reader's diagnostics record holds for this attempt. */
    val json: Map<String, Any?>,
)

/** What [SupportScoreScanner] needs from the NP level reader; the scan's tests fake it. */
interface SupportNpLevelScanning {
    /** A pure read of the current snapshot, like [SupportNpLevelReader.read], that records an engine that cannot read instead of ending the run. */
    fun scan(bounds: SupportBounds): NpLevelScanRead
}
