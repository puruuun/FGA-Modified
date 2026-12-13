package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

class KotlinCaptureParser(private val viewTable: Map<String, List<String>> = CaptureView.TABLE) : ICaptureParser {
    override fun parse(target: String, payload: ByteArray, contentEncoding: String?): ParsedResponse? = try {
        when (val path = CaptureNames.path(target)) {
            "friend/top" -> {
                // #254
                val view = BodyDecoder.decodeStream(payload, contentEncoding).use { FriendTopStream.parse(it) }
                val (response, sections) = AccountState.reduceInputs(view, withResponse = false)
                ParsedResponse(view, response, sections, replacesAccount = false)
            }

            "login/top" -> {
                // #258
                val read = BodyDecoder.decodeStream(payload, contentEncoding).use { AccountState.readLogin(it, target) }
                ParsedResponse(read.routing, read.responseText, read.sections, read.replacesAccount)
            }

            else -> (
                Json.parseToJsonElement(
                    String(BodyDecoder.decode(payload, contentEncoding), Charsets.UTF_8),
                ) as? JsonObject
                )
                ?.let { body ->
                    val (response, sections) = AccountState.reduceInputs(body, withResponse = false)
                    ParsedResponse(CaptureView.cut(path, body, viewTable), response, sections, replacesAccount = false)
                }
        }
    } catch (_: Exception) {
        null
    }
}
