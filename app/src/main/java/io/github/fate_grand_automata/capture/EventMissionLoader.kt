package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.scripts.event.CommonRelease
import io.github.fate_grand_automata.scripts.event.CommonReleaseRow
import io.github.fate_grand_automata.scripts.event.EventDataMerge
import io.github.fate_grand_automata.scripts.event.EventEnemies
import io.github.fate_grand_automata.scripts.event.EventMissionParser
import io.github.fate_grand_automata.scripts.event.EventMissionRoute
import io.github.fate_grand_automata.scripts.event.EventMissions
import io.github.fate_grand_automata.scripts.event.EventProgress
import io.github.fate_grand_automata.scripts.event.EventQuest
import io.github.fate_grand_automata.scripts.event.EventQuestParser
import io.github.fate_grand_automata.scripts.event.EventQuests
import io.github.fate_grand_automata.scripts.event.EventRoutePlan
import io.github.fate_grand_automata.scripts.event.EventWar
import io.github.fate_grand_automata.scripts.event.NoPhaseQuest
import io.github.fate_grand_automata.scripts.event.OneTimeQuest
import io.github.fate_grand_automata.scripts.event.StepStatus
import io.github.fate_grand_automata.scripts.event.StoryEnemies
import io.github.fate_grand_automata.scripts.event.StoryQuest
import io.github.fate_grand_automata.scripts.event.Walkthrough
import io.github.fate_grand_automata.scripts.event.WalkthroughCurrent
import io.github.fate_grand_automata.scripts.event.WalkthroughInput
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.event.WalkthroughState
import io.github.fate_grand_automata.scripts.event.WalkthroughStep
import io.github.fate_grand_automata.scripts.weekly.FieldAi
import io.github.fate_grand_automata.scripts.weekly.FieldEnd
import io.github.fate_grand_automata.scripts.weekly.NativeEventRouteSearch
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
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

internal data class EventWalkthrough(
    val current: WalkthroughCurrent,
    val chart: List<WalkthroughStep>?,
    val status: List<StepStatus>?,
    val issue: EventMissionIssue?,
    val missionNames: Map<Int, String> = emptyMap(),
)

internal data class EventMissionEvent(
    val eventId: Int,
    val name: String,
    val startedAt: Long,
    val endedAt: Long,
    val plan: EventRoutePlan?,
    val issue: EventMissionIssue?,
    val walkthrough: EventWalkthrough? = null,
    val krOnly: Int = 0,
)

internal data class EventMissionOverview(
    val server: String,
    val events: List<EventMissionEvent> = emptyList(),
    val lastUpdateTime: Long? = null,
    val cacheOnly: Boolean = false,
    val incomplete: Boolean = false,
    val issue: EventMissionIssue? = null,
    val now: Long = 0,
)

@Serializable
private class BasicEventDto(
    val id: Int = 0,
    val name: String = "",
    val type: String = "",
    val startedAt: Long = 0,
    val endedAt: Long = 0,
    val warIds: List<Int> = emptyList(),
)

private val loaderJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

