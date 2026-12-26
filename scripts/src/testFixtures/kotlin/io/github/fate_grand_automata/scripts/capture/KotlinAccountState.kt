package io.github.fate_grand_automata.scripts.capture

import io.github.fate_grand_automata.scripts.capture.AccountState.Companion.OTHER_PLAYER_TABLES
import io.github.fate_grand_automata.scripts.capture.AccountState.Companion.TextTables
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.jsonPrimitive
import java.io.InputStream

class LoginRead(
    val routing: JsonObject,
    val replacesAccount: Boolean,
    val responseText: String?,
    val sections: Sections?,
    val reducer: (previous: AccountState?, now: Long) -> AccountState?,
)

private val loginJson = Json { ignoreUnknownKeys = true }
private fun parseArray(text: String): JsonArray = Json.parseToJsonElement(text) as JsonArray
private val tableMapDescriptor = MapSerializer(String.serializer(), JsonElement.serializer()).descriptor

fun AccountState.Companion.reduce(previous: AccountState?, target: String, body: JsonObject, now: Long): AccountState? {
    val (response, sections) = reduceInputs(body, CaptureNames.classify(target) == CaptureNames.ApiPath.Login)
    return applySections(previous, target, response, sections, now)
}

fun AccountState.Companion.applyParsed(
    previous: AccountState?,
    target: String,
    parsed: ParsedResponse,
    now: Long,
): AccountState? = applySections(previous, target, parsed.responseText, parsed.sections, now)

// docs/design/0027-capture-rust.md
fun AccountState.Companion.reduceInputs(body: JsonObject, withResponse: Boolean): Pair<String?, Sections?> {
    val response = if (withResponse) (body["response"] as? JsonArray)?.toString() else null
    val cache = body["cache"] as? JsonObject ?: return response to null
    val replaced = (cache["replaced"] as? JsonObject).sectionTables()
    val updated = (cache["updated"] as? JsonObject).sectionArrays()
    val deleted = (cache["deleted"] as? JsonObject).sectionArrays()
    val time = cache["serverTime"]?.takeUnless { it == JsonNull }
    return response to Sections(replaced.mapValues { it.value.toString() }, updated, deleted, time)
}

private fun applySections(
    previous: AccountState?,
    target: String,
    response: String?,
    sections: Sections?,
    now: Long,
): AccountState? {
    val kind = CaptureNames.classify(target)
    if (kind == CaptureNames.ApiPath.Account || sections == null) return previous
    return reduceCache(previous, kind, response, sections, now)
}

private fun JsonObject?.sectionTables(): Map<String, JsonArray> =
    this?.entries?.filter { (table, rows) -> rows is JsonArray && table !in OTHER_PLAYER_TABLES }
        ?.associate { it.key to it.value as JsonArray }.orEmpty()

private fun JsonObject?.sectionArrays() = sectionTables()

// #258
@OptIn(ExperimentalSerializationApi::class)
fun AccountState.Companion.readLogin(input: InputStream, target: String): LoginRead {
    val wire = loginJson.decodeFromStream(LoginWire.serializer, LoginShapeGuard(input))
    val kind = CaptureNames.classify(target)
    val cache = wire.cache
    val userGame = cache?.replaced?.get("userGame")?.let(::parseArray)
    val routing = if (cache ==
        null
    ) {
        JsonObject(emptyMap())
    } else {
        JsonObject(
            mapOf(
                "cache" to JsonObject(
                    buildMap {
                        if (userGame != null) put("replaced", JsonObject(mapOf("userGame" to userGame)))
                    },
                ),
            ),
        )
    }
    val sections = if (cache == null) {
        null
    } else {
        Sections(
            cache.replaced.orEmpty(),
            cache.updated.orEmpty(),
            cache.deleted.orEmpty(),
            cache.serverTime?.takeUnless { it == JsonNull },
        )
    }
    val replaces = kind == CaptureNames.ApiPath.Login && cache != null && isLoginSuccess(wire.response) &&
        userGame?.any { it is JsonObject } == true
    val response = wire.response?.toString()
    return LoginRead(routing, replaces, response, sections) { previous, now ->
        applySections(previous, target, response, sections, now)
    }
}

