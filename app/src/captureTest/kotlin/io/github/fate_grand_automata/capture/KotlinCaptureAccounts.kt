package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.capture.CaptureAccounts.Merged
import io.github.fate_grand_automata.capture.CaptureAccounts.RosterChange
import io.github.fate_grand_automata.scripts.capture.AccountRouting
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.FriendRoster
import io.github.fate_grand_automata.scripts.capture.bodyUserId
import io.github.fate_grand_automata.scripts.capture.friendOwner
import io.github.fate_grand_automata.scripts.capture.from
import io.github.fate_grand_automata.scripts.capture.hasFollowerInfo
import io.github.fate_grand_automata.scripts.capture.reduce
import io.github.fate_grand_automata.scripts.capture.update
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File

internal class BodyFacts(private val target: String, private val body: JsonObject) : ResponseFacts {
    override val ownId: String? by lazy(LazyThreadSafetyMode.NONE) { AccountRouting.bodyUserId(target, body) }
    override val friendOwner: String? by lazy(LazyThreadSafetyMode.NONE) { AccountRouting.friendOwner(body) }
    override val hasFollowerInfo: Boolean by lazy(LazyThreadSafetyMode.NONE) { FriendRoster.hasFollowerInfo(body) }
}

// #258, #952
internal fun kotlinAccounts(
    warn: (String) -> Unit = {},
    disk: DiskRunner = DiskRunner.Direct,
    daily: DailySummaryWriter? = null,
) = CaptureAccounts(warn, disk, daily, KotlinStorage())

internal class KotlinStorage : CaptureAccounts.Storage {
    val resident = mutableMapOf<String, AccountState>()
    val memoryRosters = mutableMapOf<String, FriendRoster>()
    override fun open(root: File) = Unit
    override fun adopt(accounts: CaptureAccounts, folder: File): EngineFolder.Listed = with(accounts) {
        val (saved, hadOthers) = readStateChecked(File(folder, STATE_FILE)) ?: error("unreadable")
        check(snapshotId(saved) == folder.name)
        val roster = runCatching {
            disk.run { File(folder, ROSTER_FILE).inputStream().buffered().use(FriendRoster::fromStream) }
        }.getOrNull()
        if (hadOthers) resident[folder.name] = saved
        EngineFolder.Listed(indexed(saved, 0), hadOthers, roster?.friends?.size, roster?.updatedAt ?: 0)
    }

    override fun persist(accounts: CaptureAccounts, root: File, id: String, time: Long): (() -> Unit)? {
        val state = resident[id] ?: return null
        accounts.disk.run { accounts.atomicWriteStream(File(File(root, id), STATE_FILE)) { state.writeTo(it) } }
        return { accounts.writeDailySummary(root, id, state) }
    }

    override fun unsavedRoster(id: String) = memoryRosters[id]
    override fun drop(id: String) {
        resident.remove(id)
        memoryRosters.remove(id)
    }
    override fun clear() {
        resident.clear()
        memoryRosters.clear()
    }
    override fun retain(keep: Set<String>) {
        resident.keys.retainAll(keep)
    }
}

private const val STATE_FILE = "account-state.json"
private const val ROSTER_FILE = "friends.json"
private val CaptureAccounts.resident get() = (storage as KotlinStorage).resident
private val CaptureAccounts.memoryRosters get() = (storage as KotlinStorage).memoryRosters

private fun indexed(state: AccountState, now: Long): EngineIndexed {
    val game = state.tables["userGame"]?.firstOrNull() as? JsonObject
    return EngineIndexed(AccountSummary.from(state, now), (game?.get("name") as? JsonPrimitive)?.contentOrNull)
}

internal data class KotlinResponse(val id: String, val previous: AccountState?, val next: AccountState?)

internal val CaptureAccounts.state: AccountState? get() = currentId?.let(::stateOf)

internal fun CaptureAccounts.state(server: String): AccountState? = currentId(server)?.let(::stateOf)

