package io.github.fate_grand_automata.ui.account

import io.github.fate_grand_automata.capture.GameDate
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.InventoryGroup
import io.github.fate_grand_automata.capture.archive.ArchiveDay
import io.github.fate_grand_automata.capture.inventoryGroup

internal enum class ArchivePart { Summary, Items, Bonds }
internal enum class Interval { Day, Week, Month }

internal data class ArchiveSlot(val first: Long, val last: Long)

internal class ArchiveWindow(
    days: List<ArchiveDay>,
    start: String?,
    end: String?,
    private val names: GameNameMap = GameNameMap(),
) {
    private val earliest = checkNotNull(GameDate.epochDay(days.first().date))
    private val latest = checkNotNull(GameDate.epochDay(days.last().date))
    val to = (end?.let(GameDate::epochDay) ?: latest).coerceIn(earliest, latest)
    val from = (start?.let(GameDate::epochDay) ?: earliest).coerceIn(earliest, to)
    private val reference = maxOf(earliest, from - 1)
    val baseline = GameDate.ofEpochDay(reference)
    private val rows = days.asSequence().filter { it.date >= baseline && (end == null || it.date <= end) }
        .associateBy { checkNotNull(GameDate.epochDay(it.date)) }

    val groups by lazy {
        val ids = linkedSetOf<Long>()
        val coins = linkedSetOf<Long>()
        rows.values.forEach { d ->
            d.items?.let { ids.addAll(it.keys) }
            d.coins?.let { coins.addAll(it.keys) }
        }
        val items = ids.groupBy({ id ->
            inventoryGroup(
                id,
                names.itemData[id]?.type,
                names.items[id] ?: names.itemData[id]?.name,
            )
        }, { "i$it" })
        items + (InventoryGroup.Coins to coins.map { "c$it" })
    }
    val classes by lazy {
        val members = linkedMapOf<Long, String>()
        rows.values.forEach { d ->
            d.bonds?.forEach { (id, b) ->
                members[id] = b.className ?: names.servantData[id]?.className ?: members[id] ?: "?"
            }
        }
        members.keys.groupBy { members.getValue(it) }
    }
    fun value(day: Long, key: String): Long? {
        val row = rows[day] ?: return null
        row.values[key]?.let { return it }
        if (key.startsWith("b:") || key.startsWith("r:")) {
            val cls = key.drop(2)
            val bonds = row.bonds ?: return null
            var total: Long? = null
            for (id in classes[cls].orEmpty()) {
                val bond = bonds[id] ?: continue
                val n = (if (key.startsWith("b:")) bond.points else bond.level) ?: return null
                if (n < 0 || n > Long.MAX_VALUE - (total ?: 0L)) return null
                total = (total ?: 0L) + n
            }
            return total
        }
        val id = key.drop(1).toLongOrNull() ?: return null
        return when (key.first()) {
            'i' -> row.items?.getOrDefault(id, 0L)
            'c' -> row.coins?.getOrDefault(id, 0L)
            's' -> row.bonds?.get(id)?.points
            'l' -> row.bonds?.get(id)?.level
            else -> null
        }
    }
    fun end(key: String) = value(to, key)
    fun start(key: String) = value(reference, key)
    fun delta(key: String) = change(key, reference, to)
    fun change(key: String, before: Long, after: Long): Long? {
        if (after <= before) return null
        return (value(after, key) ?: return null) - (value(before, key) ?: return null)
    }
    fun slots(interval: Interval): List<ArchiveSlot> = buildList {
        var first = from
        for (d in from..to) {
            if (d == to || when (interval) {
                    Interval.Day -> true
                    Interval.Week -> (d + 4) % 7 == 0L
                    Interval.Month -> GameDate.ofEpochDay(d + 1).endsWith("-01")
                }
            ) {
                add(ArchiveSlot(first, d))
                first = d + 1
            }
        }
    }
    fun series(key: String, interval: Interval, changes: Boolean) = slots(interval).map { slot ->
        if (changes) change(key, maxOf(reference, slot.first - 1), slot.last) else value(slot.last, key)
    }
}
