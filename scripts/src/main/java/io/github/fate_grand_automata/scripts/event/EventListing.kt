package io.github.fate_grand_automata.scripts.event

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class BasicEvent(
    val id: Int,
    val name: String,
    val type: String,
    val startedAt: Long,
    val endedAt: Long,
    val warIds: List<Int>,
)

data class RunningEvents(val running: List<BasicEvent>, val next: BasicEvent?)

@Serializable
private class BasicEventRow(
    val id: Int = 0,
    val name: String = "",
    val type: String = "",
    val startedAt: Long = 0,
    val endedAt: Long = 0,
    val warIds: List<Int> = emptyList(),
)

object EventListing {
    const val MAX_PERIOD_SECONDS = 365L * 24 * 3600
    const val EVENT_TYPE = "eventQuest"

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    fun parse(text: String): List<BasicEvent>? = runCatching {
        json.decodeFromString<List<BasicEventRow>>(text).map {
            BasicEvent(it.id, it.name, it.type, it.startedAt, it.endedAt, it.warIds)
        }
    }.getOrNull()

    fun qualifies(event: BasicEvent) = event.type == EVENT_TYPE &&
        event.warIds.isNotEmpty() &&
        event.endedAt - event.startedAt < MAX_PERIOD_SECONDS

    fun running(events: List<BasicEvent>, now: Long): RunningEvents {
        val running = events.filter { qualifies(it) && it.startedAt <= now && now < it.endedAt }
            .sortedWith(compareByDescending<BasicEvent> { it.startedAt }.thenByDescending { it.id })
        val next = events.filter { qualifies(it) && it.startedAt > now }
            .minWithOrNull(compareBy<BasicEvent> { it.startedAt }.thenBy { it.id })
        return RunningEvents(running, next)
    }

    fun serversToShow(appLanguage: String, accountServers: Collection<String>): List<String> {
        val primary = if (appLanguage.lowercase().startsWith("ko")) "KR" else "JP"
        return (listOf(primary) + accountServers.filter { it == "KR" || it == "JP" }).distinct()
    }
}
