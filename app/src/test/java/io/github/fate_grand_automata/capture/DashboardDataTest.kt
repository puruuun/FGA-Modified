package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.from
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal fun dashboardState(vararg tables: Pair<String, String>) = AccountState(
    tables.associate { (name, body) -> name to Json.parseToJsonElement(body).jsonArray },
    JsonArray(emptyList()),
    snapshotTime = 100,
    lastUpdateTime = 200,
)

internal fun dashboardNames() = GameNameMap(
    servantData = mapOf(
        10L to AtlasBasic(10, "Alpha", "normal", "saber", 5, 2),
        11L to AtlasBasic(11, "Beta", "heroine", "shielder", 3, 1),
        12L to AtlasBasic(12, "EXP", "svtMaterial"),
        13L to AtlasBasic(13, "Gamma", "normal", "archer", 4, 3),
        14L to AtlasBasic(
            14,
            "Delta",
            "normal",
            "lancer",
            4,
            4,
        ),
    ),
    equipData = mapOf(20L to AtlasBasic(20, "CE", "servantEquip")),
)

class DashboardDataTest {
    private fun assertPartialCopyLoses(other: String) {
        val full = """{"svtId":10,"id":5000000000,"lv":90,"treasureDeviceLv1":2,"skillLv1":10}"""
        for (rows in listOf("[$full,$other]", "[$other,$full]")) {
            val state = dashboardState(
                "userSvtCollection" to """[{"svtId":10,"status":2}]""",
                "userSvt" to rows,
            )
            val selected = dashboardData(state, dashboardNames()).servants!!.single()
            assertEquals(10L, selected.skills.first())
        }
    }

    @Test fun missingLevelRanksBelowAKnownLevel() =
        assertPartialCopyLoses("""{"svtId":10,"id":5000000001,"treasureDeviceLv1":5,"skillLv1":1}""")

    @Test fun missingNpRanksBelowAKnownNpAtTheSameLevel() =
        assertPartialCopyLoses("""{"svtId":10,"id":5000000001,"lv":90,"skillLv1":1}""")

    @Test fun missingIdRanksBelowAKnownIdAtTheSameLevelAndNp() =
        assertPartialCopyLoses("""{"svtId":10,"lv":90,"treasureDeviceLv1":2,"skillLv1":1}""")

    @Test fun servantCopyProvidesLevelSkillsNpAndMatchingAppendInstance() {
        val result = dashboardData(
            dashboardState(
                "userSvtCollection" to """[{"svtId":10,"status":2,"maxLv":120,"skillLv1":1,"treasureDeviceLv1":1}]""",
                "userSvt" to
                    """[{"id":101,"svtId":10,"lv":100,"treasureDeviceLv1":5,"skillLv1":10,"skillLv2":9,"skillLv3":8},
                {"id":102,"svtId":10,"lv":90,"treasureDeviceLv1":2,"skillLv1":2}]""",
                "userSvtAppendPassiveSkillLv" to
                    """[{"userSvtId":101,"appendPassiveSkillNums":[104,100,103,102],"appendPassiveSkillLvs":[5,1,4,3]},
                {"userSvtId":102,"appendPassiveSkillNums":[101],"appendPassiveSkillLvs":[10]}]""",
            ),
            dashboardNames(),
        ).servants!!.single()
        assertEquals(100, result.level)
        assertEquals(5, result.np)
        assertEquals(listOf(10L, 9L, 8L), result.skills)
        assertEquals(listOf(1L, null, 3L, 4L, 5L), result.appends)
    }

