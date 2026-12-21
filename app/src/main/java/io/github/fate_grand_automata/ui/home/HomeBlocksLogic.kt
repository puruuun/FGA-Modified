package io.github.fate_grand_automata.ui.home

import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.capture.EventProgress
import io.github.fate_grand_automata.capture.RouletteLine
import io.github.fate_grand_automata.capture.RunningEventsResult
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.scripts.event.EventListing

internal const val SECONDS_PER_HOUR = 3600L
internal const val SECONDS_PER_DAY = 24 * SECONDS_PER_HOUR
internal const val RANKING_WINDOW = 100
internal const val RANKING_SIZE = 4
internal const val LATEST_RUNS = 4
internal const val LIMIT_RUNS_KEY = "limit_runs"
internal const val ABORT_KEY = "abort"

internal data class TimeLeft(val days: Int, val hours: Int) {
    val underOneHour get() = days == 0 && hours == 0
}

internal fun timeLeft(endedAt: Long, now: Long): TimeLeft {
    val left = (endedAt - now).coerceAtLeast(0)
    return TimeLeft((left / SECONDS_PER_DAY).toInt(), (left % SECONDS_PER_DAY / SECONDS_PER_HOUR).toInt())
}

internal data class EventColumn(val server: String, val running: List<BasicEvent>, val next: BasicEvent?)

internal data class AccountEventProgress(
    val server: String,
    val id: String,
    val name: String,
    val updatedAt: Long,
    val events: List<EventProgress>,
    val roulette: List<RouletteLine> = emptyList(),
)

internal data class HomeEventsState(
    val columns: List<EventColumn>,
    val nowSeconds: Long,
    val progress: List<AccountEventProgress> = emptyList(),
)

internal sealed interface EventProgressLine {
    data object None : EventProgressLine
    data object NoRecord : EventProgressLine
    data class Record(val points: Long, val max: Long?, val accountName: String?) : EventProgressLine {
        val fraction get() = if (max != null && max > 0) (points.toFloat() / max).coerceIn(0f, 1f) else null
        val percent get() = fraction?.let { (it * 100).toInt() }
    }
}

internal fun eventProgressLine(server: String, eventId: Int, progress: List<AccountEventProgress>): EventProgressLine {
    val accounts = progress.filter { it.server == server }
    if (accounts.isEmpty()) return EventProgressLine.None
    val best = accounts.mapNotNull { account ->
        account.events.firstOrNull { it.eventId == eventId.toLong() }?.let { account to it }
    }.maxByOrNull { it.first.updatedAt } ?: return EventProgressLine.NoRecord
    return EventProgressLine.Record(
        best.second.points,
        best.second.max,
        best.first.name.takeIf { accounts.size >= 2 },
    )
}

internal data class EventRouletteLine(val box: Int, val drawn: Int, val size: Int, val accountName: String?)

internal fun eventRouletteLine(server: String, eventId: Int, progress: List<AccountEventProgress>): EventRouletteLine? {
    val accounts = progress.filter { it.server == server }
    val best = accounts.mapNotNull { account ->
        account.roulette.firstOrNull { it.eventId == eventId.toLong() }?.let { account to it }
    }.maxByOrNull { it.first.updatedAt } ?: return null
    return EventRouletteLine(
        best.second.box,
        best.second.drawn,
        best.second.size,
        best.first.name.takeIf { accounts.size >= 2 },
    )
}

internal fun eventColumns(results: List<RunningEventsResult>): List<EventColumn> = results.mapNotNull { result ->
    result.events?.let { EventColumn(result.server, it.running, it.next) }
}

internal suspend fun loadHomeEvents(
    chosenServers: List<String>,
    accountServers: Collection<String>,
    nowSeconds: Long,
    loadRunning: suspend (server: String, nowSeconds: Long) -> RunningEventsResult,
): HomeEventsState {
    val servers = EventListing.serversToShow(chosenServers, accountServers)
    return HomeEventsState(eventColumns(servers.map { loadRunning(it, nowSeconds) }), nowSeconds)
}

internal data class ScriptRank(val configName: String, val sessions: Int, val totalRuns: Int, val newestEndedAt: Long)

internal fun mostRunScripts(
    entries: List<BattleLogEntry>,
    window: Int = RANKING_WINDOW,
    size: Int = RANKING_SIZE,
): List<ScriptRank> = entries.sortedByDescending { it.endedAt }
    .take(window)
    .groupBy { it.configName }
    .map { (name, group) ->
        ScriptRank(name, group.size, group.sumOf { it.timesRan }, group.maxOf { it.endedAt })
    }
    .sortedWith(
        compareByDescending<ScriptRank> { it.sessions }
            .thenByDescending { it.totalRuns }
            .thenByDescending { it.newestEndedAt }
            .thenBy { it.configName },
    )
    .take(size)

internal data class RecentRunsState(val latest: List<BattleLogEntry>, val ranking: List<ScriptRank>)

internal fun recentRunsState(entries: List<BattleLogEntry>): RecentRunsState? {
    if (entries.isEmpty()) return null
    return RecentRunsState(
        entries.sortedByDescending { it.endedAt }.take(LATEST_RUNS),
        mostRunScripts(entries),
    )
}

internal fun BattleLogEntry.completedRuns(): Int? = timesRan.takeIf { reasonKey == LIMIT_RUNS_KEY }

internal data class RecentRunResult(val runs: Int, val averageTurns: Double?, val totalMs: Long, val apples: Int?)

internal fun BattleLogEntry.recentRunResult(): RecentRunResult {
    val fruit = gains?.fruitUsed.orEmpty().values.sumOf { (it ?: 0L).coerceAtLeast(0L) }.toInt()
    val apples = if (fruit > 0) fruit else timesRefilled.takeIf { it > 0 }
    return RecentRunResult(timesRan, averageTurnsPerRun.takeIf { timesRan > 0 }, totalTime, apples)
}

internal fun BattleLogEntry.shownReason(): String? = reasonText.takeIf { reasonKey != ABORT_KEY && it.isNotBlank() }
