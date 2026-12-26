package io.github.fate_grand_automata.scripts.capture

data class CapturedBond(
    val slot: Int,
    val svtId: Long?,
    val oldRank: Int?,
    val newRank: Int?,
    val cap: Int?,
    val gained: Long?,
    val initPos: Int? = null,
)

data class CapturedBattle(val drops: Map<Long, Long>?, val bond: List<CapturedBond>?) {
    companion object
}

object CaptureBondStop {
    fun check(battle: CapturedBattle, ignored: Set<Int>): List<Int>? {
        if ((1..5).all { it in ignored }) return emptyList()
        val rows = battle.bond ?: return null
        val watched = rows.filter { it.slot !in ignored }
        val hits = watched.filter { row ->
            val rank = row.newRank ?: return@filter false
            (row.cap != null && rank >= row.cap) || (row.oldRank != null && rank >= 10 && rank > row.oldRank)
        }.map { it.slot }
        if (hits.isNotEmpty()) return hits.sorted()
        if (watched.any { it.svtId == null || it.oldRank == null || it.newRank == null || it.cap == null }) return null
        return emptyList()
    }
}
