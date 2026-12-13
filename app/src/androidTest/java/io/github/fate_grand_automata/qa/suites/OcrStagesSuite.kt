package io.github.fate_grand_automata.qa.suites

import android.os.Process
import android.util.Log
import io.github.fate_grand_automata.imaging.DroidCvPattern
import io.github.fate_grand_automata.qa.NativeProbe
import io.github.fate_grand_automata.qa.SupportDeviceTestRunner
import io.github.fate_grand_automata.scripts.modules.BondCrop
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import io.github.fate_grand_automata.scripts.modules.WeeklyCrop
import io.github.fate_grand_automata.sensing.RustScoreNative
import io.github.fate_grand_automata.sensing.RustSupportScoreEngine
import io.github.fate_grand_automata.sensing.ScoreNative
import org.json.JSONArray
import org.json.JSONObject
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.Rect
import org.opencv.imgcodecs.Imgcodecs
import java.io.File
import kotlin.time.Duration

// #924, docs/agents/rust-native.md
internal fun runStageCase(runner: SupportDeviceTestRunner, case: JSONObject, test: String): JSONObject {
    val actual = if (test == "stages-engine") engineStages(runner, case, test) else probeStages(runner, case, test)
    Log.i(STAGE_TAG, "$test: ${actual.optJSONObject("checks")}")
    return actual
}

private const val STAGE_TAG = "FgaOcrStages"
private const val SCORE_ALLOWED = "+/0123456789"
private const val MAX_ERRORS = 20
private const val BODY_RECOGNIZE = 0
private const val BODY_SCORE = 1
private const val BODY_NP_LEVEL = 2
private const val BODY_SKILL_LEVEL = 3
private const val BODY_NP_TURNS = 4
private const val BODY_BOND = 5
private const val BODY_WEEKLY = 6
private const val BODY_GIFT_COUNT = 7

private val READER_BODIES = mapOf(
    "npLevel" to BODY_NP_LEVEL,
    "skillLevel" to BODY_SKILL_LEVEL,
    "npTurns" to BODY_NP_TURNS,
    "bond" to BODY_BOND,
    "weekly" to BODY_WEEKLY,
    "giftCount" to BODY_GIFT_COUNT,
)

private val STAGE_KEYS = listOf(
    "total",
    "allowed",
    "prepare",
    "input",
    "inference",
    "output",
    "check",
    "outputFree",
    "decode",
    "free",
    "rest",
)
private val CALL_KEYS = listOf("kotlinUs", "jniUs", "callUs", "readyUs", "sampleUs")
private val CPU_KEYS = listOf("cpuStart", "cpuEnd")
private val SCHED_KEYS = listOf("callerRunUs", "callerWaitUs", "poolRunUs", "poolWaitUs")
private val ENGINE_KEYS = listOf(
    "kotlinUs",
    "beforeNativeUs",
    "nativeUs",
    "rustUs",
    "jniUs",
    "afterNativeUs",
    "sampleUs",
    "grayCopyUs",
    "workerCpu",
    "callerCpu",
)

private class StageBody(
    val group: String,
    val body: Int,
    val crop: Int,
    val allowed: String,
    val gray: ByteArray,
    val width: Int,
    val height: Int,
    val source: String,
    val pyText: String?,
) {
    val korean: Boolean get() = body == BODY_WEEKLY && weeklyCrop(crop).isKorean
}

private fun weeklyCrop(code: Int) = WeeklyCrop.entries.first { it.code == code }

private fun stageGroup(body: Int, crop: Int): String = when (body) {
    BODY_NP_LEVEL -> "npLevel"

    BODY_SKILL_LEVEL -> "skillLevel"

    BODY_NP_TURNS -> "npTurns"

    BODY_BOND -> "bond"

    BODY_GIFT_COUNT -> "giftCount"

    BODY_WEEKLY -> when (val kind = weeklyCrop(crop)) {
        WeeklyCrop.PanelAp, WeeklyCrop.VaultAp -> "weekly.ap"
        else -> if (kind.isKorean) "weekly.kr" else "weekly.text"
    }

    else -> error("no reader body $body")
}

