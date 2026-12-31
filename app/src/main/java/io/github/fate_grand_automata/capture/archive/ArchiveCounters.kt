package io.github.fate_grand_automata.capture.archive

import android.util.JsonReader
import android.util.JsonToken
import io.github.fate_grand_automata.capture.GRAND_DUEL_WAR
import io.github.fate_grand_automata.capture.GachaSummary
import io.github.fate_grand_automata.capture.QuestWarSummary
import io.github.fate_grand_automata.scripts.capture.AccountState
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import java.io.File

private val counterJson = Json { ignoreUnknownKeys = true }

private data class ClearRow(val phase: Long, val clears: Long)

internal class ArchiveCounterIndex(
    private val friends: Set<Long> = setOf(1L),
    private val copies: Map<Long, Long> = emptyMap(),
) {
    fun read(state: AccountState, saved: File? = null): Map<String, Long> {
        if (saved == null) {
            return buildMap {
                for (name in listOf("userQuest", "userGacha")) {
                    val raw = state.rawTables[name] ?: continue
                    runCatching { JsonReader(raw.reader()).use { table(it, name) } }
                }
            }
        }
        return runCatching {
            val result = mutableMapOf<String, Long>()
            var updated: Long? = null
            var snapshot: Long? = null
            saved.bufferedReader().use { source ->
                JsonReader(source).use { reader ->
                    reader.beginObject()
                    while (reader.hasNext()) {
                        when (reader.nextName()) {
                            "lastUpdateTime" -> updated = reader.nextString().toLong()

                            "snapshotTime" -> snapshot = reader.nextString().toLong()

                            "tables" -> {
                                reader.beginObject()
                                while (reader.hasNext()) result.table(reader, reader.nextName())
                                reader.endObject()
                            }

                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                    check(reader.peek() == JsonToken.END_DOCUMENT)
                }
            }
            check(updated == state.lastUpdateTime && snapshot == state.snapshotTime)
            result.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun MutableMap<String, Long>.table(reader: JsonReader, name: String) {
        val quest = name == "userQuest"
        if (!quest && name != "userGacha") return reader.skipValue()
        val clears = hashMapOf<Long, ClearRow>()
        var total = 0L
        var known = true
        reader.beginArray()
        while (reader.hasNext()) {
            var id: Long? = null
            var phase: Long? = 0L
            var count: Long? = null
            reader.beginObject()
            while (reader.hasNext()) {
                when (reader.nextName()) {
                    if (quest) "questId" else "gachaId" -> id = reader.nextString().toLongOrNull()
                    if (quest) "clearNum" else "num" -> count = reader.nextString().toLongOrNull()
                    "questPhase" -> phase = reader.nextString().toLongOrNull()
                    else -> reader.skipValue()
                }
            }
            reader.endObject()
            if (id == null || id <= 0L || count == null || count < 0L || phase == null || phase < 0L) {
                known = false
            } else if (quest) {
                val old = clears[id]
                if (old == null || phase > old.phase || (phase == old.phase && count > old.clears)) {
                    clears[id] = ClearRow(phase, count)
                }
            } else if (id !in friends) {
                if (count > Long.MAX_VALUE - total) known = false else total += count
            }
        }
        reader.endArray()
        if (!known) return
        if (quest) {
            val groups = mutableMapOf<Long, Long>()
            for ((id, row) in clears) {
                val group = copies[id]
                val previous = if (group == null) 0L else groups[group] ?: 0L
                if (row.clears <= previous) continue
                if (group != null) groups[group] = row.clears
                val delta = row.clears - previous
                if (delta > Long.MAX_VALUE - total) return
                total += delta
            }
        }
        put(if (quest) "questClears" else "otherSummons", total)
    }

    companion object {
        fun from(
            gachas: Collection<GachaSummary>,
            wars: Collection<QuestWarSummary> = emptyList(),
        ): ArchiveCounterIndex {
            val friends = gachas.filter { it.type == "friendPoint" }.mapTo(mutableSetOf()) { it.id }
            val copies = mutableMapOf<Long, Long>()
            for (war in wars) {
                if (war.parentWarId != GRAND_DUEL_WAR) continue
                val first = mutableMapOf<String, Long>()
                for (quest in war.quests) {
                    val name = quest.name?.takeIf { it.isNotBlank() } ?: continue
                    copies[quest.id] = first.getOrPut(name) { quest.id }
                }
            }
            return ArchiveCounterIndex(friends.ifEmpty { setOf(1L) }, copies)
        }
    }
}

internal class ArchiveCounterCatalog(val directory: File) {
    private data class Entry(val stamp: List<Long>, val index: ArchiveCounterIndex)
    private val regions = mutableMapOf<String, Entry>()

    @OptIn(ExperimentalSerializationApi::class)
    @Synchronized
    fun get(server: String): ArchiveCounterIndex {
        require(server == "KR" || server == "JP")
        val prefix = if (server == "JP") "jp_" else ""
        val draws = File(directory, "${prefix}nice_gacha_summary.json")
        val wars = File(directory, "${prefix}nice_war_summary.json")
        val stamp = listOf(draws.lastModified(), draws.length(), wars.lastModified(), wars.length())
        regions[server]?.takeIf { it.stamp == stamp }?.let { return it.index }
        val index = ArchiveCounterIndex.from(
            if (!draws.isFile) {
                emptyList()
            } else {
                runCatching {
                    draws.inputStream().buffered().use { counterJson.decodeFromStream<List<GachaSummary>>(it) }
                }.getOrDefault(emptyList())
            },
            if (!wars.isFile) {
                emptyList()
            } else {
                runCatching {
                    wars.inputStream().buffered().use { counterJson.decodeFromStream<List<QuestWarSummary>>(it) }
                }.getOrDefault(emptyList())
            },
        )
        regions[server] = Entry(stamp, index)
        return index
    }
}
