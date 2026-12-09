package io.github.fate_grand_automata.qa.suites

import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.util.Log
import io.github.fate_grand_automata.capture.CaptureAccounts
import io.github.fate_grand_automata.capture.CaptureCore
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.OutsideLogRepository
import io.github.fate_grand_automata.scripts.capture.AccountDelta
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.BattleGains
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.CapturedBattle
import io.github.fate_grand_automata.scripts.capture.FriendRoster
import io.github.fate_grand_automata.scripts.capture.ICaptureParser
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser
import io.github.fate_grand_automata.scripts.capture.ParsedResponse
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

// docs/design/0027-capture-rust.md, #952
internal fun runCaptureStateProbe(test: String, runner: io.github.fate_grand_automata.qa.SupportDeviceTestRunner): JSONObject {
    trackerInUse()?.let { reason ->
        Log.w(CAPTURE_TAG, "$test: skipped, $reason")
        return JSONObject().put("test", test).put("skipped", reason)
    }
    val base = runner.targetContext
    val root = File(base.cacheDir, "capture-state-probe-${System.nanoTime()}")
    check(root.mkdirs()) { "cannot create $root" }
    val context = object : ContextWrapper(base) {
        override fun getFilesDir(): File = root
        override fun getApplicationContext(): Context = this
    }
    val saveRoot = File(base.cacheDir, "${root.name}-save")
    val previousParser = CaptureTracker.parser
    val previousCore = CaptureTracker.core
    CaptureTracker.core = CaptureCore.Kotlin
    val modes = JSONArray()
    var initialisedHere = false
    try {
        CaptureTracker.init(context)
        initialisedHere = true
        fun measure(name: String, parser: ICaptureParser) {
            val mode = try {
                stateMode(name, parser, root, File(saveRoot, name))
            } catch (error: Throwable) {
                Log.e(CAPTURE_TAG, "$test: mode $name failed: ${error.javaClass.simpleName}: ${error.message}", error)
                throw error
            }
            logChunks("$test: mode $name", mode.toString())
            modes.put(mode)
        }
        measure("kotlin", KotlinCaptureParser())
        if (CaptureTracker.rustParser.available()) measure("rust", CaptureTracker.rustParser)
        else Log.w(CAPTURE_TAG, "$test: the engine is unavailable, only the Kotlin parser was measured")
    } finally {
        CaptureTracker.parser = previousParser
        CaptureTracker.core = previousCore
        if (initialisedHere) {
            runCatching { CaptureTracker.setRunning(false) }
            runCatching { CaptureTracker.discardRun() }
            runCatching { CaptureTracker.delete() }
            runCatching { OutsideLogRepository.clear() }
        }
        root.deleteRecursively()
        saveRoot.deleteRecursively()
    }
    val actual = JSONObject().put("modes", modes).put("rounds", ROUNDS).put("engineMeasured", modes.length() > 1)
    logChunks(test, actual.toString())
    return actual.put("test", test)
}

private fun logChunks(label: String, text: String) {
    val size = 3_000
    val parts = (text.length + size - 1) / size
    for (index in 0 until parts) {
        Log.i(CAPTURE_TAG, "$label [${index + 1}/$parts]: ${text.substring(index * size, minOf(text.length, (index + 1) * size))}")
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
        readField(CaptureTracker, "indexLoaded") == true -> "CaptureTracker already loaded its account index in this process"
        CaptureTracker.running.value || CaptureTracker.starting -> "CaptureTracker is running in this process"
        readField(OutsideLogRepository, "store") != null -> "OutsideLogRepository is already initialised in this process"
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
        check(SystemClock.elapsedRealtime() < deadline) { "the probe folder never settled: files kept changing for 120 s" }
        Thread.sleep(150)
        val current = signature(root)
        if (current == last) stable += 1 else { stable = 0; last = current }
    }
}

private fun sizes(root: File): JSONArray = JSONArray().also { out ->
    root.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(root).path }.forEach {
        out.put(JSONObject().put("file", it.relativeTo(root).path.replace('\\', '/').replace(Regex("accounts/[^/]+/"), "accounts/<id>/")).put("bytes", it.length()))
    }
}

