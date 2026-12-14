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
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.nullable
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
import java.io.ByteArrayInputStream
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

internal class EngineIndexView(
    val ids: List<String>,
    val current: List<String>,
    val serverCurrent: List<Pair<String, String>>,
) {
    val idArray get() = ids.toTypedArray()
    val currentArray get() = current.toTypedArray()
    val serverCurrentArray get() = serverCurrent.flatMap { listOf(it.first, it.second) }.toTypedArray()
}

internal class EngineRunCall(
    val failure: String?,
    val accountId: String?,
    val expectedServer: String?,
    val unreadable: Int,
)

internal class EngineRan(val failure: String?, val delivered: Boolean, val battle: CapturedBattle?)

internal class EngineFinished(
    val failure: String?,
    val accountId: String?,
    val hadRun: Boolean,
    val finished: RunGains?,
    val gains: RunGains?,
    val unreadable: Int,
)

internal class EngineRestore(val account: String, val time: Long)

internal sealed interface EngineEffect {
    class Save(val account: String, val unlessStateFile: Boolean) : EngineEffect
    class Write(val account: String) : EngineEffect
    class Delete(val account: String) : EngineEffect
    class HandOver(val entry: EngineEntry) : EngineEffect
    class Publish(val entries: List<EngineEntry>) : EngineEffect
}

internal class EngineEntry(
    val id: String,
    val accountId: String,
    val startedAt: Long,
    val endedAt: Long,
    val period: OutsidePeriod,
)

internal class EngineOutcome(
    val failure: String?,
    val periodIdUsed: Boolean,
    val effects: List<EngineEffect>,
    val restores: List<EngineRestore> = emptyList(),
    val warnings: Int = 0,
)

internal class EngineIndexed(val summary: AccountSummary, val gameName: String?)

internal enum class FinishPart(val code: Int) { Finished(0), Gains(1) }

private val ABSENT: JsonElement = JsonPrimitive("absent")

internal object ReplySpans {
    private const val QUOTE = '"'.code.toByte()
    private const val BACKSLASH = '\\'.code.toByte()
    private const val OPEN = '{'.code.toByte()
    private const val CLOSE = '}'.code.toByte()
    private const val OPEN_ARRAY = '['.code.toByte()
    private const val CLOSE_ARRAY = ']'.code.toByte()
    private const val COMMA = ','.code.toByte()
    private const val COLON = ':'.code.toByte()

    private fun space(b: Byte) =
        b == ' '.code.toByte() || b == '\t'.code.toByte() || b == '\n'.code.toByte() || b == '\r'.code.toByte()

    private fun skipSpace(reply: ByteArray, from: Int): Int {
        var at = from
        while (at < reply.size && space(reply[at])) at++
        return at
    }

    private fun stringEnd(reply: ByteArray, from: Int): Int {
        var at = from + 1
        while (at < reply.size) {
            when (reply[at]) {
                BACKSLASH -> at += 2
                QUOTE -> return at + 1
                else -> at++
            }
        }
        return -1
    }

    private fun valueEnd(reply: ByteArray, from: Int): Int {
        if (from >= reply.size) return -1
        return when (reply[from]) {
            QUOTE -> stringEnd(reply, from)

            OPEN, OPEN_ARRAY -> {
                var depth = 0
                var at = from
                while (at < reply.size) {
                    when (reply[at]) {
                        QUOTE -> {
                            at = stringEnd(reply, at)
                            if (at < 0) return -1
                            continue
                        }

                        OPEN, OPEN_ARRAY -> depth++

                        CLOSE, CLOSE_ARRAY -> {
                            depth--
                            if (depth == 0) return at + 1
                        }
                    }
                    at++
                }
                -1
            }

            COMMA, COLON, CLOSE, CLOSE_ARRAY -> -1

            else -> {
                var at = from
                while (at < reply.size && !space(reply[at]) && reply[at] != COMMA && reply[at] != CLOSE &&
                    reply[at] != CLOSE_ARRAY
                ) {
                    at++
                }
                at
            }
        }
    }

