package io.github.fate_grand_automata.scripts.event

import io.github.fate_grand_automata.scripts.weekly.AtlasWeekly
import io.github.fate_grand_automata.scripts.weekly.FieldEnd
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

data class QuestRelease(val type: String, val targetId: Int, val value: Long)

data class EventQuest(val quest: RouteQuest, val openedAt: Long, val closedAt: Long, val releases: List<QuestRelease>)

data class NoPhaseQuest(val id: Int, val name: String)

data class EventQuests(val candidates: List<EventQuest>, val noPhases: List<NoPhaseQuest>)

data class OneTimeQuest(
    val id: Int,
    val name: String,
    val type: String,
    val spot: String,
    val priority: Int,
    val openedAt: Long,
    val closedAt: Long,
    val battlePhases: List<Int>,
    val releases: List<QuestRelease>,
    val warId: Int = 0,
    val consume: Int = 0,
    val ending: Boolean = false,
)

data class EventWar(
    val free: List<EventQuest>,
    val oneTime: List<OneTimeQuest>,
    val highDifficulty: List<EventQuest>,
    val noPhases: List<NoPhaseQuest>,
    val raids: List<EventQuest> = emptyList(),
)

@Serializable
internal class EventWarDto(
    val id: Int = 0,
    val priority: Int = 0,
    val longName: String = "",
    val spots: List<EventSpotDto> = emptyList(),
)

@Serializable
internal class EventSpotDto(
    val id: Int = 0,
    val name: String = "",
    val x: Double = 0.0,
    val y: Double = 0.0,
    val mapId: Int = 0,
    val quests: List<EventQuestDto> = emptyList(),
)

@Serializable
internal class EventQuestDto(
    val id: Int = 0,
    val name: String = "",
    val type: String = "",
    val priority: Int = 0,
    val recommendLv: String = "",
    val consumeType: String = "",
    val consume: Int = 0,
    val afterClear: String = "",
    val openedAt: Long = 0,
    val closedAt: Long = Long.MAX_VALUE,
    val phases: List<Int> = emptyList(),
    val phasesNoBattle: List<Int> = emptyList(),
    val flags: List<String> = emptyList(),
    val giftIcon: String = "",
    val releaseConditions: List<EventReleaseDto> = emptyList(),
)

@Serializable
internal class EventReleaseDto(val type: String = "", val targetId: Int = 0, val value: Long = 0)

object EventQuestParser {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private fun apRepeat(q: EventQuestDto) = q.afterClear == "repeatLast" && q.consumeType == "ap" && q.consume > 0

    private fun route(war: EventWarDto, spot: EventSpotDto, q: EventQuestDto, repeatPhase: Int) = RouteQuest(
        q.id, war.id, war.priority, war.longName, spot.name, q.name, q.consume, "event", q.afterClear,
        enemyDataAvailable = false, repeatPhase = repeatPhase,
        spotId = spot.id, spotX = spot.x, spotY = spot.y, mapId = spot.mapId, recommendLv = q.recommendLv,
    )

    private fun eventQuest(route: RouteQuest, q: EventQuestDto) = EventQuest(
        route,
        q.openedAt,
        q.closedAt,
        q.releaseConditions.map {
            QuestRelease(it.type, it.targetId, it.value)
        },
    )

    fun parse(warJson: String, now: Long): EventQuests {
        val war = json.decodeFromString<EventWarDto>(warJson)
        val candidates = mutableListOf<EventQuest>()
        val noPhases = mutableListOf<NoPhaseQuest>()
        for (spot in war.spots) {
            for (q in spot.quests) {
                val eligible = apRepeat(q) && "displayLoopmark" in q.flags && q.openedAt <= now && now < q.closedAt
                if (!eligible) continue
                val repeatPhase = q.phases.maxOrNull()
                if (repeatPhase == null) {
                    noPhases += NoPhaseQuest(q.id, q.name)
                    continue
                }
                candidates += eventQuest(route(war, spot, q, repeatPhase), q)
            }
        }
        return EventQuests(candidates.distinctBy { it.quest.id }, noPhases)
    }

    fun parseWar(warJson: String): EventWar {
        val war = json.decodeFromString<EventWarDto>(warJson)
        val free = mutableListOf<EventQuest>()
        val high = mutableListOf<EventQuest>()
        val oneTime = mutableListOf<OneTimeQuest>()
        val noPhases = mutableListOf<NoPhaseQuest>()
        val raids = mutableListOf<EventQuest>()
        for (spot in war.spots) {
            for (q in spot.quests) {
                if ("raid" in q.flags) {
                    q.phases.maxOrNull()?.let { raids += eventQuest(route(war, spot, q, it), q) }
                    continue
                }
                if (q.afterClear != "repeatLast") {
                    oneTime += OneTimeQuest(
                        q.id, q.name, q.type, spot.name, q.priority, q.openedAt, q.closedAt,
                        q.phases - q.phasesNoBattle.toSet(),
                        q.releaseConditions.map { QuestRelease(it.type, it.targetId, it.value) },
                        war.id, q.consume,
                        ending =
                        q.phases.isNotEmpty() && q.phases.all { it in q.phasesNoBattle } && q.giftIcon.isNotBlank(),
                    )
                    continue
                }
                if (!apRepeat(q)) continue
                val repeatPhase = q.phases.maxOrNull()
                if (repeatPhase == null) {
                    if ("displayLoopmark" in q.flags) noPhases += NoPhaseQuest(q.id, q.name)
                    continue
                }
                val e = eventQuest(route(war, spot, q, repeatPhase), q)
                if ("displayLoopmark" in q.flags) free += e else high += e
            }
        }
        return EventWar(
            free.distinctBy { it.quest.id },
            oneTime.distinctBy { it.id }.sortedByDescending { it.priority },
            high.distinctBy { it.quest.id },
            noPhases,
            raids.distinctBy { it.quest.id },
        )
    }
}

object EventEnemies {
    fun attach(quest: RouteQuest, phaseJson: String?, fieldAi: ((Int) -> FieldEnd)? = null): RouteQuest {
        if (phaseJson == null) return quest
        return try {
            AtlasWeekly.phase(quest, phaseJson, fieldAi = fieldAi)
        } catch (e: Exception) {
            quest
        }
    }
}
