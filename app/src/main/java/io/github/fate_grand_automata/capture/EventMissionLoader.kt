package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.event.EventEnemies
import io.github.fate_grand_automata.scripts.event.EventMissionParser
import io.github.fate_grand_automata.scripts.event.EventMissionRoute
import io.github.fate_grand_automata.scripts.event.EventMissions
import io.github.fate_grand_automata.scripts.event.EventQuest
import io.github.fate_grand_automata.scripts.event.EventQuestParser
import io.github.fate_grand_automata.scripts.event.EventQuests
import io.github.fate_grand_automata.scripts.event.EventRoutePlan
import io.github.fate_grand_automata.scripts.event.NoPhaseQuest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlin.coroutines.coroutineContext

internal enum class EventMissionIssue { ListMissing, DataMissing, TooManyQuests, Failed }

internal data class EventMissionEvent(
    val eventId: Int,
    val name: String,
    val startedAt: Long,
    val endedAt: Long,
    val plan: EventRoutePlan?,
    val issue: EventMissionIssue?,
)

internal data class EventMissionOverview(
    val server: String,
    val events: List<EventMissionEvent> = emptyList(),
    val snapshotTime: Long? = null,
    val cacheOnly: Boolean = false,
    val incomplete: Boolean = false,
    val issue: EventMissionIssue? = null,
    val now: Long = 0,
)

@Serializable
private class BasicEventDto(
    val id: Int = 0,
    val name: String = "",
    val startedAt: Long = 0,
    val endedAt: Long = 0,
    val warIds: List<Int> = emptyList(),
)

private val loaderJson = Json { ignoreUnknownKeys = true; coerceInputValues = true }

