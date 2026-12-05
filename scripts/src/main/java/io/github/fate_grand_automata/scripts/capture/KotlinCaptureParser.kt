package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** The Kotlin parser: the decode and parse code that `CaptureTracker` ran before design 0027, behind [ICaptureParser]. */
class KotlinCaptureParser(private val viewTable: Map<String, List<String>> = CaptureView.TABLE) : ICaptureParser {
    override fun parse(target: String, payload: ByteArray, contentEncoding: String?): ParsedResponse? = try {
        when (val path = CaptureNames.path(target)) {
            "friend/top" -> {
                // Issue #254: the body is tens of MB decoded, so only the roster slices are ever kept.
                val view = BodyDecoder.decodeStream(payload, contentEncoding).use { FriendTopStream.parse(it) }
                val (response, sections) = AccountState.reduceInputs(view, withResponse = false)
                ParsedResponse(view, response, sections, replacesAccount = false)
            }
            "login/top" -> {
                // Issue #258: the login body is read table by table; no full String or tree exists.
                val read = BodyDecoder.decodeStream(payload, contentEncoding).use { AccountState.readLogin(it, target) }
                ParsedResponse(read.routing, read.responseText, read.sections, read.replacesAccount)
            }
            // The response text is for login/top only, and the tree path never builds it (design 0027, C1-2a).
            else -> (Json.parseToJsonElement(String(BodyDecoder.decode(payload, contentEncoding), Charsets.UTF_8)) as? JsonObject)
                ?.let { body ->
                    val (response, sections) = AccountState.reduceInputs(body, withResponse = false)
                    ParsedResponse(CaptureView.cut(path, body, viewTable), response, sections, replacesAccount = false)
                }
        }
    } catch (_: Exception) {
        null
    }
}
