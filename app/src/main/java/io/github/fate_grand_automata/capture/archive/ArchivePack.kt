package io.github.fate_grand_automata.capture.archive

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal interface ArchiveFolder {
    fun names(): Set<String>
    fun folder(name: String, create: Boolean): ArchiveFolder?
    fun read(name: String): InputStream?
    fun create(name: String, bytes: ByteArray)
    fun remove(name: String)
}

internal enum class ArchiveDetail { Summary, Items, Bonds }

internal data class ArchiveRead(
    val days: List<ArchiveDay>,
    val damaged: Boolean,
    val preview: Boolean = false,
    val limited: Boolean = false,
)

@Serializable
internal data class ArchivePack(
    val version: Int,
    val owner: ArchiveOwner,
    val month: String,
    val part: String,
    val rows: List<ArchiveRecord>,
) {
    init {
        require(version == 1 && rows.isNotEmpty() && rows.size <= 2048)
        require(rows.all { it.date.take(7) == month })
        require(
            rows.all { row ->
                when (part) {
                    "pending" -> rows.size == 1

                    "summary" ->
                        row.day != null && row.day.items == null &&
                            row.day.coins == null && row.day.bonds == null

                    "items" -> row.day != null && row.day.values.isEmpty() && row.day.bonds == null

                    "bonds" -> row.day != null && row.day.values.isEmpty() &&
                        row.day.items == null && row.day.coins == null

                    else -> row.day == null && row.group == part
                }
            },
        )
        require(rows.map { it.key }.distinct().size == rows.size)
    }

    fun bytes(): ByteArray {
        val text = Json.encodeToString(serializer(), this).toByteArray()
        require(text.size <= MAX_TEXT)
        val buffer = ByteArrayOutputStream()
        GZIPOutputStream(buffer).use { it.write(text) }
        require(buffer.size() <= MAX_BYTES)
        return buffer.toByteArray()
    }

    companion object {
        const val MAX_BYTES = 2 * 1024 * 1024
        private const val MAX_TEXT = 8 * 1024 * 1024

        fun decode(source: InputStream): ArchivePack {
            val raw = source.use { it.bounded(MAX_BYTES) }
            val bytes = GZIPInputStream(raw.inputStream()).use { it.bounded(MAX_TEXT) }
            return Json.decodeFromString(serializer(), bytes.decodeToString(throwOnInvalidSequence = true))
        }

        fun matches(source: InputStream, written: ByteArray) =
            source.use { it.bounded(MAX_BYTES) }.contentEquals(written)

        private fun InputStream.bounded(limit: Int): ByteArray {
            val out = ByteArrayOutputStream()
            val bytes = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val n = read(bytes)
                if (n == -1) return out.toByteArray()
                require(n > 0 && out.size() + n <= limit)
                out.write(bytes, 0, n)
            }
        }
    }
}

internal class ArchiveMonth(
    private val dir: ArchiveFolder,
    private val owner: ArchiveOwner,
    private val month: String,
) {
    private fun files(part: String): List<String> {
        val prefix = "$part-"
        return dir.names().filter {
            it.startsWith(prefix) && it.endsWith(".gz") &&
                ID.matches(it.removePrefix(prefix).removeSuffix(".gz"))
        }.sorted().also { check(it.size <= 16) }
    }

    private fun records(part: String, files: List<String>): MutableMap<String, ArchiveRecord> {
        val records = linkedMapOf<String, ArchiveRecord>()
        for (name in files) {
            val pack = ArchivePack.decode(checkNotNull(dir.read(name)))
            check(pack.owner == owner && pack.month == month && pack.part == part)
            pack.rows.forEach { record ->
                val old = records[record.key]
                if (old == null || record.stamp >= old.stamp) records[record.key] = record
            }
        }
        return records
    }

    fun all(part: String) = records(part, files(part)).values

    fun append(type: String, add: List<ArchiveRecord>, active: () -> Boolean) {
        val staged = mutableListOf<String>()
        val obsolete = mutableListOf<String>()
        val parts = if (type == "days") listOf("items", "bonds", "summary") else listOf(type)
        try {
            for (part in parts) {
                check(active())
                val prior = files(part)
                val previous = records(part, prior)
                var changed = false
                for (record in add) {
                    val old = previous[record.key]
                    if (old != null && (
                            record.day == null || record.legacy || old.stamp > record.stamp ||
                                old.revision == record.revision
                            )
                    ) {
                        continue
                    }
                    previous[record.key] = if (record.day == null) record else record.project(part)
                    changed = true
                }
                if (!changed && prior.size <= 1) continue
                val bytes = ArchivePack(1, owner, month, part, previous.values.sortedBy { it.key }).bytes()
                val token = System.currentTimeMillis().toString().padStart(13, '0')
                val name = "$part-$token-${UUID.randomUUID()}.gz"
                check(active())
                dir.create(name, bytes)
                staged += name
                obsolete += prior
                check(ArchivePack.matches(checkNotNull(dir.read(name)), bytes))
            }
            check(active())
        } catch (e: Exception) {
            staged.forEach { name -> runCatching { dir.remove(name) } }
            throw e
        }
        for (old in obsolete) {
            check(active())
            dir.remove(old)
        }
    }

    companion object {
        private val ID = Regex("[0-9]{13}-[0-9a-f-]{36}")
    }
}
