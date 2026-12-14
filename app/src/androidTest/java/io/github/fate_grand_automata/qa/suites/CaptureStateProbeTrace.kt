package io.github.fate_grand_automata.qa.suites

import android.os.Debug
import android.os.SystemClock
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.CaptureWriteTimer
import io.github.fate_grand_automata.capture.DiskRunner
import io.github.fate_grand_automata.capture.captureWriteTimer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

// docs/qa/capture-c2-speed.md, #952
internal object ProbeTrace {
    private class Event(
        val kind: String,
        val name: String,
        val detail: String?,
        val atNanos: Long,
        val tid: Int,
        val thread: String,
        val values: DoubleArray,
    ) {
        var cpu: CpuPoint? = null
    }

    private var armed = false
    private var phase = ""
    private var origin = 0L
    private val events = ArrayList<Event>()
    private val phases = ArrayList<Pair<String, Event>>()
    private var previousDisk: DiskRunner? = null
    private var previousWrites: CaptureWriteTimer? = null

    private fun ms(nanos: Long) = nanos / 1_000_000.0

    fun record(kind: String, name: String, atNanos: Long, vararg values: Double) =
        recordWith(kind, name, null, atNanos, *values)

    @Synchronized
    fun recordWith(kind: String, name: String, detail: String?, atNanos: Long, vararg values: Double) {
        if (!armed) return
        val event = Event(
            kind,
            name,
            detail,
            atNanos,
            android.os.Process.myTid(),
            Thread.currentThread().name,
            values,
        )
        events += event
        phases += phase to event
    }

    fun install() {
        val inner = CaptureTracker.diskRunner
        previousDisk = inner
        previousWrites = captureWriteTimer
        CaptureTracker.diskRunner = object : DiskRunner {
            override fun <T> run(block: () -> T): T {
                val submitted = SystemClock.elapsedRealtimeNanos()
                var began = 0L
                var ended = 0L
                try {
                    return inner.run {
                        began = SystemClock.elapsedRealtimeNanos()
                        try {
                            block()
                        } finally {
                            ended = SystemClock.elapsedRealtimeNanos()
                            record("diskBlock", "disk", began, ms(ended - began))
                        }
                    }
                } finally {
                    val back = SystemClock.elapsedRealtimeNanos()
                    record(
                        "diskRun",
                        "disk",
                        submitted,
                        ms(back - submitted),
                        ms(began - submitted),
                        ms(ended - began),
                        ms(back - ended),
                    )
                }
            }
        }
        captureWriteTimer = CaptureWriteTimer { name, nanos ->
            record("write", name, SystemClock.elapsedRealtimeNanos() - nanos, ms(nanos))
        }
    }

    fun uninstall() {
        previousDisk?.let { CaptureTracker.diskRunner = it }
        captureWriteTimer = previousWrites
        previousDisk = null
        previousWrites = null
        synchronized(this) {
            armed = false
            events.clear()
            phases.clear()
        }
    }

    @Synchronized
    fun begin(name: String) {
        armed = true
        phase = name
        origin = SystemClock.elapsedRealtimeNanos()
        events.clear()
        phases.clear()
    }

    @Synchronized
    fun phase(name: String) {
        resolve()
        phase = name
    }

    private fun resolve() {
        val cpus = HashMap<Int, CpuPoint>()
        for (event in events) {
            if (event.cpu == null) event.cpu = cpus.getOrPut(event.tid) { probeThreadCpu(event.tid) }
        }
    }

    @Synchronized
    fun end(): Map<String, JSONArray> {
        armed = false
        resolve()
        val out = LinkedHashMap<String, JSONArray>()
        for ((name, event) in phases) {
            val json = JSONObject().put("kind", event.kind).put("name", event.name)
                .put("atMs", ms(event.atNanos - origin)).put("thread", event.thread).put("tid", event.tid)
                .put("lastCpu", event.cpu?.cpu ?: JSONObject.NULL)
                .put("lastFreqKHz", event.cpu?.freqKHz ?: JSONObject.NULL)
            event.detail?.let { json.put("stage", it) }
            when (event.kind) {
                "diskRun" -> json.put("totalMs", event.values[0]).put("queueMs", event.values[1])
                    .put("blockMs", event.values[2]).put("returnMs", event.values[3])

                "diskBlock", "write" -> json.put("ms", event.values[0])

                "call" -> json.put("jniMs", event.values[0]).put("decodeMs", event.values[1])

                "diskWait" -> json.put("ms", event.values[0])
            }
            out.getOrPut(name) { JSONArray() }.put(json)
        }
        events.clear()
        phases.clear()
        return out
    }
}

