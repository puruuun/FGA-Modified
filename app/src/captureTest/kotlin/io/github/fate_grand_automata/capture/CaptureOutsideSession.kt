package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountDelta
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.ChangeSource
import io.github.fate_grand_automata.scripts.capture.LoginBreakdown
import io.github.fate_grand_automata.scripts.capture.LoginGrant
import io.github.fate_grand_automata.scripts.capture.OutsidePeriod
import io.github.fate_grand_automata.scripts.capture.add
import io.github.fate_grand_automata.scripts.capture.between
import io.github.fate_grand_automata.scripts.capture.gameDay
import io.github.fate_grand_automata.scripts.capture.of
import io.github.fate_grand_automata.scripts.capture.withLogin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import java.io.File
import java.util.UUID

@Serializable(with = RawTableSerializer::class)
@JvmInline
internal value class RawTable(val json: String)

@OptIn(ExperimentalSerializationApi::class)
internal object RawTableSerializer : KSerializer<RawTable> {
    override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor
    override fun deserialize(decoder: Decoder) = RawTable((decoder as JsonDecoder).decodeJsonElement().toString())
    override fun serialize(encoder: Encoder, value: RawTable) =
        (encoder as JsonEncoder).encodeJsonElement(JsonUnquotedLiteral(value.json))
}

internal val outsideResourceTables =
    setOf("userGame", "tblUserGame", "userItem", "userSvt", "userSvtStorage", "userCommandCode")

