package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountRouting
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.scripts.capture.CapturedBattle
import io.github.fate_grand_automata.scripts.capture.CapturedBond
import io.github.fate_grand_automata.scripts.capture.OutsidePeriod
import io.github.fate_grand_automata.scripts.capture.RunGains
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.io.IOException

// #952
class CaptureEngineStopped : RuntimeException("the capture engine is unavailable")

class CaptureEngineTooLarge : RuntimeException("the capture engine refused a response over its limit")

class CaptureEngineIo : IOException("the capture engine could not write a file (code 104)")

internal interface ResponseFacts {
    val ownId: String?
    val friendOwner: String?
    val hasFollowerInfo: Boolean
}

internal class EngineParsed(
    val handle: Long,
    override val ownId: String?,
    override val friendOwner: String?,
    override val hasFollowerInfo: Boolean,
    val replacesAccount: Boolean,
    val view: JsonObject?,
) : ResponseFacts

internal class EngineIndexView(val ids: List<String>, val current: List<String>, val serverCurrent: List<Pair<String, String>>) {
    val idArray get() = ids.toTypedArray()
    val currentArray get() = current.toTypedArray()
    val serverCurrentArray get() = serverCurrent.flatMap { listOf(it.first, it.second) }.toTypedArray()
}

internal class EngineRunCall(val failure: String?, val accountId: String?, val expectedServer: String?, val unreadable: Int)

internal class EngineRan(val failure: String?, val delivered: Boolean, val battle: CapturedBattle?)

internal class EngineFinished(val failure: String?, val accountId: String?, val hadRun: Boolean, val finished: RunGains?, val gains: RunGains?, val unreadable: Int)

internal class EngineRestore(val account: String, val time: Long)

internal sealed interface EngineEffect {
    class Save(val account: String, val unlessStateFile: Boolean) : EngineEffect
    class Write(val account: String) : EngineEffect
    class Delete(val account: String) : EngineEffect
    class HandOver(val entry: EngineEntry) : EngineEffect
    class Publish(val entries: List<EngineEntry>) : EngineEffect
}

internal class EngineEntry(val id: String, val accountId: String, val startedAt: Long, val endedAt: Long, val period: OutsidePeriod)

internal class EngineOutcome(
    val failure: String?,
    val periodIdUsed: Boolean,
    val effects: List<EngineEffect>,
    val restores: List<EngineRestore> = emptyList(),
    val warnings: Int = 0,
)

internal class EngineIndexed(val summary: AccountSummary, val gameName: String?)

internal sealed interface EngineFolder {
    class Listed(val indexed: EngineIndexed, val rewrite: Boolean, val friendCount: Int?, val friendUpdatedAt: Long) : EngineFolder
    class Dropped(val reason: String) : EngineFolder
}

internal sealed interface EngineState {
    class Same(val generation: Long) : EngineState
    data object None : EngineState
    data object Unreadable : EngineState
    class Read(val state: AccountState, val generation: Long?) : EngineState
}

internal interface EngineTimer {
    fun call(name: String, jniNanos: Long, decodeNanos: Long)
    fun diskWait(name: String, waitNanos: Long)
}

