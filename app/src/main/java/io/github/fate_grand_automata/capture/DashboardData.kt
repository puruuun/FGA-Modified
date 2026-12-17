package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.OwnFormations
import io.github.fate_grand_automata.util.grouped
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.ceil

@Serializable
data class AtlasBasic(
    val id: Long,
    val name: String? = null,
    val type: String? = null,
    val className: String? = null,
    val rarity: Long? = null,
    val collectionNo: Long? = null,
    val icon: String? = null,
)

@Serializable
data class ClassBoardSummary(
    val id: Long,
    val name: String,
    val icon: String? = null,
    val squareTotal: Int,
    val lockTotal: Int,
    val squareIds: Set<Long> = emptySet(),
    val lockIds: Set<Long> = emptySet(),
)

@Serializable
data class GachaSummary(
    val id: Long,
    val name: String,
    val type: String? = null,
    val openedAt: Long? = null,
    val closedAt: Long? = null,
)

internal fun friendsText(keep: String, count: Int?): String {
    val limit = keep.toLongOrNull()?.grouped() ?: keep
    return if (count == null) limit else "$count/$limit"
}

internal fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

// owner 2026-11-22
enum class InventoryGroup { Grails, Materials, Gems, Pieces, Event, Coins, Other }
enum class ServantSort(val firstTapDescending: Boolean) {
    Name(false),
    Cost(true),
    Level(true),
    Bond(true),
    Np(true),
    Skills(true),
    Appends(true),
}
enum class StoredKind { Servant, Equip, Other }

internal val PLAYABLE_SERVANT_TYPES = setOf("normal", "heroine")

internal fun storedKind(id: Long?, names: GameNameMap): StoredKind = when {
    names.servantData[id]?.type in PLAYABLE_SERVANT_TYPES -> StoredKind.Servant
    id in names.equipData -> StoredKind.Equip
    else -> StoredKind.Other
}

internal fun isDreamFire(name: String?) = name != null && ("몽화" in name || "夢火" in name)

internal fun inventoryGroup(id: Long, type: String?, name: String? = null): InventoryGroup = when {
    isDreamFire(name) -> InventoryGroup.Grails
    id == 46L || id == 2000L -> InventoryGroup.Materials
    type == "skillLvUp" && (id in 6001L..6008L || id in 6101L..6108L || id in 6201L..6208L) -> InventoryGroup.Gems
    type == "tdLvUp" && (id in 7001L..7008L || id in 7101L..7108L) -> InventoryGroup.Pieces
    (type == "skillLvUp" && id == 6999L) || (type == "tdLvUp" && id in setOf(7999L, 7998L)) -> InventoryGroup.Grails
    type == "skillLvUp" -> InventoryGroup.Materials
    type in setOf("eventItem", "eventPoint", "eventPassiveSkillGiven", "dice") -> InventoryGroup.Event
    else -> InventoryGroup.Other
}

data class DashboardServantCodes(val filled: Int, val unlocked: Int)
data class DashboardCardBoost(val sum: Long, val cards: Int)

