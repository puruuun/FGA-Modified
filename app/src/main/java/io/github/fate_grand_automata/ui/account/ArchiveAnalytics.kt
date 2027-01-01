package io.github.fate_grand_automata.ui.account

import io.github.fate_grand_automata.capture.GameDate
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.InventoryGroup
import io.github.fate_grand_automata.capture.archive.ArchiveBond
import io.github.fate_grand_automata.capture.archive.ArchiveDay
import io.github.fate_grand_automata.capture.archive.bondExceeds
import io.github.fate_grand_automata.capture.inventoryGroup

internal val ExtraGroup.archiveKey get() = "extra:$name"

internal const val QUARTZ_PER_SUMMON = 3L

internal enum class Interval { Day, Week, Month }

internal data class ArchiveSlot(val first: Long, val last: Long)

private class ClassTotal {
    var count = 0
    var points: Long? = 0L
    var levels: Long? = 0L

    fun add(bond: ArchiveBond) {
        count++
        points = points.plusKnown(bond.points)
        levels = levels.plusKnown(bond.level)
    }

    private fun Long?.plusKnown(value: Long?): Long? =
        if (this == null || value == null || value < 0 || value > Long.MAX_VALUE - this) null else this + value
}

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
    val acrossYears = baseline.take(4) != GameDate.ofEpochDay(to).take(4)
    fun label(day: Long) = GameDate.ofEpochDay(day).takeLast(if (acrossYears) 10 else 5).replace('-', '.')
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
    private val classById by lazy {
        val members = linkedMapOf<Long, String>()
        rows.values.forEach { d ->
            d.bonds?.forEach { (id, b) ->
                members[id] = b.className ?: names.servantData[id]?.className ?: members[id] ?: "?"
            }
        }
        members
    }
    val classes by lazy { classById.keys.groupBy { classById.getValue(it) } }

    val classGroups by lazy { classes.keys.groupBy(::extraGroupOf) }

    private val classTotals by lazy {
        val known = mutableSetOf<Long>()
        val sizes = mutableMapOf<String, Int>()
        rows.mapValues { (_, day) ->
            val totals = mutableMapOf<String, ClassTotal>()
            day.bonds?.forEach { (id, bond) ->
                val cls = classById.getValue(id)
                val newMember = known.add(id)
                fun addTo(group: String) {
                    if (newMember) sizes[group] = (sizes[group] ?: 0) + 1
                    totals.getOrPut(group) { ClassTotal() }.add(bond)
                }
                addTo(cls)
                extraGroupOf(cls)?.let { addTo(it.archiveKey) }
            }
            totals.filter { (cls, total) -> total.count == sizes[cls] }
        }
    }

    fun value(day: Long, key: String): Long? {
        val row = rows[day] ?: return null
        if (key == "quartzSpent") {
            val count = row.values["otherSummons"] ?: return null
            return count.takeIf { it in 0L..Long.MAX_VALUE / QUARTZ_PER_SUMMON }?.times(QUARTZ_PER_SUMMON)
        }
        row.values[key]?.let { return it }
        if (key.startsWith("b:") || key.startsWith("r:")) {
            val total = classTotals[day]?.get(key.drop(2)) ?: return null
            return if (key.startsWith("b:")) total.points else total.levels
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
    private val ranges = mutableMapOf<String, LongRange?>()
    private val dates by lazy { rows.keys.filter { it in from..to } }
    private val exceeds by lazy { rows[to]?.bondExceeds().orEmpty() }

    fun levelAtEnd(id: Long) = rows[to]?.bonds?.get(id)?.level
    fun exceedAtEnd(id: Long) = exceeds[id]

    fun range(key: String): LongRange? {
        if (key in ranges) return ranges[key]
        val last = if (value(to, key) != null) to else dates.lastOrNull { value(it, key) != null }
        val first = if (value(reference, key) != null) reference else dates.firstOrNull { value(it, key) != null }
        val result = if (first == null || last == null) null else first..last
        ranges[key] = result
        return result
    }

    fun adjusted(range: LongRange) = range.first != reference || range.last != to
    fun end(key: String) = value(to, key)
    fun start(key: String) = range(key)?.let { value(it.first, key) }
    fun delta(key: String) = range(key)?.let { change(key, it.first, it.last) }
    fun change(key: String, before: Long, after: Long): Long? {
        if (after <= before) return null
        return (value(after, key) ?: return null) - (value(before, key) ?: return null)
    }
    private val byInterval = mutableMapOf<Interval, List<ArchiveSlot>>()
    fun slots(interval: Interval): List<ArchiveSlot> = byInterval.getOrPut(interval) { makeSlots(interval) }

    private fun makeSlots(interval: Interval): List<ArchiveSlot> = buildList {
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
