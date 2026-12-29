package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.capture.chaldea.ChaldeaSyncManager
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.scripts.event.EventDetail
import io.github.fate_grand_automata.scripts.event.EventDetailParser
import io.github.fate_grand_automata.scripts.event.EventKind
import io.github.fate_grand_automata.scripts.event.EventListing
import io.github.fate_grand_automata.scripts.event.EventQuestParser
import io.github.fate_grand_automata.scripts.event.EventWar
import io.github.fate_grand_automata.scripts.event.PastEventDetail
import io.github.fate_grand_automata.scripts.event.PastEventRow
import io.github.fate_grand_automata.scripts.event.PastEvents
import io.github.fate_grand_automata.scripts.event.RunningEvents
import io.github.fate_grand_automata.scripts.event.WarQuestIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

internal data class RunningEventsResult(val server: String, val events: RunningEvents?, val fromCache: Boolean)

internal data class EventDetailResult(val detail: EventDetail?, val fromCache: Boolean)

internal data class PastEventListResult(
    val server: String,
    val rows: List<PastEventRow>?,
    val fromCache: Boolean,
    val running: List<BasicEvent> = emptyList(),
)

internal data class PastEventDetailResult(
    val detail: PastEventDetail?,
    val blocked: Boolean,
    val questsIncomplete: Boolean,
)

internal data class ServantBondResult(val table: ServantBondTable?, val degraded: Boolean)

private class PastSource(val server: String, val id: Int, val detail: EventDetail, val wars: List<EventWar>)

internal class EventInfoLoader(private val store: EventMissionStore) {
    companion object {
        const val HOME_LIST_MAX_AGE_MS = 10L * 60 * 1000
    }

    private val mutex = Mutex()
    private var started = false

    private fun listPath(server: String) = "export/$server/basic_event.json"
    private fun eventPath(server: String, id: Int) = "nice/$server/event/$id"
    private fun warPath(server: String, id: Int) = "nice/$server/war/$id"

    private fun warExportPath(server: String) = "export/$server/nice_war.json"
    private fun warIndexPath(server: String) = "index/$server/war_quests"

    private fun validDetail(text: String) = EventDetailParser.parseOrNull(text) != null
    private fun validWar(text: String) = runCatching { EventQuestParser.parseWar(text) }.isSuccess
    private fun validList(text: String) = EventListing.parse(text) != null

    private fun obtainList(server: String, maxAgeMs: Long = EventMissionLoader.LIST_MAX_AGE_MS): EventMissionObtained {
        val nowMs = store.nowMs()
        return store.obtain(listPath(server), EventMissionStore.EVENT_LIST_LIMIT, ::validList) { _, modified ->
            modified > nowMs || nowMs - modified > maxAgeMs
        }
    }

    private fun validIndex(text: String) = WarQuestIndex.decode(text) != null

    private fun obtainIndex(server: String, events: List<BasicEvent>): EventMissionObtained {
        val nowMs = store.nowMs()
        val wanted = WarQuestIndex.wantedWars(events)
        return store.obtainDerived(
            warExportPath(server),
            warIndexPath(server),
            EventMissionStore.WAR_EXPORT_LIMIT,
            ::validIndex,
            { input -> WarQuestIndex.parse(input, wanted)?.encode() },
        ) { _, modified ->
            modified > nowMs || nowMs - modified > EventMissionLoader.LIST_MAX_AGE_MS
        }
    }

    private fun bondExportPath(server: String) = "export/$server/nice_servant.json"
    private fun bondStoredPath(server: String) = "index/$server/servant_bond"

    private fun validBond(text: String) = ServantBondTable.decode(text) != null

    private fun obtainBond(server: String): EventMissionObtained {
        val nowMs = store.nowMs()
        return store.obtainDerived(
            bondExportPath(server),
            bondStoredPath(server),
            EventMissionStore.SERVANT_EXPORT_LIMIT,
            ::validBond,
            { input -> ServantBondTable.parse(input)?.takeIf { it.growth.isNotEmpty() }?.encode() },
        ) { _, modified ->
            modified > nowMs || nowMs - modified > EventMissionLoader.LIST_MAX_AGE_MS
        }
    }

    private fun degraded(r: EventMissionObtained) = r.blocked || r.failed || r.notFound

