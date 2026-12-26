package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

class Sections(
    val replaced: Map<String, String> = emptyMap(),
    val updated: Map<String, JsonArray> = emptyMap(),
    val deleted: Map<String, JsonArray> = emptyMap(),
    val serverTime: JsonElement? = null,
)

interface ICaptureParser {
    fun parse(target: String, payload: ByteArray, contentEncoding: String?): ParsedResponse?
}

class ParsedResponse(
    val view: JsonObject,
    val responseText: String?,
    val sections: Sections?,
    val replacesAccount: Boolean,
) {
    override fun equals(other: Any?): Boolean = other is ParsedResponse && view == other.view &&
        responseText == other.responseText && replacesAccount == other.replacesAccount &&
        sameSections(sections, other.sections)

    override fun hashCode(): Int = listOf(view, responseText, sections?.replaced, replacesAccount).hashCode()

    override fun toString(): String = "ParsedResponse(view=${view.keys}, sections=${sections?.replaced?.keys}, " +
        "replacesAccount=$replacesAccount)"

    private companion object {
        fun sameSections(a: Sections?, b: Sections?): Boolean = if (a == null || b == null) {
            a === b
        } else {
            a.replaced == b.replaced && a.updated == b.updated && a.deleted == b.deleted &&
                a.serverTime == b.serverTime
        }
    }
}
