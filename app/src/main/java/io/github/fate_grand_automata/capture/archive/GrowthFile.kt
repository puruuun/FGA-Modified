package io.github.fate_grand_automata.capture.archive

import io.github.fate_grand_automata.capture.GameDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@Serializable
internal data class GrowthReport(
    val version: Int,
    val owner: ArchiveOwner,
    val name: String,
    val first: String,
    val last: String,
    val days: Int,
    val runs: Int,
    val outside: Int,
    val digest: String,
    val level: Long? = null,
) {
    init {
        require(version == 1 && digest.matches(Regex("[0-9a-f]{64}")))
        require(name.isNotBlank() && name.length <= 256 && name.none { it.isISOControl() })
        require(GameDate.epochDay(first) != null && GameDate.epochDay(last) != null && first <= last)
        require(days >= 0 && runs >= 0 && outside >= 0 && days.toLong() + runs + outside > 0)
    }
}

private class GrowthAudit(private val owner: ArchiveOwner, private val name: String) {
    private val digest = MessageDigest.getInstance("SHA-256")
    private var first = ""
    private var last = ""
    private var level: Long? = null
    private var days = 0
    private var runs = 0
    private var outside = 0
    private var size = 0L
    private var previous = ""
    private var count = 0
    private val parts = mutableSetOf<String>()
    private var stamps = emptyMap<String, Pair<String?, Long>>()

    init {
        digest.update("${owner.server}/${owner.code}/$name\n".toByteArray())
    }

    private fun endMonth() {
        require(parts.isEmpty() || parts == setOf("items", "bonds", "summary"))
        parts.clear()
    }

    fun accept(path: String, bytes: ByteArray, pack: ArchivePack) {
        require(++count <= GrowthFile.MAX_PARTS)
        size += bytes.size
        require(size <= GrowthFile.MAX_FILE_BYTES && bytes.size <= ArchivePack.MAX_BYTES)
        require(path == "${pack.month}/${pack.part}.gz" && path > previous && pack.owner == owner)
        require(pack.month.matches(Regex("[0-9]{4}-(0[1-9]|1[0-2])")) && pack.month.take(4).toInt() in 1970..2200)
        if (previous.take(7) != pack.month) endMonth()
        previous = path
        when (pack.part) {
            "items", "bonds", "summary" -> {
                val revisions = pack.rows.associate { it.date to (it.revision to it.stamp) }
                if (parts.isEmpty()) stamps = revisions else require(revisions == stamps)
                parts += pack.part
                if (pack.part == "summary") {
                    days += pack.rows.size
                    val latest = pack.rows.maxBy { it.date }
                    level = latest.day?.values?.get("level") ?: level
                }
            }

            else -> {
                require(pack.rows.all { it.group == pack.part && it.day == null })
                if (pack.part.startsWith("runs-")) runs += pack.rows.size else outside += pack.rows.size
            }
        }
        for (row in pack.rows) {
            if (first.isEmpty() || row.date < first) first = row.date
            if (row.date > last) last = row.date
            row.day?.let { day ->
                require(
                    day.values.size <= GrowthFile.MAX_VALUES &&
                        day.values.keys.all { it.length in 1..GrowthFile.MAX_KEY_LENGTH },
                )
            }
            row.run?.let { require(row.date == GameDate.of(it.startedAt / 1000)) }
            row.outside?.let { require(row.date == GameDate.of(it.startedAt / 1000)) }
        }
        digest.update("$path ${bytes.size}\n".toByteArray())
        digest.update(bytes)
    }

    fun finish(): GrowthReport {
        endMonth()
        check(count > 0)
        val code = digest.digest().joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
        return GrowthReport(1, owner, name, first, last, days, runs, outside, code, level)
    }
}

internal object GrowthFile {
    const val MAX_FILE_BYTES = 1024L * 1024 * 1024
    const val MAX_PARTS = 16384
    const val MAX_VALUES = 256
    const val MAX_KEY_LENGTH = 80
    private const val MANIFEST = "growth-history.json"

    fun export(
        root: ArchiveFolder,
        owner: ArchiveOwner,
        name: String,
        output: OutputStream,
        active: () -> Unit,
    ): GrowthReport {
        val audit = GrowthAudit(owner, name)
        val sources = GrowthSources(root, owner)
        sources.verifyImports(active)
        ZipOutputStream(output.buffered()).use { zip ->
            fun write(path: String, bytes: ByteArray) {
                val entry = ZipEntry(path)
                entry.method = ZipEntry.STORED
                entry.size = bytes.size.toLong()
                entry.crc = CRC32().apply { update(bytes) }.value
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
            for (month in sources.months) {
                active()
                val reader = GrowthMonth(sources.folders(month), owner, month)
                for (part in reader.parts) {
                    active()
                    val rows = reader.all(part).sortedBy { it.key }
                    val pack = ArchivePack(1, owner, month, part, rows)
                    val bytes = pack.bytes()
                    val path = "$month/$part.gz"
                    audit.accept(path, bytes, pack)
                    write(path, bytes)
                }
            }
            val report = audit.finish()
            write(MANIFEST, Json.encodeToString(GrowthReport.serializer(), report).toByteArray())
            return report
        }
    }

    fun verifyCopy(folder: ArchiveFolder, report: GrowthReport, active: () -> Unit): GrowthReceipt {
        val audit = GrowthAudit(report.owner, report.name)
        val months = linkedMapOf<String, String>()
        for (month in folder.names().filter(GrowthSources.MONTH::matches).sorted()) {
            active()
            val dir = checkNotNull(folder.folder(month, false))
            val files = dir.names().filter { it.endsWith(".gz") }.sorted()
            require(files.isNotEmpty())
            for (name in files) {
                active()
                val part = requireNotNull(GrowthMonth.FILE.matchEntire(name)).groupValues[1]
                val bytes = ArchivePack.readRaw(checkNotNull(dir.read(name)))
                audit.accept("$month/$part.gz", bytes, ArchivePack.decode(bytes.inputStream()))
            }
            months[month] = GrowthTransfer.fingerprint(dir)
        }
        require(audit.finish() == report)
        return GrowthReceipt(report, months)
    }

    fun read(file: File, active: () -> Unit, accept: (ArchivePack, ByteArray) -> Unit = { _, _ -> }): GrowthReport {
        require(file.length() in 1..MAX_FILE_BYTES)
        ZipFile(file).use { zip ->
            require(zip.size() in 2..MAX_PARTS + 1)
            fun bytes(entry: ZipEntry, limit: Int): ByteArray {
                require(entry.size in 1..limit.toLong())
                val value = ByteArray(entry.size.toInt())
                DataInputStream(zip.getInputStream(entry)).use {
                    it.readFully(value)
                    require(it.read() == -1)
                }
                require(CRC32().apply { update(value) }.value == entry.crc)
                return value
            }
            val meta = bytes(requireNotNull(zip.getEntry(MANIFEST)), 4096)
            val report = Json.decodeFromString(
                GrowthReport.serializer(),
                meta.decodeToString(throwOnInvalidSequence = true),
            )
            val audit = GrowthAudit(report.owner, report.name)
            val entries = zip.entries()
            repeat(zip.size() - 1) {
                active()
                val entry = entries.nextElement()
                require(entry.name.length <= 24)
                val raw = bytes(entry, ArchivePack.MAX_BYTES)
                val pack = ArchivePack.decode(raw.inputStream())
                audit.accept(entry.name, raw, pack)
                accept(pack, raw)
            }
            require(entries.nextElement().name == MANIFEST && !entries.hasMoreElements())
            require(audit.finish() == report)
            return report
        }
    }
}
