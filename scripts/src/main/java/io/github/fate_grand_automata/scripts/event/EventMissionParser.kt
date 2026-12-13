package io.github.fate_grand_automata.scripts.event

import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.RouteMission
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

enum class PartyNoteKind { Servant, Class }

data class PartyNote(val kind: PartyNoteKind, val ids: Set<Int>)

data class MissionGates(
    val openAt: Long? = null,
    val missionIds: Set<Int> = emptySet(),
    val questIds: Set<Int> = emptySet(),
    val unknown: List<String> = emptyList(),
)

data class EventMission(
    val id: Int,
    val name: String,
    val dispNo: Int,
    val startedAt: Long,
    val endedAt: Long,
    val closedAt: Long,
    val route: RouteMission,
    val detailId: Int?,
    val gates: MissionGates,
    val partyNote: PartyNote?,
    val manualReason: String?,
) {
    val meta: Boolean get() = route.meta
}

data class EventMissions(
    val eventId: Int,
    val name: String,
    val missions: List<EventMission>,
    val randomCount: Int,
    val usedJp: Boolean,
)

@Serializable
internal class EventDto(val id: Int = 0, val name: String = "", val missions: List<EventMissionDto> = emptyList())

@Serializable
internal class EventMissionDto(
    val id: Int = 0,
    val name: String = "",
    val dispNo: Int = 0,
    val startedAt: Long = 0,
    val endedAt: Long = Long.MAX_VALUE,
    val closedAt: Long = Long.MAX_VALUE,
    val conds: List<EventCondDto> = emptyList(),
)

@Serializable
internal class EventCondDto(
    val missionProgressType: String = "",
    val condType: String = "",
    val targetIds: List<Int> = emptyList(),
    val targetNum: Long = 1,
    val details: List<EventDetailDto> = emptyList(),
)

@Serializable
internal class EventDetailDto(
    val id: Int = 0,
    val missionCondType: Int = 0,
    val logicType: Int = 0,
    val targetIds: List<Int> = emptyList(),
    val addTargetIds: List<Int> = emptyList(),
    val targetQuestIndividualities: List<EventIdDto> = emptyList(),
    val conditionLinkType: String = "",
    val targetEventIds: List<Int> = emptyList(),
)

@Serializable
internal class EventIdDto(val id: Int = 0)

object EventMissionParser {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    fun parse(krJson: String, jpJson: String? = null): EventMissions {
        val kr = json.decodeFromString<EventDto>(krJson)
        if (kr.missions.isNotEmpty() || jpJson == null) return build(kr, kr, false)
        val jp = json.decodeFromString<EventDto>(jpJson)
        return if (jp.missions.isEmpty()) build(kr, kr, false) else build(kr, jp, true)
    }

    private fun isRandom(m: EventMissionDto) = m.conds.any { c ->
        c.condType == "startRandomMission" || c.details.any { it.conditionLinkType == "randomMissionStart" }
    }

    private fun build(event: EventDto, source: EventDto, usedJp: Boolean): EventMissions {
        val random = source.missions.count { isRandom(it) }
        val missions = source.missions.filterNot { isRandom(it) }.map { mission(event.id, it) }
        return EventMissions(event.id, event.name, missions, random, usedJp)
    }

    private class Parsed(
        val kind: MissionKind = MissionKind.Unsupported,
        val ids: Set<Int> = emptySet(),
        val traits: Set<Int> = emptySet(),
        val detailId: Int? = null,
        val note: PartyNote? = null,
        val manual: String? = null,
        val meta: Boolean = false,
    )

    private fun gates(conds: List<EventCondDto>): MissionGates {
        var openAt: Long? = null
        val missions = mutableSetOf<Int>()
        val quests = mutableSetOf<Int>()
        val unknown = mutableListOf<String>()
        for (c in conds) {
            when (c.condType) {
                "date" -> openAt = maxOf(openAt ?: Long.MIN_VALUE, c.targetNum)
                "eventMissionAchieve" -> missions += c.targetIds
                "questClear", "questClearPhase" -> quests += c.targetIds
                else -> unknown += c.condType
            }
        }
        return MissionGates(openAt, missions, quests, unknown)
    }

    private fun detail(eventId: Int, d: EventDetailDto): Parsed {
        val accepted = d.logicType == 1 && d.addTargetIds.isEmpty() &&
            d.conditionLinkType in setOf("masterMissionStart", "missionStart") &&
            (d.targetEventIds.isEmpty() || d.targetEventIds == listOf(eventId))
        if (!accepted) return Parsed(manual = "detail form")
        val traits = d.targetQuestIndividualities.map { it.id }.toSet()
        val ids = d.targetIds.toSet()
        return when (d.missionCondType) {
            1 -> Parsed(MissionKind.EnemyId, ids, traits, d.id)
            2 -> Parsed(MissionKind.EnemyTraitAny, ids, traits, d.id)
            13 -> Parsed(MissionKind.EnemyTraitAll, ids, traits, d.id)
            14 -> Parsed(MissionKind.EnemyClass, ids, traits, d.id)
            15 -> Parsed(MissionKind.ServantClass, ids, traits, d.id)
            10 -> Parsed(MissionKind.QuestClear, ids, detailId = d.id)
            22 -> Parsed(MissionKind.QuestClear, detailId = d.id, note = PartyNote(PartyNoteKind.Servant, ids))
            18 -> Parsed(MissionKind.QuestClear, detailId = d.id, note = PartyNote(PartyNoteKind.Class, ids))
            12, 8 -> Parsed(manual = "loot", detailId = d.id)
            else -> Parsed(manual = "type ${d.missionCondType}", detailId = d.id)
        }
    }

    private fun clear(eventId: Int, c: EventCondDto?): Parsed = when {
        c == null -> Parsed(manual = "clear conds")

        c.condType == "questClear" || c.condType == "questClearPhase" ->
            if (c.details.isEmpty()) {
                Parsed(
                    MissionKind.QuestClear,
                    c.targetIds.toSet(),
                )
            } else {
                Parsed(manual = "detail form")
            }

        c.condType == "missionConditionDetail" -> when {
            c.details.size > 1 -> Parsed(manual = "multiple details")
            c.details.isEmpty() -> Parsed(manual = "detail form")
            else -> detail(eventId, c.details.single())
        }

        c.condType == "eventMissionClear" -> Parsed(meta = true)

        c.condType == "eventMissionAchieve" -> Parsed(manual = "mission count")

        else -> Parsed(manual = c.condType)
    }

    private fun mission(eventId: Int, m: EventMissionDto): EventMission {
        val c = m.conds.filter { it.missionProgressType == "clear" }.singleOrNull()
        val p = clear(eventId, c)
        val route = RouteMission(
            m.id,
            m.name,
            (c?.targetNum ?: 1).coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
            if (p.manual != null) MissionKind.Unsupported else p.kind,
            p.ids,
            questTraits = p.traits,
            meta = p.meta,
        )
        return EventMission(
            m.id, m.name, m.dispNo, m.startedAt, m.endedAt, m.closedAt, route, p.detailId,
            gates(m.conds.filter { it.missionProgressType != "clear" }), p.note, p.manual,
        )
    }
}