private fun <T> measured(prepare: () -> Unit, block: () -> T): List<Double> {
    prepare()
    block()
    return (1..ROUNDS).map {
        prepare()
        val started = nowNanos()
        block()
        (nowNanos() - started) / 1_000_000.0
    }
}

private fun stat(millis: List<Double>, name: String, into: JSONObject) {
    into.put("${name}Ms", JSONArray(millis)).put("${name}MedianMs", median(millis))
}

private fun followerList(count: Int) = """{"response":[{"nid":"follower","resCode":"00"}],"cache":{"updated":{"userFollower":[{"followerInfo":[""" +
    (1..count).joinToString(",") { follower(80000 + it).replaceFirst("{", """{"type":1,""") } +
    """]}]},"serverTime":1800000060}}"""

private var outsideCounter = 0

private fun outsideItems(): String {
    outsideCounter += 1
    return """{"response":[{"nid":"item","resCode":"00"}],"cache":{"updated":{"userItem":[""" +
        (1..20).joinToString(",") { """{"userId":"7001","itemId":${100 + it},"num":${outsideCounter * 7 + it}}""" } + """]},"serverTime":1800000070}}"""
}

private fun resetForMode(root: File, saveFolder: File) {
    runCatching { CaptureTracker.setRunning(false) }
    settle(root)
    CaptureTracker.discardRun()
    CaptureTracker.delete()
    CaptureTracker.clearOutsideEntries()
    val capture = File(root, "capture")
    check(capture.deleteRecursively()) { "cannot clear $capture between modes" }
    check(capture.mkdirs()) { "cannot recreate $capture between modes" }
    saveFolder.parentFile?.deleteRecursively()
    outsideCounter = 0
    Runtime.getRuntime().gc()
}

