package io.github.fate_grand_automata.scripts.capture

import io.github.fate_grand_automata.scripts.enums.BondCEEffectEnum
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayOutputStream
import java.util.IdentityHashMap
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPOutputStream

data class SupportListCriteria(
    val servantIds: Set<Long> = emptySet(),
    val ceIds: Set<Long> = emptySet(),
    val ceMlb: Boolean = false,
    val maxAscended: Boolean = false,
    val displayedAscensions: Map<Long, Set<Int>> = emptyMap(),
    val skillsMax: List<Boolean> = List(3) { false },
    val appendsMax: List<Boolean> = List(5) { false },
    val minimumNpLevel: Int = 0,
    val classScore62: Boolean = false,
    val servantClassIds: Map<Long, Int> = emptyMap(),
    val friendsOnly: Boolean = false, // #759
    val grandServant: Boolean = false, // #704
    val grandScore16: Boolean = false, // #704
    val bondCeEffect: BondCEEffectEnum = BondCEEffectEnum.Ignore,
    val bothCeSlots: Boolean = false,
    val requiredCeId: Long? = null,
    val grandBondTotalMin: Int = 0, // owner 2026-12-14, docs/design/0033-grand-bond-filter.md
) {
    val hasConditions: Boolean
        get() = servantIds.isNotEmpty() || ceIds.isNotEmpty() || maxAscended || displayedAscensions.isNotEmpty() ||
            skillsMax.any { it } || appendsMax.any { it } || minimumNpLevel > 0 || classScore62 || friendsOnly ||
            grandServant || grandScore16 || bondCeEffect != BondCEEffectEnum.Ignore || bothCeSlots ||
            grandBondTotalMin > 0
}

object DisplayedAscension { // #685
    val STAGES = listOf("s1", "s2", "s3")
    const val LEGACY_FINAL = "s4"
    const val MAX_COSTUMES = 10
    const val MASH_ID = 800100L
    val COSTUMES = (1..5).map { "c$it" }
    val MASH_LOOKS = listOf("c7", "c10")
    val ORDER = STAGES + (1..MAX_COSTUMES).map { "c$it" }

    fun tokensFor(servantId: Long?) = STAGES + COSTUMES + if (servantId == MASH_ID) MASH_LOOKS else emptyList()

    private val TOKEN = Regex("([sc])([1-9][0-9]?)")

    fun battleLook(token: String): Int? {
        val (kind, number) = TOKEN.matchEntire(token)?.destructured ?: return null
        val n = number.toInt()
        return when (kind) {
            "s" -> if (n in 1..3) {
                n
            } else if (token == LEGACY_FINAL) {
                3
            } else {
                null
            }

            else -> if (n in 1..MAX_COSTUMES) 10 + n else null
        }
    }

    fun shownLook(dispLimitCount: Long, limitCount: Long?): Long? = when (dispLimitCount) {
        0L -> when (limitCount) {
            0L -> 1L
            1L, 2L -> 2L
            3L, 4L -> 3L
            else -> null
        }

        4L -> 3L

        else -> dispLimitCount
    }

    fun randomTargetLook(target: Long): Long? = when (target) {
        1L, 2L, 3L -> target
        4L -> 3L
        else -> if (target >= 11L) target else null
    }

    fun canonical(token: String) = if (token == LEGACY_FINAL) "s3" else token

    fun entry(token: String, servant: String) = "$token|$servant"

    fun parse(entry: String): Pair<String, String>? {
        val token = entry.substringBefore('|', "")
        if (battleLook(token) == null) return null
        return token to entry.substring(token.length + 1)
    }
}

data class SupportListCounts(
    val followersBefore: Int,
    val followersAfter: Int,
    val slotsBefore: Int = 0,
    val slotsAfter: Int = 0,
    val placeholderKept: Boolean = false, // #740
    val followsBlanked: Int = 0, // #894
    val bondSkipped: Boolean = false,
)

