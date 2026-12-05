package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The parts of a game response body that the capture consumers read (design 0027, C1-1, decision 3). Measured by
 * following every call that `CaptureTracker.handleGameResponse` makes with the body:
 *
 * - `CaptureAccounts.friendTarget`, `applyFriends` and `apply` through [AccountRouting.userId] and
 *   [AccountRouting.bodyUserId]: the own-account tables of `cache.replaced`, `cache.updated` and `cache.deleted`, row
 *   by row ([ROUTING]). The account state itself comes from [ParsedResponse.sections], not from the view.
 * - `CaptureAccounts.recordFriendFields`, [FriendRoster.hasFollowerInfo] and [FriendRoster.update] for `follower/list`
 *   and `battle/result`: `cache.updated.userFollower`.
 * - `CaptureAccounts.recordSupportListShape` through [SupportListShape.build] for `follower/list`: every node of the
 *   body (issue #669), so that path keeps its whole body ([WHOLE]; planner decision 3a).
 * - `CaptureRunSession.collect` for `battle/setup`: the first row's `questId` of `cache.updated.userQuest`, `battle`
 *   and `userBattle`.
 * - `CaptureRunSession.collect` through [BattleGains.parse], and [CapturedBattle.parse], for `battle/result`: the
 *   first `response` row's `success` fields listed below, and `cache.updated` `userGame`, `tblUserGame`,
 *   `userSvtCollection`, `userQuest`, `battle` and `userBattle`.
 *
 * `friend/top` and `login/top` are not in [TABLE]: their views are what [FriendTopStream.parse] and
 * [AccountState.readLogin] read from the stream, as before. A table a consumer iterates is kept whole.
 *
 * Syntax: dot-separated object keys; `[0]` after a key keeps only the first element of that array; [WHOLE] keeps the
 * whole body. A path that is missing from the body is left out of the view, and a value of the wrong kind on the way
 * is kept only when it is a primitive (every consumer casts with `as?`, so null and a wrong container read the same).
 */
object CaptureView {
    const val WHOLE = "$"

    /** Key of [TABLE] for every API path that has no entry of its own. */
    const val DEFAULT = "*"

    private val OWN_TABLES = listOf(
        "userGame", "userItem", "userSvt", "userSvtCollection", "userQuest", "userEquip", "userEvent", "userCommandCode",
    )

    private val ROUTING = listOf("replaced", "updated", "deleted").flatMap { section ->
        OWN_TABLES.map { "cache.$section.$it" }
    }

    private val SETUP_QUEST = listOf("userQuest", "battle", "userBattle").map { "cache.updated.$it" }

    private val RESULT_UPDATED = listOf("userGame", "tblUserGame", "userSvtCollection", "userQuest", "battle", "userBattle")
        .map { "cache.updated.$it" }

    private val RESULT_SUCCESS = listOf(
        "resultDropInfos", "phaseClearQp", "firstClearRewardQp", "oldUserGame", "oldUserSvtCollection", "oldUserSvt",
        "myDeck.svts",
    ).map { "response[0].success.$it" }

    /** API path to the paths its consumers read; a path that two consumers read is listed once. */
    val TABLE: Map<String, List<String>> = linkedMapOf(
        DEFAULT to ROUTING,
        "follower/list" to listOf(WHOLE),
        "battle/setup" to (ROUTING + SETUP_QUEST).distinct(),
        "battle/result" to (ROUTING + "cache.updated.userFollower" + RESULT_UPDATED + RESULT_SUCCESS).distinct(),
    )

    /** The view of a fully parsed [body] for API [path]. */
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
            first == null && value is JsonObject -> JsonObject(LinkedHashMap<String, JsonElement>().also { out ->
                for ((key, inner) in value) node.children[key]?.let { out[key] = cut(inner, it) }
            })
            value is JsonPrimitive -> value
            else -> JsonNull
        }
    }
}
