package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

object LoginGrant {
    fun friendPoints(responseText: String): Long = breakdown(responseText)?.total ?: 0

    fun breakdown(responseText: String, at: Long = 0): LoginBreakdown? {
        val array = runCatching { Json.parseToJsonElement(responseText) as? JsonArray }.getOrNull() ?: return null
        val success = array.firstNotNullOfOrNull { row ->
            val obj = row as? JsonObject ?: return@firstNotNullOfOrNull null
            if (text(obj["nid"]) == "login" && text(obj["resCode"]) == "00") obj["success"] as? JsonObject else null
        } ?: return null
        return LoginBreakdown(
            at = at,
            friend = amount(success["addFriendPoint"]),
            follow = amount(success["addFollowFriendPoint"]),
            recommend = amount(success["addRecommendSupportFriendPoint"]),
            normal = top(success["topAddFriendPointSvt"]),
            event = top(success["topAddFriendPointSvtEQ"]),
            grand = top(success["topAddFriendPointSvtGrand"]),
        )
    }

    private fun plain(element: JsonElement?): Long? = (element as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    private fun amount(element: JsonElement?) = plain(element)?.coerceAtLeast(0) ?: 0

    private fun top(element: JsonElement?): LoginTopServant? {
        val obj = element as? JsonObject ?: return null
        val svtId = plain(obj["svtId"]) ?: return null
        val points = plain(obj["friendPoint"]) ?: return null
        return if (svtId > 0 && points > 0) LoginTopServant(svtId, points) else null
    }

    private fun text(element: JsonElement?) = (element as? JsonPrimitive)?.contentOrNull
}
