package io.github.fate_grand_automata.scripts.supportSelection

/**
 * Reads the score of one support candidate. The caller gets the class score, the Grand score and
 * how the score was displayed, and nothing about how they were found. Thresholds and templates
 * stay inside each implementation so the flow can swap engines (design 0025, D-3).
 */
interface ISupportScoreReader {
    fun read(
        bounds: SupportBounds,
        checkClass: Boolean,
        checkGrand: Boolean,
        screen: Int = -1,
        row: Int = -1,
    ): SupportScores
}

enum class SupportScoreDisplay { Ordinary, Compound, Unknown }

/** Keep the confirmed display format separate from independently read numeric fields. */
data class SupportScores(
    val classScore: Int? = null,
    val grandScore: Int? = null,
    val display: SupportScoreDisplay = if (grandScore !=
        null
    ) {
        SupportScoreDisplay.Compound
    } else {
        SupportScoreDisplay.Unknown
    },
    /** Why the reader gave no answer for the asked conditions, for the selection's log (issue #811); null when it answered. */
    val unknownReason: String? = null,
)