data class DashboardServant(
    val id: Long,
    val atlas: AtlasBasic?,
    val bond: Long?,
    val friendship: Long?,
    val np: Long?,
    val skills: List<Long?>,
    val maxLevel: Long?,
    val level: Long? = null,
    val appends: List<Long?> = List(5) { null },
    val commandCodes: DashboardServantCodes? = null,
    val cardBoost: DashboardCardBoost? = null,
    val bondExceed: Long? = null,
) {
    val bondMax: Boolean
        get() {
            val level = bond ?: return false
            if (level >= MAX_BOND_LEVEL) return true
            val exceed = bondExceed ?: return false
            return level >= minOf(MAX_BOND_LEVEL, (if (id == MASH_SVT_ID) 5L else 10L) + exceed)
        }
    val name get() = atlas?.name ?: "#$id"
    val cost: Int? get() = if (id == 800100L) {
        0
    } else {
        when (atlas?.rarity) {
            5L -> 16
            4L -> 12
            3L -> 7
            2L, 0L -> 4
            1L -> 3
            else -> null
        }
    }
}
data class DashboardTeapots(val total: Long, val iconId: Long?)
internal const val SUMMON_TICKET_ID = 4001L
internal const val STORM_POD_ID = 49L
data class DashboardItem(val id: Long, val count: Long, val group: InventoryGroup)
data class DashboardEquip(val id: Long, val level: Long?, val equipped: Boolean)
data class DashboardAp(val current: Long, val max: Long, val recoverAt: Long)
internal fun dashboardAp(game: JsonObject?, now: Long): DashboardAp? {
    val max = game?.number("actMax")?.coerceAtLeast(0) ?: return null
    val recover = game.number("actRecoverAt") ?: return null
    val current =
        if (recover <= now) max else (max - ceil((recover.toDouble() - now.toDouble()) / 300).toLong()).coerceIn(0, max)
    return DashboardAp(current, max, recover)
}
data class DashboardStorage(
    val total: Int?,
    val servants: Int?,
    val equips: Int?,
    val others: Int?,
    val servantLimit: Long?,
    val equipLimit: Long?,
    val commandCodes: Int?,
    val secondStorage: Int?,
)
data class DashboardPresent(val giftType: Int, val objectId: Long, val count: Long)
data class DashboardPresentBox(val totalCount: Int, val entries: List<DashboardPresent>)
data class DashboardCommandCodes(val ownedIds: List<Long>, val total: Int?)
data class DashboardClassBoard(
    val id: Long,
    val name: String?,
    val icon: String?,
    val acquired: Int,
    val unlockedLocks: Int,
    val squareTotal: Int?,
    val lockTotal: Int?,
) {
    val isComplete: Boolean
        get() = squareTotal != null && lockTotal != null &&
            acquired == squareTotal && unlockedLocks == lockTotal
}

data class DashboardSummon(
    val id: Long,
    val name: String?,
    val type: String?,
    val openedAt: Long?,
    val closedAt: Long?,
    val count: Long,
)

data class DashboardSummonLog(val date: String, val gachaId: Long, val name: String?, val count: Int)

data class DashboardSummons(
    val friendPointTotal: Long?,
    val otherSummons: List<DashboardSummon>,
    val recentLog: List<DashboardSummonLog>,
)

data class DashboardLogin(val total: Long?, val seq: Long?, val nextRewardDay: Long?) {
    val daysLeft: Long? get() =
        if (total != null && nextRewardDay != null && nextRewardDay > total) nextRewardDay - total else null
}

data class DashboardPartyCe(val svtId: Long, val level: Long?, val limitCount: Long?)

data class DashboardPartySlot(
    val position: Int,
    val svtId: Long?,
    val level: Long?,
    val np: Long?,
    val ces: List<DashboardPartyCe>,
    val ceMissing: Boolean =
        false,
) {
    val support get() = svtId == null
}

data class DashboardParty(
    val deckNo: Long,
    val name: String?,
    val slots: List<DashboardPartySlot>,
    val mysticCodeId: Long?,
)

data class DashboardEventPoint(val eventId: Long, val value: Long, val updatedAt: Long)

data class DashboardProgressInput(
    val snapshotTime: Long,
    val achievedMissions: Set<Long>?,
    val eventPoints: List<DashboardEventPoint>,
)

data class DashboardData(
    val profile: Map<String, String>,
    val snapshotTime: Long,
    val lastUpdateTime: Long,
    val game: JsonObject?,
    val resources: Map<Long, Long>,
    val freePaid: Pair<Long, Long>?,
    val storage: DashboardStorage?,
    val servants: List<DashboardServant>?,
    val inventory: List<DashboardItem>?,
    val equips: List<DashboardEquip>?,
    val teapots: DashboardTeapots? = null,
    val formations: OwnFormations? = null,
    val presentBox: DashboardPresentBox? = null,
    val commandCodes: DashboardCommandCodes? = null,
    val classBoards: List<DashboardClassBoard>? = null,
    val summons: DashboardSummons? = null,
    val itemsCaptured: Boolean = false,
    val servantCatalog: List<AtlasBasic>? = null,
    val login: DashboardLogin? = null,
    val parties: List<DashboardParty> = emptyList(),
    val progressInput: DashboardProgressInput? = null,
    val hasQuestRecords: Boolean = false,
    val hasShopRecords: Boolean = false,
    val hasEventRecords: Boolean = false,
    val hasEventMissions: Boolean = false,
    val bondTable: ServantBondTable? = null,
    val userItems: Map<Long, Long> = emptyMap(),
) {
    val servantClasses = servants.orEmpty().mapNotNull { it.atlas?.className }.distinct().sorted()
}

