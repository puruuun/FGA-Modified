package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.event.EventAccountData
import io.github.fate_grand_automata.scripts.event.EventDetail
import io.github.fate_grand_automata.scripts.event.MissionRecord
import io.github.fate_grand_automata.scripts.event.PastEventRecords
import io.github.fate_grand_automata.scripts.event.PointRecord
import io.github.fate_grand_automata.scripts.event.QuestRecord
import io.github.fate_grand_automata.scripts.event.UserBoxGachaEntry
import io.github.fate_grand_automata.scripts.event.UserEventEntry
import io.github.fate_grand_automata.scripts.event.UserMissionEntry
import io.github.fate_grand_automata.scripts.event.UserPointEntry
import io.github.fate_grand_automata.scripts.event.UserRaidEntry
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
    val missions: String?,
    val details: String?,
    val quests: String?,
    val snapshotTime: Long,
    val lastUpdateTime: Long = snapshotTime,
    val rows: MissionRows? = null,
)

internal data class EventMissionAccount(val progress: EventMissionProgress, val snapshotTime: Long)

internal fun eventMissionRawTables(state: AccountState, rows: MissionRows? = null): EventMissionRawTables? {
    val missions = state.rawTables["userEventMission"]
    if (missions == null && rows?.missions == null) return null
    return EventMissionRawTables(
        missions,
        state.rawTables["userEventMissionConditionDetail"],
        state.rawTables["userQuest"],
        state.snapshotTime,
        state.lastUpdateTime,
        rows,
    )
}

internal fun eventMissionAccount(raw: EventMissionRawTables?, wantedQuestIds: Set<Int>): EventMissionAccount? {
    if (raw == null) return null
    val states = HashMap<Int, Int>()
    raw.missions?.byteInputStream()?.use { s ->
        readTable(s, UserEventMissionRow.serializer()) { it.missionId > 0 }.rows.forEach {
            states[it.missionId.toInt()] = it.missionProgressType.toInt()
        }
    }
    raw.rows?.missions?.let { rows ->
        for (i in rows.indices step raw.rows.missionWidth) {
            if (rows[i] > 0) states[rows[i].toInt()] = rows[i + 1].toInt()
        }
    }
    val details = HashMap<Int, Int>()
    fun detail(id: Int, progress: Long) {
        details[id] = maxOf(details[id] ?: 0, progress.clampedInt())
    }
    raw.details?.byteInputStream()?.use { s ->
        readTable(s, UserEventMissionDetailRow.serializer()) { it.conditionDetailId > 0 }.rows.forEach {
            detail(it.conditionDetailId.toInt(), it.progressNum)
        }
    }
    raw.rows?.details?.let { rows ->
        for (i in rows.indices step 2) {
            if (rows[i] > 0) detail(rows[i].toInt(), rows[i + 1])
        }
    }
    val clears = HashMap<Int, Int>()
    val phases = HashMap<Int, Int>()
    fun quest(id: Int, count: Long, phase: Long) {
        clears[id] = maxOf(clears[id] ?: 0, count.clampedInt())
        phases[id] = maxOf(phases[id] ?: 0, phase.clampedInt())
    }
    raw.quests?.byteInputStream()?.use { s ->
        readTable(s, UserQuestClearRow.serializer()) { it.questId.toInt() in wantedQuestIds }.rows.forEach {
            quest(it.questId.toInt(), it.clearNum, it.questPhase)
        }
    }
    raw.rows?.quests?.let { rows ->
        for (i in rows.indices step 3) {
            val id = rows[i].toInt()
            if (id in wantedQuestIds) quest(id, rows[i + 1], rows[i + 2])
        }
    }
    return EventMissionAccount(EventMissionProgress(states, details, clears, phases), raw.snapshotTime)
}

@Serializable
internal data class UserEventRow(val eventId: Long = 0, val createdAt: Long = 0)

@Serializable
internal data class UserEventPointRow(val eventId: Long = 0, val groupId: Long = 0, val value: Long = 0)

@Serializable
internal data class UserEventRaidRow(val eventId: Long = 0, val day: Long = 0, val damage: Long = 0)

@Serializable
internal data class UserEventMissionStampRow(
    val missionId: Long = 0,
    val missionProgressType: Long = 0,
    val updatedAt: Long = 0,
)

@Serializable
internal data class UserItemRow(val itemId: Long = 0, val num: Long = 0)

@Serializable
internal data class UserBoxGachaRow(
    val boxGachaId: Long = 0,
    val resetNum: Long = 0,
    val drawNum: Long = 0,
    val boxIndex: Long = 0,
)

internal class EventInfoRawTables(
    val events: String?,
    val points: String?,
    val raids: String?,
    val missions: String?,
    val quests: String?,
    val items: String?,
    val snapshotTime: Long,
    val boxGacha: String? = null,
    val missionStamps: LongArray? = null,
)

internal fun eventInfoRawTables(state: AccountState, rows: MissionRows? = null): EventInfoRawTables? {
    val events = state.rawTables["userEvent"] ?: return null
    return EventInfoRawTables(
        events,
        state.rawTables["userEventPoint"],
        state.rawTables["userEventRaid"],
        state.rawTables["userEventMission"],
        state.rawTables["userQuest"],
        state.rawTables["userItem"],
        state.snapshotTime,
        state.rawTables["userBoxGacha"],
        rows?.stamps,
    )
}

private fun Long.clampedInt() = coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