private fun JSONObject.longOrNullAt(key: String): Long? = if (!has(key) || isNull(key)) null else getLong(key)

private fun scoreBodies(runner: SupportDeviceTestRunner, dir: String, groups: List<String>): List<StageBody> {
    val list = samples(runner, dir)
    return listOf(
        Triple("recognize", BODY_RECOGNIZE, ""),
        Triple("recognize.allowed", BODY_RECOGNIZE, SCORE_ALLOWED),
        Triple("score", BODY_SCORE, ""),
    ).filter { it.first in groups }.flatMap { (group, body, allowed) ->
        list.map { StageBody(group, body, 0, allowed, it.gray, it.width, it.height, it.file, it.pyText) }
    }
}

private class Gray(val pixels: ByteArray, val width: Int, val height: Int)

private const val LUMA_R = 4899
private const val LUMA_G = 9617
private const val LUMA_B = 1868
private const val LUMA_SHIFT = 14

// native/fga-sensing/tests/support/samples.rs
private fun lumaGray(path: String, png: ByteArray): Gray {
    val encoded = MatOfByte(*png)
    val bgr = try {
        Imgcodecs.imdecode(encoded, Imgcodecs.IMREAD_COLOR)
    } finally {
        encoded.release()
    }
    try {
        check(!bgr.empty() && bgr.type() == CvType.CV_8UC3) { "$path could not be decoded" }
        val raw = ByteArray((bgr.total() * 3).toInt()).also { bgr.get(0, 0, it) }
        val half = 1 shl (LUMA_SHIFT - 1)
        val pixels = ByteArray(bgr.rows() * bgr.cols()) { i ->
            val b = raw[i * 3].toInt() and 0xFF
            val g = raw[i * 3 + 1].toInt() and 0xFF
            val r = raw[i * 3 + 2].toInt() and 0xFF
            ((r * LUMA_R + g * LUMA_G + b * LUMA_B + half) shr LUMA_SHIFT).toByte()
        }
        return Gray(pixels, bgr.cols(), bgr.rows())
    } finally {
        bgr.release()
    }
}

private fun grayFrame(runner: SupportDeviceTestRunner, path: String): Mat {
    val png = runner.fixture(path)
    check(png.isNotEmpty()) { "$path is missing on the device" }
    val gray = lumaGray(path, png)
    return Mat(gray.height, gray.width, CvType.CV_8UC1).also { it.put(0, 0, gray.pixels) }
}

private fun cutGray(frame: Mat, x: Int, y: Int, w: Int, h: Int): ByteArray {
    check(x >= 0 && y >= 0 && w > 0 && h > 0 && x + w <= frame.cols() && y + h <= frame.rows()) {
        "$x,$y ${w}x$h is outside the ${frame.cols()}x${frame.rows()} frame"
    }
    val part = frame.submat(Rect(x, y, w, h))
    val copy = part.clone()
    try {
        return ByteArray(w * h).also { copy.get(0, 0, it) }
    } finally {
        copy.release()
        part.release()
    }
}

private fun readerBodies(runner: SupportDeviceTestRunner, case: JSONObject, notRead: JSONArray): List<StageBody> {
    val root = case.getString("root")
    val bodiesFile = case.getString("bodies")
    val bytes = runner.fixture(bodiesFile)
    check(bytes.isNotEmpty()) { "$bodiesFile is missing on the device" }
    val rows = JSONObject(bytes.toString(Charsets.UTF_8)).getJSONArray("bodies")
    val frames = mutableMapOf<String, Mat>()
    try {
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.getJSONObject(i)
            val reader = row.getString("reader")
            val body = READER_BODIES[reader] ?: error("unknown reader $reader")
            val crop = row.optInt("crop", 0)
            val group = stageGroup(body, crop)
            if (row.has("local")) {
                val local = row.getString("local")
                val png = runner.fixture("$root/$local")
                if (png.isEmpty()) {
                    notRead.put("$group $local: not on the device")
                    return@mapNotNull null
                }
                val gray = lumaGray(local, png)
                StageBody(group, body, crop, "", gray.pixels, gray.width, gray.height, local, null)
            } else {
                val file = row.getString("file")
                val frame = frames.getOrPut(file) { grayFrame(runner, "$root/$file") }
                val w = row.getInt("w")
                val h = row.getInt("h")
                StageBody(
                    group,
                    body,
                    crop,
                    "",
                    cutGray(frame, row.getInt("x"), row.getInt("y"), w, h),
                    w,
                    h,
                    file,
                    null,
                )
            }
        }
    } finally {
        frames.values.forEach { it.release() }
    }
}

