package io.github.fate_grand_automata.scripts.weekly

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

sealed interface FieldEnd {
    data object None : FieldEnd
    data object Turns : FieldEnd
    data class RestLower(val rest: Int) : FieldEnd
    data class Unknown(val cond: String) : FieldEnd
    data object Missing : FieldEnd
}

object FieldAi {
    private val json = Json { ignoreUnknownKeys = true }

    private fun JsonObject.items(key: String): List<JsonObject> =
        (this[key] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    private fun text(o: JsonObject?, key: String) = (o?.get(key) as? JsonPrimitive)?.takeIf {
        it.isString
    }?.content.orEmpty()

    fun stageIds(phaseJson: String): List<Int> = runCatching {
        json.parseToJsonElement(phaseJson).jsonObject.items("stages")
            .flatMap { stage ->
                stage.items("fieldAis").mapNotNull { (it["id"] as? JsonPrimitive)?.intOrNull }
            }.distinct()
    }.getOrDefault(emptyList())

    fun parse(fieldAiJson: String): FieldEnd = try {
        val root = json.parseToJsonElement(fieldAiJson).jsonObject
        val ends = (root.items("mainAis") + root.items("relatedAis")).filter {
            text(it["aiAct"] as? JsonObject, "type") ==
                "battleEnd"
        }
            .map { e ->
                val cond = text(e, "cond")
                val first = (e["vals"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.intOrNull }
                when {
                    cond.startsWith("turn") -> FieldEnd.Turns
                    cond == "countPtRestLower" && first != null -> FieldEnd.RestLower(first)
                    else -> FieldEnd.Unknown(cond)
                }
            }
        combine(ends)
    } catch (e: Exception) {
        FieldEnd.Missing
    }

    fun combine(ends: List<FieldEnd>): FieldEnd {
        val real = ends.filter { it != FieldEnd.None }
        return when {
            real.isEmpty() -> FieldEnd.None
            real.any { it == FieldEnd.Missing } -> FieldEnd.Missing
            real.any { it is FieldEnd.Unknown } -> real.filterIsInstance<FieldEnd.Unknown>().first()
            real.any { it == FieldEnd.Turns } -> FieldEnd.Turns
            else -> FieldEnd.RestLower(real.filterIsInstance<FieldEnd.RestLower>().maxOf { it.rest })
        }
    }
}