    fun of(reply: ByteArray): Map<String, IntRange>? {
        if (reply.isEmpty() || reply[0] != OPEN) return null
        val spans = HashMap<String, IntRange>()
        var at = skipSpace(reply, 1)
        if (at < reply.size && reply[at] == CLOSE) return if (skipSpace(reply, at + 1) == reply.size) spans else null
        while (true) {
            if (at >= reply.size || reply[at] != QUOTE) return null
            val keyEnd = stringEnd(reply, at)
            if (keyEnd < 0) return null
            if ((at + 1 until keyEnd - 1).any { reply[it] == BACKSLASH || reply[it] < 0x20 }) return null
            val key = String(reply, at + 1, keyEnd - at - 2, Charsets.UTF_8)
            at = skipSpace(reply, keyEnd)
            if (at >= reply.size || reply[at] != COLON) return null
            val start = skipSpace(reply, at + 1)
            val end = valueEnd(reply, start)
            if (end < 0) return null
            spans[key] = start until end
            at = skipSpace(reply, end)
            if (at >= reply.size) return null
            when (reply[at]) {
                COMMA -> at = skipSpace(reply, at + 1)
                CLOSE -> return if (skipSpace(reply, at + 1) == reply.size) spans else null
                else -> return null
            }
        }
    }
}

@Serializable
private class EntryWire(
    val id: JsonElement = ABSENT,
    val accountId: JsonElement = ABSENT,
    val startedAt: JsonElement = ABSENT,
    val endedAt: JsonElement = ABSENT,
    val period: OutsidePeriod? = null,
)

private val ABSENT_ENTRY = EntryWire()
private val ABSENT_ENTRIES: List<EntryWire> = ArrayList(0)

@Serializable
private class EffectWire(
    val save: JsonElement = ABSENT,
    val unlessStateFile: JsonElement = ABSENT,
    val write: JsonElement = ABSENT,
    val delete: JsonElement = ABSENT,
    val handOver: EntryWire? = ABSENT_ENTRY,
    val publish: List<EntryWire>? = ABSENT_ENTRIES,
)

@Serializable
private class OutcomeWire(
    val schema: JsonElement = ABSENT,
    val failure: JsonElement = ABSENT,
    val periodIdUsed: JsonElement = ABSENT,
    val effects: List<EffectWire>? = null,
)

internal sealed interface EngineFolder {
    class Listed(val indexed: EngineIndexed, val rewrite: Boolean, val friendCount: Int?, val friendUpdatedAt: Long) :
        EngineFolder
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
    fun callOf(name: String, label: String, jniNanos: Long, decodeNanos: Long) = call(name, jniNanos, decodeNanos)
    fun diskWaitOf(name: String, label: String, waitNanos: Long) = diskWait(name, waitNanos)
    fun read(path: String) {}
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

    @Volatile internal var exact = false

