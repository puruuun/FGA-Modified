package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

// docs/design/0027-capture-rust.md, docs/qa/capture-c2.md
class CaptureC2QuirksTest {
    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun loginBody(tables: String, serverTime: String? = "1000") = obj(
        """{"response":[{"nid":"login","resCode":"00","success":{}}],"cache":{"replaced":$tables${serverTime?.let {
            ",\"serverTime\":$it"
        }.orEmpty()}}}""",
    )

    private fun cache(section: String, tables: String, serverTime: String? = null) =
        obj("""{"cache":{"$section":$tables${serverTime?.let { ",\"serverTime\":$it" }.orEmpty()}}}""")

    private val base = """{"userGame":[{"userId":"7","name":"M"}],"userItem":[{"userId":"7","itemId":100,"num":3},""" +
        """{"userId":"7","itemId":200,"num":1}]}"""

    private fun start(tables: String = base) =
        assertNotNull(AccountState.reduce(null, "/login/top", loginBody(tables), 50))

    private fun reduce(
        previous: AccountState?,
        section: String,
        tables: String,
        now: Long = 60,
        serverTime: String? = null,
    ) = AccountState.reduce(previous, "/x", cache(section, tables, serverTime), now)

    private fun text(state: AccountState, table: String) = state.rawTables.getValue(table)

    @Test fun replacedUpdatedAndDeletedApplyInThatOrderAndSkipTheOtherPlayersTables() {
        val body =
            obj(
                """{"cache":{
            "replaced":{"userItem":[{"userId":"7","itemId":100,"num":1},{"userId":"7","itemId":300,"num":2}],"otherUserGame":[{"userId":"1"}]},
            "updated":{"userItem":[{"userId":"7","itemId":100,"num":9}],"userFollower":[{"a":1}]},
            "deleted":{"userItem":[{"itemId":300}],"otherUserGame":[{"userId":"1"}]}}}""",
            )
        val next = assertNotNull(AccountState.reduce(start(), "/x", body, 60))
        assertEquals("""[{"userId":"7","itemId":100,"num":9}]""", text(next, "userItem"))
        assertEquals(setOf("userGame", "userItem"), next.rawTables.keys)
    }

    @Test fun rowsThatDifferOnlyInKeyOrderKeepTheOldTextAndTheSameState() {
        val previous = start()
        val same = reduce(previous, "updated", """{"userItem":[{"num":3,"itemId":100,"userId":"7"}]}""")
        assertSame(previous, same)
    }

    @Test fun numberFormsOfOneValueAreDifferentRowsForUpdatedButReplacedComparesText() {
        val previous = start()
        for (form in listOf("3.0", "\"3\"", "3.00")) {
            val next =
                assertNotNull(
                    reduce(previous, "updated", """{"userItem":[{"userId":"7","itemId":100,"num":$form}]}"""),
                    form,
                )
            assertNotEquals(previous, next, form)
            assertTrue(text(next, "userItem").contains("\"num\":$form"), form)
        }
        val replacedSame = reduce(previous, "replaced", """{"userItem":${text(previous, "userItem")}}""")
        assertSame(previous, replacedSame)
        val replacedReordered =
            assertNotNull(
                reduce(
                    previous,
                    "replaced",
                    """{"userItem":[{"itemId":100,"num":3,"userId":"7"},{"userId":"7","itemId":200,"num":1}]}""",
                ),
            )
        assertNotEquals(previous, replacedReordered)
    }

    @Test fun anEmptyUpdatedArrayCreatesAnEmptyTableAndAnEmptyDeletedChangesNothing() {
        val previous = start()
        val created = assertNotNull(reduce(previous, "updated", """{"userBrandNew":[]}"""))
        assertEquals("[]", text(created, "userBrandNew"))
        assertEquals(listOf("userGame", "userItem", "userBrandNew"), created.rawTables.keys.toList())
        assertSame(created, reduce(created, "updated", """{"userBrandNew":[]}"""))
        assertSame(created, reduce(created, "deleted", """{"userItem":[]}"""))
    }