class SupportListFiltered(val wire: ByteArray, val counts: SupportListCounts)

object SupportListFilter {
    const val PATH = "follower/list"

    const val MAX_WIRE_BYTES = 2 * 1024 * 1024
    const val MAX_DECODED_BYTES = 4 * 1024 * 1024

    private const val GRAND_HASH = "userSvtGrandHash"
    private val LEADER_HASHES = listOf("userSvtLeaderHash", "eventUserSvtLeaderHash")
    private val SLOT_HASHES = LEADER_HASHES + GRAND_HASH
    private val FILTERED_TYPES = setOf(1L, 2L, 5L)
    private const val FOLLOW_TYPE = 5L

    private val FRIEND_TYPES = setOf(1L, 5L) // owner 2026-11-30, #759

    fun apply(wire: ByteArray, contentEncoding: String?, criteria: SupportListCriteria): SupportListFiltered? = try {
        applyUnsafe(wire, contentEncoding, criteria)
    } catch (_: Exception) {
        null
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: StackOverflowError) {
        null
    }

    private fun applyUnsafe(
        wire: ByteArray,
        contentEncoding: String?,
        criteria: SupportListCriteria,
    ): SupportListFiltered? {
        if (!criteria.hasConditions || wire.isEmpty() || wire.size > MAX_WIRE_BYTES) return null
        val encoding = contentEncoding?.trim()?.lowercase().orEmpty()
        if (encoding !in SUPPORTED_ENCODINGS) return null
        val filtered = filter(readList(wire, encoding) ?: return null, criteria) ?: return null
        val out = filtered.first.toString().toByteArray(Charsets.UTF_8)
        if (out.size > MAX_DECODED_BYTES) return null
        val encoded = encode(out, encoding, deflateIsRaw(wire, encoding)) ?: return null
        return SupportListFiltered(encoded, filtered.second)
    }

    private fun readList(wire: ByteArray, encoding: String): JsonObject? {
        val text = String(BodyDecoder.decode(wire, encoding.ifEmpty { null }, MAX_DECODED_BYTES), Charsets.UTF_8)
        if (text.indexOf('�') >= 0 || JsonRisks.found(text)) return null
        return Json.parseToJsonElement(text) as? JsonObject
    }

    internal fun filter(root: JsonObject, requested: SupportListCriteria): Pair<JsonObject, SupportListCounts>? {
        if (!requested.hasConditions) return null
        val cache = root["cache"] as? JsonObject ?: return null
        val updated = cache["updated"] as? JsonObject ?: return null
        val followers = updated["userFollower"] as? JsonArray ?: return null
        val bondSkipped = requested.grandBondTotalMin > 0 && !(listHasBondTotals(followers) ?: return null)
        val criteria = if (bondSkipped) requested.copy(grandBondTotalMin = 0) else requested
        if (!criteria.hasConditions) return null
        var before = 0
        var after = 0
        var slotsBefore = 0
        var slotsAfter = 0
        var changed = false
        var placeholder = false
        var followsBlanked = 0
        var unknownShape = false
        val newFollowers = followers.map { follower ->
            val entry = follower as? JsonObject ?: return@map follower
            val infos = entry["followerInfo"] as? JsonArray ?: return@map follower
            var entryChanged = false
            val kept = ArrayList<Pair<Int, JsonElement>>(infos.size)
            var firstJudged = -1
            var judgedKept = 0
            var leftOut = 0
            for ((index, info) in infos.withIndex()) {
                val candidate = info as? JsonObject
                if (candidate == null) {
                    kept += index to info
                    continue
                }
                before++
                if (!isFilterable(candidate)) {
                    after++
                    kept += index to candidate
                    continue
                }
                val follow = isFollow(candidate)
                if (!follow && firstJudged < 0) firstJudged = index // #740, #894
                val result = reduce(candidate, criteria, excluded = criteria.friendsOnly && !isFriend(candidate))
                if (result == null) {
                    unknownShape = true
                    kept += index to candidate
                    if (!follow) judgedKept++
                    continue
                }
                slotsBefore += result.filledBefore
                if (!result.anyMatch) {
                    if (!follow) {
                        leftOut++
                        continue
                    }
                    val blank = blankFollower(candidate) ?: return null // #894
                    kept += index to blank
                    followsBlanked++
                    if (blank !== candidate) entryChanged = true
                    continue
                }
                after++
                if (!follow) judgedKept++
                slotsAfter += result.filledAfter
                if (result.follower !== candidate) {
                    entryChanged = true
                    changed = true
                }
                kept += index to result.follower
            }
            if (firstJudged >= 0 && judgedKept == 0) {
                val received = infos[firstJudged] as JsonObject
                val blank = blankFollower(received) ?: return null
                kept += firstJudged to blank
                kept.sortBy { it.first }
                placeholder = true
                leftOut--
                if (blank !== received) entryChanged = true
            }
            if (leftOut > 0) entryChanged = true
            if (entryChanged) changed = true
            if (entryChanged) JsonObject(entry + ("followerInfo" to JsonArray(kept.map { it.second }))) else entry
        }
        if (unknownShape || !changed) return null
        val newUpdated = JsonObject(updated + ("userFollower" to JsonArray(newFollowers)))
        val newCache = JsonObject(cache + ("updated" to newUpdated))
        val newRoot = JsonObject(root + ("cache" to newCache))
        if (newRoot == root) return null
        return newRoot to
            SupportListCounts(
                before,
                after,
                slotsBefore,
                slotsAfter,
                placeholderKept = placeholder,
                followsBlanked = followsBlanked,
                bondSkipped = bondSkipped,
            )
    }