private fun stageBodies(
    runner: SupportDeviceTestRunner,
    case: JSONObject,
    scoreGroups: List<String>,
    notRead: JSONArray,
): List<StageBody> = scoreBodies(runner, case.getString("samples"), scoreGroups) + readerBodies(runner, case, notRead)

private fun modelJson(file: File): JSONObject = JSONObject().put("file", file.name).put("bytes", file.length())

private val WHITESPACE = Regex("\\s+")

private fun processorField(stat: String): Int? {
    val close = stat.lastIndexOf(')')
    if (close < 0) return null
    return stat.substring(close + 1).trim().split(WHITESPACE).getOrNull(36)?.toIntOrNull()
}

private fun threadCpu(tid: Int): Int? = try {
    processorField(File("/proc/self/task/$tid/stat").readText())
} catch (_: Exception) {
    null
}

private fun cpuHistogram(values: List<Int>): JSONObject = JSONObject().apply {
    values.groupingBy { it }.eachCount().toSortedMap().forEach { (cpu, count) -> put(cpu.toString(), count) }
}

private fun series(values: List<Long?>): JSONArray = JSONArray().apply { values.forEach { put(it ?: JSONObject.NULL) } }

private fun failIf(test: String, errors: List<String>, problems: List<String>, checks: JSONObject) {
    if (errors.isEmpty() && problems.isEmpty()) return
    throw AssertionError(
        "$test: ${problems.joinToString("; ")}; ${errors.size} errors ${errors.take(MAX_ERRORS)}; checks $checks",
    )
}

private class ProbeRead(val body: StageBody, val reply: JSONObject, val kotlinUs: Long) {
    fun value(key: String): Long? = when (key) {
        "kotlinUs" -> kotlinUs
        "jniUs" -> kotlinUs - reply.getLong("callUs")
        "callUs", "readyUs", "sampleUs" -> reply.getLong(key)
        "cpuStart" -> reply.getJSONObject("cpu").longOrNullAt("start")
        "cpuEnd" -> reply.getJSONObject("cpu").longOrNullAt("end")
        in SCHED_KEYS -> reply.getJSONObject("sched").longOrNullAt(key)
        else -> reply.getJSONObject("us").longOrNullAt(key)
    }

    fun json(): JSONObject =
        JSONObject(reply.toString()).put("kotlinUs", kotlinUs).put("jniUs", value("jniUs")).put("source", body.source)
}

private fun probeRead(body: StageBody, errors: MutableList<String>): ProbeRead? {
    val started = System.nanoTime()
    val reply = NativeProbe.ocrStageRead(body.gray, body.width, body.height, body.body, body.crop, body.allowed)
    val kotlinUs = (System.nanoTime() - started) / 1000
    if (!reply.startsWith("OK: ")) {
        errors += "${body.group} ${body.source}: $reply"
        return null
    }
    return ProbeRead(body, JSONObject(reply.removePrefix("OK: ")), kotlinUs)
}

