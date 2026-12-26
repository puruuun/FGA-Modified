package io.github.fate_grand_automata.scripts.capture

import io.github.fate_grand_automata.scripts.capture.RunGains.Companion.FRUIT_IDS

fun RunGains.add(battle: BattleGains): RunGains = copy(battles = battles + battle)

fun RunGains.finish(endState: AccountState?): RunGains {
    val startHoldings = this.startHoldings
    val end = endState.itemHoldings()
    val totals = sumItems(battles.flatMap { it.items }).map { item ->
        item.copy(holdings = if (item.type == 2) end?.get(item.objectId) ?: end?.let { 0L } else null)
    }
    return copy(
        items = totals,
        qp = battles.mapNotNull { it.qp }.takeIf { it.isNotEmpty() }?.sum(),
        masterExp = battles.mapNotNull { it.masterExp }.takeIf { it.isNotEmpty() }?.sum(),
        bond = battles.flatMap {
            it.bond.entries
        }.groupBy { it.key }.mapValues { (_, rows) -> rows.sumOf { it.value } },
        bondMax = battles.flatMapTo(mutableSetOf()) { it.bondMax },
        fruitUsed = FRUIT_IDS.associateWith { id ->
            if (startHoldings != null && end != null) {
                (startHoldings[id] ?: 0L) - (end[id] ?: 0L) +
                    totals.filter { it.type == 2 && it.objectId == id }.sumOf { it.gained }
            } else {
                null
            }
        },
        itemsUsed = if (startHoldings != null && end != null) {
            val gained = totals.filter {
                it.type == 2
            }.groupBy { it.objectId }.mapValues { (_, rows) -> rows.sumOf { it.gained } }
            (startHoldings.keys + end.keys).associateWith { id ->
                (startHoldings[id] ?: 0L) - (end[id] ?: 0L) + (gained[id] ?: 0L)
            }.filterValues { it > 0L }
        } else {
            emptyMap()
        },
        startHoldings = null,
    )
}

fun RunGains.Companion.start(state: AccountState?) = RunGains(startHoldings = state.itemHoldings())