    @Test fun deletedKeepsTheTableSkipsUnknownTablesAndRemovesEveryRowWithTheKey() {
        val previous =
            assertNotNull(
                reduce(
                    start(),
                    "replaced",
                    """{"userItem":[{"itemId":100,"num":1},{"itemId":100,"num":2},{"itemId":200,"num":3}]}""",
                ),
            )
        val removed =
            assertNotNull(reduce(previous, "deleted", """{"userItem":[{"itemId":100}],"userUnknown":[{"itemId":1}]}"""))
        assertEquals("""[{"itemId":200,"num":3}]""", text(removed, "userItem"))
        assertNull(removed.rawTables["userUnknown"])
        val empty = assertNotNull(reduce(removed, "deleted", """{"userItem":[{"itemId":"200"}]}"""))
        assertEquals("[]", text(empty, "userItem"))
        assertTrue("userItem" in empty.rawTables)
    }

    @Test fun rowKeysUseIdThenSortedIdSuffixesAndANumberEqualsItsString() {
        assertNull(AccountState.rowKey("userFoo", obj("""{"id":null,"fooId":2}""")))
        assertEquals(listOf("id" to "5"), AccountState.rowKey("userFoo", obj("""{"id":5,"fooId":2}""")))
        assertEquals(
            listOf("aId" to "2", "zId" to "1"),
            AccountState.rowKey("userFoo", obj("""{"zId":1,"aId":2,"userId":"7"}""")),
        )
        assertEquals(
            AccountState.rowKey("userItem", obj("""{"itemId":1}""")),
            AccountState.rowKey("userItem", obj("""{"itemId":"1"}""")),
        )
        assertNull(AccountState.rowKey("userFoo", obj("""{"v":9}""")))
        for (bad in listOf("""{}""", """{"itemId":null}""", """{"itemId":{"x":1}}""", """{"itemId":[1]}""")) {
            assertNull(AccountState.rowKey("userItem", obj(bad)), bad)
        }
        assertNull(AccountState.rowKey("userItem", Json.parseToJsonElement("5")))
    }

    @Test fun rowsWithoutAUsableKeyAreNotAddedAndNotDeletedAndTheOnesAlreadyThereStay() {
        val previous = assertNotNull(reduce(start(), "replaced", """{"userFoo":[{"v":9},5,{"itemId":null,"num":1}]}"""))
        val added = reduce(previous, "updated", """{"userFoo":[{"v":10},{"itemId":{"x":1}},7]}""")
        assertSame(previous, added)
        val deleted = reduce(previous, "deleted", """{"userFoo":[{"v":9},{"itemId":null}]}""")
        assertSame(previous, deleted)
        assertEquals("""[{"v":9},5,{"itemId":null,"num":1}]""", text(previous, "userFoo"))
    }

    @Test fun anUpdatedRowReplacesOnlyTheFirstOfTwoRowsWithTheSameKeyAndLaterRowsOfOneResponseReplaceEarlierOnes() {
        val previous =
            assertNotNull(
                reduce(start(), "replaced", """{"userItem":[{"itemId":100,"num":1},{"itemId":100,"num":2}]}"""),
            )
        val first = assertNotNull(reduce(previous, "updated", """{"userItem":[{"itemId":100,"num":9}]}"""))
        assertEquals("""[{"itemId":100,"num":9},{"itemId":100,"num":2}]""", text(first, "userItem"))
        val both =
            assertNotNull(
                reduce(start(), "updated", """{"userItem":[{"itemId":400,"num":1},{"itemId":400,"num":2}]}"""),
            )
        assertTrue(text(both, "userItem").endsWith("""{"itemId":400,"num":2}]"""))
        assertEquals(1, Regex("\"itemId\":400").findAll(text(both, "userItem")).count())
    }

