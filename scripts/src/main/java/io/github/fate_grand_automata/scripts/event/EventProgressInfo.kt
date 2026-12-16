package io.github.fate_grand_automata.scripts.event

data class PointGroupProgress(
    val groupId: Int,
    val name: String,
    val totalSteps: Int,
    val lastPoint: Long,
    val points: Long?,
    val achievedSteps: Int?,
    val nextReward: PointReward?,
    val remaining: Long?,
)

enum class BoxState { NotConfirmed }

data class LotteryProgress(
    val lotteryId: Int,
    val itemId: Long,
    val costPerDraw: Int,
    val held: Long?,
    val draws: Long?,
    val limited: Boolean,
    val box: BoxState = BoxState.NotConfirmed,
    val drawsPerBox: Int? = null,
    val boxes: Long? = null,
    val extraDraws: Long? = null,
)

data class EventInfoProgress(
    val eventId: Int,
    val kinds: List<EventKind>,
    val missionCount: Int,
    val points: List<PointGroupProgress>,
    val lotteries: List<LotteryProgress>,
)

object EventInfo {
    fun points(detail: EventDetail, account: EventAccountData?): List<PointGroupProgress> {
        val byGroup = detail.rewards.groupBy { it.groupId }.toSortedMap()
        val values = account?.points?.filter { it.eventId == detail.id }
            ?.groupBy { it.groupId }
            ?.mapValues { (_, rows) -> rows.maxOf { it.value } }
        return byGroup.map { (groupId, group) ->
            val steps = group.sortedBy { it.point }
            val value = values?.let { it[groupId] ?: 0L }
            val achieved = value?.let { v -> steps.count { v >= it.point } }
            val next = value?.let { v -> steps.firstOrNull { it.point > v } }
            PointGroupProgress(
                groupId,
                detail.pointGroupNames[groupId].orEmpty(),
                steps.size,
                steps.last().point,
                value,
                achieved,
                next,
                if (value != null && next != null) next.point - value else null,
            )
        }
    }

    fun lotteries(detail: EventDetail, account: EventAccountData?): List<LotteryProgress> =
        detail.lotteries.map { lottery ->
            val held = account?.let { it.items[lottery.costItemId] ?: 0L }
            val draws = if (held != null && lottery.costAmount > 0) held / lottery.costAmount else null
            val perBox = lottery.boxSizes.maxByOrNull { it.key }?.value?.takeIf { it > 0 }
            val totalBoxes = lottery.boxSizes.size.toLong()
            val rounds = if (draws != null && perBox != null) {
                val full = draws / perBox
                if (lottery.limited && full >= totalBoxes) totalBoxes to 0L else full to draws % perBox
            } else {
                null
            }
            LotteryProgress(
                lottery.id,
                lottery.costItemId,
                lottery.costAmount,
                held,
                draws,
                lottery.limited,
                drawsPerBox = perBox,
                boxes = rounds?.first,
                extraDraws = rounds?.second,
            )
        }

    fun progress(detail: EventDetail, account: EventAccountData?) = EventInfoProgress(
        detail.id,
        detail.kinds,
        detail.missions.size,
        points(detail, account),
        lotteries(detail, account),
    )
}
