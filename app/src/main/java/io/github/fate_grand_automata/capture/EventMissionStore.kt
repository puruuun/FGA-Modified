package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.util.replaceFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

internal class EventMissionDownloadAborted : IOException("download stopped")

internal fun interface EventMissionSource {
    fun open(path: String): InputStream?
}

internal object EventMissionHttpSource : EventMissionSource {
    override fun open(path: String): InputStream? {
        val connection = URL("https://api.atlasacademy.io/$path").openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 20_000
        connection.instanceFollowRedirects = false
        connection.setRequestProperty("User-Agent", "FGA-Modified event-missions/1")
        connection.setRequestProperty("Accept-Encoding", "gzip")
        try {
            if (connection.responseCode == 404) {
                connection.disconnect()
                return null
            }
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            val raw = if (connection.contentEncoding.equals(
                    "gzip",
                    ignoreCase = true,
                )
            ) {
                GZIPInputStream(connection.inputStream)
            } else {
                connection.inputStream
            }
            return object : InputStream() {
                override fun read(): Int = raw.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int = raw.read(b, off, len)
                override fun close() {
                    try {
                        raw.close()
                    } finally {
                        connection.disconnect()
                    }
                }
            }
        } catch (e: IOException) {
            connection.disconnect()
            throw e
        }
    }
}

internal class EventMissionObtained(
    val text: String?,
    val blocked: Boolean = false,
    val failed: Boolean = false,
    val notFound: Boolean = false,
)

@Serializable
private class StoredEventDto(val endedAt: Long = 0, val warIds: List<Int> = emptyList())

@Serializable
private class StoredReleaseDto(val type: String = "", val targetId: Int = 0)

@Serializable
private class StoredQuestDto(val releaseConditions: List<StoredReleaseDto> = emptyList())

@Serializable
private class StoredSpotDto(val quests: List<StoredQuestDto> = emptyList())

@Serializable
private class StoredWarDto(val spots: List<StoredSpotDto> = emptyList())

private fun commonReleaseIds(war: File): Set<Int> = runCatching {
    storeJson.decodeFromString<StoredWarDto>(war.readText()).spots
        .flatMap {
            it.quests
        }.flatMap { it.releaseConditions }.filter { it.type == "commonRelease" }.map { it.targetId }.toSet()
}.getOrDefault(emptySet())

private val storeJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

