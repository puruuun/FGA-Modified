package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountRouting
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.CapturedBattle
import io.github.fate_grand_automata.scripts.capture.ChaldeaExport
import io.github.fate_grand_automata.scripts.capture.ICaptureParser
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser
import io.github.fate_grand_automata.scripts.capture.RunGains
import io.github.fate_grand_automata.scripts.capture.applyParsed
import io.github.fate_grand_automata.scripts.capture.bodyUserId
import io.github.fate_grand_automata.scripts.capture.finish
import io.github.fate_grand_automata.scripts.capture.parse
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.security.MessageDigest

// docs/design/0027-capture-rust.md, docs/qa/capture-c2.md
internal sealed interface FlowStep {
    val time: Long
}

internal class Respond(
    override val time: Long,
    val target: String,
    val payload: ByteArray,
    val encoding: String? = null,
) : FlowStep

internal class Op(override val time: Long, val name: String, val args: Map<String, String> = emptyMap()) : FlowStep

internal class MergeTrace(
    val step: Respond,
    val id: String,
    val loadPrevious: Boolean,
    val previous: AccountState?,
    val next: AccountState?,
    val apply: String,
    val newLogin: Boolean,
    val responseId: String?,
    val indexBefore: JsonObject,
    val indexAfter: JsonObject,
)

internal class RosterTrace(
    val step: Respond,
    val view: JsonObject,
    val replacesAccount: Boolean,
    val rosterId: String?,
    val friendCountBefore: Int?,
    val friendsBefore: ByteArray?,
    val changed: Boolean,
    val friendsAfter: ByteArray?,
    val friendCount: Int?,
    val friendUpdatedAt: Long?,
    val diagnostic: ByteArray?,
)

internal class RunTrace(
    val step: FlowStep,
    val call: String,
    val state: AccountState?,
    val fields: Map<String, JsonElement>,
    val accountId: String?,
    val expectedServer: String?,
    val gains: RunGains? = null,
    val delivered: Boolean = false,
    val battle: CapturedBattle? = null,
    val index: JsonObject? = null,
)

internal fun CaptureAccounts.listFoldersByName() {
    val field = CaptureAccounts::class.java.getDeclaredField("index").apply { isAccessible = true }

    @Suppress("UNCHECKED_CAST")
    val index = field.get(this) as MutableMap<String, Any>
    val sorted = index.entries.sortedBy { it.key }.map { it.key to it.value }
    index.clear()
    sorted.forEach { (id, entry) -> index[id] = entry }
}

internal fun CaptureAccounts.indexRecord(time: Long): JsonObject {
    val field = CaptureAccounts::class.java.getDeclaredField("dirty").apply { isAccessible = true }

    @Suppress("UNCHECKED_CAST")
    val dirty = field.get(this) as Set<String>
    val times = accounts(time).associate { it.id to it.lastUpdateTime }
    return buildJsonObject {
        put("ids", JsonArray(ids.map(::JsonPrimitive)))
        put("current", currentId)
        put("currentServers", JsonObject(currentServers.toSortedMap().mapValues { JsonPrimitive(it.value) }))
        put("servers", JsonObject(ids.sorted().associateWith { JsonPrimitive(serverOf(it)) }))
        put("times", JsonObject(ids.sorted().associateWith { JsonPrimitive(times.getValue(it)) }))
        put("dirty", JsonArray(dirty.sorted().map(::JsonPrimitive)))
        put("resident", JsonArray(ids.sorted().filter { residentState(it) != null }.map(::JsonPrimitive)))
    }
}

internal fun String.hasLoneSurrogate(): Boolean = indices.any { i ->
    val c = this[i]
    (c.isHighSurrogate() && getOrNull(i + 1)?.isLowSurrogate() != true) ||
        (c.isLowSurrogate() && getOrNull(i - 1)?.isHighSurrogate() != true)
}

internal fun utf16Units(text: String) = JsonArray(text.map { JsonPrimitive(it.code) })

internal fun textWithUnits(key: String, text: String): Map<String, JsonElement> = if (text.hasLoneSurrogate()) {
    mapOf(key to JsonPrimitive(text), "${key}Utf16" to utf16Units(text))
} else {
    mapOf(key to JsonPrimitive(text))
}

