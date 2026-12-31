package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

fun FriendRoster.Companion.hasFollowerInfo(body: JsonObject): Boolean {
    val followers =
        ((body["cache"] as? JsonObject)?.get("updated") as? JsonObject)?.get("userFollower") as? JsonArray
            ?: return false
    return followers.any { f ->
        ((f as? JsonObject)?.get("followerInfo") as? JsonArray).orEmpty().any { info ->
            (info as? JsonObject)?.long("type") == 1L
        }
    }
}

fun FriendRoster.Companion.update(
    previous: FriendRoster?,
    path: String,
    body: JsonObject,
    now: Long,
    allowNew: Boolean = true,
): FriendRoster? = runCatching {
    when (path) {
        "friend/top" -> fromFriendTop(body, now) ?: previous
        "follower/list", "battle/result" -> previous?.let { mergeFollowers(it, body, allowNew) }
        else -> previous
    }
}.getOrDefault(previous)

fun FriendRoster.Companion.fromFriendTop(body: JsonObject, now: Long = 0): FriendRoster? {
    val cache = body["cache"] as? JsonObject ?: return null
    val rows = (cache["updated"] as? JsonObject)?.get("otherUserGame") as? JsonArray ?: return null
    val requests = ((cache["replaced"] as? JsonObject)?.get("tblFriend") as? JsonArray).orEmpty()
        .mapNotNull { it as? JsonObject }
        .filter { it.long("status") in setOf(1L, 2L) }
        .flatMap { listOfNotNull(it.string("userId"), it.string("friendId")) }.toSet() // #907
    if (rows.isNotEmpty() && rows.none { ((it as? JsonObject)?.string("userId")) != null }) return null
    val friends = rows.mapNotNull { it as? JsonObject }.mapNotNull { row ->
        val id = row.string("userId") ?: return@mapNotNull null
        if (id in requests) return@mapNotNull null
        val all = row.slotObjects("userSvtLeaderHash") + row.slotObjects("eventUserSvtLeaderHash")
        val grand = row.grands()
        val placed = all.filter { it.hasLeaderClass() }.mapNotNull(::slot)
        val unplaced = all.firstNotNullOfOrNull { leader ->
            if ("supportDeckId" in leader || "classId" in leader) null else slot(leader)
        }
        Friend(
            userId = id,
            name = row.string("userName").orEmpty(),
            lv = row.long("userLv")?.toInt() ?: 0,
            friendCode = row.string("friendCode")?.takeIf { it.isNotBlank() },
            mainDeckIds = row.longs("mainSupportDeckIds"),
            eventDeckIds = row.longs("eventSupportDeckIds"),
            lastLogin = all.maxOfOrNull { it.long("updatedAt") ?: 0L }?.coerceAtLeast(0) ?: 0,
            slots = (placed + listOfNotNull(unplaced)).distinctBy { it.deckId to it.classId },
            grandSlots = grand.slots,
            grandKnown = grand.known,
            boardScores = row.boards(),
        )
    }.associateBy { it.userId }
    return FriendRoster(cache.long("serverTime") ?: now, friends)
}

