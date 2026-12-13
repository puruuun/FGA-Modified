package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

// docs/design/0027-capture-rust.md, #952
internal class MergeCase(
    val name: String,
    val covers: List<Int>,
    val target: String,
    val body: String,
    val previous: String? = null,
    val now: Long = MergeCases.NOW,
    val loadPrevious: Boolean? = null,
)

internal object MergeCases {
    const val NOW = 1_800_000_000L
    const val KR = "https://yfgo-game.netmarble.com/"
    const val JP = "https://game.fate-go.jp/"

    private const val LOGIN_OK = """[{"nid":"login","resCode":"00","success":{"addFriendPoint":10,""" +
        """"addFollowFriendPoint":5,"topAddFriendPointSvt":{"svtId":100100,""" +
        """"friendPoint":3}}}]"""
    private const val PREV_LOGIN = """[{"nid":"login","resCode":"00","success":{"addFriendPoint":0}}]"""

    private const val GAME = """[{"userId":"7001","name":"Prev Master","lv":100,"qp":5000,"mana":10,"rarePri":2,""" +
        """"freeStone":3,"chargeStone":1,"stone":4,"actMax":142,"actRecoverAt":1800000600,""" +
        """"carryOverActPoint":7,"friendPoint":900}]"""
    private const val ITEMS = """[{"userId":"7001","itemId":100,"num":5},{"userId":"7001","itemId":101,"num":4},""" +
        """{"userId":"7001","itemId":16,"num":30},{"userId":"7001","itemId":4001,"num":2}]"""
    private const val SVTS = """[{"userId":"7001","id":5001,"svtId":100100,"lv":80},{"userId":"7001","id":5002,""" +
        """"svtId":100200,"lv":90}]"""
    private const val BONDS = """[{"userId":"7001","svtId":100100,"friendship":1000,"friendshipRank":5,""" +
        """"friendshipExceedCount":0,"status":1},{"userId":"7001","svtId":100200,""" +
        """"friendship":4000,"friendshipRank":9,"friendshipExceedCount":0,"status":1}]"""
    private const val QUESTS = """[{"userId":"7001","questId":94000001,"questPhase":1,"clearNum":3}]"""

    private val BASE = listOf(
        "userGame" to GAME,
        "userItem" to ITEMS,
        "userSvt" to SVTS,
        "userSvtCollection" to BONDS,
        "userQuest" to QUESTS,
    )

    private fun state(
        tables: List<Pair<String, String>> = BASE,
        login: String = PREV_LOGIN,
        serverTime: String? = "1799999000",
        snapshot: Long = 1_799_990_000,
        last: Long = 1_799_999_000,
    ): String {
        val time: JsonElement? = serverTime?.let(Json::parseToJsonElement)
        return AccountState(LinkedHashMap(tables.toMap()), login, time, snapshot, last).toJson()
    }

    private fun with(
        vararg replace: Pair<String, String>,
        drop: Set<String> = emptySet(),
        serverTime: String? = "1799999000",
    ): String {
        val changed = replace.toMap()
        val tables = BASE.filterNot { it.first in drop }.map { it.first to (changed[it.first] ?: it.second) } +
            replace.filter { (name, _) -> BASE.none { it.first == name } }
        return state(tables, serverTime = serverTime)
    }

    private fun sections(
        response: String? = null,
        replaced: String? = null,
        updated: String? = null,
        deleted: String? = null,
        serverTime: String? = null,
    ): String {
        val cache = listOfNotNull(
            replaced?.let { "\"replaced\":{$it}" },
            updated?.let { "\"updated\":{$it}" },
            deleted?.let { "\"deleted\":{$it}" },
            serverTime?.let { "\"serverTime\":$it" },
        )
        val parts = listOfNotNull(response?.let { "\"response\":$it" }, "\"cache\":{${cache.joinToString(",")}}")
        return "{${parts.joinToString(",")}}"
    }

    private fun item(id: Int, num: Long) = """{"userId":"7001","itemId":$id,"num":$num}"""

    private fun loginGame(extra: String = "", name: String = "Login Master") =
        """"userGame":[{"userId":"7001","name":"$name","lv":120,"qp":9000,"actMax":150,"actRecoverAt":1800000000$extra}]"""

    val all: List<MergeCase> by lazy { build() }

