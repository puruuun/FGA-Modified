package io.github.fate_grand_automata.scripts.supportSelection

/**
 * One row of the owner's NP level scan (the beta and rust build types): what [SupportNpLevelReader]
 * went through on the row, with both readers' answers on every suffix it cut. [level] and [answeredBy]
 * are what the support selection would use. [found] is false only when no "Lv." marker was found at all:
 * a marker that was found but is ambiguous counts as found, and [stopped] then says so.
 */
data class NpLevelScanRead(
    val found: Boolean,
    /** Where the read ended without a suffix (`ambiguousFast`, `suffixCutRecovery`, `noRecoveryMatch`...), else null. */
    val stopped: String?,
    val attempts: List<NpScanAttempt>,
    val level: Int?,
    /** `engine`, `kotlin` or `none`. */
    val answeredBy: String,
    val elapsedMs: Long,
) {
    /** The two readers on the suffix that decided the row (the last one cut). */
    val agreement: NpAgreement
        get() = attempts.lastOrNull()?.let { NpAgreement.of(it.engineLevel, it.tesseractLevel) } ?: NpAgreement.Neither
}

/** One suffix: its crop as the reader cut it (PNG), each reader's level and the diagnostics description. */
class NpScanAttempt(
    /** `fast` or `recovery`. */
    val path: String,
    val crop: ByteArray?,
    val engineLevel: Int?,
    val tesseractLevel: Int?,
    /** The same description the reader's diagnostics record holds for this attempt. */
    val json: Map<String, Any?>,
)

enum class NpAgreement(val wireName: String) {
    Agree("agree"),
    Disagree("disagree"),
    EngineOnly("engine_only"),
    TesseractOnly("tesseract_only"),
    Neither("neither");

    companion object {
        fun of(engine: Int?, tesseract: Int?) = when {
            engine != null && tesseract != null -> if (engine == tesseract) Agree else Disagree
            engine != null -> EngineOnly
            tesseract != null -> TesseractOnly
            else -> Neither
        }
    }
}

/** What [SupportScoreScanner] needs from the NP level reader; the scan's tests fake it. */
interface SupportNpLevelScanning {
    /** A pure read of the current snapshot, like [SupportNpLevelReader.read], with both readers on each suffix. */
    fun scan(bounds: SupportBounds): NpLevelScanRead
}
