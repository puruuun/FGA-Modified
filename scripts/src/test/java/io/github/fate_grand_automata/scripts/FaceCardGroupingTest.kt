package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.containsOnly
import assertk.assertions.doesNotContainKey
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import io.github.fate_grand_automata.scripts.models.CommandCard
import io.github.fate_grand_automata.scripts.models.TeamSlot
import io.github.fate_grand_automata.scripts.modules.FaceCardGrouping
import kotlin.test.Test

class FaceCardGroupingTest {
    private val cards = CommandCard.Face.list
    private val own = TeamSlot.A
    private val support = TeamSlot.D

    private fun group(
        tagged: Set<CommandCard.Face> = emptySet(),
        supportOnField: Boolean = true,
        ownedOnField: List<TeamSlot> = listOf(own),
        score: (CommandCard.Face, TeamSlot) -> Double,
    ) = FaceCardGrouping.group(
        cards = cards,
        supportSlot = support.takeIf { supportOnField },
        supportTagged = tagged,
        ownedOnField = ownedOnField,
        score = score,
    )

    @Test
    fun `tagged cards are support and excluded from face matching`() {
        val tagged = setOf(cards[0], cards[1])
        val result = group(tagged) { _, _ -> 0.9 }

        assertThat(result[support]!!).isEqualTo(tagged)
        assertThat(result[own]!!).isEqualTo(cards.toSet() - tagged)
    }

    @Test
    fun `tagless card scoring higher against the support still goes to the owned servant`() {
        val result = group(tagged = setOf(cards[0])) { _, servant -> if (servant == support) 0.99 else 0.8 }

        assertThat(result[support]!!).isEqualTo(setOf(cards[0]))
        assertThat(result[own]!!).isEqualTo(cards.toSet() - cards[0])
    }

    @Test
    fun `tagless card matching no owned servant goes to nobody even if the support face would match`() {
        val result = group { _, servant -> if (servant == support) 0.95 else 0.49 }

        assertThat(result[support]!!).isEmpty()
        assertThat(result).doesNotContainKey(own)
    }

    @Test
    fun `tagged cards take no part in face matching`() {
        val scored = mutableListOf<CommandCard.Face>()
        val tagged = setOf(cards[1])
        group(tagged) { card, _ -> 0.9.also { scored += card } }

        assertThat(scored.contains(cards[1])).isFalse()
    }

    @Test
    fun `the tablet hand with the same servant owned and as support groups card 5 to the owned copy`() {
        val first = TeamSlot.A
        val sup = TeamSlot.B
        val third = TeamSlot.C
        val faces = mapOf(
            cards[0] to mapOf(first to 0.0, third to 0.0, sup to 0.0),
            cards[1] to mapOf(first to 0.41, third to 0.93, sup to 0.42),
            cards[2] to mapOf(first to 0.42, third to 0.97, sup to 0.44),
            cards[3] to mapOf(first to 0.40, third to 0.92, sup to 0.42),
            cards[4] to mapOf(first to 0.94, third to 0.52, sup to 0.96),
        )

        val result = FaceCardGrouping.group(
            cards = cards,
            supportSlot = sup,
            supportTagged = setOf(cards[0]),
            ownedOnField = listOf(first, third),
        ) { card, servant -> faces.getValue(card).getValue(servant) }

        assertThat(result[sup]!!).isEqualTo(setOf(cards[0]))
        assertThat(result[third]!!).isEqualTo(setOf(cards[1], cards[2], cards[3]))
        assertThat(result[first]!!).isEqualTo(setOf(cards[4]))
    }

    @Test
    fun `the support listed among the owned servants is never a candidate for tagless cards`() {
        val result = group(ownedOnField = listOf(own, support)) { _, servant -> if (servant == support) 0.99 else 0.8 }

        assertThat(result[support]!!).isEmpty()
        assertThat(result[own]!!).isEqualTo(cards.toSet())
    }

    @Test
    fun `support not on the field is not a candidate`() {
        val result = group(supportOnField = false, tagged = setOf(cards[0])) { _, servant ->
            if (servant == support) 0.95 else 0.6
        }

        assertThat(result).doesNotContainKey(support)
        assertThat(result[own]!!).isEqualTo(cards.toSet())
    }

    @Test
    fun `cards under the threshold stay unassigned`() {
        val result = group { _, _ -> 0.49 }

        assertThat(result[support]!!).isEmpty()
        assertThat(result.keys).containsOnly(support)
    }

    @Test
    fun `the best score wins between owned servants`() {
        val other = TeamSlot.B
        val result = group(ownedOnField = listOf(own, other)) { card, servant ->
            if (card == cards[0] && servant == other) {
                0.8
            } else if (servant == own) {
                0.7
            } else {
                0.5
            }
        }

        assertThat(result[other]!!).isEqualTo(setOf(cards[0]))
        assertThat(result[own]!!).isEqualTo(cards.toSet() - cards[0])
    }

    @Test
    fun `best score reads only the first match of an endless sequence`() {
        val endless = sequenceOf(1.0) + generateSequence { 0.0 }
        assertThat(FaceCardGrouping.bestScore(endless)).isEqualTo(1.0)
        assertThat(FaceCardGrouping.bestScore(emptySequence())).isEqualTo(0.0)
    }
}