private fun isLoginSuccess(response: JsonArray?) = response?.any {
    val row = it as? JsonObject
    row?.get("nid")?.jsonPrimitive?.contentOrNull == "login" &&
        row["resCode"]?.jsonPrimitive?.contentOrNull == "00"
} == true

private fun reduceCache(
    previous: AccountState?,
    kind: CaptureNames.ApiPath,
    response: String?,
    sections: Sections,
    now: Long,
): AccountState? {
    val responseArray = if (kind == CaptureNames.ApiPath.Login) response?.let(::parseArray) else null
    val login = kind == CaptureNames.ApiPath.Login && isLoginSuccess(responseArray)
    if (login &&
        sections.replaced["userGame"]?.let(::parseArray)?.any { it is JsonObject } != true
    ) {
        return previous
    }
    val base = if (login) {
        AccountState(emptyMap<String, String>(), response!!, snapshotTime = now, lastUpdateTime = now)
    } else {
        previous ?: return null
    }
    val tables = LinkedHashMap(base.rawTables)
    sections.replaced.forEach { (table, rows) -> if (table !in OTHER_PLAYER_TABLES) tables[table] = rows }
    sections.updated.forEach { (table, rows) ->
        if (table in OTHER_PLAYER_TABLES) return@forEach
        val existing = tables[table]
        val current = existing?.let(::parseArray)?.toMutableList() ?: mutableListOf()
        val changed =
            AccountState.mergeUpdatedRows(current, rows) { AccountState.rowKey(table, it) } || existing == null
        if (changed) tables[table] = JsonArray(current).toString()
    }
    sections.deleted.forEach { (table, rows) ->
        if (table in OTHER_PLAYER_TABLES) return@forEach
        val existing = tables[table] ?: return@forEach
        val keys = rows.mapNotNull { AccountState.rowKey(table, it) }.toSet()
        if (keys.isEmpty()) return@forEach
        val rest = parseArray(existing)
        val kept = rest.filterNot { row -> AccountState.rowKey(table, row) in keys }
        if (kept.size != rest.size) tables[table] = JsonArray(kept).toString()
    }
    val time = sections.serverTime ?: base.serverTime
    if (!login && tables == base.rawTables && time == base.serverTime) return base
    return AccountState(tables, base.rawLoginResponse, time, base.snapshotTime, now)
}

// #733
fun AccountState.Companion.mergeUpdatedRows(
    current: MutableList<JsonElement>,
    rows: List<JsonElement>,
    key: (JsonElement) -> List<Pair<String, String>>?,
): Boolean {
    if (rows.isEmpty()) return false
    val firstIndex = HashMap<List<Pair<String, String>>, Int>(maxOf(16, (current.size + rows.size) * 4 / 3 + 1))
    current.forEachIndexed { i, row -> key(row)?.let { firstIndex.putIfAbsent(it, i) } }
    var changed = false
    for (row in rows) {
        val rowKey = key(row) ?: continue
        val index = firstIndex[rowKey]
        if (index == null) {
            firstIndex[rowKey] = current.size
            current += row
            changed = true
        } else if (current[index] != row) {
            current[index] = row
            changed = true
        }
    }
    return changed
}

fun AccountState.Companion.rowKey(table: String, row: JsonElement): List<Pair<String, String>>? {
    val obj = row as? JsonObject ?: return null
    val fields = when (table) {
        "userGame", "tblUserGame", "userLogin" -> listOf("userId")

        "userItem" -> listOf("itemId")

        "userSvtCollection", "userSvtCoin", "userSvtVoicePlayed" -> listOf("svtId")

        "userSvtAppendPassiveSkillLv" -> listOf("userSvtId")

        "userQuest", "userQuestInfo" -> listOf("questId")

        "userEvent" -> listOf("eventId")

        "userCommandCodeCollection" -> listOf("commandCodeId")

        else -> if ("id" in obj) {
            listOf("id")
        } else {
            obj.keys.filter { it.endsWith("Id") && it != "userId" }.sorted()
        }
    }
    if (fields.isEmpty()) return null
    return fields.map { field ->
        field to ((obj[field] as? JsonPrimitive)?.contentOrNull ?: return null)
    }
}

