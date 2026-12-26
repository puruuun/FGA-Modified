package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountRouting
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.FriendRoster
import io.github.fate_grand_automata.scripts.capture.SupportListFilter
import io.github.fate_grand_automata.scripts.capture.SupportListShape
import io.github.fate_grand_automata.scripts.util.replaceFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicBoolean

data class CaptureAccount(
    val id: String,
    val displayName: String,
    val summary: AccountSummary,
    val lastUpdateTime: Long,
    val server: String = "KR",
    // #258
    val friendCount: Int? = null,
    val friendUpdatedAt: Long = 0,
    val revision: Long = 0,
)

internal interface DiskRunner {
    fun <T> run(block: () -> T): T

    fun post(block: () -> Unit) = block()

    fun <T> afterPosted(block: () -> T): T = block()

    object Direct : DiskRunner {
        override fun <T> run(block: () -> T): T = block()
    }
}

internal fun interface DailySummaryWriter {
    fun write(file: File, state: AccountState)
}

internal class BodyFacts(private val target: String, private val body: JsonObject) : ResponseFacts {
    override val ownId: String? by lazy(LazyThreadSafetyMode.NONE) { AccountRouting.bodyUserId(target, body) }
    override val friendOwner: String? by lazy(LazyThreadSafetyMode.NONE) { AccountRouting.friendOwner(body) }
    override val hasFollowerInfo: Boolean by lazy(LazyThreadSafetyMode.NONE) { FriendRoster.hasFollowerInfo(body) }
}