internal class DashboardStateTables(val state: AccountState) {
    private val parsed = mutableMapOf<String, List<JsonObject>?>()
    fun rows(table: String): List<JsonObject>? = if (table in parsed) {
        parsed[table]
    } else {
        state.tables[table]?.mapNotNull { it as? JsonObject }.also { parsed[table] = it }
    }
    fun count(table: String): Int? = if (table in parsed) parsed[table]?.size else state.objectCount(table)
}

internal fun dashboardData(state: AccountState, names: GameNameMap): DashboardData =
    dashboardData(DashboardStateTables(state), names, TimeZone.getDefault())

internal fun dashboardData(state: AccountState, names: GameNameMap, timeZone: TimeZone): DashboardData =
    dashboardData(DashboardStateTables(state), names, timeZone)

internal fun dashboardData(
    tables: DashboardStateTables,
    names: GameNameMap,
    timeZone: TimeZone = TimeZone.getDefault(),
): DashboardData {
    val state = tables.state
    fun rows(table: String) = tables.rows(table)
    val game = rows("userGame")?.firstOrNull()
    val tbl = rows("tblUserGame")?.firstOrNull()
    val profile = buildMap {
        listOf("name", "lv", "exp", "friendCode", "costMax", "friendKeep").forEach { field ->
            game?.text(field)?.let { put(field, it) }
        }
        listOf("createdAt", "friendPoint").forEach { field -> tbl?.text(field)?.let { put(field, it) } }
    }
    val items = dashboardItems(tables)
    val resources = dashboardResources(game, items)
    val teapotHeld = heldTeapots(items, names)
    val teapots = dashboardTeapots(teapotHeld, items, names)
    val teapotIds = teapotHeld.keys
    val classified = names.servantData.isNotEmpty() && names.equipData.isNotEmpty()
    val svts = rows("userSvt")
    val kinds = if (classified) svts?.groupingBy { storedKind(it.number("svtId"), names) }?.eachCount() else null
    val storage = DashboardStorage(
        svts?.size,
        kinds?.getOrDefault(StoredKind.Servant, 0),
        kinds?.getOrDefault(StoredKind.Equip, 0),
        kinds?.getOrDefault(
            StoredKind.Other,
            0,
        ),
        game?.number("svtKeep"),
        game?.number("svtEquipKeep"),
        tables.count("userCommandCode"),
        tables.count(
            "userSvtStorage",
        ),
    )
        .takeIf { svts != null || it.commandCodes != null || it.secondStorage != null }
    val servants = dashboardServants(tables, names)
    val userItems = dashboardUserItems(items, resources, teapotIds, names)
    val coins = rows("userSvtCoin")?.mapNotNull { row ->
        val svtId = row.number("svtId") ?: return@mapNotNull null
        row.number("num")?.let { svtId to it }
    }?.toMap()?.entries?.filter { it.value > 0 }
        ?.sortedWith(
            compareByDescending<Map.Entry<Long, Long>> { it.value }
                .thenBy(nullsLast()) { names.servantData[it.key]?.collectionNo }
                .thenBy { it.key },
        )?.map { (svtId, count) ->
            DashboardItem(id = svtId * 100 + 1, count = count, group = InventoryGroup.Coins)
        }
    val inventory = if (userItems == null && coins.isNullOrEmpty()) null else userItems.orEmpty() + coins.orEmpty()
    val equipRows = rows("userEquip")
    val equips = equipRows?.mapNotNull { row ->
        val id = row.number("equipId") ?: row.number("id") ?: return@mapNotNull null
        DashboardEquip(id, row.number("lv"), id == game?.number("userEquipId"))
    }?.sortedWith(compareByDescending<DashboardEquip> { it.level ?: -1L }.thenBy { it.id })
    val split = game?.number("freeStone")?.let { free -> game.number("chargeStone")?.let { free to it } }
    val presentBox = projectPresentBox(rows("userPresentBox"))
    val commandCodes = projectCommandCodes(rows("userCommandCodeCollection"), names)
    val classBoards = projectClassBoards(rows("userClassBoardSquare"), names)
    val summons = projectSummons(rows("userGacha"), rows("userGachaDrawLog"), names, timeZone)
    return DashboardData(
        profile,
        state.snapshotTime,
        state.lastUpdateTime,
        game,
        resources,
        split,
        storage,
        servants,
        inventory,
        equips,
        teapots,
        OwnFormations.from(state, game), presentBox, commandCodes, classBoards, summons,
        itemsCaptured = items != null,
        servantCatalog = names.accountServants.values
            .filter { it.type in PLAYABLE_SERVANT_TYPES && (it.collectionNo ?: 0L) > 0L }
            .takeIf { it.isNotEmpty() },
        login = projectLogin(rows("userLogin"), rows("mstTotalLogin")),
        parties = projectParties(rows("userDeck"), svts, rows("userEquip")),
        progressInput = projectProgressInput(state.snapshotTime, rows("userEventMission"), rows("userEventPoint")),
        hasQuestRecords = "userQuest" in state.rawTables,
        hasShopRecords = "userShop" in state.rawTables,
        hasEventRecords = "userEvent" in state.rawTables,
        hasEventMissions = "userEventMission" in state.rawTables,
        userItems = items.orEmpty(),
    )
}

