package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountRouting
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.FriendRoster
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser
import io.github.fate_grand_automata.scripts.capture.bodyUserId
import io.github.fate_grand_automata.scripts.capture.friendOwner
import io.github.fate_grand_automata.scripts.capture.hasFollowerInfo
import io.github.fate_grand_automata.scripts.capture.update
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// docs/design/0027-capture-rust.md, docs/qa/capture-c2.md, #952
internal class FriendUpdateCase(
    val name: String,
    val path: String,
    val body: String,
    val prev: ByteArray? = null,
    val now: Long = FriendCorpusCases.NOW,
    val allowNew: Boolean = true,
    val server: String = "KR",
    val covers: List<String> = emptyList(),
)

internal class FriendReadCase(val name: String, val text: String, val covers: List<String> = emptyList())

internal object FriendCorpusCases {
    const val NOW = 1_800_000_000L
    private val hosts = mapOf("KR" to CaptureNames.GAME_HOST, "JP" to CaptureNames.JP_HOST)

    fun target(case: FriendUpdateCase) = "https://${hosts.getValue(case.server)}/${case.path}"

    fun rosterBytes(roster: FriendRoster): ByteArray = ByteArrayOutputStream().also { roster.writeTo(it) }.toByteArray()

    fun rosterOf(body: String, now: Long = 1): ByteArray {
        val view = KotlinCaptureParser().parse(
            "https://${CaptureNames.GAME_HOST}/friend/top",
            body.toByteArray(Charsets.UTF_8),
            null,
        )!!.view
        return rosterBytes(FriendRoster.update(null, "friend/top", view, now)!!)
    }

    private fun slot(
        deck: Int,
        cls: Int,
        svt: Long,
        updatedAt: Long,
        ce: Long = 0,
        limit: Int = 0,
        appends: String = "[]",
        extra: String = "",
    ) = """{"supportDeckId":$deck,"classId":$cls,"svtId":$svt,"lv":90,"treasureDeviceLv":5,"skillLv1":10,""" +
        """"skillLv2":9,"skillLv3":8,""" +
        """"appendPassiveSkill":$appends,"equipTarget1":{"svtId":$ce,"limitCount":$limit,""" +
        """"lv":${if (ce == 0L) 0 else 100}},""" +
        """"updatedAt":$updatedAt$extra}"""

    private fun friendRow(
        id: String,
        code: String?,
        main: List<String>,
        event: List<String> = emptyList(),
        extra: String = "",
    ) = """{"userId":"$id","userName":"Friend $id","userLv":120,"friendCode":${code?.let { "\"$it\"" } ?: "null"},""" +
        """"message":"PRIVATE-MESSAGE","mainSupportDeckIds":[101,102,103],"eventSupportDeckIds":[201,202,203],""" +
        """"userSvtLeaderHash":[${main.joinToString(
            ",",
        )}],"eventUserSvtLeaderHash":[${event.joinToString(",")}]$extra}"""

    private fun top(rows: List<String>, requests: String = "[]", serverTime: String = "5000", extraCache: String = "") =
        """{"cache":{"updated":{"otherUserGame":[${rows.joinToString(",")}]},"replaced":{"tblFriend":$requests},""" +
            """"serverTime":$serverTime$extraCache}}"""

    private val twoFriends = top(
        listOf(
            friendRow(
                "11",
                "111222333",
                listOf(slot(101, 1, 500, 1000, ce = 9000, limit = 4), slot(102, 2, 0, 4000)),
                listOf(slot(201, 5, 600, 2000)),
            ),
            friendRow("12", "444555666", listOf(slot(101, 3, 700, 900))),
        ),
    )

    private fun tbl(user: String, friend: String, status: Int) =
        """{"userId":$user,"friendId":$friend,"status":$status,"flag":0,"createdAt":1,"updatedAt":2}"""

    private fun plain(vararg ids: String) = ids.map { friendRow(it, it, listOf(slot(101, 1, 500, 1))) }

    private fun followers(vararg infos: String) =
        """{"cache":{"updated":{"userFollower":[{"followerInfo":[${infos.joinToString(",")}]}]}}}"""

    private fun info(
        type: Any,
        id: String,
        main: List<String>,
        event: List<String> = emptyList(),
        name: String = "Friend $id",
        lv: String = "120",
        mainIds: String = "[101,102,103]",
        eventIds: String = "[201,202,203]",
        grand: String? = "[]",
        extra: String = "",
    ) = """{"type":$type,"userId":"$id","userName":"$name","userLv":$lv,"message":"PRIVATE-MESSAGE",""" +
        """"mainSupportDeckIds":$mainIds,"eventSupportDeckIds":$eventIds,""" +
        """"userSvtLeaderHash":[${main.joinToString(
            ",",
        )}],"eventUserSvtLeaderHash":[${event.joinToString(",")}]""" +
        (grand?.let { ""","userSvtGrandHash":$it""" } ?: "") +
        ""","userClassBoardInfo":[],"followerClassStatistics":{},"pushUserSvtId":0,"tutorial1":0,"tutorial2":0$extra}"""

    private fun grandRow(svt: Long, seat: String?, bond: Long = 0, change: String? = null, extra: String = "") =
        """{"svtId":$svt,"lv":100,"treasureDeviceLv":2,"skillLv1":10,"skillLv2":10,"skillLv3":10,""" +
            (seat?.let { """"grandGraphId":$it,""" } ?: "") +
            """"equipTarget1":{"svtId":9400001,"limitCount":4,"lv":100},"equipTarget2":{"svtId":$bond,""" +
            """"limitCount":0,"lv":1},""" +
            """"equipTarget3":{"svtId":9400003,"limitCount":2,"lv":50},""" +
            """"script":{${change?.let { "\"equipTarget2SkillChange\":$it" } ?: ""}},"updatedAt":1799000000$extra}"""

    private val diagRow = """{"userId":"private-user-id","userName":"PRIVATE-NAME","friendCode":"987654321",""" +
        """"message":"PRIVATE-MESSAGE","userSvtLeaderHash":[{"svtId":500,"grandSvt":1},{"svtId":501,"grandSvt":0}],""" +
        """"eventUserSvtLeaderHash":{"event":{"svtId":502,"grandSvt":1}},""" +
        """"userSvtGrandHash":[{"svtId":503,"grandGraphId":10001,"script":{"equipTarget2SkillChange":1,""" +
        """"privateKey":"PRIVATE-SCRIPT"}},""" +
        """{"svtId":504,"script":{}},{"svtId":505,"script":{"equipTarget2SkillChange":"PRIVATE-VALUE"}}]}"""

    val updates: List<FriendUpdateCase> by lazy { buildUpdates() }

