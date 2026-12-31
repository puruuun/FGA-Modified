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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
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
    fun writeFor(file: File, state: AccountState, id: String, server: String?, saved: File) = write(file, state)
}

internal class CaptureAccounts(
    internal val warn: (String) -> Unit = {},
    internal val disk: DiskRunner = DiskRunner.Direct,
    internal val daily: DailySummaryWriter? = null,
    @Volatile var storage: Storage,
) {
    internal interface Storage {
        fun open(root: File)
        fun adopt(accounts: CaptureAccounts, folder: File): EngineFolder.Listed?
        fun persist(accounts: CaptureAccounts, root: File, id: String, time: Long): (() -> Unit)?
        fun drop(id: String)
        fun clear()
        fun retain(keep: Set<String>)
        fun unsavedRoster(id: String): FriendRoster? = null
    }

    class NativeStorage(private val engine: CaptureEngine, private val warn: (String) -> Unit) : Storage {
        override fun open(root: File) {
            if (engine.available()) {
                runCatching { engine.open(root) }.onFailure { warn("the capture engine did not open its folder") }
            }
        }

        override fun adopt(accounts: CaptureAccounts, folder: File): EngineFolder.Listed? {
            if (!engine.available()) return null
            return engine.loadAndAdoptFolder(folder.name) as? EngineFolder.Listed ?: error("unreadable")
        }

        override fun persist(accounts: CaptureAccounts, root: File, id: String, time: Long): (() -> Unit)? {
            if (!engine.available()) return null
            if (accounts.readingAnotherDate(id, GameDate.of(time))) accounts.disk.afterPosted {}
            val generation = try {
                engine.saveGeneration(id)
            } catch (_: CaptureEngineStopped) {
                null
            } ?: return null
            return { accounts.writeDailySummary(root, id, File(File(root, id), STATE_FILE), time, engine, generation) }
        }

        override fun drop(id: String) = forget { engine.dropAccount(id) }
        override fun clear() = forget { engine.clearAccounts() }
        override fun retain(keep: Set<String>) {
            if (!engine.available()) return
            try {
                engine.retain(keep)
            } catch (_: CaptureEngineStopped) {
            }
        }

        private inline fun forget(block: () -> Unit) {
            if (!engine.available()) return
            try {
                block()
            } catch (_: CaptureEngineStopped) {
            } catch (failure: Exception) {
                warn("the capture engine failed: ${failure.javaClass.simpleName}")
            }
        }
    }

    @Serializable
    internal data class Metadata(val customName: String? = null, val server: String = "KR")

    @Serializable
    internal data class Stored(
        val userId: String,
        val gameName: String? = null,
        val summary: AccountSummary,
        val friendCount: Int? = null,
        val friendUpdatedAt: Long = 0,
    )

    internal class Entry(var metadata: Metadata, var stored: Stored, var revision: Long = 0)

    private var revisionSeq = 0L
    private fun nextRevision(): Long = ++revisionSeq

    private val index = mutableMapOf<String, Entry>()
    private val dirty = mutableSetOf<String>()
    private val sideDirty = mutableSetOf<String>()
    private val currentByServer = mutableMapOf<String, String>()
    var currentId: String? = null
        private set
    private var directory: File? = null
    internal val accountDirectory get() = directory

    fun currentId(server: String): String? = currentByServer[server]?.takeIf { index[it]?.metadata?.server == server }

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
        storage.open(captureDirectory)
        directory?.listFiles()?.filter { it.isDirectory && safeId(it.name) && it.name !in index }?.forEach { folder ->
            runCatching {
                val metadata = runCatching { Json.decodeFromString<Metadata>(File(folder, "account.json").readText()) }
                    .getOrDefault(Metadata())
                val stored = runCatching { Json.decodeFromString<Stored>(File(folder, SUMMARY_FILE).readText()) }
                    .getOrNull()?.takeIf { it.userId == folder.name }
                if (stored != null) {
                    index[folder.name] = Entry(metadata, stored)
                } else if (migrateLegacy) {
                    adoptFolder(folder, metadata)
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

    private fun adoptFolder(folder: File, metadata: Metadata) {
        val adopted = storage.adopt(this, folder) ?: return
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

    fun roster(id: String): FriendRoster? {
        if (directory == null) return storage.unsavedRoster(id)
        val file = directory?.let { File(File(it, id), ROSTER_FILE) } ?: return null
        return runCatching { disk.run { file.inputStream().buffered().use(FriendRoster::fromStream) } }.getOrNull()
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

    internal class RosterChange(val friendCount: Int, val updatedAt: Long, val write: () -> Unit)

    fun applyFriends(id: String, target: String, parsed: EngineParsed, now: Long, engine: CaptureEngine): Boolean =
        applyFriends(id, target, parsed) { hasRoster, ownId ->
            val reply = engine.roster(
                parsed.handle,
                id,
                hasRoster = hasRoster,
                allowNew = ownId != null,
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

    internal inline fun applyFriends(
        id: String,
        target: String,
        facts: ResponseFacts,
        change: (Boolean, String?) -> RosterChange?,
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
        val next = change(entry.stored.friendCount != null, ownId) ?: return false
        if (id in dirty) save(id)
        next.write()
        entry.stored = entry.stored.copy(friendCount = next.friendCount, friendUpdatedAt = next.updatedAt)
        entry.revision = nextRevision()
        sideDirty += id
        return true
    }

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

    internal class Merged(val hasNext: Boolean, val changed: Boolean)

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
                    updateIndex(id, indexed, server.takeIf { ownId != null })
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

    internal inline fun route(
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

    internal fun updateIndex(id: String, indexed: EngineIndexed, server: String?) {
        dirty += id
        touch(id, Stored(id, indexed.gameName, indexed.summary), server)
    }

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
                updateIndex(id, indexed, null)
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
        storage.drop(id)
        dirty.remove(id)
        sideDirty.remove(id)
        currentByServer.entries.removeAll { it.value == id }
        if (currentId == id) currentId = newestId()
        save()
    }

    fun clear() {
        directory?.let { disk.afterPosted { check(it.deleteRecursively()) } }
        index.clear()
        storage.clear()
        dirty.clear()
        sideDirty.clear()
        currentByServer.clear()
        currentId = null
    }

    fun save(userId: String? = null): List<String> {
        val root = directory ?: return emptyList()
        val written = mutableListOf<String>()
        for (id in (dirty + sideDirty).filter { userId == null || userId == it }) {
            val entry = index[id] ?: continue
            val folder = File(root, id)
            val afterWrite = if (id in dirty) {
                val finish = storage.persist(this, root, id, entry.stored.summary.lastUpdateTime) ?: continue
                written += id
                finish
            } else {
                null
            }
            disk.run {
                writeIfChanged(File(folder, "account.json"), metadataJson.encodeToString(entry.metadata).toByteArray())
                atomicWriteStream(File(folder, SUMMARY_FILE)) {
                    it.write(metadataJson.encodeToString(entry.stored).toByteArray())
                }
            }
            dirty.remove(id)
            sideDirty.remove(id)
            afterWrite?.invoke()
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
        val server = serverOf(id)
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
                    writer.writeFor(file, state, id, server, saved)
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

    internal fun trim() {
        if (directory != null) storage.retain(keep())
    }

    private fun newestId() = index.entries.sortedWith(
        compareByDescending<Map.Entry<String, Entry>> { it.value.stored.summary.lastUpdateTime }.thenBy { it.key },
    ).firstOrNull()?.key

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

    internal fun atomicWriteStream(file: File, write: (OutputStream) -> Unit) {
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