internal fun dashboardUserItems(
    items: Map<Long, Long>?,
    resources: Map<Long, Long>,
    teapotIds: Set<Long>,
    names: GameNameMap,
): List<DashboardItem>? {
    val aliases = mapOf(5L to 1L, 6L to 2L, 7L to 2L, 11L to 16L)
    return items?.filter { (id, count) ->
        count > 0 && id !in resources && aliases[id] !in resources && id !in teapotIds
    }?.map { (id, count) ->
        DashboardItem(id, count, inventoryGroup(id, names.itemData[id]?.type, names.itemData[id]?.name))
    }
}

internal fun dashboardItems(tables: DashboardStateTables): Map<Long, Long>? =
    tables.rows("userItem")?.mapNotNull { row ->
        val id = row.number("itemId") ?: return@mapNotNull null
        row.number("num")?.let { id to it }
    }?.toMap()

internal fun dashboardResources(game: JsonObject?, items: Map<Long, Long>?): Map<Long, Long> = buildMap {
    mapOf(1L to "qp", 2L to "stone", 3L to "mana", 18L to "rarePri").forEach { (id, key) ->
        game?.number(key)?.let { put(id, it) }
    }
    listOf(16L, 100L, 101L, 104L, 102L, 103L).forEach { id -> items?.get(id)?.let { put(id, it) } }
    if (items != null) listOf(SUMMON_TICKET_ID, STORM_POD_ID).forEach { id -> put(id, items[id] ?: 0L) }
}

internal fun heldTeapots(items: Map<Long, Long>?, names: GameNameMap): Map<Long, Long> =
    items?.filter { (id, count) -> count > 0 && names.itemData[id]?.type == "friendshipUpItem" }.orEmpty()

internal fun dashboardTeapots(held: Map<Long, Long>, items: Map<Long, Long>?, names: GameNameMap): DashboardTeapots? =
    held.entries.maxWithOrNull(compareBy<Map.Entry<Long, Long>>({ it.value }, { it.key }))
        ?.let { DashboardTeapots(held.values.sum(), it.key) }
        ?: items?.takeIf { names.itemData.isNotEmpty() }?.let {
            DashboardTeapots(
                0,
                names.itemData.values.filter { row -> row.type == "friendshipUpItem" }.minOfOrNull { row -> row.id },
            )
        }