    @Test fun aLoginRowWithAnObjectNidOrResCodeDropsTheWholeResponseButOnlyUpToTheFirstSuccessRow() {
        val tables = """{"userGame":[{"userId":"7"}]}"""
        fun withResponse(response: String) = obj("""{"response":$response,"cache":{"replaced":$tables}}""")
        assertFailsWith<IllegalArgumentException> {
            AccountState.reduce(null, "/login/top", withResponse("""[{"nid":{"a":1}}]"""), 5)
        }
        assertFailsWith<IllegalArgumentException> {
            AccountState.reduce(null, "/login/top", withResponse("""[{"nid":"login","resCode":[0]}]"""), 5)
        }
        assertNotNull(
            AccountState.reduce(
                null,
                "/login/top",
                withResponse("""[{"nid":"login","resCode":"00"},{"nid":{"a":1}}]"""),
                5,
            ),
        )
    }

    @Test fun aLoginIsAlwaysANewStateAtNowThatDropsTheOldServerTimeAndAServerTimeAloneIsAChange() {
        val previous = start()
        assertEquals("1000", previous.serverTime.toString())
        val again = assertNotNull(AccountState.reduce(previous, "/login/top", loginBody(base, serverTime = null), 90))
        assertNull(again.serverTime)
        assertEquals(90, again.snapshotTime)
        assertEquals(90, again.lastUpdateTime)
        val timeOnly = assertNotNull(AccountState.reduce(previous, "/x", obj("""{"cache":{"serverTime":2000}}"""), 70))
        assertEquals("2000", timeOnly.serverTime.toString())
        assertEquals(50, timeOnly.snapshotTime)
        assertEquals(70, timeOnly.lastUpdateTime)
        assertEquals(previous.rawTables, timeOnly.rawTables)
    }

    @Test fun aFailedLoginMergesLikeAnyResponseAndKeepsTheOldLoginResponse() {
        val previous = start()
        val failed =
            obj(
                """{"response":[{"nid":"login","resCode":"99"}],"cache":{"replaced":{"userItem":[{"userId":"7","itemId":100,"num":42}]}}}""",
            )
        val next = assertNotNull(AccountState.reduce(previous, "/login/top", failed, 80))
        assertSame(previous.rawLoginResponse, next.rawLoginResponse)
        assertEquals("""[{"userId":"7","itemId":100,"num":42}]""", text(next, "userItem"))
        assertEquals(50, next.snapshotTime)
        assertNull(AccountState.reduce(null, "/login/top", failed, 80))
    }

    @Test fun aStateFileWithAnUnknownTopLevelKeyCannotBeRead() {
        val good = start().toJson()
        assertNotNull(AccountState.fromJson(good))
        val extra = good.trimEnd().removeSuffix("}") + ""","unknownKey":1}"""
        assertFailsWith<Exception> { AccountState.fromJson(extra) }
    }

    private fun itemChange(literal: String): Long? {
        fun state(num: String) = assertNotNull(
            AccountState.reduce(
                null,
                "/login/top",
                loginBody("""{"userGame":[{"userId":"7"}],"userItem":[{"userId":"7","itemId":1,"num":$num}]}"""),
                1,
            ),
        )
        return AccountDelta.between(state("0"), state(literal)).items[1]
    }

    @Test fun quotedNumbersAreReadAsIntegersAndSignsAndOtherFormsFollowTheJsonLibrary() {
        assertEquals(5L, itemChange("5"))
        assertEquals(5L, itemChange("\"5\""))
        val seen = linkedMapOf<String, Long?>()
        val forms = listOf(
            "\"+5\"", "+5", "\"-5\"", "-5", "\"٥\"", "\"5.0\"", "5.0", "\" 5\"", "\"0x5\"", "\"1e1\"", "1e1",
            "\"5a\"", "true", "null",
        )
        for (form in forms) {
            seen[form] = itemChange(form)
        }
        assertEquals(EXPECTED_FORMS, seen.entries.joinToString("; ") { "${it.key}=${it.value}" })
    }

