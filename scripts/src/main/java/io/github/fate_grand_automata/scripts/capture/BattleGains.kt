package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.Serializable

@Serializable
data class GainedItem(val type: Int, val objectId: Long, val gained: Long, val holdings: Long? = null)

@Serializable
data class BattleGains(
    val time: Long,
    val questId: Long? = null,
    val items: List<GainedItem> = emptyList(),
    val qp: Long? = null,
    val masterExp: Long? = null,
    val bond: Map<Long, Long> = emptyMap(),
    val bondMax: Set<Long> = emptySet(),
) {
    fun displayBond(): List<BondDisplay> = bond.displayBond(bondMax)

    companion object
}

data class BondDisplay(val svtId: Long, val points: Long, val max: Boolean)

fun Map<Long, Long>.displayBond(max: Set<Long>): List<BondDisplay> =
    filterValues { it > 0L }.map { (id, points) -> BondDisplay(id, points, id in max) }