private class ArrayTables : KSerializer<Map<String, JsonArray>> {
    private val inner = TextTables()
    override val descriptor: SerialDescriptor = tableMapDescriptor
    override fun serialize(encoder: Encoder, value: Map<String, JsonArray>) = throw UnsupportedOperationException()
    override fun deserialize(decoder: Decoder): Map<String, JsonArray> =
        inner.deserialize(decoder).mapValues { parseArray(it.value) }
}

private class LoginCache(
    val replaced: Map<String, String>?,
    val updated: Map<String, JsonArray>?,
    val deleted: Map<String, JsonArray>?,
    val serverTime: JsonElement?,
)

@OptIn(ExperimentalSerializationApi::class)
private class LoginWire(val response: JsonArray?, val cache: LoginCache?) {
    companion object {
        val serializer: KSerializer<LoginWire> = object : KSerializer<LoginWire> {
            override val descriptor: SerialDescriptor = buildClassSerialDescriptor("LoginTop") {
                element("response", JsonElement.serializer().descriptor, isOptional = true)
                element("cache", JsonElement.serializer().descriptor, isOptional = true)
            }
            override fun serialize(encoder: Encoder, value: LoginWire) = throw UnsupportedOperationException()
            override fun deserialize(decoder: Decoder): LoginWire {
                var response: JsonArray? = null
                var cache: LoginCache? = null
                val c = decoder.beginStructure(descriptor)
                while (true) {
                    when (c.decodeElementIndex(descriptor)) {
                        CompositeDecoder.DECODE_DONE -> break

                        0 ->
                            response =
                                c.decodeNullableSerializableElement(
                                    descriptor,
                                    0,
                                    JsonElement.serializer(),
                                ) as? JsonArray

                        1 -> cache = c.decodeNullableSerializableElement(descriptor, 1, CacheSerializer)

                        else -> error("Unexpected index")
                    }
                }
                c.endStructure(descriptor)
                return LoginWire(response, cache)
            }
        }
    }
}

@OptIn(ExperimentalSerializationApi::class)
private object CacheSerializer : KSerializer<LoginCache> {
    override val descriptor: SerialDescriptor = buildClassSerialDescriptor("LoginCache") {
        element("replaced", tableMapDescriptor, isOptional = true)
        element("updated", tableMapDescriptor, isOptional = true)
        element("deleted", tableMapDescriptor, isOptional = true)
        element("serverTime", JsonElement.serializer().descriptor, isOptional = true)
    }
    override fun serialize(encoder: Encoder, value: LoginCache) = throw UnsupportedOperationException()
    override fun deserialize(decoder: Decoder): LoginCache {
        var replaced: Map<String, String>? = null
        var updated: Map<String, JsonArray>? = null
        var deleted: Map<String, JsonArray>? = null
        var serverTime: JsonElement? = null
        val c = decoder.beginStructure(descriptor)
        while (true) {
            when (c.decodeElementIndex(descriptor)) {
                CompositeDecoder.DECODE_DONE -> break
                0 -> replaced = c.decodeNullableSerializableElement(descriptor, 0, TextTables())
                1 -> updated = c.decodeNullableSerializableElement(descriptor, 1, ArrayTables())
                2 -> deleted = c.decodeNullableSerializableElement(descriptor, 2, ArrayTables())
                3 -> serverTime = c.decodeNullableSerializableElement(descriptor, 3, JsonElement.serializer())
                else -> error("Unexpected index")
            }
        }
        c.endStructure(descriptor)
        return LoginCache(replaced, updated, deleted, serverTime)
    }
}
