package io.github.fate_grand_automata.capture

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// #952, docs/qa/capture-c2.md
class CaptureEngineConcurrencyTest {
    @TempDir lateinit var directory: File

    @Test fun responsesReadsSavesAndLifecycleTogetherEndWithNothingHeld() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val lockField = CaptureTracker::class.java.getDeclaredField("lock").apply { isAccessible = true }
        val trackerLock = lockField.get(CaptureTracker)
        val parseUnderLock = AtomicInteger()
        val diskOffThread = AtomicInteger()
        val callsOnDisk = AtomicInteger()
        val calls = AtomicInteger()
        fun check(method: String, disk: Boolean) {
            calls.incrementAndGet()
            if (method == "parse" && Thread.holdsLock(trackerLock)) parseUnderLock.incrementAndGet()
            val onDiskThread = Thread.currentThread().name == "capture-disk"
            if (onDiskThread) callsOnDisk.incrementAndGet()
            if (disk != onDiskThread) diskOffThread.incrementAndGet()
        }
        val base = HostEngine.native
        val watched = object : CaptureEngineNative by base {
            override fun parse(path: String, payload: ByteArray, contentEncoding: String?) =
                base.parse(path, payload, contentEncoding).also { check("parse", false) }
            override fun merge(
                handle: Long,
                id: String,
                loadPrevious: Boolean,
                inIndex: Boolean,
                current: Boolean,
                now: Long,
                exact: Boolean,
            ) = base.merge(handle, id, loadPrevious, inIndex, current, now, exact).also { check("merge", false) }
            override fun load() = base.load().also { check("load", true) }
            override fun saveState(id: String) = base.saveState(id).also { check("saveState", true) }
            override fun writeRoster(handle: Long) = base.writeRoster(handle).also { check("writeRoster", true) }
            override fun writeDiagnostic(handle: Long) =
                base.writeDiagnostic(handle).also { check("writeDiagnostic", true) }
            override fun prefetch(id: String) = base.prefetch(id).also { check("prefetch", true) }
            override fun loadFolder(name: String) = base.loadFolder(name).also { check("loadFolder", true) }
            override fun readState(id: String, known: Long, disk: Boolean) =
                base.readState(id, known, disk).also { check("readState", disk) }
            override fun retain(keep: Array<String>) = base.retain(keep).also { check("retain", false) }
        }
        val forward = object : DiskRunner {
            override fun <T> run(block: () -> T): T = CaptureTracker.diskRunner.run(block)
        }
        val engine = CaptureEngine(true, watched, forward)
        val previousScheduler = CaptureTracker.scheduler
        val previousCore = CaptureTracker.core
        val previousClock = CaptureTracker.clockSeconds
        try {
            engine.outsideClear()
            engine.outsideSetRunning(false, 1)
            engine.outsideScriptEnd()
            engine.runDiscard()
            engine.clearAccounts()
            OutsideLogRepository.resetForTest()
            CaptureTracker.restartForTest()
            CaptureTracker.core = CaptureTracker.NativeCore(engine)
            var clock = 1_800_000_000L
            CaptureTracker.clockSeconds = { synchronized(this) { ++clock } }
            CaptureTracker.initAt(File(directory, "capture"), File(directory, "files")) { 100 }
            CaptureTracker.setRunning(true)
            val responses = SyntheticFlows.all.flatMap { build -> build().steps.filterIsInstance<Respond>() }
            val failures = mutableListOf<Throwable>()
            val done = CountDownLatch(6)
            fun worker(body: () -> Unit) = Thread {
                try {
                    body()
                } catch (t: Throwable) {
                    synchronized(failures) { failures += t }
                } finally {
                    done.countDown()
                }
            }.apply {
                isDaemon = true
                start()
            }
            repeat(3) { n ->
                worker {
                    repeat(4) {
                        responses.forEachIndexed { i, r ->
                            if (i % 3 ==
                                n
                            ) {
                                CaptureTracker.onGameResponse(r.target, r.payload, r.encoding)
                            }
                        }
                    }
                }
            }
            worker {
                repeat(400) {
                    for (account in CaptureTracker.accountSummaries(0)) {
                        CaptureTracker.loadState(account.id)
                        CaptureTracker.snapshot(account.id)
                        CaptureTracker.releaseState(account.id)
                    }
                }
            }
            worker {
                repeat(30) {
                    CaptureTracker.startRun("KR")
                    CaptureTracker.endRunCollection()
                    CaptureTracker.finishRun()
                    CaptureTracker.outsideScriptStart(false, "JP")
                }
            }
            worker {
                repeat(30) {
                    CaptureTracker.setRunning(false)
                    CaptureTracker.setRunning(true)
                }
            }
            assertTrue(done.await(300, TimeUnit.SECONDS), "a thread did not finish: deadlock")
            CaptureTracker.setRunning(false)
            val drained = CountDownLatch(1)
            CaptureTracker.scheduler.execute {
                CaptureTracker.diskRunner.post { drained.countDown() }
            }
            assertTrue(drained.await(60, TimeUnit.SECONDS), "capture saves or daily summaries did not finish")
            val status = engine.status()
            fun number(key: String) = (status[key] as JsonPrimitive).longOrNull
            println(
                "C2-5b CONCURRENCY responses=${responses.size * 4} calls=${calls.get()} onDisk=${callsOnDisk.get()} " +
                    "failures=${failures.size} parseUnderLock=${parseUnderLock.get()} " +
                    "diskMismatch=${diskOffThread.get()} " +
                    "handles=${number(
                        "handles",
                    )} waitingBytes=${number("waitingBytes")} accounts=${CaptureTracker.accountSummaries(0).size}",
            )
            failures.forEach { it.printStackTrace() }
            assertEquals(emptyList(), failures)
            assertEquals(null, engine.unavailable.value)
            assertEquals(0L, number("handles"))
            assertEquals(0L, number("waitingBytes"))
            assertEquals(0, parseUnderLock.get())
            assertEquals(0, diskOffThread.get())
            assertTrue(callsOnDisk.get() > 0)
            assertTrue(CaptureTracker.accountSummaries(0).isNotEmpty())
        } finally {
            OutsideLogRepository.resetForTest()
            CaptureTracker.restartForTest()
            CaptureTracker.scheduler = previousScheduler
            CaptureTracker.core = previousCore
            CaptureTracker.clockSeconds = previousClock
        }
    }
}
