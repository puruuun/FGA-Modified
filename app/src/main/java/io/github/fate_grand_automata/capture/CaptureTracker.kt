package io.github.fate_grand_automata.capture

import android.content.Context
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.capture.chaldea.ChaldeaSyncManager
import io.github.fate_grand_automata.prefs.core.LogRetentionPrefsCore
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.CapturedBattle
import io.github.fate_grand_automata.scripts.capture.FriendRoster
import io.github.fate_grand_automata.scripts.capture.ICaptureParser
import io.github.fate_grand_automata.scripts.capture.RunGains
import io.github.fate_grand_automata.widget.ApWidgetRefresh
import io.github.fate_grand_automata.widget.WidgetRefresh
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonPrimitive
import timber.log.Timber
import java.io.File
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit

enum class CaptureStopReason { User, Service, Revoked, Error, Unsupported }

enum class CaptureDropReason {
    TooLarge,
    OutOfMemory,
    HandlerFailure,
}

data class DroppedResponse(val time: Long, val path: String, val size: Long, val reason: CaptureDropReason)

// #952
internal sealed interface CaptureCore {
    data object Kotlin : CaptureCore
    class Engine(val engine: CaptureEngine) : CaptureCore
}

internal interface CaptureScheduler {
    fun execute(task: () -> Unit)
    fun schedule(delaySeconds: Long, task: () -> Unit): () -> Unit
}

object CaptureTracker {
    @Volatile var starting = false
        internal set

    @Volatile internal var clockSeconds: () -> Long = { System.currentTimeMillis() / 1000 }

    @Volatile internal var periodId: () -> String = { java.util.UUID.randomUUID().toString() }
    internal val battleInbox = CaptureBattleInbox()
    internal val rustParser = RustCaptureParser(BuildConfig.NATIVE_READER, RustCaptureNative)

    @Volatile internal var parser: ICaptureParser = rustParser
    private const val SAVE_DELAY_SECONDS = 2L
    private val _rosterRevision = MutableStateFlow(0L)

    // #258
    val rosterRevision: StateFlow<Long> = _rosterRevision.asStateFlow()
    private val _accounts = MutableStateFlow<List<CaptureAccount>>(emptyList())
    val accounts: StateFlow<List<CaptureAccount>> = _accounts.asStateFlow()
    private val _currentId = MutableStateFlow<String?>(null)
    val currentId: StateFlow<String?> = _currentId.asStateFlow()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()
    private val _tlsFailures = MutableStateFlow(0)
    val tlsFailures: StateFlow<Int> = _tlsFailures.asStateFlow()
    private val _stopReason = MutableStateFlow<CaptureStopReason?>(null)
    val stopReason: StateFlow<CaptureStopReason?> = _stopReason.asStateFlow()

    private val _droppedCount = MutableStateFlow(0)
    val droppedCount: StateFlow<Int> = _droppedCount.asStateFlow()
    private val _lastDroppedPath = MutableStateFlow<String?>(null)
    val lastDroppedPath: StateFlow<String?> = _lastDroppedPath.asStateFlow()
    private val _droppedCounts = MutableStateFlow<Map<CaptureDropReason, Int>>(emptyMap())
    val droppedCounts: StateFlow<Map<CaptureDropReason, Int>> = _droppedCounts.asStateFlow()
    private val _droppedEntries = MutableStateFlow<List<DroppedResponse>>(emptyList())
    val droppedEntries: StateFlow<List<DroppedResponse>> = _droppedEntries.asStateFlow()
    private val droppedQueue = ArrayDeque<DroppedResponse>()
    private val droppedCountsMap = mutableMapOf<CaptureDropReason, Int>()

    fun droppedCount(reason: CaptureDropReason): Int = synchronized(lock) {
        droppedCountsMap[reason] ?: 0
    }

