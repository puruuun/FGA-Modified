package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SupportListFilterBondTest {
    private fun slot(svt: Long, user: Long, deck: Int = 1, cls: Int = 1) =
        """{"userId":555,"supportDeckId":$deck,"classId":$cls,"userSvtId":$user,"svtId":$svt,"limitCount":4,
        "dispLimitCount":4,"imageLimitCount":1,"commandCardLimitCount":1,"iconLimitCount":1,"portraitLimitCount":1,
        "lv":90,"skillLv1":10,"skillLv2":10,"skillLv3":10,"treasureDeviceLv":5,"exceedCount":0,"grandSvt":0,
        "afterTransformSvtInfo":null,"appendPassiveSkill":[],"commandCode":[],"commandCardParam":[1,2,3,4,5],
        "equipTarget1":null,"script":{},"updatedAt":1}"""

    private fun grandSlot(svt: Long, user: Long) =
        """{"userId":555,"userSvtId":$user,"svtId":$svt,"limitCount":4,"dispLimitCount":4,"lv":120,
        "skillLv1":10,"skillLv2":10,"skillLv3":10,"treasureDeviceLv":5,"grandSvt":1,"grandGraphId":10001,
        "afterTransformSvtInfo":null,"appendPassiveSkill":[],"commandCode":[],"equipTarget1":null,"equipTarget2":null,
        "equipTarget3":null,"script":{},"updatedAt":1}"""

    private fun rows(totals: Map<Int, Long>) = totals.entries.flatMap { (cls, total) ->
        listOf(
            """{"classId":$cls,"type":1,"typeVal":62}""",
            """{"classId":$cls,"type":2,"typeVal":$total}""",
            """{"classId":$cls,"type":3,"typeVal":4}""",
            """{"classId":$cls,"type":4,"typeVal":480}""",
            """{"classId":$cls,"type":5,"typeVal":120}""",
        )
    }.joinToString(",", "[", "]")

    private fun follower(
        id: String,
        main: List<String> = emptyList(),
        grand: List<String> = emptyList(),
        statistics: String? = "[]",
        type: Int = 1,
    ) = """{"type":$type,"userId":"$id","userName":"","mainSupportDeckIds":[1,2,3],"eventSupportDeckIds":[],""" +
        """"userSvtLeaderHash":[${(main.ifEmpty { listOf(slot(0, 0)) }).joinToString(",")}],""" +
        """"eventUserSvtLeaderHash":[],"userSvtGrandHash":[${grand.joinToString(",")}]""" +
        (statistics?.let { ""","followerClassStatistics":$it""" } ?: "") + "}"

    private fun body(vararg followers: String) =
        """{"response":[{"resCode":"00"}],"cache":{"replaced":{},"updated":{"userFollower":[{"userId":"me",""" +
            """"followerInfo":[${followers.joinToString(",")}]}]}},"sign":""}"""

    private fun parse(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun infos(root: JsonObject) = root["cache"]!!.jsonObject["updated"]!!.jsonObject["userFollower"]!!.jsonArray
        .flatMap { it.jsonObject["followerInfo"]!!.jsonArray }.map { it.jsonObject }

    private fun ids(root: JsonObject) = infos(root).map { it["userId"]!!.jsonPrimitive.content }

    private fun filledGrand(info: JsonObject) =
        info["userSvtGrandHash"]!!.jsonArray.map { it.jsonObject["svtId"]!!.jsonPrimitive.long }.filter { it > 0 }

    private fun filledNormal(info: JsonObject) =
        info["userSvtLeaderHash"]!!.jsonArray.map { it.jsonObject["svtId"]!!.jsonPrimitive.long }.filter { it > 0 }

    private val saber = 100100L
    private val archer = 200100L
    private val avenger = 1100100L
    private val ruler = 900100L
    private val foreigner = 2500100L
    private val noGroup = 9900100L
    private val classes = mapOf(saber to 1, archer to 2, avenger to 11, ruler to 9, foreigner to 25, noGroup to 99)

    private fun bond(min: Int, servants: Set<Long> = emptySet(), grand: Boolean = true) = SupportListCriteria(
        servantIds = servants,
        grandServant = grand,
        servantClassIds = classes,
        grandBondTotalMin = min,
    )

    private val thresholdList = body(
        follower("t179", grand = listOf(grandSlot(saber, 1)), statistics = rows(mapOf(1 to 179L, 2 to 300L))),
        follower("t180", grand = listOf(grandSlot(saber, 2)), statistics = rows(mapOf(1 to 180L))),
        follower("t199", grand = listOf(grandSlot(saber, 3)), statistics = rows(mapOf(1 to 199L))),
        follower("t200", grand = listOf(grandSlot(saber, 4)), statistics = rows(mapOf(1 to 200L))),
    )

    @Test fun aGrandSlotPassesTheThresholdOf180FromExactly180() {
        val (root, counts) = SupportListFilter.filter(parse(thresholdList), bond(180))!!
        assertEquals(listOf("t180", "t199", "t200"), ids(root))
        assertFalse(counts.bondSkipped)
    }

    @Test fun aGrandSlotPassesTheThresholdOf200FromExactly200() {
        val (root, counts) = SupportListFilter.filter(parse(thresholdList), bond(200))!!
        assertEquals(listOf("t200"), ids(root))
        assertEquals(4, counts.followersBefore)
        assertEquals(1, counts.followersAfter)
    }

    @Test fun aNormalSlotWithALowTotalStillPassesWhenTheOtherConditionsPass() {
        val text = body(
            follower(
                "low",
                main = listOf(slot(archer, 10)),
                grand = listOf(grandSlot(archer, 11)),
                statistics = rows(mapOf(2 to 10L)),
            ),
            follower("other", main = listOf(slot(saber, 12)), statistics = rows(mapOf(1 to 250L))),
        )
        val (root, _) = SupportListFilter.filter(parse(text), bond(180, servants = setOf(archer), grand = false))!!
        val kept = infos(root).single()
        assertEquals("low", kept["userId"]!!.jsonPrimitive.content)
        assertEquals(listOf(archer), filledNormal(kept))
        assertEquals(emptyList(), filledGrand(kept))
    }

    @Test fun aListWithoutStatisticsSkipsTheBondConditionButKeepsTheOthers() {
        val text = body(
            follower("wanted", grand = listOf(grandSlot(saber, 1)), statistics = "[]"),
            follower("unwanted", grand = listOf(grandSlot(archer, 2)), statistics = "[]"),
            follower("absent", grand = listOf(grandSlot(saber, 3)), statistics = null),
            follower("nullRows", grand = listOf(grandSlot(saber, 4)), statistics = "null"),
        )
        val (root, counts) = SupportListFilter.filter(parse(text), bond(200, servants = setOf(saber)))!!
        assertEquals(listOf("wanted", "absent", "nullRows"), ids(root))
        assertEquals(listOf(saber), filledGrand(infos(root).first()))
        assertTrue(counts.bondSkipped)
    }

    @Test fun aListWithoutStatisticsAndOnlyTheBondConditionIsLeftAlone() {
        val text = body(follower("a", grand = listOf(grandSlot(saber, 1)), statistics = "[]"))
        assertNull(SupportListFilter.filter(parse(text), SupportListCriteria(grandBondTotalMin = 180)))
    }

    @Test fun aFollowerWithoutTheRowOfTheSlotsClassFailsWhenTheListHasStatistics() {
        val text = body(
            follower("has", grand = listOf(grandSlot(saber, 1)), statistics = rows(mapOf(1 to 200L))),
            follower("otherClass", grand = listOf(grandSlot(saber, 2)), statistics = rows(mapOf(2 to 250L))),
            follower("empty", grand = listOf(grandSlot(saber, 3)), statistics = "[]"),
            follower("absent", grand = listOf(grandSlot(saber, 4)), statistics = null),
        )
        val (root, counts) = SupportListFilter.filter(parse(text), bond(180))!!
        assertEquals(listOf("has"), ids(root))
        assertFalse(counts.bondSkipped)
    }

    @Test fun aServantWithoutAKnownClassFailsTheBondCondition() {
        val text = body(
            follower("known", grand = listOf(grandSlot(saber, 1)), statistics = rows(mapOf(1 to 200L))),
            follower("unknown", grand = listOf(grandSlot(800100, 2)), statistics = rows(mapOf(1 to 200L, 8 to 200L))),
        )
        val (root, _) = SupportListFilter.filter(parse(text), bond(180))!!
        assertEquals(listOf("known"), ids(root))
    }

    @Test fun anExtraOneServantIsJudgedByTheSumOverShielderRulerAvengerAndMoonCancer() {
        val group = mapOf(8 to 50L, 9 to 60L, 11 to 40L, 23 to 30L)
        val text = body(
            follower(
                "sum180",
                grand = listOf(grandSlot(avenger, 1)),
                statistics = rows(group + (1 to 500L) + (10 to 500L)),
            ),
            follower(
                "sum179",
                grand = listOf(grandSlot(avenger, 2)),
                statistics = rows(group + (23 to 29L) + (1 to 500L)),
            ),
            follower("rulerSum180", grand = listOf(grandSlot(ruler, 3)), statistics = rows(group)),
        )
        val (root, _) = SupportListFilter.filter(parse(text), bond(180))!!
        assertEquals(listOf("sum180", "rulerSum180"), ids(root))
    }

    @Test fun anExtraTwoServantIsJudgedByTheSumOverItsSixClasses() {
        val group = mapOf(10 to 40L, 25 to 40L, 28 to 40L, 33 to 40L, 38 to 20L, 40 to 20L)
        val text = body(
            follower("sum200", grand = listOf(grandSlot(foreigner, 1)), statistics = rows(group + (11 to 500L))),
            follower(
                "sum199",
                grand = listOf(grandSlot(foreigner, 2)),
                statistics = rows(group + (40 to 19L) + (8 to 500L)),
            ),
        )
        val (root, counts) = SupportListFilter.filter(parse(text), bond(200))!!
        assertEquals(listOf("sum200"), ids(root))
        assertEquals(listOf(foreigner), filledGrand(infos(root).single()))
        assertEquals(1, counts.followersAfter)
    }

    @Test fun aMissingClassRowOfTheGroupCountsAsZero() {
        val text = body(
            follower("twoRows", grand = listOf(grandSlot(avenger, 1)), statistics = rows(mapOf(9 to 100L, 11 to 100L))),
            follower("oneRow", grand = listOf(grandSlot(avenger, 2)), statistics = rows(mapOf(11 to 179L))),
            follower("none", grand = listOf(grandSlot(avenger, 3)), statistics = "[]"),
        )
        val (root, counts) = SupportListFilter.filter(parse(text), bond(180))!!
        assertEquals(listOf("twoRows"), ids(root))
        assertEquals(listOf(avenger), filledGrand(infos(root).single()))
        assertEquals(1, counts.followersAfter)
    }

    @Test fun aClassWithoutAGrandGroupFails() {
        val text = body(
            follower("grouped", grand = listOf(grandSlot(avenger, 1)), statistics = rows(mapOf(11 to 200L))),
            follower(
                "ungrouped",
                grand = listOf(grandSlot(noGroup, 2)),
                statistics = rows(mapOf(99 to 500L, 11 to 500L)),
            ),
        )
        val (root, counts) = SupportListFilter.filter(parse(text), bond(180))!!
        assertEquals(listOf("grouped"), ids(root))
        assertEquals(1, counts.followersAfter)
    }

    @Test fun eachGrandSlotIsJudgedByItsOwnClass() {
        val text = body(
            follower(
                "mixed",
                grand = listOf(grandSlot(saber, 1), grandSlot(archer, 2)),
                statistics = rows(mapOf(1 to 150L, 2 to 220L)),
            ),
            follower("none", grand = listOf(grandSlot(saber, 3)), statistics = rows(mapOf(1 to 100L))),
        )
        val (root, _) = SupportListFilter.filter(parse(text), bond(180))!!
        assertEquals(listOf("mixed"), ids(root))
        assertEquals(listOf(archer), filledGrand(infos(root).single()))
    }

    private fun malformed(statistics: String) = body(
        follower("good", grand = listOf(grandSlot(saber, 1)), statistics = rows(mapOf(1 to 200L))),
        follower("odd", grand = listOf(grandSlot(saber, 2)), statistics = statistics),
        follower("low", grand = listOf(grandSlot(saber, 3)), statistics = rows(mapOf(1 to 10L))),
    )

    private val malformedStatistics = listOf(
        "\"rows\"",
        "{\"classId\":1}",
        "[1]",
        "[{\"classId\":1,\"type\":2,\"typeVal\":\"200\"}]",
        "[{\"classId\":\"1\",\"type\":2,\"typeVal\":200}]",
        "[{\"classId\":1,\"type\":\"2\",\"typeVal\":200}]",
        "[{\"classId\":1,\"type\":2,\"typeVal\":200.5}]",
        "[{\"classId\":1,\"type\":2}]",
        "[{\"classId\":1,\"type\":2,\"typeVal\":null}]",
        "[{\"classId\":1,\"type\":2,\"typeVal\":200},{\"classId\":1,\"type\":2,\"typeVal\":190}]",
    )

    @Test fun malformedStatisticsLeaveTheWireUntouched() {
        for (statistics in malformedStatistics) {
            val wire = malformed(statistics).toByteArray(Charsets.UTF_8)
            assertNull(SupportListFilter.apply(wire, null, bond(180)), statistics)
        }
    }

    @Test fun theMalformedFixturesAreFilteredOnceTheirStatisticsAreWellFormed() {
        val wire = malformed(rows(mapOf(1 to 200L))).toByteArray(Charsets.UTF_8)
        val filtered = assertNotNull(SupportListFilter.apply(wire, null, bond(180)))
        assertEquals(listOf("good", "odd"), ids(parse(String(filtered.wire, Charsets.UTF_8))))
    }

    @Test fun malformedStatisticsDoNotMatterWhileTheBondConditionIsOff() {
        val wire = malformed("\"rows\"").toByteArray(Charsets.UTF_8)
        val filtered = assertNotNull(SupportListFilter.apply(wire, null, bond(0, servants = setOf(archer))))
        assertEquals(listOf("good"), ids(parse(String(filtered.wire, Charsets.UTF_8))))
        assertTrue(filtered.counts.followersAfter == 0 && filtered.counts.placeholderKept)
    }

    @Test fun theBondConditionAloneIsACondition() {
        assertTrue(SupportListCriteria(grandBondTotalMin = 180).hasConditions)
        assertFalse(SupportListCriteria().hasConditions)
    }
}