internal fun dashboardServants(
    tables: DashboardStateTables,
    names: GameNameMap,
    details: Boolean = true,
): List<DashboardServant>? {
    fun rows(table: String) = tables.rows(table)
    if (names.servantData.isEmpty()) return null
    val collectionRows = rows("userSvtCollection") ?: return null
    val svts = rows("userSvt")
    val owned = svts.orEmpty().groupBy { it.number("svtId") }.mapValues { (_, copies) ->
        copies.maxWith(
            compareBy<JsonObject>(
                { it.number("lv") ?: -1 },
                { it.number("treasureDeviceLv1") ?: -1 },
                { it.number("id") ?: -1 },
            ),
        )
    }
    val appendRows = if (details) {
        rows("userSvtAppendPassiveSkillLv").orEmpty().groupBy { it.number("userSvtId") }
    } else {
        emptyMap()
    }
    val codeSlots = if (details) projectServantCodes(rows("userSvtCommandCode")) else emptyMap()
    val cardBoosts = if (details) projectCardBoosts(rows("userSvtCommandCard")) else emptyMap()
    return collectionRows.filter {
        it.number(
            "status",
        ) == 2L
    }.mapNotNull { row ->
        val id = row.number("svtId") ?: return@mapNotNull null
        if (names.servantData[id]?.type !in PLAYABLE_SERVANT_TYPES) return@mapNotNull null
        val copy = owned[id]
        val stats = copy ?: row
        val appends = MutableList<Long?>(5) { null }
        copy?.number("id")?.let { instance ->
            appendRows[instance].orEmpty().forEach { append ->
                val nums = (append["appendPassiveSkillNums"] as? JsonArray).orEmpty()
                val levels = (append["appendPassiveSkillLvs"] as? JsonArray).orEmpty()
                nums.forEachIndexed { index, num ->
                    val slot = (num as? JsonPrimitive)?.intOrNull?.minus(100)
                    if (slot != null && slot in 0..4) {
                        appends[slot] =
                            (levels.getOrNull(index) as? JsonPrimitive)?.longOrNull
                    }
                }
            }
        }
        DashboardServant(
            id, names.servantData[id], row.number("friendshipRank"), row.number("friendship"),
            stats.number("treasureDeviceLv1"), (1..3).map { stats.number("skillLv$it") }, row.number("maxLv"),
            copy?.number("lv"), appends, codeSlots[id], cardBoosts[id],
            row.number("friendshipExceedCount"),
        )
    }
}

private fun JsonObject.bool(key: String) =
    (this[key] as? JsonPrimitive)?.let { it.booleanOrNull ?: (it.longOrNull == 1L) } == true

internal fun projectServantCodes(rows: List<JsonObject>?): Map<Long, DashboardServantCodes> {
    val out = mutableMapOf<Long, DashboardServantCodes>()
    for (row in rows.orEmpty()) {
        val svtId = row.number("svtId") ?: continue
        val ids = (row["userCommandCodeIds"] as? JsonArray)?.map { (it as? JsonPrimitive)?.longOrNull } ?: continue
        val unlocked = ids.count { it != null && it != -1L }
        if (unlocked > 0) out[svtId] = DashboardServantCodes(ids.count { it != null && it > 0L }, unlocked)
    }
    return out
}

internal fun projectCardBoosts(rows: List<JsonObject>?): Map<Long, DashboardCardBoost> {
    val out = mutableMapOf<Long, DashboardCardBoost>()
    for (row in rows.orEmpty()) {
        val svtId = row.number("svtId") ?: continue
        val values = ((row["commandCardParam"] as? JsonArray) ?: continue).mapNotNull {
            (it as? JsonPrimitive)?.longOrNull
        }.filter { it > 0L }
        if (values.isNotEmpty()) out[svtId] = DashboardCardBoost(values.sum(), values.size)
    }
    return out
}

internal fun projectLogin(login: List<JsonObject>?, milestones: List<JsonObject>?): DashboardLogin? {
    val row = login?.firstOrNull()
    val total = row?.number("totalLoginCount")
    val days = milestones?.mapNotNull { it.number("day") }
    val next = days?.filter { total == null || it > total }?.minOrNull() ?: days?.maxOrNull()
    return DashboardLogin(total, row?.number("seqLoginCount"), next).takeIf {
        it.total != null || it.seq != null || it.nextRewardDay != null
    }
}