    private fun build(): List<MergeCase> {
        val out = ArrayList<MergeCase>()
        fun case(
            name: String,
            covers: List<Int>,
            path: String,
            body: String,
            previous: String? = state(),
            now: Long = NOW,
            loadPrevious: Boolean? = null,
            host: String = KR,
        ) {
            out += MergeCase(name, covers, host + path, body, previous, now, loadPrevious)
        }

        case(
            "ordinary-login-kr",
            emptyList(),
            "login/top",
            sections(
                LOGIN_OK,
                replaced =
                loginGame() + ""","userItem":[${item(100, 12)}]""",
                serverTime = "1800000000",
            ),
            previous = null,
        )
        case(
            "ordinary-login-jp",
            emptyList(),
            "login/top",
            sections(
                LOGIN_OK,
                replaced =
                loginGame() + ""","userItem":[${item(101, 3)}]""",
                serverTime = "1800000001",
            ),
            previous = state(),
            host = JP,
        )
        case(
            "ordinary-login-replaces-previous-tables",
            listOf(7),
            "login/top",
            sections(LOGIN_OK, replaced = loginGame(), updated = """"userItem":[${item(100, 1)}]"""),
        )
        case(
            "ordinary-updated-item-kr",
            emptyList(),
            "item/use",
            sections(updated = """"userItem":[${item(100, 3)}]"""),
        )
        case(
            "ordinary-updated-item-jp",
            emptyList(),
            "item/use",
            sections(updated = """"userItem":[${item(100, 3)}]"""),
            host = JP,
        )
        case(
            "ordinary-updated-new-row-is-appended",
            listOf(5),
            "gacha/draw",
            sections(updated = """"userSvt":[{"userId":"7001","id":5003,"svtId":100300,"lv":1}]"""),
        )
        case(
            "ordinary-updated-existing-row-replaced-in-place",
            listOf(5),
            "svt/limitup",
            sections(updated = """"userSvt":[{"userId":"7001","id":5001,"svtId":100100,"lv":81}]"""),
        )
        case(
            "ordinary-replaced-table",
            listOf(1),
            "shop/purchase",
            sections(replaced = """"userItem":[${item(100, 1)}]"""),
        )
        case(
            "ordinary-deleted-row",
            listOf(4),
            "svt/sell",
            sections(deleted = """"userSvt":[{"userId":"7001","id":5001}]"""),
        )
        case(
            "ordinary-home-top-jp-small-update",
            emptyList(),
            "home/top",
            sections(
                """[{"nid":"home","resCode":"00"}]""",
                updated = """"userItem":[${item(16, 31)}]""",
                serverTime = "1800000050",
            ),
            host = JP,
        )
        case(
            "ordinary-no-cache-keeps-previous",
            listOf(1),
            "home/top",
            """{"response":[{"nid":"home","resCode":"00"}]}""",
        )
        case("ordinary-cache-not-object-keeps-previous", listOf(1), "home/top", """{"cache":[]}""")
        case(
            "ordinary-no-previous-game-response-is-none",
            listOf(7),
            "item/use",
            sections(updated = """"userItem":[${item(100, 3)}]"""),
            previous = null,
        )
        case(
            "ordinary-account-path-is-ignored",
            emptyList(),
            "NMAccount/login",
            sections(updated = """"userItem":[${item(100, 3)}]"""),
        )
        case(
            "routing-unknown-host-is-not-parsed",
            emptyList(),
            "item/use",
            sections(updated = """"userItem":[${item(100, 3)}]"""),
            host = "https://example.test/",
        )
        case(
            "routing-no-own-id-and-no-account-is-dropped",
            emptyList(),
            "item/use",
            sections(updated = """"userItem":[{"itemId":100,"num":3}]"""),
            previous = null,
        )
        case(
            "routing-unsafe-own-id-is-dropped",
            emptyList(),
            "item/use",
            sections(updated = """"userItem":[{"userId":"../x","itemId":100,"num":3}]"""),
        )
        case(
            "routing-own-id-without-account-is-applied",
            emptyList(),
            "item/use",
            sections(updated = """"userItem":[${item(100, 3)}]"""),
            previous = null,
        )
        case("ordinary-body-not-an-object-is-refused", emptyList(), "home/top", "[1,2,3]")
        case(
            "ordinary-updated-userquest-jp",
            emptyList(),
            "quest/start",
            sections(
                updated =
                """"userQuest":[{"userId":"7001","questId":94000001,"questPhase":1,"clearNum":4},""" +
                    """{"userId":"7001","questId":94000002,"questPhase":1,"clearNum":0}]""",
            ),
            host = JP,
        )
        case(
            "ordinary-servant-bond-update",
            emptyList(),
            "svt/friendship",
            sections(
                updated =
                """"userSvtCollection":[{"userId":"7001","svtId":100100,"friendship":1500,""" +
                    """"friendshipRank":6,"friendshipExceedCount":0,"status":1}]""",
            ),
        )
        case(
            "ordinary-table-kinds-by-named-key",
            listOf(5),
            "mix/update",
            sections(
                updated = listOf(
                    """"userSvtCoin":[{"svtId":1,"num":2}]""",
                    """"userSvtVoicePlayed":[{"svtId":1,"voice":2}]""",
                    """"userSvtAppendPassiveSkillLv":[{"userSvtId":5001,"skillLv":3}]""",
                    """"userQuestInfo":[{"questId":9,"x":1}]""",
                    """"userEvent":[{"eventId":300,"point":10}]""",
                    """"userCommandCodeCollection":[{"commandCodeId":8,"status":1}]""",
                    """"userLogin":[{"userId":"7001","seqLoginCount":4}]""",
                    """"tblUserGame":[{"userId":"7001","friendPoint":950}]""",
                ).joinToString(","),
            ),
            previous = state(
                BASE + listOf(
                    "userSvtCoin" to """[{"svtId":1,"num":1}]""",
                    "userEvent" to """[{"eventId":300,"point":1}]""",
                    "tblUserGame" to """[{"userId":"7001","friendPoint":900}]""",
                ),
            ),
        )
        case(
            "ordinary-table-kinds-by-id-and-suffix-keys",
            listOf(5),
            "mix/update",
            sections(
                updated = listOf(
                    """"userDeck":[{"id":1,"name":"A2"},{"id":2,"name":"new"}]""",
                    """"userEquip":[{"userId":"7001","equipId":4,"lv":2}]""",
                    """"tblFriend":[{"userId":"7001","friendId":"80001","status":3}]""",
                ).joinToString(","),
            ),
            previous = state(
                BASE + listOf(
                    "userDeck" to """[{"id":1,"name":"A"}]""",
                    "userEquip" to """[{"userId":"7001","equipId":4,"lv":1}]""",
                    "tblFriend" to """[{"userId":"7001","friendId":"80001","status":1}]""",
                ),
            ),
        )

        case(
            "q1-order-replaced-then-updated-then-deleted",
            listOf(1),
            "mix/update",
            sections(
                replaced = """"userItem":[${item(100, 1)},${item(101, 1)},${item(102, 1)}]""",
                updated = """"userItem":[${item(100, 2)},${item(103, 1)}]""",
                deleted = """"userItem":[{"itemId":101},{"itemId":103}]""",
            ),
        )
        case(
            "q1-other-player-tables-skipped-in-all-sections",
            listOf(1),
            "friend/list",
            sections(
                replaced = """"otherUserGame":[{"userId":"1"}],"userFollower":[{"userId":"2"}],"userRecommendFollower":[{"userId":"3"}],"userItem":[${item(
                    100,
                    6,
                )}]""",
                updated = """"otherUserGame":[{"userId":"1"}],"userFollower":[{"userId":"2"}],""" +
                    """"userRecommendFollower":[{"userId":"3"}]""",
                deleted = """"otherUserGame":[{"userId":"1"}],"userFollower":[{"userId":"2"}],""" +
                    """"userRecommendFollower":[{"userId":"3"}]""",
            ),
        )
        case(
            "q1-only-other-player-tables-leaves-state-unchanged",
            listOf(1),
            "follower/list",
            sections(
                replaced = """"userFollower":[{"userId":"2"}]""",
                updated = """"otherUserGame":[{"userId":"1"}]""",
                deleted = """"userRecommendFollower":[{"userId":"3"}]""",
            ),
        )
        case(
            "q1-updated-identical-row-leaves-state-unchanged",
            listOf(1, 8),
            "item/use",
            sections(updated = """"userItem":[${item(100, 5)}]"""),
        )
        case(
            "q1-deleted-without-matching-row-leaves-state-unchanged",
            listOf(1, 4),
            "svt/sell",
            sections(deleted = """"userSvt":[{"id":9999}]"""),
        )
        case(
            "q1-updated-to-absent-table-creates-it",
            listOf(1, 3),
            "event/start",
            sections(updated = """"userEvent":[{"eventId":300,"point":1}]"""),
        )
        case(
            "q1-replaced-absent-table-appends-it",
            listOf(1, 15),
            "event/start",
            sections(replaced = """"userEvent":[{"eventId":300,"point":1}]"""),
        )
        case(
            "q1-replaced-non-array-table-is-ignored",
            listOf(1),
            "shop/purchase",
            sections(replaced = """"userItem":{"itemId":100},"userEvent":"x""""),
        )

        case(
            "q2-row-key-order-only-keeps-old-text",
            listOf(2),
            "item/use",
            sections(updated = """"userItem":[{"num":5,"itemId":100,"userId":"7001"}]"""),
        )
        case(
            "q2-number-1-and-1-point-0-differ",
            listOf(2),
            "item/use",
            sections(updated = """"userItem":[{"userId":"7001","itemId":100,"num":5.0}]"""),
        )
        case(
            "q2-number-1-and-string-1-differ",
            listOf(2),
            "item/use",
            sections(updated = """"userItem":[{"userId":"7001","itemId":100,"num":"5"}]"""),
        )
        case(
            "q2-replaced-same-text-is-unchanged",
            listOf(2, 8),
            "shop/purchase",
            sections(replaced = """"userQuest":$QUESTS"""),
        )
        case(
            "q2-replaced-key-order-differs-is-new-text",
            listOf(2, 8),
            "shop/purchase",
            sections(replaced = """"userQuest":[{"questId":94000001,"userId":"7001","questPhase":1,"clearNum":3}]"""),
        )
        case(
            "q2-nested-object-compared-structurally",
            listOf(2),
            "mix/update",
            sections(updated = """"userDeck":[{"id":1,"info":{"b":2,"a":1}}]"""),
            previous = state(BASE + ("userDeck" to """[{"id":1,"info":{"a":1,"b":2}}]""")),
        )
        case(
            "q2-null-and-missing-field-differ",
            listOf(2),
            "mix/update",
            sections(updated = """"userDeck":[{"id":1,"name":null}]"""),
            previous = state(BASE + ("userDeck" to """[{"id":1}]""")),
        )

        case(
            "q3-empty-updated-creates-an-empty-table",
            listOf(3),
            "event/start",
            sections(updated = """"userEvent":[]"""),
        )
        case(
            "q3-empty-updated-on-existing-table-is-unchanged",
            listOf(3),
            "event/start",
            sections(updated = """"userItem":[]"""),
        )

        case(
            "q4-deleted-all-rows-keeps-an-empty-table",
            listOf(4),
            "svt/sell",
            sections(deleted = """"userSvt":[{"id":5001},{"id":5002}]"""),
        )
        case(
            "q4-deleted-unknown-table-is-skipped",
            listOf(4),
            "svt/sell",
            sections(deleted = """"userUnknown":[{"id":1}]"""),
        )
        case(
            "q4-deleted-removes-every-row-with-the-key",
            listOf(4, 6),
            "item/use",
            sections(deleted = """"userItem":[{"itemId":100}]"""),
            previous = with("userItem" to """[${item(100, 5)},${item(101, 4)},${item(100, 6)}]"""),
        )
        case("q4-deleted-empty-rows-is-unchanged", listOf(4), "item/use", sections(deleted = """"userItem":[]"""))
        case(
            "q4-deleted-rows-without-key-delete-nothing",
            listOf(4, 5),
            "item/use",
            sections(deleted = """"userItem":[{"num":5},null,7]"""),
        )

        case(
            "q5-id-field-null-row-is-not-merged",
            listOf(5),
            "mix/update",
            sections(updated = """"userDeck":[{"id":null,"name":"x"},{"id":2,"name":"y"}]"""),
            previous = state(BASE + ("userDeck" to """[{"id":null,"name":"old"},{"id":1,"name":"a"}]""")),
        )
        case(
            "q5-suffix-id-keys-are-sorted-and-user-id-excluded",
            listOf(5),
            "mix/update",
            sections(
                updated =
                """"userTeam":[{"userId":"7001","zId":1,"aId":2,"x":9},{"userId":"7001","aId":2,""" +
                    """"zId":3,"x":1}]""",
            ),
            previous = state(BASE + ("userTeam" to """[{"userId":"7001","zId":1,"aId":2,"x":1}]""")),
        )
        case(
            "q5-number-and-string-keys-are-the-same-key",
            listOf(5),
            "item/use",
            sections(updated = """"userItem":[{"userId":"7001","itemId":"100","num":11}]"""),
        )
        case(
            "q5-key-value-null-object-array-rows-are-not-merged",
            listOf(5),
            "mix/update",
            sections(
                updated = """"userItem":[{"itemId":null,"num":1},{"itemId":{"a":1},"num":2},{"itemId":[1],""" +
                    """"num":3},{"num":4},5,"x",null]""",
            ),
        )
        case(
            "q5-existing-rows-without-key-stay-in-the-table",
            listOf(5),
            "item/use",
            sections(updated = """"userItem":[${item(100, 9)}]"""),
            previous = with("userItem" to """[{"num":1},${item(100, 5)},7,{"itemId":null}]"""),
        )
        case(
            "q5-row-without-id-or-suffix-keys-is-not-merged",
            listOf(5),
            "mix/update",
            sections(updated = """"userMisc":[{"name":"a"},{"name":"b"}]"""),
            previous = state(BASE + ("userMisc" to """[{"name":"a"}]""")),
        )
        case(
            "q5-no-key-field-rows-in-deleted-delete-nothing",
            listOf(5),
            "mix/update",
            sections(deleted = """"userMisc":[{"name":"a"}]"""),
            previous = state(BASE + ("userMisc" to """[{"name":"a"}]""")),
        )
        case(
            "q5-user-id-only-keyed-tables",
            listOf(5),
            "mix/update",
            sections(
                updated =
                """"userGame":[{"userId":"7001","name":"Renamed"}],"userLogin":[{"userId":"7001",""" +
                    """"seqLoginCount":1}]""",
            ),
            previous = state(BASE + ("userLogin" to """[{"userId":"7001","seqLoginCount":0}]""")),
        )
        case(
            "q5-mixed-key-types-in-one-table",
            listOf(5),
            "mix/update",
            sections(
                updated =
                """"userItem":[{"userId":"7001","itemId":100,"num":8},{"userId":"7001","itemId":1.5,""" +
                    """"num":1},{"userId":"7001","itemId":true,"num":2}]""",
            ),
        )

        case(
            "q6-existing-duplicates-only-first-is-indexed",
            listOf(6),
            "item/use",
            sections(updated = """"userItem":[${item(100, 9)}]"""),
            previous = with("userItem" to """[${item(100, 5)},${item(101, 4)},${item(100, 6)}]"""),
        )
        case(
            "q6-same-response-later-row-replaces-earlier",
            listOf(6),
            "item/use",
            sections(updated = """"userItem":[${item(105, 1)},${item(105, 2)},${item(100, 7)},${item(100, 8)}]"""),
        )
        case(
            "q6-same-response-duplicate-of-new-row-appended-once",
            listOf(6),
            "gacha/draw",
            sections(updated = """"userSvt":[{"id":6000,"svtId":1},{"id":6000,"svtId":2}]"""),
        )
        case(
            "q6-duplicate-update-equal-to-first-existing-is-unchanged",
            listOf(6),
            "item/use",
            sections(updated = """"userItem":[${item(100, 5)}]"""),
            previous = with("userItem" to """[${item(100, 5)},${item(100, 6)}]"""),
        )

        case(
            "q7-login-success-replaces-state-and-resets-server-time",
            listOf(7),
            "login/top",
            sections(LOGIN_OK, replaced = loginGame()),
        )
        case(
            "q7-login-success-with-server-time-keeps-it",
            listOf(7),
            "login/top",
            sections(LOGIN_OK, replaced = loginGame(), serverTime = "1800000009"),
        )
        case(
            "q7-login-without-usergame-row-keeps-previous",
            listOf(7),
            "login/top",
            sections(LOGIN_OK, replaced = """"userItem":[${item(100, 1)}]"""),
        )
        case(
            "q7-login-without-usergame-row-and-no-previous-is-none",
            listOf(7),
            "login/top",
            sections(LOGIN_OK, replaced = """"userItem":[${item(100, 1)}]"""),
            previous = null,
        )
        case(
            "q7-login-usergame-without-object-row-keeps-previous",
            listOf(7),
            "login/top",
            sections(LOGIN_OK, replaced = """"userGame":[1,"x",null]"""),
        )
        case("q7-login-without-cache-keeps-previous", listOf(7), "login/top", """{"response":$LOGIN_OK}""")
        case(
            "q7-login-without-response-merges-like-a-game-response",
            listOf(7),
            "login/top",
            sections(replaced = loginGame()),
        )
        case(
            "q7-login-rescode-not-00-merges-and-keeps-old-login",
            listOf(7, 8),
            "login/top",
            sections(
                """[{"nid":"login","resCode":"01"}]""",
                replaced = loginGame(),
                updated = """"userItem":[${item(100, 2)}]""",
            ),
        )
        case(
            "q7-login-nid-not-login-merges-and-keeps-old-login",
            listOf(7),
            "login/top",
            sections("""[{"nid":"other","resCode":"00"}]""", updated = """"userItem":[${item(100, 2)}]"""),
        )
        case(
            "q7-failed-login-without-previous-is-none",
            listOf(7),
            "login/top",
            sections("""[{"nid":"login","resCode":"01"}]""", replaced = loginGame()),
            previous = null,
        )
        case(
            "q7-failed-login-with-server-time-is-a-new-state-with-old-login",
            listOf(7, 8),
            "login/top",
            sections("""[{"nid":"login","resCode":"01"}]""", serverTime = "1800000044"),
        )
        case(
            "q7-login-nid-object-before-success-row-throws",
            listOf(7),
            "login/top",
            sections("""[{"nid":{"a":1},"resCode":"00"},{"nid":"login","resCode":"00"}]""", replaced = loginGame()),
        )
        case(
            "q7-login-nid-array-before-success-row-throws",
            listOf(7),
            "login/top",
            sections("""[{"nid":[1],"resCode":"00"},{"nid":"login","resCode":"00"}]""", replaced = loginGame()),
        )
        case(
            "q7-login-rescode-object-on-login-row-throws",
            listOf(7),
            "login/top",
            sections("""[{"nid":"login","resCode":{"x":1}}]""", replaced = loginGame()),
        )
        case(
            "q7-login-bad-row-after-success-row-does-not-throw",
            listOf(7),
            "login/top",
            sections("""[{"nid":"login","resCode":"00"},{"nid":{"a":1},"resCode":"00"}]""", replaced = loginGame()),
        )
        case(
            "q7-login-nid-number-is-not-a-login",
            listOf(7),
            "login/top",
            sections("""[{"nid":1,"resCode":"00"}]""", updated = """"userItem":[${item(100, 2)}]"""),
        )
        case(
            "q7-load-previous-false-login-replaces-without-previous",
            listOf(7),
            "login/top",
            sections(LOGIN_OK, replaced = loginGame()),
            loadPrevious = false,
        )
        case(
            "q7-load-previous-false-failed-login-is-none",
            listOf(7),
            "login/top",
            sections("""[{"nid":"login","resCode":"01"}]""", replaced = loginGame()),
            loadPrevious = false,
        )
        case(
            "q7-load-previous-false-game-response-is-none",
            listOf(7),
            "item/use",
            sections(updated = """"userItem":[${item(100, 2)}]"""),
            loadPrevious = false,
        )
        case(
            "q7-login-snapshot-time-is-the-response-time",
            listOf(7),
            "login/top",
            sections(LOGIN_OK, replaced = loginGame()),
            now = 1_800_000_777L,
        )
        case(
            "q7-login-updated-and-deleted-apply-after-replaced",
            listOf(1, 7),
            "login/top",
            sections(
                LOGIN_OK,
                replaced = loginGame() + ""","userItem":[${item(100, 1)},${item(101, 1)}]""",
                updated = """"userItem":[${item(102, 5)}]""",
                deleted = """"userItem":[{"itemId":101}]""",
            ),
        )

        case(
            "q8-same-tables-and-server-time-is-the-same-state",
            listOf(8),
            "item/use",
            sections(updated = """"userItem":[${item(100, 5)}]""", serverTime = "1799999000"),
        )
        case("q8-server-time-change-alone-is-a-new-state", listOf(8), "home/top", sections(serverTime = "1800000100"))
        case("q8-server-time-null-keeps-the-old-one", listOf(8), "home/top", sections(serverTime = "null"))
        case("q8-server-time-string-is-kept-as-text", listOf(8), "home/top", sections(serverTime = "\"1800000100\""))
        case(
            "q8-server-time-in-previous-absent-and-response-absent",
            listOf(8),
            "home/top",
            sections(updated = """"userItem":[${item(100, 5)}]"""),
            previous = with(serverTime = null),
        )
        case(
            "q8-new-login-identity-versus-inherited-login",
            listOf(8),
            "login/top",
            sections(LOGIN_OK, replaced = loginGame()),
            previous = state(login = LOGIN_OK),
        )
        case(
            "q8-update-time-is-the-response-time",
            listOf(8),
            "item/use",
            sections(updated = """"userItem":[${item(100, 6)}]"""),
            now = 1_800_000_321L,
        )

        case(
            "q9-usergame-wins-over-tblusergame-in-summary",
            listOf(9),
            "login/top",
            sections(
                LOGIN_OK,
                replaced =
                loginGame() +
                    ""","tblUserGame":[{"userId":"7001","name":"Table Master","lv":5,"qp":1,"friendPoint":50}]""",
            ),
        )
        case(
            "q9-tblusergame-used-when-no-usergame-table",
            listOf(9),
            "item/use",
            sections(updated = """"tblUserGame":[{"userId":"7001","name":"Table Master","lv":5,"qp":1}]"""),
            previous = with(drop = setOf("userGame")),
        )
        case(
            "q9-empty-usergame-table-hides-tblusergame",
            listOf(9),
            "item/use",
            sections(updated = """"tblUserGame":[{"userId":"7001","name":"Table Master","lv":5}]"""),
            previous = with("userGame" to "[]"),
        )
        case(
            "q9-only-the-first-usergame-row-is-read",
            listOf(9),
            "login/top",
            sections(
                LOGIN_OK,
                replaced = """"userGame":[{"userId":"7001","name":"First","lv":1,"qp":10},{"userId":"7001",""" +
                    """"name":"Second","lv":2,"qp":20}]""",
            ),
        )
        case(
            "q9-first-usergame-row-not-an-object-reads-zero",
            listOf(9),
            "item/use",
            sections(updated = """"userItem":[${item(100, 6)}]"""),
            previous = with("userGame" to """[1,{"userId":"7001","name":"Second","lv":2}]"""),
        )
        case(
            "q9-delta-reads-friend-point-from-tblusergame-first",
            listOf(9, 14),
            "friend/gift",
            sections(
                updated = """"tblUserGame":[{"userId":"7001","friendPoint":1000}],"userGame":[{"userId":"7001",""" +
                    """"friendPoint":1}]""",
            ),
            previous = state(BASE + ("tblUserGame" to """[{"userId":"7001","friendPoint":900}]""")),
        )
        case(
            "q9-delta-reads-qp-from-usergame-before-tblusergame",
            listOf(9),
            "item/use",
            sections(updated = """"tblUserGame":[{"userId":"7001","qp":1}],"userGame":[{"userId":"7001","qp":5500}]"""),
            previous = state(BASE + ("tblUserGame" to """[{"userId":"7001","qp":10}]""")),
        )
        case(
            "q9-result-old-game-falls-back-to-previous-usergame-then-tblusergame",
            listOf(9, 12),
            "battle/result",
            sections(
                """[{"success":{"phaseClearQp":100,"resultDropInfos":[]}}]""",
                updated = """"userGame":[{"userId":"7001","exp":1100}]""",
            ),
            previous = with("userGame" to """[{"userId":"7001","name":"Prev","exp":1000}]"""),
        )
        case(
            "q9-result-tblusergame-only-previous-gives-no-old-exp",
            listOf(9),
            "battle/result",
            sections(
                """[{"success":{"phaseClearQp":100,"resultDropInfos":[]}}]""",
                updated = """"tblUserGame":[{"userId":"7001","exp":1100}]""",
            ),
            previous = state(
                BASE.filterNot {
                    it.first == "userGame"
                } + ("tblUserGame" to """[{"userId":"7001","exp":1000}]"""),
            ),
        )

        case(
            "q10-quoted-numbers-read-as-numbers",
            listOf(10),
            "login/top",
            sections(
                LOGIN_OK,
                replaced = """"userGame":[{"userId":"7001","name":"Quoted","lv":"150","qp":"123456",""" +
                    """"actMax":"140","actRecoverAt":"1800000300","stone":"7"}],""" +
                    """"userItem":[{"userId":"7001","itemId":"100","num":"9"}]""",
            ),
        )
        case(
            "q10-sign-and-space-forms",
            listOf(10),
            "login/top",
            sections(
                LOGIN_OK,
                replaced = """"userGame":[{"userId":"7001","name":"Forms","lv":"+5","qp":"-5","mana":" 5",""" +
                    """"rarePri":"5 ","freeStone":"0x10","chargeStone":"1_000","stone":"",""" +
                    """"actMax":"+140"}]""",
            ),
        )
        case(
            "q10-float-and-exponent-forms",
            listOf(10),
            "login/top",
            sections(
                LOGIN_OK,
                replaced = """"userGame":[{"userId":"7001","name":"Floats","lv":5.0,"qp":5.5,"mana":1e3,""" +
                    """"rarePri":"1e3","freeStone":"5.0","chargeStone":-0.0,"stone":true,"actMax":null}]""",
            ),
        )
        case(
            "q10-non-ascii-digit-forms",
            listOf(10),
            "login/top",
            sections(
                LOGIN_OK,
                replaced = """"userGame":[{"userId":"7001","name":"Digits","lv":"５","qp":"٥٦","mana":"२",""" +
                    """"rarePri":"²","stone":"5５"}]""",
            ),
        )
        case(
            "q10-integers-beyond-long-read-as-zero",
            listOf(10),
            "login/top",
            sections(
                LOGIN_OK,
                replaced = """"userGame":[{"userId":"7001","name":"Big","lv":9223372036854775807,""" +
                    """"qp":9223372036854775808,"mana":-9223372036854775808,""" +
                    """"rarePri":-9223372036854775809,"stone":"9223372036854775808"}]""",
            ),
        )
        case(
            "q10-delta-wraps-on-overflow",
            listOf(10),
            "item/use",
            sections(updated = """"userItem":[${item(100, Long.MAX_VALUE)},${item(101, Long.MIN_VALUE)}]"""),
            previous = with("userItem" to """[${item(100, -5)},${item(101, 5)}]"""),
        )
        case(
            "q10-follower-flag-forms-in-result-deck",
            listOf(10),
            "battle/result",
            sections(
                """[{"success":{"phaseClearQp":10,"resultDropInfos":[],"myDeck":{"svts":[{"id":1,"svtId":100100,"isFollowerSvt":"true"},{"id":2,"svtId":100200,"isFollowerSvt":"TRUE"},{"id":3,"svtId":100300,"isFollowerSvt":true},{"id":4,"svtId":100400,"isFollowerSvt":1},{"id":5,"svtId":100500,"isFollowerSvt":"yes"}]}}}]""",
                updated = """"userSvtCollection":[{"userId":"7001","svtId":100100,"friendship":1100,""" +
                    """"friendshipRank":5}]""",
            ),
        )
        case(
            "q10-drop-count-sum-overflow-leaves-drops-unknown",
            listOf(10),
            "battle/result",
            sections(
                """[{"success":{"phaseClearQp":10,"resultDropInfos":[{"type":2,"objectId":100,"num":9223372036854775807},{"type":2,"objectId":100,"num":1}]}}]""",
                updated = """"userGame":[{"userId":"7001","exp":1100}]""",
            ),
        )
        case(
            "q10-drop-type-wider-than-int-is-truncated",
            listOf(10),
            "battle/result",
            sections(
                """[{"success":{"phaseClearQp":10,"resultDropInfos":[{"type":4294967298,"objectId":100,"num":3},{"type":2,"objectId":101,"num":2},{"type":2,"objectId":102,"num":-1}]}}]""",
                updated = """"userGame":[{"userId":"7001","exp":1100}]""",
            ),
        )
        case(
            "q10-quoted-drop-and-quest-numbers",
            listOf(10),
            "battle/result",
            sections(
                """[{"success":{"phaseClearQp":"20","firstClearRewardQp":"5","resultDropInfos":[{"type":"2","objectId":"100","num":"4"}]}}]""",
                updated = """"userQuest":[{"userId":"7001","questId":"94000009"}],"userGame":[{"userId":"7001",""" +
                    """"exp":"1100"}]""",
            ),
        )

        val exceedResult = { exceed: Long ->
            sections(
                """[{"success":{"phaseClearQp":10,"resultDropInfos":[],"myDeck":{"svts":[{"id":1,"svtId":100100}]},"oldUserSvtCollection":[{"svtId":100100,"friendship":1000,"friendshipRank":10}]}}]""",
                updated = """"userSvtCollection":[{"userId":"7001","svtId":100100,"friendship":2000,""" +
                    """"friendshipRank":11,"friendshipExceedCount":$exceed}]""",
            )
        }
        case("q11-exceed-count-1000-is-within-both-limits", listOf(11), "battle/result", exceedResult(1000))
        case("q11-exceed-count-1001-passes-only-the-captured-battle", listOf(11), "battle/result", exceedResult(1001))
        case(
            "q11-exceed-count-int-max-minus-10-passes-the-captured-battle",
            listOf(11),
            "battle/result",
            exceedResult(Int.MAX_VALUE - 10L),
        )
        case(
            "q11-exceed-count-int-max-minus-9-fails-both",
            listOf(11),
            "battle/result",
            exceedResult(Int.MAX_VALUE - 9L),
        )
        case("q11-exceed-count-negative-fails-both", listOf(11), "battle/result", exceedResult(-1))
        case(
            "q11-rank-above-int-range-reads-unknown",
            listOf(11),
            "battle/result",
            sections(
                """[{"success":{"phaseClearQp":10,"resultDropInfos":[],"myDeck":{"svts":[{"id":1,"svtId":100100}]}}}]""",
                updated = """"userSvtCollection":[{"userId":"7001","svtId":100100,"friendship":1100,""" +
                    """"friendshipRank":2147483648}]""",
            ),
        )

        val resultBody = { updated: String ->
            sections("""[{"success":{"phaseClearQp":10,"resultDropInfos":[]}}]""", updated = updated)
        }
        case(
            "q12-quest-id-first-updated-userquest-row",
            listOf(12),
            "battle/result",
            resultBody(""""userQuest":[{"questId":11},{"questId":12}]"""),
        )
        case(
            "q12-quest-id-battle-before-userbattle",
            listOf(12),
            "battle/result",
            resultBody(""""userBattle":[{"questId":22}],"battle":[{"questId":21}]"""),
        )
        case(
            "q12-quest-id-from-previous-battle-last-row",
            listOf(12),
            "battle/result",
            resultBody(""""userGame":[{"userId":"7001","exp":1}]"""),
            previous = with("battle" to """[{"id":1,"questId":31},{"id":2,"questId":32}]"""),
        )
        case(
            "q12-quest-id-from-previous-userbattle-last-row",
            listOf(12),
            "battle/result",
            resultBody(""""userGame":[{"userId":"7001","exp":1}]"""),
            previous = with("userBattle" to """[{"id":1,"questId":41},{"id":2,"questId":42}]"""),
        )
        case(
            "q12-quest-id-previous-userquest-only-when-a-single-row",
            listOf(12),
            "battle/result",
            resultBody(""""userGame":[{"userId":"7001","exp":1}]"""),
            previous = with("userQuest" to """[{"questId":51},{"questId":52}]"""),
        )
        case(
            "q12-quest-id-previous-single-userquest-row",
            listOf(12),
            "battle/result",
            resultBody(""""userGame":[{"userId":"7001","exp":1}]"""),
        )
        case(
            "q12-quest-id-first-row-without-quest-id-is-unknown",
            listOf(12),
            "battle/result",
            resultBody(""""userQuest":[{"x":1},{"questId":12}]"""),
        )

        fun ap(name: String, recover: Long, max: Long = 142, now: Long = NOW) = case(
            name,
            listOf(13),
            "login/top",
            sections(
                LOGIN_OK,
                replaced = """"userGame":[{"userId":"7001","name":"AP","lv":1,"actMax":$max,""" +
                    """"actRecoverAt":$recover}]""",
            ),
            now = now,
        )
        ap("q13-ap-recover-time-equal-to-now-is-full", NOW)
        ap("q13-ap-recover-time-before-now-is-full", NOW - 1)
        ap("q13-ap-one-second-ahead-is-one-short", NOW + 1)
        ap("q13-ap-exactly-300-seconds-ahead-is-one-short", NOW + 300)
        ap("q13-ap-301-seconds-ahead-is-two-short", NOW + 301)
        ap("q13-ap-far-future-clamps-to-zero", NOW + 142 * 300 + 5000)
        ap("q13-ap-negative-max-clamps-to-zero", NOW + 10, max = -10)
        ap("q13-ap-huge-recover-time-clamps-to-zero", Long.MAX_VALUE)
        ap("q13-ap-recover-time-zero-is-full", 0)

        case(
            "q14-field-vanishing-reads-as-a-negative-change",
            listOf(14),
            "item/use",
            sections(replaced = """"userGame":[{"userId":"7001","name":"Prev Master","lv":100}]"""),
        )
        case(
            "q14-friend-point-missing-on-one-side-is-zero",
            listOf(14),
            "item/use",
            sections(replaced = """"userGame":[{"userId":"7001","name":"Prev Master","qp":5000}]"""),
        )
        case(
            "q14-friend-point-change",
            listOf(14),
            "friend/gift",
            sections(updated = """"userGame":[{"userId":"7001","friendPoint":700}]"""),
        )
        case(
            "q14-vanished-item-row-is-a-negative-change",
            listOf(14),
            "item/use",
            sections(deleted = """"userItem":[{"itemId":100},{"itemId":101}]"""),
        )
        case(
            "q14-zero-changes-are-dropped-from-maps",
            listOf(14),
            "item/use",
            sections(updated = """"userItem":[${item(100, 5)},${item(101, 5)}]"""),
        )
        case(
            "q14-fruit-use-and-gain-in-one-period-entry",
            listOf(14),
            "item/recover",
            sections(updated = """"userItem":[${item(100, 4)},${item(101, 9)},${item(102, 0)}]"""),
        )
        case(
            "q14-card-changes-count-rows",
            listOf(14),
            "gacha/draw",
            sections(
                updated =
                """"userSvt":[{"id":6001,"svtId":100100},{"id":6002,"svtId":100100},{"id":6003,""" +
                    """"svtId":100900}]""",
            ),
        )
        case(
            "q14-run-gains-fruit-use-reports-zero-and-negative",
            listOf(14),
            "battle/result",
            sections(
                """[{"success":{"phaseClearQp":100,"resultDropInfos":[{"type":2,"objectId":100,"num":1},{"type":2,"objectId":103,"num":2}]}}]""",
                updated = """"userItem":[${item(100, 5)},${item(101, 6)},${item(104, 1)}]""",
            ),
        )
        case(
            "q14-run-gains-unknown-holdings-leave-fruit-null",
            listOf(14),
            "battle/result",
            sections(
                """[{"success":{"phaseClearQp":100,"resultDropInfos":[{"type":2,"objectId":100,"num":1}]}}]""",
                updated = """"userItem":[${item(100, 5)}]""",
            ),
            previous = with(drop = setOf("userItem")),
        )
        case(
            "q14-run-gains-items-used-keep-positive-only",
            listOf(14),
            "battle/result",
            sections(
                """[{"success":{"phaseClearQp":100,"resultDropInfos":[{"type":2,"objectId":16,"num":5}]}}]""",
                updated = """"userItem":[${item(16, 1)},${item(4001, 9)},${item(100, 0)}]""",
            ),
        )

        case(
            "q15-replaced-existing-table-keeps-its-position",
            listOf(15),
            "shop/purchase",
            sections(replaced = """"userItem":[${item(100, 1)}]"""),
        )
        case(
            "q15-new-tables-follow-the-response-order",
            listOf(15),
            "mix/update",
            sections(
                replaced = """"zTable":[{"id":1}],"aTable":[{"id":1}]""",
                updated = """"mTable":[{"id":1}],"bTable":[{"id":1}]""",
            ),
        )
        case(
            "q15-updated-after-replaced-table-order",
            listOf(15),
            "mix/update",
            sections(
                replaced = """"userQuest":[{"questId":1}]""",
                updated = """"userGame":[{"userId":"7001","name":"X"}]""",
            ),
        )
        case(
            "q15-delta-maps-follow-first-seen-order",
            listOf(15),
            "item/use",
            sections(updated = """"userItem":[${item(4001, 9)},${item(16, 1)},${item(999, 3)},${item(100, 9)}]"""),
        )
        case(
            "q15-battle-items-sum-in-first-seen-order",
            listOf(15),
            "battle/result",
            sections(
                """[{"success":{"phaseClearQp":10,"resultDropInfos":[{"type":2,"objectId":300,"num":1},{"type":1,"objectId":9,"num":1},{"type":2,"objectId":200,"num":2},{"type":2,"objectId":300,"num":4}]}}]""",
                updated = """"userGame":[{"userId":"7001","exp":1}]""",
            ),
        )

        case(
            "facts-own-user-id-one-id-from-several-tables",
            listOf(1),
            "item/use",
            sections(
                replaced = """"userGame":[{"userId":"7001","name":"A"}]""",
                updated = """"userItem":[${item(100, 5)}]""",
                deleted = """"userSvt":[{"userId":"7001","id":1}]""",
            ),
        )
        case(
            "facts-own-user-id-none-without-user-id-fields",
            emptyList(),
            "item/use",
            sections(updated = """"userItem":[{"itemId":100,"num":5}]"""),
        )
        case(
            "facts-own-user-id-conflict-between-rows",
            emptyList(),
            "item/use",
            sections(
                updated =
                """"userItem":[{"userId":"7001","itemId":100,"num":5},{"userId":"7002","itemId":101,""" +
                    """"num":5}]""",
            ),
        )
        case(
            "facts-own-user-id-conflict-between-sections",
            emptyList(),
            "item/use",
            sections(
                replaced = """"userGame":[{"userId":"7001"}]""",
                updated = """"userItem":[{"userId":"7002","itemId":100,"num":1}]""",
            ),
        )
        case(
            "facts-own-user-id-number-and-blank-and-nested",
            emptyList(),
            "item/use",
            sections(
                updated = """"userItem":[{"userId":7001,"itemId":100,"num":5},{"userId":"","itemId":101,"num":1},""" +
                    """{"userId":null,"itemId":16,"num":1}],"userDeck":[{"userId":"9999"}]""",
            ),
        )
        case(
            "facts-own-user-id-login-reads-only-replaced-usergame",
            emptyList(),
            "login/top",
            sections(
                LOGIN_OK,
                replaced = loginGame() + ""","userItem":[{"userId":"8000","itemId":1,"num":1}]""",
                updated = """"userItem":[{"userId":"8001","itemId":1,"num":1}]""",
            ),
        )
        case(
            "facts-own-user-id-from-a-non-own-table-is-ignored",
            emptyList(),
            "item/use",
            sections(updated = """"userDeck":[{"userId":"9999","id":1}],"userItem":[${item(100, 5)}]"""),
        )
        case(
            "facts-own-user-id-with-a-non-object-cache-section",
            emptyList(),
            "item/use",
            """{"cache":{"replaced":[1],"updated":{"userItem":5}}}""",
        )
        case(
            "facts-friend-owner-from-two-friend-rows",
            emptyList(),
            "friend/top",
            sections(
                """[{"nid":"friend","resCode":"00"}]""",
                replaced = """"tblFriend":[{"userId":"7001","friendId":"80001","status":3},{"userId":"80002",""" +
                    """"friendId":"7001","status":3}]""",
                updated = """"otherUserGame":[{"userId":"80001","userName":"Friend 1"}]""",
                serverTime = "1800000050",
            ),
        )
        case(
            "facts-friend-owner-single-row-is-ambiguous",
            emptyList(),
            "friend/top",
            sections(
                """[{"nid":"friend","resCode":"00"}]""",
                replaced = """"tblFriend":[{"userId":"7001","friendId":"80001","status":3}]""",
                updated = """"otherUserGame":[{"userId":"80001"}]""",
            ),
        )
        case(
            "facts-friend-owner-from-updated-and-replaced-rows",
            emptyList(),
            "friend/top",
            sections(
                """[{"nid":"friend","resCode":"00"}]""",
                replaced = """"tblFriend":[{"userId":"7001","friendId":"80001","status":3}]""",
                updated = """"tblFriend":[{"userId":"7001","friendId":"80002","status":3}],""" +
                    """"userGame":[{"userId":"7001","name":"Owner"}]""",
            ),
        )
        case(
            "facts-friend-owner-without-common-id-is-none",
            emptyList(),
            "friend/top",
            sections(
                """[{"nid":"friend","resCode":"00"}]""",
                replaced = """"tblFriend":[{"userId":"1","friendId":"2"},{"userId":"3","friendId":"4"}]""",
            ),
        )
        case(
            "facts-friend-owner-blank-or-missing-id-is-none",
            emptyList(),
            "friend/top",
            sections(
                """[{"nid":"friend","resCode":"00"}]""",
                replaced = """"tblFriend":[{"userId":"7001","friendId":"80001"},{"userId":"","friendId":"7001"}]""",
            ),
        )
        case(
            "facts-friend-owner-with-own-user-id-conflict",
            emptyList(),
            "friend/top",
            sections(
                """[{"nid":"friend","resCode":"00"}]""",
                replaced = """"tblFriend":[{"userId":"7001","friendId":"80001"},{"userId":"80002",""" +
                    """"friendId":"7001"}]""",
                updated = """"userGame":[{"userId":"7002","name":"Other"}]""",
            ),
        )
        case(
            "facts-has-follower-info-type-1",
            emptyList(),
            "follower/list",
            sections(
                """[{"nid":"follower","resCode":"00"}]""",
                updated = """"userFollower":[{"userId":"1","followerInfo":[{"userId":"80001","type":1,""" +
                    """"userName":"F"}]}]""",
            ),
        )
        case(
            "facts-has-follower-info-other-type-is-false",
            emptyList(),
            "follower/list",
            sections(
                """[{"nid":"follower","resCode":"00"}]""",
                updated = """"userFollower":[{"userId":"1","followerInfo":[{"userId":"80001","type":2}]}]""",
            ),
        )
        case(
            "facts-has-follower-info-without-followers-is-false",
            emptyList(),
            "follower/list",
            sections("""[{"nid":"follower","resCode":"00"}]""", updated = """"userItem":[${item(100, 5)}]"""),
        )
        case(
            "facts-has-follower-info-in-battle-result",
            emptyList(),
            "battle/result",
            sections(
                """[{"success":{"phaseClearQp":10,"resultDropInfos":[]}}]""",
                updated = """"userFollower":[{"followerInfo":[{"userId":"80001","type":1}]}],""" +
                    """"userGame":[{"userId":"7001","exp":1}]""",
            ),
        )
        case(
            "facts-replaces-account-needs-success-and-object-row",
            emptyList(),
            "login/top",
            sections(LOGIN_OK, replaced = loginGame()),
        )
        case(
            "facts-replaces-account-false-for-failed-login",
            emptyList(),
            "login/top",
            sections("""[{"nid":"login","resCode":"05"}]""", replaced = loginGame()),
        )
        case(
            "facts-replaces-account-false-without-object-row",
            emptyList(),
            "login/top",
            sections(LOGIN_OK, replaced = """"userGame":[1]"""),
        )
        case(
            "facts-replaces-account-false-on-a-game-path",
            emptyList(),
            "home/top",
            sections(LOGIN_OK, replaced = loginGame()),
        )

        case(
            "q21-login-grant-reads-first-success-row-and-ignores-quoted-numbers",
            listOf(21),
            "login/top",
            sections(
                """[{"nid":"login","resCode":"00","success":{"addFriendPoint":"10","addFollowFriendPoint":-4,"addRecommendSupportFriendPoint":7}},{"nid":"login","resCode":"00","success":{"addFriendPoint":99}}]""",
                replaced = loginGame(),
            ),
        )
        case(
            "q21-login-grant-top-servants-need-positive-values",
            listOf(21),
            "login/top",
            sections(
                """[{"nid":"login","resCode":"00","success":{"addFriendPoint":1,"topAddFriendPointSvt":{"svtId":0,"friendPoint":5},"topAddFriendPointSvtEQ":{"svtId":100200,"friendPoint":9},"topAddFriendPointSvtGrand":{"svtId":"1","friendPoint":2}}}]""",
                replaced = loginGame(),
            ),
        )
        case(
            "q21-login-grant-skips-a-success-row-without-a-success-object",
            listOf(21),
            "login/top",
            sections(
                """[{"nid":"login","resCode":"00"},{"nid":"login","resCode":"00","success":{"addFriendPoint":8}}]""",
                replaced = loginGame(),
            ),
        )
        case(
            "q21-login-grant-missing-success-object-grants-nothing",
            listOf(21),
            "login/top",
            sections("""[{"nid":"login","resCode":"00"}]""", replaced = loginGame()),
        )

        return out
    }
}
