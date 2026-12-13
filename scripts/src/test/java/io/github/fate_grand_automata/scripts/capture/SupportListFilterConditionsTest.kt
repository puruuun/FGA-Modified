package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// #685
class SupportListFilterConditionsTest {
    private data class Svt(
        val id: Long,
        val limit: Int = 4,
        val disp: Int = 3,
        val skills: List<Int> = listOf(10, 10, 10),
        val appends: List<Pair<Long, Int?>> = emptyList(),
        val np: Int = 5,
        val ce: Long = 0,
        val ceLimit: Int = 4,
        val ce2: Long = 0,
        val ce2Limit: Int = 0,
    )

    private fun slot(svt: Svt, deck: Int, cls: Int): String {
        val appends = svt.appends.joinToString(",") { (id, lv) -> """{"skillId":$id,"skillLv":${lv ?: "null"}}""" }
        return """{"afterTransformSvtInfo":null,"dispLimitCount":${svt.disp},"imageLimitCount":${svt.disp},""" +
            """"equipTarget1":{"userId":9,"svtId":${svt.ce},"limitCount":${svt.ceLimit},"lv":100},""" +
            """"equipTarget2":{"svtId":${svt.ce2},"limitCount":${svt.ce2Limit}},""" +
            """"commandCardParam":[1,2,3,4,5],"appendPassiveSkill":[$appends],"script":{},""" +
            """"userId":555,"supportDeckId":$deck,"classId":$cls,"svtId":${svt.id},"limitCount":${svt.limit},""" +
            """"lv":90,""" +
            """"skillLv1":${svt.skills[0]},"skillLv2":${svt.skills[1]},"skillLv3":${svt.skills[2]},"treasureDeviceLv":${svt.np},"updatedAt":1}"""
    }

    private fun empty(deck: Int, cls: Int) =
        slot(Svt(0, limit = 0, disp = 1, skills = listOf(0, 0, 0), np = 0, ceLimit = 0), deck, cls)

    private fun follower(id: String, svt: Svt?, type: Int = 1, boards: String? = null): String {
        val hash = (1..3).flatMap { d ->
            (0..8).map { c -> if (d == 1 && c == 1 && svt != null) slot(svt, d, c) else empty(d, c) }
        }
        val boardPart = boards?.let { ""","userClassBoardInfo":$it""" }.orEmpty()
        return """{"type":$type,"userId":"$id","userSvtLeaderHash":[${hash.joinToString(",")}],""" +
            """"eventUserSvtLeaderHash":[],"userSvtGrandHash":[]$boardPart}"""
    }

    private fun body(vararg followers: String) =
        """{"response":[],"cache":{"updated":{"userFollower":[{"followerInfo":[${followers.joinToString(
            ",",
        )}]}]},"serverTime":1}}"""

    private fun kept(text: String, criteria: SupportListCriteria): List<String>? {
        val r = SupportListFilter.apply(text.toByteArray(), null, criteria) ?: return null
        val root = Json.parseToJsonElement(String(r.wire)).jsonObject
        val infos = root["cache"]!!.jsonObject["updated"]!!.jsonObject["userFollower"]!!.jsonArray[0].jsonObject[
            "followerInfo",
        ] as JsonArray
        return infos.map { it.jsonObject["userId"]!!.jsonPrimitive.content }
    }

    @Test fun anyServantWithoutAServantListKeepsEveryFilledSlot() {
        assertEquals(
            listOf("a"),
            kept(
                body(follower("a", Svt(100)), follower("n", Svt(200), type = 2)),
                SupportListCriteria(friendsOnly = true),
            ),
        )
        assertEquals(
            listOf("a", "n"),
            kept(
                body(follower("a", Svt(100)), follower("n", Svt(200), type = 2), follower("e", null)),
                SupportListCriteria(skillsMax = listOf(true, false, false)),
            ),
        )
    }