internal fun readUserItems(raw: EventInfoRawTables, itemIds: Set<Long>): Map<Long, Long> {
    val items = HashMap<Long, Long>()
    if (itemIds.isNotEmpty()) {
        raw.items?.byteInputStream()?.use { s ->
            readTable(s, UserItemRow.serializer()) { it.itemId in itemIds }.rows.forEach { items[it.itemId] = it.num }
        }
    }
    return items
}

internal fun readUserBoxGacha(raw: EventInfoRawTables, wanted: (Int) -> Boolean): Map<Int, UserBoxGachaEntry> {
    val boxGacha = HashMap<Int, UserBoxGachaEntry>()
    raw.boxGacha?.byteInputStream()?.use { s ->
        readTable(s, UserBoxGachaRow.serializer()) { wanted(it.boxGachaId.clampedInt()) }.rows.forEach {
            boxGacha[it.boxGachaId.clampedInt()] = UserBoxGachaEntry(
                it.boxGachaId.clampedInt(),
                it.resetNum.clampedInt(),
                it.drawNum.clampedInt(),
                it.boxIndex.clampedInt(),
            )
        }
    }
    return boxGacha
}

internal fun eventAccountData(
    raw: EventInfoRawTables,
    eventId: Int?,
    questIds: Set<Int> = emptySet(),
    itemIds: Set<Long> = emptySet(),
    lotteryIds: Set<Int> = emptySet(),
): EventAccountData {
    fun Long.int() = coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    val events = raw.events?.byteInputStream()?.use { s ->
        readTable(s, UserEventRow.serializer()) {
            it.eventId > 0
        }.rows.map { UserEventEntry(it.eventId.int(), it.createdAt) }
    }.orEmpty()
    if (eventId == null) return EventAccountData(events = events)
    val points = raw.points?.byteInputStream()?.use { s ->
        readTable(s, UserEventPointRow.serializer()) { it.eventId.toInt() == eventId }.rows
            .map { UserPointEntry(it.eventId.int(), it.groupId.int(), it.value) }
    }.orEmpty()
    val raids = raw.raids?.byteInputStream()?.use { s ->
        readTable(s, UserEventRaidRow.serializer()) { it.eventId.toInt() == eventId }.rows
            .map { UserRaidEntry(it.eventId.int(), it.day, it.damage) }
    }.orEmpty()
    val missions = raw.missionStamps?.let { rows ->
        buildList {
            for (i in rows.indices step 3) {
                val id = rows[i]
                if (id > 0 && id / 1000 == eventId.toLong()) {
                    add(UserMissionEntry(id.int(), rows[i + 1].int(), rows[i + 2]))
                }
            }
        }
    } ?: raw.missions?.byteInputStream()?.use { s ->
        readTable(s, UserEventMissionStampRow.serializer()) {
            it.missionId > 0 &&
                it.missionId / 1000 == eventId.toLong()
        }
            .rows.map { UserMissionEntry(it.missionId.int(), it.missionProgressType.int(), it.updatedAt) }
    }.orEmpty()
    val clears = HashMap<Int, Int>()
    if (questIds.isNotEmpty()) {
        raw.quests?.byteInputStream()?.use { s ->
            readTable(s, UserQuestClearRow.serializer()) { it.questId.toInt() in questIds }.rows.forEach {
                val id = it.questId.toInt()
                clears[id] = maxOf(clears[id] ?: 0, it.clearNum.int())
            }
        }
    }
    val items = readUserItems(raw, itemIds)
    val boxGacha = readUserBoxGacha(raw) { it in lotteryIds }
    return EventAccountData(events, points, raids, missions, clears, items, boxGacha)
}

@Serializable
internal data class UserEventPointTimeRow(val eventId: Long = 0, val createdAt: Long = 0, val updatedAt: Long = 0)

@Serializable
internal data class UserEventMissionTimeRow(val missionId: Long = 0, val createdAt: Long = 0, val updatedAt: Long = 0)

@Serializable
internal data class UserQuestTimeRow(
    val questId: Long = 0,
    val clearNum: Long = 0,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

internal fun pastEventRecords(raw: EventInfoRawTables): PastEventRecords {
    fun Long.int() = coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    val events = eventAccountData(raw, null).events
    val points = raw.points?.byteInputStream()?.use { s ->
        readTable(s, UserEventPointTimeRow.serializer()) { it.eventId > 0 }.rows
            .map { PointRecord(it.eventId.int(), it.createdAt, it.updatedAt) }
    }.orEmpty()
    val missions = raw.missions?.byteInputStream()?.use { s ->
        readTable(s, UserEventMissionTimeRow.serializer()) { it.missionId > 0 }.rows
            .map { MissionRecord(it.missionId.int(), it.createdAt, it.updatedAt) }
    }.orEmpty()
    val quests = raw.quests?.byteInputStream()?.use { s ->
        readTable(s, UserQuestTimeRow.serializer()) { it.questId > 0 }.rows
            .map { QuestRecord(it.questId.int(), it.clearNum.int(), it.createdAt, it.updatedAt) }
    }.orEmpty()
    return PastEventRecords(events, points, missions, quests)
}

internal fun runningEventAccountData(raw: EventInfoRawTables, detail: EventDetail): EventAccountData = eventAccountData(
    raw,
    detail.id,
    emptySet(),
    detail.lotteries.map { it.costItemId }.toSet(),
    detail.lotteries.map { it.id }.toSet(),
)