    private fun blankFollower(follower: JsonObject): JsonObject? {
        var touched = false
        fun slot(element: JsonElement): JsonElement? {
            val row = element as? JsonObject ?: return null
            val svtId = row.long("svtId") ?: return null
            if (svtId <= 0L) return row
            touched = true
            return blankSlot(row)
        }
        fun empty(element: JsonElement): Boolean? {
            val svtId = (element as? JsonObject)?.long("svtId") ?: return null
            if (svtId > 0L) touched = true
            return svtId <= 0L
        }
        val entries = LinkedHashMap<String, JsonElement>(follower)
        for (key in SLOT_HASHES) {
            val hash = follower[key] ?: continue
            entries[key] = if (key == GRAND_HASH) {
                when (hash) {
                    is JsonArray -> JsonArray(hash.filter { empty(it) ?: return null })
                    is JsonObject -> JsonObject(hash.filter { empty(it.value) ?: return null })
                    else -> return null
                }
            } else {
                when (hash) {
                    is JsonArray -> JsonArray(hash.map { slot(it) ?: return null })
                    is JsonObject -> JsonObject(hash.mapValues { slot(it.value) ?: return null })
                    else -> return null
                }
            }
        }
        return if (touched) JsonObject(entries) else follower
    }

    private fun isFilterable(follower: JsonObject): Boolean {
        val type = follower["type"] as? JsonPrimitive ?: return false
        return !type.isString && type.longOrNull in FILTERED_TYPES
    }

    private fun isFollow(follower: JsonObject) = follower.long("type") == FOLLOW_TYPE

    private fun isFriend(follower: JsonObject) = follower.long("type") in FRIEND_TYPES

    private class Reduced(val follower: JsonObject, val anyMatch: Boolean, val filledBefore: Int, val filledAfter: Int)