    @Test fun allAppendNumsMapToFiveSlotsAndMalformedOrMissingLevelsStayLocked() {
        val result = dashboardData(
            dashboardState(
                "userSvtCollection" to """[{"svtId":10,"status":2},{"svtId":11,"status":2}]""",
                "userSvt" to """[{"id":101,"svtId":10,"lv":90},{"id":102,"svtId":11}]""",
                "userSvtAppendPassiveSkillLv" to
                    """[{"userSvtId":101,"appendPassiveSkillNums":[100,101,102,103,104,999],"appendPassiveSkillLvs":[1,2,3,4,5,10]},
                {"userSvtId":102,"appendPassiveSkillNums":[100,101],"appendPassiveSkillLvs":[null]}]""",
            ),
            dashboardNames(),
        ).servants!!
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), result.first().appends)
        assertNull(result.last().level)
        assertEquals(List(5) { null }, result.last().appends)
    }

    @Test fun largeProjectionRunsOffCallerThreadAndCachesByStateVersion() = kotlinx.coroutines.runBlocking {
        val caller = Thread.currentThread()
        var calls = 0
        val cache = DashboardProjectionCache { state, names ->
            assertNotSame(caller, Thread.currentThread())
            calls++
            dashboardData(state, names)
        }
        val rows = (1..1500).joinToString(",", "[", "]") { """{"svtId":$it}""" }
        val state = dashboardState("userSvt" to rows)
        val names = dashboardNames()
        val first = cache.get(state, names)
        assertSame(first, cache.get(state, names))
        assertEquals(1, calls)
        assertEquals(1500, first!!.storage!!.total)
        cache.get(state.copy(lastUpdateTime = 201), names)
        assertEquals(2, calls)
        cache.get(state, names.copy())
        assertEquals(3, calls)
        assertNull(cache.get(null, names))
    }

    @Test fun apMatchesAccountSummaryAndMissingFieldsStayAbsent() {
        listOf(900L, 1000L, 1001L, 1300L, 1301L, 50000L).forEach { recover ->
            val state = dashboardState("userGame" to """[{"actMax":144,"actRecoverAt":$recover}]""")
            val summary = io.github.fate_grand_automata.scripts.capture.AccountSummary.from(state, 1000)
            assertEquals(summary.ap, dashboardAp(state.tables["userGame"]!!.first().jsonObject, 1000)!!.current)
        }
        assertNull(dashboardAp(null, 1000))
        assertNull(dashboardAp(buildJsonObject { put("actMax", 144) }, 1000))
    }

    @Test fun classifiesNormalHeroineEquipAndEverythingElse() {
        val names = dashboardNames()
        assertEquals(StoredKind.Servant, storedKind(10, names))
        assertEquals(StoredKind.Servant, storedKind(11, names))
        assertEquals(StoredKind.Equip, storedKind(20, names))
        assertEquals(StoredKind.Other, storedKind(12, names))
        assertEquals(StoredKind.Other, storedKind(999, names))
    }

    @Test fun storageCountsKeepPlainLimitsAndCountOptionalTables() {
        val data = dashboardData(
            dashboardState(
                "userGame" to
                    """[{"svtKeep":100,"svtEquipKeep":50,"svtStorageAdjust":900,"svtEquipStorageAdjust":900}]""",
                "userSvt" to """[{"svtId":10},{"svtId":11},{"svtId":20},{"svtId":12},{"svtId":999}]""",
                "userCommandCode" to """[{"id":1},{"id":2}]""",
                "userSvtStorage" to """[{"id":3}]""",
            ),
            dashboardNames(),
        )
        assertEquals(DashboardStorage(5, 2, 1, 2, 100, 50, 2, 1), data.storage)
    }

    @Test fun noAtlasShowsOnlyTotalWithoutGuessingCategories() {
        val storage =
            dashboardData(dashboardState("userSvt" to """[{"svtId":10},{"svtId":20}]"""), GameNameMap()).storage!!
        assertEquals(2, storage.total)
        assertNull(storage.servants)
        assertNull(storage.equips)
        assertNull(storage.others)
        assertNull(storage.commandCodes)
        assertNull(storage.secondStorage)
    }

    @Test fun ownedFilterIncludesExactlyStatusTwoAndSkipsMalformedIds() {
        val data =
            dashboardData(
                dashboardState(
                    "userSvtCollection" to """[
            {"svtId":10,"status":2},{"svtId":11,"status":1},{"svtId":12,"status":2},{"svtId":13},{"status":2},{"svtId":20,"status":2},{"svtId":999,"status":2}]
        """,
                ),
                dashboardNames(),
            )
        assertEquals(listOf(10L), data.servants!!.map { it.id })
    }

    @Test fun collectionKeepsOnlyNormalAndHeroineServants() {
        val data =
            dashboardData(
                dashboardState(
                    "userSvtCollection" to """[
            {"svtId":10,"status":2},{"svtId":11,"status":2},{"svtId":20,"status":2},{"svtId":12,"status":2},{"svtId":999,"status":2}]
        """,
                ),
                dashboardNames(),
            )
        assertEquals(listOf(10L, 11L), data.servants!!.map { it.id })
    }

    @Test fun servantSectionIsHiddenWithoutServantMetadata() {
        val data = dashboardData(dashboardState("userSvtCollection" to """[{"svtId":10,"status":2}]"""), GameNameMap())
        assertNull(data.servants)
    }

    @Test fun bondRankAndPointsTieBreak() {
        val data =
            dashboardData(
                dashboardState(
                    "userSvtCollection" to """[
            {"svtId":10,"status":2,"friendshipRank":10,"friendship":300},
            {"svtId":11,"status":2,"friendshipRank":15,"friendship":100},
            {"svtId":13,"status":2,"friendshipRank":10,"friendship":400},
            {"svtId":14,"status":2,"friendshipRank":9}]
        """,
                ),
                dashboardNames(),
            )
        assertEquals(
            listOf(11L, 13L, 10L, 14L),
            data.servants!!.selectServants(ServantSort.Bond, true, null).map { it.id },
        )
    }

    @Test fun classFilterKeepsOnlySelectedClasses() {
        val data = dashboardData(
            dashboardState("userSvtCollection" to """[{"svtId":10,"status":2},{"svtId":11,"status":2}]"""),
            dashboardNames(),
        ).servants!!
        assertEquals(listOf(10L), data.selectServants(ServantSort.Bond, true, setOf("saber")).map { it.id })
        assertTrue(data.selectServants(ServantSort.Bond, true, setOf("beast")).isEmpty())
    }
    private fun servant(id: Long, rarity: Long?, bond: Long?, points: Long?, level: Long?) =
        DashboardServant(id, AtlasBasic(id, rarity = rarity), bond, points, null, emptyList(), level)

    @Test fun costTableIncludesZeroStarMashAndUnknownMetadata() {
        listOf(0L to 4, 1L to 3, 2L to 4, 3L to 7, 4L to 12, 5L to 16).forEach { (rarity, cost) ->
            assertEquals(cost, servant(1, rarity, null, null, null).cost)
        }
        assertEquals(0, servant(800100, 5, null, null, null).cost)
        assertEquals(0, servant(800100, null, null, null, null).cost)
        assertNull(servant(1, null, null, null, null).cost)
        assertNull(servant(1, 6, null, null, null).cost)
    }

    private val sortRows get() = listOf(
        servant(1, 3, 10, 100, 100),
        servant(2, 5, 10, 100, 80),
        servant(3, 5, 10, 100, 100),
        servant(4, 5, 10, 100, 100),
        servant(5, 1, 10, 200, 70),
        servant(6, 0, 11, 0, 1),
        servant(7, null, null, null, null),
    )

    @Test fun bondSortUsesPointsThenCostLevelAndId() {
        assertEquals(
            listOf(6L, 5L, 3L, 4L, 2L, 1L, 7L),
            sortRows.reversed().selectServants(ServantSort.Bond, true, null).map { it.id },
        )
    }

    @Test fun costSortUsesBondPointsLevelAndId() {
        assertEquals(
            listOf(3L, 4L, 2L, 1L, 6L, 5L, 7L),
            sortRows.reversed().selectServants(ServantSort.Cost, true, null).map { it.id },
        )
        val tied = listOf(servant(1, 5, 10, 100, 1), servant(2, 5, 11, 0, 1), servant(3, 5, 10, 200, 1))
        assertEquals(listOf(2L, 3L, 1L), tied.selectServants(ServantSort.Cost, true, null).map { it.id })
    }

    @Test fun levelSortUsesBondPointsCostAndId() {
        assertEquals(
            listOf(3L, 4L, 1L, 2L, 5L, 6L, 7L),
            sortRows.reversed().selectServants(ServantSort.Level, true, null).map { it.id },
        )
        val tied = listOf(servant(1, 5, 10, 100, 100), servant(2, 1, 11, 0, 100), servant(3, 1, 10, 200, 100))
        assertEquals(listOf(2L, 3L, 1L), tied.selectServants(ServantSort.Level, true, null).map { it.id })
    }

    private fun colRow(
        id: Long,
        name: String,
        rarity: Long,
        bond: Long?,
        np: Long?,
        skills: List<Long?>,
        maxLevel: Long?,
        appends: List<Long?>,
    ) = DashboardServant(
        id,
        AtlasBasic(id, name, "normal", "saber", rarity),
        bond,
        0,
        np,
        skills,
        maxLevel,
        null,
        appends,
    )

    private val columnRows get() = listOf(
        colRow(1, "Alpha", 5, 5, 2, listOf(10, 10, 9), 90, listOf(10, 0, null, null, null)),
        colRow(2, "beta", 4, 10, 1, listOf(1, 1, 1), 100, List(5) { null }),
        colRow(3, "Gamma", 3, 7, 5, listOf(10, 10, 10), 120, List(5) { 10L }),
        colRow(4, "delta", 5, 7, null, emptyList(), null, List(5) { null }),
    )
    private fun ids(sort: ServantSort, descending: Boolean) =
        columnRows.selectServants(sort, descending, null).map { it.id }

    @Test fun everyColumnSortsInBothDirections() {
        assertEquals(listOf(1L, 2L, 4L, 3L), ids(ServantSort.Name, false))
        assertEquals(listOf(3L, 4L, 2L, 1L), ids(ServantSort.Name, true))
        assertEquals(listOf(4L, 1L, 2L, 3L), ids(ServantSort.Cost, true))
        assertEquals(listOf(3L, 2L, 4L, 1L), ids(ServantSort.Cost, false))
        assertEquals(listOf(3L, 2L, 1L, 4L), ids(ServantSort.Level, true))
        assertEquals(listOf(1L, 2L, 3L, 4L), ids(ServantSort.Level, false))
        assertEquals(listOf(2L, 4L, 3L, 1L), ids(ServantSort.Bond, true))
        assertEquals(listOf(1L, 4L, 3L, 2L), ids(ServantSort.Bond, false))
        assertEquals(listOf(3L, 1L, 2L, 4L), ids(ServantSort.Np, true))
        assertEquals(listOf(2L, 1L, 3L, 4L), ids(ServantSort.Np, false))
        assertEquals(listOf(3L, 1L, 2L, 4L), ids(ServantSort.Skills, true))
        assertEquals(listOf(4L, 2L, 1L, 3L), ids(ServantSort.Skills, false))
        assertEquals(listOf(3L, 1L, 2L, 4L), ids(ServantSort.Appends, true))
        assertEquals(listOf(2L, 4L, 1L, 3L), ids(ServantSort.Appends, false))
    }

    @Test fun skillAndAppendSortsSumTheLevelsAndCountLockedSlotsAsZero() {
        assertEquals(listOf(29L, 3L, 30L, 0L), columnRows.map { it.skillSum })
        assertEquals(listOf(10L, 0L, 50L, 0L), columnRows.map { it.appendSum })
    }

    @Test fun tiesKeepTheSameOrderInBothDirections() {
        val tied = listOf(
            colRow(3, "C", 5, 5, 1, emptyList(), 1, emptyList()),
            colRow(1, "A", 5, 9, 1, emptyList(), 1, emptyList()),
            colRow(2, "B", 5, 9, 1, emptyList(), 1, emptyList()),
        )
        listOf(
            ServantSort.Cost,
            ServantSort.Np,
            ServantSort.Level,
            ServantSort.Skills,
            ServantSort.Appends,
        ).forEach { sort ->
            assertEquals(listOf(1L, 2L, 3L), tied.selectServants(sort, true, null).map { it.id }, sort.name)
            assertEquals(listOf(1L, 2L, 3L), tied.selectServants(sort, false, null).map { it.id }, sort.name)
        }
    }

    @Test fun reversingFlipsTheSortedValuesButNotMissingOnes() {
        ServantSort.entries.filter { it != ServantSort.Bond && it != ServantSort.Cost }.forEach { sort ->
            val up = ids(sort, false).filter { it != 4L }
            val down = ids(sort, true).filter { it != 4L }
            assertEquals(up.reversed(), down, sort.name)
        }
        assertEquals(4L, ids(ServantSort.Np, true).last())
        assertEquals(4L, ids(ServantSort.Np, false).last())
    }

    @Test fun nameIsTheOnlyColumnThatStartsAscending() {
        assertEquals(listOf(ServantSort.Name), ServantSort.entries.filter { !it.firstTapDescending })
        assertEquals(
            listOf("Name", "Cost", "Level", "Bond", "Np", "Skills", "Appends"),
            ServantSort.entries.map { it.name },
        )
    }

    @Test fun preservesHighestCollectionStatsAndMissingStatsStayNull() {
        val servants = dashboardData(
            dashboardState(
                "userSvtCollection" to """[
            {"svtId":10,"status":2,"treasureDeviceLv1":5,"skillLv1":10,"skillLv2":9,"skillLv3":8,"maxLv":120},
            {"svtId":11,"status":2}]
        """,
            ),
            dashboardNames(),
        ).servants!!
        assertEquals(5, servants.first().np)
        assertEquals(listOf(10L, 9L, 8L), servants.first().skills)
        assertEquals(120, servants.first().maxLevel)
        assertEquals("Beta", servants.last().name)
        assertNull(servants.last().bond)
        assertTrue(servants.last().skills.all { it == null })
    }

    @Test fun itemGroupsIncludeUnknownInOther() {
        assertEquals(InventoryGroup.Materials, inventoryGroup(6510, "skillLvUp"))
        listOf(6001L, 6108L, 6207L).forEach { assertEquals(InventoryGroup.Gems, inventoryGroup(it, "skillLvUp")) }
        assertEquals(InventoryGroup.Pieces, inventoryGroup(7001, "tdLvUp"))
        assertEquals(InventoryGroup.Pieces, inventoryGroup(7107, "tdLvUp"))
        assertEquals(InventoryGroup.Grails, inventoryGroup(6999, "skillLvUp"))
        assertEquals(InventoryGroup.Grails, inventoryGroup(7999, "tdLvUp"))
        assertEquals(InventoryGroup.Event, inventoryGroup(9000, "eventItem"))
        assertEquals(InventoryGroup.Other, inventoryGroup(6001, "futureType"))
        assertEquals(InventoryGroup.Other, inventoryGroup(6510, null))
        assertEquals(InventoryGroup.Other, inventoryGroup(1001, "svtCoin"))
        assertEquals(
            listOf(
                InventoryGroup.Grails,
                InventoryGroup.Materials,
                InventoryGroup.Gems,
                InventoryGroup.Pieces,
                InventoryGroup.Event,
                InventoryGroup.Coins,
                InventoryGroup.Other,
            ),
            InventoryGroup.entries,
        )
    }

    @Test fun dreamFiresAreFoundByTheirAtlasNameInAnyTypeAndJoinTheGrailGroup() {
        listOf("칼데아의 몽화", "カルデアの夢火", "カルデアの大夢火").forEach { name ->
            assertEquals(InventoryGroup.Grails, inventoryGroup(94000001, "skillLvUp", name), name)
            assertEquals(InventoryGroup.Grails, inventoryGroup(94000001, "tdLvUp", name), name)
            assertEquals(InventoryGroup.Grails, inventoryGroup(94000001, "futureType", name), name)
        }
        assertEquals(InventoryGroup.Materials, inventoryGroup(94000001, "skillLvUp", "Gear"))
        assertEquals(InventoryGroup.Materials, inventoryGroup(94000001, "skillLvUp", null))
        val names = dashboardNames().copy(
            itemData = mapOf(
                94000001L to AtlasBasic(94000001, "칼데아의 몽화", "skillLvUp"),
                6510L to AtlasBasic(6510, "Gear", "skillLvUp"),
            ),
        )
        val data = dashboardData(
            dashboardState("userItem" to """[{"itemId":6510,"num":2},{"itemId":94000001,"num":3}]"""),
            names,
        )
        assertEquals(
            listOf(6510L to InventoryGroup.Materials, 94000001L to InventoryGroup.Grails),
            data.inventory!!.map { it.id to it.group },
        )
    }

    @Test fun coinsFromUserSvtCoinJoinInventoryAfterUserItemsAndSkipZeroOrMissingSvtId() {
        val names = dashboardNames().copy(itemData = mapOf(6510L to AtlasBasic(6510, "Gear", "skillLvUp")))
        val data = dashboardData(
            dashboardState(
                "userItem" to """[{"itemId":6510,"num":2}]""",
                "userSvtCoin" to
                    """[{"svtId":10,"num":30},{"svtId":11,"num":0},{"svtId":12,"num":-5},{"num":15},{"svtId":"bad","num":10}]""",
            ),
            names,
        )
        assertEquals(
            listOf(
                DashboardItem(6510L, 2L, InventoryGroup.Materials),
                DashboardItem(1001L, 30L, InventoryGroup.Coins),
            ),
            data.inventory,
        )
    }

    @Test fun coinsSortByCountDescThenCollectionNoUnknownLastThenSvtId() {
        val data = dashboardData(
            dashboardState(
                "userSvtCoin" to """[
                {"svtId":999,"num":100},
                {"svtId":10,"num":100},
                {"svtId":12,"num":100},
                {"svtId":13,"num":250},
                {"svtId":5,"num":100},
                {"svtId":11,"num":100}
            ]""",
            ),
            dashboardNames(),
        )
        assertEquals(
            listOf(1301L, 1101L, 1001L, 501L, 1201L, 99901L),
            data.inventory!!.map { it.id },
        )
        assertTrue(data.inventory.all { it.group == InventoryGroup.Coins })
    }

    @Test fun coinsWithoutUserItemFormInventoryAndZeroOnlyCoinsStayNull() {
        val names = dashboardNames().copy(itemData = mapOf(6510L to AtlasBasic(6510, "Gear", "skillLvUp")))
        val coinsOnly = dashboardData(
            dashboardState(
                "userSvtCoin" to """[{"svtId":10,"num":5}]""",
            ),
            names,
        )
        assertEquals(listOf(DashboardItem(1001L, 5L, InventoryGroup.Coins)), coinsOnly.inventory)

        val zeroCoinsOnly = dashboardData(
            dashboardState(
                "userSvtCoin" to """[{"svtId":10,"num":0},{"num":3}]""",
            ),
            names,
        )
        assertNull(zeroCoinsOnly.inventory)

        val noCoins = dashboardData(
            dashboardState(
                "userItem" to """[{"itemId":6510,"num":2}]""",
            ),
            names,
        )
        assertEquals(listOf(DashboardItem(6510L, 2L, InventoryGroup.Materials)), noCoins.inventory)
    }

    @Test fun inventoryHidesZeroNegativeAndCurrenciesAlreadyShown() {
        val data = dashboardData(
            dashboardState(
                "userGame" to """[{"qp":100,"stone":2,"mana":3,"rarePri":4}]""",
                "userItem" to
                    """[{"itemId":1,"num":100},{"itemId":16,"num":1},{"itemId":100,"num":2},{"itemId":103,"num":3},
            {"itemId":5,"num":100},{"itemId":6,"num":1},{"itemId":7,"num":1},{"itemId":11,"num":1},
            {"itemId":6510,"num":2},{"itemId":6501,"num":0},{"itemId":6502,"num":-1},{"itemId":999,"num":1}]""",
            ),
            GameNameMap(),
        )
        assertEquals(listOf(6510L, 999L), data.inventory!!.map { it.id })
        assertEquals(setOf(1L, 2L, 3L, 18L, 16L, 100L, 103L, 4001L, 49L), data.resources.keys)
    }
    private fun teapotNames() = GameNameMap(
        itemData = mapOf(
            94065901L to AtlasBasic(94065901, "Tea A", "friendshipUpItem"),
            94065902L to AtlasBasic(
                94065902,
                "Tea B",
                "friendshipUpItem",
            ),
            94065903L to AtlasBasic(94065903, "Tea C", "friendshipUpItem"),
            46L to AtlasBasic(46, "Pure Prism", "purePri"),
        ),
    )

    @Test fun summonTicketsAndStormPodsAlwaysShownAfterOtherTiles() {
        val none = dashboardData(
            dashboardState("userGame" to """[{"qp":1}]""", "userItem" to """[{"itemId":100,"num":2}]"""),
            GameNameMap(),
        )
        assertEquals(listOf(1L, 100L, 4001L, 49L), none.resources.keys.toList())
        assertEquals(0L, none.resources[4001L])
        assertEquals(0L, none.resources[49L])
        val held = dashboardData(
            dashboardState("userItem" to """[{"itemId":49,"num":7},{"itemId":4001,"num":3}]"""),
            GameNameMap(),
        )
        assertEquals(listOf(4001L, 49L), held.resources.keys.toList())
        assertEquals(3L, held.resources[4001L])
        assertEquals(7L, held.resources[49L])
        assertTrue(held.inventory!!.isEmpty())
    }

    @Test fun teapotsSumAndUseIconOfLargestCountTiesToLargerId() {
        val items =
            """[{"itemId":94065901,"num":5},{"itemId":94065902,"num":9},{"itemId":94065903,"num":9},{"itemId":999,"num":1}]"""
        val data = dashboardData(dashboardState("userItem" to items), teapotNames())
        assertEquals(DashboardTeapots(23, 94065903L), data.teapots)
        assertEquals(listOf(999L), data.inventory!!.map { it.id })
        val single = dashboardData(
            dashboardState("userItem" to """[{"itemId":94065901,"num":5},{"itemId":94065902,"num":2}]"""),
            teapotNames(),
        )
        assertEquals(DashboardTeapots(7, 94065901L), single.teapots)
    }

    @Test fun teapotsShowZeroWithAKnownIconOnceTheItemListIsCapturedAndHiddenWithoutMetadata() {
        assertEquals(
            DashboardTeapots(0, 94065901L),
            dashboardData(dashboardState("userItem" to """[{"itemId":94065901,"num":0}]"""), teapotNames()).teapots,
        )
        assertEquals(
            DashboardTeapots(0, null),
            dashboardData(
                dashboardState("userItem" to "[]"),
                GameNameMap(itemData = mapOf(46L to AtlasBasic(46, "Pure Prism", "purePri"))),
            ).teapots,
        )
        assertNull(dashboardData(dashboardState("userGame" to """[{"qp":1}]"""), teapotNames()).teapots)
        val noMeta = dashboardData(dashboardState("userItem" to """[{"itemId":94065901,"num":5}]"""), GameNameMap())
        assertNull(noMeta.teapots)
        assertEquals(listOf(94065901L), noMeta.inventory!!.map { it.id })
    }

    @Test fun pureAndFootprintAreMaterialsByExplicitId() {
        assertEquals(InventoryGroup.Materials, inventoryGroup(46, "purePri"))
        assertEquals(InventoryGroup.Materials, inventoryGroup(2000, "commandCardPrmUp"))
        assertEquals(InventoryGroup.Materials, inventoryGroup(46, null))
        assertEquals(InventoryGroup.Other, inventoryGroup(2001, "commandCardPrmUp"))
        assertEquals(InventoryGroup.Other, inventoryGroup(47, "purePri"))
    }

    @Test fun missingTablesAndFieldsNeverBecomeZero() {
        val data = dashboardData(dashboardState(), GameNameMap())
        assertTrue(data.profile.isEmpty())
        assertTrue(data.resources.isEmpty())
        assertNull(data.storage)
        assertNull(data.servants)
        assertNull(data.inventory)
        assertNull(data.equips)
        assertNull(data.game)
        assertNull(data.freePaid)
    }

    @Test fun profileAllowlistNeverExposesBirthdayOrMessage() {
        val data = dashboardData(
            dashboardState(
                "userGame" to """[{"name":"Master","lv":10,"birthday":"secret","message":"private","costMax":50}]""",
                "tblUserGame" to """[{"createdAt":5,"friendPoint":42,"message":"private"}]""",
            ),
            GameNameMap(),
        )
        assertEquals(
            mapOf("name" to "Master", "lv" to "10", "costMax" to "50", "createdAt" to "5", "friendPoint" to "42"),
            data.profile,
        )
    }

    @Test fun mysticCodesSortByLevelMarkEquippedAndPreserveMissingLevel() {
        val data = dashboardData(
            dashboardState(
                "userGame" to """[{"userEquipId":2}]""",
                "userEquip" to """[{"equipId":1,"lv":3},{"equipId":2,"lv":10},{"equipId":3}]""",
            ),
            GameNameMap(),
        )
        assertEquals(listOf(2L, 1L, 3L), data.equips!!.map { it.id })
        assertTrue(data.equips!!.first().equipped)
        assertNull(data.equips!!.last().level)
    }

    @Test fun largeStateDashboardParsesTablesOnceAndCountsStorageWithoutFullTrees() = kotlinx.coroutines.runBlocking {
        val dir = java.nio.file.Files.createTempDirectory("dashboard-perf").toFile()
        try {
            val padding = "x".repeat(320)
            val rawTables = buildMap {
                put(
                    "userGame",
                    """[{"userId":"7001","name":"Synthetic","lv":150,"actMax":144,"actRecoverAt":1800003600,"qp":900000000,"stone":120,"freeStone":100,"chargeStone":20,"mana":5000,"rarePri":25,"svtKeep":700,"svtEquipKeep":700}]""",
                )
                put("tblUserGame", """[{"userId":"7001","friendPoint":250000,"createdAt":1500000000}]""")
                put(
                    "userItem",
                    (1..180).joinToString(",", "[", "]") {
                        """{"userId":"7001","itemId":${100 + it},"num":${it * 3},"pad":"$padding"}"""
                    },
                )
                put(
                    "userSvt",
                    (1..600).joinToString(",", "[", "]") {
                        """{"userId":"7001","id":${10_000 + it},"svtId":${if (it % 2 == 0) 10 else 30},"lv":90,"treasureDeviceLv1":5,"skillLv1":10,"skillLv2":10,"skillLv3":10,"pad":"$padding"}"""
                    },
                )
                put(
                    "userSvtCollection",
                    (1..300).joinToString(",", "[", "]") {
                        """{"userId":"7001","svtId":${if (it == 1) 10 else 100_000 + it},"status":2,"maxLv":90,"friendshipRank":10,"friendship":1000000,"pad":"$padding"}"""
                    },
                )
                put(
                    "userSvtStorage",
                    (1..200).joinToString(",", "[", "]") {
                        """{"userId":"7001","id":${20_000 + it},"svtId":10,"lv":1,"pad":"$padding"}"""
                    },
                )
                put(
                    "userEquip",
                    (1..30).joinToString(",", "[", "]") { """{"userId":"7001","id":$it,"equipId":1,"lv":10}""" },
                )
                put(
                    "userCommandCode",
                    (1..50).joinToString(",", "[", "]") { """{"userId":"7001","id":$it,"commandCodeId":$it}""" },
                )
                repeat(50) { table ->
                    put("other_$table", (1..30).joinToString(",", "[", "]") { """{"id":$it,"pad":"$padding"}""" })
                }
            }
            val state = AccountState(rawTables, "[]", snapshotTime = 1000, lastUpdateTime = 1000)
            assertEquals(200, state.objectCount("userSvtStorage"))
            assertEquals(600, state.objectCount("userSvt"))
            assertEquals(300, state.objectCount("userSvtCollection"))

            val cache = GameNames(dir, JpNamesFixture::download) { 1000 }
            cache.dashboard(emptyList(), hasJpAccount = false)

            val oldStart = System.nanoTime()
            val oldAtlas = cache.dashboard(listOf(state), hasJpAccount = false)
            val oldData = dashboardData(state, oldAtlas)
            val oldMs = (System.nanoTime() - oldStart) / 1_000_000.0

            val t0 = System.nanoTime()
            val tables = DashboardStateTables(state)
            val atlas = cache.dashboardTables(listOf(tables), hasJpAccount = false)
            val t1 = System.nanoTime()
            val data = dashboardData(tables, atlas)
            val t2 = System.nanoTime()

            assertEquals(oldData, data)
            assertEquals(600, data.storage!!.total)
            assertEquals(200, data.storage!!.secondStorage)
            val namesMs = (t1 - t0) / 1_000_000.0
            val projectMs = (t2 - t1) / 1_000_000.0
            println(
                "Dashboard large-state timing: separate=${"%.2f".format(
                    oldMs,
                )}ms, shared(names=${"%.2f".format(namesMs)}ms, projection=${"%.2f".format(projectMs)}ms)",
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun presentBoxSumsOrdersCountsRowsAndHandlesEmptyOrMissing() {
        assertNull(dashboardData(dashboardState(), GameNameMap()).presentBox)
        val empty = dashboardData(dashboardState("userPresentBox" to "[]"), GameNameMap()).presentBox
        assertEquals(DashboardPresentBox(0, emptyList()), empty)

        val rows = """[
            {"presentId":1,"giftType":1,"objectId":9770400,"num":5,"message":"hidden"},
            {"presentId":2,"giftType":2,"objectId":6510,"num":2},
            {"presentId":3,"giftType":2,"objectId":6501,"num":5},
            {"presentId":4,"giftType":2,"objectId":6510,"num":3},
            {"presentId":5,"giftType":1,"objectId":9770400,"num":5},
            {"presentId":6,"giftType":11,"objectId":300,"num":1},
            {"presentId":7,"giftType":1,"objectId":10,"num":0},
            {"presentId":8,"giftType":2,"num":4},
            {"presentId":9,"objectId":6510,"num":4},
            {"presentId":10,"giftType":2,"objectId":6510,"num":-1}
        ]"""
        val box = dashboardData(dashboardState("userPresentBox" to rows), GameNameMap()).presentBox!!
        assertEquals(10, box.totalCount)
        assertEquals(
            listOf(
                DashboardPresent(giftType = 2, objectId = 6501L, count = 5L),
                DashboardPresent(giftType = 2, objectId = 6510L, count = 5L),
                DashboardPresent(giftType = 1, objectId = 9770400L, count = 10L),
                DashboardPresent(giftType = 11, objectId = 300L, count = 1L),
            ),
            box.entries,
        )
    }

    @Test fun commandCodesCountOwnedStatus2AndUseAtlasTotalOnlyWhenPresent() {
        assertNull(dashboardData(dashboardState(), GameNameMap()).commandCodes)
        val state = dashboardState(
            "userCommandCodeCollection" to """[
                {"commandCodeId":1001,"status":1},
                {"commandCodeId":1002,"status":2},
                {"commandCodeId":1003,"status":2},
                {"commandCodeId":1004,"status":0}
            ]""",
        )
        val withoutList = dashboardData(state, GameNameMap()).commandCodes!!
        assertEquals(DashboardCommandCodes(ownedIds = listOf(1002L, 1003L), total = null), withoutList)

        val withList = dashboardData(
            state,
            GameNameMap(
                commandCodeData = mapOf(
                    1001L to AtlasBasic(1001, "A"),
                    1002L to AtlasBasic(1002, "B"),
                    1003L to AtlasBasic(1003, "C"),
                    1004L to AtlasBasic(1004, "D"),
                ),
            ),
        ).commandCodes!!
        assertEquals(DashboardCommandCodes(ownedIds = listOf(1002L, 1003L), total = 4), withList)
    }

    @Test fun classBoardsProjectMissingUnstartedLocksStartAndUnknownIds() {
        assertNull(dashboardData(dashboardState(), GameNameMap()).classBoards)
        assertEquals(
            emptyList(),
            dashboardData(dashboardState("userClassBoardSquare" to "[]"), GameNameMap()).classBoards,
        )

        val names = GameNameMap(
            classBoards = mapOf(
                1L to ClassBoardSummary(
                    id = 1L,
                    name = "세이버",
                    icon = "https://static.atlasacademy.io/KR/ClassIcons/1.png",
                    squareTotal = 2,
                    lockTotal = 1,
                    squareIds = setOf(101L, 102L),
                    lockIds = setOf(103L),
                ),
                2L to ClassBoardSummary(
                    id = 2L,
                    name = "아처",
                    icon = null,
                    squareTotal = 3,
                    lockTotal = 1,
                    squareIds = setOf(201L, 202L, 203L),
                    lockIds = setOf(204L),
                ),
            ),
        )
        val state = dashboardState(
            "userClassBoardSquare" to """[
                {"classBoardBaseId":1,"classBoardSquareIds":[101,101,103,999],"classBoardUnlockSquareIds":[103]},
                {"classBoardBaseId":9,"classBoardSquareIds":[901,902],"classBoardUnlockSquareIds":[903]}
            ]""",
        )
        val withSummary = dashboardData(state, names).classBoards!!
        assertEquals(
            listOf(
                DashboardClassBoard(
                    1L,
                    "세이버",
                    "https://static.atlasacademy.io/KR/ClassIcons/1.png",
                    acquired = 1,
                    unlockedLocks = 1,
                    squareTotal = 2,
                    lockTotal = 1,
                ),
                DashboardClassBoard(2L, "아처", null, acquired = 0, unlockedLocks = 0, squareTotal = 3, lockTotal = 1),
                DashboardClassBoard(
                    9L,
                    null,
                    null,
                    acquired = 2,
                    unlockedLocks = 1,
                    squareTotal = null,
                    lockTotal = null,
                ),
            ),
            withSummary,
        )

        val withoutSummary = dashboardData(state, GameNameMap()).classBoards!!
        assertEquals(
            listOf(
                DashboardClassBoard(
                    1L,
                    null,
                    null,
                    acquired = 3,
                    unlockedLocks = 1,
                    squareTotal = null,
                    lockTotal = null,
                ),
                DashboardClassBoard(
                    9L,
                    null,
                    null,
                    acquired = 2,
                    unlockedLocks = 1,
                    squareTotal = null,
                    lockTotal = null,
                ),
            ),
            withoutSummary,
        )
    }

    @Test fun summonsProjectFriendPointOtherSortAndRecentLogByLocalDate() {
        assertNull(dashboardData(dashboardState(), GameNameMap()).summons)

        val seoul = TimeZone.getTimeZone("Asia/Seoul")
        val names = GameNameMap(
            gachas = mapOf(
                1L to GachaSummary(1L, "일일 프렌드 포인트", "friendPoint", 1600000000L, 4102444799L),
                2L to GachaSummary(2L, "이벤트 프렌드 포인트", "friendPoint", 1700000000L, 1700864000L),
                10L to GachaSummary(10L, "오래된 픽업", "stone", 1700000000L, 1700864000L),
                20L to GachaSummary(20L, "최신 픽업", "stone", 1710000000L, 1710864000L),
                30L to GachaSummary(30L, "유료 확정", "chargeStone", 1705000000L, 1705864000L),
            ),
        )
        val state = dashboardState(
            "userGacha" to """[
                {"gachaId":1,"num":500},
                {"gachaId":2,"num":120},
                {"gachaId":10,"num":11},
                {"gachaId":20,"num":11},
                {"gachaId":30,"num":11},
                {"gachaId":40,"num":22},
                {"gachaId":50,"num":11},
                {"gachaId":60,"num":0}
            ]""",
            "userGachaDrawLog" to """[
                {"gachaId":10,"drawAt":1700002800},
                {"gachaId":10,"drawAt":1700053200},
                {"gachaId":20,"drawAt":1700089200}
            ]""",
        )

        val projected = dashboardData(state, names, seoul).summons!!
        assertEquals(620L, projected.friendPointTotal)
        assertEquals(
            listOf(40L, 20L, 30L, 10L, 50L),
            projected.otherSummons.map { it.id },
        )
        assertEquals(
            listOf(
                DashboardSummonLog("2023-11-16", 20L, "최신 픽업", 1),
                DashboardSummonLog("2023-11-15", 10L, "오래된 픽업", 2),
            ),
            projected.recentLog,
        )

        val noSummary = dashboardData(state, GameNameMap(), seoul).summons!!
        assertEquals(500L, noSummary.friendPointTotal)
        assertEquals(listOf(2L, 40L, 10L, 20L, 30L, 50L), noSummary.otherSummons.map { it.id })
        assertEquals(null, noSummary.recentLog[0].name)

        val logOnly = dashboardData(
            dashboardState("userGachaDrawLog" to """[{"gachaId":20,"drawAt":1700089200}]"""),
            names,
            seoul,
        ).summons!!
        assertNull(logOnly.friendPointTotal)
        assertTrue(logOnly.otherSummons.isEmpty())
        assertEquals(1, logOnly.recentLog.size)
    }

    private val bondCurve = listOf(
        3000L, 9125L, 15250L, 21375L, 27500L, 310000L, 610000L, 930000L, 1270000L, 1640000L, 2730000L, 3960000L,
        5320000L, 6820000L, 8460000L, 13460000L,
    )
    private val bondTable = ServantBondTable(listOf(1L, 2L, 4L, 5L, 7L).associateWith { bondCurve })
    private val bondRows get() = listOf(
        servant(1, 3, 10, 2_700_000, 100),
        servant(2, 3, 10, 2_000_000, 100),
        servant(99, 3, 10, 2_500_000, 100),
        servant(4, 3, 15, 13_460_000, 100).copy(bondExceed = 5),
        servant(5, 3, 14, 8_000_000, 100),
        servant(98, 3, 14, 8_300_000, 100),
        servant(7, 3, null, null, 100),
    )

    @Test fun bondSortDescendingIsLevelThenPointsWithinTheLevelWithUnknownPointsLast() {
        assertEquals(
            listOf(4L, 5L, 98L, 1L, 2L, 99L, 7L),
            bondRows.reversed().selectServants(ServantSort.Bond, true, null, bondTable).map { it.id },
        )
    }

    @Test fun bondSortAscendingIsTheExactReverseWithinEachLevel() {
        assertEquals(
            listOf(99L, 2L, 1L, 98L, 5L, 4L, 7L),
            bondRows.selectServants(ServantSort.Bond, false, null, bondTable).map { it.id },
        )
    }

    @Test fun bondSortPutsACappedServantAfterOthersWithPointsInItsLevelAndReversesExactly() {
        val rows = listOf(
            servant(1, 3, 13, 5_900_000, 100).copy(bondExceed = 5),
            servant(2, 3, 13, 5_400_000, 100).copy(bondExceed = 3),
            servant(4, 3, 13, 5_600_000, 100).copy(bondExceed = 5),
        )
        assertEquals(listOf(1L, 4L, 2L), rows.selectServants(ServantSort.Bond, true, null, bondTable).map { it.id })
        assertEquals(listOf(2L, 4L, 1L), rows.selectServants(ServantSort.Bond, false, null, bondTable).map { it.id })
    }

    @Test fun bondSortPutsACappedServantBeforeOneWithUnknownPointsInTheSameLevel() {
        val rows = listOf(
            servant(99, 3, 13, 5_900_000, 100).copy(bondExceed = 5),
            servant(2, 3, 13, 5_400_000, 100).copy(bondExceed = 3),
        )
        assertEquals(listOf(2L, 99L), rows.selectServants(ServantSort.Bond, true, null, bondTable).map { it.id })
    }

    @Test fun aServantAtLevelFifteenIsNotCappedWithoutTheExceedCount() {
        assertFalse(servant(1, 3, 15, 13_460_000, 100).bondMax)
        assertTrue(servant(1, 3, 15, 13_460_000, 100).copy(bondExceed = 5).bondMax)
    }

    @Test fun aServantIsCappedOnlyAtTenPlusItsExceedCountAndMashAtFivePlus() {
        assertFalse(servant(1, 3, 12, 0, 100).copy(bondExceed = 3).bondMax)
        assertTrue(servant(1, 3, 13, 0, 100).copy(bondExceed = 3).bondMax)
        assertFalse(servant(800100, 3, 7, 0, 100).copy(bondExceed = 3).bondMax)
        assertTrue(servant(800100, 3, 8, 0, 100).copy(bondExceed = 3).bondMax)
    }

    @Test fun bondSortKeepsEqualPointsInTheSharedTieOrder() {
        val tied = listOf(
            servant(2, 3, 10, 2_700_000, 100),
            servant(1, 5, 10, 2_700_000, 100),
        )
        val table = ServantBondTable(mapOf(1L to bondCurve, 2L to bondCurve))
        assertEquals(listOf(1L, 2L), tied.selectServants(ServantSort.Bond, true, null, table).map { it.id })
        assertEquals(listOf(1L, 2L), tied.selectServants(ServantSort.Bond, false, null, table).map { it.id })
    }

    @Test fun theBondCapReadsTheExceedCountFromTheCollectionRow() {
        val state = dashboardState(
            "userSvtCollection" to
                """[{"svtId":10,"status":2,"friendshipRank":13,"friendship":5520000,"friendshipExceedCount":3}]""",
        )
        val data = dashboardData(state, dashboardNames())
        assertEquals(3L, data.servants!!.single { it.id == 10L }.bondExceed)
        assertTrue(data.servants!!.single { it.id == 10L }.bondMax)
    }
}
