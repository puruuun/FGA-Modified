package io.github.fate_grand_automata.capture.archive

import io.github.fate_grand_automata.capture.DailyObservation
import io.github.fate_grand_automata.capture.DailySummaryRow
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.PLAYABLE_SERVANT_TYPES
import io.github.fate_grand_automata.capture.dashboardAp
import io.github.fate_grand_automata.capture.number
import io.github.fate_grand_automata.capture.stockItemTotal
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.ui.account.FRUIT_ORDER
import io.github.fate_grand_automata.ui.account.RESOURCE_ORDER

private fun Iterable<Long?>.totalOrNull(): Long? {
    var total = 0L
    for (n in this) {
        if (n == null || n < 0 || n > Long.MAX_VALUE - total) return null
        total += n
    }
    return total
}

private val excludedItems = (
    RESOURCE_ORDER.mapNotNull(
        String::toLongOrNull,
    ) + FRUIT_ORDER + listOf(5L, 6L, 7L, 11L)
    ).toSet()

private fun inventory(items: Map<Long, Long>?, names: GameNameMap) = items?.filterKeys {
    it !in excludedItems && names.itemData[it]?.type != "friendshipUpItem"
}

private fun DailySummaryRow.base(names: GameNameMap): MutableMap<String, Long> = buildMap {
    putAll(resources.filterKeys { it in RESOURCE_ORDER })
    putAll(fruits.filterKeys { it.toLongOrNull() in FRUIT_ORDER })
    servants?.let {
        put("owned", it.owned.toLong())
        put("star5", it.star5Np)
        put("np", it.allNp)
        it.bondSum?.let { level -> put("rankSum", level) }
    }
    stockItemTotal(items, names)?.let { put("mats", it) }
    FRUIT_ORDER.map { fruits[it.toString()] }.totalOrNull()?.let { put("apples", it) }
}.toMutableMap()

internal fun archiveLegacyDay(row: DailySummaryRow, names: GameNameMap): ArchiveDay {
    val items = row.items.mapNotNull { (key, count) -> key.toLongOrNull()?.let { it to count } }
        .toMap().takeIf { it.isNotEmpty() }
    return ArchiveDay(row.date, row.savedAt, row.base(names), inventory(items, names))
}

internal fun archiveDay(
    state: AccountState,
    names: GameNameMap,
    counters: ArchiveCounterIndex = ArchiveCounterIndex.from(names.gachas.values),
) = archiveDay(DailyObservation(state, names), counters.read(state))

private fun MutableMap<String, Long>.bondTotals(known: Collection<ArchiveBond>?) {
    remove("bond")
    remove("rankSum")
    known ?: return
    known.map { it.points }.totalOrNull()?.let { put("bond", it) }
    known.map { it.level }.totalOrNull()?.let { put("rankSum", it) }
}

internal val ArchiveDay.needsBondResolution: Boolean
    get() = "bond" !in values || "rankSum" !in values || "pendingBond" in values

internal fun ArchiveDay.resolveBonds(names: GameNameMap): ArchiveDay {
    val raw = bonds ?: return this
    if ("bond" in values && "rankSum" in values && raw.values.all { it.className != null }) return this
    val selected = buildMap {
        for ((id, entry) in raw) {
            val atlas = names.servantData[id]
            when {
                entry.className != null -> put(id, entry)

                atlas != null && atlas.type in PLAYABLE_SERVANT_TYPES -> put(
                    id,
                    entry.copy(className = atlas.className),
                )
            }
        }
    }
    val totals = values.toMutableMap()
    if (selected.isNotEmpty() || raw.isEmpty()) totals.bondTotals(selected.values)
    return copy(bonds = selected, values = totals)
}

private const val EXCEED_PREFIX = "bondExceed:"

internal fun ArchiveDay.bondExceeds(): Map<Long, Long> = buildMap {
    for ((key, count) in this@bondExceeds.values) {
        if (count < 0 || !key.startsWith(EXCEED_PREFIX)) continue
        for (id in key.removePrefix(EXCEED_PREFIX).split(',')) {
            id.toLongOrNull()?.let { put(it, count) }
        }
    }
}

