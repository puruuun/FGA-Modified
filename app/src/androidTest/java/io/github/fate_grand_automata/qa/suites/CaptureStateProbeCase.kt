package io.github.fate_grand_automata.qa.suites

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import io.github.fate_grand_automata.capture.CaptureAccounts
import io.github.fate_grand_automata.capture.CaptureCore
import io.github.fate_grand_automata.capture.CaptureEngine
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.DiskRunner
import io.github.fate_grand_automata.capture.EngineTimer
import io.github.fate_grand_automata.capture.KotlinCaptureCore
import io.github.fate_grand_automata.capture.OutsideLogRepository
import io.github.fate_grand_automata.capture.apply
import io.github.fate_grand_automata.capture.chaldea.ChaldeaSyncManager
import io.github.fate_grand_automata.capture.kotlinAccounts
import io.github.fate_grand_automata.capture.parser
import io.github.fate_grand_automata.capture.rustParser
import io.github.fate_grand_automata.capture.stateOf
import io.github.fate_grand_automata.scripts.capture.AccountDelta
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.BattleGains
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.CapturedBattle
import io.github.fate_grand_automata.scripts.capture.FriendRoster
import io.github.fate_grand_automata.scripts.capture.ICaptureParser
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser
import io.github.fate_grand_automata.scripts.capture.ParsedResponse
import io.github.fate_grand_automata.scripts.capture.applyParsed
import io.github.fate_grand_automata.scripts.capture.between
import io.github.fate_grand_automata.scripts.capture.parse
import io.github.fate_grand_automata.scripts.capture.update
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

// docs/design/0027-capture-rust.md, #952
internal fun runCaptureStateProbe(
    test: String,
    runner: io.github.fate_grand_automata.qa.SupportDeviceTestRunner,
): JSONObject {
    trackerInUse()?.let { reason ->
        Log.w(CAPTURE_TAG, "$test: skipped, $reason")
        return JSONObject().put("test", test).put("skipped", reason)
    }
    val base = runner.targetContext
    val own = File(base.cacheDir, "capture-state-probe-${System.nanoTime()}")
    check(own.mkdirs()) { "cannot create $own" }
    ownedBase = own
    val previousParser = CaptureTracker.parser
    val previousCore = CaptureTracker.core
    val previousHooks = ChaldeaSyncManager.hooks
    ChaldeaSyncManager.hooks = null
    val engine = CaptureTracker.captureEngine
    val modes = JSONArray()
    val skippedModes = JSONObject()
    var initialisedHere = false
    fun teardown() {
        runCatching { CaptureTracker.setRunning(false) }
        runCatching { CaptureTracker.discardRun() }
        runCatching { CaptureTracker.delete() }
        runCatching { OutsideLogRepository.clear() }
    }
    ProbeTrace.install()
    try {
        val rustOk = CaptureTracker.rustParser.available()
        engine.available()
        val engineUnavailable = engine.unavailable.value
        if (!rustOk) {
            skippedModes.put("rust", "the Rust parser is unavailable")
            Log.w(CAPTURE_TAG, "$test: the Rust parser is unavailable, the rust mode is skipped")
        }
        if (engineUnavailable != null) {
            skippedModes.put("engine", engineUnavailable.toString())
            Log.w(CAPTURE_TAG, "$test: the capture engine mode is skipped, $engineUnavailable")
        }
        val order = listOf("kotlin", "rust", "engine", "engine", "rust", "kotlin").filter {
            when (it) {
                "rust" -> rustOk
                "engine" -> engineUnavailable == null
                else -> true
            }
        }
        order.forEachIndexed { index, name ->
            val position = index + 1
            val root = File(own, "p$position-$name")
            check(root.mkdirs()) { "cannot create $root" }
            val context = object : ContextWrapper(base) {
                override fun getFilesDir(): File = root
                override fun getApplicationContext(): Context = this
            }
            if (initialisedHere) {
                teardown()
                runCatching { engine.clearAccounts() }
            }
            val core = if (name == "engine") CaptureTracker.NativeCore(engine) else KotlinCaptureCore()
            val parser: ICaptureParser? = when (name) {
                "kotlin" -> KotlinCaptureParser()
                "rust" -> CaptureTracker.rustParser
                else -> null
            }
            CaptureTracker.core = core
            if (parser != null) CaptureTracker.parser = parser
            CaptureTracker.restartForTest()
            OutsideLogRepository.resetForTest()
            CaptureTracker.init(context)
            initialisedHere = true
            val temperature = batteryTemperature(base)
            val interactive = (base.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive
            val mode = try {
                stateMode(name, parser, root, File(own, "p$position-$name-save"))
            } catch (error: Throwable) {
                Log.e(
                    CAPTURE_TAG,
                    "$test: pass $position ($name) failed: ${error.javaClass.simpleName}: ${error.message}",
                    error,
                )
                throw error
            }
            mode.put("pass", position).put("passes", order.size).put("batteryTempC", temperature ?: JSONObject.NULL)
                .put("interactive", interactive)
            logChunks("$test: pass $position/${order.size} mode $name", mode.toString())
            modes.put(mode)
        }
    } finally {
        engine.timer = null
        ProbeTrace.uninstall()
        if (initialisedHere) {
            teardown()
            runCatching { engine.clearAccounts() }
        }
        CaptureTracker.parser = previousParser
        CaptureTracker.core = previousCore
        if (initialisedHere) {
            runCatching { CaptureTracker.restartForTest() }
            runCatching { OutsideLogRepository.resetForTest() }
        }
        ChaldeaSyncManager.hooks = previousHooks
        runCatching { deleteOwned(own) }
        ownedBase = null
    }
    val actual = JSONObject().put("modes", modes).put("rounds", ROUNDS)
        .put("order", JSONArray((0 until modes.length()).map { modes.getJSONObject(it).getString("parser") }))
        .put("combined", combined(modes))
        .put("engineMeasured", (0 until modes.length()).any { modes.getJSONObject(it).getString("parser") == "rust" })
        .put(
            "engineCoreMeasured",
            (0 until modes.length()).any {
                modes.getJSONObject(it).getString("parser") ==
                    "engine"
            },
        )
        .put("skippedModes", skippedModes)
    logChunks(test, actual.toString())
    return actual.put("test", test)
}

private var ownedBase: File? = null

private fun deleteOwned(target: File): Boolean {
    val base = checkNotNull(ownedBase) { "the probe has no folder of its own" }.canonicalFile
    val file = target.canonicalFile
    check(
        base.name.startsWith("capture-state-probe-") &&
            (file == base || file.path.startsWith(base.path + File.separator)),
    ) {
        "refusing to delete $target: it is not under the probe's own folder $base"
    }
    return file.deleteRecursively()
}

private fun batteryTemperature(context: Context): Double? {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
    val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
    return if (tenths == Int.MIN_VALUE) null else tenths / 10.0
}

private fun values(source: JSONObject, key: String): List<Double> =
    source.getJSONArray(key).let { array -> (0 until array.length()).map { array.getDouble(it) } }

private fun pooled(parts: List<JSONObject>, key: String): JSONObject =
    JSONObject().put("passMedianMs", JSONArray(parts.map { median(values(it, key)) }))
        .put("combinedMedianMs", median(parts.flatMap { values(it, key) }))

private fun combined(modes: JSONArray): JSONObject {
    val all = (0 until modes.length()).map { modes.getJSONObject(it) }
    val out = JSONObject()
    for (name in all.map { it.getString("parser") }.distinct()) {
        val passes = all.filter { it.getString("parser") == name }
        val responses = JSONObject()
        val first = passes.first().getJSONArray("responses")
        for (index in 0 until first.length()) {
            responses.put(
                first.getJSONObject(index).getString("body"),
                pooled(
                    passes.map {
                        it.getJSONArray("responses").getJSONObject(index)
                    },
                    "totalMs",
                ),
            )
        }
        val script = JSONObject()
        for (key in listOf("outsideScriptStartMs", "startRunMs", "finishRunMs")) {
            script.put(
                key,
                pooled(
                    passes.map {
                        it.getJSONObject("script")
                    },
                    key,
                ),
            )
        }
        val bare = JSONObject()
        for (key in listOf("outsideScriptStartMs", "startRunMs", "finishRunMs")) {
            bare.put(key, pooled(passes.map { it.getJSONObject("scriptWarmBare") }, key))
        }
        val save = JSONObject().put("saveMs", pooled(passes.map { it.getJSONObject("save") }, "saveMs"))
        if (name == "engine") {
            for (key in listOf("outsideScriptStart", "startRun", "finishRun")) {
                script.put(
                    "${key}KotlinRestMs",
                    pooled(
                        passes.map {
                            it.getJSONObject("script")
                        },
                        "${key}KotlinRestMs",
                    ),
                )
            }
            save.put("saveKotlinRestMs", pooled(passes.map { it.getJSONObject("save") }, "kotlinRestMs"))
        }
        out.put(
            name,
            JSONObject().put(
                "passes",
                JSONArray(
                    passes.map {
                        it.getInt("pass")
                    },
                ),
            ).put("responses", responses).put("script", script).put("scriptWarmBare", bare)
                .put("save", pooled(passes.map { it.getJSONObject("save") }, "saveMs")).put("saveStages", save),
        )
    }
    return out
}

private fun logChunks(label: String, text: String) {
    val size = 3_000
    val parts = (text.length + size - 1) / size
    for (index in 0 until parts) {
        Log.i(
            CAPTURE_TAG,
            "$label [${index + 1}/$parts]: ${text.substring(
                index * size,
                minOf(
                    text.length,
                    (index + 1) * size,
                ),
            )}",
        )
    }
}

