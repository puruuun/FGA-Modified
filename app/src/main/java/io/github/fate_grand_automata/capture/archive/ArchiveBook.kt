package io.github.fate_grand_automata.capture.archive

import io.github.fate_grand_automata.capture.writeCaptureStream
import java.io.File
import java.util.concurrent.CancellationException

internal class ArchiveBook(
    private val pending: File,
    private val maxEntries: Int = 2048,
    private val maxBytes: Long = 16L * 1024 * 1024,
    private val detailBudget: Long = minOf(Runtime.getRuntime().maxMemory() / 6, 64L * 1024 * 1024),
) {
    private val queue = Any()

    private fun files(): List<File> = pending.listFiles { file -> file.name.endsWith(".pending") }.orEmpty().asList()

    fun pendingCount() = synchronized(queue) { files().size }

    fun hasPending(owner: ArchiveOwner) = synchronized(queue) {
        files().any { it.name.startsWith("${owner.server}.${owner.code}.") }
    }

    private fun file(owner: ArchiveOwner, record: ArchiveRecord): File = with(record) {
        File(pending, "${owner.server}.${owner.code}.${date.take(7)}.$group.$key.pending")
    }

    private fun load(file: File): ArchivePack = ArchivePack.decode(file.inputStream()).also {
        check(it.part == "pending" && file(it.owner, it.rows.single()) == file)
    }

    fun stage(owner: ArchiveOwner, record: ArchiveRecord): Boolean {
        val target = file(owner, record)
        val bytes = ArchivePack(1, owner, record.date.take(7), "pending", listOf(record)).bytes()
        return synchronized(queue) {
            val existing = files()
            if (target.exists()) {
                val old = load(target).rows.single()
                if (!record.replaces(old)) return true
            } else if (existing.size >= maxEntries) {
                return false
            }
            if (existing.sumOf { if (it == target) 0L else it.length() } + bytes.size > maxBytes) return false
            writeCaptureStream(target) { it.write(bytes) }
            true
        }
    }

    private fun account(root: ArchiveFolder, owner: ArchiveOwner, create: Boolean) =
        root.folder(owner.server, create)?.folder(owner.code, create)

    fun flush(root: ArchiveFolder, active: () -> Boolean = { true }): Boolean {
        val work = synchronized(queue) { files() }.groupBy {
            it.name.substringBeforeLast(".pending").substringBeforeLast('.')
        }
        var complete = true
        for (group in work.values.flatMap { it.chunked(16) }) {
            if (!active()) return false
            try {
                val packs = synchronized(queue) { group.map(::load) }
                val first = packs.first()
                val owner = first.owner
                val month = first.month
                val records = packs.map { it.rows.single() }
                val type = records.first().group
                check(packs.all { it.owner == owner && it.month == month && it.rows.single().group == type })
                val folder = checkNotNull(account(root, owner, true)?.folder(month, true))
                val writer = ArchiveMonth(folder, owner, month)
                writer.append(type, records, active)
                synchronized(queue) {
                    check(active())
                    for ((index, file) in group.withIndex()) {
                        if (load(file) == packs[index]) check(file.delete())
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                complete = false
            }
        }
        return complete
    }

    fun read(
        owner: ArchiveOwner,
        root: ArchiveFolder?,
        detail: ArchiveDetail = ArchiveDetail.Summary,
        from: String? = null,
        to: String? = null,
        checkActive: () -> Unit = {},
    ): ArchiveRead {
        val found = sortedMapOf<String, ArchiveDay>()
        val budget = ArchiveBudget(detailBudget)
        var damaged = false
        fun safely(block: () -> Unit) {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                damaged = true
            }
        }
        fun includes(date: String) = (from == null || date >= from) && (to == null || date <= to)
        if (root != null) {
            safely {
                val sources = GrowthSources(root, owner) { damaged = true }
                for (month in sources.months.asReversed()) {
                    checkActive()
                    safely {
                        val reader = GrowthMonth(sources.folders(month), owner, month) { damaged = true }
                        val summaries = reader.all("summary")
                        for (row in summaries) found[row.date] = checkNotNull(row.day)
                        if (!budget.limited && detail != ArchiveDetail.Summary &&
                            (from == null || month >= from.take(7)) && (to == null || month <= to.take(7))
                        ) {
                            val requested = summaries.filter { includes(it.date) }.sortedByDescending { it.date }
                            fun merge(part: String) = safely {
                                checkActive()
                                val byDate = reader.all(part).associateBy { it.date }
                                for (row in requested) {
                                    val candidate = byDate[row.date]
                                    if (candidate == null || row.revision != candidate.revision ||
                                        row.stamp != candidate.stamp
                                    ) {
                                        damaged = true
                                        continue
                                    }
                                    val current = found.getValue(row.date)
                                    val day = checkNotNull(candidate.day)
                                    found[row.date] = if (part == "items") {
                                        current.copy(items = day.items, coins = day.coins).compactAmounts()
                                    } else {
                                        current.copy(bonds = day.bonds)
                                    }
                                }
                            }
                            if (requested.isNotEmpty()) {
                                if (detail.hasItems) merge("items")
                                if (detail.hasBonds) merge("bonds")
                                for (row in requested) {
                                    found[row.date] = budget.retain(found.getValue(row.date))
                                }
                            }
                        }
                    }
                }
            }
        }
        val prefix = "${owner.server}.${owner.code}."
        val backlog = synchronized(queue) { files().filter { it.name.startsWith(prefix) && ".days." in it.name } }
        for (file in backlog) {
            checkActive()
            safely {
                val record = synchronized(queue) { if (file.exists()) load(file).rows.single() else null }
                val day = record?.day
                if (day != null && record.updatesDay(found[day.date]?.savedAt)) {
                    val inRange = includes(day.date)
                    val projected = day.copy(
                        items = day.items.takeIf { inRange && detail.hasItems },
                        coins = day.coins.takeIf { inRange && detail.hasItems },
                        bonds = day.bonds.takeIf { inRange && detail.hasBonds },
                    )
                    found[day.date] = if (inRange && detail != ArchiveDetail.Summary) {
                        budget.retain(projected)
                    } else {
                        projected
                    }
                }
            }
        }
        return ArchiveRead(found.values.toList(), damaged, limited = budget.limited)
    }

    fun logs(owner: ArchiveOwner, root: ArchiveFolder?, date: String?, checkActive: () -> Unit): ArchiveLogs {
        val reader = ArchiveLogReader(owner, date)
        if (root != null) {
            reader.safely {
                val sources = GrowthSources(root, owner, reader::markDamaged)
                for (month in sources.months) {
                    if (date != null && !date.startsWith(month)) continue
                    checkActive()
                    reader.safely {
                        for (folder in sources.folders(month)) reader.month(folder, month)
                    }
                }
            }
        }
        val prefix = "${owner.server}.${owner.code}."
        val entries = synchronized(queue) { files().filter { it.name.startsWith(prefix) } }
        for (entry in entries) {
            checkActive()
            reader.pending(entry.name.removePrefix(prefix)) {
                synchronized(queue) { if (entry.exists()) load(entry).rows.single() else null }
            }
        }
        return reader.finish()
    }
}
