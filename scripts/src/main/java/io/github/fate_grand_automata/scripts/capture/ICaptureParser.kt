package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.JsonObject

/**
 * Decodes and parses one captured game response (design 0027, C1-1). The Kotlin implementation is
 * [KotlinCaptureParser]; step C1-3 adds a Rust one behind the same interface.
 */
interface ICaptureParser {
    /**
     * Null means "record nothing": the payload could not be decoded or is not a JSON object. An [Error] such as
     * [OutOfMemoryError] is not caught here, so the caller's guard still counts it as a dropped response.
     * [ParsedResponse.responseText] is set for `login/top` only.
     */
    fun parse(target: String, payload: ByteArray, contentEncoding: String?): ParsedResponse?
}

/**
 * One parsed response.
 *
 * @property view what the capture consumers read instead of the whole body; see [CaptureView].
 * @property responseText the `response` array as text, for `login/top` only; null for every other path, and for a
 * login body that has no `response` array. The account merge reads the response only for a login, and a
 * game-data body can carry tens of MB of it (design 0027, C1-2a).
 * @property sections the cache sections for [AccountState.applyParsed], or null when the body has no `cache` object.
 * @property replacesAccount true for a successful login with its own userGame, which does not depend on the previous
 * account state.
 */
class ParsedResponse(
    val view: JsonObject,
    val responseText: String?,
    val sections: AccountState.Sections?,
    val replacesAccount: Boolean,
) {
    override fun equals(other: Any?): Boolean = other is ParsedResponse && view == other.view &&
        responseText == other.responseText && replacesAccount == other.replacesAccount &&
        sameSections(sections, other.sections)

    override fun hashCode(): Int = listOf(view, responseText, sections?.replaced, replacesAccount).hashCode()

    override fun toString(): String = "ParsedResponse(view=${view.keys}, sections=${sections?.replaced?.keys}, " +
        "replacesAccount=$replacesAccount)"

    private companion object {
        fun sameSections(a: AccountState.Sections?, b: AccountState.Sections?): Boolean =
            if (a == null || b == null) a === b
            else a.replaced == b.replaced && a.updated == b.updated && a.deleted == b.deleted && a.serverTime == b.serverTime
    }
}