internal class CaptureEngine(
    private val nativeReader: Boolean,
    private val native: CaptureEngineNative,
    private val disk: DiskRunner,
) {
    private val loadLock = Any()
    private val callLock = Any()
    @Volatile private var checked = !nativeReader
    private val _unavailable = MutableStateFlow<CaptureEngineUnavailable?>(
        if (nativeReader) null else CaptureEngineUnavailable.NotPackaged,
    )
    val unavailable: StateFlow<CaptureEngineUnavailable?> = _unavailable.asStateFlow()
    @Volatile internal var timer: EngineTimer? = null

    fun available(): Boolean {
        if (!checked) synchronized(loadLock) {
            if (!checked) {
                val failure = try {
                    native.loadLibrary()
                } catch (error: Throwable) {
                    if (error is VirtualMachineError) throw error
                    "${error.javaClass.simpleName}: ${error.message}"
                }
                failure?.let { _unavailable.value = CaptureEngineUnavailable.LoadFailed(it) }
                checked = true
            }
        }
        return _unavailable.value == null
    }

    private inline fun raw(block: () -> ByteArray?): ByteArray {
        if (!available()) throw CaptureEngineStopped()
        val reply = try {
            block()
        } catch (error: UnsatisfiedLinkError) {
            _unavailable.value = CaptureEngineUnavailable.LoadFailed(error.message ?: error.toString())
            throw CaptureEngineStopped()
        } ?: throw RustCaptureFailure("the capture engine gave no reply")
        if (reply.size == 1) fail(reply[0].toInt() and 0xFF)
        return reply
    }

    private fun fail(code: Int): Nothing {
        when (code) {
            CODE_OUT_OF_MEMORY -> throw RustCaptureOutOfMemory()
            CODE_UNAVAILABLE -> {
                stopped()
                throw CaptureEngineStopped()
            }
            CODE_WAITING -> throw CaptureEngineTooLarge()
            CODE_IO -> throw CaptureEngineIo()
            else -> {
                if (code == CODE_PANIC || code == CODE_BAD_ARGUMENT) stopped(onlyIfMarked = true)
                throw RustCaptureFailure("the capture engine failed with code $code")
            }
        }
    }

    private fun stopped(onlyIfMarked: Boolean = false) {
        val reason = try {
            native.status()?.takeIf { it.size > 1 }?.let(::decode)?.let { text(it, "unavailable") }
        } catch (error: Throwable) {
            if (error is VirtualMachineError) throw error
            null
        }
        if (onlyIfMarked && reason == null) return
        if (_unavailable.value == null) _unavailable.value = CaptureEngineUnavailable.Stopped(reason)
    }

    private fun decode(reply: ByteArray): JsonObject {
        if (reply.isEmpty() || reply[0] != '{'.code.toByte()) {
            throw RustCaptureFailure("the capture engine gave a reply of ${reply.size} bytes that is not JSON")
        }
        val root = try {
            @OptIn(ExperimentalSerializationApi::class)
            reply.inputStream().use { json.decodeFromStream(JsonElement.serializer(), it) }
        } catch (error: Exception) {
            throw RustCaptureFailure("the capture engine's JSON did not decode", error)
        }
        if (root !is JsonObject || (root["schema"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull != SCHEMA) {
            throw RustCaptureFailure("the capture engine gave a reply of another schema")
        }
        return root
    }

    private inline fun call(name: String = OTHER, block: () -> ByteArray?): JsonObject {
        val timer = timer ?: return decode(raw(block))
        val start = System.nanoTime()
        val reply = raw(block)
        val mid = System.nanoTime()
        val root = decode(reply)
        timer.call(name, mid - start, System.nanoTime() - mid)
        return root
    }

    private inline fun onDisk(name: String = OTHER, crossinline block: () -> ByteArray?): JsonObject {
        val timer = timer ?: return decode(disk.run { raw(block) })
        val start = System.nanoTime()
        var jni = 0L
        val reply = disk.run {
            val inside = System.nanoTime()
            try {
                raw(block)
            } finally {
                jni = System.nanoTime() - inside
            }
        }
        val mid = System.nanoTime()
        val root = decode(reply)
        timer.call(name, jni, System.nanoTime() - mid)
        timer.diskWait(name, mid - start - jni)
        return root
    }

    private inline fun computed(bound: Int, name: String = OTHER, block: () -> ByteArray?): JsonObject {
        var reply = call(name, block)
        var loads = 0
        while (reply.containsKey("needsDisk")) {
            if (loads == bound) throw RustCaptureFailure("the capture engine asked for more files than one call may read")
            onDisk("load") { native.load() }
            loads++
            reply = call(name, block)
        }
        return reply
    }

    fun open(root: File) {
        call { native.open(root.path) }
    }

    fun parse(path: String, payload: ByteArray, contentEncoding: String?): EngineParsed? {
        if (!available()) return null
        val timer = timer
        val start = if (timer != null) System.nanoTime() else 0L
        val reply = synchronized(callLock) {
            if (_unavailable.value != null) return null
            try {
                native.parse(path, payload, contentEncoding)
            } catch (error: UnsatisfiedLinkError) {
                _unavailable.value = CaptureEngineUnavailable.LoadFailed(error.message ?: error.toString())
                return null
            }
        } ?: throw RustCaptureFailure("the capture engine gave no reply")
        if (reply.size == 1) {
            val code = reply[0].toInt() and 0xFF
            if (code in REFUSED) return null
            if (code == CODE_UNAVAILABLE) {
                stopped()
                return null
            }
            fail(code)
        }
        val handle = handleOf(reply) ?: throw RustCaptureFailure("the capture engine's parse reply has no handle")
        try {
            val mid = if (timer != null) System.nanoTime() else 0L
            val root = decode(reply)
            val conflict = bool(root, "conflict")
            val parsed = EngineParsed(
                handle,
                if (conflict) AccountRouting.CONFLICT else text(root, "userId"),
                text(root, "friendOwner"),
                bool(root, "hasFollowerInfo"),
                bool(root, "replacesAccount"),
                when (val view = root["view"]) {
                    null, JsonNull -> null
                    is JsonObject -> view
                    else -> throw RustCaptureFailure("the capture engine's view is not an object")
                },
            )
            timer?.call("parse", mid - start, System.nanoTime() - mid)
            return parsed
        } catch (error: Throwable) {
            releaseQuietly(handle)
            throw error
        }
    }

    fun release(handle: Long) {
        call { native.release(handle) }
    }

    fun releaseQuietly(handle: Long) {
        try {
            release(handle)
        } catch (error: Throwable) {
            if (error is VirtualMachineError) throw error
        }
    }

    fun diagnose(handle: Long, server: String, now: Long): String =
        text(call("diagnose") { native.diagnose(handle, server, now) }, "diagnostic") ?: bad("diagnostic")

    fun writeDiagnostic(handle: Long): String = text(onDisk("writeDiagnostic") { native.writeDiagnostic(handle) }, "diagnostic") ?: bad("diagnostic")

    fun roster(handle: Long, id: String, hasRoster: Boolean, allowNew: Boolean, now: Long): JsonObject =
        computed(1, "roster") { native.roster(handle, id, hasRoster, allowNew, now) }

    fun writeRoster(handle: Long) {
        onDisk("writeRoster") { native.writeRoster(handle) }
    }

    fun merge(handle: Long, id: String, loadPrevious: Boolean, inIndex: Boolean, current: Boolean, now: Long): JsonObject =
        computed(1, "merge") { native.merge(handle, id, loadPrevious, inIndex, current, now) }

    fun run(handle: Long, server: String?, now: Long): EngineRan {
        val reply = call("run") { native.run(handle, server, now) }
        return EngineRan(text(reply, "failure"), bool(reply, "delivered"), battle(reply["battle"]))
    }

    fun outside(handle: Long, server: String?, servers: Map<String, String>, now: Long, periodId: String): EngineOutcome =
        outcome(call("outside") { native.outside(handle, server, pairs(servers), now, periodId) })

    fun effect(index: Int) {
        call("effect") { native.effect(index) }
    }

    fun stoppedAt(index: Int): Pair<Boolean, Boolean> {
        val reply = call { native.stoppedAt(index) }
        return bool(reply, "ok") to bool(reply, "periodIdUsed")
    }

    fun outsideLoad(ids: List<String>): EngineOutcome {
        val reply = call { native.outsideLoad(ids.toTypedArray()) }
        val restores = array(reply, "restores").map {
            val restore = it as? JsonObject ?: bad("restores")
            EngineRestore(text(restore, "account") ?: bad("account"), long(restore, "time"))
        }
        return outcome(reply, restores, long(reply, "warnings").toInt())
    }

    fun restore(index: Int, summaryTime: Long, current: Boolean): JsonObject =
        computed(1) { native.restore(index, summaryTime, current) }

    fun outsideSetRunning(value: Boolean, now: Long) = outcome(call { native.outsideSetRunning(value, now) })

    fun outsideScriptStart(battle: Boolean, server: String, servers: Map<String, String>, now: Long) =
        outcome(call { native.outsideScriptStart(battle, server, pairs(servers), now) })

    fun outsideScriptEnd() {
        call { native.outsideScriptEnd() }
    }

    fun outsideServiceStop(now: Long) = outcome(call { native.outsideServiceStop(now) })
    fun outsideDelete(id: String) = outcome(call { native.outsideDelete(id) })
    fun outsideClear() = outcome(call { native.outsideClear() })
    fun outsideDeleteEntry(entryId: String) = outcome(call { native.outsideDeleteEntry(entryId) })
    fun outsidePublish() = outcome(call { native.outsidePublish() })

    fun outsideAccounts(): List<String> = strings(call { native.outsideAccounts() }, "accounts")

    fun runSetRunning(value: Boolean, view: EngineIndexView): EngineRunCall =
        runCall(computed(2) { native.runSetRunning(value, view.idArray, view.currentArray, view.serverCurrentArray) })

    fun runStart(vpnRunning: Boolean, server: String, view: EngineIndexView): EngineRunCall =
        runCall(computed(2) { native.runStart(vpnRunning, server, view.idArray, view.currentArray, view.serverCurrentArray) })

    fun runStopCollection(view: EngineIndexView): EngineRunCall =
        runCall(computed(2) { native.runStopCollection(view.idArray, view.currentArray, view.serverCurrentArray) })

    fun runFinish(view: EngineIndexView, timesRan: Int?): EngineFinished {
        val reply = computed(2) {
            native.runFinish(view.idArray, view.currentArray, view.serverCurrentArray, timesRan != null, timesRan ?: 0)
        }
        return EngineFinished(
            text(reply, "failure"), text(reply, "accountId"), bool(reply, "hadRun"),
            gains(reply["finished"]), gains(reply["gains"]), long(reply, "unreadable").toInt(),
        )
    }

    fun runDiscard() {
        call { native.runDiscard() }
    }

    fun loadAndAdoptFolder(name: String): EngineFolder {
        val loaded = disk.run { raw { native.loadFolder(name) } }
        val adopted = raw { native.adoptFolder(name, 0) }
        decode(loaded)
        val reply = decode(adopted)
        return when (val folder = text(reply, "folder")) {
            "listed" -> EngineFolder.Listed(
                indexed(reply) ?: bad("summary"), bool(reply, "rewrite"),
                (reply["friendCount"] as? JsonPrimitive)?.intOrNull, long(reply, "friendUpdatedAt"),
            )
            null -> bad("folder")
            else -> EngineFolder.Dropped(folder)
        }
    }

    fun prefetch(id: String): Pair<Boolean, Boolean> {
        val reply = onDisk { native.prefetch(id) }
        return bool(reply, "loaded") to bool(reply, "unreadable")
    }

    fun saveState(id: String): Boolean = when (text(onDisk("saveState") { native.saveState(id) }, "saved")) {
        "written" -> true
        "notHeld" -> false
        else -> bad("saved")
    }

    fun retain(keep: Collection<String>) {
        call("retain") { native.retain(keep.toTypedArray()) }
    }

    fun dropAccount(id: String) {
        call { native.dropAccount(id) }
    }

    fun clearAccounts() {
        call { native.clearAccounts() }
    }

    fun readState(id: String, known: Long?, onDisk: Boolean): EngineState {
        val reply = if (onDisk) disk.run { raw { native.readState(id, known ?: 0, true) } } else raw { native.readState(id, known ?: 0, false) }
        val end = reply.indexOf('\n'.code.toByte()).let { if (it < 0) reply.size else it }
        val header = decode(reply.copyOfRange(0, end))
        return when (text(header, "state")) {
            "same" -> EngineState.Same(long(header, "generation"))
            "none" -> EngineState.None
            "unreadable" -> EngineState.Unreadable
            "resident", "disk" -> EngineState.Read(stateOf(header, reply, end + 1), (header["generation"] as? JsonPrimitive)?.longOrNull)
            else -> bad("state")
        }
    }

    fun status(): JsonObject = call { native.status() }

    fun indexed(reply: JsonObject): EngineIndexed? {
        val summary = reply["summary"] as? JsonObject ?: return null
        return EngineIndexed(Json.decodeFromJsonElement(AccountSummary.serializer(), summary), text(reply, "gameName"))
    }

    private fun stateOf(header: JsonObject, reply: ByteArray, start: Int): AccountState {
        var at = start
        fun take(length: Int): String {
            if (length < 0 || at + length > reply.size) bad("state bytes")
            return String(reply, at, length, Charsets.UTF_8).also { at += length }
        }
        val login = take(long(header, "loginResponse").toInt())
        val tables = LinkedHashMap<String, String>()
        for (table in array(header, "tables")) {
            val pair = table as? JsonArray ?: bad("tables")
            val name = (pair.getOrNull(0) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: bad("table name")
            val length = (pair.getOrNull(1) as? JsonPrimitive)?.longOrNull ?: bad("table length")
            tables[name] = take(length.toInt())
        }
        if (at != reply.size) bad("state bytes")
        val serverTime = header["serverTime"].takeUnless { it == null || it == JsonNull }
        return AccountState(tables, login, serverTime, long(header, "snapshotTime"), long(header, "lastUpdateTime"))
    }

    private fun runCall(reply: JsonObject) = EngineRunCall(
        text(reply, "failure"), text(reply, "accountId"), text(reply, "expectedServer"), long(reply, "unreadable").toInt(),
    )

    private fun outcome(reply: JsonObject, restores: List<EngineRestore> = emptyList(), warnings: Int = 0): EngineOutcome {
        val effects = array(reply, "effects").map { element ->
            val effect = element as? JsonObject ?: bad("effect")
            when {
                effect.containsKey("save") -> EngineEffect.Save(text(effect, "save") ?: bad("save"), bool(effect, "unlessStateFile"))
                effect.containsKey("write") -> EngineEffect.Write(text(effect, "write") ?: bad("write"))
                effect.containsKey("delete") -> EngineEffect.Delete(text(effect, "delete") ?: bad("delete"))
                effect.containsKey("handOver") -> EngineEffect.HandOver(entry(effect["handOver"]))
                effect.containsKey("publish") -> EngineEffect.Publish(array(effect, "publish").map(::entry))
                else -> bad("effect")
            }
        }
        return EngineOutcome(text(reply, "failure"), bool(reply, "periodIdUsed"), effects, restores, warnings)
    }

    private fun entry(element: JsonElement?): EngineEntry {
        val entry = element as? JsonObject ?: bad("entry")
        return EngineEntry(
            text(entry, "id") ?: bad("entry id"), text(entry, "accountId") ?: bad("entry account"),
            long(entry, "startedAt"), long(entry, "endedAt"),
            json.decodeFromJsonElement(OutsidePeriod.serializer(), entry["period"] ?: bad("period")),
        )
    }

    private fun battle(element: JsonElement?): CapturedBattle? {
        val battle = element as? JsonObject ?: return null
        val drops = (battle["drops"] as? JsonObject)?.entries?.associate { (id, num) ->
            (id.toLongOrNull() ?: bad("drop id")) to ((num as? JsonPrimitive)?.longOrNull ?: bad("drop count"))
        }
        val bond = (battle["bond"] as? JsonArray)?.map { element ->
            val row = element as? JsonObject ?: bad("bond")
            fun int(key: String) = (row[key] as? JsonPrimitive)?.longOrNull?.toInt()
            CapturedBond(int("slot") ?: bad("slot"), (row["svtId"] as? JsonPrimitive)?.longOrNull, int("oldRank"), int("newRank"),
                int("cap"), (row["gained"] as? JsonPrimitive)?.longOrNull, int("initPos"))
        }
        return CapturedBattle(drops, bond)
    }

    private fun gains(element: JsonElement?): RunGains? = when (element) {
        null, JsonNull -> null
        else -> json.decodeFromJsonElement(RunGains.serializer(), element)
    }

    companion object {
        const val SCHEMA = 1
        const val OTHER = "other"
        const val CODE_OUT_OF_MEMORY = 11
        const val CODE_PANIC = 100
        const val CODE_BAD_ARGUMENT = 101
        const val CODE_UNAVAILABLE = 102
        const val CODE_WAITING = 103
        const val CODE_IO = 104
        val REFUSED = 2..10

        @OptIn(ExperimentalSerializationApi::class)
        private val json = Json { maxNestingDepth = 401 }

        fun handleOf(reply: ByteArray): Long? {
            val prefix = "{\"schema\":".toByteArray()
            if (reply.size < prefix.size || !prefix.indices.all { reply[it] == prefix[it] }) return null
            var at = prefix.size
            val schemaStart = at
            while (at < reply.size && reply[at] in '0'.code.toByte()..'9'.code.toByte()) at++
            if (at == schemaStart) return null
            val key = ",\"handle\":".toByteArray()
            if (reply.size < at + key.size || !key.indices.all { reply[at + it] == key[it] }) return null
            at += key.size
            val start = at
            while (at < reply.size && reply[at] in '0'.code.toByte()..'9'.code.toByte()) at++
            if (at == start || at >= reply.size || reply[at] != ','.code.toByte()) return null
            return String(reply, start, at - start, Charsets.US_ASCII).toLongOrNull()
        }

        private fun bad(what: String): Nothing = throw RustCaptureFailure("the capture engine's reply has a bad $what")

        private fun text(root: JsonObject, key: String): String? = when (val value = root[key]) {
            null, JsonNull -> null
            is JsonPrimitive -> value.takeIf { it.isString }?.contentOrNull ?: bad(key)
            else -> bad(key)
        }

        private fun bool(root: JsonObject, key: String): Boolean =
            (root[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: bad(key)

        private fun long(root: JsonObject, key: String): Long =
            (root[key] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: bad(key)

        private fun array(root: JsonObject, key: String): JsonArray = root[key] as? JsonArray ?: bad(key)

        private fun strings(root: JsonObject, key: String): List<String> =
            array(root, key).map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: bad(key) }

        private fun pairs(servers: Map<String, String>): Array<String> = servers.flatMap { listOf(it.key, it.value) }.toTypedArray()
    }
}