@OptIn(ExperimentalSerializationApi::class)
internal class CaptureOutsideSession(
    private val accounts: CaptureAccounts,
    private val write: (OutsideLogEntry) -> Unit,
    private val now: () -> Long = { System.currentTimeMillis() / 1000 },
    private val warn: () -> Unit = {},
    private val periodId: () -> String = { UUID.randomUUID().toString() },
    private val publishEntries: (List<OutsideLogEntry>) -> Unit = {},
) {
    @Serializable
    private data class Pending(
        val id: String,
        val period: OutsidePeriod,
        val resourceBaseline: Map<String, RawTable> = emptyMap(),
        val baselineTime: Long = 0,
    )

    private val periods = mutableMapOf<String, Pending>()
    private val _openEntries = MutableStateFlow<List<OutsideLogEntry>>(emptyList())
    val openEntries = _openEntries.asStateFlow()

    fun publish() {
        _openEntries.value = periods.values.filterNot { it.period.isEmpty }.map { pending ->
            val period = pending.period
            OutsideLogEntry(
                pending.id,
                period.accountId,
                accounts.displayName(period.accountId) ?: "#${period.accountId}",
                period.startedAt * 1000,
                period.endedAt * 1000,
                period,
            )
        }
        publishEntries(_openEntries.value)
    }

    fun deleteEntry(entryId: String) {
        periods.entries.find { it.value.id == entryId }?.key?.let(::delete)
    }
    private var directory: File? = null
    private var running = false
    private var scriptActive = false
    private var scriptMade = false
    private var scriptServer: String? = null

    fun load(captureDirectory: File) {
        directory = File(captureDirectory, "accounts")
        accounts.ids.toList().forEach { id ->
            val file = file(id)!!
            if (file.isFile) {
                runCatching {
                    val saved = file.inputStream().buffered().use {
                        Json.decodeFromStream<Pending>(it)
                    }.let { it.copy(period = it.period.mergeDuplicateSources()) }
                    check(saved.period.accountId == id)
                    periods[id] = saved
                    if (saved.resourceBaseline.isNotEmpty()) {
                        accounts.restoreResourceBaseline(
                            id,
                            saved.resourceBaseline.mapValues {
                                it.value.json
                            },
                            saved.baselineTime,
                        )
                    }
                }.onFailure { warn() }
            }
        }
        publish()
    }

    fun setRunning(value: Boolean) {
        running = value
        if (!value) closeAll()
    }

    fun scriptStart(battle: Boolean = true, server: String = "KR") {
        scriptServer = server
        scriptMade = true
        scriptActive = battle
        if (battle) closeServer(server)
    }
    fun scriptEnd() {
        scriptActive = false
        scriptMade = false
        scriptServer = null
    }
    fun serviceStop() {
        scriptEnd()
        closeAll()
    }

    fun collect(target: String, response: KotlinResponse) {
        if (!running) return
        val server = CaptureNames.server(target) ?: accounts.serverOf(response.id)
        periods.keys.filter { it != response.id && (server == null || accounts.serverOf(it) == server) }
            .toList().forEach(::close)
        val matchesScript = scriptServer == null || server == scriptServer
        if (scriptActive && matchesScript) return
        if (CaptureNames.classify(target) == CaptureNames.ApiPath.Login) {
            periods[response.id]?.let {
                if (gameDay(it.period.startedAt * 1000) != gameDay(now() * 1000)) close(response.id)
            }
            checkpoint(response)
            val state = response.next
            val grant = if (state != null &&
                state.rawLoginResponse !== response.previous?.rawLoginResponse
            ) {
                LoginGrant.friendPoints(state.rawLoginResponse)
            } else {
                0L
            }
            if (grant > 0) {
                record(
                    response,
                    ChangeSource(ChangeSource.Group.Login),
                    AccountDelta(friendPoint = grant),
                    LoginGrant.breakdown(state!!.rawLoginResponse, now()),
                )
            }
            return
        }
        val delta = AccountDelta.between(response.previous, response.next)
        if (delta.isEmpty) {
            checkpoint(response)
            return
        }
        record(response, ChangeSource.of(target).copy(script = scriptMade && matchesScript), delta)
    }

    private fun record(
        response: KotlinResponse,
        source: ChangeSource,
        delta: AccountDelta,
        login: LoginBreakdown? = null,
    ) {
        val time = now()
        val previous = periods[response.id] ?: Pending(periodId(), OutsidePeriod(response.id, time))
        val next = previous.copy(
            period = previous.period.add(source, delta, time).withLogin(login),
            resourceBaseline = response.next!!.rawTables.filterKeys {
                it in outsideResourceTables
            }.mapValues { RawTable(it.value) },
            baselineTime = response.next.lastUpdateTime,
        )
        periods[response.id] = next
        publish()
        persist(response.id)
    }

    private fun checkpoint(response: KotlinResponse) {
        val pending = periods[response.id] ?: return
        val state = response.next ?: return
        periods[response.id] = pending.copy(
            resourceBaseline = state.rawTables.filterKeys {
                it in outsideResourceTables
            }.mapValues { RawTable(it.value) },
            baselineTime = state.lastUpdateTime,
        )
        persist(response.id)
    }

    fun delete(id: String) {
        file(id)?.let { timedWrite("outside-period.json delete") { check(!it.exists() || it.delete()) } }
        periods.remove(id)
        publish()
    }
    fun clear() {
        periods.keys.toList().forEach(::delete)
    }

    private fun persist(id: String) {
        file(id)?.let {
            if (!File(it.parentFile, "account-state.json").isFile) accounts.save(id)
            writeCaptureStream(it) { out -> Json.encodeToStream(periods.getValue(id), out) }
        }
    }

    private fun closeAll() {
        periods.keys.toList().forEach(::close)
    }
    private fun closeServer(server: String) {
        periods.keys.filter { (accounts.serverOf(it) ?: server) == server }.toList().forEach(::close)
    }
    private fun close(id: String) {
        val pending = periods[id] ?: return
        val period = pending.period.copy(endedAt = maxOf(pending.period.endedAt, now()))
        accounts.save(id)
        if (!period.isEmpty) {
            write(
                OutsideLogEntry(
                    pending.id,
                    id,
                    accounts.displayName(id) ?: "#$id",
                    period.startedAt * 1000,
                    period.endedAt * 1000,
                    period,
                ),
            )
        }
        delete(id)
    }

    private fun file(id: String) = directory?.let {
        require(id.matches(Regex("[a-zA-Z0-9_-]+")))
        File(it, "$id/outside-period.json")
    }
}
