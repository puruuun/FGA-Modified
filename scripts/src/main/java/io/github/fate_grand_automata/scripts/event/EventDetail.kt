package io.github.fate_grand_automata.scripts.event

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class EventKind { Mission, Point, Lottery }

data class RewardGift(val type: String, val objectId: Long, val num: Long)

data class PointReward(val groupId: Int, val point: Long, val gifts: List<RewardGift>)

data class DetailMission(val id: Int, val name: String, val dispNo: Int)

data class DetailLottery(
    val id: Int,
    val costItemId: Long,
    val costAmount: Int,
    val limited: Boolean,
    val boxIndexes: List<Int>,
    val boxSizes: Map<Int, Int> = emptyMap(),
)

data class EventDetail(
    val id: Int,
    val name: String,
    val warIds: List<Int>,
    val missions: List<DetailMission>,
    val rewards: List<PointReward>,
    val pointGroupNames: Map<Int, String>,
    val lotteries: List<DetailLottery>,
) {
    val kinds: List<EventKind>
        get() = buildList {
            if (missions.isNotEmpty()) add(EventKind.Mission)
            if (rewards.isNotEmpty()) add(EventKind.Point)
            if (lotteries.isNotEmpty()) add(EventKind.Lottery)
        }
}

@Serializable
private class DetailRow(
    val id: Int = 0,
    val name: String = "",
    val warIds: List<Int> = emptyList(),
    val missions: List<MissionRow> = emptyList(),
    val rewards: List<RewardRow> = emptyList(),
    val pointGroups: List<PointGroupRow> = emptyList(),
    val lotteries: List<LotteryRow> = emptyList(),
)

@Serializable
private class MissionRow(val id: Int = 0, val name: String = "", val dispNo: Int = 0)

@Serializable
private class GiftRow(val type: String = "", val objectId: Long = 0, val num: Long = 0)

@Serializable
private class RewardRow(val groupId: Int = 0, val point: Long = 0, val gifts: List<GiftRow> = emptyList())

@Serializable
private class PointGroupRow(val groupId: Int = 0, val name: String = "")

@Serializable
private class CostItemRow(val id: Long = 0)

@Serializable
private class CostRow(val item: CostItemRow = CostItemRow(), val amount: Int = 0)

@Serializable
private class BoxRow(val boxIndex: Int = 0, val maxNum: Int = 0)

@Serializable
private class LotteryRow(
    val id: Int = 0,
    val cost: CostRow = CostRow(),
    val limited: Boolean = false,
    val boxes: List<BoxRow> = emptyList(),
)

object EventDetailParser {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    fun parse(text: String): EventDetail {
        val row = json.decodeFromString<DetailRow>(text)
        return EventDetail(
            row.id,
            row.name,
            row.warIds,
            row.missions.map { DetailMission(it.id, it.name, it.dispNo) },
            row.rewards.map { r ->
                PointReward(r.groupId, r.point, r.gifts.map { RewardGift(it.type, it.objectId, it.num) })
            },
            row.pointGroups.associate { it.groupId to it.name },
            row.lotteries.map { l ->
                DetailLottery(
                    l.id,
                    l.cost.item.id,
                    l.cost.amount,
                    l.limited,
                    l.boxes.map { it.boxIndex }.distinct(),
                    l.boxes.groupBy { it.boxIndex }.mapValues { (_, rows) -> rows.sumOf { it.maxNum } },
                )
            },
        )
    }

    fun parseOrNull(text: String): EventDetail? = runCatching { parse(text) }.getOrNull()
}
