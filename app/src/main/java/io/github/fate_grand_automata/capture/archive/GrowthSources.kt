package io.github.fate_grand_automata.capture.archive

import java.util.concurrent.CancellationException

internal fun <T> readGrowthPart(damaged: (() -> Unit)?, read: () -> T): T? = try {
    read()
} catch (e: CancellationException) {
    throw e
} catch (error: Exception) {
    if (damaged == null) throw error
    damaged()
    null
}

internal class GrowthSources(root: ArchiveFolder, owner: ArchiveOwner, private val damaged: (() -> Unit)? = null) {
    private val account = root.folder(owner.server, false)?.folder(owner.code, false)
    private val layers by lazy {
        if (account == null) {
            emptyList()
        } else {
            listOf(GrowthLayer(account)) + GrowthTransfer.received(account, owner, damaged)
        }
    }
    private val available by lazy {
        layers.mapNotNull { layer ->
            readGrowthPart(damaged) {
                val months = layer.dir.names().filter(MONTH::matches)
                if (layer.receipt != null && months.toSet() != layer.receipt.months.keys) damage()
                layer to months
            }
        }
    }

    private fun damage() = (damaged ?: error("Incomplete growth history")).invoke()

    val months get() = available.flatMap { it.second }.distinct().sorted()

    fun folders(month: String) = available.mapNotNull { (layer, months) ->
        if (month !in months) return@mapNotNull null
        readGrowthPart(damaged) {
            val folder = checkNotNull(layer.dir.folder(month, false))
            val receipt = layer.receipt
            if (receipt != null && receipt.months[month] != GrowthTransfer.fingerprint(folder)) damage()
            folder
        }
    }

    fun verifyImports(active: () -> Unit) {
        for ((dir, receipt) in layers) {
            if (receipt != null) check(GrowthFile.verifyCopy(dir, receipt.report, active) == receipt)
        }
    }

    companion object {
        val MONTH = Regex("[0-9]{4}-(0[1-9]|1[0-2])")
    }
}

internal class GrowthMonth(
    private val folders: List<ArchiveFolder>,
    owner: ArchiveOwner,
    month: String,
    private val damaged: (() -> Unit)? = null,
) {
    private val readers = folders.map { ArchiveMonth(it, owner, month) }

    fun all(part: String): Collection<ArchiveRecord> {
        if (readers.size == 1) return readers.first().all(part)
        val result = linkedMapOf<String, ArchiveRecord>()
        for (reader in readers) {
            val rows = readGrowthPart(damaged) { reader.all(part) } ?: continue
            for (row in rows) {
                val old = result[row.key]
                if (old == null || row.forImport().replaces(old)) result[row.key] = row
            }
        }
        return result.values
    }

    val parts: List<String> get() = folders.flatMap { it.names() }.mapNotNull {
        val match = FILE.matchEntire(it)
        require(match != null || !it.endsWith(".gz"))
        match?.groupValues?.get(1)
    }.distinct().sorted()

    companion object {
        val FILE = Regex("(summary|items|bonds|(?:runs|outside)-[0-9]{2})-[0-9]{13}-[0-9a-f-]{36}[.]gz")
    }
}
