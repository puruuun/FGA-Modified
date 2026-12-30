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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromStream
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

    companion object {
        val OTHER_PLAYER_TABLES = setOf("otherUserGame", "userFollower", "userRecommendFollower")

        private val json = Json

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

        private val tableMapDescriptor = MapSerializer(String.serializer(), JsonElement.serializer()).descriptor

        private val summaryTables = setOf(
            "userGame",
            "userItem",
            "userSvt",
            "userSvtCollection",
            "tblUserGame",
            "userSvtCoin",
            "userLogin",
        )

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

        internal class TextTables(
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

        private class RawElement : KSerializer<String> {
            override val descriptor: SerialDescriptor = JsonElement.serializer().descriptor
            override fun serialize(encoder: Encoder, value: String) = throw UnsupportedOperationException()
            override fun deserialize(decoder: Decoder): String = (decoder as JsonDecoder).decodeJsonElement().toString()
        }

        @OptIn(ExperimentalSerializationApi::class)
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
    }
}
