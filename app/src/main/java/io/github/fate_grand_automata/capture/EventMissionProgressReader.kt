package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import kotlinx.serialization.Serializable
import io.github.fate_grand_automata.scripts.event.EventProgress as EventMissionProgress

@Serializable
internal data class UserEventMissionRow(val missionId: Long = 0, val missionProgressType: Long = 0)

@Serializable
internal data class UserEventMissionDetailRow(
    val conditionDetailId: Long = 0,
    val progressNum: Long = 0,
    val missionTargetId: Long = 0,
)

@Serializable
internal data class UserQuestClearRow(val questId: Long = 0, val clearNum: Long = 0, val questPhase: Long = 0)

internal class EventMissionRawTables(
    val missions: String,
    val details: String?,
    val quests: String?,
    val snapshotTime: Long,
    val lastUpdateTime: Long = snapshotTime,
)

internal data class EventMissionAccount(val progress: EventMissionProgress, val snapshotTime: Long)

internal fun eventMissionRawTables(state: AccountState): EventMissionRawTables? {
    val missions = state.rawTables["userEventMission"] ?: return null
    return EventMissionRawTables(
        missions,
        state.rawTables["userEventMissionConditionDetail"],
        state.rawTables["userQuest"],
        state.snapshotTime,
        state.lastUpdateTime,
    )
}

internal fun eventMissionAccount(raw: EventMissionRawTables?, wantedQuestIds: Set<Int>): EventMissionAccount? {
    if (raw == null) return null
    val states = HashMap<Int, Int>()
    raw.missions.byteInputStream().use { s ->
        readTable(s, UserEventMissionRow.serializer()) { it.missionId > 0 }.rows.forEach {
            states[it.missionId.toInt()] = it.missionProgressType.toInt()
        }
    }
    val details = HashMap<Int, Int>()
    raw.details?.byteInputStream()?.use { s ->
        readTable(s, UserEventMissionDetailRow.serializer()) { it.conditionDetailId > 0 }.rows.forEach {
            val id = it.conditionDetailId.toInt()
            details[id] = maxOf(details[id] ?: 0, it.progressNum.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
        }
    }
    val clears = HashMap<Int, Int>()
    val phases = HashMap<Int, Int>()
    raw.quests?.byteInputStream()?.use { s ->
        readTable(s, UserQuestClearRow.serializer()) { it.questId.toInt() in wantedQuestIds }.rows.forEach {
            val id = it.questId.toInt()
            clears[id] = maxOf(clears[id] ?: 0, it.clearNum.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
            phases[id] = maxOf(phases[id] ?: 0, it.questPhase.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
        }
    }
    return EventMissionAccount(EventMissionProgress(states, details, clears, phases), raw.snapshotTime)
}
