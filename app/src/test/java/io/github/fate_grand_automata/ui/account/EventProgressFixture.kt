package io.github.fate_grand_automata.ui.account

import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.scripts.event.DetailMission
import io.github.fate_grand_automata.scripts.event.EventAccountData
import io.github.fate_grand_automata.scripts.event.EventDetail
import io.github.fate_grand_automata.scripts.event.EventDetailParser
import io.github.fate_grand_automata.scripts.event.EventInfo
import io.github.fate_grand_automata.scripts.event.PointReward
import io.github.fate_grand_automata.scripts.event.RewardGift
import io.github.fate_grand_automata.scripts.event.UserBoxGachaEntry
import io.github.fate_grand_automata.scripts.event.UserPointEntry
import java.io.File

internal object EventProgressFixture {
    fun detail(id: Int) =
        EventDetailParser.parse(File("../scripts/src/test/resources/eventinfo/ev_$id.json").readText())

    val running80639 = BasicEvent(80639, "GUNMA", "eventQuest", 1_794_000_000, 1_796_000_000, listOf(1))
    val running80586 = BasicEvent(80586, "ROULETTE", "eventQuest", 1_794_000_000, 1_796_000_000, listOf(1))
    val running80520 = BasicEvent(80520, "EXCHANGE", "eventQuest", 1_794_000_000, 1_796_000_000, listOf(1))

    fun ready(detail: EventDetail, account: EventAccountData?) = EventInfoState.Ready(
        detail,
        EventInfo.progress(detail, account),
        hasAccount = account != null,
        cacheOnly = false,
    )

    fun pointAccount(detail: EventDetail, value: Long) =
        EventAccountData(points = listOf(UserPointEntry(detail.id, detail.rewards.first().groupId, value)))

    fun lotteryAccount(detail: EventDetail, coins: Long, box: UserBoxGachaEntry? = null) = EventAccountData(
        items = mapOf(detail.lotteries.first().costItemId to coins),
        boxGacha = box?.let { mapOf(it.lotteryId to it) }.orEmpty(),
    )

    val missionAndPoint = EventDetail(
        id = 7,
        name = "미션과 포인트",
        warIds = emptyList(),
        missions = listOf(DetailMission(7001, "m1", 1)),
        rewards = listOf(
            PointReward(0, 100, listOf(RewardGift("item", 6001, 3))),
            PointReward(0, 500, listOf(RewardGift("item", 6001, 10))),
        ),
        pointGroupNames = emptyMap(),
        lotteries = emptyList(),
    )
}
