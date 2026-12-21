package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.scripts.event.EventAccountData
import io.github.fate_grand_automata.scripts.event.EventDetail
import io.github.fate_grand_automata.scripts.event.EventInfo

internal data class RouletteLine(val eventId: Long, val box: Int, val drawn: Int, val size: Int)

internal suspend fun homeRouletteLines(
    raw: EventInfoRawTables,
    running: List<BasicEvent>,
    detailOf: suspend (eventId: Int) -> EventDetail?,
): List<RouletteLine> {
    if (running.isEmpty() || readUserBoxGacha(raw) { true }.isEmpty()) return emptyList()
    return running.flatMap { event ->
        val detail = detailOf(event.id) ?: return@flatMap emptyList()
        val account = EventAccountData(
            items = readUserItems(raw, detail.lotteries.map { it.costItemId }.toSet()),
            boxGacha = readUserBoxGacha(raw) { id -> detail.lotteries.any { it.id == id } },
        )
        EventInfo.lotteries(detail, account).mapNotNull { lottery ->
            lottery.boxProgress?.let { RouletteLine(event.id.toLong(), it.total.box, it.total.drawn, it.totalBoxSize) }
        }
    }
}