    fun recordDroppedResponse(path: String, size: Long, reason: CaptureDropReason) = synchronized(lock) {
        val cleanPath = CaptureNames.path(path).ifEmpty { CaptureNames.stripQuery(path).trimStart('/') }
        val now = clockSeconds()
        val entry = DroppedResponse(now, cleanPath, size, reason)
        droppedQueue.addLast(entry)
        while (droppedQueue.size > 10) droppedQueue.removeFirst()
        droppedCountsMap[reason] = (droppedCountsMap[reason] ?: 0) + 1
        _droppedCount.value += 1
        _lastDroppedPath.value = cleanPath
        _droppedEntries.value = droppedQueue.toList()
        _droppedCounts.value = droppedCountsMap.toMap()
    }

    private fun resetDropped() {
        droppedQueue.clear()
        droppedCountsMap.clear()
        _droppedCount.value = 0
        _lastDroppedPath.value = null
        _droppedEntries.value = emptyList()
        _droppedCounts.value = emptyMap()
    }

    private fun lowPriority(name: String) = ThreadFactory { r ->
        Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
            r.run()
        }, name).apply { isDaemon = true }
    }
    private val io = Executors.newSingleThreadScheduledExecutor(lowPriority("capture-save"))
    private val ioScheduler = object : CaptureScheduler {
        override fun execute(task: () -> Unit) = io.execute(task)
        override fun schedule(delaySeconds: Long, task: () -> Unit): () -> Unit {
            val future = io.schedule(task, delaySeconds, TimeUnit.SECONDS)
            return { future.cancel(false) }
        }
    }

    @Volatile internal var scheduler: CaptureScheduler = ioScheduler

    // #258
    private val diskExecutor = Executors.newSingleThreadExecutor(lowPriority("capture-disk"))
    private val summaryExecutor = Executors.newSingleThreadExecutor(lowPriority("capture-summary"))
    private val onDiskThread = ThreadLocal<Boolean>()
    private val diskThread = object : DiskRunner {
        override fun <T> run(block: () -> T): T {
            if (onDiskThread.get() == true) return block()
            return try {
                diskExecutor.submit(
                    Callable {
                        onDiskThread.set(true)
                        block()
                    },
                ).get()
            } catch (e: ExecutionException) {
                throw e.cause ?: e
            }
        }

        override fun post(block: () -> Unit) {
            summaryExecutor.execute(block)
        }

        override fun <T> afterPosted(block: () -> T): T = try {
            summaryExecutor.submit(Callable { block() }).get()
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        }
    }

    @Volatile internal var diskRunner: DiskRunner = diskThread
    private val disk = object : DiskRunner {
        override fun <T> run(block: () -> T): T = diskRunner.run(block)

        override fun post(block: () -> Unit) = diskRunner.post(block)

        override fun <T> afterPosted(block: () -> T): T = diskRunner.afterPosted(block)
    }

    @Volatile internal var warned: (String) -> Unit = {}
    private val pendingSaves = mutableMapOf<String, () -> Unit>()
    private var initialized = false
    private var widgetContext: Context? = null
    private val lock = Any()
    private val _openOutsideEntries = MutableStateFlow<List<OutsideLogEntry>>(emptyList())
    val openOutsideEntries: StateFlow<List<OutsideLogEntry>> = _openOutsideEntries.asStateFlow()

    @Volatile private var summaryNames: GameNames? = null
    private val summaryNameCache = DailySummaryNames { list, server ->
        summaryNames?.cachedRows(list, server).orEmpty()
    }
    private val dailySummary = dailySummaryWriter(summaryNameCache::get)
    private var stored = CaptureAccounts(::warn, disk, dailySummary)
    private var runSession = CaptureRunSession { clockSeconds() }
    private var outside = newOutside()
    private var periodCandidate: String? = null
    internal val captureEngine = CaptureEngine(BuildConfig.NATIVE_READER, RustCaptureEngineNative, disk)

    @Volatile internal var core: CaptureCore = CaptureCore.Engine(captureEngine)
        set(value) = synchronized(lock) {
            field = value
            stored.engine = (value as? CaptureCore.Engine)?.engine
            clearDashboard()
        }

    init {
        stored.engine = captureEngine
    }

    private fun engine(): CaptureEngine? = (core as? CaptureCore.Engine)?.engine

    val engineUnavailable: StateFlow<CaptureEngineUnavailable?>
        get() = engine()?.unavailable ?: rustParser.unavailable

    private val stateReadable = MutableStateFlow<CaptureEngineUnavailable?>(null).asStateFlow()

    val stateUnavailable: StateFlow<CaptureEngineUnavailable?>
        get() = engine()?.unavailable ?: stateReadable

    private fun newOutside() = CaptureOutsideSession(
        stored,
        OutsideLogRepository::add,
        { clockSeconds() },
        warn = { warnOutside() },
        periodId = { periodId() },
        _openEntries = _openOutsideEntries,
    )

    private fun warn(message: String) {
        Timber.w("Capture: %s", message)
        warned(message)
    }

    private fun warnOutside() = warn("unreadable outside period")

    fun deleteOutsideEntry(id: String) = synchronized(lock) {
        val engine = engine()
        if (engine == null) {
            outsideWork { outside.deleteEntry(id) }
        } else {
            outsideWork { if (engine.available()) execute(engine, engine.outsideDeleteEntry(id)) }
        }
        OutsideLogRepository.delete(id)
    }

    fun clearOutsideEntries() = synchronized(lock) {
        val engine = engine()
        if (engine == null) {
            outsideWork { outside.clear() }
        } else {
            outsideWork { if (engine.available()) execute(engine, engine.outsideClear()) }
        }
        OutsideLogRepository.clear()
    }

    private inline fun outsideWork(block: () -> Unit) {
        runCatching(block).onFailure { failure ->
            if (failure !is CaptureEngineStopped) warn("outside log storage failed: ${failure.javaClass.simpleName}")
        }
    }

    private var indexLoaded = false

    // #258
    fun initSummaries(context: Context) = synchronized(lock) {
        widgetContext = context.applicationContext
        initSummaryNames(context)
        if (indexLoaded) return@synchronized
        stored.load(CertStore.directory(context), migrateLegacy = false)
        indexLoaded = true
        publish()
    }

    fun init(context: Context) = synchronized(lock) {
        widgetContext = context.applicationContext
        initSummaryNames(context)
        initAt(CertStore.directory(context), context.filesDir) {
            LogRetentionPrefsCore.normalize(LogRetentionPrefsCore.fromContext(context).limit.get())
        }
    }

    internal fun initAt(captureDirectory: File, filesDirectory: File, retention: () -> Int) = synchronized(lock) {
        if (initialized) return@synchronized
        stored.load(captureDirectory)
        outsideWork {
            OutsideLogRepository.init(filesDirectory, retention)
            val engine = engine()
            if (engine == null) {
                outside.load(captureDirectory)
            } else if (engine.available()) {
                loadOutside(engine)
            }
        }
        initialized = true
        indexLoaded = true
        publish()
        if (stored.currentId != null || stored.currentServers.isNotEmpty()) {
            scheduler.execute {
                synchronized(lock) {
                    runCatching {
                        val engine = engine()
                        if (engine == null) {
                            stored.state
                            stored.currentServers.keys.forEach(stored::state)
                        } else if (engine.available()) {
                            prefetch(engine)
                        }
                    }
                }
            }
        }
        if (stored.hasUnsaved) scheduler.execute { save() }
    }

    private fun loadOutside(engine: CaptureEngine) {
        val loaded = engine.outsideLoad(stored.ids.toList())
        repeat(loaded.warnings) { warnOutside() }
        loaded.restores.forEachIndexed { k, restore ->
            try {
                stored.restoreResourceBaseline(k, restore.account, engine)
            } catch (stopped: CaptureEngineStopped) {
                throw stopped
            } catch (failure: Exception) {
                warnOutside()
            }
        }
        execute(engine, loaded)
    }

    private fun prefetch(engine: CaptureEngine) {
        val ids = listOfNotNull(stored.currentId) + stored.currentServers.keys.mapNotNull(stored::currentId)
        val held = ids.filterTo(mutableSetOf(), stored::isDirty)
        for (id in ids) {
            if (id in held) continue
            val (loaded, unreadable) = engine.prefetch(id)
            if (unreadable) warn("saved account state is unreadable")
            if (loaded) held += id
        }
    }

    private fun initSummaryNames(context: Context) {
        if (summaryNames == null) summaryNames = GameNames(File(context.applicationContext.filesDir, "capture/names"))
    }

    internal fun dailySummaryFile(userId: String) = synchronized(lock) { stored.dailySummaryFile(userId) }

    fun dailySummaryRows(userId: String): List<DailySummaryRow> {
        val file = dailySummaryFile(userId) ?: return emptyList()
        return runCatching { stored.readDailySummary(file) }.getOrDefault(emptyList())
    }

    fun recentChanges(
        userId: String,
        period: Int,
        now: Long = clockSeconds(),
        current: DailySummaryValues? = null,
        keys: List<String> = DEFAULT_CHANGE_KEYS,
    ): DailyChanges = dailyRecentChanges(dailySummaryRows(userId), period, now, current, keys)

    fun recentChangesNow(userId: String, period: Int, keys: List<String>, now: Long = clockSeconds()): DailyChanges {
        val state = loadState(userId)
        return try {
            dailyRecentChangesOf(dailySummaryRows(userId), period, now, state, summaryNameCache.get(), keys)
        } finally {
            releaseState(userId)
        }
    }

    fun summary(now: Long = clockSeconds()): AccountSummary? = synchronized(lock) {
        stored.currentId?.let { id -> stored.summary(id, now)?.copy(masterName = stored.displayName(id)!!) }
    }

    fun serverOf(userId: String): String? = synchronized(lock) { stored.serverOf(userId) }

    fun currentIdOf(server: String): String? = synchronized(lock) { stored.currentId(server) }

    fun accountSummaries(now: Long): List<CaptureAccount> = synchronized(lock) { stored.accounts(now) }

    private class HeldState(val engine: CaptureEngine, val id: String, val generation: Long, state: AccountState) {
        val state = state.withRawTables(Collections.unmodifiableMap(state.rawTables))
    }

    private class DashboardLoad(val id: String)

    private val dashboardLock = Any()
    private var latestLoad: DashboardLoad? = null

    @Volatile private var dashboardCopy: HeldState? = null

    fun snapshot(userId: String? = null): Pair<String, AccountState>? {
        val engine = engine()
        val (id, resident) = synchronized(lock) {
            val id = userId ?: stored.currentId ?: return null
            if (id !in stored) return null
            id to (if (engine == null) stored.residentState(id) else null)
        }
        if (engine != null) return readState(engine, id)?.let { id to it }
        return (resident ?: stored.readState(id))?.let { id to it }
    }

    fun loadState(userId: String): AccountState? {
        val source = engine() ?: return snapshot(userId)?.second
        val load = DashboardLoad(userId)
        synchronized(dashboardLock) { latestLoad = load }
        try {
            if (synchronized(lock) { userId !in stored || source !== engine() }) return null
            return readState(source, userId, load)
        } finally {
            synchronized(dashboardLock) {
                if (latestLoad === load) latestLoad = null
            }
        }
    }

    fun releaseState(userId: String) = clearDashboard(userId)

    private fun clearDashboard(id: String? = null) = synchronized(dashboardLock) {
        if (id == null || latestLoad?.id == id) latestLoad = null
        if (id == null || dashboardCopy?.id == id) dashboardCopy = null
    }

    private fun readState(engine: CaptureEngine, id: String, load: DashboardLoad? = null): AccountState? {
        if (!engine.available()) return null
        val held = dashboardCopy?.takeIf {
            it.engine === engine && it.id == id &&
                (load != null || it.state.serverTime == null || it.state.serverTime is JsonPrimitive)
        }
        return try {
            var read = engine.readState(id, held?.generation, onDisk = false)
            if (read is EngineState.None) read = engine.readState(id, held?.generation, onDisk = true)
            if (read is EngineState.Same) {
                if (held != null && read.generation == held.generation) {
                    if (load != null) return held.state
                    return held.state.withRawTables(LinkedHashMap(held.state.rawTables))
                }
                read = engine.readState(id, null, onDisk = false)
                if (read is EngineState.None) read = engine.readState(id, null, onDisk = true)
            }
            when (read) {
                is EngineState.Read -> {
                    if (load == null) return read.state
                    val copy = read.generation?.takeIf { it > 0 }?.let { HeldState(engine, id, it, read.state) }
                    synchronized(dashboardLock) {
                        if (latestLoad === load) dashboardCopy = copy
                    }
                    copy?.state ?: read.state
                }

                is EngineState.Same, EngineState.Unreadable -> {
                    warn("saved account state is unreadable")
                    null
                }

                EngineState.None -> null
            }
        } catch (stopped: CaptureEngineStopped) {
            null
        } catch (failure: Exception) {
            warn("saved account state is unreadable")
            null
        }
    }

    fun loadRoster(userId: String): FriendRoster? =
        synchronized(lock) { if (userId in stored) stored else null }?.roster(userId)

    private fun runState() = runSession.accountId?.let(stored::stateOf) ?: runSession.expectedServer?.let(stored::state)

    private fun publish() {
        _currentId.value = stored.currentId
        _accounts.value = stored.accounts(clockSeconds())
    }

    fun setRunning(running: Boolean, reason: CaptureStopReason? = null) {
        starting = false
        val changed = synchronized(lock) {
            val engine = engine()
            if (engine == null) {
                runSession.setRunning(running, runState())
                outsideWork { outside.setRunning(running) }
            } else if (engine.available()) {
                quietly { checkRun(engine.runSetRunning(running, stored.indexView())) }
                outsideWork {
                    if (engine.available()) execute(engine, engine.outsideSetRunning(running, clockSeconds()))
                }
            }
            val changed = _running.value != running
            _running.value = running
            changed
        }
        if (changed) widgetContext?.let(WidgetRefresh::requestUpdate)
        if (running) {
            _stopReason.value = null
            _tlsFailures.value = 0
            resetDropped()
        } else {
            _stopReason.value = reason
            flush()
        }
    }

    fun addTlsFailure() {
        _tlsFailures.value += 1
    }

    fun onGameResponse(target: String, payload: ByteArray, contentEncoding: String?) =
        guardedCapture(CaptureNames.path(target), payload.size) {
            val engine = engine()
            if (engine == null) {
                handleGameResponse(target, payload, contentEncoding)
            } else {
                handleEngineResponse(engine, target, payload, contentEncoding)
            }
        }

    private fun handleGameResponse(target: String, payload: ByteArray, contentEncoding: String?) {
        if (CaptureNames.isAccountPath(target) || CaptureNames.server(target) == null) return
        val path = CaptureNames.path(target)
        val parsed = parser.parse(target, payload, contentEncoding) ?: return
        val body = parsed.view
        synchronized(lock) {
            val previousCurrent = stored.currentId
            val previousServers = stored.currentServers
            val now = clockSeconds()
            stored.recordFriendFields(target, body, now)
            stored.recordSupportListShape(target, body, now)
            val rosterId = stored.friendTarget(target, body)
            val rosterChanged = rosterId != null && stored.applyFriends(rosterId, target, body, now)
            if (rosterChanged) _rosterRevision.value += 1
            if (rosterId != null &&
                (rosterChanged || stored.isUnsaved(rosterId) || stored.currentServers != previousServers)
            ) {
                publish()
                scheduleSave(rosterId)
            }
            val response = stored.apply(target, body, now, loadPrevious = !parsed.replacesAccount) {
                AccountState.applyParsed(it, target, parsed, now)
            } ?: return
            runSession.collect(target, body, response.previous, response.next, response.id)
            if (path == "battle/result" && runSession.collectingFor(response.id) &&
                (runSession.expectedServer == null || CaptureNames.server(target) == runSession.expectedServer)
            ) {
                battleInbox.add(CapturedBattle.parse(body, response.previous))
            }
            outsideWork { outside.collect(target, response) }
            publish()
            if (response.next !== response.previous || stored.currentId != previousCurrent ||
                stored.currentServers != previousServers || stored.isUnsaved(response.id)
            ) {
                scheduleSave(response.id)
            }
        }
    }

    private fun handleEngineResponse(
        engine: CaptureEngine,
        target: String,
        payload: ByteArray,
        contentEncoding: String?,
    ) {
        if (CaptureNames.isAccountPath(target)) return
        val server = CaptureNames.server(target) ?: return
        val parsed = engine.parse(CaptureNames.path(target), payload, contentEncoding) ?: return
        try {
            synchronized(lock) {
                val previousCurrent = stored.currentId
                val previousServers = stored.currentServers
                val now = clockSeconds()
                stored.recordFriendFields(target, parsed.handle, now, engine)
                parsed.view?.let { stored.recordSupportListShape(target, it, now) }
                val rosterId = stored.friendTarget(target, parsed)
                val rosterChanged = rosterId != null && stored.applyFriends(rosterId, target, parsed, now, engine)
                if (rosterChanged) _rosterRevision.value += 1
                if (rosterId != null &&
                    (rosterChanged || stored.isUnsaved(rosterId) || stored.currentServers != previousServers)
                ) {
                    publish()
                    scheduleSave(rosterId)
                }
                val response = stored.apply(target, parsed, now, engine) ?: return
                val ran = engine.run(parsed.handle, server, now)
                if (ran.delivered) battleInbox.add(ran.battle)
                ran.failure?.let { throw runFailure(it) }
                outsideWork {
                    val servers = serversOf(response.periodAccounts + response.id)
                    execute(engine, engine.outside(parsed.handle, server, servers, now, candidate()))
                }
                publish()
                if (response.changed || stored.currentId != previousCurrent ||
                    stored.currentServers != previousServers || stored.isUnsaved(response.id)
                ) {
                    scheduleSave(response.id)
                }
            }
        } finally {
            engine.releaseQuietly(parsed.handle)
        }
    }

    private fun candidate(): String = periodCandidate ?: periodId().also { periodCandidate = it }

    private fun serversOf(accounts: List<String>): Map<String, String> = accounts.mapNotNull { id ->
        stored.serverOf(id)?.let {
            id to
                it
        }
    }.toMap()

    private fun indexServers(): Map<String, String>? = serversOf(stored.ids.toList()).takeIf(CaptureEngine::fitsList)

    private fun runFailure(failure: String): Throwable = when (failure) {
        "tooLarge" -> CaptureEngineTooLarge()
        "outOfMemory" -> RustCaptureOutOfMemory()
        else -> RustCaptureFailure("the capture engine could not record the run: $failure")
    }

    private fun checkRun(call: EngineRunCall) {
        repeat(call.unreadable) { warn("saved account state is unreadable") }
        call.failure?.let { throw runFailure(it) }
    }

    private inline fun lifecycle(block: () -> Unit) {
        try {
            block()
        } catch (_: CaptureEngineStopped) {
        }
    }

    private inline fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (_: CaptureEngineStopped) {
        } catch (failure: Exception) {
            warn("the capture engine failed: ${failure.javaClass.simpleName}")
        }
    }

    private fun execute(engine: CaptureEngine, outcome: EngineOutcome, throwFailure: Boolean = false) {
        var used = outcome.periodIdUsed
        var failure: Throwable? = null
        try {
            for ((k, effect) in outcome.effects.withIndex()) {
                try {
                    when (effect) {
                        is EngineEffect.Save -> if (!effect.unlessStateFile ||
                            !stored.hasStateFile(effect.account)
                        ) {
                            stored.save(effect.account)
                        }

                        is EngineEffect.Write -> engine.effect(k, "effectWrite")

                        is EngineEffect.Delete -> engine.effect(k, "effectDelete")

                        is EngineEffect.HandOver -> OutsideLogRepository.add(entryOf(effect.entry))

                        is EngineEffect.Publish -> _openOutsideEntries.value = effect.entries.map(::entryOf)
                    }
                } catch (stopped: CaptureEngineStopped) {
                    throw stopped
                } catch (broke: Exception) {
                    failure = broke
                    if (!throwFailure) warn("outside log storage failed: ${broke.javaClass.simpleName}")
                    val (ok, periodUsed) = engine.stoppedAt(k)
                    used = periodUsed
                    if (!ok) {
                        warn("outside log storage failed: stopped")
                        execute(engine, engine.outsidePublish())
                    }
                    break
                }
            }
        } finally {
            if (used) periodCandidate = null
        }
        outcome.failure?.let {
            val failed = RustCaptureFailure("the outside log could not record: $it")
            if (failure == null && throwFailure) failure = failed else warn("outside log storage failed: $it")
        }
        if (throwFailure) failure?.let { throw it }
    }

    private fun entryOf(entry: EngineEntry) = OutsideLogEntry(
        entry.id,
        entry.accountId,
        stored.displayName(entry.accountId) ?: "#${entry.accountId}",
        entry.startedAt,
        entry.endedAt,
        entry.period,
    )

    fun outsideScriptStart(battle: Boolean = true, server: String = "KR") = synchronized(lock) {
        val engine = engine()
        if (engine == null) {
            outsideWork { outside.scriptStart(battle, server) }
        } else {
            outsideWork { if (engine.available()) scriptStart(engine, battle, server) }
        }
    }

    private fun scriptStart(engine: CaptureEngine, battle: Boolean, server: String) {
        val servers = indexServers().takeUnless { engine.exact } ?: serversOf(engine.outsideAccounts())
        execute(engine, engine.outsideScriptStart(battle, server, servers, clockSeconds()))
    }

    fun serviceStop() = synchronized(lock) {
        val engine = engine()
        if (engine == null) {
            outsideWork { outside.serviceStop() }
        } else {
            outsideWork { if (engine.available()) execute(engine, engine.outsideServiceStop(clockSeconds())) }
        }
    }

    fun startRun(server: String = "KR") = synchronized(lock) {
        battleInbox.clear()
        val engine = engine()
        if (engine == null) {
            outsideWork { outside.scriptStart(battle = true, server = server) }
            runSession.start(_running.value, stored.state(server), stored.currentId(server), server)
        } else if (engine.available()) {
            outsideWork { scriptStart(engine, true, server) }
            lifecycle { checkRun(engine.runStart(_running.value, server, stored.indexView())) }
        }
    }

    fun endRunCollection() = synchronized(lock) {
        val engine = engine()
        if (engine == null) {
            outside.scriptEnd()
            runSession.stopCollection(runState())
        } else if (engine.available()) {
            quietly { engine.outsideScriptEnd() }
            quietly {
                val call = engine.runStopCollection(stored.indexView())
                repeat(call.unreadable) { warn("saved account state is unreadable") }
            }
        }
    }

    fun finishRun(): RunGains? = synchronized(lock) {
        val engine = engine()
        if (engine == null) {
            outside.scriptEnd()
            return@synchronized runSession.finish(runState())
        }
        if (!engine.available()) return@synchronized null
        quietly { engine.outsideScriptEnd() }
        try {
            val finished = engine.runFinish(stored.indexView(), 0, FinishPart.Finished)
            repeat(finished.unreadable) { warn("saved account state is unreadable") }
            finished.failure?.let { throw runFailure(it) }
            finished.finished
        } catch (_: CaptureEngineStopped) {
            null
        }
    }

    fun finishRun(entry: BattleLogEntry): BattleLogEntry = synchronized(lock) {
        val engine = engine()
        if (engine == null) {
            outside.scriptEnd()
            val id = runSession.accountId
            val name = id?.let { stored.displayName(it) ?: "#$it" }
            val gains = runSession.finish(runState())
            return@synchronized entry.copy(
                gains = gains?.withRunCount(entry.timesRan),
                accountId = id.takeIf { gains != null },
                accountName = name.takeIf { gains != null },
            )
        }
        val nothing = entry.copy(gains = null, accountId = null, accountName = null)
        if (!engine.available()) return@synchronized nothing
        quietly { engine.outsideScriptEnd() }
        try {
            val finished = engine.runFinish(stored.indexView(), entry.timesRan, FinishPart.Gains)
            repeat(finished.unreadable) { warn("saved account state is unreadable") }
            finished.failure?.let { throw runFailure(it) }
            val id = finished.accountId
            val name = id?.let { stored.displayName(it) ?: "#$it" }
            val gains = finished.gains.takeIf { finished.hadRun }
            entry.copy(
                gains = gains,
                accountId = id.takeIf {
                    gains != null
                },
                accountName = name.takeIf { gains != null },
            )
        } catch (_: CaptureEngineStopped) {
            nothing
        }
    }

    fun discardRun() = synchronized(lock) {
        val engine = engine()
        if (engine == null) {
            outside.scriptEnd()
            runSession.discard()
        } else if (engine.available()) {
            quietly { engine.outsideScriptEnd() }
            quietly { engine.runDiscard() }
        }
    }

    fun delete() = synchronized(lock) {
        pendingSaves.values.forEach { it() }
        pendingSaves.clear()
        val engine = engine()
        if (engine == null) {
            outside.clear()
        } else if (engine.available()) {
            lifecycle { execute(engine, engine.outsideClear(), throwFailure = true) }
        }
        stored.clear()
        clearDashboard()
        resetDropped()
        publish()
        captureSafely("chaldeaSyncDeletedAll") { ChaldeaSyncManager.onAccountDeleted(null) }
    }

    fun rename(userId: String, name: String) = synchronized(lock) {
        stored.rename(userId, name)
        val engine = engine()
        if (engine == null) {
            outside.publish()
        } else if (engine.available()) {
            lifecycle { execute(engine, engine.outsidePublish(), throwFailure = true) }
        }
        publish()
        scheduleSave(userId)
    }

    fun delete(userId: String) = synchronized(lock) {
        pendingSaves.remove(userId)?.invoke()
        val engine = engine()
        if (engine == null) {
            outside.delete(userId)
        } else if (engine.available()) {
            lifecycle { execute(engine, engine.outsideDelete(userId), throwFailure = true) }
        }
        stored.delete(userId)
        releaseState(userId)
        publish()
        captureSafely("chaldeaSyncDeleted") { ChaldeaSyncManager.onAccountDeleted(userId) }
    }

    internal fun notifyChaldeaSync(written: List<String>) {
        captureSafely("chaldeaSyncSaved") { ChaldeaSyncManager.onAccountsSaved(written) }
    }

    private fun scheduleSave(userId: String) {
        pendingSaves.remove(userId)?.invoke()
        pendingSaves[userId] = scheduler.schedule(SAVE_DELAY_SECONDS) { save(userId) }
    }

    private fun flush() = synchronized(lock) {
        pendingSaves.values.forEach { it() }
        pendingSaves.clear()
        scheduler.execute { save() }
    }

    private fun save(userId: String? = null) = synchronized(lock) {
        if (userId != null) pendingSaves.remove(userId)
        runCatching { stored.save(userId) }
            .onSuccess { written ->
                widgetContext?.let { context -> runCatching { ApWidgetRefresh.onAccountSaved(context, userId) } }
                if (written.isNotEmpty()) notifyChaldeaSync(written)
            }
            .onFailure { warn("saving the account state failed: ${it.javaClass.simpleName}") }
        Unit
    }

    internal fun restartForTest() = synchronized(lock) {
        pendingSaves.values.forEach { it() }
        pendingSaves.clear()
        stored = CaptureAccounts(::warn, disk, dailySummary).also { it.engine = engine() }
        runSession = CaptureRunSession { clockSeconds() }
        outside = newOutside()
        periodCandidate = null
        clearDashboard()
        initialized = false
        indexLoaded = false
        _running.value = false
        _openOutsideEntries.value = emptyList()
        battleInbox.clear()
        resetDropped()
        publish()
    }
}

// #254
internal fun guardedCapture(path: String, encodedSize: Int, block: () -> Unit) {
    try {
        block()
    } catch (_: CaptureEngineStopped) {
    } catch (t: Throwable) {
        Timber.w("Capture: handling %s (%d bytes) failed: %s", path, encodedSize, t.javaClass.simpleName)
        val reason = when (t) {
            is RustCaptureOutOfMemory -> CaptureDropReason.OutOfMemory
            is CaptureEngineTooLarge -> CaptureDropReason.TooLarge
            else -> CaptureDropReason.HandlerFailure
        }
        CaptureTracker.recordDroppedResponse(path, encodedSize.toLong(), reason)
    }
}
