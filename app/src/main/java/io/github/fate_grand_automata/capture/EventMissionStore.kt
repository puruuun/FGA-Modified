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
        const val MAX_QUEST_FILES = 500
        const val EVENT_KEEP_SECONDS = 14L * 24 * 3600

        fun fileName(path: String) = path.replace('/', '-') + ".json"
    }

    fun startUp() {
        runCatching {
            val files = dir.listFiles() ?: return
            files.filter { it.name.endsWith(".tmp") }.forEach { it.delete() }
            val now = nowMs() / 1000
            for (f in files) {
                val isEvent = Regex("nice-(KR|JP)-event-\\d+\\.json").matches(f.name)
                if (!isEvent) continue
                val server = f.name.substringAfter("nice-").substringBefore("-event")
                val dto =
                    runCatching { storeJson.decodeFromString<StoredEventDto>(f.readText()) }.getOrNull() ?: continue
                if (dto.endedAt in 1 until now - EVENT_KEEP_SECONDS) {
                    val sources = if (server == "KR") listOf("KR", "JP") else listOf(server)
                    val shared = dto.warIds.flatMap { id ->
                        sources.flatMap { commonReleaseIds(File(dir, fileName("nice/$it/war/$id"))) }
                    }.toSet()
                    for (id in shared) {
                        for (source in sources) {
                            File(
                                dir,
                                fileName("nice/$source/common-release/$id"),
                            ).delete()
                        }
                    }
                    dto.warIds.forEach { File(dir, fileName("nice/$server/war/$it")).delete() }
                    f.delete()
                }
            }
            val quests = files.filter { it.name.startsWith("nice-JP-quest-") && it.exists() }
                .sortedBy { it.lastModified() }
            if (quests.size > MAX_QUEST_FILES) quests.take(quests.size - MAX_QUEST_FILES).forEach { it.delete() }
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
