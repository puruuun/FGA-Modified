package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreDisplay
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreSelection
import io.github.fate_grand_automata.scripts.supportSelection.SupportScores
import kotlin.test.Test

/**
 * The selection's score policy as a table, whatever read the scores: a class condition needs class 62; a Grand
 * condition needs a compound display with Grand 16, so an ordinary "+NN" never passes it; no condition always passes.
 * Each row gives the result for (no condition, class only, Grand only, both).
 */
class SupportScoreMatchesPolicyTest {
    private val table = listOf(
        SupportScores(62, null, SupportScoreDisplay.Ordinary) to listOf(true, true, false, false),
        SupportScores(40, null, SupportScoreDisplay.Ordinary) to listOf(true, false, false, false),
        SupportScores(62, 16, SupportScoreDisplay.Compound) to listOf(true, true, true, true),
        SupportScores(62, 0, SupportScoreDisplay.Compound) to listOf(true, true, false, false),
        SupportScores(40, 16, SupportScoreDisplay.Compound) to listOf(true, false, true, false),
        SupportScores(null, 16, SupportScoreDisplay.Compound) to listOf(true, false, true, false),
        SupportScores(62, null, SupportScoreDisplay.Compound) to listOf(true, true, false, false),
        SupportScores(62, 16, SupportScoreDisplay.Ordinary) to listOf(true, true, false, false),
        SupportScores(62, 16, SupportScoreDisplay.Unknown) to listOf(true, true, false, false),
        SupportScores() to listOf(true, false, false, false),
    )

    @Test
    fun `matches follows the policy table for every condition set`() {
        for ((scores, expected) in table) {
            assertThat(SupportScoreSelection.matches(scores, false, false), "$scores none").isEqualTo(expected[0])
            assertThat(SupportScoreSelection.matches(scores, true, false), "$scores class").isEqualTo(expected[1])
            assertThat(SupportScoreSelection.matches(scores, false, true), "$scores grand").isEqualTo(expected[2])
            assertThat(SupportScoreSelection.matches(scores, true, true), "$scores both").isEqualTo(expected[3])
        }
    }
}
