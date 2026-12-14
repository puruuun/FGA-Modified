package io.github.fate_grand_automata.ui.home

import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.capture.RunningEventsResult
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.scripts.event.EventListing

internal const val SECONDS_PER_HOUR = 3600L
internal const val SECONDS_PER_DAY = 24 * SECONDS_PER_HOUR
internal const val RANKING_WINDOW = 100
internal const val RANKING_SIZE = 3
internal const val LATEST_RUNS = 3
internal const val LIMIT_RUNS_KEY = "limit_runs"

internal data class TimeLeft(val days: Int, val hours: Int) {
    val underOneHour get() = days == 0 && hours == 0
}

internal fun timeLeft(endedAt: Long, now: Long): TimeLeft {
    val left = (endedAt - now).coerceAtLeast(0)
    return TimeLeft((left / SECONDS_PER_DAY).toInt(), (left % SECONDS_PER_DAY / SECONDS_PER_HOUR).toInt())
}

internal data class EventColumn(val server: String, val running: List<BasicEvent>, val next: BasicEvent?)

internal data class HomeEventsState(val columns: List<EventColumn>, val nowSeconds: Long)

internal fun eventColumns(results: List<RunningEventsResult>): List<EventColumn> = results.mapNotNull { result ->
    result.events?.let { EventColumn(result.server, it.running, it.next) }
}

internal suspend fun loadHomeEvents(
    appLanguage: String,
    accountServers: Collection<String>,
    nowSeconds: Long,
    loadRunning: suspend (server: String, nowSeconds: Long) -> RunningEventsResult,
): HomeEventsState {
    val servers = EventListing.serversToShow(appLanguage, accountServers)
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
