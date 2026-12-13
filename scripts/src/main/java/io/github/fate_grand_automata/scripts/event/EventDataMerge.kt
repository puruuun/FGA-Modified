package io.github.fate_grand_automata.scripts.event

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

class MergedData(val json: String, val krOnly: Int)

object EventDataMerge {
    private const val DATE_LIMIT = 9_000_000_000L
    private val json = Json { ignoreUnknownKeys = true }

    private fun obj(text: String) = json.parseToJsonElement(text).jsonObject

    private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.longOrNull

    private fun JsonObject.id() = long("id")?.toInt() ?: 0

    private fun JsonObject.items(key: String): List<JsonObject> =
        (this[key] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    private fun shifted(v: Long, by: Long) = if (v in 1 until DATE_LIMIT) v + by else v

    private fun JsonObject.with(vararg pairs: Pair<String, JsonElement>): JsonObject = JsonObject(this + pairs)

    private fun JsonObject.copyFrom(source: JsonObject, vararg keys: String): JsonObject =
        JsonObject(this + keys.mapNotNull { k -> source[k]?.let { k to it } })

    private fun JsonObject.shiftKeys(by: Long, vararg keys: String): JsonObject =
        JsonObject(this + keys.mapNotNull { k -> long(k)?.let { k to JsonPrimitive(shifted(it, by)) } })

    fun startedAt(eventJson: String): Long = obj(eventJson).long("startedAt") ?: 0

    fun shift(krEventJson: String, jpEventJson: String): Long {
        val kr = startedAt(krEventJson)
        val jp = startedAt(jpEventJson)
        return if (kr > 0 && jp > 0) kr - jp else 0
    }

    fun event(krJson: String, jpJson: String): MergedData {
        val kr = obj(krJson)
        val jp = obj(jpJson)
        val by = shift(krJson, jpJson)
        val krMissions = kr.items("missions").associateBy { it.id() }
        val jpIds = jp.items("missions").map { it.id() }.toSet()
        val missions = jp.items("missions").map { m ->
            val k = krMissions[m.id()]
            if (k == null) {
                m.shiftKeys(by, "startedAt", "endedAt", "closedAt").with(
                    "conds" to JsonArray(
                        m.items("conds").map {
                            dateShift(it, by)
                        },
                    ),
                )
            } else {
                m.copyFrom(k, "name", "startedAt", "endedAt", "closedAt").with("conds" to JsonArray(conds(m, k)))
            }
        }
        val head = jp.copyFrom(kr, "name", "startedAt", "endedAt", "finishedAt")
        val merged = head.with("missions" to JsonArray(missions))
        return MergedData(merged.toString(), krMissions.keys.count { it !in jpIds })
    }

    private fun isDate(c: JsonObject) = (c["condType"] as? JsonPrimitive)?.content == "date"

    private fun dateShift(c: JsonObject, by: Long) = if (isDate(c)) c.shiftKeys(by, "targetNum") else c

    private fun conds(jp: JsonObject, kr: JsonObject): List<JsonElement> {
        val krDates = kr.items("conds").filter { isDate(it) }
        val date = krDates.mapNotNull { it.long("targetNum") }.maxOrNull()
        val kept = jp.items("conds").filter { !isDate(it) || date != null }
            .map { if (isDate(it)) it.with("targetNum" to JsonPrimitive(date!!)) else it }
        val needsDate = date != null && kept.none { isDate(it) }
        return kept + if (needsDate) krDates.take(1) else emptyList()
    }

    fun war(krJson: String, jpJson: String, shift: Long): MergedData {
        val kr = obj(krJson)
        val jp = obj(jpJson)
        val krSpots = kr.items("spots").associateBy { it.id() }
        val krQuests = kr.items("spots").flatMap { it.items("quests") }.associateBy { it.id() }
        val jpIds = jp.items("spots").flatMap { it.items("quests") }.map { it.id() }.toSet()
        val spots = jp.items("spots").map { s ->
            val quests = s.items("quests").map { q ->
                val k = krQuests[q.id()]
                if (k ==
                    null
                ) {
                    q.shiftKeys(shift, "openedAt", "closedAt")
                } else {
                    q.copyFrom(k, "name", "openedAt", "closedAt")
                }
            }
            val named = krSpots[s.id()]?.let { s.copyFrom(it, "name") } ?: s
            named.with("quests" to JsonArray(quests))
        }
        val merged = jp.copyFrom(kr, "longName").with("spots" to JsonArray(spots))
        return MergedData(merged.toString(), krQuests.keys.count { it !in jpIds })
    }
}
