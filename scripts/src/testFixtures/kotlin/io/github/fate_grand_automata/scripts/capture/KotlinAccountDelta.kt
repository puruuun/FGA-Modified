package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

private fun friendPoint(state: AccountState): Long? = listOf("tblUserGame", "userGame").firstNotNullOfOrNull { table ->
    ((state.tables[table]?.firstOrNull() as? JsonObject)?.get("friendPoint") as? JsonPrimitive)?.longOrNull
}

private fun friendPointChange(previous: AccountState, next: AccountState): Long {
    val old = friendPoint(previous) ?: return 0L
    val new = friendPoint(next) ?: return 0L
    return new - old
}

fun AccountDelta.Companion.between(previous: AccountState?, next: AccountState?): AccountDelta {
    if (previous == null || next == null) return AccountDelta()
    return runCatching {
        fun items(state: AccountState) = state.tables["userItem"].orEmpty().mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            val id = (row["itemId"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
            id to ((row["num"] as? JsonPrimitive)?.longOrNull ?: 0L)
        }.toMap()
        fun game(state: AccountState) =
            (state.tables["userGame"] ?: state.tables["tblUserGame"])?.firstOrNull() as? JsonObject
        val oldItems = items(previous)
        val newItems = items(next)
        val oldGame = game(previous)
        val newGame = game(next)

        fun cards(state: AccountState, tables: List<String>, field: String): Map<Long, Long> = buildMap {
            for (table in tables) {
                for (element in state.tables[table].orEmpty()) {
                    val row = element as? JsonObject ?: continue
                    val id = (row[field] as? JsonPrimitive)?.longOrNull ?: continue
                    put(id, (get(id) ?: 0L) + 1L)
                }
            }
        }
        fun cardChanges(tables: List<String>, field: String): Map<Long, Long> {
            val old = cards(previous, tables, field)
            val new = cards(next, tables, field)
            return (old.keys + new.keys).associateWith { (new[it] ?: 0L) - (old[it] ?: 0L) }
                .filterValues { it != 0L }
        }
        fun change(field: String) = ((newGame?.get(field) as? JsonPrimitive)?.longOrNull ?: 0L) -
            ((oldGame?.get(field) as? JsonPrimitive)?.longOrNull ?: 0L)
        AccountDelta(
            (oldItems.keys + newItems.keys).associateWith { (newItems[it] ?: 0L) - (oldItems[it] ?: 0L) }
                .filterValues { it != 0L },
            change("qp"), change("mana"), change("rarePri"), change("freeStone"), change("chargeStone"),
            svts = cardChanges(listOf("userSvt", "userSvtStorage"), "svtId"),
            commandCodes = cardChanges(listOf("userCommandCode"), "commandCodeId"),
            friendPoint = friendPointChange(previous, next),
        )
    }.getOrDefault(AccountDelta())
}