internal class ProbeSnapshot private constructor(
    val at: Long,
    val cpu: CpuPoint,
    val sched: LongArray?,
    val gc: LongArray,
    val dirtyKb: Long?,
    val writebackKb: Long?,
) {
    companion object {
        private val GC_STATS = listOf(
            "art.gc.gc-count",
            "art.gc.gc-time",
            "art.gc.blocking-gc-count",
            "art.gc.blocking-gc-time",
        )

        fun take(): ProbeSnapshot {
            val memory = meminfo()
            return ProbeSnapshot(
                SystemClock.elapsedRealtimeNanos(),
                cpuPoint(),
                schedstat(),
                LongArray(GC_STATS.size) { Debug.getRuntimeStat(GC_STATS[it])?.toLongOrNull() ?: -1 },
                memory["Dirty"],
                memory["Writeback"],
            )
        }

        private fun schedstat(): LongArray? = runCatching {
            File("/proc/thread-self/schedstat").readText().trim().split(' ').map { it.toLong() }.toLongArray()
        }.getOrNull()

        private fun meminfo(): Map<String, Long> = runCatching {
            File("/proc/meminfo").readLines().mapNotNull { line ->
                val name = line.substringBefore(':')
                if (name != "Dirty" && name != "Writeback") return@mapNotNull null
                name to line.substringAfter(':').trim().substringBefore(' ').toLong()
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    fun json(after: ProbeSnapshot): JSONObject {
        val out = JSONObject()
            .put("cpu", JSONArray(listOf(cpu.cpu ?: JSONObject.NULL, after.cpu.cpu ?: JSONObject.NULL)))
            .put("freqKHz", JSONArray(listOf(cpu.freqKHz ?: JSONObject.NULL, after.cpu.freqKHz ?: JSONObject.NULL)))
            .put("dirtyKb", JSONArray(listOf(dirtyKb ?: JSONObject.NULL, after.dirtyKb ?: JSONObject.NULL)))
            .put(
                "writebackKb",
                JSONArray(listOf(writebackKb ?: JSONObject.NULL, after.writebackKb ?: JSONObject.NULL)),
            )
            .put("gcCount", after.gc[0] - gc[0]).put("gcMs", after.gc[1] - gc[1])
            .put("blockingGcCount", after.gc[2] - gc[2]).put("blockingGcMs", after.gc[3] - gc[3])
        val from = sched
        val to = after.sched
        if (from != null && to != null && from.size >= 3 && to.size >= 3) {
            out.put("runMs", (to[0] - from[0]) / 1_000_000.0).put("runqueueMs", (to[1] - from[1]) / 1_000_000.0)
                .put("slices", to[2] - from[2])
        }
        return out
    }
}

internal fun probeThreadCpu(tid: Int): CpuPoint = runCatching {
    val text = File("/proc/self/task/$tid/stat").readText()
    val cpu = text.substring(text.lastIndexOf(')') + 1).trim().split(' ').getOrNull(36)?.toIntOrNull()
    val freq = cpu?.let {
        runCatching {
            File("/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq").readText().trim().toLong()
        }.getOrNull()
    }
    CpuPoint(cpu, freq)
}.getOrDefault(CpuPoint(null, null))

internal class IterationLog {
    val iterations = JSONArray()
    private var current: JSONObject? = null
    private var before: ProbeSnapshot? = null

    fun start(round: Int) {
        current = JSONObject().put("round", round)
        ProbeTrace.begin("prelude")
    }

    fun <T> step(name: String, block: () -> T): T {
        ProbeTrace.phase(name)
        before = ProbeSnapshot.take()
        val out = block()
        val after = ProbeSnapshot.take()
        ProbeTrace.phase("between")
        checkNotNull(current).put(name, checkNotNull(before).json(after))
        return out
    }

    fun finish(keep: Boolean, totals: Map<String, Double>, rest: Map<String, Double>) {
        val events = ProbeTrace.end()
        val iteration = checkNotNull(current)
        current = null
        if (!keep) return
        for ((phase, list) in events) {
            val holder = iteration.optJSONObject(phase) ?: JSONObject().also { iteration.put(phase, it) }
            holder.put("events", list)
        }
        totals.forEach { (name, ms) -> iteration.optJSONObject(name)?.put("totalMs", ms) }
        rest.forEach { (name, ms) -> iteration.optJSONObject(name)?.put("kotlinRestMs", ms) }
        iterations.put(iteration)
    }
}