    private fun reduce(follower: JsonObject, criteria: SupportListCriteria, excluded: Boolean): Reduced? {
        var readable = false
        var anyMatch = false
        var filledBefore = 0
        var filledAfter = 0
        var failed = false
        val boards = if (criteria.classScore62 && !excluded) classBoards(follower) else Boards.Missing
        if (boards == Boards.Odd) return null
        val grandBoards = if (criteria.grandScore16 && !excluded) grandBoards(follower) else GrandBoards.Missing
        if (grandBoards == GrandBoards.Odd) return null
        val bondTotals = if (criteria.grandBondTotalMin > 0 && !excluded) bondTotals(follower) else BondTotals.Missing

        fun matchOf(slot: JsonElement, grand: Boolean): Boolean? {
            val row = slot as? JsonObject
            val svtId = row?.long("svtId")
            if (row == null || svtId == null) {
                failed = true
                return null
            }
            if (svtId <= 0L) return null
            filledBefore++
            val matches = if (excluded) false else passes(row, grand, criteria, boards, grandBoards, bondTotals)
            if (matches == null) {
                failed = true
                return null
            }
            if (matches) {
                anyMatch = true
                filledAfter++
            }
            return matches
        }

        val keptUserSvtIds = HashSet<Long>()
        var keptSlotWithoutUserSvtId = false

        val rejected = IdentityHashMap<JsonElement, Unit>()

        fun inspectSlot(slot: JsonElement) {
            when (matchOf(slot, grand = false)) {
                true -> {
                    val id = (slot as JsonObject).long("userSvtId")
                    if (id == null) keptSlotWithoutUserSvtId = true else keptUserSvtIds += id
                }

                false -> rejected[slot] = Unit

                null -> Unit
            }
        }

        // #706, #720
        fun keepGrand(entry: JsonElement): Boolean {
            if (matchOf(entry, grand = true) != false) return true
            if (keptUserSvtIds.isNotEmpty() || keptSlotWithoutUserSvtId) {
                val id = (entry as JsonObject).long("userSvtId")
                if (id == null || keptSlotWithoutUserSvtId) {
                    failed = true
                    return true
                }
                if (id in keptUserSvtIds) {
                    filledAfter++
                    return true
                }
            }
            return false
        }

        for (key in LEADER_HASHES) {
            when (val hash = follower[key]) {
                is JsonArray -> hash.forEach(::inspectSlot)
                is JsonObject -> hash.values.forEach(::inspectSlot)
                else -> continue
            }
            readable = true
        }
        val grand = follower[GRAND_HASH]
        val keptGrand = when (grand) {
            is JsonArray -> grand.filter(::keepGrand).takeIf { it.size != grand.size }?.let(::JsonArray)
            is JsonObject -> grand.filterValues(::keepGrand).takeIf { it.size != grand.size }?.let(::JsonObject)
            null -> null
            else -> return null
        }
        if ((!readable && grand == null) || failed) return null
        if (!anyMatch || (rejected.isEmpty() && keptGrand == null)) {
            return Reduced(follower, anyMatch, filledBefore, filledAfter)
        }

        fun render(slot: JsonElement) = if (slot in rejected) blankSlot(slot as JsonObject) else slot

        val entries = LinkedHashMap<String, JsonElement>(follower)
        if (keptGrand != null) entries[GRAND_HASH] = keptGrand
        if (rejected.isNotEmpty()) {
            for (key in LEADER_HASHES) {
                entries[key] = when (val hash = follower[key]) {
                    is JsonArray -> JsonArray(hash.map(::render))
                    is JsonObject -> JsonObject(hash.mapValues { render(it.value) })
                    else -> continue
                }
            }
        }
        return Reduced(JsonObject(entries), true, filledBefore, filledAfter)
    }