private fun stateMode(name: String, parser: ICaptureParser, root: File, saveFolder: File): JSONObject {
    CaptureTracker.parser = parser
    resetForMode(root, saveFolder)
    check(root.walkTopDown().filter { it.isFile }.all { it.name == "outside-log.json" }) {
        "the folder was not clean at the start of mode $name: ${signature(root)}"
    }
    CaptureTracker.setRunning(true)
    val mode = JSONObject().put("parser", name)
    val responses = JSONArray()
    val capture = File(root, "capture")
    val sizeReports = JSONObject()

    fun response(body: Body, quiet: Boolean = true, stages: (JSONObject, ParsedResponse) -> Unit = { _, _ -> }): JSONObject {
        val result = JSONObject().put("body", body.name).put("decodedBytes", body.json.toByteArray(Charsets.UTF_8).size)
            .put("payloadBytes", body.payload.size)
        val total = measured({ if (quiet) settle(root) }) { CaptureTracker.onGameResponse(body.target, body.payload, body.encoding) }
        stat(total, "total", result)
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
    response(login) { stage, parsed ->
        val now = System.currentTimeMillis() / 1000
        val previous = CaptureTracker.snapshot()?.second
        stat(measured({}) { AccountState.applyParsed(previous, login.target, parsed, now) }, "merge", stage)
    }
    settle(root)
    check(File(capture, "accounts/7001/account-state.json").isFile) { "the tracker did not write the synthetic account into the probe folder (it may be using another folder)" }
    sizeReports.put("afterLoginTop", sizes(root))

    val friend = Body("friend-top-13mb", "friend/top", friendTop(6_000), "deflate")
    response(friend) { stage, parsed ->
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
    response(battle) { stage, parsed ->
        val now = System.currentTimeMillis() / 1000
        val previous = CaptureTracker.snapshot()?.second
        stat(measured({}) { AccountState.applyParsed(previous, battle.target, parsed, now) }, "merge", stage)
        stat(measured({}) { BattleGains.parse(parsed.view, previous, now) }, "gains", stage)
        stat(measured({}) { CapturedBattle.parse(parsed.view, previous) }, "capturedBattle", stage)
    }
    CaptureTracker.finishRun()

    val outsideBodies = ArrayList<Body>()
    fun nextOutside() = Body("outside-item-update", "item/use", outsideItems(), "deflate").also { outsideBodies += it }
    val outsideTotal = measured({ settle(root) }) { val body = nextOutside(); CaptureTracker.onGameResponse(body.target, body.payload, body.encoding) }
    val outside = JSONObject().put("body", "outside-item-update").put("decodedBytes", nextOutside().json.toByteArray(Charsets.UTF_8).size)
    stat(outsideTotal, "total", outside)
    val outsideParsed = checkNotNull(parser.parse(outsideBodies.last().target, outsideBodies.last().payload, "deflate")) { "the outside response did not parse" }
    stat(measured({}) { parser.parse(outsideBodies.last().target, outsideBodies.last().payload, "deflate") }, "parse", outside)
    outside.put("restMedianMs", median(outsideTotal) - (outside.getJSONArray("parseMs").let { array -> median((0 until array.length()).map { array.getDouble(it) }) }))
    val previousForDelta = CaptureTracker.snapshot()?.second
    val nextForDelta = AccountState.applyParsed(previousForDelta, outsideBodies.last().target, outsideParsed, System.currentTimeMillis() / 1000)
    val outsideStage = JSONObject()
    stat(measured({}) { AccountDelta.between(previousForDelta, nextForDelta) }, "delta", outsideStage)
    stat(measured({}) { AccountState.applyParsed(previousForDelta, outsideBodies.last().target, outsideParsed, System.currentTimeMillis() / 1000) }, "merge", outsideStage)
    outside.put("stages", outsideStage)
    responses.put(outside)
    mode.put("responses", responses)

    val start = ArrayList<Double>()
    val startRun = ArrayList<Double>()
    val finish = ArrayList<Double>()
    for (round in 0..ROUNDS) {
        val body = nextOutside()
        CaptureTracker.onGameResponse(body.target, body.payload, body.encoding)
        settle(root)
        var started = nowNanos()
        CaptureTracker.outsideScriptStart(true, "KR")
        val scriptStartMs = (nowNanos() - started) / 1_000_000.0
        started = nowNanos()
        CaptureTracker.startRun("KR")
        val startRunMs = (nowNanos() - started) / 1_000_000.0
        CaptureTracker.onGameResponse(battle.target, battle.payload, battle.encoding)
        started = nowNanos()
        CaptureTracker.finishRun()
        val finishMs = (nowNanos() - started) / 1_000_000.0
        if (round > 0) { start += scriptStartMs; startRun += startRunMs; finish += finishMs }
    }
    val script = JSONObject()
    stat(start, "outsideScriptStart", script)
    stat(startRun, "startRun", script)
    stat(finish, "finishRun", script)
    mode.put("script", script)

    mode.put("save", saveProbe(parser, saveFolder))
    mode.put("fileSizes", sizeReports)
    settle(root)
    return mode
}

private fun saveProbe(parser: ICaptureParser, folder: File): JSONObject {
    check(folder.mkdirs()) { "cannot create the save probe folder $folder" }
    val store = CaptureAccounts()
    store.load(folder)
    val login = Body("login-top-5mb", "login/top", login(26_500), "deflate")
    val parsed = checkNotNull(parser.parse(login.target, login.payload, login.encoding)) { "save probe: the login did not parse" }
    val now = System.currentTimeMillis() / 1000
    store.apply(login.target, parsed.view, now, loadPrevious = !parsed.replacesAccount) { AccountState.applyParsed(it, login.target, parsed, now) }
    val state = checkNotNull(store.stateOf("7001")) { "the save probe has no state for the synthetic account after the login" }
    val text = measured({}) { ByteArrayOutputStream().also { state.writeTo(it) } }
    val saves = ArrayList<Double>()
    for (round in 0..ROUNDS) {
        val body = Body("outside-item-update", "item/use", outsideItems(), "deflate")
        val update = checkNotNull(parser.parse(body.target, body.payload, body.encoding)) { "save probe: the outside response did not parse" }
        store.apply(body.target, update.view, now + round) { AccountState.applyParsed(it, body.target, update, now + round) }
        val started = nowNanos()
        store.save("7001")
        val millis = (nowNanos() - started) / 1_000_000.0
        if (round > 0) saves += millis
    }
    val out = JSONObject()
    stat(saves, "save", out)
    stat(text, "stateText", out)
    out.put("stateBytes", ByteArrayOutputStream().also { state.writeTo(it) }.size())
    out.put("files", sizes(folder))
    return out
}
