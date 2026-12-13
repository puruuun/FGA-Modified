package io.github.fate_grand_automata.capture

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.io.File

// native/fga-capture/src/engine/tests.rs, docs/qa/capture-c2.md
class CaptureEngineReplyTest {
    private val folder get() = File(
        System.getProperty("fga.captureC2Engine") ?: error("fga.captureC2Engine is not set"),
    )

    private fun ids(root: JsonElement) =
        root.jsonObject.getValue("effects").jsonArray[0].jsonObject.getValue("publish").jsonArray
            .map { it.jsonObject.getValue("id").jsonPrimitive.content }

    private fun units(text: String) = text.map { it.code }

    @Test fun theRustReplyBytesDecodeToTheUnitsRustHolds() {
        val bytes = File(folder, "reply-strings.json").readBytes()
        val expected = Json.parseToJsonElement(File(folder, "reply-strings-units.json").readText()).jsonArray
            .map { case -> case.jsonArray.map { it.jsonPrimitive.int } }
        val fromText = ids(Json.parseToJsonElement(String(bytes, Charsets.UTF_8)))

        @OptIn(ExperimentalSerializationApi::class)
        val fromStream = ids(bytes.inputStream().use { Json.decodeFromStream<JsonElement>(it) })
        assertEquals(7, expected.size)
        assertEquals(expected, fromText.map(::units))
        assertEquals(expected, fromStream.map(::units))
    }
}