    private fun supportFlagIsRead(literal: String): Boolean {
        val body =
            obj(
                """{"response":[{"success":{"myDeck":{"svts":[{"id":1,"userSvtId":1,"svtId":100,"isFollowerSvt":$literal}]}}}]}""",
            )
        return CapturedBattle.parse(body, null)!!.bond == null
    }

    @Test fun theFollowerFlagIsASupportForTrueInAnyCaseAlsoQuotedAndNotForNumbers() {
        val seen = linkedMapOf<String, Boolean>()
        val forms =
            listOf("true", "false", "\"true\"", "\"false\"", "\"True\"", "\"TRUE\"", "1", "\"1\"", "null", "\"\"")
        for (form in forms) seen[form] = supportFlagIsRead(form)
        assertEquals(EXPECTED_FLAGS, seen.entries.joinToString("; ") { "${it.key}=${it.value}" })
    }

    @Test fun anItemTypeThatDoesNotFitAnIntIsTruncatedBeforeItIsCompared() {
        val body =
            obj("""{"response":[{"success":{"resultDropInfos":[{"type":4294967298,"objectId":6001,"num":2}]}}]}""")
        val items = assertNotNull(BattleGains.parse(body, null, 1)).items
        assertEquals(listOf(GainedItem(2, 6001, 2)), items)
    }

    @Test fun deltaSumsWrapSilentlyButCapturedDropsGoNullOnOverflow() {
        val sum = AccountDelta(qp = Long.MAX_VALUE) + AccountDelta(qp = 1)
        assertEquals(Long.MIN_VALUE, sum.qp)
        val body =
            obj(
                """{"response":[{"success":{"resultDropInfos":[{"type":2,"objectId":6001,"num":${Long.MAX_VALUE}},{"type":2,"objectId":6001,"num":1}]}}]}""",
            )
        assertNull(assertNotNull(CapturedBattle.parse(body, null)).drops)
        val gains = assertNotNull(BattleGains.parse(body, null, 1))
        assertEquals(Long.MIN_VALUE, gains.items.single().gained)
    }

    private fun result(exceed: Int, oldRank: Int = 10, newRank: Int = 10) = obj(
        """{"response":[{"success":{"myDeck":{"svts":[{"id":1,"userSvtId":1,"svtId":100}]},
        "oldUserSvtCollection":[{"svtId":100,"friendship":10,"friendshipRank":$oldRank}]}}],
        "cache":{"updated":{"userSvtCollection":[{"svtId":100,"friendship":20,"friendshipRank":$newRank,"friendshipExceedCount":$exceed}]}}}""",
    )

    @Test fun theBondLimitBreakRangeIsThousandForTheLogAndNearlyIntMaxForTheCapturedBattle() {
        val big = 5000
        assertEquals(emptySet(), assertNotNull(BattleGains.parse(result(big), null, 1)).bondMax)
        assertEquals(emptySet(), assertNotNull(BattleGains.parse(result(1001, 1005, 1011), null, 1)).bondMax)
        assertEquals(setOf(100L), assertNotNull(BattleGains.parse(result(1000, 1005, 1010), null, 1)).bondMax)
        assertEquals(10 + big, assertNotNull(CapturedBattle.parse(result(big), null)).bond!!.single().cap)
        assertEquals(10, assertNotNull(CapturedBattle.parse(result(0), null)).bond!!.single().cap)
        val over = Int.MAX_VALUE - 9
        assertNull(assertNotNull(CapturedBattle.parse(result(over), null)).bond!!.single().cap)
        assertEquals(
            Int.MAX_VALUE,
            assertNotNull(CapturedBattle.parse(result(Int.MAX_VALUE - 10), null)).bond!!.single().cap,
        )
    }