    fun available(): Boolean {
        if (!checked) {
            synchronized(loadLock) {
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
        if (root !is JsonObject ||
            (root["schema"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull != SCHEMA
        ) {
            throw RustCaptureFailure("the capture engine gave a reply of another schema")
        }
        return root
    }

    private inline fun <T> callAs(name: String, label: String, block: () -> ByteArray?, read: (ByteArray) -> T): T {
        val timer = timer ?: return read(raw(block))
        val start = System.nanoTime()
        val reply = raw(block)
        val mid = System.nanoTime()
        val out = read(reply)
        timer.callOf(name, label, mid - start, System.nanoTime() - mid)
        return out
    }

    private inline fun call(name: String = OTHER, label: String = name, block: () -> ByteArray?): JsonObject =
        callAs(name, label, block) {
            if (!exact && it.contentEquals(DONE)) DONE_REPLY else decode(it)
        }

    private inline fun outcomeOf(name: String = OTHER, label: String = name, block: () -> ByteArray?): EngineOutcome =
        callAs(name, label, block) { reply ->
            fastOutcome(reply)
                ?: outcome(decode(reply)).also { timer?.read("outcomeTree") }
        }

    private inline fun onDisk(
        name: String = OTHER,
        label: String = name,
        crossinline block: () -> ByteArray?,
    ): JsonObject {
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
        timer.callOf(name, label, jni, System.nanoTime() - mid)
        timer.diskWaitOf(name, label, mid - start - jni)
        return root
    }

    private inline fun computed(
        bound: Int,
        name: String = OTHER,
        label: String = name,
        block: () -> ByteArray?,
    ): JsonObject {
        var reply = call(name, label, block)
        var loads = 0
        while (reply.containsKey("needsDisk")) {
            if (loads ==
                bound
            ) {
                throw RustCaptureFailure("the capture engine asked for more files than one call may read")
            }
            onDisk("load") { native.load() }
            loads++
            reply = call(name, label, block)
        }
        return reply
    }

    fun open(root: File) {
        call(label = "open") { native.open(root.path) }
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
            timer?.callOf("parse", "parse", mid - start, System.nanoTime() - mid)
            return parsed
        } catch (error: Throwable) {
            releaseQuietly(handle)
            throw error
        }
    }

    fun release(handle: Long) {
        call(label = "release") { native.release(handle) }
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

    fun writeDiagnostic(handle: Long): String =
        text(onDisk("writeDiagnostic") { native.writeDiagnostic(handle) }, "diagnostic") ?: bad("diagnostic")

    fun roster(handle: Long, id: String, hasRoster: Boolean, allowNew: Boolean, now: Long): JsonObject =
        computed(1, "roster") { native.roster(handle, id, hasRoster, allowNew, now) }

    fun writeRoster(handle: Long) {
        onDisk("writeRoster") { native.writeRoster(handle) }
    }

    fun merge(
        handle: Long,
        id: String,
        loadPrevious: Boolean,
        inIndex: Boolean,
        current: Boolean,
        now: Long,
    ): JsonObject = computed(1, "merge") { native.merge(handle, id, loadPrevious, inIndex, current, now, exact) }

    fun run(handle: Long, server: String?, now: Long): EngineRan {
        val reply = call("run") { native.run(handle, server, now) }
        return EngineRan(text(reply, "failure"), bool(reply, "delivered"), battle(reply["battle"]))
    }

    fun outside(
        handle: Long,
        server: String?,
        servers: Map<String, String>,
        now: Long,
        periodId: String,
    ): EngineOutcome = outcomeOf("outside") { native.outside(handle, server, pairs(servers), now, periodId) }

    fun effect(index: Int, label: String = "effect") {
        call("effect", label) { native.effect(index) }
    }

    fun stoppedAt(index: Int): Pair<Boolean, Boolean> {
        val reply = call(label = "stoppedAt") { native.stoppedAt(index) }
        return bool(reply, "ok") to bool(reply, "periodIdUsed")
    }

    fun outsideLoad(ids: List<String>): EngineOutcome {
        val reply = call(label = "outsideLoad") { native.outsideLoad(ids.toTypedArray()) }
        val restores = array(reply, "restores").map {
            val restore = it as? JsonObject ?: bad("restores")
            EngineRestore(text(restore, "account") ?: bad("account"), long(restore, "time"))
        }
        return outcome(reply, restores, long(reply, "warnings").toInt())
    }

    fun restore(index: Int, summaryTime: Long, current: Boolean): JsonObject =
        computed(1, label = "restore") { native.restore(index, summaryTime, current) }

    fun outsideSetRunning(value: Boolean, now: Long) =
        outcomeOf(label = "outsideSetRunning") { native.outsideSetRunning(value, now) }

    fun outsideScriptStart(battle: Boolean, server: String, servers: Map<String, String>, now: Long) =
        outcomeOf(label = "outsideScriptStart") { native.outsideScriptStart(battle, server, pairs(servers), now) }

    fun outsideScriptEnd() {
        call(label = "outsideScriptEnd") { native.outsideScriptEnd() }
    }

    fun outsideServiceStop(now: Long) = outcomeOf(label = "outsideServiceStop") { native.outsideServiceStop(now) }
    fun outsideDelete(id: String) = outcomeOf(label = "outsideDelete") { native.outsideDelete(id) }
    fun outsideClear() = outcomeOf(label = "outsideClear") { native.outsideClear() }
    fun outsideDeleteEntry(entryId: String) =
        outcomeOf(label = "outsideDeleteEntry") { native.outsideDeleteEntry(entryId) }
    fun outsidePublish() = outcomeOf(label = "outsidePublish") { native.outsidePublish() }

    fun outsideAccounts(): List<String> =
        strings(call(label = "outsideAccounts") { native.outsideAccounts() }, "accounts")

    fun runSetRunning(value: Boolean, view: EngineIndexView): EngineRunCall = runCall(
        computed(2, label = "runSetRunning") {
            native.runSetRunning(value, view.idArray, view.currentArray, view.serverCurrentArray)
        },
    )

    fun runStart(vpnRunning: Boolean, server: String, view: EngineIndexView): EngineRunCall = runCall(
        computed(2, label = "runStart") {
            native.runStart(vpnRunning, server, view.idArray, view.currentArray, view.serverCurrentArray)
        },
    )

    fun runStopCollection(view: EngineIndexView): EngineRunCall = runCall(
        computed(2, label = "runStopCollection") {
            native.runStopCollection(view.idArray, view.currentArray, view.serverCurrentArray)
        },
    )

    fun runFinish(view: EngineIndexView, timesRan: Int?, part: FinishPart? = null): EngineFinished {
        if (part == null || exact) {
            val reply = computed(2, label = "runFinish") {
                native.runFinish(
                    view.idArray,
                    view.currentArray,
                    view.serverCurrentArray,
                    timesRan != null,
                    timesRan ?: 0,
                )
            }
            timer?.read("finishFull")
            return EngineFinished(
                text(reply, "failure"),
                text(reply, "accountId"),
                bool(reply, "hadRun"),
                gains(reply["finished"]),
                gains(reply["gains"]),
                long(reply, "unreadable").toInt(),
            )
        }
        var loads = 0
        while (true) {
            val finished = callAs(OTHER, "runFinishPart", {
                native.runFinishPart(
                    view.idArray,
                    view.currentArray,
                    view.serverCurrentArray,
                    timesRan != null,
                    timesRan ?: 0,
                    part.code,
                )
            }) { reply -> finishOf(reply, part) }
            if (finished !== ASKED) return finished
            if (loads == 2) throw RustCaptureFailure("the capture engine asked for more files than one call may read")
            onDisk("load") { native.load() }
            loads++
        }
    }

    private fun finishOf(reply: ByteArray, part: FinishPart): EngineFinished {
        fastFinish(reply, part)?.let { return it }
        val root = decode(reply)
        if (root.containsKey("needsDisk")) return ASKED
        timer?.read("finishTree")
        return EngineFinished(
            text(root, "failure"),
            text(root, "accountId"),
            bool(root, "hadRun"),
            gains(root["finished"]),
            gains(root["gains"]),
            long(root, "unreadable").toInt(),
        )
    }

    private fun fastFinish(reply: ByteArray, part: FinishPart): EngineFinished? {
        FinishBytes(reply, part).read()?.let {
            timer?.read("finishBytes")
            return it
        }
        val spans = ReplySpans.of(reply) ?: return null
        return try {
            fun element(key: String): JsonElement? = spans[key]?.let {
                json.parseToJsonElement(
                    String(
                        reply,
                        it.first,
                        it.last - it.first + 1,
                        Charsets.UTF_8,
                    ),
                )
            }
            if (!schemaOf(element("schema") ?: return null)) return null
            if ("needsDisk" in spans) return ASKED
            val failure = text(element("failure"), "failure")
            val accountId = text(element("accountId"), "accountId")
            val hadRun = bool(element("hadRun"), "hadRun")
            val name = if (part == FinishPart.Finished) "finished" else "gains"
            val gains = spans[name]?.let { span ->
                GainsBytes(reply, span.first, span.last + 1).read()?.also { timer?.read("gainsBytes") }
                    ?: ByteArrayInputStream(reply, span.first, span.last - span.first + 1).use {
                        @OptIn(ExperimentalSerializationApi::class)
                        json.decodeFromStream(RunGains.serializer().nullable, it)
                    }.also { timer?.read("gainsStream") }
            }
            val unreadable = long(element("unreadable"), "unreadable").toInt()
            when (part) {
                FinishPart.Finished -> EngineFinished(failure, accountId, hadRun, gains, null, unreadable)
                FinishPart.Gains -> EngineFinished(failure, accountId, hadRun, null, gains, unreadable)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fastOutcome(reply: ByteArray): EngineOutcome? {
        if (exact || reply.isEmpty() || reply[0] != '{'.code.toByte()) return null
        OutcomeBytes(reply) { json.decodeFromString(OutsidePeriod.serializer(), it) }.read()?.let {
            timer?.read("outcomeBytes")
            return it
        }
        return try {
            val wire = json.decodeFromString(OutcomeWire.serializer(), String(reply, Charsets.UTF_8))
            if (!schemaOf(wire.schema)) return null
            val effects = (wire.effects ?: return null).map { effect ->
                when {
                    effect.save !== ABSENT -> EngineEffect.Save(
                        text(effect.save, "save") ?: bad("save"),
                        bool(present(effect.unlessStateFile), "unlessStateFile"),
                    )

                    effect.write !== ABSENT -> EngineEffect.Write(text(effect.write, "write") ?: bad("write"))

                    effect.delete !== ABSENT -> EngineEffect.Delete(text(effect.delete, "delete") ?: bad("delete"))

                    effect.handOver !== ABSENT_ENTRY -> EngineEffect.HandOver(
                        entryOf(effect.handOver ?: return null) ?: return null,
                    )

                    effect.publish !== ABSENT_ENTRIES -> EngineEffect.Publish(
                        (effect.publish ?: return null).map {
                            entryOf(it)
                                ?: return null
                        },
                    )

                    else -> return null
                }
            }
            EngineOutcome(
                text(present(wire.failure), "failure"),
                bool(present(wire.periodIdUsed), "periodIdUsed"),
                effects,
            ).also { timer?.read("outcomeWire") }
        } catch (_: Exception) {
            null
        }
    }

    private fun entryOf(wire: EntryWire): EngineEntry? = EngineEntry(
        text(present(wire.id), "entry id") ?: bad("entry id"),
        text(present(wire.accountId), "entry account") ?: bad("entry account"),
        long(present(wire.startedAt), "startedAt"),
        long(present(wire.endedAt), "endedAt"),
        wire.period ?: return null,
    )

    fun runDiscard() {
        call(label = "runDiscard") { native.runDiscard() }
    }

    fun loadAndAdoptFolder(name: String): EngineFolder {
        val loaded = disk.run { raw { native.loadFolder(name) } }
        val adopted = raw { native.adoptFolder(name, 0) }
        decode(loaded)
        val reply = decode(adopted)
        return when (val folder = text(reply, "folder")) {
            "listed" -> EngineFolder.Listed(
                indexed(reply) ?: bad("summary"),
                bool(reply, "rewrite"),
                (reply["friendCount"] as? JsonPrimitive)?.intOrNull,
                long(reply, "friendUpdatedAt"),
            )

            null -> bad("folder")

            else -> EngineFolder.Dropped(folder)
        }
    }

    fun prefetch(id: String): Pair<Boolean, Boolean> {
        val reply = onDisk(label = "prefetch") { native.prefetch(id) }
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
        call(label = "dropAccount") { native.dropAccount(id) }
    }

    fun clearAccounts() {
        call(label = "clearAccounts") { native.clearAccounts() }
    }

    fun readState(id: String, known: Long?, onDisk: Boolean): EngineState {
        val reply = if (onDisk) {
            disk.run { raw { native.readState(id, known ?: 0, true) } }
        } else {
            raw {
                native.readState(
                    id,
                    known ?: 0,
                    false,
                )
            }
        }
        val end = reply.indexOf('\n'.code.toByte()).let { if (it < 0) reply.size else it }
        val header = decode(reply.copyOfRange(0, end))
        return when (text(header, "state")) {
            "same" -> EngineState.Same(long(header, "generation"))

            "none" -> EngineState.None

            "unreadable" -> EngineState.Unreadable

            "resident", "disk" -> EngineState.Read(
                stateOf(header, reply, end + 1),
                (header["generation"] as? JsonPrimitive)?.longOrNull,
            )

            else -> bad("state")
        }
    }

    fun status(): JsonObject = call(label = "status") { native.status() }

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
        text(reply, "failure"),
        text(reply, "accountId"),
        text(reply, "expectedServer"),
        long(reply, "unreadable").toInt(),
    )

    private fun outcome(
        reply: JsonObject,
        restores: List<EngineRestore> = emptyList(),
        warnings: Int = 0,
    ): EngineOutcome {
        val effects = array(reply, "effects").map { element ->
            val effect = element as? JsonObject ?: bad("effect")
            when {
                effect.containsKey(
                    "save",
                ) -> EngineEffect.Save(text(effect, "save") ?: bad("save"), bool(effect, "unlessStateFile"))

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
            text(entry, "id") ?: bad("entry id"),
            text(entry, "accountId") ?: bad("entry account"),
            long(entry, "startedAt"),
            long(entry, "endedAt"),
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
            CapturedBond(
                int("slot") ?: bad("slot"),
                (row["svtId"] as? JsonPrimitive)?.longOrNull,
                int("oldRank"),
                int("newRank"),
                int("cap"),
                (row["gained"] as? JsonPrimitive)?.longOrNull,
                int("initPos"),
            )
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
        const val MAX_LIST = 4096
        const val MAX_LIST_UNITS = 1 shl 18
        const val MAX_TEXT_UNITS = 64 * 1024

        private fun wellFormed(text: String): Boolean {
            var k = 0
            while (k < text.length) {
                val unit = text[k]
                if (unit.isHighSurrogate()) {
                    if (k + 1 >= text.length || !text[k + 1].isLowSurrogate()) return false
                    k += 2
                } else if (unit.isLowSurrogate()) {
                    return false
                } else {
                    k++
                }
            }
            return true
        }

        fun fitsList(servers: Map<String, String>): Boolean {
            if (servers.size > MAX_LIST / 2) return false
            var units = 0L
            for ((account, server) in servers) {
                if (account.length > MAX_TEXT_UNITS || server.length > MAX_TEXT_UNITS) return false
                if (!wellFormed(account) || !wellFormed(server)) return false
                units += account.length + server.length
            }
            return units <= MAX_LIST_UNITS
        }

        @OptIn(ExperimentalSerializationApi::class)
        private val json = Json { maxNestingDepth = 401 }

        private val ASKED = EngineFinished(null, null, false, null, null, 0)

        private val DONE = "{\"schema\":$SCHEMA}".toByteArray(Charsets.US_ASCII)
        private val DONE_REPLY = JsonObject(mapOf("schema" to JsonPrimitive(SCHEMA)))

        private fun present(value: JsonElement): JsonElement? = value.takeUnless { it === ABSENT }

        private fun schemaOf(value: JsonElement): Boolean =
            (value as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull == SCHEMA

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

        private fun text(root: JsonObject, key: String): String? = text(root[key], key)

        private fun text(value: JsonElement?, key: String): String? = when (value) {
            null, JsonNull -> null
            is JsonPrimitive -> value.takeIf { it.isString }?.contentOrNull ?: bad(key)
            else -> bad(key)
        }

        private fun bool(root: JsonObject, key: String): Boolean = bool(root[key], key)

        private fun bool(value: JsonElement?, key: String): Boolean =
            (value as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: bad(key)

        private fun long(root: JsonObject, key: String): Long = long(root[key], key)

        private fun long(value: JsonElement?, key: String): Long =
            (value as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: bad(key)

        private fun array(root: JsonObject, key: String): JsonArray = root[key] as? JsonArray ?: bad(key)

        private fun strings(root: JsonObject, key: String): List<String> =
            array(root, key).map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: bad(key) }

        private fun pairs(servers: Map<String, String>): Array<String> = servers.flatMap {
            listOf(it.key, it.value)
        }.toTypedArray()
    }
}
