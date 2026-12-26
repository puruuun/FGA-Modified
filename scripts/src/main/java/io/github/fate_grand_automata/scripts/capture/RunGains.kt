package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.Serializable

@Serializable
data class RunGains(
    val battles: List<BattleGains> = emptyList(),
    val items: List<GainedItem> = emptyList(),
    val qp: Long? = null,
    val masterExp: Long? = null,
    val bond: Map<Long, Long> = emptyMap(),
    val bondMax: Set<Long> = emptySet(),
    val fruitUsed: Map<Long, Long?> = emptyMap(),
    val itemsUsed: Map<Long, Long> = emptyMap(),
    val missingBattles: Int = 0,
    val storedBattleCount: Int = 0,
    val lastQuestId: Long? = null,
    internal val startHoldings: Map<Long, Long>? = null,
) {
    val capturedBattles: Int get() = if (battles.isEmpty()) storedBattleCount else battles.size

    fun summarized(): RunGains = copy(
        battles = emptyList(),
        storedBattleCount = capturedBattles,
        lastQuestId = battles.maxByOrNull { it.time }?.questId ?: lastQuestId,
    )

    fun displayBond(): List<BondDisplay> = bond.displayBond(bondMax).sortedByDescending { it.points }

    fun withRunCount(timesRan: Int) = copy(missingBattles = (timesRan - capturedBattles).coerceAtLeast(0))

    companion object {
        val FRUIT_IDS = listOf(100L, 101L, 102L, 104L)
    }
}