private fun readField(owner: Any, name: String): Any? {
    val field = owner.javaClass.getDeclaredField(name)
    field.isAccessible = true
    return field.get(if (java.lang.reflect.Modifier.isStatic(field.modifiers)) null else owner)
}

private fun trackerInUse(): String? = try {
    when {
        readField(CaptureTracker, "initialized") == true -> "CaptureTracker is already initialised in this process"

        readField(
            CaptureTracker,
            "indexLoaded",
        ) == true -> "CaptureTracker already loaded its account index in this process"

        CaptureTracker.running.value || CaptureTracker.starting -> "CaptureTracker is running in this process"

        readField(
            OutsideLogRepository,
            "store",
        ) != null -> "OutsideLogRepository is already initialised in this process"

        else -> null
    }
} catch (error: ReflectiveOperationException) {
    "the tracker state cannot be read (${error.javaClass.simpleName}: ${error.message})"
}

private fun nowNanos() = SystemClock.elapsedRealtimeNanos()

private fun signature(root: File): String = root.walkTopDown().filter { it.isFile }
    .joinToString("|") { "${it.relativeTo(root).path}:${it.length()}:${it.lastModified()}" }

private fun settle(root: File) {
    Thread.sleep(2_300)
    var last = signature(root)
    var stable = 0
    val deadline = SystemClock.elapsedRealtime() + 120_000
    while (stable < 3) {
        check(SystemClock.elapsedRealtime() < deadline) {
            "the probe folder never settled: files kept changing for 120 s"
        }
        Thread.sleep(150)
        val current = signature(root)
        if (current == last) {
            stable += 1
        } else {
            stable = 0
            last = current
        }
    }
}