    @Test fun ceAnyOfWithMlb() {
        val c = SupportListCriteria(ceIds = setOf(7), ceMlb = true)
        val text = body(
            follower("mlb", Svt(100, ce = 7, ceLimit = 4)),
            follower("notMlb", Svt(100, ce = 7, ceLimit = 3)),
            follower("ce2Mlb", Svt(100, ce = 8, ce2 = 7, ce2Limit = 4)),
            follower("other", Svt(100, ce = 8, ceLimit = 4)),
        )
        assertEquals(listOf("mlb", "ce2Mlb"), kept(text, c))
        assertEquals(listOf("mlb", "notMlb", "ce2Mlb"), kept(text, c.copy(ceMlb = false)))
    }

    @Test fun finalAscension() {
        val text = body(follower("final", Svt(100, limit = 4)), follower("third", Svt(100, limit = 3)))
        assertEquals(listOf("final"), kept(text, SupportListCriteria(setOf(100), maxAscended = true)))
    }

    @Test fun displayedAscensionIsPerServant() {
        val c = SupportListCriteria(setOf(100, 200), displayedAscensions = mapOf(100L to setOf(1, 12)))
        val text = body(
            follower("stage1", Svt(100, disp = 1)),
            follower("costume2", Svt(100, disp = 12)),
            follower("stage3", Svt(100, disp = 3)),
            follower("otherServantAnyLook", Svt(200, disp = 3)),
        )
        assertEquals(listOf("stage1", "costume2", "otherServantAnyLook"), kept(text, c))
    }

    @Test fun displayedAscensionTokensMapInOnePlace() {
        assertEquals(listOf(1, 2, 3), DisplayedAscension.STAGES.map { DisplayedAscension.battleLook(it) })
        assertEquals(3, DisplayedAscension.battleLook("s4"))
        assertEquals(11, DisplayedAscension.battleLook("c1"))
        assertEquals(16, DisplayedAscension.battleLook("c6"))
        assertEquals(17, DisplayedAscension.battleLook("c7"))
        assertEquals(20, DisplayedAscension.battleLook("c10"))
        assertNull(DisplayedAscension.battleLook("c11"))
        assertNull(DisplayedAscension.battleLook("s5"))
        assertNull(DisplayedAscension.battleLook("s0"))
        assertNull(DisplayedAscension.battleLook("c0"))
        assertNull(DisplayedAscension.battleLook("x1"))
        assertEquals("c2" to "No.1 a|b", DisplayedAscension.parse(DisplayedAscension.entry("c2", "No.1 a|b")))
        assertEquals("s4" to "Arcueid", DisplayedAscension.parse("s4|Arcueid"))
        assertNull(DisplayedAscension.parse("q|x"))
    }

    @Test fun costumeChipsAreOneToFiveForEveryoneAndMashAlsoGetsTwoNamedLooks() {
        val generic = DisplayedAscension.STAGES + listOf("c1", "c2", "c3", "c4", "c5")
        assertEquals(generic, DisplayedAscension.tokensFor(100100))
        assertEquals(generic, DisplayedAscension.tokensFor(null))
        assertEquals(generic + listOf("c7", "c10"), DisplayedAscension.tokensFor(800100))
    }

    @Test fun mashLooksKeepOnlyTheirOwnValue() {
        val paladin = SupportListCriteria(
            setOf(800100),
            displayedAscensions = mapOf(800100L to setOf(DisplayedAscension.battleLook("c7")!!)),
        )
        val swimsuit = SupportListCriteria(
            setOf(800100),
            displayedAscensions = mapOf(800100L to setOf(DisplayedAscension.battleLook("c10")!!)),
        )
        val text = body(
            follower("p", Svt(800100, disp = 17)),
            follower("s", Svt(800100, disp = 20)),
            follower("c", Svt(800100, disp = 12)),
        )
        assertEquals(listOf("p"), kept(text, paladin))
        assertEquals(listOf("s"), kept(text, swimsuit))
    }