internal fun projectParties(
    decks: List<JsonObject>?,
    svts: List<JsonObject>?,
    equips: List<JsonObject>?,
): List<DashboardParty> {
    if (decks == null || svts == null) return emptyList()
    val svtById = svts.mapNotNull { row -> row.number("id")?.let { it to row } }.toMap()
    val equipById = equips.orEmpty().mapNotNull { row -> row.number("id")?.let { it to row } }.toMap()
    return decks.mapNotNull { deck ->
        val deckNo = deck.number("deckNo") ?: return@mapNotNull null
        val info = deck["deckInfo"] as? JsonObject ?: return@mapNotNull null
        val slots = ((info["svts"] as? JsonArray).orEmpty()).mapIndexedNotNull { index, element ->
            val slot = element as? JsonObject ?: return@mapIndexedNotNull null
            val position = slot.number("initPos")?.toInt() ?: (index + 1)
            if (slot.bool("isFollowerSvt")) {
                return@mapIndexedNotNull DashboardPartySlot(
                    position,
                    null,
                    null,
                    null,
                    emptyList(),
                )
            }
            val own = slot.number("userSvtId")?.takeIf { it > 0L }?.let(svtById::get) ?: return@mapIndexedNotNull null
            val ceIds = ((slot["userSvtEquipIds"] as? JsonArray).orEmpty()).mapNotNull {
                (it as? JsonPrimitive)?.longOrNull?.takeIf { id -> id > 0L }
            }
            val ces = ceIds.mapNotNull { id ->
                val ce = svtById[id] ?: return@mapNotNull null
                ce.number("svtId")?.let { DashboardPartyCe(it, ce.number("lv"), ce.number("limitCount")) }
            }
            own.number("svtId")?.let {
                DashboardPartySlot(
                    position,
                    it,
                    own.number("lv"),
                    own.number("treasureDeviceLv1"),
                    ces,
                    ceMissing = ces.size < ceIds.size,
                )
            }
        }.sortedBy { it.position }
        if (slots.none { !it.support }) return@mapNotNull null
        val mystic = info.number("userEquipId")?.let(equipById::get)?.number("equipId")
        DashboardParty(deckNo, deck.text("name")?.trim()?.takeIf { it.isNotEmpty() }, slots, mystic)
    }.sortedBy { it.deckNo }
}

private const val EVENT_POINT_WINDOW_SECONDS = 30L * 24 * 3600

internal fun projectProgressInput(
    snapshotTime: Long,
    missions: List<JsonObject>?,
    points: List<JsonObject>?,
): DashboardProgressInput? {
    if (missions == null && points == null) return null
    val achieved = missions?.mapNotNull { row ->
        row.number("missionId")?.takeIf { row.number("missionProgressType") in setOf(4L, 5L) }
    }?.toSet()
    val events = points.orEmpty().mapNotNull { row ->
        if (row.number("groupId") != 0L) return@mapNotNull null
        val updated = row.number("updatedAt") ?: return@mapNotNull null
        if (updated < snapshotTime - EVENT_POINT_WINDOW_SECONDS) return@mapNotNull null
        DashboardEventPoint(
            row.number("eventId") ?: return@mapNotNull null,
            row.number("value") ?: return@mapNotNull null,
            updated,
        )
    }.sortedByDescending { it.updatedAt }
    return DashboardProgressInput(snapshotTime, achieved, events)
}

private fun projectPresentBox(rows: List<JsonObject>?): DashboardPresentBox? {
    if (rows == null) return null
    val summed = linkedMapOf<Pair<Int, Long>, Long>()
    for (row in rows) {
        val giftType = row.number("giftType")?.toInt() ?: continue
        val objectId = row.number("objectId") ?: continue
        val num = row.number("num")?.takeIf { it > 0L } ?: continue
        val key = giftType to objectId
        summed[key] = (summed[key] ?: 0L) + num
    }
    val entries = summed.entries
        .map { (key, count) -> DashboardPresent(key.first, key.second, count) }
        .sortedWith(
            compareBy<DashboardPresent> { it.giftType != 2 }
                .thenByDescending { it.count }
                .thenBy { it.objectId }
                .thenBy { it.giftType },
        )
    return DashboardPresentBox(rows.size, entries)
}

private fun projectCommandCodes(rows: List<JsonObject>?, names: GameNameMap): DashboardCommandCodes? {
    if (rows == null) return null
    val ownedIds = rows
        .filter { it.number("status") == 2L }
        .mapNotNull { it.number("commandCodeId") }
        .distinct()
        .sortedWith(
            compareBy<Long, Long?>(nullsLast()) { names.commandCodeData[it]?.collectionNo?.takeIf { no -> no > 0L } }
                .thenBy { it },
        )
    val total = names.commandCodeData.size.takeIf { it > 0 }
    return DashboardCommandCodes(ownedIds, total)
}