fun FriendRoster.Companion.mergeFollowers(
    roster: FriendRoster,
    body: JsonObject,
    allowNew: Boolean = true,
): FriendRoster {
    val cache = body["cache"] as? JsonObject ?: return roster
    val followers = (cache["updated"] as? JsonObject)?.get("userFollower") as? JsonArray ?: return roster
    val infos = followers.mapNotNull { it as? JsonObject }
        .flatMap { (it["followerInfo"] as? JsonArray).orEmpty().mapNotNull { info -> info as? JsonObject } }
        .filter { it.long("type") == 1L }
    if (infos.isEmpty()) return roster
    val friends = roster.friends.toMutableMap()
    for (info in infos) {
        val id = info.string("userId") ?: continue
        if (!allowNew && id !in friends) continue
        var friend = friends[id] ?: Friend(userId = id)
        info.string("userName")?.let { friend = friend.copy(name = it) }
        info.long("userLv")?.let { friend = friend.copy(lv = it.toInt()) }
        info.string("friendCode")?.takeIf { it.isNotBlank() }?.let { friend = friend.copy(friendCode = it) }
        if ("userSvtGrandHash" in info) {
            val grand = info.grands()
            friend = friend.copy(grandSlots = grand.slots, grandKnown = grand.known)
        }
        val boards = info.boards()
        if (boards.isNotEmpty()) {
            friend =
                friend.copy(boardScores = boards.mapIndexed { i, score -> score ?: friend.boardScores.getOrNull(i) })
        }
        val mainObjects = info.slotObjects("userSvtLeaderHash")
        val eventObjects = info.slotObjects("eventUserSvtLeaderHash")
        val mainIds = info.longs("mainSupportDeckIds")
        val eventIds = info.longs("eventSupportDeckIds")
        if (mainIds.isNotEmpty()) friend = friend.copy(mainDeckIds = mainIds)
        if (eventIds.isNotEmpty()) friend = friend.copy(eventDeckIds = eventIds)
        var slots = friend.slots
        var mainFresh = emptyList<FriendSlot>()
        for ((objects, listed) in listOf(mainObjects to mainIds, eventObjects to eventIds)) {
            if (objects.isEmpty()) continue
            val replaced = listed.toMutableSet()
            for (slot in mainFresh) replaced.remove(slot.deckId)
            for (row in objects) {
                if (!row.hasLeaderClass()) row.long("supportDeckId")?.let { replaced.remove(it) }
            }
            val fresh = objects.mapNotNull { row ->
                if (!row.hasLeaderClass()) return@mapNotNull null
                row.long("supportDeckId")?.let { replaced.add(it) }
                slot(row)
            }
            slots = slots.filterNot { it.deckId in replaced } + fresh
            mainFresh = fresh
        }
        friends[id] = friend.copy(
            slots = slots.distinctBy { it.deckId to it.classId },
            lastLogin = maxOf(
                friend.lastLogin,
                (mainObjects + eventObjects).maxOfOrNull { it.long("updatedAt") ?: 0L } ?: 0L,
            ),
        )
    }
    return roster.copy(friends = friends)
}

private fun JsonObject.hasLeaderClass(): Boolean {
    val id = long("classId") ?: return false
    return id in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()
}

private data class Grands(val slots: List<FriendGrandSlot>, val known: Boolean)

private fun JsonObject.grands(): Grands {
    val rows = when (val hash = this["userSvtGrandHash"]) {
        is JsonArray -> hash
        is JsonObject -> hash.values
        else -> return Grands(emptyList(), false)
    }
    val slots = rows.asSequence().mapNotNull {
        val row = it as? JsonObject ?: return@mapNotNull null
        val seat = row.long("grandGraphId") ?: return@mapNotNull null
        if (seat !in 1L..11L && seat !in 10001L..10011L) return@mapNotNull null
        FriendRoster.grandSlot(row)?.takeIf { slot -> slot.svtId > 0 }
    }.distinctBy { it.seatNumber }.toList()
    return Grands(slots, slots.size == rows.size)
}

private fun JsonObject.boards(): List<Int?> {
    val rows = this["userClassBoardInfo"] as? JsonArray ?: return emptyList()
    val scores = MutableList<Int?>(18) { null }
    for (entry in rows) {
        val row = entry as? JsonObject ?: continue
        val id = row.long("classBoardBaseId") ?: continue
        val index = when (id) {
            in 1L..9L -> id.toInt() - 1
            in 10001L..10009L -> id.toInt() - 10001 + 9
            else -> continue
        }
        val ids = row["squareIds"] as? JsonArray ?: continue
        val limit = if (index < 9) 62 else 16
        if (ids.size > limit || ids.any { (it as? JsonPrimitive)?.longOrNull == null }) continue
        scores[index] = maxOf(scores[index] ?: 0, ids.size)
    }
    return scores.takeIf { list -> list.any { it != null } }.orEmpty()
}

private fun JsonObject.slotObjects(key: String): List<JsonObject> = when (val value = this[key]) {
    is JsonArray -> value.mapNotNull { it as? JsonObject }
    is JsonObject -> value.values.mapNotNull { it as? JsonObject }
    else -> emptyList()
}

private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.longOrNull
private fun JsonObject.longs(key: String) =
    (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.longOrNull }
