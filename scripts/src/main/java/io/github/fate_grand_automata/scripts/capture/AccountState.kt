package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.buildClassSerialDescriptor
import kotlinx.serialization.encoding.CompositeDecoder
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.jsonPrimitive
import java.io.InputStream
import java.io.OutputStream
import java.io.Writer

// #258
class AccountState(
    val rawTables: Map<String, String>,
    val rawLoginResponse: String,
    val serverTime: JsonElement? = null,
    val snapshotTime: Long,
    val lastUpdateTime: Long,
) {
    constructor(
        tables: Map<String, JsonArray>,
        loginResponse: JsonArray,
        serverTime: JsonElement? = null,
        snapshotTime: Long,
        lastUpdateTime: Long,
    ) : this(
        tables.mapValues {
            it.value.toString()
        },
        loginResponse.toString(),
        serverTime,
        snapshotTime,
        lastUpdateTime,
    )

    val tables: Map<String, JsonArray> get() = TablesView(rawTables)
    val loginResponse: JsonArray get() = parseArray(rawLoginResponse)

    fun objectCount(table: String): Int? {
        val raw = rawTables[table] ?: return null
        val start = raw.indexOf('[')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escape = false
        var count = 0
        for (i in (start + 1) until raw.length) {
            val c = raw[i]
            if (inString) {
                if (escape) {
                    escape = false
                } else if (c == '\\') {
                    escape = true
                } else if (c == '"') {
                    inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true

                    '{' -> {
                        if (depth == 0) count++
                        depth++
                    }

                    '[' -> depth++

                    '}', ']' -> {
                        if (depth == 0 && c == ']') return count
                        depth--
                    }
                }
            }
        }
        return count
    }

    fun copy(
        tables: Map<String, JsonArray>? = null,
        loginResponse: JsonArray? = null,
        serverTime: JsonElement? = this.serverTime,
        snapshotTime: Long = this.snapshotTime,
        lastUpdateTime: Long = this.lastUpdateTime,
    ) = AccountState(
        tables?.mapValues { it.value.toString() } ?: rawTables,
        loginResponse?.toString() ?: rawLoginResponse,
        serverTime,
        snapshotTime,
        lastUpdateTime,
    )

    fun withRawTables(rawTables: Map<String, String>, lastUpdateTime: Long = this.lastUpdateTime) =
        AccountState(rawTables, rawLoginResponse, serverTime, snapshotTime, lastUpdateTime)

    override fun equals(other: Any?) = other is AccountState && rawTables == other.rawTables &&
        rawLoginResponse == other.rawLoginResponse && serverTime == other.serverTime &&
        snapshotTime == other.snapshotTime && lastUpdateTime == other.lastUpdateTime

    override fun hashCode() = listOf(rawTables, rawLoginResponse, serverTime, snapshotTime, lastUpdateTime).hashCode()

    override fun toString() =
        "AccountState(tables=${rawTables.keys}, snapshotTime=$snapshotTime, lastUpdateTime=$lastUpdateTime)"

    fun writeTo(out: Writer) {
        out.write("{\"tables\":{")
        var first = true
        for ((name, rows) in rawTables) {
            if (!first) out.write(",")
            first = false
            out.write(JsonPrimitive(name).toString())
            out.write(":")
            out.write(rows)
        }
        out.write("},\"loginResponse\":")
        out.write(rawLoginResponse)
        serverTime?.let {
            out.write(",\"serverTime\":")
            out.write(it.toString())
        }
        out.write(",\"snapshotTime\":$snapshotTime,\"lastUpdateTime\":$lastUpdateTime}")
    }

    fun writeTo(out: OutputStream) {
        val writer = out.bufferedWriter(Charsets.UTF_8)
        writeTo(writer)
        writer.flush()
    }

    fun toJson(): String = java.io.StringWriter().also { writeTo(it) }.toString()

    private class TablesView(private val raw: Map<String, String>) : AbstractMap<String, JsonArray>() {
        override val size get() = raw.size
        override fun containsKey(key: String) = raw.containsKey(key)
        override fun get(key: String): JsonArray? = raw[key]?.let(::parseArray)
        override val keys: Set<String> get() = raw.keys
        override val entries: Set<Map.Entry<String, JsonArray>>
            get() = object : AbstractSet<Map.Entry<String, JsonArray>>() {
                override val size get() = raw.size
                override fun iterator() = raw.entries.asSequence()
                    .map<Map.Entry<String, String>, Map.Entry<String, JsonArray>> {
                        java.util.AbstractMap.SimpleImmutableEntry(it.key, parseArray(it.value))
                    }
                    .iterator()
            }
    }

    class Sections(
        val replaced: Map<String, String> = emptyMap(),
        val updated: Map<String, JsonArray> = emptyMap(),
        val deleted: Map<String, JsonArray> = emptyMap(),
        val serverTime: JsonElement? = null,
    )

    class LoginRead(
        val routing: JsonObject,
        val replacesAccount: Boolean,
        val responseText: String?,
        val sections: Sections?,
        val reducer: (previous: AccountState?, now: Long) -> AccountState?,
    )

    companion object {
        val OTHER_PLAYER_TABLES = setOf("otherUserGame", "userFollower", "userRecommendFollower")

        private val json = Json

        private val loginJson = Json { ignoreUnknownKeys = true }

        private fun parseArray(text: String): JsonArray = json.parseToJsonElement(text) as JsonArray

        fun readSummaryTables(input: InputStream): AccountState = read(StateSerializer(summaryOnly = true), input)

        fun fromJson(value: String): AccountState = read(StateSerializer(), value)

        @OptIn(ExperimentalSerializationApi::class)
        fun fromStream(input: InputStream): AccountState = read(StateSerializer(), input)

        @OptIn(ExperimentalSerializationApi::class)
        fun fromStreamChecked(input: InputStream): Pair<AccountState, Boolean> {
            val serializer = StateSerializer()
            val state = read(serializer, input)
            return state to serializer.droppedOtherTables
        }

        private fun read(serializer: StateSerializer, value: String): AccountState =
            json.decodeFromString(serializer, value)

        @OptIn(ExperimentalSerializationApi::class)
        private fun read(serializer: StateSerializer, input: InputStream): AccountState =
            json.decodeFromStream(serializer, input)

        fun reduce(previous: AccountState?, target: String, body: JsonObject, now: Long): AccountState? {
            val (response, sections) = reduceInputs(body, CaptureNames.classify(target) == CaptureNames.ApiPath.Login)
            return applySections(previous, target, response, sections, now)
        }

        fun applyParsed(previous: AccountState?, target: String, parsed: ParsedResponse, now: Long): AccountState? =
            applySections(previous, target, parsed.responseText, parsed.sections, now)

        // docs/design/0027-capture-rust.md
        internal fun reduceInputs(body: JsonObject, withResponse: Boolean): Pair<String?, Sections?> {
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
        fun readLogin(input: InputStream, target: String): LoginRead {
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
                val changed = mergeUpdatedRows(current, rows) { rowKey(table, it) } || existing == null
                if (changed) tables[table] = JsonArray(current).toString()
            }
            sections.deleted.forEach { (table, rows) ->
                if (table in OTHER_PLAYER_TABLES) return@forEach
                val existing = tables[table] ?: return@forEach
                val keys = rows.mapNotNull { rowKey(table, it) }.toSet()
                if (keys.isEmpty()) return@forEach
                val rest = parseArray(existing)
                val kept = rest.filterNot { row -> rowKey(table, row) in keys }
                if (kept.size != rest.size) tables[table] = JsonArray(kept).toString()
            }
            val time = sections.serverTime ?: base.serverTime
            if (!login && tables == base.rawTables && time == base.serverTime) return base
            return AccountState(tables, base.rawLoginResponse, time, base.snapshotTime, now)
        }

        // #733
        internal fun mergeUpdatedRows(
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

        fun rowKey(table: String, row: JsonElement): List<Pair<String, String>>? {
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

        private val tableMapDescriptor = MapSerializer(String.serializer(), JsonElement.serializer()).descriptor

        private val summaryTables = setOf("userGame", "userItem", "userSvt", "userSvtCollection")

        private object DiscardRows : KSerializer<Unit> {
            override val descriptor = ListSerializer(JsonElement.serializer()).descriptor
            override fun serialize(encoder: Encoder, value: Unit) = throw UnsupportedOperationException()
            override fun deserialize(decoder: Decoder) {
                val rows = decoder.beginStructure(descriptor)
                while (true) {
                    val index = rows.decodeElementIndex(descriptor)
                    if (index == CompositeDecoder.DECODE_DONE) break
                    rows.decodeSerializableElement(descriptor, index, JsonElement.serializer())
                }
                rows.endStructure(descriptor)
            }
        }

        private class TextTables(
            private val onDropped: () -> Unit = {
            },
            private val strict: Boolean = false,
            private val summaryOnly: Boolean = false,
        ) : KSerializer<Map<String, String>> {
            override val descriptor: SerialDescriptor = tableMapDescriptor
            override fun serialize(encoder: Encoder, value: Map<String, String>) = throw UnsupportedOperationException()
            override fun deserialize(decoder: Decoder): Map<String, String> {
                val out = LinkedHashMap<String, String?>()
                val c = decoder.beginStructure(descriptor)
                while (true) {
                    val keyIndex = c.decodeElementIndex(descriptor)
                    if (keyIndex == CompositeDecoder.DECODE_DONE) break
                    val key = c.decodeSerializableElement(descriptor, keyIndex, String.serializer())
                    val valueIndex = c.decodeElementIndex(descriptor)
                    if (key in OTHER_PLAYER_TABLES || (summaryOnly && key !in summaryTables)) {
                        c.decodeSerializableElement(descriptor, valueIndex, DiscardRows)
                        onDropped()
                        continue
                    }
                    val element = c.decodeSerializableElement(descriptor, valueIndex, JsonElement.serializer())
                    if (element is JsonArray) {
                        out[key] = element.toString()
                    } else {
                        check(!strict) { "table $key is not an array" }
                        out[key] = null
                    }
                }
                c.endStructure(descriptor)
                return out.filterValues { it != null }.mapValues { it.value!! }
            }
        }

        private class ArrayTables : KSerializer<Map<String, JsonArray>> {
            private val inner = TextTables()
            override val descriptor: SerialDescriptor = tableMapDescriptor
            override fun serialize(encoder: Encoder, value: Map<String, JsonArray>) =
                throw UnsupportedOperationException()
            override fun deserialize(decoder: Decoder): Map<String, JsonArray> =
                inner.deserialize(decoder).mapValues { parseArray(it.value) }
        }

        private class RawElement : KSerializer<String> {
            override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor
            override fun serialize(encoder: Encoder, value: String) = throw UnsupportedOperationException()
            override fun deserialize(decoder: Decoder): String = (decoder as JsonDecoder).decodeJsonElement().toString()
        }

        private class StateSerializer(private val summaryOnly: Boolean = false) : KSerializer<AccountState> {
            var droppedOtherTables = false
                private set
            override val descriptor: SerialDescriptor = buildClassSerialDescriptor("AccountState") {
                element("tables", tableMapDescriptor)
                element("loginResponse", JsonElement.serializer().descriptor)
                element("serverTime", JsonElement.serializer().descriptor, isOptional = true)
                element("snapshotTime", Long.serializer().descriptor)
                element("lastUpdateTime", Long.serializer().descriptor)
            }
            override fun serialize(encoder: Encoder, value: AccountState) = throw UnsupportedOperationException()
            override fun deserialize(decoder: Decoder): AccountState {
                var tables: Map<String, String>? = null
                var login: String? = null
                var serverTime: JsonElement? = null
                var snapshot: Long? = null
                var updated: Long? = null
                val c = decoder.beginStructure(descriptor)
                while (true) {
                    when (val index = c.decodeElementIndex(descriptor)) {
                        CompositeDecoder.DECODE_DONE -> break

                        0 ->
                            tables =
                                c.decodeSerializableElement(
                                    descriptor,
                                    0,
                                    TextTables({
                                        droppedOtherTables = true
                                    }, strict = true, summaryOnly = summaryOnly),
                                )

                        1 -> login = c.decodeSerializableElement(descriptor, 1, RawElement())

                        2 -> serverTime = c.decodeNullableSerializableElement(descriptor, 2, JsonElement.serializer())

                        3 -> snapshot = c.decodeLongElement(descriptor, 3)

                        4 -> updated = c.decodeLongElement(descriptor, 4)

                        else -> error("Unexpected index $index")
                    }
                }
                c.endStructure(descriptor)
                checkNotNull(login) { "loginResponse missing" }
                return AccountState(
                    checkNotNull(tables) { "tables missing" },
                    login,
                    serverTime,
                    checkNotNull(snapshot) {
                        "snapshotTime missing"
                    },
                    checkNotNull(updated) { "lastUpdateTime missing" },
                )
            }
        }

        private class LoginCache(
            val replaced: Map<String, String>?,
            val updated: Map<String, JsonArray>?,
            val deleted: Map<String, JsonArray>?,
            val serverTime: JsonElement?,
        )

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
    }
}