private fun projectClassBoards(rows: List<JsonObject>?, names: GameNameMap): List<DashboardClassBoard>? {
    if (rows == null) return null
    val userIds = linkedSetOf<Long>()
    val userSquaresByBoard = linkedMapOf<Long, LinkedHashSet<Long>>()
    val userLocksByBoard = linkedMapOf<Long, LinkedHashSet<Long>>()
    for (row in rows) {
        val id = row.number("classBoardBaseId") ?: continue
        userIds.add(id)
        val squares = userSquaresByBoard.getOrPut(id) { linkedSetOf() }
        (row["classBoardSquareIds"] as? JsonArray).orEmpty().mapNotNullTo(squares) {
            (it as? JsonPrimitive)?.longOrNull
        }
        val locks = userLocksByBoard.getOrPut(id) { linkedSetOf() }
        (row["classBoardUnlockSquareIds"] as? JsonArray).orEmpty().mapNotNullTo(locks) {
            (it as? JsonPrimitive)?.longOrNull
        }
    }
    val summaries = names.classBoards
    val allIds = (summaries.keys + userIds).sorted()
    return allIds.map { id ->
        val summary = summaries[id]
        val userSquares = userSquaresByBoard[id].orEmpty()
        val userLocks = userLocksByBoard[id].orEmpty()
        if (summary != null) {
            DashboardClassBoard(
                id = id,
                name = summary.name,
                icon = summary.icon,
                acquired = userSquares.count { it in summary.squareIds },
                unlockedLocks = userLocks.count { it in summary.lockIds },
                squareTotal = summary.squareTotal,
                lockTotal = summary.lockTotal,
            )
        } else {
            DashboardClassBoard(
                id = id,
                name = null,
                icon = null,
                acquired = userSquares.size,
                unlockedLocks = userLocks.size,
                squareTotal = null,
                lockTotal = null,
            )
        }
    }
}

internal fun formatEpochDate(seconds: Long, timeZone: TimeZone = TimeZone.getDefault()): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { this.timeZone = timeZone }.format(Date(seconds * 1000L))

private data class SummonLogAccumulator(
    val date: String,
    val gachaId: Long,
    var count: Int = 0,
    var latestDrawAt: Long = Long.MIN_VALUE,
)

private fun projectSummons(
    gachaRows: List<JsonObject>?,
    drawLogRows: List<JsonObject>?,
    names: GameNameMap,
    timeZone: TimeZone,
): DashboardSummons? {
    if (gachaRows == null && drawLogRows == null) return null
    val summaries = names.gachas
    val hasSummary = summaries.isNotEmpty()
    fun isFriendPoint(id: Long) = if (hasSummary) summaries[id]?.type == "friendPoint" else id == 1L

    var friendPointTotal: Long? = null
    val otherSummons = mutableListOf<DashboardSummon>()
    if (gachaRows != null) {
        val countsByGacha = linkedMapOf<Long, Long>()
        for (row in gachaRows) {
            val id = row.number("gachaId") ?: continue
            val num = row.number("num")?.takeIf { it >= 0L } ?: continue
            countsByGacha[id] = (countsByGacha[id] ?: 0L) + num
        }
        var fpTotal = 0L
        for ((id, count) in countsByGacha) {
            if (isFriendPoint(id)) {
                fpTotal += count
            } else if (count > 0L) {
                val summary = summaries[id]
                otherSummons += DashboardSummon(
                    id = id,
                    name = summary?.name,
                    type = summary?.type,
                    openedAt = summary?.openedAt,
                    closedAt = summary?.closedAt,
                    count = count,
                )
            }
        }
        friendPointTotal = fpTotal
        otherSummons.sortWith(
            compareByDescending<DashboardSummon> { it.count }
                .thenByDescending { it.openedAt ?: Long.MIN_VALUE }
                .thenBy { it.id },
        )
    }

    val recentLog = if (drawLogRows == null) {
        emptyList()
    } else {
        val formatter = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { this.timeZone = timeZone }
        val grouped = linkedMapOf<Pair<String, Long>, SummonLogAccumulator>()
        for (row in drawLogRows) {
            val gachaId = row.number("gachaId") ?: continue
            val drawAt = row.number("drawAt") ?: continue
            val date = formatter.format(Date(drawAt * 1000L))
            val acc = grouped.getOrPut(date to gachaId) { SummonLogAccumulator(date, gachaId) }
            acc.count += 1
            if (drawAt > acc.latestDrawAt) acc.latestDrawAt = drawAt
        }
        grouped.values
            .sortedWith(
                compareByDescending<SummonLogAccumulator> { it.date }
                    .thenByDescending { it.latestDrawAt }
                    .thenBy { it.gachaId },
            )
            .map { acc ->
                DashboardSummonLog(
                    date = acc.date,
                    gachaId = acc.gachaId,
                    name = summaries[acc.gachaId]?.name,
                    count = acc.count,
                )
            }
    }
    return DashboardSummons(friendPointTotal, otherSummons, recentLog)
}

