package io.github.fate_grand_automata.capture.archive

import io.github.fate_grand_automata.capture.AtlasBasic
import io.github.fate_grand_automata.capture.DailyServants
import io.github.fate_grand_automata.capture.DailySummaryRow
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.scripts.capture.AccountState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ArchiveObservationTest {
    private val names = GameNameMap(
        itemData = mapOf(
            715L to AtlasBasic(715, "素材", "skillLvUp"),
            990L to AtlasBasic(990, "이벤트", "eventItem"),
            995L to AtlasBasic(995, "티포트", "friendshipUpItem"),
        ),
        servantData = mapOf(
            100L to AtlasBasic(100, "세이버", "normal", "saber", 5),
            101L to AtlasBasic(101, "세이버", "normal", "saber", 4),
            102L to AtlasBasic(102, "装備", "servantEquip"),
        ),
    )
    private val tables = mapOf(
        "userGame" to
            """[{"lv":154,"name":"private","friendCode":"ignore","qp":101,"stone":25,"freeStone":18,"chargeStone":7,"exp":500,"actMax":143,"actRecoverAt":1797191400}]""",
        "tblUserGame" to """[{"friendPoint":180}]""",
        "userItem" to
            """[{"itemId":100,"num":1},{"itemId":101,"num":3},{"itemId":104,"num":2},{"itemId":102,"num":4},{"itemId":715,"num":10},{"itemId":990,"num":0},{"itemId":995,"num":13},{"itemId":6,"num":25}]""",
        "userLogin" to """[{"totalLoginCount":1001}]""",
        "userSvt" to
            """[{"svtId":100,"id":1,"lv":80,"treasureDeviceLv1":2},{"svtId":101,"id":2,"lv":40,"treasureDeviceLv1":1}]""",
        "userSvtCollection" to
            """[{"status":2,"svtId":100,"friendship":250,"friendshipRank":3},{"status":2,"svtId":101,"friendship":400,"friendshipRank":5},{"status":2,"svtId":102,"friendship":50,"friendshipRank":4}]""",
        "userSvtCoin" to """[{"svtId":101,"num":11},{"svtId":100,"num":0}]""",
    )
    private fun day(input: Map<String, String> = tables) = archiveDay(
        AccountState(input, "[]", snapshotTime = 1_797_188_400, lastUpdateTime = 1_797_188_400),
        names,
    )

    @Test fun unknownCollectionEntriesDoNotHideKnownServantTotals() {
        val entries = tables.getValue("userSvtCollection").replace("102", """999,"friendshipExceedCount":4""")
        val input = tables + ("userSvtCollection" to entries)
        val result = day(input)
        assertEquals(true, result.needsBondResolution)
        assertEquals(4L, result.bondExceeds()[999L])
        assertEquals(650L, result.values["bond"])
        assertEquals(8L, result.values["rankSum"])
        val restored = result.copy(values = emptyMap()).resolveBonds(names)
        assertEquals(650L, restored.values["bond"])
        assertEquals(8L, restored.values["rankSum"])
        assertEquals(setOf(100L, 101L), restored.bonds?.keys)
        val updated = names.copy(
            servantData =
            names.servantData + (999L to AtlasBasic(999, "シールダー", "heroine", "shielder")),
        )
        assertEquals(700L, result.resolveBonds(updated).values["bond"])
    }

    @Test fun zeroOnlyUnknownRowsDoNotRequireUnnecessaryDetailReads() {
        val input = """[{"status":2,"svtId":100,"friendship":10,"friendshipRank":2},
            {"status":2,"svtId":999,"friendship":0,"friendshipRank":0}]"""
        val record = day(tables + ("userSvtCollection" to input))
        assertEquals(false, record.needsBondResolution)
        assertEquals(10L, record.values["bond"])
        assertEquals(2L, record.values["rankSum"])
    }

    @Test fun bondCapsSurviveTheExistingPackAndUnknownCapsStayUnknown() {
        val source = tables.getValue(
            "userSvtCollection",
        ).replace("""{"status":2,"svtId":100""", """{"status":2,"svtId":100,"friendshipExceedCount":0""")
        val result = day(tables + ("userSvtCollection" to source))
        val owner = checkNotNull(ArchiveOwner.of("KR", "test"))
        val row = ArchiveRecord.day(result).project("summary")
        val pack = ArchivePack(1, owner, row.date.take(7), "summary", listOf(row))
        val read = checkNotNull(ArchivePack.decode(pack.bytes().inputStream()).rows.single().day)
        assertEquals(mapOf(100L to 0L), read.bondExceeds())
        assertEquals(emptyMap(), day().bondExceeds())
    }

    @Test fun missingNpLeavesOnlyAffectedTotalsUnknown() {
        val missing = day(tables - "userSvt")
        assertEquals(2L, missing.values["owned"])
        assertEquals(650L, missing.values["bond"])
        assertNull(missing.values["np"])
        assertNull(missing.values["star5"])
        val partial = day(tables + ("userSvt" to """[{"svtId":100,"treasureDeviceLv1":2}]"""))
        assertNull(partial.values["np"])
        assertEquals(2L, partial.values["star5"])
    }

    @Test fun observedFieldsPreserveRealZerosClassAndSeparateCurrencies() {
        val result = day()
        assertEquals("2026-12-14", result.date)
        assertEquals(mapOf(715L to 10L, 990L to 0L), result.items)
        assertEquals(mapOf(101L to 11L, 100L to 0L), result.coins)
        assertEquals(ArchiveBond(250, 3, "saber"), result.bonds?.get(100))
        assertEquals(setOf(100L, 101L), result.bonds?.keys)
        val wanted = mapOf(
            "level" to 154L, "fp" to 180L, "exp" to 500L, "maxAp" to 143L,
            "recovery" to 479L, "owned" to 2L, "star5" to 2L, "np" to 3L, "free" to 18L,
            "paid" to 7L, "apples" to 10L, "bond" to 650L, "rankSum" to 8L, "mats" to 10L, "login" to 1001L,
            "2" to 25L, "1" to 101L, "teapots" to 13L, "100" to 1L, "101" to 3L, "104" to 2L, "102" to 4L,
        )
        assertNull(result.values["ap"])
        for ((key, value) in wanted) assertEquals(value, result.values[key], key)
    }

    @Test fun unsupportedFieldsAreUnknownRatherThanZeroOrTheLatestLevel() {
        val partial = day(tables - "userSvtCollection" - "userGame" - "userSvtCoin" - "userLogin")
        assertNull(partial.bonds)
        assertNull(partial.coins)
        for (key in listOf(
            "level",
            "bond",
            "rankSum",
            "login",
            "recovery",
            "1",
            "2",
        )) {
            assertFalse(key in partial.values, key)
        }
        val noItems = day(tables - "userItem")
        assertNull(noItems.items)
        assertNull(noItems.values["100"])
        assertNull(noItems.values["apples"])
        val empty = day(tables + ("userItem" to "[]"))
        assertEquals(0L, empty.values["recovery"])
        assertEquals(0L, empty.values["apples"])
        val huge = day(tables + ("userItem" to """[{"itemId":100,"num":9223372036854775807},{"itemId":101,"num":1}]"""))
        assertNull(huge.values["recovery"])
        assertNull(huge.values["apples"])
    }

    @Test fun priorBondLevelsAreNeverReportedAsBondPoints() {
        val old = DailySummaryRow(
            "2026-12-14",
            1_797_188_400,
            mapOf("1" to 58),
            mapOf("100" to 2),
            DailyServants(7, 4, 11, 8),
            mapOf("715" to 8),
        )
        val result = archiveLegacyDay(old, names)
        assertEquals(8L, result.values["rankSum"])
        assertEquals(8L, result.items?.get(715))
        assertNull(result.values["bond"])
        assertNull(result.values["recovery"])
        assertNull(result.coins)
        assertNull(result.bonds)
    }

    @Test fun coldAtlasCacheKeepsKnownBondReadingsUntilTypesCanBeResolved() {
        val cold =
            archiveDay(
                AccountState(tables, "[]", snapshotTime = 1_797_188_400, lastUpdateTime = 1_797_188_400),
                GameNameMap(),
            )
        assertEquals(250L, cold.bonds?.get(100L)?.points)
        assertNull(cold.values["bond"])
        val ready = cold.resolveBonds(names)
        assertEquals(650L, ready.values["bond"])
        assertEquals(8L, ready.values["rankSum"])
        assertEquals(setOf(100L, 101L), ready.bonds?.keys)
        assertEquals("saber", ready.bonds?.get(100L)?.className)
    }
}