internal fun entryUtf16(e: OutsideLogEntry): JsonArray? {
    val texts = listOf(e.id, e.accountId, e.period.accountId) + e.period.sources.map { it.source.path.orEmpty() }
    return if (texts.any { it.hasLoneSurrogate() }) JsonArray(texts.map(::utf16Units)) else null
}

internal fun outsideFailedIn(t: Throwable): String {
    val frames = t.stackTrace
    val at = frames.indexOfFirst { it.className.substringAfterLast('.').startsWith("CaptureOutsideSession") }
    if (at < 0) return "other"
    val session = frames[at].methodName
    val callee = frames.getOrNull(at - 1)
    return when {
        callee != null && callee.className.endsWith("CaptureAccounts") && callee.methodName == "save" -> "save"
        callee != null && callee.methodName.startsWith("writeCaptureStream") -> "writePeriod"
        session == "file" -> "unsafeId"
        session == "delete" -> "deletePeriod"
        session == "close" -> "handOver"
        else -> session
    }
}

internal class OutsideTrace(
    val step: FlowStep,
    val call: String,
    val fields: Map<String, JsonElement>,
    val periodIdUsed: Boolean,
    val failure: String?,
    val failedIn: String?,
    val handOvers: List<OutsideLogEntry>,
    val open: List<OutsideLogEntry>,
    val servers: Map<String, String?>,
    val names: Map<String, String?>,
    val filesBefore: Map<String, ByteArray>,
    val files: Map<String, ByteArray>,
    val indexBefore: JsonObject,
    val index: JsonObject,
)