private fun sizes(root: File): JSONArray = JSONArray().also { out ->
    root.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(root).path }.forEach {
        out.put(
            JSONObject().put(
                "file",
                it.relativeTo(root).path.replace('\\', '/').replace(Regex("accounts/[^/]+/"), "accounts/<id>/"),
            ).put("bytes", it.length()),
        )
    }
}

internal class CpuPoint(val cpu: Int?, val freqKHz: Long?)

internal fun cpuPoint(): CpuPoint = runCatching {
    val stat = listOf("/proc/thread-self/stat", "/proc/self/task/${android.os.Process.myTid()}/stat")
        .firstNotNullOfOrNull { path -> runCatching { File(path).readText() }.getOrNull() }
    val cpu = stat?.let { text ->
        val tokens = text.substring(text.lastIndexOf(')') + 1).trim().split(' ')
        tokens.getOrNull(36)?.toIntOrNull()
    }
    val freq = cpu?.let {
        runCatching {
            File("/sys/devices/system/cpu/cpu$it/cpufreq/scaling_cur_freq").readText().trim().toLong()
        }.getOrNull()
    }
    CpuPoint(cpu, freq)
}.getOrDefault(CpuPoint(null, null))

private class CpuLog {
    val before = ArrayList<CpuPoint>()
    val after = ArrayList<CpuPoint>()

    fun json(): JSONObject {
        fun cpus(points: List<CpuPoint>) = JSONArray(points.map { it.cpu ?: JSONObject.NULL })
        fun freqs(points: List<CpuPoint>) = JSONArray(points.map { it.freqKHz ?: JSONObject.NULL })
        return JSONObject().put("cpuBefore", cpus(before)).put("cpuAfter", cpus(after))
            .put("freqKHzBefore", freqs(before)).put("freqKHzAfter", freqs(after))
    }
}

private fun <T> measured(
    prepare: () -> Unit,
    after: () -> Unit = {
    },
    cpu: CpuLog? = null,
    block: () -> T,
): List<Double> {
    prepare()
    block()
    after()
    return (1..ROUNDS).map {
        prepare()
        val from = if (cpu != null) cpuPoint() else null
        val started = nowNanos()
        block()
        val millis = (nowNanos() - started) / 1_000_000.0
        if (cpu != null && from != null) {
            cpu.before += from
            cpu.after += cpuPoint()
        }
        after()
        millis
    }
}

private fun stat(millis: List<Double>, name: String, into: JSONObject) {
    into.put("${name}Ms", JSONArray(millis)).put("${name}MedianMs", median(millis))
}

private fun followerList(count: Int) =
    """{"response":[{"nid":"follower","resCode":"00"}],"cache":{"updated":{"userFollower":[{"followerInfo":[""" +
        (1..count).joinToString(",") { follower(80000 + it).replaceFirst("{", """{"type":1,""") } +
        """]}]},"serverTime":1800000060}}"""

private fun battleResultChanging(rows: Int, turn: Int): String {
    val head = battleResult(rows)
    val cache = head.indexOf(""""cache":{"updated":""")
    check(cache > 0) { "the battle body has no cache section" }
    return head.substring(0, cache) +
        """"cache":{"updated":{"userItem":[""" +
        (1..rows).joinToString(",") { """{"userId":"7001","itemId":${6500 + it},"num":${it * 3 + turn}}""" } +
        """],"userSvt":[""" +
        (1..6).joinToString(",") {
            """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it},"lv":90,"exp":${it * 41 + turn},""" +
                """"limitCount":4,"hp":${10000 + it},"atk":${9000 + it}}"""
        } +
        """],"userQuest":[{"userId":"7001","questId":94000001,"questPhase":1,"clearNum":10,"challengeNum":10,""" +
        """"isEternalOpen":false,"keyCountRemain":0}],""" +
        """"userGame":[{"userId":"7001","name":"Probe","lv":150,"exp":${1000100 + turn},"qp":2500,"actMax":140,""" +
        """"actRecoverAt":1800000300}]},"serverTime":1800000000}}"""
}

private var outsideCounter = 0

private fun outsideItems(): String {
    outsideCounter += 1
    return """{"response":[{"nid":"item","resCode":"00"}],"cache":{"updated":{"userItem":[""" +
        (1..20).joinToString(",") { """{"userId":"7001","itemId":${100 + it},"num":${outsideCounter * 7 + it}}""" } +
        """]},"serverTime":1800000070}}"""
}

private val ENGINE_STAGES = listOf(
    "parse", "diagnose", "writeDiagnostic", "roster", "load", "writeRoster", "merge", "run", "outside", "effect",
    "saveState", "retain", CaptureEngine.OTHER,
)

private class ProbeTimer : EngineTimer {
    class Stage(var calls: Int = 0, var jni: Long = 0, var decode: Long = 0, var wait: Long = 0)

    private var stages = LinkedHashMap<String, Stage>()

    @Synchronized override fun call(name: String, jniNanos: Long, decodeNanos: Long) {
        val stage = stages.getOrPut(name) { Stage() }
        stage.calls += 1
        stage.jni += jniNanos
        stage.decode += decodeNanos
    }

    @Synchronized override fun diskWait(name: String, waitNanos: Long) {
        stages.getOrPut(name) { Stage() }.wait += waitNanos
    }

    override fun callOf(name: String, label: String, jniNanos: Long, decodeNanos: Long) {
        call(name, jniNanos, decodeNanos)
        val stage = synchronized(this) { labels.getOrPut(label) { Stage() } }
        synchronized(this) {
            stage.calls += 1
            stage.jni += jniNanos
            stage.decode += decodeNanos
        }
        ProbeTrace.recordWith(
            "call",
            label,
            name,
            SystemClock.elapsedRealtimeNanos() - jniNanos - decodeNanos,
            jniNanos / 1_000_000.0,
            decodeNanos / 1_000_000.0,
        )
    }