private fun probeGroup(group: String, bodies: Int, reads: List<ProbeRead>, arrays: List<String>): JSONObject {
    val stats = JSONObject()
    for (key in STAGE_KEYS + CALL_KEYS + SCHED_KEYS) stats.put(key, timing(reads.mapNotNull { it.value(key) }))
    val values = JSONObject()
    for (key in arrays) values.put(key, series(reads.map { it.value(key) }))
    val cpu = reads.map { it.reply.getJSONObject("cpu") }
    val pool = cpu.flatMap { entry ->
        entry.getJSONArray("pool").let { a ->
            (0 until a.length()).mapNotNull { if (a.isNull(it)) null else a.getInt(it) }
        }
    }
    val cpuReport = JSONObject()
        .put("start", cpuHistogram(cpu.mapNotNull { it.longOrNullAt("start")?.toInt() }))
        .put("end", cpuHistogram(cpu.mapNotNull { it.longOrNullAt("end")?.toInt() }))
        .put("moved", cpu.count { it.longOrNullAt("start") != it.longOrNullAt("end") })
        .put("unknown", cpu.count { it.isNull("start") })
        .put("poolAfterRead", cpuHistogram(pool))
    return JSONObject().put("group", group).put("bodies", bodies).put("reads", reads.size)
        .put("split", reads.count { it.value("inference") != null })
        .put("stats", stats).put("arrays", values).put("cpu", cpuReport)
}

private fun probeStages(runner: SupportDeviceTestRunner, case: JSONObject, test: String): JSONObject {
    val threads = case.optInt("threads", 1)
    val minWidth = case.optInt("minWidth", 320)
    val arrays = case.optJSONArray("arrays")?.let { a -> (0 until a.length()).map { a.getString(it) } }
        ?: (STAGE_KEYS + CALL_KEYS + CPU_KEYS)
    val notRead = JSONArray()
    val bodies = stageBodies(runner, case, listOf("recognize", "recognize.allowed", "score"), notRead)
    val context = runner.targetContext
    val model = RustSupportScoreEngine.installedModel(context)
    val errors = mutableListOf<String>()
    val groups = JSONArray()
    val reads = mutableListOf<ProbeRead>()
    val report = JSONObject().put("threads", threads).put("minWidth", minWidth).put("model", modelJson(model))
    NativeProbe.ocrStageUnload()
    try {
        val loadStarted = System.nanoTime()
        val load = okJson("ocrStageLoad", NativeProbe.ocrStageLoad(model.path, minWidth, threads))
        report.put("load", load.put("kotlinUs", (System.nanoTime() - loadStarted) / 1000))
        for (group in bodies.map { it.group }.distinct()) {
            val members = bodies.filter { it.group == group }
            val first = members.first()
            if (first.korean && !report.has("koreanLoad")) {
                val korean = RustSupportScoreEngine.installedKoreanModel(context)
                val started = System.nanoTime()
                val loaded = okJson("ocrStageLoadKorean", NativeProbe.ocrStageLoadKorean(korean.path))
                report.put(
                    "koreanLoad",
                    loaded.put("kotlinUs", (System.nanoTime() - started) / 1000).put("model", modelJson(korean)),
                )
            }
            val warm = probeRead(first, errors)?.json()?.put("group", group) ?: JSONObject.NULL
            if (!report.has("firstRead")) {
                report.put("firstRead", warm)
            } else if (first.korean && !report.has("koreanFirstRead")) {
                report.put("koreanFirstRead", warm)
            }
            val groupReads = members.mapNotNull { probeRead(it, errors) }
            reads += groupReads
            groups.put(probeGroup(group, members.size, groupReads, arrays))
        }
    } finally {
        NativeProbe.ocrStageUnload()
    }
    fun equalPython(group: String) =
        reads.count { it.body.group == group && it.reply.getString("text") == it.body.pyText }
    val minEqual = case.optInt("minEqual", 370)
    val minEqualAllowed = case.optInt("minEqualAllowed", 366)
    val checks = JSONObject()
        .put("recognizeEqualPython", equalPython("recognize")).put("minEqual", minEqual)
        .put("allowedEqualPython", equalPython("recognize.allowed")).put("minEqualAllowed", minEqualAllowed)
        .put("errors", errors.size).put("reads", reads.size)
    report.put("groups", groups).put("notRead", notRead).put("checks", checks)
        .put(
            "note",
            "Rust stages from native/fga-sensing stages.rs (docs/agents/rust-native.md, OCR stage timing); kotlinUs is the JNI call as Kotlin times it, jniUs is kotlinUs minus Rust's callUs; the first read of every group is a warm-up and not in the group",
        )
    val problems = buildList {
        if (equalPython("recognize") < minEqual) {
            add(
                "recognize equal to Python ${equalPython("recognize")} < $minEqual",
            )
        }
        if (equalPython("recognize.allowed") < minEqualAllowed) {
            add(
                "allowed equal to Python ${equalPython("recognize.allowed")} < $minEqualAllowed",
            )
        }
    }
    failIf(test, errors, problems, checks)
    return report
}

