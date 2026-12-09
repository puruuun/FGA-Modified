package io.github.fate_grand_automata.capture

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class CaptureEngineReplyTest {
    private val reply =
        "{\"schema\":1,\"failure\":null,\"periodIdUsed\":false,\"effects\":[{\"publish\":[{\"id\":\"a\\ud800b\\ude00\"," +
            "\"accountId\":\"7😀\",\"startedAt\":1000,\"endedAt\":2000,\"period\":{\"accountId\":\"7😀\",\"startedAt\":1}}]}]}"

    private fun entry(root: JsonElement) = root.jsonObject.getValue("effects").jsonArray[0].jsonObject.getValue("publish").jsonArray[0].jsonObject

    private fun units(text: String) = text.map { it.code }

    @Test fun aUnitEscapeInAnEngineReplyGivesTheSameLoneSurrogates() {
        val bytes = reply.toByteArray(Charsets.UTF_8)
        val fromText = entry(Json.parseToJsonElement(String(bytes, Charsets.UTF_8)))
        @OptIn(ExperimentalSerializationApi::class)
        val fromStream = entry(bytes.inputStream().use { Json.decodeFromStream<JsonElement>(it) })
        for (decoded in listOf(fromText, fromStream)) {
            assertEquals(listOf(0x61, 0xD800, 0x62, 0xDE00), units(decoded.getValue("id").jsonPrimitive.content))
            assertEquals("7😀", decoded.getValue("accountId").jsonPrimitive.content)
        }
    }
}