    private fun stageKept(chip: Int, disp: Int, limit: Int = 4): Boolean {
        val c = SupportListCriteria(setOf(100), displayedAscensions = mapOf(100L to setOf(chip)))
        return kept(
            body(follower("a", Svt(100, disp = disp, limit = limit)), follower("z", Svt(100, disp = chip, limit = 4))),
            c,
        )?.contains("a")
            ?: true
    }

    @Test fun eachBattleStageValueMatchesOnlyItsOwnChip() {
        for (value in 1..3) {
            for (chip in 1..3) {
                assertEquals(value == chip, stageKept(chip, value), "value $value chip $chip")
            }
        }
    }

    @Test fun neverSetBattleCharacterFollowsTheSlotAscension() {
        val expected = mapOf(0 to 1, 1 to 2, 2 to 2, 3 to 3, 4 to 3)
        for ((limit, stage) in expected) {
            for (chip in 1..3) {
                assertEquals(stage == chip, stageKept(chip, disp = 0, limit = limit), "limit $limit chip $chip")
            }
        }
    }

    @Test fun neverSetBattleCharacterWithoutALimitCountIsUnknown() {
        val c = SupportListCriteria(setOf(100), displayedAscensions = mapOf(100L to setOf(3)))
        val noLimit = slot(Svt(100, disp = 0), 1, 1).replace(""""limitCount":4,"lv":90""", """"lv":90""")
        val text =
            """{"response":[],"cache":{"updated":{"userFollower":[{"followerInfo":[{"type":1,"userId":"a","userSvtLeaderHash":[$noLimit],"eventUserSvtLeaderHash":[],"userSvtGrandHash":[]}]}]},"serverTime":1}}"""
        assertNull(SupportListFilter.apply(text.toByteArray(), null, c))
        val missingDisp = noLimit.replace(""""dispLimitCount":0,""", "")
        val text2 = text.replace(noLimit, missingDisp)
        assertNull(SupportListFilter.apply(text2.toByteArray(), null, c))
    }

    @Test fun battleValueFourIsStageThree() {
        assertTrue(stageKept(3, disp = 4))
        assertEquals(false, stageKept(2, disp = 4))
    }

    @Test fun costumeValuesStayAndOtherValuesMatchNoChip() {
        val c = SupportListCriteria(setOf(100), displayedAscensions = mapOf(100L to setOf(1, 2, 3, 11, 16)))
        val text = body(
            follower("c1", Svt(100, disp = 11)),
            follower("c6", Svt(100, disp = 16)),
            follower("c2", Svt(100, disp = 12)),
            follower("seven", Svt(100, disp = 7)),
            follower("ten", Svt(100, disp = 10)),
            follower("negative", Svt(100, disp = -1)),
            follower("stage2", Svt(100, disp = 2)),
        )
        assertEquals(listOf("c1", "c6", "stage2"), kept(text, c))
    }

    private fun neverSetKept(chip: Int, limit: Int, others: Int): Boolean {
        val c = SupportListCriteria(setOf(100), displayedAscensions = mapOf(100L to setOf(chip)))
        val skewed = follower("a", Svt(100, disp = 0, limit = limit)).replace(
            """"dispLimitCount":0,"imageLimitCount":0,""",
            """"dispLimitCount":0,"imageLimitCount":$others,"commandCardLimitCount":$others,"iconLimitCount":$others,"portraitLimitCount":$others,""",
        )
        assertTrue(skewed.contains(""""iconLimitCount":$others"""))
        return kept(body(skewed, follower("z", Svt(100, disp = chip, limit = 4))), c)?.contains("a") ?: true
    }

    @Test fun neverSetBattleCharacterIgnoresTheOtherDisplayFields() {
        for (others in listOf(1, 2, 3, 12)) {
            for (chip in listOf(1, 2, 3, 12)) {
                assertEquals(
                    chip == 3,
                    neverSetKept(chip, limit = 4, others = others),
                    "limit 4 others $others chip $chip",
                )
                assertEquals(
                    chip == 1,
                    neverSetKept(chip, limit = 0, others = others),
                    "limit 0 others $others chip $chip",
                )
            }
        }
    }

