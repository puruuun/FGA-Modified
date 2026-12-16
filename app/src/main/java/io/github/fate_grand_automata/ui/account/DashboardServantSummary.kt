package io.github.fate_grand_automata.ui.account

import io.github.fate_grand_automata.capture.AtlasBasic
import io.github.fate_grand_automata.capture.DashboardServant
import kotlin.math.roundToInt

internal data class RaritySummary(val rarity: Long, val owned: Int, val total: Int?, val np: Long)

internal data class ServantSummary(
    val owned: Int,
    val total: Int?,
    val star5Np: Long,
    val allNp: Long,
    val rarities: List<RaritySummary>,
    val bondSum: Long = 0,
) {
    val percent: Int? get() = total?.takeIf { it > 0 }?.let { (owned * 100f / it).roundToInt() }
}

private const val TOP_RARITY = 5L

internal fun servantSummary(
    servants: List<DashboardServant>,
    catalog: List<AtlasBasic>?,
    classes: Set<String>? = null,
): ServantSummary {
    val own = if (classes == null) servants else servants.filter { it.atlas?.className in classes }
    val all = if (classes == null) catalog else catalog?.filter { it.className in classes }
    fun np(list: List<DashboardServant>) = list.sumOf { it.np ?: 0L }
    val ownedByRarity = own.filter { it.atlas?.rarity != null }.groupBy { it.atlas!!.rarity!! }
    val totalByRarity = all?.filter { it.rarity != null }?.groupBy { it.rarity!! }
    val lowest =
        listOfNotNull(totalByRarity?.keys?.minOrNull(), ownedByRarity.keys.minOrNull()).minOrNull() ?: TOP_RARITY
    val rarities = if (totalByRarity ==
        null
    ) {
        ownedByRarity.keys.sortedDescending()
    } else {
        (TOP_RARITY downTo lowest).toList()
    }
    return ServantSummary(
        owned = own.size,
        total = all?.size,
        star5Np = np(ownedByRarity[TOP_RARITY].orEmpty()),
        allNp = np(own),
        bondSum = own.sumOf { it.bond ?: 0L },
        rarities = rarities.map { r ->
            RaritySummary(
                r,
                ownedByRarity[r].orEmpty().size,
                totalByRarity?.let {
                    it[r].orEmpty().size
                },
                np(ownedByRarity[r].orEmpty()),
            )
        },
    )
}