    override fun diskWaitOf(name: String, label: String, waitNanos: Long) {
        diskWait(name, waitNanos)
        synchronized(this) { labels.getOrPut(label) { Stage() }.wait += waitNanos }
        ProbeTrace.recordWith("diskWait", label, name, SystemClock.elapsedRealtimeNanos(), waitNanos / 1_000_000.0)
    }

    override fun read(path: String) {
        synchronized(this) { reads[path] = (reads[path] ?: 0) + 1 }
        ProbeTrace.record("read", path, SystemClock.elapsedRealtimeNanos())
    }

    private var labels = LinkedHashMap<String, Stage>()
    private var reads = LinkedHashMap<String, Int>()

    @Synchronized fun takeLabels(): Map<String, Stage> = labels.also { labels = LinkedHashMap() }

    @Synchronized fun takeReads(): Map<String, Int> = reads.also { reads = LinkedHashMap() }

    @Synchronized fun take(): Map<String, Stage> = stages.also { stages = LinkedHashMap() }
}

private class EngineSample(
    val totals: List<Double>,
    val rounds: List<Map<String, ProbeTimer.Stage>>,
    val labelRounds: List<Map<String, ProbeTimer.Stage>> = emptyList(),
    val readRounds: List<Map<String, Int>> = emptyList(),
) {
    private fun per(name: String, pick: (ProbeTimer.Stage) -> Double) = median(
        rounds.map { round ->
            round[name]?.let(pick)
                ?: 0.0
        },
    )

    fun medianMs(name: String) = per(name) { (it.jni + it.decode) / 1_000_000.0 }

    fun restMs(): List<Double> = totals.indices.map { index ->
        totals[index] - rounds[index].values.sumOf { (it.jni + it.decode + it.wait) / 1_000_000.0 }
    }

    fun stages(): JSONObject {
        val out = JSONObject()
        for (name in ENGINE_STAGES) {
            if (rounds.none { name in it }) continue
            out.put(
                name,
                JSONObject().put("callsMedian", per(name) { it.calls.toDouble() })
                    .put("jniMedianMs", per(name) { it.jni / 1_000_000.0 })
                    .put("decodeMedianMs", per(name) { it.decode / 1_000_000.0 })
                    .put("diskWaitMedianMs", per(name) { it.wait / 1_000_000.0 }),
            )
        }
        fun sum(pick: (ProbeTimer.Stage) -> Double) = median(rounds.map { round -> round.values.sumOf(pick) })
        out.put(
            "all",
            JSONObject().put("callsMedian", sum { it.calls.toDouble() })
                .put("jniMedianMs", sum { it.jni / 1_000_000.0 })
                .put("decodeMedianMs", sum { it.decode / 1_000_000.0 })
                .put("diskWaitMedianMs", sum { it.wait / 1_000_000.0 }),
        )
        return out
    }

    fun calls(): JSONObject {
        val out = JSONObject()
        for (label in labelRounds.flatMap { it.keys }.distinct()) {
            fun each(pick: (ProbeTimer.Stage) -> Double) =
                JSONArray(labelRounds.map { rounded(it[label]?.let(pick) ?: 0.0) })
            out.put(
                label,
                JSONObject().put("calls", each { it.calls.toDouble() }).put("jniMs", each { it.jni / 1_000_000.0 })
                    .put("decodeMs", each { it.decode / 1_000_000.0 })
                    .put("diskWaitMs", each { it.wait / 1_000_000.0 }),
            )
        }
        return out
    }

    fun reads(): JSONObject {
        val out = JSONObject()
        for (path in readRounds.flatMap { it.keys }.distinct()) {
            out.put(path, JSONArray(readRounds.map { it[path] ?: 0 }))
        }
        return out
    }
}

private class StageRecorder(private val timer: ProbeTimer) {
    val totals = ArrayList<Double>()
    val rounds = ArrayList<Map<String, ProbeTimer.Stage>>()
    val labelRounds = ArrayList<Map<String, ProbeTimer.Stage>>()
    val readRounds = ArrayList<Map<String, Int>>()
    var lastRest: Double = 0.0
        private set

    fun time(keep: Boolean, block: () -> Unit): Double {
        val engine = CaptureTracker.captureEngine
        timer.take()
        timer.takeLabels()
        timer.takeReads()
        engine.timer = timer
        val started = nowNanos()
        try {
            block()
        } finally {
            engine.timer = null
        }
        val millis = (nowNanos() - started) / 1_000_000.0
        val stages = timer.take()
        val labels = timer.takeLabels()
        val reads = timer.takeReads()
        lastRest = millis - stages.values.sumOf { (it.jni + it.decode + it.wait) / 1_000_000.0 }
        if (keep) {
            totals += millis
            rounds += stages
            labelRounds += labels
            readRounds += reads
        }
        return millis
    }

    fun sample() = EngineSample(totals, rounds, labelRounds, readRounds)
}

private fun engineMeasured(
    timer: ProbeTimer,
    prepare: () -> Unit,
    after: () -> Unit,
    cpu: CpuLog? = null,
    block: () -> Unit,
): EngineSample {
    val recorder = StageRecorder(timer)
    for (round in 0..ROUNDS) {
        prepare()
        val from = if (cpu != null) cpuPoint() else null
        recorder.time(round > 0, block)
        if (round > 0 && cpu != null && from != null) {
            cpu.before += from
            cpu.after += cpuPoint()
        }
        after()
    }
    return recorder.sample()
}