    @Test fun onlyTheBattleCharacterValueDecidesTheLook() {
        val c = SupportListCriteria(setOf(100), displayedAscensions = mapOf(100L to setOf(2)))
        val other = """"imageLimitCount":3,"commandCardLimitCount":3,"iconLimitCount":3,"portraitLimitCount":3"""
        val plain = slot(Svt(100, disp = 2), 1, 1)
        val skewed = plain.replace(
            """"imageLimitCount":2,""",
            """"imageLimitCount":3,"commandCardLimitCount":3,"iconLimitCount":3,"portraitLimitCount":3,""",
        )
        assertTrue(skewed.contains(other))
        val text =
            """{"response":[],"cache":{"updated":{"userFollower":[{"followerInfo":[{"type":1,"userId":"a","userSvtLeaderHash":[$skewed],"eventUserSvtLeaderHash":[],"userSvtGrandHash":[]},{"type":1,"userId":"b","userSvtLeaderHash":[${slot(
                Svt(100, disp = 3),
                1,
                1,
            ).replace(
                """"imageLimitCount":3,""",
                """"imageLimitCount":2,"commandCardLimitCount":2,"iconLimitCount":2,"portraitLimitCount":2,""",
            )}],"eventUserSvtLeaderHash":[],"userSvtGrandHash":[]}]}]},"serverTime":1}}"""
        assertEquals(listOf("a"), kept(text, c))
    }

    @Test fun eachSkillAtTen() {
        val text = body(follower("all", Svt(100)), follower("s2low", Svt(100, skills = listOf(10, 9, 10))))
        assertEquals(listOf("all"), kept(text, SupportListCriteria(setOf(100), skillsMax = listOf(false, true, false))))
        assertNull(kept(text, SupportListCriteria(setOf(100), skillsMax = listOf(true, false, true))))
    }

    @Test fun appendsUseFriendRosterNumbering() {
        val c = SupportListCriteria(setOf(100), appendsMax = listOf(false, true, true, false, false))
        val text = body(
            follower("both", Svt(100, appends = listOf(3002000L to 10, 3112000L to 10))),
            follower("only2", Svt(100, appends = listOf(3002000L to 10, 3112000L to 9))),
            follower("locked", Svt(100, appends = listOf(3002000L to null, 3112000L to 10))),
            follower("missing", Svt(100, appends = listOf(3112000L to 10))),
        )
        assertEquals(listOf("both"), kept(text, c))
    }

    @Test fun npLevelAtLeast() {
        val text = body(
            follower("np5", Svt(100, np = 5)),
            follower("np3", Svt(100, np = 3)),
            follower("np2", Svt(100, np = 2)),
        )
        assertEquals(listOf("np5", "np3"), kept(text, SupportListCriteria(setOf(100), minimumNpLevel = 3)))
    }

    private fun boards(vararg entries: Pair<List<Int>, Int>) =
        entries.joinToString(",", "[", "]") { (classes, squares) ->
            """{"classBoardBaseId":1,"squareIds":[${(1..squares).joinToString(
                ",",
            )}],"releasedClassIds":[${classes.joinToString(",")}]}"""
        }

    @Test fun classScoreNeedsAFullBoardOfTheServantsClass() {
        val c = SupportListCriteria(classScore62 = true, servantClassIds = mapOf(100L to 1, 200L to 9))
        val text = body(
            follower("saber62", Svt(100), boards = boards(listOf(1) to 62, listOf(9, 10) to 30)),
            follower("saber61", Svt(100), boards = boards(listOf(1) to 61)),
            follower("ruler62", Svt(200), boards = boards(listOf(1) to 30, listOf(9, 10) to 62)),
            follower("noBoards", Svt(100)),
            follower("unknownClass", Svt(300), boards = boards(listOf(1) to 62)),
        )
        assertEquals(listOf("saber62", "ruler62"), kept(text, c))
    }