    private fun withTables(vararg tables: Pair<String, String>) = assertNotNull(
        AccountState.reduce(
            null,
            "/login/top",
            loginBody(
                "{" +
                    (
                        listOf("\"userGame\":[{\"userId\":\"7\"}]") + tables.map {
                            "\"${it.first}\":${it.second}"
                        }
                        ).joinToString(",") +
                    "}",
            ),
            1,
        ),
    )

    @Test fun theQuestIdComesFromTheResultTablesThenTheLastRowOfThePreviousSetupTables() {
        fun quest(previous: AccountState?, updated: String) = BattleGains.parse(
            obj("""{"response":[{"success":{}}],"cache":{"updated":$updated}}"""),
            previous,
            1,
        )!!.questId
        assertEquals(1L, quest(null, """{"userQuest":[{"questId":1},{"questId":2}],"battle":[{"questId":3}]}"""))
        assertEquals(3L, quest(null, """{"battle":[{"questId":3},{"questId":4}],"userBattle":[{"questId":5}]}"""))
        assertEquals(5L, quest(null, """{"userBattle":[{"questId":5},{"questId":6}]}"""))
        val previous = withTables(
            "battle" to """[{"id":1,"questId":10},{"id":2,"questId":11}]""",
            "userBattle" to """[{"id":1,"questId":20},{"id":2,"questId":21}]""",
            "userQuest" to """[{"questId":30}]""",
        )
        assertEquals(11L, quest(previous, "{}"))
        val noBattle = withTables(
            "userBattle" to """[{"id":1,"questId":20},{"id":2,"questId":21}]""",
            "userQuest" to """[{"questId":30}]""",
        )
        assertEquals(21L, quest(noBattle, "{}"))
        assertEquals(30L, quest(withTables("userQuest" to """[{"questId":30}]"""), "{}"))
        assertNull(quest(withTables("userQuest" to """[{"questId":30},{"questId":31}]"""), "{}"))
    }

    @Test fun theGameRowReadersDisagreeAboutUserGameAndTblUserGame() {
        val onlyTbl = withTables("tblUserGame" to """[{"userId":"7","exp":100,"qp":5,"friendPoint":50,"name":"T"}]""")
        val both = withTables(
            "userGame" to """[{"userId":"7","exp":1,"qp":1,"friendPoint":1,"name":"U"}]""",
            "tblUserGame" to """[{"userId":"7","exp":100,"qp":5,"friendPoint":50,"name":"T"}]""",
        )
        assertEquals("", AccountSummary.from(onlyTbl, 0).masterName)
        assertEquals("U", AccountSummary.from(both, 0).masterName)
        val next = withTables(
            "userGame" to """[{"userId":"7","qp":9}]""",
            "tblUserGame" to """[{"userId":"7","friendPoint":80}]""",
        )
        val delta = AccountDelta.between(
            withTables(
                "userGame" to """[{"userId":"7","qp":4}]""",
                "tblUserGame" to """[{"userId":"7","friendPoint":50}]""",
            ),
            next,
        )
        assertEquals(5L, delta.qp)
        assertEquals(30L, delta.friendPoint)
        val shadowed = withTables(
            "userGame" to """[{"userId":"7"}]""",
            "tblUserGame" to """[{"userId":"7","exp":100}]""",
        )
        val result =
            obj("""{"response":[{"success":{}}],"cache":{"updated":{"tblUserGame":[{"userId":"7","exp":160}]}}}""")
        assertNull(BattleGains.parse(result, shadowed, 1)!!.masterExp)
        val prior = withTables(
            "userGame" to """[{"userId":"7","exp":100}]""",
            "tblUserGame" to """[{"userId":"7","exp":5}]""",
        )
        assertEquals(60L, BattleGains.parse(result, prior, 1)!!.masterExp)
        val mixed =
            obj(
                """{"response":[{"success":{}}],"cache":{"updated":{"userGame":[{"userId":"7","exp":170}],"tblUserGame":[{"userId":"7","exp":999}]}}}""",
            )
        assertEquals(70L, BattleGains.parse(mixed, prior, 1)!!.masterExp)
        val oldRow =
            obj(
                """{"response":[{"success":{"oldUserGame":[{"userId":"7","exp":150}]}}],"cache":{"updated":{"tblUserGame":[{"userId":"7","exp":160}]}}}""",
            )
        assertEquals(10L, BattleGains.parse(oldRow, prior, 1)!!.masterExp)
    }