internal class EventMissionLoader(
    private val store: EventMissionStore,
    private val allowDownload: () -> Boolean = { true },
) {
    companion object {
        const val LIST_MAX_AGE_MS = 6L * 3600 * 1000
        const val MAX_EVENTS = 4
        const val MAX_CANDIDATES = 80
    }

    private val mutexes = mapOf("KR" to Mutex(), "JP" to Mutex())
    private var started = false

    private class Flags {
        var blocked = false
        var incomplete = false
    }

    private fun validJson(text: String) = runCatching { loaderJson.parseToJsonElement(text) is JsonObject }.getOrDefault(false)
    private fun validList(text: String) = runCatching { loaderJson.parseToJsonElement(text) is kotlinx.serialization.json.JsonArray }.getOrDefault(false)

    suspend fun load(
        server: String,
        raw: EventMissionRawTables?,
        switchedOff: Map<Int, Set<Int>>,
        recalculate: Boolean,
        nowSeconds: Long,
    ): EventMissionOverview {
        val requestedAt = store.nowMs()
        val mutex = mutexes[server] ?: return EventMissionOverview(server, issue = EventMissionIssue.Failed, now = nowSeconds)
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    if (!started) {
                        started = true
                        store.startUp()
                    }
                    compute(server, raw, switchedOff, recalculate, requestedAt, nowSeconds)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    EventMissionOverview(server, issue = EventMissionIssue.Failed, now = nowSeconds)
                }
            }
        }
    }

    private suspend fun compute(
        server: String,
        raw: EventMissionRawTables?,
        switchedOff: Map<Int, Set<Int>>,
        recalculate: Boolean,
        requestedAt: Long,
        now: Long,
    ): EventMissionOverview {
        val flags = Flags()
        val nowMs = store.nowMs()
        fun stale(modified: Long) = modified > nowMs
        fun refreshOnRecalculate(modified: Long) = stale(modified) || (recalculate && modified < requestedAt)

        suspend fun get(
            path: String,
            limit: Long,
            valid: (String) -> Boolean,
            refresh: (String, Long) -> Boolean,
        ): EventMissionObtained {
            coroutineContext.ensureActive()
            val r = store.obtain(path, limit, valid, refresh)
            if (r.blocked) flags.blocked = true
            return r
        }

        val list = get(
            "export/$server/basic_event.json", EventMissionStore.EVENT_LIST_LIMIT, ::validList
        ) { _, modified -> stale(modified) || nowMs - modified > EventMissionLoader.LIST_MAX_AGE_MS }
        val listText = list.text
            ?: return EventMissionOverview(server, cacheOnly = flags.blocked, issue = EventMissionIssue.ListMissing, now = now)
        val entries = runCatching { loaderJson.decodeFromString<List<BasicEventDto>>(listText) }.getOrNull()
            ?: return EventMissionOverview(server, cacheOnly = flags.blocked, issue = EventMissionIssue.ListMissing, now = now)
        val running = entries.filter { it.startedAt <= now && now < it.endedAt && it.warIds.isNotEmpty() }
            .sortedWith(compareByDescending<BasicEventDto> { it.startedAt }.thenByDescending { it.id })
            .take(MAX_EVENTS)

        val events = mutableListOf<EventMissionEvent>()
        var snapshot: Long? = null
        var noState = false
        for (entry in running) {
            coroutineContext.ensureActive()
            val kr = get("nice/$server/event/${entry.id}", EventMissionStore.EVENT_LIMIT, { parsesEvent(it) }) { _, m -> refreshOnRecalculate(m) }
            val krText = kr.text
            if (krText == null) {
                flags.incomplete = true
                continue
            }
            var missions: EventMissions = EventMissionParser.parse(krText)
            if (server == "KR" && missions.missions.isEmpty()) {
                val jp = get("nice/JP/event/${entry.id}", EventMissionStore.EVENT_LIMIT, { parsesEvent(it) }) { _, m -> refreshOnRecalculate(m) }
                val jpText = jp.text
                if (jpText != null) missions = EventMissionParser.parse(krText, jpText)
            }
            if (missions.missions.isEmpty()) continue
            val result = eventResult(server, entry, missions, raw, switchedOff[entry.id].orEmpty(), recalculate, requestedAt, now, ::get)
            events += result
        }
        return EventMissionOverview(
            server, events, raw?.snapshotTime, cacheOnly = flags.blocked, incomplete = flags.incomplete, now = now
        )
    }
    private fun parsesEvent(text: String) = runCatching { EventMissionParser.parse(text); true }.getOrDefault(false)

    private fun parsesWar(text: String) = runCatching { EventQuestParser.parse(text, 0); true }.getOrDefault(false)

    private suspend fun eventResult(
        server: String,
        entry: BasicEventDto,
        missions: EventMissions,
        raw: EventMissionRawTables?,
        off: Set<Int>,
        recalculate: Boolean,
        requestedAt: Long,
        now: Long,
        get: suspend (String, Long, (String) -> Boolean, (String, Long) -> Boolean) -> EventMissionObtained,
    ): EventMissionEvent {
        val nowMs = store.nowMs()
        fun refresh(modified: Long) = modified > nowMs || (recalculate && modified < requestedAt)
        fun fail(issue: EventMissionIssue) = EventMissionEvent(entry.id, missions.name.ifBlank { entry.name }, entry.startedAt, entry.endedAt, null, issue)

        val candidates = linkedMapOf<Int, EventQuest>()
        val noPhases = linkedMapOf<Int, NoPhaseQuest>()
        for (warId in entry.warIds) {
            val war = get("nice/$server/war/$warId", EventMissionStore.EVENT_LIMIT, ::parsesWar) { _, m -> refresh(m) }
            val text = war.text ?: return fail(EventMissionIssue.DataMissing)
            val parsed = runCatching { EventQuestParser.parse(text, now) }.getOrNull() ?: return fail(EventMissionIssue.DataMissing)
            parsed.candidates.forEach { candidates.putIfAbsent(it.quest.id, it) }
            parsed.noPhases.forEach { noPhases.putIfAbsent(it.id, it) }
        }
        if (candidates.size > MAX_CANDIDATES) return fail(EventMissionIssue.TooManyQuests)

        val wanted = HashSet<Int>()
        candidates.keys.forEach { wanted += it }
        candidates.values.forEach { q -> q.releases.forEach { if (it.type.startsWith("questClear")) wanted += it.targetId } }
        missions.missions.forEach { wanted += it.gates.questIds; wanted += it.route.ids }
        val account = eventMissionAccount(raw, wanted)

        val texts = HashMap<Int, String?>()
        for (q in candidates.values) {
            val quest = q.quest
            val file = get(
                "nice/JP/quest/${quest.id}/${quest.repeatPhase}", EventMissionStore.QUEST_LIMIT, ::validJson
            ) { text, m -> m > nowMs || (recalculate && m < requestedAt && !EventEnemies.attach(quest, text).enemyDataAvailable) }
            texts[quest.id] = file.text
        }
        val plan = EventMissionRoute.plan(
            missions, EventQuests(candidates.values.toList(), noPhases.values.toList()),
            texts, account?.progress, now, off
        )
        return EventMissionEvent(entry.id, missions.name.ifBlank { entry.name }, entry.startedAt, entry.endedAt, plan, null)
    }
}