// docs/qa/capture-c2.md
internal class CaptureReplayHarness(
    private val root: File,
    private val nextPeriodId: () -> String,
    private val parser: ICaptureParser = KotlinCaptureParser(),
    private val onMerge: ((MergeTrace) -> Unit)? = null,
    private val onRoster: ((RosterTrace) -> Unit)? = null,
    private val onRun: ((RunTrace) -> Unit)? = null,
    private val onOutside: ((OutsideTrace) -> Unit)? = null,
) {
    private val captureDir = File(root, "capture")
    private val filesDir = File(root, "files")
    private var time = 0L
    private var currentStep: FlowStep? = null
    private var started = false
    private lateinit var stored: CaptureAccounts
    private lateinit var runSession: CaptureRunSession
    private lateinit var outside: CaptureOutsideSession
    private lateinit var logs: OutsideLogStore
    private var running = false
    private var sessionStarted = false
    private val pending = LinkedHashMap<String, Pair<Long, Long>>()
    private var sequence = 0L
    private val closed = mutableListOf<OutsideLogEntry>()
    private var periodIds = 0
    private val stash = mutableMapOf<String, ByteArray>()
    private val warnings = mutableListOf<String>()
    private val json = Json { encodeDefaults = true }
    private val entryOrder = compareBy<OutsideLogEntry>({ it.accountId }, { it.id })

    fun run(steps: List<FlowStep>): List<JsonObject> = mutableListOf<JsonObject>().also { out ->
        run(steps) { out += it }
    }

    fun run(steps: List<FlowStep>, emit: (JsonObject) -> Unit) {
        var number = 0
        fun push(record: JsonObject) {
            emit(JsonObject(mapOf("n" to JsonPrimitive(number++)) + record))
        }
        val pending = mutableListOf<JsonObject>()
        for (step in steps) {
            require(step.time >= time) { "step time goes backwards" }
            pending.clear()
            drainSaves(step.time, pending)
            pending.forEach(::push)
            time = step.time
            currentStep = step
            push(
                when (step) {
                    is Respond -> respond(step)
                    is Op -> operate(step)
                },
            )
        }
    }

    fun finalRecord(): JsonObject = buildJsonObject {
        put("final", true)
        put("t", time)
        val bytes = fileBytes()
        put(
            "files",
            buildJsonObject {
                bytes.forEach { (path, content) -> put(path, fileFull(content)) }
            },
        )
        put(
            "chaldea",
            buildJsonObject {
                for (id in stored.ids.sorted()) stored.stateOf(id)?.let { put(id, ChaldeaExport.body(it)) }
            },
        )
        put(
            "runGains",
            runSession.finish(runState())?.let { json.encodeToJsonElement(RunGains.serializer(), it) } ?: JsonNull,
        )
        put(
            "accounts",
            buildJsonArray {
                for (account in stored.accounts(time)) {
                    add(
                        buildJsonObject {
                            put("id", account.id)
                            put("displayName", account.displayName)
                            put("server", account.server)
                            put("friendCount", account.friendCount)
                            put("friendUpdatedAt", account.friendUpdatedAt)
                            put("lastUpdateTime", account.lastUpdateTime)
                            put("summary", summaryJson(account.summary))
                        },
                    )
                }
            },
        )
        put(
            "outsideLogEntries",
            json.encodeToJsonElement(
                kotlinx.serialization.builtins.ListSerializer(OutsideLogEntry.serializer()),
                logs.entries,
            ),
        )
        put("warnings", buildJsonArray { warnings.forEach { add(JsonPrimitive(it)) } })
    }

    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
    private fun scheduleSave(id: String) {
        pending.remove(id)
        pending[id] = (time + 2) to ++sequence
    }

    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
    private fun save(userId: String? = null): JsonElement {
        if (userId != null) pending.remove(userId)
        return try {
            val written = stored.save(userId)
            buildJsonArray { written.sorted().forEach { add(JsonPrimitive(it)) } }
        } catch (t: Throwable) {
            JsonPrimitive("failed ${t.javaClass.simpleName}")
        }
    }

    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
    private fun flush(): JsonElement {
        pending.clear()
        return save()
    }

    private fun drainSaves(upTo: Long, out: MutableList<JsonObject>) {
        while (true) {
            val next =
                pending.entries.filter {
                    it.value.first <= upTo
                }.minWithOrNull(compareBy({ it.value.first }, { it.value.second }))
                    ?: return
            time = next.value.first
            val written = save(next.key)
            out += stepRecord("autoSave", mapOf("id" to JsonPrimitive(next.key), "written" to written))
        }
    }

    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
    private fun runState(): AccountState? =
        runSession.accountId?.let(stored::stateOf) ?: runSession.expectedServer?.let(stored::state)

    private fun newProcess() {
        pending.clear()
        closed.clear()
        stored = kotlinAccounts({ warnings += "t=$time $it" }, DiskRunner.Direct)
        runSession = CaptureRunSession { time }
        traceRun("newSession", null)
        logs = OutsideLogStore(filesDir)
        outside = CaptureOutsideSession(stored, { entry ->
            closed += entry
            runCatching { logs.add(entry) }
        }, { time }, warn = { warnings += "t=$time unreadable outside period" }, periodId = {
            periodIds++
            nextPeriodId()
        })
        running = false
        sessionStarted = false
    }

    private inline fun outsideWork(block: () -> Unit) {
        runCatching(block).onFailure { warnings += "t=$time outside log storage failed: ${it.javaClass.simpleName}" }
    }

    private fun periodFiles(): Map<String, ByteArray> = File(captureDir, "accounts").listFiles().orEmpty()
        .filter { it.isDirectory }.sortedBy { it.name }
        .mapNotNull { folder ->
            File(folder, "outside-period.json").takeIf { it.isFile }?.let {
                folder.name to
                    it.readBytes()
            }
        }.toMap()

    private fun outsideCall(call: String, fields: Map<String, JsonElement> = emptyMap(), block: () -> Unit) {
        val hook = onOutside
        val step = currentStep
        if (hook == null || step == null) return block()
        val closedBefore = closed.size
        val idsBefore = periodIds
        val filesBefore = periodFiles()
        val indexBefore = stored.indexRecord(time)
        var failure: Throwable? = null
        try {
            block()
        } catch (t: Throwable) {
            failure = t
            throw t
        } finally {
            val ids = stored.ids.sorted()
            hook(
                OutsideTrace(
                    step, call, fields, periodIds != idsBefore, failure?.javaClass?.simpleName,
                    failure?.let(
                        ::outsideFailedIn,
                    ),
                    closed.drop(closedBefore), outside.openEntries.value,
                    ids.associateWith {
                        stored.serverOf(it)
                    },
                    ids.associateWith { stored.displayName(it) }, filesBefore, periodFiles(),
                    indexBefore, stored.indexRecord(time),
                ),
            )
        }
    }

    private fun operate(op: Op): JsonObject {
        val extra = linkedMapOf<String, JsonElement>()
        fun arg(key: String, default: String? = null) = op.args[key] ?: default ?: error("missing argument $key")
        try {
            when (op.name) {
                "appStart" -> {
                    newProcess()
                    started = true
                    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
                    if (op.args["summariesFirst"] == "true") {
                        stored.load(captureDir, migrateLegacy = false)
                        if (onOutside != null) stored.listFoldersByName()
                    }
                    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
                    stored.load(captureDir)
                    if (onOutside != null) stored.listFoldersByName()
                    runCatching { logs.load() }.onFailure {
                        warnings +=
                            "t=$time outside log I/O failed: ${it.javaClass.simpleName}"
                    }
                    outsideWork {
                        outsideCall("load", mapOf("ids" to JsonArray(stored.ids.map(::JsonPrimitive)))) {
                            outside.load(captureDir)
                        }
                    }
                    if (stored.currentId != null || stored.currentServers.isNotEmpty()) {
                        runCatching {
                            stored.state
                            stored.currentServers.keys.forEach(stored::state)
                        }
                    }
                    if (stored.hasUnsaved) extra["save"] = save()
                }

                "captureOn", "captureOff" -> {
                    check(started)
                    val on = op.name == "captureOn"
                    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
                    val state = runState()
                    runSession.setRunning(on, state)
                    traceRun("setRunning", state, mapOf("value" to JsonPrimitive(on)))
                    outsideWork {
                        outsideCall("setRunning", mapOf("value" to JsonPrimitive(on))) { outside.setRunning(on) }
                    }
                    running = on
                    if (!on) extra["flush"] = flush()
                }

                "serviceStop" -> outsideWork { outsideCall("serviceStop") { outside.serviceStop() } }

                "scriptStart" -> {
                    val battle = arg("battle", "true") == "true"
                    val server = arg("server", "KR")
                    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureAutoStart.kt
                    discardRun()
                    outsideWork {
                        outsideCall(
                            "scriptStart",
                            mapOf(
                                "battle" to JsonPrimitive(battle),
                                "server" to JsonPrimitive(server),
                            ),
                        ) { outside.scriptStart(battle, server) }
                    }
                    if (battle && arg("startRun", "true") == "true") startRun(server)
                }

                "startRunSession" -> {
                    val server = arg("server", "KR")
                    if (arg("once", "false") != "true" || (!sessionStarted && stored.state(server) != null)) {
                        startSession(server)
                        sessionStarted = true
                    }
                }

                "scriptEnd" -> {
                    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
                    outsideCall("scriptEnd") { outside.scriptEnd() }
                    val state = runState()
                    runSession.stopCollection(state)
                    traceRun("stopCollection", state)
                }

                "finishRun" -> {
                    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
                    outsideCall("scriptEnd") { outside.scriptEnd() }
                    val id = runSession.accountId
                    val name = id?.let { stored.displayName(it) ?: "#$it" }
                    val state = runState()
                    val gains = runSession.finish(state)
                    val timesRan = arg("timesRan", "1").toInt()
                    traceRun("finish", state, mapOf("timesRan" to JsonPrimitive(timesRan)), gains = gains)
                    val withCount = gains?.withRunCount(timesRan)
                    extra["gains"] = withCount?.let { json.encodeToJsonElement(RunGains.serializer(), it) } ?: JsonNull
                    extra["entryAccountId"] = JsonPrimitive(id.takeIf { gains != null })
                    extra["entryAccountName"] = JsonPrimitive(name.takeIf { gains != null })
                }

                "discardRun" -> discardRun()

                "deleteAccount" -> {
                    val id = arg("id")
                    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
                    pending.remove(id)
                    outsideCall("delete", mapOf("id" to JsonPrimitive(id))) { outside.delete(id) }
                    stored.delete(id)
                }

                "deleteAll" -> {
                    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
                    pending.clear()
                    outsideCall("clear") { outside.clear() }
                    stored.clear()
                }

                "deleteOutsideEntry" -> {
                    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
                    val id = arg("id")
                    outsideWork { outsideCall("deleteEntry", textWithUnits("id", id)) { outside.deleteEntry(id) } }
                    runCatching { logs.delete(id) }
                }

                "clearOutsideEntries" -> {
                    outsideWork { outsideCall("clear") { outside.clear() } }
                    runCatching { logs.clear() }
                }

                "rename" -> {
                    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
                    val id = arg("id")
                    stored.rename(id, arg("name"))
                    outsideCall("publish") { outside.publish() }
                    scheduleSave(id)
                }

                "save" -> extra["written"] = save(op.args["id"])

                "flush" -> extra["written"] = flush()

                "tick" -> Unit

                "stashFile" -> stash[arg("slot")] = File(root, arg("path")).readBytes()

                "unstashFile" -> File(root, arg("path")).writeBytes(stash.getValue(arg("slot")))

                else -> error("unknown op ${op.name}")
            }
        } catch (t: Throwable) {
            extra["failure"] = JsonPrimitive(t.javaClass.simpleName)
        }
        return stepRecord(op.name, op.args.mapValues { JsonPrimitive(it.value) } + extra)
    }

    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
    private fun discardRun() {
        outsideCall("scriptEnd") { outside.scriptEnd() }
        runSession.discard()
        traceRun("discard", null)
    }

    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
    private fun startRun(server: String) {
        outsideWork {
            outsideCall("scriptStart", mapOf("battle" to JsonPrimitive(true), "server" to JsonPrimitive(server))) {
                outside.scriptStart(battle = true, server = server)
            }
        }
        startSession(server)
    }

    private fun startSession(server: String) {
        val state = stored.state(server)
        val currentId = stored.currentId(server)
        runSession.start(running, state, currentId, server)
        traceRun(
            "start",
            state,
            mapOf(
                "running" to JsonPrimitive(running),
                "currentId" to JsonPrimitive(currentId),
                "server" to JsonPrimitive(server),
            ),
        )
    }

    private fun traceRun(
        call: String,
        state: AccountState?,
        fields: Map<String, JsonElement> = emptyMap(),
        gains: RunGains? = null,
        delivered: Boolean = false,
        battle: CapturedBattle? = null,
    ) {
        val hook = onRun ?: return
        val step = currentStep ?: return
        hook(
            RunTrace(
                step, call, state, fields, runSession.accountId, runSession.expectedServer, gains, delivered, battle,
                stored.indexRecord(
                    time,
                ),
            ),
        )
    }

    // app/src/main/java/io/github/fate_grand_automata/capture/CaptureTracker.kt
    private fun respond(step: Respond): JsonObject {
        val target = step.target
        val extra = linkedMapOf<String, JsonElement>()
        extra["path"] = JsonPrimitive(CaptureNames.path(target))
        extra["server"] = JsonPrimitive(CaptureNames.server(target))
        try {
            if (CaptureNames.isAccountPath(target) || CaptureNames.server(target) == null) {
                extra["skipped"] = JsonPrimitive("notGameResponse")
                return stepRecord("response", extra)
            }
            val parsed = parser.parse(target, step.payload, step.encoding)
            if (parsed == null) {
                extra["skipped"] = JsonPrimitive("notParsed")
                return stepRecord("response", extra)
            }
            val body = parsed.view
            extra["replacesAccount"] = JsonPrimitive(parsed.replacesAccount)
            val previousCurrent = stored.currentId
            val previousServers = stored.currentServers
            val now = time
            val tracing = onRoster != null && CaptureNames.path(target) in ROSTER_PATHS
            val diagnosticFile = File(captureDir, "diagnostics/friend-fields.json")
            val diagnosticBefore = if (tracing) {
                diagnosticFile.takeIf {
                    it.isFile
                }?.readBytes()?.also { diagnosticFile.delete() }
            } else {
                null
            }
            stored.recordFriendFields(target, body, now)
            val diagnostic = if (tracing) diagnosticFile.takeIf { it.isFile }?.readBytes() else null
            if (tracing && diagnostic == null && diagnosticBefore != null) diagnosticFile.writeBytes(diagnosticBefore)
            stored.recordSupportListShape(target, body, now)
            val rosterId = stored.friendTarget(target, body)
            fun friendsFile() = rosterId?.let {
                File(captureDir, "accounts/$it/friends.json")
            }?.takeIf { it.isFile }?.readBytes()
            fun rosterEntry() = rosterId?.let { id -> stored.accounts(now).firstOrNull { it.id == id } }
            val countBefore = if (tracing) rosterEntry()?.friendCount else null
            val friendsBefore = if (tracing) friendsFile() else null
            val rosterChanged = rosterId != null && stored.applyFriends(rosterId, target, body, now)
            if (tracing) {
                val after = rosterEntry()
                onRoster!!.invoke(
                    RosterTrace(
                        step, body, parsed.replacesAccount, rosterId, countBefore, friendsBefore, rosterChanged,
                        friendsFile(), after?.friendCount, after?.friendUpdatedAt, diagnostic,
                    ),
                )
            }
            extra["friendTarget"] = JsonPrimitive(rosterId)
            extra["rosterChanged"] = JsonPrimitive(rosterChanged)
            if (rosterId != null) {
                val entry = stored.accounts(now).firstOrNull { it.id == rosterId }
                extra["roster"] = buildJsonObject {
                    put("friendCount", entry?.friendCount)
                    put("friendUpdatedAt", entry?.friendUpdatedAt)
                }
            }
            if (rosterId != null &&
                (rosterChanged || stored.isUnsaved(rosterId) || stored.currentServers != previousServers)
            ) {
                scheduleSave(rosterId)
            }
            val ownId = AccountRouting.bodyUserId(target, body)
            val routedId = ownId ?: CaptureNames.server(target)?.let(stored::currentId)
            var merged = false
            var mergedPrevious: AccountState? = null
            val indexBefore = if (onMerge != null) stored.indexRecord(time) else null
            val response = stored.apply(target, body, now, loadPrevious = !parsed.replacesAccount) {
                merged = true
                mergedPrevious = it
                AccountState.applyParsed(it, target, parsed, now)
            }
            if (merged && onMerge != null) {
                val next = response?.next
                onMerge.invoke(
                    MergeTrace(
                        step, checkNotNull(routedId), !parsed.replacesAccount, mergedPrevious, next,
                        when {
                            response == null -> "mergeFailure"
                            next == null -> "noState"
                            next === response.previous -> "unchanged"
                            else -> "changed"
                        },
                        next != null && next.rawLoginResponse !== response.previous?.rawLoginResponse,
                        response?.id,
                        checkNotNull(indexBefore),
                        stored.indexRecord(time),
                    ),
                )
            }
            if (response == null) {
                extra["apply"] = JsonPrimitive("mergeFailure")
                return stepRecord("response", extra)
            }
            extra["routedId"] = JsonPrimitive(response.id)
            extra["apply"] = JsonPrimitive(
                when {
                    response.next == null -> "noState"
                    response.next === response.previous -> "unchanged"
                    else -> "changed"
                },
            )
            extra["newLogin"] =
                JsonPrimitive(
                    response.next != null && response.next.rawLoginResponse !== response.previous?.rawLoginResponse,
                )
            runSession.collect(target, body, response.previous, response.next, response.id)
            val delivers = CaptureNames.path(target) == "battle/result" && runSession.collectingFor(response.id) &&
                (runSession.expectedServer == null || CaptureNames.server(target) == runSession.expectedServer)
            val battle = if (delivers) CapturedBattle.parse(body, response.previous) else null
            if (delivers) extra["capturedBattle"] = JsonPrimitive(battle.toString())
            traceRun(
                "collect",
                null,
                mapOf(
                    "routedId" to JsonPrimitive(response.id),
                    "server" to JsonPrimitive(CaptureNames.server(target)),
                ),
                delivered = delivers,
                battle = battle,
            )
            outsideWork {
                outsideCall(
                    "collect",
                    mapOf(
                        "path" to JsonPrimitive(CaptureNames.path(target)),
                        "server" to JsonPrimitive(CaptureNames.server(target)),
                        "id" to JsonPrimitive(response.id),
                    ),
                ) { outside.collect(target, response) }
            }
            if (response.next !== response.previous || stored.currentId != previousCurrent ||
                stored.currentServers != previousServers ||
                stored.isUnsaved(response.id)
            ) {
                scheduleSave(response.id)
            }
            extra["summary"] = stored.summary(response.id, now)?.let(::summaryJson) ?: JsonNull
            extra["displayName"] = JsonPrimitive(stored.displayName(response.id))
            extra["gameName"] = JsonPrimitive(
                (
                    (
                        stored.stateOf(
                            response.id,
                        )?.tables?.get(
                            "userGame",
                        )?.firstOrNull() as? JsonObject
                        )?.get("name") as? JsonPrimitive
                    )?.contentOrNull,
            )
        } catch (t: Throwable) {
            val reason =
                if (t is RustCaptureOutOfMemory) CaptureDropReason.OutOfMemory else CaptureDropReason.HandlerFailure
            extra["dropped"] = JsonPrimitive("$reason ${t.javaClass.simpleName}")
        }
        return stepRecord("response", extra)
    }

    private fun summaryJson(summary: AccountSummary): JsonElement =
        json.encodeToJsonElement(AccountSummary.serializer(), summary)

    private fun stepRecord(kind: String, fields: Map<String, JsonElement>): JsonObject = buildJsonObject {
        put("op", kind)
        put("t", time)
        fields.forEach { (key, value) -> put(key, value) }
        put("current", stored.currentId)
        put("currentServers", JsonObject(stored.currentServers.toSortedMap().mapValues { JsonPrimitive(it.value) }))
        put(
            "resident",
            buildJsonArray {
                stored.ids.sorted().filter { stored.residentState(it) != null }.forEach { add(JsonPrimitive(it)) }
            },
        )
        put(
            "unsaved",
            buildJsonArray {
                stored.ids.sorted().filter(stored::isUnsaved).forEach { add(JsonPrimitive(it)) }
            },
        )
        put("pendingSaves", buildJsonArray { pending.keys.sorted().forEach { add(JsonPrimitive(it)) } })
        put(
            "outsideOpen",
            json.encodeToJsonElement(
                kotlinx.serialization.builtins.ListSerializer(OutsideLogEntry.serializer()),
                outside.openEntries.value.sortedWith(entryOrder),
            ),
        )
        put(
            "outsideClosed",
            json.encodeToJsonElement(
                kotlinx.serialization.builtins.ListSerializer(OutsideLogEntry.serializer()),
                closed.sortedWith(entryOrder),
            ),
        )
        closed.clear()
        put(
            "files",
            buildJsonObject {
                fileBytes().forEach { (path, content) ->
                    put(
                        path,
                        buildJsonObject {
                            put("sha256", sha256(content))
                            put("len", content.size)
                        },
                    )
                }
            },
        )
    }

    private fun fileBytes(): Map<String, ByteArray> {
        val out = sortedMapOf<String, ByteArray>()
        root.walkTopDown().filter { it.isFile }.forEach {
            out[it.relativeTo(root).invariantSeparatorsPath] =
                it.readBytes()
        }
        return out
    }

    private fun fileFull(content: ByteArray): JsonObject = buildJsonObject {
        put("sha256", sha256(content))
        put("len", content.size)
        val text = String(content, Charsets.UTF_8)
        if (text.toByteArray(Charsets.UTF_8).contentEquals(content)) {
            put("utf8", text)
        } else {
            put("base64", java.util.Base64.getEncoder().encodeToString(content))
        }
    }

    private fun sha256(content: ByteArray) = MessageDigest.getInstance("SHA-256").digest(content).joinToString("") {
        "%02x".format(it)
    }

    private companion object {
        val ROSTER_PATHS = setOf("friend/top", "follower/list", "battle/result")
    }
}