internal fun CaptureAccounts.readState(id: String): AccountState? = accountDirectory?.let {
    readStateChecked(File(File(it, id), STATE_FILE))?.first
}

private fun CaptureAccounts.readStateChecked(file: File): Pair<AccountState, Boolean>? = runCatching {
    disk.run { readStateFile(file) }
}.onFailure { warn("saved account state is unreadable") }.getOrNull()

private fun readStateFile(file: File): Pair<AccountState, Boolean> =
    file.inputStream().buffered().use(AccountState::fromStreamChecked)

internal fun CaptureAccounts.stateOf(id: String): AccountState? {
    resident[id]?.let { return it }
    if (id !in this) return null
    val loaded = readState(id) ?: return null
    if (isCurrent(id)) resident[id] = loaded
    return loaded
}

internal fun CaptureAccounts.residentState(id: String): AccountState? = resident[id]

private fun CaptureAccounts.writeRoster(id: String, roster: FriendRoster) {
    val root = accountDirectory ?: return run { memoryRosters[id] = roster }
    disk.run { atomicWriteStream(File(File(root, id), ROSTER_FILE)) { roster.writeTo(it) } }
}

internal fun CaptureAccounts.recordFriendFields(target: String, body: JsonObject, now: Long) {
    val root = accountDirectory?.parentFile ?: return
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

internal fun CaptureAccounts.applyFriends(id: String, target: String, body: JsonObject, now: Long): Boolean =
    applyFriends(id, target, BodyFacts(target, body)) { hasRoster, ownId ->
        val previous = if (hasRoster) roster(id) else null
        val next = FriendRoster.update(previous, CaptureNames.path(target), body, now, allowNew = ownId != null)
        if (next == null ||
            next == previous
        ) {
            null
        } else {
            RosterChange(next.friends.size, next.updatedAt) { writeRoster(id, next) }
        }
    }

internal fun CaptureAccounts.friendTarget(target: String, body: JsonObject): String? =
    friendTarget(target, BodyFacts(target, body))

internal fun CaptureAccounts.apply(
    target: String,
    body: JsonObject,
    now: Long,
    loadPrevious: Boolean = true,
    reduce: (AccountState?) -> AccountState? = { AccountState.reduce(it, target, body, now) },
): KotlinResponse? {
    var previous: AccountState? = null
    var next: AccountState? = null
    val id = route(target, BodyFacts(target, body)) { id, ownId, server ->
        previous = if (loadPrevious) stateOf(id) else resident[id]
        next = runCatching { reduce(previous) }
            .onFailure { warn("malformed account response; response dropped") }.getOrElse { return@route null }
        val state = next
        if (state != null && state !== previous) {
            resident[id] = state
            updateIndex(id, indexed(state, now), server.takeIf { ownId != null })
        }
        Merged(next != null, next !== previous)
    } ?: return null
    return KotlinResponse(id, previous, next)
}

internal fun CaptureAccounts.restoreResourceBaseline(id: String, tables: Map<String, String>, time: Long) {
    val summary = summary(id, time) ?: return
    if (summary.lastUpdateTime > time) return
    val state = stateOf(id) ?: return
    val resources = setOf("userGame", "tblUserGame", "userItem") + (tables.keys intersect outsideResourceTables)
    val next = state.withRawTables(
        state.rawTables.filterKeys {
            it !in resources
        } + tables.filterKeys { it in resources },
        time,
    )
    resident[id] = next
    updateIndex(id, indexed(next, time), null)
    trim()
}

private fun CaptureAccounts.writeDailySummary(root: File, id: String, state: AccountState) {
    val writer = daily ?: return
    val file = DailySummaryStore.file(root, id)
    disk.post {
        runCatching { writer.write(file, state) }.onFailure { warn("writing the daily summary failed") }
    }
}

private fun snapshotId(state: AccountState): String? = state.tables["userGame"].orEmpty()
    .mapNotNull { ((it as? JsonObject)?.get("userId") as? JsonPrimitive)?.contentOrNull }
    .distinct().singleOrNull()
