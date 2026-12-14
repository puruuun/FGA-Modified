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
import io.github.fate_grand_automata.widget.ApWidgetRefresh
import io.github.fate_grand_automata.widget.WidgetRefresh
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit

enum class CaptureStopReason { User, Service, Revoked, Error, Unsupported }

enum class CaptureDropReason {
    TooLarge,
    OutOfMemory,
    HandlerFailure,
}

data class DroppedResponse(val time: Long, val path: String, val size: Long, val reason: CaptureDropReason)

object CaptureTracker {
    @Volatile var starting = false
        internal set

    @Volatile internal var clockSeconds: () -> Long = { System.currentTimeMillis() / 1000 }
    internal val battleInbox = CaptureBattleInbox()
    internal val rustParser = RustCaptureParser(BuildConfig.NATIVE_READER, RustCaptureNative)

    @Volatile internal var parser: ICaptureParser = rustParser
    val engineUnavailable: StateFlow<CaptureEngineUnavailable?> get() = rustParser.unavailable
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
        val now = System.currentTimeMillis() / 1000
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

    // #258
    private val diskExecutor = Executors.newSingleThreadExecutor(lowPriority("capture-disk"))
    private val summaryExecutor = Executors.newSingleThreadExecutor(lowPriority("capture-summary"))
    private val onDiskThread = ThreadLocal<Boolean>()
    private val disk = object : DiskRunner {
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
    private val pendingSaves = mutableMapOf<String, ScheduledFuture<*>>()
    private var initialized = false
    private var widgetContext: Context? = null
    private val lock = Any()

    @Volatile private var summaryNames: GameNames? = null
    private val summaryNameCache = DailySummaryNames { list, server ->
        summaryNames?.cachedRows(list, server).orEmpty()
    }
    private val dailySummary = dailySummaryWriter(summaryNameCache::get)
    private val stored = CaptureAccounts({ Timber.w("Capture: %s", it) }, disk, dailySummary)
    private val runSession = CaptureRunSession()
    private val outside = CaptureOutsideSession(
        stored,
        OutsideLogRepository::add,
        warn = { Timber.w("Capture: unreadable outside period") },
    )
    val openOutsideEntries = outside.openEntries

    fun deleteOutsideEntry(id: String) = synchronized(lock) {
        outsideWork { outside.deleteEntry(id) }
        OutsideLogRepository.delete(id)
    }

    fun clearOutsideEntries() = synchronized(lock) {
        outsideWork { outside.clear() }
        OutsideLogRepository.clear()
    }

    private inline fun outsideWork(block: () -> Unit) {
        runCatching(block).onFailure { Timber.w("Capture: outside log storage failed: %s", it.javaClass.simpleName) }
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
        if (initialized) return@synchronized
        stored.load(CertStore.directory(context))
        outsideWork {
            OutsideLogRepository.init(context.filesDir) {
                LogRetentionPrefsCore.normalize(LogRetentionPrefsCore.fromContext(context).limit.get())
            }
            outside.load(CertStore.directory(context))
        }
        initialized = true
        indexLoaded = true
        publish()
        if (stored.currentId != null || stored.currentServers.isNotEmpty()) {
            io.execute {
                synchronized(lock) {
                    runCatching {
                        stored.state
                        stored.currentServers.keys.forEach(stored::state)
                    }
                }
            }
        }
        if (stored.hasUnsaved) io.execute { save() }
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
    ): DailyChanges = dailyRecentChanges(dailySummaryRows(userId), period, now, current)

    fun summary(now: Long = System.currentTimeMillis() / 1000): AccountSummary? = synchronized(lock) {
        stored.currentId?.let { id -> stored.summary(id, now)?.copy(masterName = stored.displayName(id)!!) }
    }

    fun serverOf(userId: String): String? = synchronized(lock) { stored.serverOf(userId) }

    fun currentIdOf(server: String): String? = synchronized(lock) { stored.currentId(server) }

    fun accountSummaries(now: Long): List<CaptureAccount> = synchronized(lock) { stored.accounts(now) }

    fun snapshot(userId: String? = null): Pair<String, AccountState>? {
        val (id, resident) = synchronized(lock) {
            val id = userId ?: stored.currentId ?: return null
            if (id !in stored) return null
            id to stored.residentState(id)
        }
        return (resident ?: stored.readState(id))?.let { id to it }
    }

    fun loadState(userId: String): AccountState? = snapshot(userId)?.second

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
            runSession.setRunning(running, runState())
            outsideWork { outside.setRunning(running) }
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
        guardedCapture(CaptureNames.path(target), payload.size) { handleGameResponse(target, payload, contentEncoding) }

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

    fun outsideScriptStart(battle: Boolean = true, server: String = "KR") =
        synchronized(lock) { outsideWork { outside.scriptStart(battle, server) } }
    fun serviceStop() = synchronized(lock) { outsideWork { outside.serviceStop() } }
    fun startRun(server: String = "KR") = synchronized(lock) {
        battleInbox.clear()
        outsideWork { outside.scriptStart(battle = true, server = server) }
        runSession.start(_running.value, stored.state(server), stored.currentId(server), server)
    }
    fun endRunCollection() = synchronized(lock) {
        outside.scriptEnd()
        runSession.stopCollection(runState())
    }
    fun finishRun() = synchronized(lock) {
        outside.scriptEnd()
        runSession.finish(runState())
    }

    fun finishRun(entry: BattleLogEntry): BattleLogEntry = synchronized(lock) {
        outside.scriptEnd()
        val id = runSession.accountId
        val name = id?.let { stored.displayName(it) ?: "#$it" }
        val gains = runSession.finish(runState())
        entry.copy(
            gains = gains?.withRunCount(entry.timesRan),
            accountId = id.takeIf { gains != null },
            accountName = name.takeIf { gains != null },
        )
    }

    fun discardRun() = synchronized(lock) {
        outside.scriptEnd()
        runSession.discard()
    }

    fun delete() = synchronized(lock) {
        pendingSaves.values.forEach { it.cancel(false) }
        pendingSaves.clear()
        outside.clear()
        stored.clear()
        resetDropped()
        publish()
        captureSafely("chaldeaSyncDeletedAll") { ChaldeaSyncManager.onAccountDeleted(null) }
    }

    fun rename(userId: String, name: String) = synchronized(lock) {
        stored.rename(userId, name)
        outside.publish()
        publish()
        scheduleSave(userId)
    }

    fun delete(userId: String) = synchronized(lock) {
        pendingSaves.remove(userId)?.cancel(false)
        outside.delete(userId)
        stored.delete(userId)
        publish()
        captureSafely("chaldeaSyncDeleted") { ChaldeaSyncManager.onAccountDeleted(userId) }
    }

    internal fun notifyChaldeaSync(written: List<String>) {
        captureSafely("chaldeaSyncSaved") { ChaldeaSyncManager.onAccountsSaved(written) }
    }

    private fun scheduleSave(userId: String) {
        pendingSaves.remove(userId)?.cancel(false)
        pendingSaves[userId] = io.schedule({ save(userId) }, SAVE_DELAY_SECONDS, TimeUnit.SECONDS)
    }

    private fun flush() = synchronized(lock) {
        pendingSaves.values.forEach { it.cancel(false) }
        pendingSaves.clear()
        io.execute { save() }
    }

    private fun save(userId: String? = null) = synchronized(lock) {
        if (userId != null) pendingSaves.remove(userId)
        runCatching { stored.save(userId) }
            .onSuccess { written ->
                widgetContext?.let { context -> runCatching { ApWidgetRefresh.onAccountSaved(context, userId) } }
                if (written.isNotEmpty()) notifyChaldeaSync(written)
            }
            .onFailure { Timber.w("Capture: saving the account state failed: %s", it.javaClass.simpleName) }
        Unit
    }
}

// #254
internal fun guardedCapture(path: String, encodedSize: Int, block: () -> Unit) {
    try {
        block()
    } catch (t: Throwable) {
        Timber.w("Capture: handling %s (%d bytes) failed: %s", path, encodedSize, t.javaClass.simpleName)
        val reason =
            if (t is RustCaptureOutOfMemory) CaptureDropReason.OutOfMemory else CaptureDropReason.HandlerFailure
        CaptureTracker.recordDroppedResponse(path, encodedSize.toLong(), reason)
    }
}