private fun putEngineStage(into: JSONObject, name: String, sample: EngineSample) {
    val rest = sample.restMs()
    into.put(
        "${name}EngineStages",
        sample.stages(),
    ).put("${name}KotlinRestMs", JSONArray(rest)).put("${name}KotlinRestMedianMs", median(rest))
    into.put("${name}EngineCalls", sample.calls()).put("${name}EngineReads", sample.reads())
}

private fun memory(): JSONObject {
    val runtime = Runtime.getRuntime()
    val samples = JSONArray()
    val heap = ArrayList<Double>()
    val pss = ArrayList<Double>()
    val native = ArrayList<Double>()
    repeat(3) {
        runtime.gc()
        Thread.sleep(300)
        val used = (runtime.totalMemory() - runtime.freeMemory()).toDouble()
        val kb = Debug.getPss().toDouble()
        val allocated = Debug.getNativeHeapAllocatedSize().toDouble()
        heap += used
        pss += kb
        native += allocated
        samples.put(JSONObject().put("javaHeapBytes", used).put("pssKb", kb).put("nativeHeapBytes", allocated))
    }
    return JSONObject().put("samples", samples).put("javaHeapBytesMedian", median(heap)).put("pssKbMedian", median(pss))
        .put("nativeHeapBytesMedian", median(native))
        .put("javaHeapBytesSpread", heap.max() - heap.min()).put("pssKbSpread", pss.max() - pss.min())
}

private fun resetForMode(root: File, saveFolder: File) {
    runCatching { CaptureTracker.setRunning(false) }
    settle(root)
    CaptureTracker.discardRun()
    CaptureTracker.delete()
    CaptureTracker.clearOutsideEntries()
    val capture = File(root, "capture")
    check(deleteOwned(capture)) { "cannot clear $capture between modes" }
    check(capture.mkdirs()) { "cannot recreate $capture between modes" }
    check(deleteOwned(saveFolder)) { "cannot clear $saveFolder between modes" }
    outsideCounter = 0
    Runtime.getRuntime().gc()
}