    private fun passes(
        row: JsonObject,
        grand: Boolean,
        criteria: SupportListCriteria,
        boards: Boards,
        grandBoards: GrandBoards,
        bondTotals: BondTotals,
    ): Boolean? {
        val svtId = row.long("svtId")
        if (svtId == null || svtId <= 0L) return false
        if (criteria.servantIds.isNotEmpty() && svtId !in criteria.servantIds) return false
        if (criteria.grandServant && !grand) return false
        if (criteria.ceIds.isNotEmpty()) {
            if (!grand && (criteria.bothCeSlots || criteria.bondCeEffect != BondCEEffectEnum.Ignore)) return false
            val ceKeys = if (grand) listOf("equipTarget1", "equipTarget3") else listOf("equipTarget1", "equipTarget2")
            val requiredCe = criteria.requiredCeId
            if (grand && criteria.bothCeSlots && requiredCe != null) {
                if (!requiredCePair(row, criteria, requiredCe).let { it ?: return null }) return false
            } else {
                var matchedSlots = 0
                for (key in ceKeys) {
                    val ce = ceId(row, key)
                    if (ce == UNKNOWN_CE) return null
                    if (ce == null || ce !in criteria.ceIds) continue
                    if (!criteria.ceMlb) {
                        matchedSlots++
                        continue
                    }
                    val limit = (row[key] as JsonObject).long("limitCount") ?: return null
                    if (limit == 4L) matchedSlots++
                }
                val required = if (grand && criteria.bothCeSlots) ceKeys.size else 1
                if (matchedSlots < required) return false
            }
            if (grand && criteria.bondCeEffect != BondCEEffectEnum.Ignore) {
                val shown = bondEffect(row) ?: return null
                if (shown != criteria.bondCeEffect) return false
            }
        }
        if (criteria.maxAscended && (row.long("limitCount") ?: return null) != 4L) return false
        criteria.displayedAscensions[svtId]?.let { accepted ->
            val targets = when (val raw = row["randomLimitCountTargets"]) {
                null, is JsonNull -> null
                is JsonArray -> raw.takeIf { it.isNotEmpty() }?.map { integer(it) ?: return null }
                else -> return null
            }
            if (targets != null) {
                val looks = targets.map { DisplayedAscension.randomTargetLook(it) }
                if (looks.any {
                        it == null || it !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() ||
                            it.toInt() !in accepted
                    }
                ) {
                    return false
                }
            } else {
                val disp = row.long("dispLimitCount") ?: return null
                val shown = DisplayedAscension.shownLook(disp, row.long("limitCount")) ?: return null
                if (shown !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() || shown.toInt() !in accepted) return false
            }
        }
        criteria.skillsMax.forEachIndexed { index, required ->
            if (required && (row.long("skillLv${index + 1}") ?: return null) != 10L) return false
        }
        if (criteria.appendsMax.any { it }) {
            val levels = appendLevels(row) ?: return null
            criteria.appendsMax.forEachIndexed { index, required ->
                if (required && levels[index + 1] != 10L) return false
            }
        }
        if (criteria.minimumNpLevel > 0 &&
            (row.long("treasureDeviceLv") ?: return null) < criteria.minimumNpLevel
        ) {
            return false
        }
        if (criteria.classScore62) {
            val classId = criteria.servantClassIds[svtId] ?: return false
            if (boards !is Boards.Read || boards.full[classId] != true) return false
        }
        if (criteria.grandScore16) {
            if (!grand) return false
            val classId = criteria.servantClassIds[svtId] ?: return false
            val board = grandBoardOf(classId) ?: return false
            if (grandBoards !is GrandBoards.Read ||
                grandBoards.squares[GRAND_BOARD_OFFSET + board] != GRAND_SCORE_SQUARES
            ) {
                return false
            }
        }
        if (criteria.grandBondTotalMin > 0 && grand) {
            val classId = criteria.servantClassIds[svtId] ?: return false
            val board = grandBoardOf(classId) ?: return false
            val totals = (bondTotals as? BondTotals.Read)?.totals.orEmpty()
            val total = GRAND_GROUP_CLASSES.getValue(board).sumOf {
                totals[it.toLong()]?.coerceIn(0L, BOND_TOTAL_CAP)
                    ?: 0L
            }
            if (total < criteria.grandBondTotalMin) return false
        }
        return true
    }