internal fun MutableMap<String, Long>.storeBondExceeds(exceeds: Map<Long, Long>) {
    for ((count, ids) in exceeds.keys.groupBy { exceeds.getValue(it) }) {
        val key = StringBuilder(EXCEED_PREFIX)
        for (id in ids) {
            val text = id.toString()
            if (key.length + 1 + text.length > GrowthFile.MAX_KEY_LENGTH) {
                if (size >= GrowthFile.MAX_VALUES) return
                put(key.toString(), count)
                key.setLength(EXCEED_PREFIX.length)
            }
            if (key.length > EXCEED_PREFIX.length) key.append(',')
            key.append(text)
        }
        if (size >= GrowthFile.MAX_VALUES) return
        put(key.toString(), count)
    }
}

internal fun archiveDay(observation: DailyObservation, counters: Map<String, Long> = emptyMap()): ArchiveDay =
    with(observation) {
        val row = row()
        val values = row.base(names).apply { putAll(counters) }
        val game = tables.rows("userGame")?.firstOrNull()
        fun set(key: String, value: Long?) {
            if (value == null) values.remove(key) else values[key] = value
        }
        set("np", servants?.map { it.np }?.totalOrNull())
        set(
            "star5",
            servants?.takeIf { list -> list.all { it.atlas?.rarity != null } }
                ?.filter { it.atlas?.rarity == 5L }?.map { it.np }?.totalOrNull(),
        )
        set("level", game?.number("lv"))
        set("exp", game?.number("exp"))
        set("fp", tables.rows("tblUserGame")?.firstOrNull()?.number("friendPoint"))
        set("login", tables.rows("userLogin")?.firstOrNull()?.number("totalLoginCount"))
        set("ap", dashboardAp(game, row.savedAt)?.current)
        val max = game?.number("actMax")?.takeIf { it > 0 }
        set("maxAp", max)
        set("1", game?.number("qp"))
        set("2", game?.number("stone"))
        set("3", game?.number("mana"))
        set("18", game?.number("rarePri"))
        set("free", game?.number("freeStone"))
        set("paid", game?.number("chargeStone"))
        if (items != null) {
            val fruit = FRUIT_ORDER.map { id ->
                val count = items[id] ?: 0L
                set(id.toString(), count)
                count
            }
            set("apples", fruit.totalOrNull())
            set("recovery", FRUIT_ORDER.map { fruitRecovery(it, items[it] ?: 0L, max) }.totalOrNull())
            if (items.isEmpty() && names.itemData.isNotEmpty()) set("mats", 0)
        }
        val coins = tables.rows("userSvtCoin")?.mapNotNull { coin ->
            val id = coin.number("svtId") ?: return@mapNotNull null
            coin.number("num")?.let { id to it }
        }?.toMap()
        val exceeds = mutableMapOf<Long, Long>()
        val pendingExceeds = mutableMapOf<Long, Long>()
        val bonds = tables.rows("userSvtCollection")?.let { rows ->
            buildMap {
                for (row in rows) {
                    if (row.number("status") != 2L) continue
                    val id = row.number("svtId") ?: continue
                    val atlas = names.servantData[id]
                    if (atlas != null && atlas.type !in PLAYABLE_SERVANT_TYPES) continue
                    val points = row.number("friendship")
                    val level = row.number("friendshipRank")
                    if (atlas == null && points == null && level == null) continue
                    if (atlas == null && (points != 0L || level != 0L)) values["pendingBond"] = 1L
                    val exceed = row.number("friendshipExceedCount")
                    if (exceed != null && exceed >= 0) {
                        if (atlas != null) exceeds[id] = exceed else pendingExceeds[id] = exceed
                    }
                    put(id, ArchiveBond(points, level, atlas?.className))
                }
            }
        }
        val known = bonds?.filterKeys { names.servantData[it]?.type in PLAYABLE_SERVANT_TYPES }
        values.bondTotals(known?.values?.takeUnless { it.isEmpty() && bonds.isNotEmpty() })
        values.storeBondExceeds(exceeds)
        values.storeBondExceeds(pendingExceeds)
        return ArchiveDay(row.date, row.savedAt, values, inventory(items, names), coins, bonds)
    }