private fun stateMode(name: String, parser: ICaptureParser?, root: File, saveFolder: File): JSONObject {
    val engineMode = parser == null
    val timer = ProbeTimer()
    resetForMode(root, saveFolder)
    check(root.walkTopDown().filter { it.isFile }.all { it.name == "outside-log.json" }) {
        "the folder was not clean at the start of mode $name: ${signature(root)}"
    }
    val memoryAtStart = memory()
    CaptureTracker.setRunning(true)
    val mode = JSONObject().put("parser", name).put("core", if (engineMode) "Engine" else "Kotlin")
    val responses = JSONArray()
    val capture = File(root, "capture")
    val sizeReports = JSONObject()
    val dropBase = CaptureTracker.droppedCount.value
    val engineHandle = CaptureTracker.captureEngine

    fun processed(label: String) {
        val dropped = CaptureTracker.droppedCount.value
        check(dropped == dropBase) {
            "mode $name: the response $label was dropped (dropped count $dropBase -> $dropped), its time does not count"
        }
        if (engineMode) {
            check(engineHandle.unavailable.value == null) {
                "mode $name: the engine became unavailable during $label: ${engineHandle.unavailable.value}"
            }
        }
    }

    fun response(
        body: Body,
        quiet: Boolean = true,
        cpuLog: Boolean = false,
        stages: (JSONObject, ParsedResponse) -> Unit = {
                _,
                _,
            ->
        },
    ): JSONObject {
        val cpu = if (cpuLog) CpuLog() else null
        val result = JSONObject().put("body", body.name).put("decodedBytes", body.json.toByteArray(Charsets.UTF_8).size)
            .put("payloadBytes", body.payload.size)
        if (parser == null) {
            val sample =
                engineMeasured(timer, {
                    if (quiet) settle(root)
                }, {
                    processed(body.name)
                }, cpu) { CaptureTracker.onGameResponse(body.target, body.payload, body.encoding) }
            stat(sample.totals, "total", result)
            cpu?.let { result.put("cpuSamples", it.json()) }
            result.put("parseMedianMs", sample.medianMs("parse"))
            result.put("restMedianMs", median(sample.totals) - sample.medianMs("parse"))
            result.put("engineStages", sample.stages())
            result.put("stages", JSONObject())
            responses.put(result)
            logChunks("mode $name response ${body.name}", result.toString())
            return result
        }
        val total =
            measured({
                if (quiet) settle(root)
            }, {
                processed(body.name)
            }, cpu) { CaptureTracker.onGameResponse(body.target, body.payload, body.encoding) }
        stat(total, "total", result)
        cpu?.let { result.put("cpuSamples", it.json()) }
        val parsed = checkNotNull(parser.parse(body.target, body.payload, body.encoding)) { "${body.name}: no parse" }
        val parse = measured({}) { parser.parse(body.target, body.payload, body.encoding) }
        stat(parse, "parse", result)
        result.put("restMedianMs", median(total) - median(parse))
        val stage = JSONObject()
        stages(stage, parsed)
        result.put("stages", stage)
        responses.put(result)
        logChunks("mode $name response ${body.name}", result.toString())
        return result
    }

    val login = Body("login-top-5mb", "login/top", login(26_500), "deflate")
    response(login, cpuLog = true) { stage, parsed ->
        val now = System.currentTimeMillis() / 1000
        val previous = CaptureTracker.snapshot()?.second
        stat(measured({}) { AccountState.applyParsed(previous, login.target, parsed, now) }, "merge", stage)
    }
    settle(root)
    check(
        File(capture, "accounts/7001/account-state.json").isFile &&
            (!engineMode || File(capture, "accounts/7001/account.json").isFile),
    ) {
        "the tracker did not write the synthetic account into the probe folder (it may be using another folder)"
    }
    sizeReports.put("afterLoginTop", sizes(root))

    val friend = Body("friend-top-13mb", "friend/top", friendTop(6_000), "deflate")
    response(friend, cpuLog = true) { stage, parsed ->
        val now = System.currentTimeMillis() / 1000
        stat(measured({}) { FriendRoster.update(null, "friend/top", parsed.view, now) }, "roster", stage)
    }
    settle(root)
    sizeReports.put("afterFriendTop", sizes(root))

    val followers = Body("follower-list", "follower/list", followerList(20), "deflate")
    response(followers) { stage, parsed ->
        val now = System.currentTimeMillis() / 1000
        val roster = CaptureTracker.loadRoster("7001")
        stat(measured({}) { FriendRoster.update(roster, "follower/list", parsed.view, now) }, "roster", stage)
    }

    val home = Body("home-top-small", "home/top", home(20), "deflate")
    response(home) { stage, parsed ->
        val now = System.currentTimeMillis() / 1000
        val previous = CaptureTracker.snapshot()?.second
        stat(measured({}) { AccountState.applyParsed(previous, home.target, parsed, now) }, "merge", stage)
    }

    CaptureTracker.startRun("KR")
    val battle = Body("battle-result-collecting", "battle/result", battleResult(BATTLE_ROWS), "deflate")
    response(battle, cpuLog = true) { stage, parsed ->
        val now = System.currentTimeMillis() / 1000
        val previous = CaptureTracker.snapshot()?.second
        stat(measured({}) { AccountState.applyParsed(previous, battle.target, parsed, now) }, "merge", stage)
        stat(measured({}) { BattleGains.parse(parsed.view, previous, now) }, "gains", stage)
        stat(measured({}) { CapturedBattle.parse(parsed.view, previous) }, "capturedBattle", stage)
    }
    CaptureTracker.finishRun()

    val outsideBodies = ArrayList<Body>()
    fun nextOutside() = Body("outside-item-update", "item/use", outsideItems(), "deflate").also { outsideBodies += it }
    val outside = JSONObject().put("body", "outside-item-update")
    if (parser == null) {
        val sample =
            engineMeasured(timer, { settle(root) }, { processed("outside-item-update") }) {
                val body = nextOutside()
                CaptureTracker.onGameResponse(body.target, body.payload, body.encoding)
            }
        outside.put("decodedBytes", nextOutside().json.toByteArray(Charsets.UTF_8).size)
        stat(sample.totals, "total", outside)
        outside.put("parseMedianMs", sample.medianMs("parse"))
        outside.put("restMedianMs", median(sample.totals) - sample.medianMs("parse"))
        outside.put("engineStages", sample.stages())
        outside.put("stages", JSONObject())
        responses.put(outside)
        logChunks("mode $name response outside-item-update", outside.toString())
        mode.put("responses", responses)
    } else {
        val outsideTotal =
            measured({ settle(root) }, { processed("outside-item-update") }) {
                val body = nextOutside()
                CaptureTracker.onGameResponse(body.target, body.payload, body.encoding)
            }
        outside.put("decodedBytes", nextOutside().json.toByteArray(Charsets.UTF_8).size)
        stat(outsideTotal, "total", outside)
        val outsideParsed =
            checkNotNull(parser.parse(outsideBodies.last().target, outsideBodies.last().payload, "deflate")) {
                "the outside response did not parse"
            }
        stat(
            measured({
            }) { parser.parse(outsideBodies.last().target, outsideBodies.last().payload, "deflate") },
            "parse",
            outside,
        )
        outside.put(
            "restMedianMs",
            median(outsideTotal) -
                (
                    outside.getJSONArray("parseMs").let { array ->
                        median((0 until array.length()).map { array.getDouble(it) })
                    }
                    ),
        )
        val previousForDelta = CaptureTracker.snapshot()?.second
        val nextForDelta = AccountState.applyParsed(
            previousForDelta,
            outsideBodies.last().target,
            outsideParsed,
            System.currentTimeMillis() / 1000,
        )
        val outsideStage = JSONObject()
        stat(measured({}) { AccountDelta.between(previousForDelta, nextForDelta) }, "delta", outsideStage)
        stat(
            measured({}) {
                AccountState.applyParsed(
                    previousForDelta,
                    outsideBodies.last().target,
                    outsideParsed,
                    System.currentTimeMillis() / 1000,
                )
            },
            "merge",
            outsideStage,
        )
        outside.put("stages", outsideStage)
        responses.put(outside)
        mode.put("responses", responses)
    }

    var productionTurn = 0
    fun nextProduction() = Body(
        "battle-result-production",
        "battle/result",
        battleResultChanging(BATTLE_ROWS, ++productionTurn),
        "deflate",
    )
    CaptureTracker.startRun("KR")
    val production = JSONObject().put("body", "battle-result-production")
    val productionCpu = CpuLog()
    var productionBody = nextProduction()
    if (parser == null) {
        val sample = engineMeasured(timer, {
            settle(root)
            productionBody = nextProduction()
        }, { processed("battle-result-production") }, productionCpu) {
            CaptureTracker.onGameResponse(productionBody.target, productionBody.payload, productionBody.encoding)
        }
        production.put("decodedBytes", productionBody.json.toByteArray(Charsets.UTF_8).size)
            .put("payloadBytes", productionBody.payload.size)
        stat(sample.totals, "total", production)
        production.put("cpuSamples", productionCpu.json())
        production.put("parseMedianMs", sample.medianMs("parse"))
        production.put("restMedianMs", median(sample.totals) - sample.medianMs("parse"))
        production.put("engineStages", sample.stages())
        production.put("stages", JSONObject())
    } else {
        val productionTotal = measured({
            settle(root)
            productionBody = nextProduction()
        }, { processed("battle-result-production") }, productionCpu) {
            CaptureTracker.onGameResponse(productionBody.target, productionBody.payload, productionBody.encoding)
        }
        production.put("decodedBytes", productionBody.json.toByteArray(Charsets.UTF_8).size)
            .put("payloadBytes", productionBody.payload.size)
        stat(productionTotal, "total", production)
        production.put("cpuSamples", productionCpu.json())
        val last = productionBody
        checkNotNull(parser.parse(last.target, last.payload, last.encoding)) { "battle-result-production: no parse" }
        val parse = measured({}) { parser.parse(last.target, last.payload, last.encoding) }
        stat(parse, "parse", production)
        production.put("restMedianMs", median(productionTotal) - median(parse))
        val stage = JSONObject()
        val following = nextProduction()
        val followingParsed = checkNotNull(parser.parse(following.target, following.payload, following.encoding)) {
            "battle-result-production: no parse"
        }
        val previous = CaptureTracker.snapshot()?.second
        val now = System.currentTimeMillis() / 1000
        stat(
            measured({}) { AccountState.applyParsed(previous, following.target, followingParsed, now) },
            "merge",
            stage,
        )
        production.put("stages", stage)
    }
    CaptureTracker.finishRun()
    responses.put(production)
    logChunks("mode $name response battle-result-production", production.toString())

    fun scriptPass(warm: Boolean): JSONObject {
        val start = ArrayList<Double>()
        val startRun = ArrayList<Double>()
        val finish = ArrayList<Double>()
        val recorders = if (engineMode) {
            listOf("outsideScriptStart", "startRun", "finishRun").associateWith {
                StageRecorder(timer)
            }
        } else {
            emptyMap()
        }
        val iterationLog = IterationLog(if (warm) setOf("prelude") else emptySet())
        fun step(name: String, keep: Boolean, block: () -> Unit): Double = iterationLog.step(name) {
            val recorder = recorders[name]
            if (recorder != null) {
                recorder.time(keep, block)
            } else {
                val started = nowNanos()
                block()
                (nowNanos() - started) / 1_000_000.0
            }
        }
        for (round in 0..ROUNDS) {
            iterationLog.start(round)
            val body = nextOutside()
            CaptureTracker.onGameResponse(body.target, body.payload, body.encoding)
            processed("script item/use")
            settle(root)
            val keep = round > 0
            if (warm) warmCpus()
            val scriptStartMs = step("outsideScriptStart", keep) { CaptureTracker.outsideScriptStart(true, "KR") }
            if (warm) warmCpus()
            val startRunMs = step("startRun", keep) { CaptureTracker.startRun("KR") }
            ProbeTrace.phase("battle")
            CaptureTracker.onGameResponse(battle.target, battle.payload, battle.encoding)
            processed("script battle/result")
            if (warm) warmCpus()
            val finishMs = step("finishRun", keep) { CaptureTracker.finishRun() }
            iterationLog.finish(
                keep,
                mapOf("outsideScriptStart" to scriptStartMs, "startRun" to startRunMs, "finishRun" to finishMs),
                recorders.mapValues { it.value.lastRest },
            )
            if (keep) {
                start += scriptStartMs
                startRun += startRunMs
                finish += finishMs
            }
        }
        val script = JSONObject()
        stat(start, "outsideScriptStart", script)
        stat(startRun, "startRun", script)
        stat(finish, "finishRun", script)
        recorders.forEach { (name, recorder) -> putEngineStage(script, name, recorder.sample()) }
        script.put("iterations", iterationLog.iterations)
        return script
    }
    mode.put("script", scriptPass(false))

    mode.put("memory", JSONObject().put("atStart", memoryAtStart).put("afterRun", memory()))
    mode.put("scriptWarm", scriptPass(true).put("warmMs", WARM_MS))

    fun barePass(): JSONObject {
        val engine = CaptureTracker.captureEngine
        val totals = listOf("outsideScriptStart", "startRun", "finishRun").associateWith { ArrayList<Double>() }
        fun step(name: String, keep: Boolean, block: () -> Unit) {
            check(engine.timer == null) { "the engine timer is set in the bare pass" }
            warmCpus()
            val started = nowNanos()
            block()
            val millis = (nowNanos() - started) / 1_000_000.0
            if (keep) totals.getValue(name) += rounded(millis)
        }
        for (round in 0..ROUNDS) {
            val body = nextOutside()
            CaptureTracker.onGameResponse(body.target, body.payload, body.encoding)
            processed("script item/use")
            settle(root)
            val keep = round > 0
            step("outsideScriptStart", keep) { CaptureTracker.outsideScriptStart(true, "KR") }
            step("startRun", keep) { CaptureTracker.startRun("KR") }
            CaptureTracker.onGameResponse(battle.target, battle.payload, battle.encoding)
            processed("script battle/result")
            step("finishRun", keep) { CaptureTracker.finishRun() }
        }
        val out = JSONObject().put("warmMs", WARM_MS)
        totals.forEach { (name, list) -> stat(list, name, out) }
        return out
    }
    mode.put("scriptWarmBare", barePass())
    mode.put(
        "save",
        if (parser ==
            null
        ) {
            saveProbeEngine(saveFolder, File(root, "capture"))
        } else {
            saveProbe(parser, saveFolder)
        },
    )
    for (warm in listOf(false, true)) {
        val diskFolder = File(saveFolder.path + if (warm) "-disk-warm" else "-disk")
        val measured = runCatching {
            if (parser == null) {
                saveProbeEngine(diskFolder, File(root, "capture"), TrackerDisk, warm)
            } else {
                saveProbe(parser, diskFolder, TrackerDisk, warm)
            }
        }
        val cleared = !diskFolder.exists() || deleteOwned(diskFolder)
        measured.exceptionOrNull()?.let { failure ->
            if (!cleared) failure.addSuppressed(IllegalStateException("cannot clear $diskFolder"))
            throw failure
        }
        check(cleared) { "cannot clear $diskFolder" }
        mode.put(if (warm) "saveOnDiskThreadWarm" else "saveOnDiskThread", measured.getOrThrow())
    }
    mode.put("fileSizes", sizeReports)
    settle(root)
    return mode
}