    private fun buildUpdates(): List<FriendUpdateCase> {
        val out = ArrayList<FriendUpdateCase>()
        fun add(case: FriendUpdateCase) {
            out += case
        }
        val two = rosterOf(twoFriends)

        add(
            FriendUpdateCase(
                "facts-number-and-string-ids-are-one-id",
                "follower/list",
                """{"cache":{"updated":{"userItem":[{"userId":7002},{"userId":"7002"}]}}}""",
                covers = listOf("facts", "q10"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-blank-nested-and-null-ids-are-ignored",
                "home/top",
                """{"cache":{"updated":{"userGame":[{"userId":"  "},{"userId":""},{"follower":{"userId":7003}},{"userId":{}},{"userId":null},{"userId":[1]},null,1,{"userId":7001}]}}}""",
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-two-ids-across-sections-conflict",
                "battle/result",
                """{"cache":{"replaced":{"userGame":[{"userId":7001}]},"deleted":{"userItem":[{"userId":7002}]}}}""",
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-every-own-table-and-section",
                "item/use",
                """{"cache":{"replaced":{"userCommandCode":[{"userId":7001}]},""" +
                    """"updated":{"userEquip":[{"userId":"7001"}],"userEvent":[{"userId":7001}]},""" +
                    """"deleted":{"userSvtCollection":[{"userId":7001}],"userQuest":[{"userId":"7001"}],"userSvt":[{"userId":7001}]}}}""",
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-other-tables-never-identify",
                "home/top",
                """{"cache":{"updated":{"userPresentBox":[{"userId":7002}],"userFollower":[{"userId":7003}],"tblFriend":[{"userId":7001,"friendId":11},{"userId":12,"friendId":7001}]}}}""",
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-missing-cache",
                "follower/list",
                """{"response":[]}""",
                prev = two,
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-cache-is-an-array",
                "follower/list",
                """{"cache":[]}""",
                prev = two,
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-cache-is-null",
                "battle/result",
                """{"cache":null}""",
                prev = two,
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-follower-info-empty-array",
                "follower/list",
                """{"cache":{"updated":{"userFollower":[{"followerInfo":[]}]}}}""",
                prev = two,
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-follower-info-object",
                "follower/list",
                """{"cache":{"updated":{"userFollower":[{"followerInfo":{"type":1,"userId":"11"}}]}}}""",
                prev = two,
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-follower-info-null",
                "follower/list",
                """{"cache":{"updated":{"userFollower":[{"followerInfo":null},null,5]}}}""",
                prev = two,
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-follower-info-type-quoted-one",
                "follower/list",
                followers(info("\"1\"", "11", listOf(slot(101, 1, 501, 4500)))),
                prev = two,
                covers = listOf("facts", "q10"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-follower-info-type-one-point-zero",
                "follower/list",
                followers(info("1.0", "11", listOf(slot(101, 1, 501, 4500)))),
                prev = two,
                covers = listOf("facts", "q10"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-follower-info-type-exponent",
                "follower/list",
                followers(info("1e0", "11", listOf(slot(101, 1, 501, 4500)))),
                prev = two,
                covers = listOf("facts", "q10"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-follower-info-on-home-top-is-not-in-view",
                "home/top",
                followers(info(1, "11", listOf(slot(101, 1, 501, 4500)))),
                prev = two,
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-friend-owner-on-follower-list",
                "follower/list",
                """{"cache":{"replaced":{"tblFriend":[{"userId":7001,"friendId":11}]},"updated":{"tblFriend":[{"userId":12,"friendId":"7001"}]}}}""",
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-friend-owner-on-battle-result-is-not-in-view",
                "battle/result",
                """{"cache":{"replaced":{"tblFriend":[{"userId":7001,"friendId":11}]},"updated":{"tblFriend":[{"userId":12,"friendId":7001}]}}}""",
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-login-uses-only-replaced-user-game",
                "login/top",
                """{"response":[{"nid":"login","resCode":"00"}],"cache":{"replaced":{"userGame":[{"userId":7002,"name":"M"}],"userItem":[{"userId":7009}]},"updated":{"userItem":[{"userId":7003}]}}}""",
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-login-without-user-game",
                "login/top",
                """{"response":[{"nid":"login","resCode":"00"}],"cache":{"replaced":{"userItem":[{"userId":7002}]}}}""",
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-login-two-user-game-ids",
                "login/top",
                """{"response":[{"nid":"login","resCode":"00"}],"cache":{"replaced":{"userGame":[{"userId":7002},{"userId":"7003"}]}}}""",
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-friend-top-own-ids",
                "friend/top",
                top(
                    plain("11"),
                    requests = "[${tbl("7001", "11", 3)},${tbl("12", "7001", 3)}]",
                    extraCache = ""","deleted":{"userItem":[{"userId":"7001"},{"userId":" "}]}""",
                ).replace(""""otherUserGame":""", """"userGame":[{"userId":7001},{"userId":null}],"otherUserGame":"""),
                covers = listOf("facts"),
            ),
        )
        add(
            FriendUpdateCase(
                "facts-friend-top-own-id-conflict",
                "friend/top",
                top(
                    plain("11"),
                    requests = "[${tbl("7001", "11", 3)},${tbl("12", "7001", 3)}]",
                ).replace(
                    """"otherUserGame":""",
                    """"userGame":[{"userId":7001},{"userId":"7002"}],"otherUserGame":""",
                ),
                covers = listOf("facts"),
            ),
        )
        for ((label, rows, updated) in listOf(
            Triple(
                "mixed-sides-across-sections",
                """[{"userId":7001,"friendId":11}]""",
                """[{"userId":12,"friendId":7001},{"userId":7001,"friendId":13}]""",
            ),
            Triple("no-common-id", """[{"userId":7001,"friendId":11},{"userId":7002,"friendId":12}]""", "[]"),
            Triple("one-row-is-not-enough", """[{"userId":7001,"friendId":11}]""", "[]"),
            Triple("two-common-ids", """[{"userId":7001,"friendId":11},{"userId":11,"friendId":7001}]""", "[]"),
            Triple("a-null-row", """[{"userId":7001,"friendId":11},null]""", "[]"),
            Triple(
                "number-and-string-ids",
                """[{"userId":"7001","friendId":11},{"userId":"12","friendId":7001}]""",
                "[]",
            ),
            Triple("a-blank-id", """[{"userId":7001,"friendId":" "},{"userId":12,"friendId":7001}]""", "[]"),
            Triple("a-missing-id", """[{"userId":7001},{"userId":12,"friendId":7001}]""", "[]"),
            Triple("an-object-id", """[{"userId":7001,"friendId":{"x":1}},{"userId":12,"friendId":7001}]""", "[]"),
            Triple("a-self-row", """[{"userId":7001,"friendId":7001},{"userId":12,"friendId":7001}]""", "[]"),
            Triple("one-self-row-is-not-enough", """[{"userId":7001,"friendId":7001}]""", "[]"),
        )) {
            add(
                FriendUpdateCase(
                    "facts-friend-owner-$label",
                    "friend/top",
                    """{"cache":{"replaced":{"tblFriend":$rows},"updated":{"tblFriend":$updated,"otherUserGame":[]},"serverTime":5}}""",
                    covers = listOf("facts"),
                ),
            )
        }

        add(FriendUpdateCase("top-keeps-friends-and-drops-empty-slots", "friend/top", twoFriends))
        add(
            FriendUpdateCase(
                "top-grand-flag-forms",
                "friend/top",
                top(
                    listOf(
                        "" to "11",
                        ""","grandSvt":1""" to "12",
                        ""","grandSvt":2""" to "13",
                        ""","grandSvt":0""" to "14",
                        ""","grandSvt":-1""" to "15",
                        ""","grandSvt":"unreadable"""" to "16",
                        ""","grandSvt":null""" to "17",
                        ""","grandSvt":"3"""" to "18",
                    ).map { (extra, id) ->
                        friendRow(id, null, listOf(slot(101, 1, 500, 1, extra = extra)))
                    },
                ),
                covers = listOf("q10"),
            ),
        )
        add(
            FriendUpdateCase(
                "top-requests-are-dropped",
                "friend/top",
                top(
                    plain("11", "12", "13", "14"),
                    requests = """[{"friendId":"11","status":1},{"friendId":"12","status":2},{"friendId":"13",""" +
                        """"status":3}]""",
                ),
            ),
        )
        add(
            FriendUpdateCase(
                "top-received-request-leaves-the-sender-out",
                "friend/top",
                top(plain("11", "12"), requests = "[${tbl("\"11\"", "7001", 1)},${tbl("7001", "\"12\"", 3)}]"),
            ),
        )
        add(
            FriendUpdateCase(
                "top-sent-request-leaves-the-receiver-out",
                "friend/top",
                top(plain("11", "12"), requests = "[${tbl("7001", "\"11\"", 2)},${tbl("\"12\"", "\"7001\"", 3)}]"),
            ),
        )
        add(
            FriendUpdateCase(
                "top-friends-in-both-directions-are-kept",
                "friend/top",
                top(plain("11", "12"), requests = "[${tbl("7001", "11", 3)},${tbl("12", "7001", 3)}]"),
            ),
        )
        add(
            FriendUpdateCase(
                "top-mix-of-requests-friends-and-untracked",
                "friend/top",
                top(
                    plain("11", "12", "13", "14", "15"),
                    requests = "[${tbl(
                        "11",
                        "7001",
                        1,
                    )},${tbl("7001", "12", 2)},${tbl("7001", "13", 3)},${tbl("14", "7001", 3)}]",
                ),
            ),
        )
        add(
            FriendUpdateCase(
                "top-numeric-and-string-request-ids",
                "friend/top",
                top(
                    plain("11", "12", "13", "14"),
                    requests = "[${tbl(
                        "11",
                        "\"7001\"",
                        1,
                    )},${tbl("\"7001\"", "12", 2)},${tbl("13", "7001", 3)},${tbl("\"7001\"", "\"14\"", 3)}]",
                ),
            ),
        )
        add(
            FriendUpdateCase(
                "top-request-status-forms",
                "friend/top",
                top(
                    plain("11", "12", "13", "14", "15"),
                    requests = """[{"friendId":"11","status":"1"},{"friendId":"12","status":2.0},""" +
                        """{"friendId":"13","status":1e0},{"friendId":"14","status":null},5,""" +
                        """{"userId":{"a":1},"friendId":"15","status":1}]""",
                ),
                covers = listOf("q10"),
            ),
        )
        add(
            FriendUpdateCase(
                "top-last-login-zero-and-mixed",
                "friend/top",
                top(
                    listOf(
                        friendRow("13", "1", listOf(slot(101, 1, 500, 0)), listOf(slot(201, 1, 500, 0))),
                        friendRow("14", "1", listOf(slot(101, 1, 500, 0)), listOf(slot(201, 1, 500, 70))),
                        friendRow("15", "1", listOf(slot(101, 1, 500, -40))),
                        friendRow("16", "1", emptyList()),
                    ),
                ),
            ),
        )
        add(
            FriendUpdateCase(
                "top-append-slots-follow-skill-ids",
                "friend/top",
                top(
                    listOf(
                        friendRow(
                            "11",
                            "1",
                            listOf(
                                slot(
                                    101,
                                    1,
                                    500,
                                    1,
                                    appends =
                                    """[{"skillId":3001000,"skillLv":1},{"skillId":3002000,""" +
                                        """"skillLv":2},{"skillId":3033000,"skillLv":4},{"skillId":3034000,""" +
                                        """"skillLv":5},{"skillId":3011000,"skillLv":3}]""",
                                ),
                            ),
                        ),
                        friendRow(
                            "12",
                            "1",
                            listOf(slot(101, 1, 500, 1, appends = """[{"skillId":3002000,"skillLv":7}]""")),
                        ),
                        friendRow(
                            "13",
                            "1",
                            listOf(
                                slot(
                                    101,
                                    1,
                                    500,
                                    1,
                                    appends =
                                    """[{"skillId":3002000,"skillLv":7},{"skillId":3002000},""" +
                                        """{"skillLv":9},5,{"skillId":"3001000","skillLv":"3"}]""",
                                ),
                            ),
                        ),
                        friendRow(
                            "14",
                            "1",
                            listOf(slot(101, 1, 500, 1, appends = """{"a":{"skillId":3001000,"skillLv":1}}""")),
                        ),
                    ),
                ),
                covers = listOf("q10"),
            ),
        )
        add(
            FriendUpdateCase(
                "top-second-ce",
                "friend/top",
                top(
                    listOf(
                        friendRow(
                            "21",
                            null,
                            listOf(
                                slot(
                                    101,
                                    1,
                                    500,
                                    1000,
                                    ce = 9000,
                                    limit = 4,
                                    extra = ""","equipTarget2":{"svtId":9100,"limitCount":3,"lv":80}""",
                                ),
                                slot(
                                    102,
                                    2,
                                    501,
                                    1000,
                                    ce = 9000,
                                    limit = 4,
                                    extra = ""","equipTarget2":{"svtId":0,"limitCount":0,"lv":0}""",
                                ),
                                slot(103, 3, 502, 1000, ce = 9000, limit = 4, extra = ""","equipTarget2":null"""),
                                slot(
                                    104,
                                    4,
                                    503,
                                    1000,
                                    ce = 9000,
                                    limit = 4,
                                    extra = ""","equipTarget2":{"svtId":9200}""",
                                ),
                                slot(
                                    105,
                                    5,
                                    504,
                                    1000,
                                    ce = 9000,
                                    limit = 4,
                                    extra = ""","equipTarget2":{"svtId":"9300","limitCount":"x","lv":null}""",
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )
        add(
            FriendUpdateCase(
                "top-duplicated-friend-row-last-value-first-position",
                "friend/top",
                """{"cache":{"updated":{"otherUserGame":[{"userId":"1","userName":"first","userLv":1,""" +
                    """"userSvtLeaderHash":[]},""" +
                    """{"userId":"2","userName":"other","userLv":1,"userSvtLeaderHash":[]},{"userId":1,"userName":"last","userLv":1,"userSvtLeaderHash":[]}]},"serverTime":5}}""",
                covers = listOf("q19"),
            ),
        )
        add(
            FriendUpdateCase(
                "top-slots-with-the-same-deck-and-class-keep-the-first",
                "friend/top",
                """{"cache":{"updated":{"otherUserGame":[{"userId":"1",""" +
                    """"userSvtLeaderHash":[{"supportDeckId":1,"classId":1,"svtId":100,"lv":90},""" +
                    """{"supportDeckId":1,"classId":1,"svtId":200,"lv":90}],"eventUserSvtLeaderHash":[{"supportDeckId":1,"classId":1,"svtId":300}]}]},"serverTime":5}}""",
                covers = listOf("q19"),
            ),
        )
        add(
            FriendUpdateCase(
                "top-slots-with-the-same-deck-and-another-class-are-kept",
                "friend/top",
                top(
                    listOf(
                        friendRow(
                            "11",
                            "1",
                            listOf(slot(101, 1, 500, 1), slot(101, 3, 510, 1), slot(101, 1, 520, 1)),
                            listOf(slot(101, 2, 530, 1)),
                        ),
                    ),
                ),
                covers = listOf("q19"),
            ),
        )
        add(
            FriendUpdateCase(
                "top-leader-hash-as-object-map",
                "friend/top",
                top(
                    listOf(
                        friendRow("11", "1", emptyList()).replace(
                            """"userSvtLeaderHash":[]""",
                            """"userSvtLeaderHash":{"b":${slot(102, 2, 600, 30)},"a":${slot(101, 1, 500, 20)},"c":5}""",
                        ),
                    ),
                ),
            ),
        )
        add(
            FriendUpdateCase(
                "top-board-scores",
                "friend/top",
                top(
                    listOf(
                        friendRow(
                            "31",
                            "1",
                            listOf(slot(101, 0, 500, 1)),
                            extra = ""","userSvtGrandHash":{},"userClassBoardInfo":[""" +
                                """{"classBoardBaseId":1,"squareIds":[1,2]},{"classBoardBaseId":1,"squareIds":[1]},""" +
                                """{"classBoardBaseId":9,"squareIds":[]},""" +
                                """{"classBoardBaseId":10001,"squareIds":[null]},""" +
                                """{"classBoardBaseId":10009,"squareIds":["1"]}]""",
                        ),
                    ),
                ),
            ),
        )
        add(
            FriendUpdateCase(
                "top-grand-slots",
                "friend/top",
                top(
                    listOf(
                        friendRow(
                            "31",
                            "1",
                            listOf(slot(101, 1, 500, 1)),
                            extra =
                            ""","userSvtGrandHash":[${grandRow(700, "1", 9400002, "1")},""" +
                                """${grandRow(
                                    701,
                                    "2",
                                    9400002,
                                )},${grandRow(702, "3", 0, "1")},${grandRow(703, null)},${grandRow(704, "1", 5)},""" +
                                """${grandRow(0, "4")},${grandRow(705, "\"5\"", 9400002, "\"1\"")}]""",
                        ),
                        friendRow(
                            "32",
                            "1",
                            listOf(slot(101, 1, 500, 1)),
                            extra = ""","userSvtGrandHash":{"x":${grandRow(
                                710,
                                "7",
                                1,
                                "2",
                            )},"y":${grandRow(711, "8")}}""",
                        ),
                        friendRow("33", "1", listOf(slot(101, 1, 500, 1)), extra = ""","userSvtGrandHash":null"""),
                    ),
                ),
            ),
        )
        add(
            FriendUpdateCase(
                "top-second-friend-top-removes-gone-friends",
                "friend/top",
                top(listOf(friendRow("12", "444555666", listOf(slot(101, 3, 700, 900)))), serverTime = "6000"),
                prev = two,
                now = 2,
            ),
        )
        add(FriendUpdateCase("top-same-friends-again-is-no-change", "friend/top", twoFriends, prev = two, now = 3))
        add(
            FriendUpdateCase(
                "top-same-friends-in-another-order-is-no-change",
                "friend/top",
                top(
                    listOf(
                        friendRow("12", "444555666", listOf(slot(101, 3, 700, 900))),
                        friendRow(
                            "11",
                            "111222333",
                            listOf(slot(101, 1, 500, 1000, ce = 9000, limit = 4), slot(102, 2, 0, 4000)),
                            listOf(slot(201, 5, 600, 2000)),
                        ),
                    ),
                ),
                prev = two,
                now = 3,
                covers = listOf("q19"),
            ),
        )
        add(
            FriendUpdateCase(
                "top-same-friends-with-a-new-server-time-is-a-change",
                "friend/top",
                twoFriends.replace(""""serverTime":5000""", """"serverTime":5001"""),
                prev = two,
            ),
        )
        add(
            FriendUpdateCase(
                "top-without-server-time-uses-now",
                "friend/top",
                twoFriends.replace(""","serverTime":5000""", ""),
                now = 1_800_000_123,
            ),
        )
        add(
            FriendUpdateCase(
                "top-server-time-null-uses-now",
                "friend/top",
                twoFriends.replace(""""serverTime":5000""", """"serverTime":null"""),
                now = 1_800_000_124,
            ),
        )
        add(
            FriendUpdateCase(
                "top-server-time-quoted",
                "friend/top",
                twoFriends.replace(""""serverTime":5000""", """"serverTime":"5002""""),
                covers = listOf("q10"),
            ),
        )
        add(
            FriendUpdateCase(
                "top-server-time-exponent",
                "friend/top",
                twoFriends.replace(""""serverTime":5000""", """"serverTime":5e3"""),
                covers = listOf("q10"),
            ),
        )
        add(
            FriendUpdateCase(
                "top-server-time-unreadable-uses-now",
                "friend/top",
                twoFriends.replace(""""serverTime":5000""", """"serverTime":"soon""""),
                covers = listOf("q10"),
            ),
        )
        for ((label, bad) in listOf(
            "empty-body" to """{}""",
            "cache-not-object" to """{"cache":5}""",
            "other-user-game-not-array" to """{"cache":{"updated":{"otherUserGame":"x"}}}""",
            "updated-without-rows" to """{"cache":{"updated":{}}}""",
            "rows-without-a-string-user-id" to
                """{"cache":{"updated":{"otherUserGame":[1,"a",null,{"userId":{"x":1}},{"userId":null}]}}}""",
        )) {
            add(
                FriendUpdateCase(
                    "top-malformed-$label-keeps-the-roster",
                    "friend/top",
                    bad,
                    prev = two,
                    now = 9,
                    covers = listOf("q19"),
                ),
            )
            add(FriendUpdateCase("top-malformed-$label-without-a-roster", "friend/top", bad, now = 9))
        }
        add(FriendUpdateCase("top-empty-rows-empty-the-roster", "friend/top", top(emptyList()), prev = two, now = 9))
        add(
            FriendUpdateCase(
                "top-unreadable-previous-file-counts-as-none",
                "friend/top",
                twoFriends,
                prev = "[]".toByteArray(),
            ),
        )
        add(
            FriendUpdateCase(
                "top-number-forms",
                "friend/top",
                top(
                    listOf(
                        """{"userId":11,"userName":7,"userLv":"120","friendCode":123,""" +
                            """"mainSupportDeckIds":[1,"2",3.5,null,"x",1e1],"eventSupportDeckIds":"x",""" +
                            """"userSvtLeaderHash":[{"supportDeckId":"101","classId":4294967297,""" +
                            """"svtId":"500","lv":1e2,"treasureDeviceLv":-1,""" +
                            """"skillLv1":" 10","skillLv2":"+9","skillLv3":true,"updatedAt":"77",""" +
                            """"equipTarget1":{"svtId":"9000","limitCount":"4","lv":"100"}},""" +
                            """{"supportDeckId":102,"classId":2,"svtId":"0"},{"supportDeckId":103,""" +
                            """"classId":3,"svtId":1.0},{"supportDeckId":104,"classId":4,""" +
                            """"svtId":9223372036854775807},""" +
                            """{"supportDeckId":105,"classId":5,"svtId":99999999999999999999}]}""",
                        """{"userId":"12","userName":null,"userLv":2147483648,"friendCode":"   ","userSvtLeaderHash":[]}""",
                        """{"userId":"13","friendCode":"　","userLv":-5,"userSvtLeaderHash":null}""",
                        """{"userId":"","userName":"empty id"}""",
                        """{"userId":true,"userName":"boolean id"}""",
                    ),
                ),
                covers = listOf("q10"),
            ),
        )
        add(
            FriendUpdateCase(
                "top-names-with-escapes-and-unicode",
                "friend/top",
                top(
                    listOf(
                        """{"userId":"11","userName":"Frénd \"q\" \\ / \/ \n\t\u0001\u007f","friendCode":"😀 code","userSvtLeaderHash":[]}""",
                        """{"userId":"12","userName":"\u0000","userSvtLeaderHash":[]}""",
                        """{"userId":"13","userName":"escaped id","userSvtLeaderHash":[]}""",
                    ),
                ),
            ),
        )
        add(
            FriendUpdateCase(
                "top-name-with-a-lone-surrogate",
                "friend/top",
                top(
                    listOf(
                        """{"userId":"11","userName":"a\ud800b","userSvtLeaderHash":[]}""",
                    ),
                ),
                covers = listOf("q22"),
            ),
        )
        add(FriendUpdateCase("top-on-jp", "friend/top", twoFriends, server = "JP"))

        val grandRoster = rosterOf(
            top(
                listOf(
                    friendRow(
                        "11",
                        "111222333",
                        listOf(slot(101, 1, 500, 1, extra = ""","grandSvt":1""")),
                        listOf(slot(201, 1, 500, 1, extra = ""","grandSvt":1""")),
                        extra = ""","userSvtGrandHash":[${grandRow(700, "1", 9400002, "1")}]""",
                    ),
                ),
            ),
        )
        add(
            FriendUpdateCase(
                "followers-keep-the-friend-code-and-add-a-new-friend",
                "follower/list",
                followers(
                    info(1, "11", listOf(slot(101, 1, 501, 4500)), name = "Renamed", lv = "121"),
                    info(1, "99", listOf(slot(101, 4, 800, 4400)), name = "Newcomer", lv = "50"),
                ),
                prev = two,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-without-allow-new-skip-a-new-friend",
                "follower/list",
                followers(
                    info(1, "11", listOf(slot(101, 1, 501, 4500)), name = "Renamed", lv = "121"),
                    info(1, "99", listOf(slot(101, 4, 800, 4400)), name = "Newcomer", lv = "50"),
                ),
                prev = two,
                allowNew = false,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-only-new-friends-without-allow-new-is-no-change",
                "follower/list",
                followers(
                    info(1, "99", listOf(slot(101, 4, 800, 4400))),
                ),
                prev = two,
                allowNew = false,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-other-types-are-ignored",
                "follower/list",
                followers(
                    info(2, "11", listOf(slot(101, 1, 999, 9999)), name = "Stranger"),
                    info(2, "77", listOf(slot(101, 1, 999, 9999)), name = "Stranger"),
                    info("null", "78", listOf(slot(101, 1, 999, 9999))),
                ),
                prev = two,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-change-a-slot-and-remove-a-missing-one-of-the-same-deck",
                "follower/list",
                followers(
                    info(1, "11", listOf(slot(101, 1, 501, 5000, ce = 9000, limit = 4))),
                ),
                prev = rosterOf(
                    top(
                        listOf(
                            friendRow(
                                "11",
                                "111222333",
                                listOf(slot(101, 1, 500, 1000), slot(101, 3, 510, 1000), slot(102, 2, 520, 1000)),
                                listOf(slot(201, 5, 600, 2000)),
                            ),
                        ),
                    ),
                ),
            ),
        )
        add(
            FriendUpdateCase(
                "followers-empty-event-hash-keeps-event-slots",
                "follower/list",
                followers(
                    info(1, "11", listOf(slot(101, 1, 500, 3000))),
                ),
                prev = two,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-event-hash-replaces-event-slots",
                "battle/result",
                followers(
                    info(1, "11", listOf(slot(101, 1, 500, 3000)), listOf(slot(201, 5, 650, 3000))),
                ),
                prev = two,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-deck-ids-and-last-login-come-from-the-info",
                "follower/list",
                followers(
                    info(
                        1,
                        "11",
                        listOf(slot(111, 1, 500, 7000), slot(112, 2, 0, 8000)),
                        mainIds = "[111,112,113]",
                        eventIds = "[]",
                    ),
                    info(
                        1,
                        "99",
                        listOf(slot(121, 1, 800, 100)),
                        mainIds = "[121,122,123]",
                        eventIds = "[221,222,223]",
                    ),
                ),
                prev = two,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-slot-fields-on-the-info-are-not-slots",
                "follower/list",
                followers("""{"type":1,"userId":"11",${slot(101, 1, 999, 9999).removePrefix("{")}"""),
                prev = two,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-need-an-existing-roster",
                "follower/list",
                followers(
                    info(1, "11", listOf(slot(101, 1, 500, 3000))),
                ),
            ),
        )
        add(
            FriendUpdateCase(
                "followers-battle-result-merges",
                "battle/result",
                followers(
                    info(1, "11", listOf(slot(101, 1, 500, 3000))),
                ).replace(
                    """{"cache":""",
                    """{"response":[{"nid":"battle_result","resCode":"00","success":{}}],"cache":""",
                ),
                prev = two,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-grand-hash-replaces-grand-slots",
                "follower/list",
                followers(
                    info(1, "11", listOf(slot(101, 1, 500, 2)), grand = "[${grandRow(720, "2", 0)}]"),
                ),
                prev = grandRoster,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-grand-hash-null-empties-grand-slots",
                "follower/list",
                followers(
                    info(1, "11", listOf(slot(101, 1, 500, 2)), grand = "null"),
                ),
                prev = grandRoster,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-without-grand-hash-keep-grand-slots",
                "follower/list",
                followers(
                    info(1, "11", listOf(slot(101, 1, 500, 2)), grand = null),
                ),
                prev = grandRoster,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-refresh-the-grand-flag-and-keep-the-event-slot",
                "follower/list",
                followers(
                    info(
                        1,
                        "11",
                        listOf(slot(101, 1, 500, 2, extra = ""","grandSvt":0""")),
                        grand = null,
                        eventIds = "[]",
                    ),
                ),
                prev = grandRoster,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-same-user-twice-in-one-response",
                "follower/list",
                followers(
                    info(1, "11", listOf(slot(101, 1, 501, 4500)), name = "First"),
                    info(1, "11", listOf(slot(102, 2, 502, 4600)), name = "Second", mainIds = "[]"),
                ),
                prev = two,
                covers = listOf("q19"),
            ),
        )
        add(
            FriendUpdateCase(
                "followers-same-values-are-no-change",
                "follower/list",
                followers(
                    info(1, "12", listOf(slot(101, 3, 700, 900)), name = "Friend 12", lv = "120", grand = null),
                ),
                prev = two,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-number-forms",
                "follower/list",
                followers(
                    """{"type":1,"userId":11,"userName":"N","userLv":"121","friendCode":"  ","mainSupportDeckIds":["101",102],"userSvtLeaderHash":[${slot(
                        101,
                        1,
                        502,
                        4700,
                    )}]}""",
                    """{"type":1,"userName":"no id","userSvtLeaderHash":[${slot(101, 1, 502, 4700)}]}""",
                    """{"type":1,"userId":"12","userLv":4294967298,"friendCode":7,"userSvtLeaderHash":{"a":${slot(
                        101,
                        3,
                        701,
                        -5,
                    )}}}""",
                ),
                prev = two,
                covers = listOf("q10"),
            ),
        )
        add(
            FriendUpdateCase(
                "followers-cache-missing",
                "follower/list",
                """{"cache":{"updated":{"userFollower":7}}}""",
                prev = two,
            ),
        )
        add(
            FriendUpdateCase(
                "followers-on-jp",
                "follower/list",
                followers(
                    info(1, "11", listOf(slot(101, 1, 501, 4500)), name = "Renamed"),
                ),
                prev = two,
                server = "JP",
            ),
        )
        add(
            FriendUpdateCase(
                "followers-previous-key-differs-from-user-id",
                "follower/list",
                followers(
                    info(1, "11", listOf(slot(101, 1, 501, 4500)), name = "Renamed"),
                ),
                prev = (
                    """{"updatedAt":7,"friends":{"11":{"userId":"x","name":"Old"},""" +
                        """"12":{"userId":"12"}}}"""
                    ).toByteArray(),
            ),
        )
        add(
            FriendUpdateCase(
                "followers-with-an-unreadable-previous-file",
                "follower/list",
                followers(
                    info(1, "11", listOf(slot(101, 1, 501, 4500))),
                ),
                prev = """{"friends":{"11":{"name":"no user id"}}}""".toByteArray(),
            ),
        )
        add(FriendUpdateCase("other-path-leaves-the-roster", "shop/purchase", twoFriends, prev = two))

        add(
            FriendUpdateCase(
                "diagnostic-friend-top-on-kr",
                "friend/top",
                """{"cache":{"updated":{"otherUserGame":[$diagRow,$diagRow]}}}""",
                covers = listOf("q20"),
            ),
        )
        add(
            FriendUpdateCase(
                "diagnostic-friend-top-on-jp",
                "friend/top",
                """{"cache":{"updated":{"otherUserGame":[$diagRow,$diagRow]}}}""",
                server = "JP",
                covers = listOf("q20"),
            ),
        )
        val diagFollowers = """{"cache":{"updated":{"userFollower":[{"followerInfo":[$diagRow]},""" +
            """{"followerInfo":[{"userId":"another-private-id","userSvtLeaderHash":[{"grandSvt":0},{"grandSvt":"invalid"},{}]}]}]}}}"""
        add(
            FriendUpdateCase(
                "diagnostic-followers-on-follower-list",
                "follower/list",
                diagFollowers,
                server = "JP",
                now = 43,
            ),
        )
        add(
            FriendUpdateCase(
                "diagnostic-followers-on-battle-result",
                "battle/result",
                diagFollowers,
                server = "JP",
                now = 43,
            ),
        )
        add(
            FriendUpdateCase(
                "diagnostic-grand-object-map",
                "friend/top",
                """{"cache":{"updated":{"otherUserGame":[${diagRow.replace(
                    """"userSvtGrandHash":[""",
                    """"userSvtGrandHash":{"0":""",
                )
                    .replace(
                        """}},{"svtId":504""",
                        """}},"1":{"svtId":504""",
                    ).replace("""}},{"svtId":505""", """}},"2":{"svtId":505""")
                    .replace("""PRIVATE-VALUE"}}]}""", """PRIVATE-VALUE"}}}}""")}]}}}""",
                now = 42,
            ),
        )
        add(
            FriendUpdateCase(
                "diagnostic-empty-rows",
                "friend/top",
                """{"cache":{"updated":{"otherUserGame":[]}}}""",
                now = 1,
            ),
        )
        add(
            FriendUpdateCase(
                "diagnostic-friend-top-without-updated",
                "friend/top",
                """{"cache":{"replaced":{"tblFriend":[]}}}""",
            ),
        )
        add(
            FriendUpdateCase(
                "diagnostic-battle-result-without-followers",
                "battle/result",
                """{"cache":{"updated":{"userItem":[]}}}""",
                now = 2,
            ),
        )
        add(
            FriendUpdateCase(
                "diagnostic-follower-list-followers-not-an-array",
                "follower/list",
                """{"cache":{"updated":{"userFollower":{"a":1}}}}""",
            ),
        )
        add(
            FriendUpdateCase(
                "diagnostic-numeric-keys-sort-as-text",
                "friend/top",
                """{"cache":{"updated":{"otherUserGame":[{"userId":"1","userSvtGrandHash":[{"svtId":1,""" +
                    """"script":{"equipTarget2SkillChange":2}},""" +
                    """{"svtId":1,"script":{"equipTarget2SkillChange":10}},{"svtId":1,""" +
                    """"script":{"equipTarget2SkillChange":1}},""" +
                    """{"svtId":1,"script":{"equipTarget2SkillChange":-3}},{"svtId":1,""" +
                    """"script":{"equipTarget2SkillChange":"7"}},{"svtId":1,"script":5}],""" +
                    """"userSvtLeaderHash":[{"svtId":1,"grandSvt":10},{"svtId":1,"grandSvt":2},{"svtId":1,""" +
                    """"grandSvt":"1"},{"svtId":1,"grandSvt":1e1},{"svtId":1,"grandSvt":-1}],""" +
                    """"zKey":1,"10":1,"2":1,"B":1,"a":1,"é":1,"Ａ":1,"😀":1}]}}}""",
                covers = listOf("q20", "q10"),
            ),
        )
        add(
            FriendUpdateCase(
                "diagnostic-first-row-not-an-object",
                "friend/top",
                """{"cache":{"updated":{"otherUserGame":[5,null,{"userId":"1","userSvtLeaderHash":{"k":{"svtId":1,"b":1,"a":2}}}]}}}""",
            ),
        )
        add(
            FriendUpdateCase(
                "diagnostic-home-top-has-none",
                "home/top",
                """{"cache":{"updated":{"otherUserGame":[$diagRow]}}}""",
            ),
        )
        return out
    }

    val reads: List<FriendReadCase> by lazy { buildReads() }

    private fun buildReads(): List<FriendReadCase> {
        val out = ArrayList<FriendReadCase>()
        fun add(name: String, text: String, vararg covers: String) {
            out += FriendReadCase(name, text, covers.toList())
        }
        add(
            "old-json-without-grand-fields",
            """{"friends":{"11":{"userId":"11","slots":[{"deckId":101,"classId":1,"svtId":500}]}}}""",
            "old",
        )
        add(
            "old-json-without-second-ce-fields",
            """{"updatedAt":5,"friends":{"1":{"userId":"1","slots":[{"deckId":101,"classId":1,"svtId":500,"ceId":9000,"ceLimitCount":4,"ceLv":100}]}}}""",
            "old",
        )
        add(
            "current-format-with-grand-fields",
            String(
                rosterOf(
                    top(
                        listOf(
                            friendRow(
                                "11",
                                "111222333",
                                listOf(
                                    slot(
                                        101,
                                        1,
                                        500,
                                        1,
                                        extra =
                                        ""","grandSvt":1,"equipTarget2":{"svtId":9100,"limitCount":3,""" +
                                            """"lv":80}""",
                                    ),
                                ),
                                extra = ""","userSvtGrandHash":[${grandRow(
                                    700,
                                    "1",
                                    9400002,
                                    "1",
                                )},${grandRow(701, "2", 9400002)}]""",
                            ),
                            friendRow("12", null, emptyList()),
                        ),
                    ),
                ),
                Charsets.UTF_8,
            ),
        )
        add(
            "explicit-defaults-are-left-out",
            """{"updatedAt":0,"friends":{"1":{"userId":"1","name":"","lv":0,"friendCode":null,""" +
                """"mainDeckIds":[],"eventDeckIds":[],"lastLogin":0,""" +
                """"slots":[{"deckId":1,"classId":1,"svtId":1,"lv":0,"np":0,"skills":[],"appends":[null,""" +
                """null,null,null,null],"ceId":0,"ceLimitCount":0,"ceLv":0,"ce2Id":null,""" +
                """"ce2LimitCount":null,"ce2Lv":null,"updatedAt":0,"grand":false}],""" +
                """"grandSlots":[{"seat":1,"svtId":2,"ce1":{"id":0,"limitCount":0,"lv":0},"ce3":{},"bondCeId":null,"bondEffect":"None"}]}}}""",
            "q19",
        )
        add(
            "non-default-lists",
            """{"friends":{"1":{"userId":"1","slots":[{"deckId":1,"classId":1,"svtId":1,"appends":[1,null,2],"skills":[0,0,0]},{"deckId":1,"classId":2,"svtId":1,"appends":[]}]}}}""",
            "q19",
        )
        add("empty-object", "{}")
        add(
            "pretty-printed",
            "{\n  \"updatedAt\" : 3 ,\n  \"friends\" : {\n    \"1\" : { \"userId\" : \"1\" }\n  }\n}\n",
        )
        add("key-differs-from-user-id", """{"friends":{"a":{"userId":"b"}}}""")
        add("duplicate-top-level-key", """{"updatedAt":1,"updatedAt":2}""")
        add(
            "duplicate-friend-key",
            """{"friends":{"1":{"userId":"1","name":"first"},"2":{"userId":"2"},"1":{"userId":"1","name":"last"}}}""",
            "q19",
        )
        add(
            "quoted-numbers",
            """{"updatedAt":"5","friends":{"1":{"userId":"1","lv":"7","slots":[{"deckId":"1","classId":"2","svtId":"3"}]}}}""",
            "q10",
        )
        add("exponent-number", """{"updatedAt":5e2}""", "q10")
        add("float-number", """{"updatedAt":1.5}""", "q10")
        add("int-overflow", """{"friends":{"1":{"userId":"1","lv":3000000000}}}""", "q10")
        add("long-overflow", """{"updatedAt":99999999999999999999}""", "q10")
        add("negative-numbers", """{"updatedAt":-5,"friends":{"1":{"userId":"1","lv":-1}}}""")
        add(
            "bool-quoted",
            """{"friends":{"1":{"userId":"1","slots":[{"deckId":1,"classId":1,"svtId":1,"grand":"true"}]}}}""",
        )
        add(
            "bool-capital",
            """{"friends":{"1":{"userId":"1","slots":[{"deckId":1,"classId":1,"svtId":1,"grand":True}]}}}""",
        )
        add(
            "bool-number",
            """{"friends":{"1":{"userId":"1","slots":[{"deckId":1,"classId":1,"svtId":1,"grand":1}]}}}""",
        )
        add(
            "enum-lowercase",
            """{"friends":{"1":{"userId":"1","grandSlots":[{"seat":1,"svtId":2,"bondEffect":"base"}]}}}""",
        )
        add("enum-base", """{"friends":{"1":{"userId":"1","grandSlots":[{"seat":1,"svtId":2,"bondEffect":"Base"}]}}}""")
        add("string-field-with-a-number", """{"friends":{"1":{"userId":"1","name":5}}}""")
        add("user-id-number", """{"friends":{"1":{"userId":1}}}""")
        add("null-for-a-non-null-field", """{"friends":{"1":{"userId":"1","name":null}}}""")
        add("null-for-a-nullable-field", """{"friends":{"1":{"userId":"1","friendCode":null}}}""")
        add("null-list", """{"friends":{"1":{"userId":"1","slots":null}}}""")
        add("null-friend", """{"friends":{"1":null}}""")
        add(
            "null-in-skills",
            """{"friends":{"1":{"userId":"1","slots":[{"deckId":1,"classId":1,"svtId":1,"skills":[1,null]}]}}}""",
        )
        add("unknown-top-level-key", """{"updatedAt":1,"version":2}""")
        add("unknown-friend-key", """{"friends":{"1":{"userId":"1","message":"x"}}}""")
        add(
            "unknown-slot-key",
            """{"friends":{"1":{"userId":"1","slots":[{"deckId":1,"classId":1,"svtId":1,"extra":0}]}}}""",
        )
        add("missing-user-id", """{"friends":{"1":{"name":"x"}}}""")
        add("missing-deck-id", """{"friends":{"1":{"userId":"1","slots":[{"classId":1,"svtId":1}]}}}""")
        add("missing-seat", """{"friends":{"1":{"userId":"1","grandSlots":[{"svtId":1}]}}}""")
        add("array", "[]")
        add("empty-file", "")
        add("truncated", """{"friends":{"1":""")
        add("trailing-garbage", "{} x")
        add("trailing-comma", """{"updatedAt":1,}""")
        add("escaped-strings", """{"friends":{"1":{"userId":"1","name":"a\/b é \"q\" 😀","friendCode":"\t"}}}""")
        add("lone-surrogate", """{"friends":{"1":{"userId":"1","name":"a\ud800b"}}}""", "q22")
        add("unquoted-string", """{"friends":{"1":{"userId":abc}}}""")
        add("duplicate-top-level-key-with-an-invalid-first-value", """{"updatedAt":"x","updatedAt":2}""")
        add("duplicate-top-level-key-with-an-invalid-last-value", """{"updatedAt":2,"updatedAt":"x"}""")
        add("duplicate-top-level-key-with-an-invalid-middle-value", """{"updatedAt":1,"updatedAt":"x","updatedAt":3}""")
        add("duplicate-friend-key-with-an-invalid-first-value", """{"friends":{"1":{"userId":5},"1":{"userId":"1"}}}""")
        add(
            "duplicate-friend-key-with-an-unknown-key-first",
            """{"friends":{"1":{"userId":"1","message":"x"},"1":{"userId":"1"}}}""",
        )
        add(
            "duplicate-friend-key-with-a-missing-user-id-first",
            """{"friends":{"1":{"name":"a"},"1":{"userId":"1"}}}""",
        )
        add(
            "duplicate-friends-with-an-unknown-key-first",
            """{"friends":{"1":{"userId":"1","message":"x"}},"friends":{"2":{"userId":"2"}}}""",
        )
        add(
            "duplicate-friends-maps-do-not-merge",
            """{"friends":{"1":{"userId":"1"}},"friends":{"2":{"userId":"2"}}}""",
        )
        add(
            "duplicate-friend-field-with-an-invalid-first-value",
            """{"friends":{"1":{"userId":"1","lv":"x","lv":3}}}""",
        )
        add(
            "duplicate-friend-field-last-value-wins",
            """{"friends":{"1":{"userId":"1","name":"a","lv":1,"name":"b"}}}""",
        )
        add(
            "duplicate-slot-field-with-an-invalid-first-value",
            """{"friends":{"1":{"userId":"1","slots":[{"deckId":"x","deckId":1,"classId":1,"svtId":1}]}}}""",
        )
        add(
            "duplicate-slot-lists-do-not-merge",
            """{"friends":{"1":{"userId":"1","slots":[{"deckId":1,"classId":1,"svtId":1}],"slots":[{"deckId":2,"classId":1,"svtId":2}]}}}""",
        )
        add(
            "duplicate-grand-field-with-an-invalid-first-value",
            """{"friends":{"1":{"userId":"1","grandSlots":[{"seat":1,"svtId":2,"bondEffect":"base","bondEffect":"Base"}]}}}""",
        )
        add(
            "duplicate-ce-field-with-an-invalid-first-value",
            """{"friends":{"1":{"userId":"1","grandSlots":[{"seat":1,"svtId":2,"ce1":{"id":"x","id":3}}]}}}""",
        )
        add(
            "duplicate-ce-objects-with-an-unknown-key-first",
            """{"friends":{"1":{"userId":"1","grandSlots":[{"seat":1,"svtId":2,"ce1":{"id":1,"other":0},"ce1":{"id":3}}]}}}""",
        )
        add("duplicate-required-field-null-first", """{"friends":{"1":{"userId":null,"userId":"1"}}}""")
        add(
            "duplicate-field-in-a-second-similar-slot",
            """{"friends":{"1":{"userId":"1","slots":[{"deckId":1,"classId":1,"svtId":1},{"deckId":2,"classId":1,"svtId":1,"svtId":2}]}}}""",
        )
        add(
            "duplicate-friend-key-with-an-unknown-key-only-later",
            """{"friends":{"1":{"userId":"1"},"1":{"userId":"1","message":"x"}}}""",
        )
        add(
            "duplicate-friend-field-three-times-invalid-middle",
            """{"friends":{"1":{"userId":"1","lv":1,"lv":"x","lv":3}}}""",
        )
        add(
            "duplicate-slot-field-three-times-invalid-middle",
            """{"friends":{"1":{"userId":"1","slots":[{"deckId":1,"deckId":"x","deckId":2,"classId":1,"svtId":1}]}}}""",
        )
        add(
            "duplicate-friend-key-with-different-user-ids",
            """{"friends":{"1":{"userId":"a","name":"first"},"2":{"userId":"2"},"1":{"userId":"b","name":"last"}}}""",
        )
        add(
            "duplicate-field-in-a-second-similar-slot-invalid-first",
            """{"friends":{"1":{"userId":"1","slots":[{"deckId":1,"classId":1,"svtId":1},{"deckId":2,"classId":1,"svtId":"x","svtId":2}]}}}""",
        )
        return out
    }
}

class CaptureC2FriendCorpusTest {
    @TempDir lateinit var directory: File

    private val folder = File(requireNotNull(System.getProperty("fga.captureC2Friends")) { "fga.captureC2Friends" })

    private fun idKind(id: String?): JsonElement = buildJsonObject {
        when (id) {
            null -> put("kind", "none")

            AccountRouting.CONFLICT -> put("kind", "conflict")

            else -> {
                put("kind", "one")
                put("id", id)
            }
        }
    }

    private fun readRoster(bytes: ByteArray?): FriendRoster? =
        bytes?.let { runCatching { ByteArrayInputStream(it).use(FriendRoster::fromStream) }.getOrNull() }

    private fun updateFiles(case: FriendUpdateCase, scratch: File): Map<String, ByteArray> {
        val out = linkedMapOf<String, ByteArray>()
        val target = FriendCorpusCases.target(case)
        out["update/${case.name}.meta.json"] = buildJsonObject {
            put("target", target)
            put("now", case.now)
            put("allowNew", case.allowNew)
            put("covers", buildJsonArray { case.covers.forEach { add(JsonPrimitive(it)) } })
        }.toString().toByteArray(Charsets.UTF_8)
        val body = case.body.toByteArray(Charsets.UTF_8)
        out["update/${case.name}.body"] = body
        case.prev?.let { out["update/${case.name}.prev.json"] = it }
        val parsed = KotlinCaptureParser().parse(target, body, null)
        val golden = buildJsonObject {
            if (parsed == null) {
                put("parse", "refused")
                return@buildJsonObject
            }
            put("parse", "ok")
            val view = parsed.view
            put(
                "facts",
                buildJsonObject {
                    put("userId", idKind(AccountRouting.bodyUserId(target, view)))
                    put("friendOwner", AccountRouting.friendOwner(view))
                    put("hasFollowerInfo", FriendRoster.hasFollowerInfo(view))
                    put("replacesAccount", parsed.replacesAccount)
                },
            )
            val previous = readRoster(case.prev)
            put(
                "previous",
                if (case.prev == null) {
                    "none"
                } else if (previous == null) {
                    "unreadable"
                } else {
                    "loaded"
                },
            )
            val next = FriendRoster.update(previous, CaptureNames.path(target), view, case.now, case.allowNew)
            val changed = next != null && next != previous
            put(
                "update",
                if (!changed) {
                    JsonPrimitive("noChange")
                } else {
                    buildJsonObject {
                        put("result", "changed")
                        put("friendCount", next!!.friends.size)
                        put("updatedAt", next.updatedAt)
                    }
                },
            )
            if (changed) out["update/${case.name}.next.json"] = FriendCorpusCases.rosterBytes(next!!)
            val capture = File(scratch, case.name).also { it.mkdirs() }
            val warnings = mutableListOf<String>()
            kotlinAccounts(warn = warnings::add).apply { load(capture) }.recordFriendFields(target, view, case.now)
            check(warnings.isEmpty()) { "${case.name}: $warnings" }
            val diagnostic = File(capture, "diagnostics/friend-fields.json")
            put("diagnostic", diagnostic.isFile)
            if (diagnostic.isFile) out["update/${case.name}.diag.json"] = diagnostic.readBytes()
        }
        out["update/${case.name}.golden.json"] = golden.toString().toByteArray(Charsets.UTF_8)
        return out
    }

    private fun readFiles(case: FriendReadCase): Map<String, ByteArray> {
        val out = linkedMapOf<String, ByteArray>()
        val input = case.text.toByteArray(Charsets.UTF_8)
        out["read/${case.name}.json"] = input
        val roster = readRoster(input)
        out["read/${case.name}.golden.json"] = buildJsonObject {
            put("readable", roster != null)
            put("friendCount", roster?.friends?.size)
            put("updatedAt", roster?.updatedAt)
            put("covers", buildJsonArray { case.covers.forEach { add(JsonPrimitive(it)) } })
        }.toString().toByteArray(Charsets.UTF_8)
        if (roster != null) out["read/${case.name}.written.json"] = FriendCorpusCases.rosterBytes(roster)
        return out
    }

    private fun files(label: String): Map<String, ByteArray> {
        val scratch = File(directory, label)
        val out = sortedMapOf<String, ByteArray>()
        FriendCorpusCases.updates.forEach { out.putAll(updateFiles(it, scratch)) }
        FriendCorpusCases.reads.forEach { out.putAll(readFiles(it)) }
        return out
    }

    private fun onDisk(): Map<String, ByteArray> = folder.walkTopDown()
        .filter { it.isFile && it.name != ".gitattributes" }
        .associate { it.relativeTo(folder).invariantSeparatorsPath to it.readBytes() }

    @Test fun writeCorpus() {
        assumeTrue(System.getenv("FGA_C2_CORPUS_WRITE") == "1", "FGA_C2_CORPUS_WRITE is not set")
        folder.mkdirs()
        folder.walkTopDown().filter {
            it.isFile && it.name != ".gitattributes"
        }.forEach { assertTrue(it.delete(), it.path) }
        val files = files("write")
        files.forEach { (path, bytes) -> File(folder, path).also { it.parentFile.mkdirs() }.writeBytes(bytes) }
        println(
            "C2 FRIEND CORPUS updates=${FriendCorpusCases.updates.size} reads=${FriendCorpusCases.reads.size} files=${files.size}",
        )
    }

    @Test fun corpusMatchesTheKotlinFriendRoster() {
        val expected = files("check")
        val disk = onDisk()
        assertEquals(expected.keys, disk.keys)
        for ((path, bytes) in expected) assertTrue(bytes.contentEquals(disk.getValue(path)), "differs: $path")
    }

    @Test fun caseNamesAreUniqueAndEveryKindHappens() {
        val names = FriendCorpusCases.updates.map { it.name }
        assertEquals(names.size, names.toSet().size)
        assertEquals(FriendCorpusCases.reads.size, FriendCorpusCases.reads.map { it.name }.toSet().size)
        val files = files("kinds")
        val goldens = files.filterKeys {
            it.startsWith("update/") && it.endsWith(".golden.json")
        }.values.map { String(it, Charsets.UTF_8) }
        assertTrue(goldens.any { "\"changed\"" in it })
        assertTrue(goldens.any { "\"noChange\"" in it })
        assertTrue(goldens.any { "\"diagnostic\":true" in it })
        assertTrue(goldens.any { "\"kind\":\"conflict\"" in it })
        assertTrue(goldens.any { "\"previous\":\"unreadable\"" in it })
        val reads = files.filterKeys {
            it.startsWith("read/") && it.endsWith(".golden.json")
        }.values.map { String(it, Charsets.UTF_8) }
        assertTrue(reads.any { "\"readable\":false" in it } && reads.any { "\"readable\":true" in it })
    }
}