    private fun requiredCePair(row: JsonObject, criteria: SupportListCriteria, requiredCe: Long): Boolean? {
        val first = ceId(row, "equipTarget1")
        val third = ceId(row, "equipTarget3")
        if (first == UNKNOWN_CE || third == UNKNOWN_CE) return null
        fun accepted(key: String, ce: Long?, ids: Set<Long>): Boolean? {
            if (ce == null || ce !in ids) return false
            if (!criteria.ceMlb) return true
            val limit = (row[key] as JsonObject).long("limitCount") ?: return null
            return limit == 4L
        }
        val others = criteria.ceIds - requiredCe
        val required = setOf(requiredCe)
        val firstRequired = accepted("equipTarget1", first, required)
        val thirdRequired = accepted("equipTarget3", third, required)
        val firstOther = accepted("equipTarget1", first, others)
        val thirdOther = accepted("equipTarget3", third, others)
        if (firstRequired == true && thirdOther == true) return true
        if (thirdRequired == true && firstOther == true) return true
        if (listOf(firstRequired, thirdRequired, firstOther, thirdOther).any { it == null }) return null
        return false
    }

    private fun bondEffect(row: JsonObject): BondCEEffectEnum? {
        val ce = ceId(row, "equipTarget2")
        if (ce == UNKNOWN_CE) return null
        if (ce == null || ce <= 0L) return BondCEEffectEnum.Ignore
        val script = when (val value = row["script"]) {
            null, is JsonNull -> return BondCEEffectEnum.Default
            is JsonObject -> value
            else -> return null
        }
        val change = script["equipTarget2SkillChange"] ?: return BondCEEffectEnum.Default
        return if (integer(change) == 1L) BondCEEffectEnum.NP else null
    }

    private const val CLASS_SCORE_SQUARES = 62

    private const val GRAND_SCORE_SQUARES = 16
    private const val GRAND_BOARD_OFFSET = 10000L

