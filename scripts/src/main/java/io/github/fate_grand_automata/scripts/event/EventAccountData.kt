package io.github.fate_grand_automata.scripts.event

data class UserEventEntry(val eventId: Int, val createdAt: Long)

data class UserPointEntry(val eventId: Int, val groupId: Int, val value: Long)

data class UserRaidEntry(val eventId: Int, val day: Long, val damage: Long)

data class UserMissionEntry(val missionId: Int, val progressType: Int, val updatedAt: Long)

data class UserBoxGachaEntry(val lotteryId: Int, val resetNum: Int, val drawNum: Int, val boxIndex: Int)

data class EventAccountData(
    val events: List<UserEventEntry> = emptyList(),
    val points: List<UserPointEntry> = emptyList(),
    val raids: List<UserRaidEntry> = emptyList(),
    val missions: List<UserMissionEntry> = emptyList(),
    val questClears: Map<Int, Int> = emptyMap(),
    val items: Map<Long, Long> = emptyMap(),
    val boxGacha: Map<Int, UserBoxGachaEntry> = emptyMap(),
)