    @Test fun anEmptyUserGameTableMakesTheSummaryAndTheDeltaIgnoreTblUserGameButBattleGainsFallsBackToIt() {
        val before = assertNotNull(
            reduce(
                start(),
                "replaced",
                """{"userGame":[],"tblUserGame":[{"userId":"7","name":"T","lv":50,"qp":5,"exp":100,"friendPoint":50}]}""",
            ),
        )
        val after = assertNotNull(
            reduce(
                before,
                "updated",
                """{"tblUserGame":[{"userId":"7","name":"T","lv":50,"qp":9,"exp":160,"friendPoint":80}]}""",
            ),
        )
        val summary = AccountSummary.from(before, 0)
        assertEquals("", summary.masterName)
        assertEquals(0L, summary.level)
        assertEquals(0L, summary.qp)
        val delta = AccountDelta.between(before, after)
        assertEquals(0L, delta.qp)
        assertEquals(30L, delta.friendPoint)
        val result =
            obj("""{"response":[{"success":{}}],"cache":{"updated":{"tblUserGame":[{"userId":"7","exp":160}]}}}""")
        assertEquals(60L, BattleGains.parse(result, before, 1)!!.masterExp)
    }

    private fun battleGainsBondSkips(support: String): Boolean {
        val body =
            obj(
                """{"response":[{"success":{"myDeck":{"svts":[{"id":1,"userSvtId":1,"svtId":100},
            {"id":2,"userSvtId":2,"svtId":200$support}]},
            "oldUserSvtCollection":[{"svtId":100,"friendship":10,"friendshipRank":5},{"svtId":200,"friendship":10,"friendshipRank":5}]}}],
            "cache":{"updated":{"userSvtCollection":[{"svtId":100,"friendship":20,"friendshipRank":5},{"svtId":200,"friendship":20,"friendshipRank":5}]}}}""",
            )
        return 200L !in assertNotNull(BattleGains.parse(body, null, 1)).bond.keys
    }

    @Test fun battleGainsTreatsTheFollowerFlagTheTypeAndTheNpcIdAsSupportLikeCapturedBattle() {
        val seen = linkedMapOf<String, Boolean>()
        val extras = listOf(
            ",\"isFollowerSvt\":true", ",\"isFollowerSvt\":false", ",\"isFollowerSvt\":\"true\"",
            ",\"isFollowerSvt\":\"True\"", ",\"isFollowerSvt\":1", ",\"isFollowerSvt\":\"1\"",
            ",\"isFollowerSvt\":null", ",\"followerType\":1", ",\"followerType\":0",
            ",\"npcFollowerSvtId\":5", ",\"npcFollowerSvtId\":0", "",
        )
        for (extra in extras) seen[extra] = battleGainsBondSkips(extra)
        assertEquals(EXPECTED_BATTLE_GAINS_SUPPORT, seen.entries.joinToString("; ") { "${it.key}=${it.value}" })
    }

    @Test fun replacingAnExistingTableKeepsItsPositionAndANewTableGoesLast() {
        val previous = start()
        val next =
            assertNotNull(reduce(previous, "replaced", """{"userGame":[{"userId":"7","name":"N"}],"userNew":[]}"""))
        assertEquals(listOf("userGame", "userItem", "userNew"), next.rawTables.keys.toList())
    }