private class TimedNative(private val inner: ScoreNative) : ScoreNative {
    @Volatile var calls = 0

    @Volatile var started = 0L

    @Volatile var ended = 0L

    @Volatile var sampledBefore = 0L

    @Volatile var sampledAfter = 0L

    @Volatile var workerCpu: Int? = null

    @Volatile var lastLoad: String? = null

    private fun <T> timed(block: () -> T): T {
        val sampling = System.nanoTime()
        workerCpu = threadCpu(Process.myTid())
        val start = System.nanoTime()
        val result = block()
        val end = System.nanoTime()
        sampledBefore = start - sampling
        started = start
        ended = end
        sampledAfter = System.nanoTime() - end
        calls += 1
        return result
    }

    override fun loadLibrary() = inner.loadLibrary()
    override fun load(modelPath: String) = timed { inner.load(modelPath) }.also { lastLoad = it }
    override fun readScore(pixels: ByteArray, width: Int, height: Int) =
        timed { inner.readScore(pixels, width, height) }
    override fun readNpLevel(pixels: ByteArray, width: Int, height: Int) =
        timed { inner.readNpLevel(pixels, width, height) }
    override fun readSkillLevel(pixels: ByteArray, crop: Int, width: Int, height: Int) =
        timed { inner.readSkillLevel(pixels, crop, width, height) }
    override fun readNpTurns(pixels: ByteArray, width: Int, height: Int) =
        timed { inner.readNpTurns(pixels, width, height) }
    override fun readBond(pixels: ByteArray, crop: Int, width: Int, height: Int) =
        timed { inner.readBond(pixels, crop, width, height) }
    override fun readWeekly(pixels: ByteArray, crop: Int, width: Int, height: Int) =
        timed { inner.readWeekly(pixels, crop, width, height) }
    override fun readGiftCount(pixels: ByteArray, width: Int, height: Int) =
        timed { inner.readGiftCount(pixels, width, height) }
    override fun unload() = inner.unload()
    override fun loadKorean(modelPath: String) = timed { inner.loadKorean(modelPath) }.also { lastLoad = it }
    override fun unloadKorean() = inner.unloadKorean()
    override fun isLoaded() = inner.isLoaded()
}

private class EngineRead(val body: StageBody, val values: Map<String, Long?>, val text: String) {
    fun json(): JSONObject = JSONObject().put("source", body.source).put("text", text).apply {
        values.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) }
    }
}

private class Answer(val text: String, val engineTime: Duration?, val detail: String?)

private fun engineAnswer(engine: RustSupportScoreEngine, pattern: DroidCvPattern, body: StageBody): Answer =
    when (body.body) {
        BODY_SCORE -> engine.read(pattern).let { Answer(it.text, it.engineTime, it.detail) }

        BODY_NP_LEVEL -> engine.readNpLevel(pattern).let { Answer(it.text, it.engineTime, it.detail) }

        BODY_SKILL_LEVEL -> engine.readSkillLevel(pattern, SkillLevelCrop.entries.first { it.code == body.crop }).let {
            Answer(it.text, it.engineTime, it.detail)
        }

        BODY_NP_TURNS -> engine.readNpTurns(pattern).let { Answer(it.text, it.engineTime, it.detail) }

        BODY_BOND -> engine.readBond(pattern, BondCrop.entries.first { it.code == body.crop }).let {
            Answer(it.text, it.engineTime, it.detail)
        }

        BODY_WEEKLY -> engine.readWeekly(pattern, weeklyCrop(body.crop)).let {
            Answer(it.text, it.engineTime, it.detail)
        }

        BODY_GIFT_COUNT -> engine.readGiftCount(pattern).let { Answer(it.text, it.engineTime, it.detail) }

        else -> error("the engine has no body ${body.body}")
    }

