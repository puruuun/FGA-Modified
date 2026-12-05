package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/**
 * The golden file format of a [ParsedResponse], and the contract for the Rust parser of design 0027 (C1-2):
 *
 * ```
 * {"schema":2,"view":{…},"responseText":"…"|null,"sections":null|{"replaced":{"<table>":"<exact table text>",…},
 *  "updated":{"<table>":[…],…},"deleted":{"<table>":[…],…},"serverTime":<json>|null},"replacesAccount":true|false}
 * ```
 *
 * Schema 2: `responseText` is non-null for `login/top` only (schema 1 also carried it for every other path).
 *
 * Compact kotlinx output, keys in this order, maps in the order the parser produced them. `replaced` values are strings
 * because the account state stores that table text verbatim (design 0027, C-5). A refused response is `null`.
 */
object ParsedResponseJson {
    const val SCHEMA = 2

    fun encode(parsed: ParsedResponse?): String {
        parsed ?: return "null"
        val sections = parsed.sections?.let { s ->
            JsonObject(linkedMapOf(
                "replaced" to JsonObject(s.replaced.mapValuesTo(LinkedHashMap()) { JsonPrimitive(it.value) }),
                "updated" to JsonObject(LinkedHashMap<String, JsonElement>(s.updated)),
                "deleted" to JsonObject(LinkedHashMap<String, JsonElement>(s.deleted)),
                "serverTime" to (s.serverTime ?: JsonNull),
            ))
        } ?: JsonNull
        return JsonObject(linkedMapOf(
            "schema" to JsonPrimitive(SCHEMA),
            "view" to parsed.view,
            "responseText" to JsonPrimitive(parsed.responseText),
            "sections" to sections,
            "replacesAccount" to JsonPrimitive(parsed.replacesAccount),
        )).toString()
    }

    /** Throws on anything that [encode] cannot have written. */
    fun decode(text: String): ParsedResponse? {
        val root = Json.parseToJsonElement(text)
        if (root == JsonNull) return null
        root as JsonObject
        require(root.keys.toList() == listOf("schema", "view", "responseText", "sections", "replacesAccount")) { "keys" }
        require((root.getValue("schema") as JsonPrimitive).intOrNull == SCHEMA) { "schema" }
        val view = root.getValue("view") as JsonObject
        val responseText = string(root.getValue("responseText"))
        val sections = when (val value = root.getValue("sections")) {
            JsonNull -> null
            else -> {
                value as JsonObject
                require(value.keys.toList() == listOf("replaced", "updated", "deleted", "serverTime")) { "section keys" }
                AccountState.Sections(
                    replaced = (value.getValue("replaced") as JsonObject).mapValuesTo(LinkedHashMap()) {
                        requireNotNull(string(it.value)) { "replaced ${it.key}" }
                    },
                    updated = arrays(value.getValue("updated")),
                    deleted = arrays(value.getValue("deleted")),
                    serverTime = value.getValue("serverTime").takeUnless { it == JsonNull },
                )
            }
        }
        val replaces = requireNotNull((root.getValue("replacesAccount") as JsonPrimitive).takeUnless { it.isString }?.booleanOrNull)
        return ParsedResponse(view, responseText, sections, replaces)
    }

    private fun string(value: JsonElement): String? = when {
        value == JsonNull -> null
        value is JsonPrimitive && value.isString -> value.content
        else -> throw IllegalArgumentException("not a string")
    }

    private fun arrays(value: JsonElement): Map<String, JsonArray> =
        (value as JsonObject).mapValuesTo(LinkedHashMap()) { it.value as JsonArray }
}
