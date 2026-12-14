package io.github.fate_grand_automata.scripts.event

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeToSequence
import java.io.InputStream

@Serializable
private class ExportQuestDto(val id: Int = 0)

@Serializable
private class ExportSpotDto(val quests: List<ExportQuestDto> = emptyList())

@Serializable
private class ExportWarDto(val id: Int = 0, val spots: List<ExportSpotDto> = emptyList())

@Serializable
private class StoredWarDto(val id: Int = 0, val quests: List<Int> = emptyList())

@Serializable
private class StoredIndexDto(val version: Int = 0, val wars: List<StoredWarDto> = emptyList())

class WarQuestIndex(val questsByWar: Map<Int, List<Int>>) {
    private val warsByQuest: Map<Int, List<Int>> = HashMap<Int, MutableList<Int>>().also { map ->
        for ((war, quests) in questsByWar) {
            for (quest in quests) map.getOrPut(quest) { mutableListOf() }.add(war)
        }
    }

    val questCount get() = warsByQuest.size

    fun warsOf(questId: Int): List<Int> = warsByQuest[questId].orEmpty()

    fun encode(): String = json.encodeToString(
        StoredIndexDto.serializer(),
        StoredIndexDto(
            VERSION,
            questsByWar.entries.sortedBy { it.key }.map { (war, quests) -> StoredWarDto(war, quests.sorted()) },
        ),
    )

    companion object {
        const val VERSION = 1

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

        fun wantedWars(events: List<BasicEvent>): Set<Int> =
            events.filter { EventListing.qualifies(it) }.flatMap { it.warIds }.toSet()

        @OptIn(ExperimentalSerializationApi::class)
        fun parse(input: InputStream, wanted: Set<Int>): WarQuestIndex? = try {
            val kept = LinkedHashMap<Int, List<Int>>()
            for (war in json.decodeToSequence(input, ExportWarDto.serializer(), DecodeSequenceMode.ARRAY_WRAPPED)) {
                if (war.id !in wanted) continue
                kept[war.id] = war.spots.flatMap { spot -> spot.quests.map { it.id } }.filter { it > 0 }.distinct()
            }
            WarQuestIndex(kept)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IllegalStateException) {
            null
        }

        fun decode(text: String): WarQuestIndex? = try {
            val dto = json.decodeFromString(StoredIndexDto.serializer(), text)
            if (dto.version != VERSION) null else WarQuestIndex(dto.wars.associate { it.id to it.quests })
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
