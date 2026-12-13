package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

// #258
@Serializable
data class OldAccountState(
    val tables: Map<String, JsonArray>,
    val loginResponse: JsonArray,
    val serverTime: JsonElement? = null,
    val snapshotTime: Long,
    val lastUpdateTime: Long,
) {
    fun toJson(): String = Json.encodeToString(this)

    companion object {
        val OTHER_PLAYER_TABLES = setOf("otherUserGame", "userFollower", "userRecommendFollower")

        fun fromJson(value: String): OldAccountState = Json.decodeFromString<OldAccountState>(value).let { state ->
            if (state.tables.keys.any { it in OTHER_PLAYER_TABLES }) {
                state.copy(
                    tables =
                    state.tables - OTHER_PLAYER_TABLES,
                )
            } else {
                state
            }
        }

        fun reduce(previous: OldAccountState?, target: String, body: JsonObject, now: Long): OldAccountState? {
            val kind = CaptureNames.classify(target)
            if (kind == CaptureNames.ApiPath.Account) return previous
            val cache = body["cache"] as? JsonObject ?: return previous
            val response = body["response"] as? JsonArray
            val login = kind == CaptureNames.ApiPath.Login && response?.any {
                val row = it as? JsonObject
                row?.get("nid")?.jsonPrimitive?.contentOrNull == "login" &&
                    row["resCode"]?.jsonPrimitive?.contentOrNull == "00"
            } == true
            val replaced = cache["replaced"] as? JsonObject
            if (login && (replaced?.get("userGame") as? JsonArray)?.any { it is JsonObject } != true) return previous
            val base = if (login) {
                OldAccountState(emptyMap(), response, snapshotTime = now, lastUpdateTime = now)
            } else {
                previous ?: return null
            }
            val tables = base.tables.toMutableMap()
            replaced?.forEach { (table, rows) ->
                if (rows is JsonArray &&
                    table !in OTHER_PLAYER_TABLES
                ) {
                    tables[table] = rows
                }
            }
            (cache["updated"] as? JsonObject)?.forEach { (table, rows) ->
                if (rows is JsonArray && table !in OTHER_PLAYER_TABLES) {
                    val current = tables[table].orEmpty().toMutableList()
                    for (row in rows) {
                        val key = rowKey(table, row) ?: continue
                        val index = current.indexOfFirst { rowKey(table, it) == key }
                        if (index < 0) current += row else current[index] = row
                    }
                    tables[table] = JsonArray(current)
                }
            }
            (cache["deleted"] as? JsonObject)?.forEach { (table, rows) ->
                if (rows is JsonArray && table !in OTHER_PLAYER_TABLES) {
                    val keys = rows.mapNotNull { rowKey(table, it) }.toSet()
                    tables[table]?.let { tables[table] = JsonArray(it.filterNot { row -> rowKey(table, row) in keys }) }
                }
            }
            val time = cache["serverTime"]?.takeUnless { it == JsonNull } ?: base.serverTime
            if (!login && tables == base.tables && time == base.serverTime) return base
            return base.copy(tables = tables, serverTime = time, lastUpdateTime = now)
        }

        fun rowKey(table: String, row: JsonElement): List<Pair<String, String>>? {
            val obj = row as? JsonObject ?: return null
            val fields = when (table) {
                "userGame", "tblUserGame" -> listOf("userId")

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
    }
}