    // #695
    private fun jpBoards(full: Set<Int>, large: List<Int> = listOf(1), largeSquares: Int = 16): String {
        val released =
            (1..7).associateWith { listOf(it) } + mapOf(8 to listOf(8, 9, 11, 23), 9 to listOf(10, 25, 28, 33, 38, 40))
        val classBoards = released.map { (base, classes) ->
            val squares = if (base in full) 62 else 30
            """{"classBoardBaseId":$base,"squareIds":[${(1..squares).joinToString(
                ",",
            )}],"releasedClassIds":[${classes.joinToString(",")}]}"""
        }
        val largeBoards = (1..9).map { i ->
            """{"classBoardBaseId":${1_700_000_000 + i},"squareIds":[${(1..largeSquares).joinToString(
                ",",
            )}],"releasedClassIds":[${large.joinToString(",")}]}"""
        }
        return (classBoards + largeBoards).joinToString(",", "[", "]")
    }

    @Test fun jpBoardsWithLargeBaseIdsNeverCountForTheClassScore() {
        val c = SupportListCriteria(
            classScore62 = true,
            servantClassIds = mapOf(100L to 1, 108L to 8, 109L to 9, 133L to 33),
        )
        val text = body(
            follower("saberFull", Svt(100), boards = jpBoards(full = setOf(1))),
            follower(
                "saberLargeOnly",
                Svt(100),
                boards = jpBoards(full = emptySet(), large = listOf(1), largeSquares = 62),
            ),
            follower("shielder", Svt(108), boards = jpBoards(full = setOf(8))),
            follower("ruler", Svt(109), boards = jpBoards(full = setOf(8))),
            follower("beast", Svt(133), boards = jpBoards(full = setOf(9))),
            follower("beastBoard8", Svt(133), boards = jpBoards(full = setOf(8))),
        )
        assertEquals(listOf("saberFull", "shielder", "ruler", "beast"), kept(text, c))
    }

    @Test fun largeBoardsAreSkippedWhateverTheyHold() {
        val c = SupportListCriteria(classScore62 = true, servantClassIds = mapOf(100L to 1))
        val large = """{"classBoardBaseId":1700000001,"squareIds":"odd","releasedClassIds":null}"""
        val text = body(
            follower("full", Svt(100), boards = jpBoards(full = setOf(1)).replaceFirst("[{", "[$large,{")),
            follower("other", Svt(200), boards = jpBoards(full = setOf(1))),
        )
        assertEquals(listOf("full"), kept(text, c))
    }

    @Test fun classBoardsThatAreAbsentOrNullMatchNothing() {
        val c = SupportListCriteria(classScore62 = true, servantClassIds = mapOf(100L to 1))
        val text = body(
            follower("full", Svt(100), boards = boards(listOf(1) to 62)),
            follower("absent", Svt(100)),
            follower("null", Svt(100), boards = "null"),
        )
        assertEquals(listOf("full"), kept(text, c))
    }

