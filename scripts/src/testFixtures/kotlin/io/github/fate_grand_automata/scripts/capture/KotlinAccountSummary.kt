package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

fun AccountSummary.Companion.from(state: AccountState, now: Long): AccountSummary {
    val game =
        (state.tables["userGame"] ?: state.tables["tblUserGame"])?.firstOrNull() as? JsonObject
            ?: JsonObject(emptyMap())
    fun n(field: String) = (game[field] as? JsonPrimitive)?.longOrNull ?: 0L
    val items = state.tables["userItem"].orEmpty().mapNotNull { it as? JsonObject }
        .associate {
            ((it["itemId"] as? JsonPrimitive)?.longOrNull ?: -1L) to
                ((it["num"] as? JsonPrimitive)?.longOrNull ?: 0L)
        }
    fun item(id: Long) = items[id] ?: 0L
    val max = n("actMax").coerceAtLeast(0)
    val recover = n("actRecoverAt")
    val ap = apAt(max, recover, now)
    return AccountSummary(
        (game["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(), n("lv"), ap, max,
        n("carryOverActPoint"), n("stone"), n("freeStone"), n("chargeStone"),
        item(16), item(100), item(101), item(104), item(102), item(103), item(4001),
        n("mana"), n("rarePri"), n("qp"), state.snapshotTime, state.lastUpdateTime, recover,
    )
}