// #258, #952
internal class CaptureAccounts(
    private val warn: (String) -> Unit = {},
    private val disk: DiskRunner = DiskRunner.Direct,
    private val daily: DailySummaryWriter? = null,
) {
    @Volatile var engine: CaptureEngine? = null

    @Serializable
    private data class Metadata(val customName: String? = null, val server: String = "KR")

    @Serializable
    private data class Stored(
        val userId: String,
        val gameName: String? = null,
        val summary: AccountSummary,
        val friendCount: Int? = null,
        val friendUpdatedAt: Long = 0,
    )

    private class Entry(var metadata: Metadata, var stored: Stored, var revision: Long = 0)

    private var revisionSeq = 0L
    private fun nextRevision(): Long = ++revisionSeq

    private val index = mutableMapOf<String, Entry>()
    private val resident = mutableMapOf<String, AccountState>()
    private val dirty = mutableSetOf<String>()
    private val sideDirty = mutableSetOf<String>()
    private val currentByServer = mutableMapOf<String, String>()
    var currentId: String? = null
        private set
    private var directory: File? = null

    val state: AccountState? get() = currentId?.let(::stateOf)

    fun currentId(server: String): String? = currentByServer[server]?.takeIf { index[it]?.metadata?.server == server }

    fun state(server: String): AccountState? = currentId(server)?.let(::stateOf)

    fun serverOf(id: String): String? = index[id]?.metadata?.server
    val currentServers: Map<String, String> get() = currentByServer.toMap()
    fun isUnsaved(id: String): Boolean = id in dirty || id in sideDirty
    fun isDirty(id: String): Boolean = id in dirty
    fun hasStateFile(id: String): Boolean = directory?.let { File(File(it, id), STATE_FILE).isFile } ?: false
    fun isCurrent(id: String): Boolean = id == currentId || id in currentByServer.values

    val ids: Set<String> get() = index.keys
    operator fun contains(id: String) = id in index
    val hasUnsaved get() = dirty.isNotEmpty() || sideDirty.isNotEmpty()
    val hasDirectory get() = directory != null

    data class Response(val id: String, val previous: AccountState?, val next: AccountState?)

    class EngineResponse(val id: String, val changed: Boolean, val periodAccounts: List<String>)

    fun indexView(): EngineIndexView = EngineIndexView(
        index.keys.toList(),
        (listOfNotNull(currentId) + currentByServer.values).distinct(),
        currentByServer.keys.mapNotNull { server -> currentId(server)?.let { server to it } },
    )

    fun keep(): Set<String> = (listOfNotNull(currentId) + currentByServer.values + dirty).toSortedSet()

    fun load(captureDirectory: File, migrateLegacy: Boolean = true) {
        val first = directory == null
        directory = File(captureDirectory, "accounts")
        engine?.let { engine ->
            if (engine.available()) {
                runCatching {
                    engine.open(captureDirectory)
                }.onFailure { warn("the capture engine did not open its folder") }
            }
        }
        directory?.listFiles()?.filter { it.isDirectory && safeId(it.name) && it.name !in index }?.forEach { folder ->
            runCatching {
                val metadata = runCatching { Json.decodeFromString<Metadata>(File(folder, "account.json").readText()) }
                    .getOrDefault(Metadata())
                val stored = runCatching { Json.decodeFromString<Stored>(File(folder, SUMMARY_FILE).readText()) }
                    .getOrNull()?.takeIf { it.userId == folder.name }
                if (stored != null) {
                    index[folder.name] = Entry(metadata, stored)
                } else if (migrateLegacy) {
                    val engine = engine
                    if (engine == null) {
                        migrateFolder(folder, metadata)
                    } else if (engine.available()) {
                        adoptFolder(folder, metadata, engine)
                    }
                }
            }.onFailure { warn("saved account state is unreadable") }
        }
        if (first || currentId == null) {
            currentId =
                runCatching { File(directory, "current").readText().takeIf { it in index } }.getOrNull() ?: newestId()
        }
        for (server in KNOWN_SERVERS) {
            if (first || server !in currentByServer) {
                runCatching { File(directory, "current-$server").readText() }.getOrNull()
                    ?.takeIf { index[it]?.metadata?.server == server }
                    ?.let { currentByServer[server] = it }
            }
        }
        if (migrateLegacy) {
            if (hasUnsaved) runCatching { save() }.onFailure { warn("rewriting a saved account state failed") }
        }
    }

    private fun migrateFolder(folder: File, metadata: Metadata) {
        val (saved, hadOthers) = readStateChecked(File(folder, STATE_FILE)) ?: error("unreadable")
        check(snapshotId(saved) == folder.name)
        val roster = runCatching {
            disk.run { File(folder, ROSTER_FILE).inputStream().buffered().use(FriendRoster::fromStream) }
        }.getOrNull()
        index[folder.name] = Entry(metadata, storedFor(folder.name, saved, 0, roster))
        sideDirty += folder.name
        if (hadOthers) {
            resident[folder.name] = saved
            dirty += folder.name
        }
    }

    private fun adoptFolder(folder: File, metadata: Metadata, engine: CaptureEngine) {
        val adopted = engine.loadAndAdoptFolder(folder.name) as? EngineFolder.Listed ?: error("unreadable")
        index[folder.name] = Entry(
            metadata,
            Stored(
                folder.name,
                adopted.indexed.gameName,
                adopted.indexed.summary,
                adopted.friendCount,
                adopted.friendUpdatedAt,
            ),
        )
        sideDirty += folder.name
        if (adopted.rewrite) dirty += folder.name
    }

    private fun storedFor(id: String, state: AccountState, now: Long, roster: FriendRoster?): Stored {
        val game = state.tables["userGame"]?.firstOrNull() as? JsonObject
        return Stored(
            id,
            (game?.get("name") as? JsonPrimitive)?.contentOrNull,
            AccountSummary.from(state, now),
            roster?.friends?.size,
            roster?.updatedAt ?: 0,
        )
    }

    fun readState(id: String): AccountState? = directory?.let {
        readStateChecked(File(File(it, id), STATE_FILE))?.first
    }

    private fun readStateChecked(file: File): Pair<AccountState, Boolean>? = runCatching {
        disk.run { readStateFile(file) }
    }.onFailure { warn("saved account state is unreadable") }.getOrNull()

    private fun readStateFile(file: File): Pair<AccountState, Boolean> =
        file.inputStream().buffered().use(AccountState::fromStreamChecked)

    fun stateOf(id: String): AccountState? {
        resident[id]?.let { return it }
        if (id !in index) return null
        val loaded = readState(id) ?: return null
        if (isCurrent(id)) resident[id] = loaded
        return loaded
    }

    fun residentState(id: String): AccountState? = resident[id]

    private val memoryRosters = mutableMapOf<String, FriendRoster>()

    fun roster(id: String): FriendRoster? {
        if (directory == null) return memoryRosters[id]
        val file = directory?.let { File(File(it, id), ROSTER_FILE) } ?: return null
        return runCatching { disk.run { file.inputStream().buffered().use(FriendRoster::fromStream) } }.getOrNull()
    }

    private fun writeRoster(id: String, roster: FriendRoster) {
        val root = directory ?: return run { memoryRosters[id] = roster }
        disk.run { atomicWriteStream(File(File(root, id), ROSTER_FILE)) { roster.writeTo(it) } }
    }

    fun recordFriendFields(target: String, body: JsonObject, now: Long) {
        val root = directory?.parentFile ?: return
        val server = CaptureNames.server(target) ?: return
        runCatching {
            val updated = (body["cache"] as? JsonObject)?.get("updated") as? JsonObject ?: return
            val source: String
            val rows: List<JsonObject>
            when (CaptureNames.path(target)) {
                "friend/top" -> {
                    source = "friendTop"
                    rows = (updated["otherUserGame"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                }

                "follower/list", "battle/result" -> {
                    val followers = updated["userFollower"] as? JsonArray ?: return
                    source = "followers"
                    rows = followers.filterIsInstance<JsonObject>().flatMap {
                        (it["followerInfo"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                    }
                }

                else -> return
            }
            fun hash(row: JsonObject, key: String): List<JsonObject> = when (val value = row[key]) {
                is JsonArray -> value.filterIsInstance<JsonObject>()
                is JsonObject -> value.values.filterIsInstance<JsonObject>()
                else -> emptyList()
            }
            fun slots(row: JsonObject) = listOf("userSvtLeaderHash", "eventUserSvtLeaderHash").flatMap { hash(row, it) }
            val grandRows = rows.flatMap { hash(it, "userSvtGrandHash") }
            val grandScript = grandRows.firstOrNull()?.get("script") as? JsonObject
            val bondCounts = grandRows.groupingBy { row ->
                val script = row["script"] as? JsonObject
                (script?.get("equipTarget2SkillChange") as? JsonPrimitive)?.longOrNull?.toString() ?: "none"
            }.eachCount()
            val counts = linkedMapOf("0" to 0, "1" to 0)
            rows.forEach { row ->
                slots(row).forEach { slot ->
                    (slot["grandSvt"] as? JsonPrimitive)?.longOrNull?.toString()?.let { value ->
                        counts[value] = (counts[value] ?: 0) + 1
                    }
                }
            }
            val diagnostic = buildJsonObject {
                put("server", server)
                put("source", source)
                put("time", now)
                putJsonArray("friendFields") { rows.firstOrNull()?.keys?.sorted()?.forEach { add(it) } }
                putJsonArray("slotFields") {
                    rows.firstOrNull()?.let(::slots)?.firstOrNull()?.keys?.sorted()?.forEach { add(it) }
                }
                putJsonArray("grandFields") { grandRows.firstOrNull()?.keys?.sorted()?.forEach { add(it) } }
                putJsonArray("grandScriptKeys") { grandScript?.keys?.sorted()?.forEach { add(it) } }
                putJsonObject("bondEffectValues") {
                    bondCounts.toSortedMap().forEach { (value, count) -> put(value, count) }
                }
                putJsonObject("grandValues") { counts.toSortedMap().forEach { (value, count) -> put(value, count) } }
            }
            disk.run {
                writeCaptureStream(File(root, "diagnostics/friend-fields.json")) {
                    it.write(diagnostic.toString().toByteArray(Charsets.UTF_8))
                }
            }
        }.onFailure { warn("writing friend field diagnostics failed") }
    }

    fun recordFriendFields(target: String, handle: Long, now: Long, engine: CaptureEngine) {
        val server = CaptureNames.server(target) ?: return
        try {
            if (engine.diagnose(handle, server, now) != "ready") return
            if (engine.writeDiagnostic(handle) == "failed") warn("writing friend field diagnostics failed")
        } catch (stopped: CaptureEngineStopped) {
            throw stopped
        } catch (failure: RustCaptureFailure) {
            if (engine.unavailable.value != null) throw failure
            warn("writing friend field diagnostics failed")
        } catch (failure: Exception) {
            warn("writing friend field diagnostics failed")
        }
    }

    // #669
    fun recordSupportListShape(target: String, body: JsonObject, now: Long) {
        if (CaptureNames.path(target) != SupportListFilter.PATH) return
        val root = directory?.parentFile ?: return
        val server = CaptureNames.server(target) ?: return
        runCatching {
            val diagnostic = SupportListShape.build(body, server, now) ?: return
            disk.run {
                writeCaptureStream(File(root, "diagnostics/support-list-shape-${server.lowercase()}.json")) {
                    it.write(diagnostic.toString().toByteArray(Charsets.UTF_8))
                }
            }
        }.onFailure { warn("writing support list shape diagnostics failed") }
    }

    private class RosterChange(val friendCount: Int, val updatedAt: Long, val write: () -> Unit)

    fun applyFriends(id: String, target: String, body: JsonObject, now: Long): Boolean =
        applyFriends(id, target, BodyFacts(target, body)) { entry, ownId ->
            val previous = if (entry.stored.friendCount == null) null else roster(id)
            val next = FriendRoster.update(previous, CaptureNames.path(target), body, now, allowNew = ownId != null)
            if (next == null ||
                next == previous
            ) {
                null
            } else {
                RosterChange(next.friends.size, next.updatedAt) { writeRoster(id, next) }
            }
        }

    fun applyFriends(id: String, target: String, parsed: EngineParsed, now: Long, engine: CaptureEngine): Boolean =
        applyFriends(id, target, parsed) { entry, ownId ->
            val reply = engine.roster(
                parsed.handle,
                id,
                hasRoster = entry.stored.friendCount != null,
                allowNew =
                ownId != null,
                now,
            )
            when ((reply["roster"] as? JsonPrimitive)?.contentOrNull) {
                "noChange" -> null

                "changed" -> RosterChange(
                    (reply["friendCount"] as? JsonPrimitive)?.intOrNull
                        ?: throw RustCaptureFailure("the capture engine's roster reply has no count"),
                    (reply["updatedAt"] as? JsonPrimitive)?.longOrNull
                        ?: throw RustCaptureFailure("the capture engine's roster reply has no time"),
                ) { engine.writeRoster(parsed.handle) }

                "tooLarge" -> throw CaptureEngineTooLarge()

                "outOfMemory" -> throw RustCaptureOutOfMemory()

                else -> throw RustCaptureFailure("the capture engine's roster reply is unknown")
            }
        }

    private inline fun applyFriends(
        id: String,
        target: String,
        facts: ResponseFacts,
        change: (Entry, String?) -> RosterChange?,
    ): Boolean {
        val server = CaptureNames.server(target) ?: return false
        val entry = index[id] ?: return false
        val ownId = facts.ownId
        if (ownId == AccountRouting.CONFLICT) return false
        val path = CaptureNames.path(target)
        val identified = when (path) {
            "friend/top" -> {
                if (facts.friendOwner != id || (ownId != null && ownId != id)) return false
                true
            }

            "follower/list", "battle/result" -> {
                if (ownId != null) {
                    if (ownId != id) return false
                    true
                } else {
                    if (id != currentId(server)) return false
                    false
                }
            }

            else -> return false
        }
        if (identified) {
            if (entry.metadata.server != server) {
                entry.metadata = entry.metadata.copy(server = server)
                entry.revision = nextRevision()
                sideDirty += id
            }
            currentByServer.entries.removeAll { it.key != server && it.value == id }
        }
        if (path != "friend/top" && (entry.stored.friendCount == null || !facts.hasFollowerInfo)) return false
        val next = change(entry, ownId) ?: return false
        if (id in dirty) save(id)
        next.write()
        entry.stored = entry.stored.copy(friendCount = next.friendCount, friendUpdatedAt = next.updatedAt)
        entry.revision = nextRevision()
        sideDirty += id
        return true
    }

    fun friendTarget(target: String, body: JsonObject): String? =
        friendTarget(target, BodyFacts(target, body) as ResponseFacts)

    fun friendTarget(target: String, facts: ResponseFacts): String? {
        val server = CaptureNames.server(target) ?: return null
        return when (CaptureNames.path(target)) {
            "friend/top" -> facts.friendOwner?.takeIf { owner ->
                val own = facts.ownId
                owner in index && (own == null || own == owner)
            }

            "follower/list", "battle/result" -> (facts.ownId ?: currentId(server))
                ?.takeIf { it != AccountRouting.CONFLICT && it in index }

            else -> null
        }
    }

    private class Merged(val hasNext: Boolean, val changed: Boolean)

    fun apply(
        target: String,
        body: JsonObject,
        now: Long,
        loadPrevious: Boolean = true,
        reduce: (AccountState?) -> AccountState? = { AccountState.reduce(it, target, body, now) },
    ): Response? {
        var previous: AccountState? = null
        var next: AccountState? = null
        val id = route(target, BodyFacts(target, body)) { id, ownId, server ->
            previous = if (loadPrevious) stateOf(id) else resident[id]
            next = runCatching { reduce(previous) }
                .onFailure { warn("malformed account response; response dropped") }.getOrElse { return@route null }
            val state = next
            if (state != null && state !== previous) {
                resident[id] = state
                dirty += id
                touch(id, state, now, server.takeIf { ownId != null })
            }
            Merged(next != null, next !== previous)
        } ?: return null
        return Response(id, previous, next)
    }

    fun apply(target: String, parsed: EngineParsed, now: Long, engine: CaptureEngine): EngineResponse? {
        var changed = false
        var periodAccounts = emptyList<String>()
        val id = route(target, parsed) { id, ownId, server ->
            val reply = engine.merge(
                parsed.handle,
                id,
                loadPrevious = !parsed.replacesAccount,
                inIndex = id in index,
                current = isCurrent(id),
                now = now,
            )
            if ((reply["previousUnreadable"] as? JsonPrimitive)?.booleanOrNull ==
                true
            ) {
                warn("saved account state is unreadable")
            }
            periodAccounts = (reply["periodAccounts"] as? JsonArray)?.map { (it as JsonPrimitive).content }
                ?: throw RustCaptureFailure("the capture engine's merge reply has no period accounts")
            when ((reply["result"] as? JsonPrimitive)?.contentOrNull) {
                "malformed", "outOfMemory" -> {
                    warn("malformed account response; response dropped")
                    null
                }

                "tooLarge" -> throw CaptureEngineTooLarge()

                "changed" -> {
                    val indexed =
                        engine.indexed(reply)
                            ?: throw RustCaptureFailure("the capture engine's merge reply has no summary")
                    dirty += id
                    touch(id, Stored(id, indexed.gameName, indexed.summary), server.takeIf { ownId != null })
                    changed = true
                    Merged(hasNext = true, changed = true)
                }

                "unchanged" -> Merged(hasNext = true, changed = false)

                "noState" -> Merged(hasNext = false, changed = false)

                else -> throw RustCaptureFailure("the capture engine's merge reply is unknown")
            }
        } ?: return null
        return EngineResponse(id, changed, periodAccounts)
    }

    private inline fun route(
        target: String,
        facts: ResponseFacts,
        merge: (String, String?, String) -> Merged?,
    ): String? {
        if (CaptureNames.path(target) == "friend/top") return null
        val server = CaptureNames.server(target) ?: return null
        val ownId = facts.ownId
        if (ownId == AccountRouting.CONFLICT) {
            warn("conflicting or invalid account routing; response dropped")
            return null
        }
        val id = ownId ?: currentId(server) ?: return null
        if (!safeId(id)) {
            warn("conflicting or invalid account routing; response dropped")
            return null
        }
        val merged = merge(id, ownId, server) ?: return null
        if (merged.hasNext && ownId != null) {
            val entry = index[id]!!
            if (entry.metadata.server != server) {
                entry.metadata = entry.metadata.copy(server = server)
                entry.revision = nextRevision()
                sideDirty += id
            }
            currentByServer.entries.removeAll { it.key != server && it.value == id }
            if (currentId(server) == null) currentByServer[server] = id
        }
        if (merged.hasNext &&
            (merged.changed || (ownId != null && CaptureNames.classify(target) == CaptureNames.ApiPath.Login))
        ) {
            currentId = id
            currentByServer[server] = id
        }
        trim()
        return id
    }

    private fun touch(id: String, state: AccountState, now: Long, server: String? = null) =
        touch(id, storedFor(id, state, now, null), server)

    private fun touch(id: String, fresh: Stored, server: String?) {
        val old = index[id]
        val keep = old?.stored
        val stored = fresh.copy(friendCount = keep?.friendCount, friendUpdatedAt = keep?.friendUpdatedAt ?: 0)
        val revision = nextRevision()
        if (old == null) {
            index[id] = Entry(Metadata(server = server ?: "KR"), stored, revision)
        } else {
            old.stored = stored
            old.revision = revision
        }
        sideDirty += id
    }

    fun accounts(now: Long): List<CaptureAccount> = index.map { (id, entry) ->
        CaptureAccount(
            id,
            displayName(id)!!,
            entry.stored.summary.atTime(now),
            entry.stored.summary.lastUpdateTime,
            entry.metadata.server,
            entry.stored.friendCount,
            entry.stored.friendUpdatedAt,
            entry.revision,
        )
    }.sortedWith(
        compareByDescending<CaptureAccount> { it.id == currentId }
            .thenByDescending { it.lastUpdateTime }.thenBy { it.id },
    )

    fun summary(id: String, now: Long): AccountSummary? = index[id]?.stored?.summary?.atTime(now)

    fun displayName(id: String): String? = index[id]?.let { entry ->
        entry.metadata.customName ?: entry.stored.gameName?.takeIf { it.isNotBlank() } ?: "#$id"
    }

    fun rename(id: String, name: String) {
        val entry = index[id] ?: return
        entry.metadata = entry.metadata.copy(customName = name.trim().takeIf { it.isNotBlank() })
        entry.revision = nextRevision()
        sideDirty += id
    }

    fun restoreResourceBaseline(id: String, tables: Map<String, String>, time: Long) {
        val entry = index[id] ?: return
        if (entry.stored.summary.lastUpdateTime > time) return
        val state = stateOf(id) ?: return
        val resources = setOf("userGame", "tblUserGame", "userItem") + (tables.keys intersect outsideResourceTables)
        val next = state.withRawTables(
            state.rawTables.filterKeys {
                it !in resources
            } + tables.filterKeys { it in resources },
            time,
        )
        resident[id] = next
        dirty += id
        touch(id, next, time)
        trim()
    }

    fun restoreResourceBaseline(restore: Int, id: String, engine: CaptureEngine) {
        val entry = index[id] ?: return
        val reply = engine.restore(restore, entry.stored.summary.lastUpdateTime, isCurrent(id))
        when (val result = (reply["restore"] as? JsonPrimitive)?.contentOrNull) {
            "notApplied" -> Unit

            "noState" -> if ((reply["previousUnreadable"] as? JsonPrimitive)?.booleanOrNull ==
                true
            ) {
                warn("saved account state is unreadable")
            }

            "restored" -> {
                val indexed =
                    engine.indexed(reply)
                        ?: throw RustCaptureFailure("the capture engine's restore reply has no summary")
                dirty += id
                touch(id, Stored(id, indexed.gameName, indexed.summary), null)
                trim()
            }

            "outOfMemory" -> throw RustCaptureOutOfMemory()

            "tooLarge" -> throw CaptureEngineTooLarge()

            else -> throw RustCaptureFailure("the capture engine could not restore a baseline: $result")
        }
    }

    fun delete(id: String) {
        if (id !in index) return
        directory?.let {
            disk.afterPosted {
                check(File(it, id).deleteRecursively())
                DailySummaryStore.delete(it, id)
            }
        }
        index.remove(id)
        engine?.let { engine -> forget(engine) { engine.dropAccount(id) } } ?: resident.remove(id)
        dirty.remove(id)
        sideDirty.remove(id)
        memoryRosters.remove(id)
        currentByServer.entries.removeAll { it.value == id }
        if (currentId == id) currentId = newestId()
        save()
    }

    fun clear() {
        directory?.let { disk.afterPosted { check(it.deleteRecursively()) } }
        index.clear()
        engine?.let { engine -> forget(engine) { engine.clearAccounts() } } ?: resident.clear()
        dirty.clear()
        sideDirty.clear()
        memoryRosters.clear()
        currentByServer.clear()
        currentId = null
    }

    fun save(userId: String? = null): List<String> {
        val root = directory ?: return emptyList()
        val written = mutableListOf<String>()
        for (id in (dirty + sideDirty).filter { userId == null || userId == it }) {
            val entry = index[id] ?: continue
            val folder = File(root, id)
            var savedState: AccountState? = null
            var savedByEngine: Pair<CaptureEngine, Long>? = null
            if (id in dirty) {
                val engine = engine
                if (engine == null) {
                    val state = resident[id] ?: continue
                    disk.run { atomicWriteStream(File(folder, STATE_FILE)) { state.writeTo(it) } }
                    savedState = state
                } else {
                    if (!engine.available()) continue
                    val time = entry.stored.summary.lastUpdateTime
                    if (readingAnotherDate(id, GameDate.of(time))) disk.afterPosted {}
                    val generation = try {
                        engine.saveGeneration(id)
                    } catch (_: CaptureEngineStopped) {
                        null
                    } ?: continue
                    savedByEngine = engine to generation
                }
                written += id
            }
            disk.run {
                writeIfChanged(File(folder, "account.json"), metadataJson.encodeToString(entry.metadata).toByteArray())
                atomicWriteStream(File(folder, SUMMARY_FILE)) {
                    it.write(metadataJson.encodeToString(entry.stored).toByteArray())
                }
            }
            dirty.remove(id)
            sideDirty.remove(id)
            savedState?.let { writeDailySummary(root, id, it) }
            savedByEngine?.let { (source, generation) ->
                writeDailySummary(
                    root,
                    id,
                    File(folder, STATE_FILE),
                    entry.stored.summary.lastUpdateTime,
                    source,
                    generation,
                )
            }
        }
        disk.run {
            currentId?.let {
                if (it !in
                    dirty
                ) {
                    writeIfChanged(File(root, "current"), it.toByteArray())
                }
            }
                ?: File(root, "current").delete()
            for (server in KNOWN_SERVERS) {
                val id = currentId(server)
                if (id != null) {
                    if (id !in
                        dirty
                    ) {
                        writeIfChanged(File(root, "current-$server"), id.toByteArray())
                    }
                } else {
                    File(root, "current-$server").delete()
                }
            }
        }
        trim()
        return written
    }

    private fun writeDailySummary(root: File, id: String, state: AccountState) {
        val writer = daily ?: return
        val file = DailySummaryStore.file(root, id)
        disk.post {
            runCatching { writer.write(file, state) }.onFailure { warn("writing the daily summary failed") }
        }
    }

    private val summaryReads = HashMap<String, MutableMap<String, Int>>()

    private fun readingAnotherDate(id: String, date: String): Boolean = synchronized(summaryReads) {
        summaryReads[id]?.keys?.any { it != date } == true
    }

    private fun countSummaryRead(id: String, date: String, change: Int) = synchronized(summaryReads) {
        val dates = summaryReads.getOrPut(id) { mutableMapOf() }
        val count = (dates[date] ?: 0) + change
        if (count > 0) dates[date] = count else dates.remove(date)
        if (dates.isEmpty()) summaryReads.remove(id)
    }

    private fun writeDailySummary(
        root: File,
        id: String,
        saved: File,
        time: Long,
        source: CaptureEngine,
        generation: Long,
    ) {
        val writer = daily ?: return
        if (time <= 0) return
        val file = DailySummaryStore.file(root, id)
        val date = GameDate.of(time)
        val released = AtomicBoolean()
        val release = { if (released.compareAndSet(false, true)) countSummaryRead(id, date, -1) }
        countSummaryRead(id, date, 1)
        try {
            disk.post {
                runCatching {
                    val state = try {
                        check(saved.isFile)
                        val resident = try {
                            source.readSummary(id, generation)
                        } catch (_: Exception) {
                            null
                        }
                        resident ?: saved.inputStream().buffered().use(AccountState::readSummaryTables)
                    } finally {
                        release()
                    }
                    writer.write(file, state)
                }.onFailure { warn("writing the daily summary failed") }
            }
        } catch (failure: Throwable) {
            release()
            throw failure
        }
    }

    fun readDailySummary(file: File): List<DailySummaryRow> = disk.afterPosted { DailySummaryStore.rows(file) }

    fun dailySummaryFile(id: String): File? =
        directory?.takeIf { id in index && safeId(id) }?.let { DailySummaryStore.file(it, id) }

    private fun trim() {
        if (directory == null) return
        val engine = engine ?: return run { resident.keys.retainAll { isCurrent(it) || it in dirty } }
        if (!engine.available()) return
        try {
            engine.retain(keep())
        } catch (_: CaptureEngineStopped) {
        }
    }

    private inline fun forget(engine: CaptureEngine, block: () -> Unit) {
        if (!engine.available()) return
        try {
            block()
        } catch (_: CaptureEngineStopped) {
        } catch (failure: Exception) {
            warn("the capture engine failed: ${failure.javaClass.simpleName}")
        }
    }

    private fun newestId() = index.entries.sortedWith(
        compareByDescending<Map.Entry<String, Entry>> { it.value.stored.summary.lastUpdateTime }.thenBy { it.key },
    ).firstOrNull()?.key

    private fun snapshotId(state: AccountState): String? = state.tables["userGame"].orEmpty()
        .mapNotNull { ((it as? JsonObject)?.get("userId") as? JsonPrimitive)?.contentOrNull }
        .distinct().singleOrNull()

    private fun safeId(id: String) = id.matches(Regex("[a-zA-Z0-9_-]+"))

    private fun writeIfChanged(file: File, bytes: ByteArray) {
        val matches = try {
            file.isFile && file.length() == bytes.size.toLong() && DataInputStream(file.inputStream()).use {
                val saved = ByteArray(bytes.size)
                it.readFully(saved)
                saved.contentEquals(bytes) && it.read() == -1
            }
        } catch (_: IOException) {
            false
        }
        if (!matches) atomicWriteStream(file) { it.write(bytes) }
    }

    private fun atomicWriteStream(file: File, write: (OutputStream) -> Unit) {
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.outputStream().buffered().use(write)
        replaceFile(temp, file)
    }

    private companion object {
        const val STATE_FILE = "account-state.json"
        const val ROSTER_FILE = "friends.json"
        const val SUMMARY_FILE = "summary.json"
        val KNOWN_SERVERS = listOf("KR", "JP")
        val metadataJson = Json { encodeDefaults = true }
    }
}