    private suspend fun <T> guarded(block: () -> T): T = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (!started) {
                started = true
                store.startUp()
            }
            block()
        }
    }

    suspend fun running(server: String, nowSeconds: Long): RunningEventsResult {
        if (server != "KR" && server != "JP") return RunningEventsResult(server, null, false)
        return try {
            guarded {
                val list = obtainList(server, HOME_LIST_MAX_AGE_MS)
                val events = list.text?.let { EventListing.parse(it) }
                RunningEventsResult(
                    server,
                    events?.let { EventListing.running(it, nowSeconds) },
                    degraded(list),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RunningEventsResult(server, null, false)
        }
    }

    suspend fun bondTable(server: String): ServantBondResult {
        if (server != "KR" && server != "JP") return ServantBondResult(null, false)
        return try {
            guarded {
                val obtained = obtainBond(server)
                ServantBondResult(obtained.text?.let { ServantBondTable.decode(it) }, degraded(obtained))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ServantBondResult(null, false)
        }
    }

    suspend fun runningDetail(server: String, eventId: Int): EventDetailResult = try {
        guarded {
            val nowMs = store.nowMs()
            val r = store.obtain(eventPath(server, eventId), EventMissionStore.EVENT_LIMIT, ::validDetail) { _, m ->
                m > nowMs || nowMs - m > EventMissionLoader.LIST_MAX_AGE_MS
            }
            EventDetailResult(r.text?.let { EventDetailParser.parseOrNull(it) }, degraded(r))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        EventDetailResult(null, false)
    }

    inner class PastSession {
        private var opened: PastSource? = null

        private fun cachedKinds(server: String, id: Int): List<EventKind>? {
            opened?.takeIf { it.server == server && it.id == id }?.let { return it.detail.kinds }
            return store.cached(eventPath(server, id), ::validDetail)?.let { EventDetailParser.parseOrNull(it)?.kinds }
        }

        suspend fun pastList(server: String, raw: EventInfoRawTables?, nowSeconds: Long): PastEventListResult {
            if (raw == null || (server != "KR" && server != "JP")) return PastEventListResult(server, null, false)
            return try {
                guarded {
                    val list = obtainList(server)
                    val events: List<BasicEvent>? = list.text?.let { EventListing.parse(it) }
                    if (events == null) {
                        PastEventListResult(server, null, degraded(list))
                    } else {
                        val records = pastEventRecords(raw)
                        val joined = records.events.map { it.eventId }.toSet()
                        val indexFile = obtainIndex(server, events)
                        val index = indexFile.text?.let { WarQuestIndex.decode(it) }
                        PastEventListResult(
                            server,
                            PastEvents.list(events, records, index, nowSeconds) { cachedKinds(server, it) },
                            degraded(list) || degraded(indexFile),
                            EventListing.running(events, nowSeconds).running.filter { it.id in joined },
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PastEventListResult(server, null, false)
            }
        }

        suspend fun pastDetail(server: String, eventId: Int, raw: EventInfoRawTables): PastEventDetailResult {
            if (server != "KR" && server != "JP") return PastEventDetailResult(null, false, false)
            return try {
                guarded {
                    var blocked = false
                    var incomplete = false
                    val source = opened?.takeIf { it.server == server && it.id == eventId } ?: run {
                        val nowMs = store.nowMs()
                        val eventFile = store.obtain(
                            eventPath(server, eventId),
                            EventMissionStore.EVENT_LIMIT,
                            ::validDetail,
                        ) { _, m -> m > nowMs }
                        if (eventFile.blocked) blocked = true
                        val detail = eventFile.text?.let { EventDetailParser.parseOrNull(it) }
                            ?: return@guarded PastEventDetailResult(null, blocked, false)
                        val wars = mutableListOf<EventWar>()
                        for (warId in detail.warIds) {
                            val war = store.obtain(
                                warPath(server, warId),
                                EventMissionStore.EVENT_LIMIT,
                                ::validWar,
                            ) { _, m -> m > nowMs }
                            if (war.blocked) blocked = true
                            val parsed = war.text?.let { runCatching { EventQuestParser.parseWar(it) }.getOrNull() }
                            if (parsed == null) incomplete = true else wars += parsed
                        }
                        PastSource(server, eventId, detail, wars).also { if (!incomplete) opened = it }
                    }
                    val questIds = source.wars.flatMap { w ->
                        w.free.map { it.quest.id } + w.highDifficulty.map { it.quest.id } + w.oneTime.map { it.id }
                    }.toSet()
                    val account = eventAccountData(raw, eventId, questIds)
                    PastEventDetailResult(PastEvents.detail(source.detail, source.wars, account), blocked, incomplete)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                PastEventDetailResult(null, false, false)
            }
        }
    }
}

internal object EventInfoLoaders {
    private var shared: EventInfoLoader? = null

    fun create(
        dir: File,
        source: EventMissionSource = EventMissionHttpSource,
        scriptRunning: () -> Boolean = { ChaldeaSyncManager.isScriptRunning },
    ) = EventInfoLoader(EventMissionStore(dir, source, { !scriptRunning() }))

    @Synchronized
    fun shared(cacheDir: File): EventInfoLoader =
        shared ?: create(File(cacheDir, "event-missions")).also { shared = it }
}