private object TrackerDisk : DiskRunner {
    override fun <T> run(block: () -> T): T = CaptureTracker.diskRunner.run(block)
}

private const val WARM_MS = 200L

@Volatile private var warmSink = 0L

private fun spin(until: Long) {
    var x = 1L
    while (SystemClock.elapsedRealtime() < until) {
        for (k in 0 until 10_000) x = x * 6364136223846793005L + 1442695040888963407L
    }
    warmSink = x
}

private fun warmCpus() {
    val until = SystemClock.elapsedRealtime() + WARM_MS
    val helpers = (1 until Runtime.getRuntime().availableProcessors()).map {
        Thread { spin(until) }.apply { start() }
    }
    spin(until)
    helpers.forEach { it.join() }
}

private fun saveProbe(
    parser: ICaptureParser,
    folder: File,
    disk: DiskRunner = DiskRunner.Direct,
    warm: Boolean = false,
): JSONObject {
    check(folder.mkdirs()) { "cannot create the save probe folder $folder" }
    val store = kotlinAccounts(disk = disk)
    store.load(folder)
    val login = Body("login-top-5mb", "login/top", login(26_500), "deflate")
    val parsed =
        checkNotNull(parser.parse(login.target, login.payload, login.encoding)) {
            "save probe: the login did not parse"
        }
    val now = System.currentTimeMillis() / 1000
    store.apply(login.target, parsed.view, now, loadPrevious = !parsed.replacesAccount) {
        AccountState.applyParsed(it, login.target, parsed, now)
    }
    val state =
        checkNotNull(store.stateOf("7001")) { "the save probe has no state for the synthetic account after the login" }
    val text = measured({}) { ByteArrayOutputStream().also { state.writeTo(it) } }
    val saves = ArrayList<Double>()
    val log = IterationLog()
    for (round in 0..ROUNDS) {
        log.start(round)
        val body = Body("outside-item-update", "item/use", outsideItems(), "deflate")
        val update =
            checkNotNull(parser.parse(body.target, body.payload, body.encoding)) {
                "save probe: the outside response did not parse"
            }
        store.apply(body.target, update.view, now + round) {
            AccountState.applyParsed(
                it,
                body.target,
                update,
                now + round,
            )
        }
        if (warm) warmCpus()
        val millis = log.step("save") {
            val started = nowNanos()
            store.save("7001")
            (nowNanos() - started) / 1_000_000.0
        }
        log.finish(round > 0, mapOf("save" to millis), emptyMap())
        if (round > 0) saves += millis
    }
    val out = JSONObject()
    stat(saves, "save", out)
    out.put("iterations", log.iterations)
    stat(text, "stateText", out)
    out.put("stateBytes", ByteArrayOutputStream().also { state.writeTo(it) }.size())
    out.put("files", sizes(folder))
    return out
}