    @Test fun classBoardsOfAnOddShapeLeaveEverythingUnchanged() {
        val c = SupportListCriteria(classScore62 = true, servantClassIds = mapOf(100L to 1))
        val full = boards(listOf(1) to 62)
        val squares = (1..62).joinToString(",")
        val odd = listOf(
            "notAnArray" to """{"a":1}""",
            "elementNotAnObject" to "[$full,3]".replace("[[", "[").replace("],3]", ",3]"),
            "squareIdsNotAnArray" to """[{"classBoardBaseId":1,"squareIds":62,"releasedClassIds":[1]}]""",
            "releasedClassIdsNotAnArray" to """[{"classBoardBaseId":1,"squareIds":[$squares],"releasedClassIds":1}]""",
            "squareIdNotAnInteger" to """[{"classBoardBaseId":1,"squareIds":[$squares,"x"],"releasedClassIds":[1]}]""",
            "classIdNotAnInteger" to """[{"classBoardBaseId":1,"squareIds":[$squares],"releasedClassIds":[1.5]}]""",
            "classIdAString" to """[{"classBoardBaseId":1,"squareIds":[$squares],"releasedClassIds":["1"]}]""",
            "baseIdMissing" to """[{"squareIds":[$squares],"releasedClassIds":[1]}]""",
            "baseIdAString" to """[{"classBoardBaseId":"1","squareIds":[$squares],"releasedClassIds":[1]}]""",
        )
        for ((name, shape) in odd) {
            val text = body(
                follower("full", Svt(100), boards = full),
                follower("other", Svt(200), boards = full),
                follower("odd", Svt(100), boards = shape),
            )
            assertNull(kept(text, c), name)
        }
        val text = body(follower("a", Svt(100), boards = """{"a":1}"""), follower("b", Svt(200)))
        assertEquals(listOf("a"), kept(text, SupportListCriteria(setOf(100))))
    }

    @Test fun friendsOnlyLeavesNonFriendsOutAndKeepsOtherTypes() {
        val npc = """{"type":3,"userId":"npc"}"""
        val text = body(follower("f", Svt(100)), follower("n", Svt(100), type = 2), npc)
        assertEquals(listOf("f", "npc"), kept(text, SupportListCriteria(setOf(100), friendsOnly = true)))
    }

    @Test fun everySetConditionHasToHoldInOneSlot() {
        val c = SupportListCriteria(
            servantIds = setOf(100), ceIds = setOf(7), ceMlb = true, maxAscended = true,
            displayedAscensions = mapOf(100L to setOf(3)), skillsMax = listOf(true, true, true),
            appendsMax = listOf(true, false, false, false, false), minimumNpLevel = 5,
            classScore62 = true, servantClassIds = mapOf(100L to 1), friendsOnly = true,
        )
        val good = Svt(100, ce = 7, appends = listOf(3001000L to 10))
        val board = boards(listOf(1) to 62)
        val text = body(
            follower("all", good, boards = board),
            follower("nonFriend", good, type = 2, boards = board),
            follower("ceNotMlb", good.copy(ceLimit = 3), boards = board),
            follower("notFinal", good.copy(limit = 3), boards = board),
            follower("look", good.copy(disp = 11), boards = board),
            follower("skill", good.copy(skills = listOf(10, 10, 9)), boards = board),
            follower("append", good.copy(appends = listOf(3001000L to 9)), boards = board),
            follower("np", good.copy(np = 4), boards = board),
            follower("score", good, boards = boards(listOf(1) to 40)),
            follower("servant", good.copy(id = 101), boards = board),
        )
        assertEquals(listOf("all"), kept(text, c))
    }

    @Test fun aFieldASetConditionNeedsInAnUnknownShapeLeavesEverythingUnchanged() {
        val text = body(follower("a", Svt(100)), follower("b", Svt(200))).replaceFirst(
            """"skillLv2":10""",
            """"skillLv2":"10"""",
        )
        assertNull(kept(text, SupportListCriteria(setOf(100), skillsMax = listOf(false, true, false))))
        assertEquals(listOf("a"), kept(text, SupportListCriteria(setOf(100))))
    }