internal class EventMissionLoader(
    private val store: EventMissionStore,
    private val search: NativeEventRouteSearch? = RustEventRoute.forBuild(
        BuildConfig.NATIVE_READER,
        BuildConfig.BUILD_TYPE,
        RustCaptureNative::loadLibrary,
    ),
    private val allowDownload: () -> Boolean = { true },
) {
    companion object {
        const val LIST_MAX_AGE_MS = 6L * 3600 * 1000
        const val MAX_EVENTS = 4
        const val MAX_CANDIDATES = 80
        const val MAX_STORY_PHASES = 200
        const val MAX_FIELD_AIS = 100
        const val MAX_COMMON_RELEASES = 100
    }

    private val mutexes = mapOf("KR" to Mutex(), "JP" to Mutex())
    private var started = false
    private val missing = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private class Flags {
        var blocked = false
        var incomplete = false
    }

    private fun validJson(text: String) =
        runCatching { loaderJson.parseToJsonElement(text) is JsonObject }.getOrDefault(false)
    private fun validList(text: String) =
        runCatching { loaderJson.parseToJsonElement(text) is kotlinx.serialization.json.JsonArray }.getOrDefault(false)

    suspend fun load(
        server: String,
        raw: EventMissionRawTables?,
        mode: WalkthroughMode,
        recalculate: Boolean,
        nowSeconds: Long,
    ): EventMissionOverview {
        val requestedAt = store.nowMs()
        val mutex =
            mutexes[server] ?: return EventMissionOverview(server, issue = EventMissionIssue.Failed, now = nowSeconds)
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    if (!started) {
                        started = true
                        store.startUp()
                    }
                    compute(server, raw, mode, recalculate, requestedAt, nowSeconds)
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
        mode: WalkthroughMode,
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
            val missingAt = missing[path]
            if (!recalculate && missingAt != null && nowMs >= missingAt && nowMs - missingAt < LIST_MAX_AGE_MS) {
                return EventMissionObtained(store.cached(path, valid), notFound = true)
            }
            val r = store.obtain(path, limit, valid, refresh)
            if (r.blocked) flags.blocked = true
            if (r.notFound) {
                missing[path] = nowMs
            } else if (!r.failed && !r.blocked) {
                missing.remove(path)
            }
            return r
        }

        val list = get(
            "export/$server/basic_event.json",
            EventMissionStore.EVENT_LIST_LIMIT,
            ::validList,
        ) { _, modified -> stale(modified) || nowMs - modified > EventMissionLoader.LIST_MAX_AGE_MS }
        val listText = list.text
            ?: return EventMissionOverview(
                server,
                cacheOnly = flags.blocked,
                issue = EventMissionIssue.ListMissing,
                now = now,
            )
        val entries = runCatching { loaderJson.decodeFromString<List<BasicEventDto>>(listText) }.getOrNull()
            ?: return EventMissionOverview(
                server,
                cacheOnly = flags.blocked,
                issue = EventMissionIssue.ListMissing,
                now = now,
            )
        val running = entries.filter { it.startedAt <= now && now < it.endedAt && it.warIds.isNotEmpty() }
            .sortedWith(compareByDescending<BasicEventDto> { it.startedAt }.thenByDescending { it.id })
            .take(MAX_EVENTS)

        val events = mutableListOf<EventMissionEvent>()
        for (entry in running) {
            coroutineContext.ensureActive()
            val kr = get("nice/$server/event/${entry.id}", EventMissionStore.EVENT_LIMIT, { parsesEvent(it) }) { _, m ->
                refreshOnRecalculate(m)
            }
            val krText = kr.text
            if (krText == null) {
                flags.incomplete = true
                continue
            }
            var missions: EventMissions = EventMissionParser.parse(krText)
            var shift = 0L
            var krOnly = 0
            val jpWars = linkedMapOf<Int, String>()
            if (server == "KR") {
                val jp = get("nice/JP/event/${entry.id}", EventMissionStore.EVENT_LIMIT, { parsesEvent(it) }) { _, m ->
                    refreshOnRecalculate(m)
                }
                val jpText = jp.text
                if (jpText != null) {
                    val merged = runCatching { EventDataMerge.event(krText, jpText) }.getOrNull()
                    val parsed = merged?.let { runCatching { EventMissionParser.parse(it.json) }.getOrNull() }
                    if (merged != null && parsed != null && parsed.missions.isNotEmpty()) {
                        for (warId in entry.warIds) {
                            val war = get("nice/JP/war/$warId", EventMissionStore.EVENT_LIMIT, ::parsesWar) { _, m ->
                                refreshOnRecalculate(m)
                            }
                            war.text?.let { jpWars[warId] = it }
                        }
                        if (jpWars.size == entry.warIds.size) {
                            missions = parsed.copy(usedJp = true)
                            shift = EventDataMerge.shift(krText, jpText)
                            krOnly = merged.krOnly
                        } else {
                            jpWars.clear()
                        }
                    }
                }
            }
            if (missions.missions.isEmpty()) continue
            val result = eventResult(
                server,
                entry,
                missions,
                raw,
                mode,
                recalculate,
                requestedAt,
                now,
                shift,
                krOnly,
                jpWars,
                ::get,
            )
            events += result
        }
        return EventMissionOverview(
            server,
            events,
            raw?.lastUpdateTime,
            cacheOnly = flags.blocked,
            incomplete = flags.incomplete,
            now = now,
        )
    }

    private fun parsesEvent(text: String) = runCatching {
        EventMissionParser.parse(text)
        true
    }.getOrDefault(false)

    private fun parsesCommonRelease(text: String) = CommonRelease.parse(text) != null

    private fun parsesWar(text: String) = runCatching {
        EventQuestParser.parse(text, 0)
        true
    }.getOrDefault(false)

    private suspend fun eventResult(
        server: String,
        entry: BasicEventDto,
        missions: EventMissions,
        raw: EventMissionRawTables?,
        mode: WalkthroughMode,
        recalculate: Boolean,
        requestedAt: Long,
        now: Long,
        shift: Long,
        krOnlyMissions: Int,
        jpWars: Map<Int, String>,
        get: suspend (String, Long, (String) -> Boolean, (String, Long) -> Boolean) -> EventMissionObtained,
    ): EventMissionEvent {
        val nowMs = store.nowMs()
        fun refresh(modified: Long) = modified > nowMs || (recalculate && modified < requestedAt)
        fun fail(issue: EventMissionIssue) = EventMissionEvent(
            entry.id,
            missions.name.ifBlank { entry.name },
            entry.startedAt,
            entry.endedAt,
            null,
            issue,
        )

        val candidates = linkedMapOf<Int, EventQuest>()
        val noPhases = linkedMapOf<Int, NoPhaseQuest>()
        val wars = mutableListOf<EventWar>()
        var krOnly = krOnlyMissions
        for (warId in entry.warIds) {
            val war = get("nice/$server/war/$warId", EventMissionStore.EVENT_LIMIT, ::parsesWar) { _, m -> refresh(m) }
            var text = war.text ?: return fail(EventMissionIssue.DataMissing)
            jpWars[warId]?.let { jp ->
                val merged = runCatching { EventDataMerge.war(text, jp, shift) }.getOrNull()
                    ?: return fail(EventMissionIssue.DataMissing)
                text = merged.json
                krOnly += merged.krOnly
            }
            val parsed = runCatching { EventQuestParser.parse(text, now) }.getOrNull()
                ?: return fail(EventMissionIssue.DataMissing)
            wars += runCatching { EventQuestParser.parseWar(text) }.getOrNull()
                ?: return fail(EventMissionIssue.DataMissing)
            parsed.candidates.forEach { candidates.putIfAbsent(it.quest.id, it) }
            parsed.noPhases.forEach { noPhases.putIfAbsent(it.id, it) }
        }
        if (candidates.size > MAX_CANDIDATES) return fail(EventMissionIssue.TooManyQuests)
        val war = EventWar(
            wars.flatMap { it.free }.distinctBy { it.quest.id },
            wars.flatMap { it.oneTime }.distinctBy { it.id }.sortedByDescending { it.priority },
            wars.flatMap { it.highDifficulty }.distinctBy { it.quest.id },
            wars.flatMap { it.noPhases }.distinctBy { it.id },
            wars.flatMap { it.raids }.distinctBy { it.quest.id },
        )
        val freeTooMany = war.free.size > MAX_CANDIDATES
        val freeFetch = if (freeTooMany) candidates.values.map { it.quest } else war.free.map { it.quest }
        val storyPhases = war.oneTime.sumOf { it.battlePhases.size }
        val storyTooMany = storyPhases > MAX_STORY_PHASES

        val wanted = HashSet<Int>()
        candidates.keys.forEach { wanted += it }
        val releases = candidates.values.flatMap { it.releases } + war.free.flatMap { it.releases } +
            war.highDifficulty.flatMap { it.releases } + war.oneTime.flatMap { it.releases }
        releases.forEach { if (it.type.startsWith("questClear") || it.type == "questNotClear") wanted += it.targetId }
        val commonReleases = HashMap<Int, List<CommonReleaseRow>>()
        for (id in releases.filter {
            it.type == "commonRelease"
        }.map { it.targetId }.distinct().take(MAX_COMMON_RELEASES)) {
            var file =
                get("nice/$server/common-release/$id", EventMissionStore.QUEST_LIMIT, ::parsesCommonRelease) { _, m ->
                    m >
                        nowMs
                }
            if (file.text == null && (file.notFound || file.blocked) && server == "KR") {
                file =
                    get("nice/JP/common-release/$id", EventMissionStore.QUEST_LIMIT, ::parsesCommonRelease) { _, m ->
                        m >
                            nowMs
                    }
            }
            file.text?.let { CommonRelease.parse(it) }?.let { commonReleases[id] = it }
        }
        commonReleases.values.flatten().forEach { if (it.type != "date") wanted += it.condId }
        war.oneTime.forEach { wanted += it.id }
        war.free.forEach { wanted += it.quest.id }
        war.highDifficulty.forEach { wanted += it.quest.id }
        missions.missions.forEach {
            wanted += it.gates.questIds
            wanted += it.route.ids
        }
        val account = eventMissionAccount(raw, wanted)

        val fieldEnds = HashMap<Int, FieldEnd>()
        val fieldTried = HashSet<Int>()
        suspend fun fetchFieldAis(phaseTexts: List<String>) {
            for (id in phaseTexts.flatMap { FieldAi.stageIds(it) }.distinct()) {
                if (id in fieldTried) continue
                if (fieldTried.size >= MAX_FIELD_AIS) return
                fieldTried += id
                val file = get("nice/JP/ai/field/$id", EventMissionStore.QUEST_LIMIT, ::validJson) { _, m -> m > nowMs }
                file.text?.let { fieldEnds[id] = FieldAi.parse(it) }
            }
        }
        val fieldAi = { id: Int -> fieldEnds[id] ?: FieldEnd.Missing }

        val texts = HashMap<Int, String?>()
        for (quest in freeFetch) {
            val file = get(
                "nice/JP/quest/${quest.id}/${quest.repeatPhase}",
                EventMissionStore.QUEST_LIMIT,
                ::validJson,
            ) { text, m ->
                m > nowMs || (recalculate && m < requestedAt && !EventEnemies.attach(quest, text).enemyDataAvailable)
            }
            texts[quest.id] = file.text
            file.text?.let { fetchFieldAis(listOf(it)) }
        }
        val plan = EventMissionRoute.plan(
            missions,
            EventQuests(candidates.values.toList(), noPhases.values.toList()),
            texts,
            account?.progress,
            now,
            search = search,
            fieldAi = fieldAi,
        )

        val story = HashMap<Int, StoryQuest>()
        for (q in war.oneTime) {
            val base = RouteQuest(
                q.id,
                q.warId,
                0,
                "",
                q.spot,
                q.name,
                q.consume,
                "event",
                "close",
                enemyDataAvailable = false,
            )
            if (storyTooMany) {
                story[q.id] = StoryQuest(q, null)
                continue
            }
            val phaseTexts = q.battlePhases.map { phase ->
                get(
                    "nice/JP/quest/${q.id}/$phase",
                    EventMissionStore.QUEST_LIMIT,
                    ::validJson,
                ) { text, m ->
                    m > nowMs ||
                        (
                            recalculate &&
                                m < requestedAt &&
                                StoryEnemies.merge(base, listOf(text))?.enemyDataAvailable != true
                            )
                }.text
            }
            fetchFieldAis(phaseTexts.filterNotNull())
            story[q.id] = StoryQuest(
                q,
                if (phaseTexts.any { it == null }) {
                    null
                } else {
                    StoryEnemies.merge(
                        base,
                        phaseTexts.filterNotNull(),
                        fieldAi,
                    )
                },
            )
        }
        coroutineContext.ensureActive()
        val walkthrough = walkthrough(
            server,
            entry,
            missions,
            war,
            freeFetch.map { EventEnemies.attach(it, texts[it.id], fieldAi) },
            war.oneTime.map { story.getValue(it.id) },
            account?.progress, mode, now, commonReleases,
            if (storyTooMany ||
                freeTooMany
            ) {
                EventMissionIssue.TooManyQuests
            } else {
                null
            },
        )
        return EventMissionEvent(
            entry.id,
            missions.name.ifBlank { entry.name },
            entry.startedAt,
            entry.endedAt,
            plan,
            null,
            walkthrough,
            krOnly,
        )
    }

    private fun walkthrough(
        server: String,
        entry: BasicEventDto,
        missions: EventMissions,
        war: EventWar,
        free: List<RouteQuest>,
        story: List<StoryQuest>,
        progress: EventProgress?,
        mode: WalkthroughMode,
        now: Long,
        commonReleases: Map<Int, List<CommonReleaseRow>>,
        issue: EventMissionIssue?,
    ): EventWalkthrough {
        val end = war.free.maxOfOrNull { it.closedAt }?.takeIf { it < Long.MAX_VALUE } ?: entry.endedAt
        val input = WalkthroughInput(missions, war, free, story, entry.startedAt, end, commonReleases)
        val names = missions.missions.associate { it.id to it.name }
        return try {
            val current = Walkthrough.current(input, mode, progress, now, search)
            if (server != "KR" || issue != null) {
                EventWalkthrough(current, null, null, issue, names)
            } else {
                val chart = Walkthrough.chart(
                    input,
                    mode,
                    WalkthroughState.from(null, missions, entry.startedAt),
                    search,
                )
                EventWalkthrough(current, chart, Walkthrough.mark(chart, progress, missions), null, names)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            EventWalkthrough(WalkthroughCurrent(emptyList(), emptyList(), null), null, null, EventMissionIssue.Failed)
        }
    }
}
