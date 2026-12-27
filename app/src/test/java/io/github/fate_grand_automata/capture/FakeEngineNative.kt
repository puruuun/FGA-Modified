package io.github.fate_grand_automata.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

// #952
internal object EngineReplies {
    private val folder get() = File(
        System.getProperty("fga.captureC2Engine") ?: error("fga.captureC2Engine is not set"),
    )
    val all: Map<String, ByteArray> by lazy {
        Json.parseToJsonElement(File(folder, "adapter-replies.json").readText()).jsonObject
            .mapValues { it.value.jsonPrimitive.content.toByteArray(Charsets.UTF_8) }
    }

    operator fun get(name: String): ByteArray = all[name] ?: error("no reply $name")
}

internal class RecordingDisk(private val deferPosts: Boolean = false) : DiskRunner {
    private val depth = ThreadLocal.withInitial { 0 }
    private val posted = ArrayDeque<() -> Unit>()
    var switches = 0
    var waits = 0
    var postFailure: RuntimeException? = null
    val inside get() = depth.get() > 0
    val pending get() = posted.size

    override fun post(block: () -> Unit) {
        postFailure?.let { throw it }
        if (deferPosts) posted.addLast(block) else block()
    }

    override fun <T> afterPosted(block: () -> T): T {
        waits++
        drainPosted()
        return block()
    }

    fun drainPosted() {
        while (posted.isNotEmpty()) posted.removeFirst()()
    }

    override fun <T> run(block: () -> T): T {
        if (depth.get() == 0) switches++
        depth.set(depth.get() + 1)
        try {
            return block()
        } finally {
            depth.set(depth.get() - 1)
        }
    }
}

internal class FakeEngineNative(private val disk: RecordingDisk? = null) : CaptureEngineNative {
    class Call(val method: String, val args: List<Any?>, val onDisk: Boolean)

    val calls = mutableListOf<Call>()
    var loadFailure: String? = null
    var onCall: (Call) -> Unit = {}
    private val queued = mutableMapOf<String, ArrayDeque<ByteArray?>>()

    fun queue(method: String, vararg replies: ByteArray?) {
        queued.getOrPut(method) { ArrayDeque() }.addAll(replies)
    }

    fun names() = calls.map { it.method }

    private fun next(method: String, default: String, vararg args: Any?): ByteArray? {
        val call = Call(method, args.map { if (it is Array<*>) it.toList() else it }, disk?.inside == true)
        calls += call
        onCall(call)
        val queue = queued[method]
        return if (queue != null && queue.isNotEmpty()) queue.removeFirst() else EngineReplies[default]
    }

    override fun loadLibrary(): String? = loadFailure
    override fun open(root: String) = next("open", "open", root)
    override fun parse(path: String, payload: ByteArray, contentEncoding: String?) = next("parse", "parse.login", path)
    override fun release(handle: Long) = next("release", "release", handle)
    override fun diagnose(handle: Long, server: String, now: Long) =
        next("diagnose", "diagnose.nothing", handle, server)
    override fun roster(handle: Long, id: String, hasRoster: Boolean, allowNew: Boolean, now: Long) =
        next("roster", "roster.noChange", handle, id, hasRoster, allowNew)
    override fun writeRoster(handle: Long) = next("writeRoster", "writeRoster", handle)
    override fun merge(
        handle: Long,
        id: String,
        loadPrevious: Boolean,
        inIndex: Boolean,
        current: Boolean,
        now: Long,
        exact: Boolean,
    ) = next("merge", "merge.login", handle, id, loadPrevious, inIndex, current, exact)
    override fun run(handle: Long, server: String?, now: Long) = next("run", "run.idle", handle, server)
    override fun outside(handle: Long, server: String?, servers: Array<String>, now: Long, periodId: String) =
        next("outside", "outside.quiet", handle, server, servers, periodId)
    override fun effect(index: Int) = next("effect", "effect", index)
    override fun stoppedAt(index: Int) = next("stoppedAt", "stoppedAt.ok", index)
    override fun outsideLoad(ids: Array<String>) = next("outsideLoad", "outsideLoad.empty", ids)
    override fun restore(index: Int, summaryTime: Long, current: Boolean) =
        next("restore", "restore.notApplied", index, current)
    override fun outsideSetRunning(value: Boolean, now: Long) = next("outsideSetRunning", "outsideSetRunning.on", value)
    override fun outsideScriptStart(battle: Boolean, server: String, servers: Array<String>, now: Long) =
        next("outsideScriptStart", "outsideScriptStart", battle, server, servers)
    override fun outsideScriptEnd() = next("outsideScriptEnd", "outsideScriptEnd")
    override fun outsideServiceStop(now: Long) = next("outsideServiceStop", "outsideScriptStart")
    override fun outsideDelete(id: String) = next("outsideDelete", "outsideScriptStart", id)
    override fun outsideClear() = next("outsideClear", "outsideScriptStart")
    override fun outsideDeleteEntry(entryId: String) = next("outsideDeleteEntry", "outsideScriptStart", entryId)
    override fun outsidePublish() = next("outsidePublish", "outsideLoad.empty")
    override fun outsideAccounts() = next("outsideAccounts", "outsideAccounts")
    override fun runSetRunning(
        value: Boolean,
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
    ) = next("runSetRunning", "runSetRunning", value, ids, current, serverCurrent)
    override fun runStart(
        vpnRunning: Boolean,
        server: String,
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
    ) = next("runStart", "runStart", vpnRunning, server, ids, current, serverCurrent)
    override fun runStopCollection(ids: Array<String>, current: Array<String>, serverCurrent: Array<String>) =
        next("runStopCollection", "runStopCollection", ids, current, serverCurrent)
    override fun runFinish(
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
        hasTimes: Boolean,
        timesRan: Int,
    ) = next("runFinish", "runFinish.gains", ids, current, serverCurrent, hasTimes, timesRan)
    override fun runFinishPart(
        ids: Array<String>,
        current: Array<String>,
        serverCurrent: Array<String>,
        hasTimes: Boolean,
        timesRan: Int,
        part: Int,
    ) = next(
        "runFinishPart",
        if (part == 0) "runFinishPart.finished" else "runFinishPart.gains",
        ids,
        current,
        serverCurrent,
        hasTimes,
        timesRan,
        part,
    )
    override fun runDiscard() = next("runDiscard", "runDiscard")
    override fun adoptFolder(name: String, now: Long) = next("adoptFolder", "adoptFolder.listed", name)
    override fun load() = next("load", "load")
    override fun loadFolder(name: String) = next("loadFolder", "loadFolder", name)
    override fun writeDiagnostic(handle: Long) = next("writeDiagnostic", "writeDiagnostic.written", handle)
    override fun prefetch(id: String) = next("prefetch", "prefetch.loaded", id)
    override fun saveState(id: String) = next("saveState", "saveState.written", id)
    override fun retain(keep: Array<String>) = next("retain", "retain", keep)
    override fun dropAccount(id: String) = next("dropAccount", "dropAccount", id)
    override fun clearAccounts() = next("clearAccounts", "clearAccounts")
    override fun readSummary(id: String, generation: Long) = next("readSummary", "readState.none", id, generation)
    override fun readState(id: String, known: Long, disk: Boolean) =
        next("readState", if (disk) "readState.disk" else "readState.none", id, known, disk)
    override fun readEventState(id: String, known: Long, disk: Boolean, query: Int) =
        next("readEventState", if (disk) "readState.disk" else "readState.none", id, known, disk, query)
    override fun status() = next("status", "status.ok")
}