    private fun randomKept(chips: Set<Int>, targets: String?, disp: Int? = 3, svtId: Long = 100): Boolean? {
        val c = SupportListCriteria(setOf(100), displayedAscensions = mapOf(svtId to chips))
        val own = """"script":{},"userId":555,"supportDeckId":1,"classId":1,"""
        fun withKey(f: String) = f.replace(""""script":{},""", """"script":{},"randomLimitCountTargets":[],""")
        var a = withKey(follower("a", Svt(100, disp = disp ?: 3)))
        if (disp == null) a = a.replace(""""dispLimitCount":3,""", "")
        a = a.replace(
            """"script":{},"randomLimitCountTargets":[],"userId":555,"supportDeckId":1,"classId":1,""",
            when (targets) {
                null -> own
                else -> """"script":{},"randomLimitCountTargets":$targets,"userId":555,"supportDeckId":1,"classId":1,"""
            },
        )
        val z = withKey(follower("z", Svt(100, disp = chips.first())))
        val dropped = withKey(follower("d", Svt(300)))
        val result = kept(body(a, z, dropped), c) ?: return null
        return result.contains("a")
    }

    @Test fun randomTargetsPassOnlyWhenEveryLookIsChosen() {
        assertEquals(true, randomKept(setOf(3), "[3]"))
        assertEquals(true, randomKept(setOf(3), "[3,4]"))
        assertEquals(false, randomKept(setOf(3), "[2,3]"))
        assertEquals(false, randomKept(setOf(3), "[1,2,3,4]"))
        assertEquals(true, randomKept(setOf(2, 3), "[2,3]"))
    }

    @Test fun randomTargetsReplaceDispLimitCount() {
        assertEquals(false, randomKept(setOf(3), "[2]", disp = 3))
        assertEquals(true, randomKept(setOf(3), "[3]", disp = 2))
    }

    @Test fun randomTargetsMapCostumes() {
        assertEquals(true, randomKept(setOf(11), "[11]"))
        assertEquals(false, randomKept(setOf(11), "[11,3]"))
        assertEquals(true, randomKept(setOf(11, 3), "[11,3]"))
    }

    @Test fun randomTargetsOutsideTheKnownLooksDrop() {
        val all = setOf(1, 2, 3, 11, 12, 13, 14, 15)
        assertEquals(false, randomKept(all, "[0]"))
        assertEquals(false, randomKept(all, "[7]"))
    }

    @Test fun emptyOrNullTargetsFallBackToDispLimitCount() {
        for (targets in listOf("[]", "null", null)) {
            assertEquals(true, randomKept(setOf(3), targets, disp = 3), "$targets")
            assertEquals(false, randomKept(setOf(3), targets, disp = 2), "$targets")
        }
    }

    @Test fun unreadableTargetsAreUnknown() {
        assertNull(randomKept(setOf(3), "\"x\""))
        assertNull(randomKept(setOf(3), "[\"a\"]"))
    }

    @Test fun stringTargetsAreUnknown() {
        assertNull(randomKept(setOf(3), "[\"3\"]"))
    }

    @Test fun targetsBeyondTheIntRangeNeverWrapIntoAChosenLook() {
        assertEquals(false, randomKept(setOf(3), "[4294967299]"))
    }

    @Test fun randomTargetsOutsideTheKnownLooksHaveNoLook() {
        for (target in listOf(-1L, 0L, 5L, 7L, 10L)) assertNull(DisplayedAscension.randomTargetLook(target), "$target")
        assertEquals(3L, DisplayedAscension.randomTargetLook(4L))
        assertEquals(11L, DisplayedAscension.randomTargetLook(11L))
    }

    @Test fun targetsWithoutDispLimitCountAreJudgedByTheTargets() {
        assertEquals(true, randomKept(setOf(3), "[3]", disp = null))
        assertEquals(false, randomKept(setOf(3), "[2]", disp = null))
    }

    @Test fun servantWithoutADisplayedAscensionConditionIgnoresTargets() {
        for (targets in listOf("[2]", "[7]", "\"x\"", "[\"a\"]")) {
            assertEquals(true, randomKept(setOf(3), targets, svtId = 999), targets)
        }
    }

    @Test fun criteriaWithNothingSetAreUnchanged() {
        assertTrue(!SupportListCriteria().hasConditions)
        assertNull(kept(body(follower("a", Svt(100)), follower("n", null, type = 2)), SupportListCriteria()))
    }
}