    @Test fun addingASourceAgainMovesItToTheEndOfTheSourceList() {
        val first = ChangeSource(ChangeSource.Group.Login)
        val second = ChangeSource.of("/gacha/draw")
        var period = OutsidePeriod("7", 10)
        period = period.add(first, AccountDelta(qp = 1), 11)
        period = period.add(second, AccountDelta(qp = 2), 12)
        period = period.add(first, AccountDelta(qp = 3), 13)
        assertEquals(listOf(second, first), period.sources.map { it.source })
        assertEquals(4L, period.sources.last().delta.qp)
    }

    @Test fun aDuplicatedFriendRowGivesTheLastValueAtTheFirstPosition() {
        fun row(id: String, name: String) = """{"userId":"$id","userName":"$name","userLv":1,"userSvtLeaderHash":[]}"""
        val body =
            obj(
                """{"cache":{"updated":{"otherUserGame":[${row(
                    "1",
                    "first",
                )},${row("2", "other")},${row("1", "last")}]},"serverTime":5}}""",
            )
        val roster = assertNotNull(FriendRoster.fromFriendTop(body, 9))
        assertEquals(listOf("1", "2"), roster.friends.keys.toList())
        assertEquals("last", roster.friends.getValue("1").name)
    }

    @Test fun slotsWithTheSameDeckAndClassKeepTheFirstOneInAFriendTop() {
        fun slot(svt: Int) = """{"supportDeckId":1,"classId":1,"svtId":$svt,"lv":90}"""
        val body =
            obj(
                """{"cache":{"updated":{"otherUserGame":[{"userId":"1","userSvtLeaderHash":[${slot(
                    100,
                )},${slot(200)}]}]},"serverTime":5}}""",
            )
        val roster = assertNotNull(FriendRoster.fromFriendTop(body, 9))
        assertEquals(listOf(100L), roster.friends.getValue("1").slots.map { it.svtId })
    }

    @Test fun aLoginGrantReadsTheFirstSuccessRowEvenWhenNidIsAnObjectAndSkipsRowsWithoutASuccessObject() {
        val text = """[{"nid":{"a":1},"resCode":"00"},{"nid":"login","resCode":"00","success":5},{"nid":"login",""" +
            """"resCode":"00","success":{"addFriendPoint":7}},{"nid":"login","resCode":"00",""" +
            """"success":{"addFriendPoint":99}}]"""
        assertEquals(7L, LoginGrant.friendPoints(text))
        assertEquals(
            0L,
            LoginGrant.friendPoints("""[{"nid":"login","resCode":"00","success":{"addFriendPoint":"7"}}]"""),
        )
        assertEquals(
            0L,
            LoginGrant.friendPoints("""[{"nid":"login","resCode":"00","success":{"addFriendPoint":-7}}]"""),
        )
    }

    private companion object {
        const val EXPECTED_FORMS = "\"+5\"=null; +5=null; \"-5\"=-5; -5=-5; \"٥\"=null; \"5.0\"=null; 5.0=null; \" " +
            "5\"=5; \"0x5\"=null; \"1e1\"=10; 1e1=10; \"5a\"=null; true=null; null=null"
        const val EXPECTED_BATTLE_GAINS_SUPPORT = ",\"isFollowerSvt\":true=true; ,\"isFollowerSvt\":false=false; ," +
            "\"isFollowerSvt\":\"true\"=true; ," +
            "\"isFollowerSvt\":\"True\"=true; ,\"isFollowerSvt\":1=false; ," +
            "\"isFollowerSvt\":\"1\"=false; ,\"isFollowerSvt\":null=false; ," +
            "\"followerType\":1=true; ,\"followerType\":0=false; ," +
            "\"npcFollowerSvtId\":5=true; ,\"npcFollowerSvtId\":0=false; " +
            "=false"
        const val EXPECTED_FLAGS = "true=true; false=false; \"true\"=true; \"false\"=false; \"True\"=true; " +
            "\"TRUE\"=true; 1=false; \"1\"=false; null=false; \"\"=false"
    }
}
