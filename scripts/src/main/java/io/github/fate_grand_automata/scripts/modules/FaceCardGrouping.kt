package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.models.CommandCard
import io.github.fate_grand_automata.scripts.models.TeamSlot

object FaceCardGrouping {
    const val MIN_FACE_SCORE = 0.5

    const val SUPPORT_TAG_SIMILARITY = 0.7

    const val LOG_SCORE_FLOOR = 0.3

    fun bestScore(scores: Sequence<Double>) = scores.firstOrNull() ?: 0.0

    fun group(
        cards: Collection<CommandCard.Face>,
        supportSlot: TeamSlot?,
        supportTagged: Set<CommandCard.Face>,
        ownedOnField: Collection<TeamSlot>,
        score: (CommandCard.Face, TeamSlot) -> Double,
    ): Map<TeamSlot, Set<CommandCard.Face>> {
        val result = mutableMapOf<TeamSlot, Set<CommandCard.Face>>()

        val tagged = if (supportSlot != null) cards.filter { it in supportTagged }.toSet() else emptySet()
        if (supportSlot != null) {
            result[supportSlot] = tagged
        }

        val candidates = ownedOnField.filter { it != supportSlot }

        (cards.toSet() - tagged)
            .groupBy { card ->
                candidates
                    .map { it to score(card, it) }
                    .filter { it.second >= MIN_FACE_SCORE }
                    .maxByOrNull { it.second }
                    ?.first
            }
            .forEach { (servant, group) ->
                if (servant != null) {
                    result[servant] = (result[servant] ?: emptySet()) + group
                }
            }

        return result
    }
}