private fun engineRead(
    engine: RustSupportScoreEngine,
    native: TimedNative,
    body: StageBody,
    errors: MutableList<String>,
): EngineRead? {
    val mat = Mat(body.height, body.width, CvType.CV_8UC1).also { it.put(0, 0, body.gray) }
    return DroidCvPattern(mat).use { pattern ->
        val copyStarted = System.nanoTime()
        pattern.grayPixels()
        val grayCopyUs = (System.nanoTime() - copyStarted) / 1000
        val callerCpu = threadCpu(Process.myTid())
        val callsBefore = native.calls
        val started = System.nanoTime()
        val answer = engineAnswer(engine, pattern, body)
        val ended = System.nanoTime()
        val rustUs = answer.engineTime?.inWholeMicroseconds
        if (native.calls != callsBefore + 1 || rustUs == null) {
            errors += "${body.group} ${body.source}: no native read (${answer.detail})"
            return@use null
        }
        val nativeUs = (native.ended - native.started) / 1000
        val sampledNs = native.sampledBefore + native.sampledAfter
        EngineRead(
            body,
            mapOf(
                "kotlinUs" to (ended - started - sampledNs) / 1000,
                "beforeNativeUs" to (native.started - native.sampledBefore - started) / 1000,
                "nativeUs" to nativeUs,
                "rustUs" to rustUs,
                "jniUs" to nativeUs - rustUs,
                "afterNativeUs" to (ended - native.ended - native.sampledAfter) / 1000,
                "sampleUs" to sampledNs / 1000,
                "grayCopyUs" to grayCopyUs,
                "workerCpu" to native.workerCpu?.toLong(),
                "callerCpu" to callerCpu?.toLong(),
            ),
            answer.text,
        )
    }
}

private fun loadTiming(
    native: TimedNative,
    callsBefore: Int,
    kotlinNs: Long,
    prepareUs: Long?,
    installed: File?,
    namesBefore: Set<String>,
): JSONObject {
    val called = native.calls == callsBefore + 1
    val sampledNs = if (called) native.sampledBefore + native.sampledAfter else 0L
    return JSONObject()
        .put("kotlinUs", (kotlinNs - sampledNs) / 1000)
        .put("sampleUs", sampledNs / 1000)
        .put("prepareModelUs", prepareUs ?: JSONObject.NULL)
        .put("installedBefore", installed?.let { it.name in namesBefore } ?: JSONObject.NULL)
        .put("nativeLoadUs", if (called) (native.ended - native.started) / 1000 else JSONObject.NULL)
        .put("nativeReply", if (called) native.lastLoad ?: JSONObject.NULL else JSONObject.NULL)
}

private fun engineGroup(group: String, bodies: Int, reads: List<EngineRead>): JSONObject {
    val stats = JSONObject()
    val values = JSONObject()
    for (key in ENGINE_KEYS) {
        val column = reads.map { it.values[key] }
        if (!key.endsWith("Cpu")) stats.put(key, timing(column.filterNotNull()))
        values.put(key, series(column))
    }
    val cpu = JSONObject()
        .put("worker", cpuHistogram(reads.mapNotNull { it.values["workerCpu"]?.toInt() }))
        .put("caller", cpuHistogram(reads.mapNotNull { it.values["callerCpu"]?.toInt() }))
    return JSONObject().put("group", group).put("bodies", bodies).put("reads", reads.size)
        .put("stats", stats).put("arrays", values).put("cpu", cpu)
}