internal class EventMissionStore(
    private val dir: File,
    private val source: EventMissionSource = EventMissionHttpSource,
    private val allowDownload: () -> Boolean = { true },
    val nowMs: () -> Long = System::currentTimeMillis,
) {
    companion object {
        const val EVENT_LIST_LIMIT = 16L * 1024 * 1024
        const val EVENT_LIMIT = 8L * 1024 * 1024
        const val QUEST_LIMIT = 2L * 1024 * 1024
        const val WAR_EXPORT_LIMIT = 96L * 1024 * 1024
        const val SERVANT_EXPORT_LIMIT = 192L * 1024 * 1024
        const val MAX_QUEST_FILES = 500
        const val EVENT_KEEP_SECONDS = 14L * 24 * 3600

        fun fileName(path: String) = path.replace('/', '-') + ".json"
    }

    fun startUp() {
        runCatching {
            val files = dir.listFiles() ?: return
            files.filter { it.name.endsWith(".tmp") }.forEach { it.delete() }
            cleanEvents(files, nowMs() / 1000)
            val quests = files.filter { it.name.startsWith("nice-JP-quest-") && it.exists() }
                .sortedBy { it.lastModified() }
            if (quests.size > MAX_QUEST_FILES) quests.take(quests.size - MAX_QUEST_FILES).forEach { it.delete() }
        }
    }

    private class StoredEvent(val server: String, val id: Int, val file: File, val dto: StoredEventDto) {
        val sources get() = if (server == "KR") listOf("KR", "JP") else listOf(server)
    }

    private fun warFile(source: String, id: Int) = File(dir, fileName("nice/$source/war/$id"))

    private fun commonIds(e: StoredEvent) =
        e.dto.warIds.flatMap { id -> e.sources.flatMap { commonReleaseIds(warFile(it, id)) } }.toSet()

    private fun cleanEvents(files: Array<File>, now: Long) {
        val name = Regex("nice-(KR|JP)-event-(\\d+)\\.json")
        val events = files.mapNotNull { f ->
            val m = name.matchEntire(f.name) ?: return@mapNotNull null
            val dto = runCatching { storeJson.decodeFromString<StoredEventDto>(f.readText()) }.getOrNull()
                ?: return@mapNotNull null
            StoredEvent(m.groupValues[1], m.groupValues[2].toInt(), f, dto)
        }
        val running = events.filter { it.dto.endedAt !in 1 until now - EVENT_KEEP_SECONDS }
        val runningKr = running.filter { it.server == "KR" }.map { it.id }.toSet()
        val kept = events.filter { it in running || (it.server == "JP" && it.id in runningKr) }
        val expired = events - kept.toSet()
        val keptWars = kept.flatMap { e -> e.sources.flatMap { s -> e.dto.warIds.map { s to it } } }.toSet()
        val keptCommon = kept.flatMap { e -> commonIds(e).flatMap { id -> e.sources.map { it to id } } }.toSet()
        val plan = expired.map { e -> e to commonIds(e) }
        for ((e, ids) in plan) {
            for (id in ids) {
                for (source in e.sources) {
                    if ((source to id) !in keptCommon) File(dir, fileName("nice/$source/common-release/$id")).delete()
                }
            }
            e.dto.warIds.forEach { if ((e.server to it) !in keptWars) warFile(e.server, it).delete() }
            e.file.delete()
        }
    }

    fun cached(path: String, valid: (String) -> Boolean): String? =
        runCatching { File(dir, fileName(path)).readText().takeIf(valid) }.getOrNull()

    fun obtain(
        path: String,
        limit: Long,
        valid: (String) -> Boolean,
        refreshNeeded: (text: String, modifiedMs: Long) -> Boolean,
    ): EventMissionObtained {
        val file = File(dir, fileName(path))
        val cached = runCatching { file.readText().takeIf(valid) }.getOrNull()
        if (cached != null && !refreshNeeded(cached, file.lastModified())) return EventMissionObtained(cached)
        if (!allowDownload()) return EventMissionObtained(cached, blocked = true)
        val temp = File(dir, file.name + ".tmp")
        try {
            val bytes = download(path, limit)
                ?: return EventMissionObtained(cached, notFound = true)
            val text = String(bytes, Charsets.UTF_8)
            if (!valid(text)) return EventMissionObtained(cached, failed = true)
            runCatching {
                dir.mkdirs()
                temp.writeBytes(bytes)
                temp.setLastModified(nowMs())
                replaceFile(temp, file)
            }
            return EventMissionObtained(text)
        } catch (e: EventMissionDownloadAborted) {
            return EventMissionObtained(cached, blocked = true)
        } catch (e: IOException) {
            return EventMissionObtained(cached, failed = true)
        } finally {
            temp.delete()
        }
    }

    private inner class GuardedStream(private val input: InputStream, private val limit: Long) : InputStream() {
        var aborted = false
        var tooLarge = false
        private var total = 0L

        private fun check() {
            if (!allowDownload()) {
                aborted = true
                throw EventMissionDownloadAborted()
            }
        }

        private fun count(n: Int) {
            if (n <= 0) return
            total += n
            if (total > limit) {
                tooLarge = true
                throw IOException("response too large")
            }
        }

        override fun read(): Int {
            check()
            return input.read().also { if (it >= 0) count(1) }
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            check()
            return input.read(b, off, len).also { count(it) }
        }

        override fun close() = input.close()
    }

    fun obtainDerived(
        path: String,
        storedPath: String,
        limit: Long,
        valid: (String) -> Boolean,
        derive: (InputStream) -> String?,
        refreshNeeded: (text: String, modifiedMs: Long) -> Boolean,
    ): EventMissionObtained {
        val file = File(dir, fileName(storedPath))
        val cached = runCatching { file.readText().takeIf(valid) }.getOrNull()
        if (cached != null && !refreshNeeded(cached, file.lastModified())) return EventMissionObtained(cached)
        if (!allowDownload()) return EventMissionObtained(cached, blocked = true)
        val temp = File(dir, file.name + ".tmp")
        var guarded: GuardedStream? = null
        try {
            val stream = source.open(path) ?: return EventMissionObtained(cached, notFound = true)
            val text = GuardedStream(stream, limit).also { guarded = it }.use(derive)
            if (guarded?.aborted == true) return EventMissionObtained(cached, blocked = true)
            if (text == null || guarded?.tooLarge == true || !valid(text)) {
                return EventMissionObtained(cached, failed = true)
            }
            runCatching {
                dir.mkdirs()
                temp.writeText(text)
                temp.setLastModified(nowMs())
                replaceFile(temp, file)
            }
            return EventMissionObtained(text)
        } catch (e: Exception) {
            if (e is EventMissionDownloadAborted || guarded?.aborted == true) {
                return EventMissionObtained(cached, blocked = true)
            }
            return EventMissionObtained(cached, failed = true)
        } finally {
            temp.delete()
        }
    }

    private fun download(path: String, limit: Long): ByteArray? {
        if (!allowDownload()) throw EventMissionDownloadAborted()
        val stream = source.open(path) ?: return null
        stream.use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                if (!allowDownload()) throw EventMissionDownloadAborted()
                val n = input.read(buffer)
                if (n < 0) break
                total += n
                if (total > limit) throw IOException("response too large")
                out.write(buffer, 0, n)
            }
            return out.toByteArray()
        }
    }
}
