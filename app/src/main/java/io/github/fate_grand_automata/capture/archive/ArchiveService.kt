package io.github.fate_grand_automata.capture.archive

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CancellationException
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal data class ArchiveStatus(
    val pending: Int = 0,
    val unavailable: Boolean = false,
    val overflow: Boolean = false,
)

internal class ArchiveService(
    private val book: ArchiveBook,
    private val enabled: () -> Boolean,
    private val location: () -> String,
    private val open: (String, Boolean) -> ArchiveFolder?,
    private val lost: () -> Unit = {},
) : ArchiveReceiver {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val io = Mutex()
    private val scheduled = AtomicBoolean()
    private val urgent = AtomicBoolean()
    private val state = MutableStateFlow(ArchiveStatus())
    val status = state.asStateFlow()
    private var lastAttempt = 0L
    private val available = Semaphore(65536)
    private val writer = ThreadPoolExecutor(
        0,
        1,
        15L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(128),
        { task ->
            Thread(task, "account-history").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        },
        ThreadPoolExecutor.AbortPolicy(),
    )

    private fun overflow() {
        state.update { it.copy(overflow = true) }
        runCatching { lost() }
    }

    fun acknowledgeOverflow() {
        state.update { it.copy(overflow = false) }
    }

    override fun offer(owner: ArchiveOwner, record: ArchiveRecord) {
        if (!enabled()) return
        val cost = record.weight()
        if (!available.tryAcquire(cost)) return overflow()
        runCatching {
            writer.execute {
                try {
                    if (enabled()) stage(owner, record)
                } catch (_: Exception) {
                    overflow()
                } finally {
                    available.release(cost)
                }
            }
        }.onFailure {
            available.release(cost)
            overflow()
        }
    }

    private fun stage(owner: ArchiveOwner, record: ArchiveRecord) {
        if (!book.stage(owner, record)) overflow()
        state.update { it.copy(pending = book.pendingCount()) }
        val now = System.nanoTime()
        if (record.day == null || lastAttempt == 0L || now - lastAttempt >= TimeUnit.MINUTES.toNanos(1)) {
            lastAttempt = now
            requestSync()
        }
    }

    fun afterCapture() {
        runCatching { writer.execute(::requestSync) }.onFailure { requestSync() }
    }

    fun requestSync() {
        if (!enabled()) return
        urgent.set(true)
        if (!scheduled.compareAndSet(false, true)) return
        scope.launch {
            try {
                do {
                    urgent.set(false)
                    drain()
                } while (urgent.get())
            } finally {
                scheduled.set(false)
                if (urgent.get()) requestSync()
            }
        }
    }

    private suspend fun drain() = io.withLock {
        if (!enabled()) return@withLock
        val key = location()
        val success = try {
            book.pendingCount() == 0 || open(key, true)?.let {
                book.flush(it) { enabled() && location() == key }
            } == true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        state.update { it.copy(pending = book.pendingCount(), unavailable = !success) }
    }

    suspend fun sync() = withContext(Dispatchers.IO) {
        if (enabled()) {
            val barrier = CompletableDeferred<Unit>()
            try {
                writer.execute { barrier.complete(Unit) }
                barrier.await()
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                state.update { it.copy(pending = book.pendingCount()) }
            }
            drain()
        }
    }

    suspend fun imported(): List<GrowthReport> = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        io.withLock {
            val key = location()
            val root = openForRead(key) ?: return@withLock emptyList()
            try {
                val profiles = GrowthTransfer.imported(root) { job.ensureActive() }
                if (key == location()) profiles else emptyList()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                state.update { it.copy(unavailable = true) }
                emptyList()
            }
        }
    }

    suspend fun exportGrowth(owner: ArchiveOwner, name: String, destination: File, key: String): GrowthReport {
        check(key == location())
        sync()
        return transfer(key, create = false) { root, active ->
            check(!book.hasPending(owner))
            destination.outputStream().use { GrowthTransfer.export(root, owner, name, it, active) }
        }
    }

    suspend fun restoreGrowth(source: File, report: GrowthReport, key: String): Boolean =
        transfer(key, create = true) { root, active -> GrowthTransfer.restore(source, report, root, active) }

    private suspend fun <T> transfer(key: String, create: Boolean, action: (ArchiveFolder, () -> Unit) -> T): T =
        withContext(Dispatchers.IO) {
            val job = currentCoroutineContext()
            val active = {
                job.ensureActive()
                check(key == location())
            }
            io.withLock {
                active()
                val root = checkNotNull(open(key, create))
                action(root, active)
            }
        }

    suspend fun days(
        owner: ArchiveOwner,
        detail: ArchiveDetail = ArchiveDetail.Summary,
        from: String? = null,
        to: String? = null,
    ): ArchiveRead = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        io.withLock {
            val key = location()
            val volume = openForRead(key)
            val result = book.read(owner, volume, detail, from, to) { job.ensureActive() }
            state.update { it.copy(pending = book.pendingCount()) }
            if (key == location()) result else ArchiveRead(emptyList(), true)
        }
    }

    private fun openForRead(key: String): ArchiveFolder? = try {
        open(key, false).also {
            if (book.pendingCount() == 0) state.update { old -> old.copy(unavailable = false) }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        state.update { it.copy(unavailable = true) }
        null
    }

    suspend fun logs(owner: ArchiveOwner, date: String?): ArchiveLogs = withContext(Dispatchers.IO) {
        val job = currentCoroutineContext()
        io.withLock {
            val key = location()
            val result = book.logs(owner, openForRead(key), date) { job.ensureActive() }
            if (key == location()) result else ArchiveLogs(damaged = true)
        }
    }

    suspend fun importHistory(owner: ArchiveOwner, rows: Flow<ArchiveRecord>): Boolean = withContext(Dispatchers.IO) {
        if (!enabled()) return@withContext false
        val key = location()
        val success = io.withLock {
            try {
                val previous = book.read(owner, openForRead(key))
                val days = previous.days.associateTo(mutableMapOf()) { it.date to it.savedAt }
                var complete = !previous.damaged
                rows.collect { source ->
                    check(enabled() && location() == key)
                    val row = source.forImport()
                    if (row.missingBattles) complete = false
                    if (row.day == null || row.updatesDay(days[row.date])) {
                        if (row.day != null) days[row.date] = row.stamp
                        if (!book.stage(owner, row)) {
                            overflow()
                            error("Archive queue is full")
                        }
                    }
                }
                complete
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            } finally {
                state.update { it.copy(pending = book.pendingCount()) }
            }
        }
        if (!enabled() || key != location()) return@withContext false
        drain()
        success
    }
}
