package io.github.fate_grand_automata.capture.archive

import java.util.AbstractMap.SimpleImmutableEntry

internal class ArchiveBudget(private var remaining: Long) {
    var limited = false
        private set

    fun retain(row: ArchiveDay): ArchiveDay {
        val amountCount = row.items.orEmpty().size.toLong() + row.coins.orEmpty().size
        val cost = 64L + 16L * amountCount + 144L * row.bonds.orEmpty().size
        if (cost > remaining) {
            limited = true
            return row.copy(items = null, coins = null, bonds = null)
        }
        remaining -= cost
        return row.compactAmounts()
    }
}

internal fun ArchiveDay.compactAmounts(): ArchiveDay {
    if ((items == null || items is AccountAmounts) && (coins == null || coins is AccountAmounts)) return this
    return copy(items = items?.let(::AccountAmounts), coins = coins?.let(::AccountAmounts))
}

private class AccountAmounts(source: Map<Long, Long>) : AbstractMap<Long, Long>() {
    private val ids = source.keys.toLongArray().apply { sort() }
    private val counts = LongArray(ids.size) { source.getValue(ids[it]) }
    override val size get() = ids.size

    override fun get(key: Long): Long? = counts.getOrNull(ids.binarySearch(key))

    override fun containsKey(key: Long): Boolean = ids.binarySearch(key) >= 0

    override val entries: Set<Map.Entry<Long, Long>> = object : AbstractSet<Map.Entry<Long, Long>>() {
        override val size get() = ids.size
        override fun iterator() = object : Iterator<Map.Entry<Long, Long>> {
            private var index = 0

            override fun hasNext() = index < size

            override fun next(): Map.Entry<Long, Long> {
                if (!hasNext()) throw NoSuchElementException()
                val i = index++
                return SimpleImmutableEntry(ids[i], counts[i])
            }
        }
    }
}
