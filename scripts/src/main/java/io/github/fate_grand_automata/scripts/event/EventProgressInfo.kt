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

data class BoxPosition(val box: Int, val drawn: Int)

data class BoxProgress(
    val currentBox: Int,
    val drawn: Int,
    val boxSize: Int,
    val total: BoxPosition,
    val totalBoxSize: Int,
)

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
    val boxProgress: BoxProgress? = null,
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

    fun boxProgress(lottery: DetailLottery, row: UserBoxGachaEntry, spins: Long): BoxProgress? {
        val sizes = lottery.boxSizes.filterValues { it > 0 }.toSortedMap()
        if (sizes.isEmpty() || row.resetNum < 1) return null
        val lastIndex = sizes.lastKey()
        fun sizeAt(index: Int) = sizes[index] ?: sizes.getValue(lastIndex)
        fun nextIndex(index: Int) = sizes.keys.firstOrNull { it > index } ?: if (lottery.limited) null else lastIndex
        val startSize = sizeAt(row.boxIndex)
        val start = row.drawNum.coerceIn(0, startSize)
        var box = row.resetNum
        var index = row.boxIndex
        var drawn = start
        var left = spins.coerceAtLeast(0)
        while (true) {
            val size = sizeAt(index)
            val room = (size - drawn).toLong()
            if (left <= room) {
                drawn += left.toInt()
                break
            }
            left -= room
            val next = nextIndex(index)
            if (next == null) {
                drawn = size
                break
            }
            if (next == index) {
                val extra = (left - 1) / size
                box += (extra + 1).coerceAtMost((Int.MAX_VALUE - box).toLong()).toInt()
                drawn = (left - extra * size).toInt()
                break
            }
            box++
            index = next
            drawn = 0
        }
        return BoxProgress(row.resetNum, start, startSize, BoxPosition(box, drawn), sizeAt(index))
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
            val boxProgress = account?.boxGacha?.get(lottery.id)?.let { boxProgress(lottery, it, draws ?: 0L) }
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
                boxProgress = boxProgress,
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