private fun engineStages(runner: SupportDeviceTestRunner, case: JSONObject, test: String): JSONObject {
    val notRead = JSONArray()
    val bodies = stageBodies(runner, case, listOf("score"), notRead)
    val context = runner.targetContext
    val native = TimedNative(RustScoreNative)
    val mainBefore = RustSupportScoreEngine.modelDir(context).list()?.toSet().orEmpty()
    val koreanBefore = RustSupportScoreEngine.koreanModelDir(context).list()?.toSet().orEmpty()
    var prepareUs: Long? = null
    var koreanPrepareUs: Long? = null
    var installed: File? = null
    var koreanInstalled: File? = null
    val engine = RustSupportScoreEngine(
        native,
        prepareModel = {
            val started = System.nanoTime()
            RustSupportScoreEngine.installedModel(context).also {
                prepareUs = (System.nanoTime() - started) / 1000
                installed = it
            }
        },
        prepareKoreanModel = {
            val started = System.nanoTime()
            RustSupportScoreEngine.installedKoreanModel(context).also {
                koreanPrepareUs = (System.nanoTime() - started) / 1000
                koreanInstalled = it
            }
        },
    )
    val errors = mutableListOf<String>()
    val groups = JSONArray()
    var readCount = 0
    val report = JSONObject()
    try {
        val loadCalls = native.calls
        val loadStarted = System.nanoTime()
        val available = engine.available
        val loadNs = System.nanoTime() - loadStarted
        if (!available) throw AssertionError("$test: the engine is not available: ${engine.unavailableReason}")
        report.put(
            "load",
            loadTiming(native, loadCalls, loadNs, prepareUs, installed, mainBefore).put(
                "engineUs",
                engine.loadTime?.inWholeMicroseconds,
            ),
        )
        for (group in bodies.map { it.group }.distinct()) {
            val members = bodies.filter { it.group == group }
            val first = members.first()
            if (first.korean && !report.has("koreanLoad")) {
                val calls = native.calls
                val started = System.nanoTime()
                val why = engine.unavailableReason(weeklyCrop(first.crop))
                val kotlinNs = System.nanoTime() - started
                if (why != null) throw AssertionError("$test: the Korean recogniser is not available: $why")
                report.put(
                    "koreanLoad",
                    loadTiming(native, calls, kotlinNs, koreanPrepareUs, koreanInstalled, koreanBefore).put(
                        "engineMs",
                        engine.koreanLoadMillis,
                    ),
                )
            }
            val warm = engineRead(engine, native, first, errors)?.json()?.put("group", group) ?: JSONObject.NULL
            if (!report.has("firstRead")) {
                report.put("firstRead", warm)
            } else if (first.korean && !report.has("koreanFirstRead")) {
                report.put("koreanFirstRead", warm)
            }
            val groupReads = members.mapNotNull { engineRead(engine, native, it, errors) }
            readCount += groupReads.size
            groups.put(engineGroup(group, members.size, groupReads))
        }
    } finally {
        engine.close()
    }
    val checks = JSONObject().put("errors", errors.size).put("reads", readCount)
    report.put("groups", groups).put("notRead", notRead).put("checks", checks)
        .put(
            "note",
            "RustSupportScoreEngine on the packaged models with a timing ScoreNative around RustScoreNative: kotlinUs is the engine call as Kotlin times it minus sampleUs, sampleUs the worker's /proc read and the timing stores that the product has not, beforeNativeUs is the call up to the worker's native call (lock, gray copy, hand-off), nativeUs the JNI call on the worker, rustUs the reader's time inside Rust (engineTime), jniUs nativeUs minus rustUs, afterNativeUs the worker's return to the caller and the reply parsing; beforeNativeUs, nativeUs and afterNativeUs add up to kotlinUs; grayCopyUs is the same gray copy timed separately; prepareModelUs is installedModel as the engine calls it, a copy when installedBefore is false and the SHA-256 check of the installed copy when it is true; the first read of every group is a warm-up and not in the group",
        )
    failIf(test, errors, emptyList(), checks)
    return report
}
