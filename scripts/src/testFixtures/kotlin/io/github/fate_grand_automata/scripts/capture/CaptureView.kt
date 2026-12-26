package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

object CaptureView {
    const val WHOLE = "$"

    const val DEFAULT = "*"

    private val OWN_TABLES = listOf(
        "userGame",
        "userItem",
        "userSvt",
        "userSvtCollection",
        "userQuest",
        "userEquip",
        "userEvent",
        "userCommandCode",
    )

    private val ROUTING = listOf("replaced", "updated", "deleted").flatMap { section ->
        OWN_TABLES.map { "cache.$section.$it" }
    }

    private val SETUP_QUEST = listOf("userQuest", "battle", "userBattle").map { "cache.updated.$it" }

    private val RESULT_UPDATED = listOf(
        "userGame",
        "tblUserGame",
        "userSvtCollection",
        "userQuest",
        "battle",
        "userBattle",
    )
        .map { "cache.updated.$it" }

    private val RESULT_SUCCESS = listOf(
        "resultDropInfos",
        "phaseClearQp",
        "firstClearRewardQp",
        "oldUserGame",
        "oldUserSvtCollection",
        "oldUserSvt",
        "myDeck.svts",
    ).map { "response[0].success.$it" }

    val TABLE: Map<String, List<String>> = linkedMapOf(
        DEFAULT to ROUTING,
        "follower/list" to listOf(WHOLE),
        "battle/setup" to (ROUTING + SETUP_QUEST).distinct(),
        "battle/result" to (ROUTING + "cache.updated.userFollower" + RESULT_UPDATED + RESULT_SUCCESS).distinct(),
    )

    fun cut(path: String, body: JsonObject, table: Map<String, List<String>> = TABLE): JsonObject {
        val paths = table[path] ?: table.getValue(DEFAULT)
        if (WHOLE in paths) return body
        return cut(body, Node.of(paths)) as JsonObject
    }

    private class Node {
        var whole = false
        var first: Node? = null
        val children = LinkedHashMap<String, Node>()

        companion object {
            fun of(paths: List<String>): Node {
                val root = Node()
                for (path in paths) {
                    var node = root
                    for (segment in path.split('.')) {
                        val first = segment.endsWith("[0]")
                        node = node.children.getOrPut(segment.removeSuffix("[0]")) { Node() }
                        if (first) node = node.first ?: Node().also { node.first = it }
                    }
                    node.whole = true
                }
                return root
            }
        }
    }

    private fun cut(value: JsonElement, node: Node): JsonElement {
        if (node.whole) return value
        val first = node.first
        return when {
            first != null && value is JsonArray -> JsonArray(listOfNotNull(value.firstOrNull()?.let { cut(it, first) }))

            first == null && value is JsonObject -> JsonObject(
                LinkedHashMap<String, JsonElement>().also { out ->
                    for ((key, inner) in value) node.children[key]?.let { out[key] = cut(inner, it) }
                },
            )

            value is JsonPrimitive -> value

            else -> JsonNull
        }
    }
}