private fun saveProbeEngine(
    folder: File,
    capture: File,
    disk: DiskRunner = DiskRunner.Direct,
    warm: Boolean = false,
): JSONObject {
    check(folder.mkdirs()) { "cannot create the save probe folder $folder" }
    val engine = CaptureTracker.captureEngine
    val store = CaptureAccounts(disk = disk, storage = CaptureAccounts.NativeStorage(engine) {})
    try {
        store.load(folder)
        val login = Body("login-top-5mb", "login/top", login(26_500), "deflate")
        val now = System.currentTimeMillis() / 1000
        fun applied(body: Body, at: Long) {
            val parsed =
                checkNotNull(engine.parse(CaptureNames.path(body.target), body.payload, body.encoding)) {
                    "save probe: ${body.name} did not parse"
                }
            try {
                checkNotNull(store.apply(body.target, parsed, at, engine)) {
                    "save probe: ${body.name} was not applied"
                }
            } finally {
                engine.releaseQuietly(parsed.handle)
            }
        }
        applied(login, now)
        val recorder = StageRecorder(ProbeTimer())
        val saves = ArrayList<Double>()
        val log = IterationLog()
        for (round in 0..ROUNDS) {
            log.start(round)
            applied(Body("outside-item-update", "item/use", outsideItems(), "deflate"), now + round)
            if (warm) warmCpus()
            val millis = log.step("save") { recorder.time(round > 0) { store.save("7001") } }
            log.finish(round > 0, mapOf("save" to millis), mapOf("save" to recorder.lastRest))
            if (round > 0) saves += millis
        }
        val out = JSONObject()
        stat(saves, "save", out)
        out.put("iterations", log.iterations)
        val sample = recorder.sample()
        val rest = sample.restMs()
        out.put(
            "engineStages",
            sample.stages(),
        ).put("kotlinRestMs", JSONArray(rest)).put("kotlinRestMedianMs", median(rest))
        out.put("engineCalls", sample.calls()).put("engineReads", sample.reads())
        out.put("files", sizes(folder))
        return out
    } finally {
        runCatching { engine.open(capture) }
    }
}