internal val DashboardServant.skillSum: Long get() = skills.sumOf { it ?: 0L }
internal val DashboardServant.appendSum: Long get() = appends.sumOf { it ?: 0L }

private fun <T : Comparable<T>> byValue(descending: Boolean, select: (DashboardServant) -> T?) =
    Comparator<DashboardServant> { a, b ->
        val x = select(a)
        val y = select(b)
        when {
            x == null && y == null -> 0
            x == null -> 1
            y == null -> -1
            descending -> y.compareTo(x)
            else -> x.compareTo(y)
        }
    }

private fun bondOrder(descending: Boolean, table: ServantBondTable?) = Comparator<DashboardServant> { a, b ->
    val x = a.bond
    val y = b.bond
    when {
        x == null && y == null -> 0

        x == null -> 1

        y == null -> -1

        x != y -> if (descending) y.compareTo(x) else x.compareTo(y)

        else -> {
            val maxFirst = when {
                a.bondMax && !b.bondMax -> -1

                !a.bondMax && b.bondMax -> 1

                a.bondMax -> (b.friendship ?: 0L).compareTo(a.friendship ?: 0L)

                else -> {
                    val pa = table?.inLevel(a)
                    val pb = table?.inLevel(b)
                    when {
                        pa != null && pb != null -> pb.compareTo(pa)
                        pa != null -> -1
                        pb != null -> 1
                        else -> (b.friendship ?: 0L).compareTo(a.friendship ?: 0L)
                    }
                }
            }
            if (descending) maxFirst else -maxFirst
        }
    }
}

private fun ServantSort.valueOrder(descending: Boolean, table: ServantBondTable?): Comparator<DashboardServant> =
    when (this) {
        ServantSort.Name -> byValue(descending) { it.name.lowercase() }
        ServantSort.Cost -> byValue(descending) { it.cost }
        ServantSort.Level -> byValue(descending) { it.maxLevel }
        ServantSort.Bond -> bondOrder(descending, table)
        ServantSort.Np -> byValue(descending) { it.np }
        ServantSort.Skills -> byValue(descending) { it.skillSum }
        ServantSort.Appends -> byValue(descending) { it.appendSum }
    }

internal fun List<DashboardServant>.selectServants(
    sort: ServantSort,
    descending: Boolean,
    classes: Set<String>?,
    bondTable: ServantBondTable? = null,
): List<DashboardServant> {
    val ties = listOf(ServantSort.Bond, ServantSort.Cost, ServantSort.Level).filter { it != sort }
    val order = ties.fold(sort.valueOrder(descending, bondTable)) { acc, tie ->
        acc.then(tie.valueOrder(true, bondTable))
    }.thenBy { it.id }
    return filter { classes == null || it.atlas?.className in classes }.sortedWith(order)
}

internal class DashboardProjectionCache(
    private val project: (AccountState, GameNameMap) -> DashboardData = ::dashboardData,
) {
    private var previous: AccountState? = null
    private var previousNames: GameNameMap? = null
    private var projection: DashboardData? = null
    suspend fun get(state: AccountState?, names: GameNameMap): DashboardData? = withContext(Dispatchers.Default) {
        if (previous !== state || previousNames !== names) {
            projection = state?.let { project(it, names) }
            previous = state
            previousNames = names
        }
        projection
    }
    suspend fun getTables(tables: DashboardStateTables?, names: GameNameMap): DashboardData? =
        withContext(Dispatchers.Default) {
            val state = tables?.state
            if (previous !== state || previousNames !== names) {
                projection = tables?.let { dashboardData(it, names) }
                previous = state
                previousNames = names
            }
            projection
        }
}