    private fun appendLevels(row: JsonObject): Map<Int, Long>? {
        val skills = row["appendPassiveSkill"] as? JsonArray ?: return null
        val levels = HashMap<Int, Long>()
        for (skill in skills) {
            val entry = skill as? JsonObject ?: return null
            val id = entry.long("skillId") ?: return null
            val level = when (val lv = entry["skillLv"]) {
                null, is JsonNull -> 0L
                else -> (lv as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull ?: return null
            }
            levels[FriendRoster.appendSlot(id)] = level
        }
        return levels
    }

    private sealed interface Boards {
        data object Missing : Boards

        data object Odd : Boards

        class Read(val full: Map<Int, Boolean>) : Boards
    }

    private val CLASS_BOARD_BASE_IDS = 1L..9L

    private fun classBoards(follower: JsonObject): Boards {
        val value = follower["userClassBoardInfo"]
        if (value == null || value is JsonNull) return Boards.Missing
        val boards = value as? JsonArray ?: return Boards.Odd
        val full = HashMap<Int, Boolean>()
        for (board in boards) {
            val entry = board as? JsonObject ?: return Boards.Odd
            val base = integer(entry["classBoardBaseId"] ?: return Boards.Odd) ?: return Boards.Odd
            if (base !in CLASS_BOARD_BASE_IDS) continue
            val squares = entry["squareIds"] as? JsonArray ?: return Boards.Odd
            val classes = entry["releasedClassIds"] as? JsonArray ?: return Boards.Odd
            if (squares.any { integer(it) == null }) return Boards.Odd
            for (element in classes) {
                val id = integer(element) ?: return Boards.Odd
                if (id !in 0L..Int.MAX_VALUE.toLong()) return Boards.Odd
                full[id.toInt()] = full[id.toInt()] == true || squares.size == CLASS_SCORE_SQUARES
            }
        }
        return Boards.Read(full)
    }

    private sealed interface GrandBoards {
        data object Missing : GrandBoards

        data object Odd : GrandBoards

        class Read(val squares: Map<Long, Int>) : GrandBoards
    }

    private val GRAND_BOARD_BASE_IDS = 10001L..10009L

    // #704
    private val GRAND_BOARD_OF_CLASS: Map<Int, Int> = (1..7).associateWith { it } +
        listOf(8, 9, 11, 23).associateWith { 8 } + listOf(10, 25, 28, 33, 38, 40).associateWith { 9 }

    fun grandBoardOf(classId: Int): Int? = GRAND_BOARD_OF_CLASS[classId]

    private val GRAND_GROUP_CLASSES: Map<Int, List<Int>> = // owner 2026-12-14, docs/design/0033-grand-bond-filter.md
        GRAND_BOARD_OF_CLASS.entries.groupBy({ it.value }, { it.key })

    private fun grandBoards(follower: JsonObject): GrandBoards {
        val value = follower["userClassBoardInfo"]
        if (value == null || value is JsonNull) return GrandBoards.Missing
        val boards = value as? JsonArray ?: return GrandBoards.Odd
        val squares = HashMap<Long, Int>()
        for (board in boards) {
            val entry = board as? JsonObject ?: return GrandBoards.Odd
            val base = integer(entry["classBoardBaseId"] ?: return GrandBoards.Odd) ?: return GrandBoards.Odd
            if (base in CLASS_BOARD_BASE_IDS) continue
            if (base !in GRAND_BOARD_BASE_IDS) return GrandBoards.Odd
            val ids = entry["squareIds"] as? JsonArray ?: return GrandBoards.Odd
            if (ids.any { integer(it) == null }) return GrandBoards.Odd
            squares[base] = maxOf(squares[base] ?: 0, ids.size)
        }
        return GrandBoards.Read(squares)
    }

    private sealed interface BondTotals {
        data object Missing : BondTotals

        data object Odd : BondTotals

        class Read(val totals: Map<Long, Long>) : BondTotals
    }

    private const val BOND_TOTAL_TYPE = 2L
    private const val BOND_TOTAL_CAP = Int.MAX_VALUE.toLong()

    private fun bondTotals(follower: JsonObject): BondTotals {
        val value = follower["followerClassStatistics"]
        if (value == null || value is JsonNull) return BondTotals.Missing
        val rows = value as? JsonArray ?: return BondTotals.Odd
        val totals = HashMap<Long, Long>()
        for (row in rows) {
            val entry = row as? JsonObject ?: return BondTotals.Odd
            val classId = integer(entry["classId"] ?: return BondTotals.Odd) ?: return BondTotals.Odd
            val type = integer(entry["type"] ?: return BondTotals.Odd) ?: return BondTotals.Odd
            val total = integer(entry["typeVal"] ?: return BondTotals.Odd) ?: return BondTotals.Odd
            if (type != BOND_TOTAL_TYPE) continue
            val earlier = totals.put(classId, total)
            if (earlier != null && earlier != total) return BondTotals.Odd
        }
        return BondTotals.Read(totals)
    }

    private fun listHasBondTotals(followers: JsonArray): Boolean? {
        var found = false
        for (follower in followers) {
            val infos = (follower as? JsonObject)?.get("followerInfo") as? JsonArray ?: continue
            for (info in infos) {
                val candidate = info as? JsonObject ?: continue
                if (!isFilterable(candidate)) continue
                when (val totals = bondTotals(candidate)) {
                    BondTotals.Odd -> return null
                    BondTotals.Missing -> Unit
                    is BondTotals.Read -> if (totals.totals.isNotEmpty()) found = true
                }
            }
        }
        return found
    }

    private fun integer(element: JsonElement): Long? =
        (element as? JsonPrimitive)?.takeIf { !it.isString && it !is JsonNull }?.longOrNull

    private const val UNKNOWN_CE = Long.MIN_VALUE

    private fun ceId(row: JsonObject, key: String): Long? {
        val target = row[key] ?: return null
        if (target is JsonNull) return null
        val obj = target as? JsonObject ?: return UNKNOWN_CE
        val value = obj["svtId"] ?: return null
        val number = value as? JsonPrimitive ?: return UNKNOWN_CE
        if (number.isString || number is JsonNull) return UNKNOWN_CE
        return number.longOrNull ?: UNKNOWN_CE
    }

    private val SLOT_OWN_KEYS = setOf("userId", "supportDeckId", "classId", "updatedAt")
    private val LIMIT_COUNT_KEYS =
        setOf("dispLimitCount", "imageLimitCount", "commandCardLimitCount", "iconLimitCount", "portraitLimitCount")

    private val BLANK_ZERO = JsonPrimitive(0)
    private val BLANK_LIMIT = JsonPrimitive(1)
    private val BLANK_TEXT = JsonPrimitive("")
    private val BLANK_FALSE = JsonPrimitive(false)
    private val BLANK_ITEMS = JsonArray(emptyList())
    private val BLANK_SCRIPT = JsonObject(emptyMap())
    private val BLANK_COMMAND_CARD = JsonArray(java.util.Collections.nCopies(5, BLANK_ZERO))

    // #685
    internal fun blankSlot(slot: JsonObject): JsonObject = JsonObject(
        slot.mapValues { (key, value) ->
            when {
                key in SLOT_OWN_KEYS -> value
                key in LIMIT_COUNT_KEYS -> BLANK_LIMIT
                key == "commandCardParam" -> BLANK_COMMAND_CARD
                key == "afterTransformSvtInfo" -> JsonNull
                key == "script" -> BLANK_SCRIPT
                else -> blankValue(value)
            }
        },
    )

    private fun blankValue(value: JsonElement): JsonElement = when (value) {
        is JsonNull -> JsonNull

        is JsonPrimitive -> when {
            value.isString -> BLANK_TEXT
            value.booleanOrNull != null -> BLANK_FALSE
            else -> BLANK_ZERO
        }

        is JsonArray -> BLANK_ITEMS

        is JsonObject -> JsonObject(value.mapValues { blankValue(it.value) })
    }

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    private val BODY_BOUND_HEADERS = setOf("trailer", "etag", "content-md5", "digest")
    private val SUPPORTED_ENCODINGS = setOf("", "identity", "gzip", "x-gzip", "deflate")

    private fun deflateIsRaw(wire: ByteArray, encoding: String): Boolean {
        if (encoding != "deflate") return false
        if (wire.size < 2) return true
        val zlib = (wire[0].toInt() and 0x0F) == 8 &&
            (((wire[0].toInt() and 0xFF) shl 8) or (wire[1].toInt() and 0xFF)) % 31 == 0
        return !zlib
    }

    private fun encode(text: ByteArray, encoding: String, rawDeflate: Boolean): ByteArray? = when (encoding) {
        "", "identity" -> text

        "gzip", "x-gzip" -> ByteArrayOutputStream().also { out ->
            GZIPOutputStream(out).use { it.write(text) }
        }.toByteArray()

        "deflate" -> {
            val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, rawDeflate)
            try {
                ByteArrayOutputStream().also { out ->
                    DeflaterOutputStream(out, deflater).use { it.write(text) }
                }.toByteArray()
            } finally {
                deflater.end()
            }
        }

        else -> null
    }

    fun rewriteHead(raw: ByteArray, bodyLength: Int): ByteArray? {
        val text = String(raw, Charsets.ISO_8859_1)
        if (!text.endsWith("\r\n\r\n")) return null
        val lines = text.removeSuffix("\r\n\r\n").split("\r\n")
        if (lines.drop(1).any { it.substringBefore(':', "").trim().lowercase() in BODY_BOUND_HEADERS }) return null
        val kept = lines.filterIndexed { index, line ->
            index == 0 || run {
                val name = line.substringBefore(':', "").trim()
                !name.equals("Content-Length", true) && !name.equals("Transfer-Encoding", true)
            }
        }
        return (kept + "Content-Length: $bodyLength").joinToString(
            "\r\n",
            postfix = "\r\n\r\n",
        ).toByteArray(Charsets.ISO_8859_1)
    }
}
