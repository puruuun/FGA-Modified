package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.CaptureNames
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

// docs/qa/capture-c2.md
internal class SyntheticFlow(val name: String, val steps: List<FlowStep>, val expect: (List<JsonObject>) -> Unit)

internal object SyntheticFlows {
    const val T0 = 1_800_000_000L
    const val BOUNDARY = 1_800_039_600L

    private const val A = "70001"
    private const val B = "70002"
    private const val J = "80001"

    private class Builder {
        val steps = mutableListOf<FlowStep>()
        fun op(t: Long, name: String, vararg args: Pair<String, String>) {
            steps += Op(t, name, args.toMap())
        }
        fun resp(t: Long, path: String, json: String, server: String = "KR", deflate: Boolean = false) {
            val host = if (server == "JP") CaptureNames.JP_HOST else CaptureNames.GAME_HOST
            val payload = if (deflate) rawDeflate(json) else json.toByteArray(Charsets.UTF_8)
            steps += Respond(t, "https://$host/$path", payload, if (deflate) "deflate" else null)
        }
        fun start(t: Long) {
            op(t, "appStart")
            op(t + 1, "captureOn")
        }
    }

    private fun rawDeflate(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, Deflater(Deflater.DEFAULT_COMPRESSION, true)).use { it.write(text.toByteArray()) }
        return out.toByteArray()
    }

    private fun login(
        id: String,
        fruit: Int = 10,
        exp: Int = 100,
        grant: Int = 0,
        resCode: String = "00",
        serverTime: Long = T0,
        name: String = "Sample $id",
        game: Boolean = true,
        friendPoint: Int = 5000,
    ) = """{"response":[{"nid":"login","resCode":"$resCode","success":{"addFriendPoint":$grant}}],
        "cache":{"replaced":{${if (game) {
        """
          "userGame":[{"userId":"$id","name":"$name","exp":$exp,"qp":1000,"mana":1,"rarePri":1,"freeStone":3,"chargeStone":0,"actMax":140,"actRecoverAt":1800000000}],
          "tblUserGame":[{"userId":"$id","friendPoint":$friendPoint,"createdAt":5,"flag":0}],"""
    } else {
        ""
    }}
          "userItem":[{"userId":"$id","itemId":100,"num":$fruit},{"userId":"$id","itemId":6001,"num":5}],
          "userSvt":[{"userId":"$id","id":5001,"svtId":100100,"lv":80},{"userId":"$id","id":5002,"svtId":100300,"lv":70}],
          "userSvtCollection":[{"userId":"$id","svtId":100100,"friendship":10,"friendshipRank":5,"friendshipExceedCount":0}],
          "userQuest":[{"userId":"$id","questId":1,"clearNum":1}],
          "userEvent":[{"userId":"$id","eventId":91111,"value":1}]
        },"serverTime":$serverTime}}"""

    private fun gacha(id: String, friendPoint: Int, svt: Int) =
        """{"response":[{"nid":"gacha","resCode":"00"}],"cache":{"updated":{
        "tblUserGame":[{"userId":"$id","friendPoint":$friendPoint,"createdAt":5,"flag":0}],
        "userSvt":[{"userId":"$id","id":$svt,"svtId":100100,"lv":1}]}}}"""

    private fun item(id: String, itemId: Int, num: Int) =
        """{"cache":{"updated":{"userItem":[{"userId":"$id","itemId":$itemId,"num":$num}]}}}"""

    private fun slot(deck: Int, svt: Int, ce: Int) =
        """{"supportDeckId":$deck,"classId":1,"svtId":$svt,"lv":90,"treasureDeviceLv":1,
        "skillLv1":10,"skillLv2":9,"skillLv3":8,"appendPassiveSkill":[{"skillId":3001000,"skillLv":10}],
        "equipTarget1":{"svtId":$ce,"limitCount":4,"lv":100},"updatedAt":1799990000,"grandSvt":0}"""

    private fun follower(type: Int, user: String, svt: Int) =
        """{"type":$type,"userId":"$user","userName":"Friend $user","userLv":150,
        "mainSupportDeckIds":[1],"eventSupportDeckIds":[2],"userSvtLeaderHash":[${slot(1, svt, 9400340)}],
        "eventUserSvtLeaderHash":{"2":${slot(2, svt + 100, 9400350)}},
        "userSvtGrandHash":[{"grandGraphId":1,"svtId":100100,"lv":120,"equipTarget1":{"svtId":9400340,"limitCount":4,"lv":100},
          "equipTarget2":{"svtId":9400360},"script":{"equipTarget2SkillChange":1}}]}"""

    private fun friendTop(id: String, time: Long) =
        """{"response":[{"nid":"friend","resCode":"00"}],"cache":{"replaced":{
        "tblFriend":[{"userId":"$id","friendId":"90001","status":3},{"userId":"90001","friendId":"$id","status":3},
          {"userId":"$id","friendId":"90002","status":1},{"userId":"90002","friendId":"$id","status":2}]},
        "updated":{"otherUserGame":[${follower(
            1,
            "90001",
            100200,
        )},${follower(1, "90002", 100400)}]},"serverTime":$time}}"""

    private fun followerList(id: String) =
        """{"response":[{"nid":"follower","resCode":"00"}],"cache":{"updated":{"userFollower":[{"userId":"$id",
        "followerInfo":[${follower(1, "90001", 100600)},${follower(2, "90003", 100700)}],"expireAt":1800009999}]}}}"""

    private fun deck(vararg svts: String) = """{"svts":[${svts.joinToString(",")}]}"""

    private fun setup(quest: Long) = """{"cache":{"updated":{"battle":[{"id":11,"questId":$quest}]}}}"""

    private fun result(id: String, exp: Int, bond: Int, qp: Int, extra: String = "") =
        """{"response":[{"nid":"battle_result","resCode":"00","success":{
        "resultDropInfos":[{"type":2,"objectId":6001,"num":2},{"type":2,"objectId":1,"num":1000}],
        "phaseClearQp":$qp,"firstClearRewardQp":0,"oldUserGame":[{"userId":"$id","exp":100}],
        "oldUserSvtCollection":[{"svtId":100100,"friendship":10,"friendshipRank":5}],"oldUserSvt":[],
        "myDeck":${deck("""{"id":1,"userSvtId":5001}""")}}}],
        "cache":{"updated":{"userGame":[{"userId":"$id","exp":$exp}],
          "userSvtCollection":[{"userId":"$id","svtId":100100,"friendship":$bond,"friendshipRank":5,"friendshipExceedCount":0}],
          "userItem":[{"userId":"$id","itemId":6001,"num":7}]$extra}}}"""

    private fun records(all: List<JsonObject>, op: String) = all.filter { it["op"]?.jsonPrimitive?.content == op }
    private fun closedCount(record: JsonObject) = record["outsideClosed"]!!.jsonArray.size
    private fun openCount(record: JsonObject) = record["outsideOpen"]!!.jsonArray.size
    private fun field(record: JsonObject, key: String) =
        (record[key] as? kotlinx.serialization.json.JsonPrimitive)?.content
    private fun responses(all: List<JsonObject>, path: String) = all.filter {
        it["op"]?.jsonPrimitive?.content ==
            "response" &&
            field(it, "path") == path
    }
    private fun closedIds(record: JsonObject) =
        record["outsideClosed"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
    private fun openIds(record: JsonObject) =
        record["outsideOpen"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }
    private fun at(all: List<JsonObject>, time: Long) = all.filter {
        it["t"]!!.jsonPrimitive.content.toLong() == time &&
            it["op"]!!.jsonPrimitive.content != "autoSave"
    }
    private fun check(condition: Boolean, message: () -> String) {
        if (!condition) throw AssertionError(message())
    }

    private fun gameDayBoundaryOutsideBattleScript(): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(T0 + 10, "login/top", login(A), deflate = true)
        b.resp(T0 + 60, "gacha/draw", gacha(A, 4800, 5010))
        b.resp(T0 + 120, "present/receive", item(A, 100, 12))
        b.resp(BOUNDARY - 60, "item/use", item(A, 100, 11))
        b.resp(BOUNDARY + 30, "login/top", login(A, grant = 30, serverTime = BOUNDARY + 30))
        b.resp(BOUNDARY + 90, "gacha/draw", gacha(A, 4000, 5011))
        b.op(BOUNDARY + 3600, "captureOff")
        return SyntheticFlow("gameDayBoundaryOutsideBattleScript", b.steps) { all ->
            val login = at(all, BOUNDARY + 30).single()
            check(closedIds(login) == listOf("period-1")) {
                "the old day did not close at the first login: ${login["outsideClosed"]}"
            }
            check(openIds(login) == listOf("period-2")) {
                "the new day did not open from the login grant: ${login["outsideOpen"]}"
            }
            check(at(all, BOUNDARY - 60).single().let(::openIds) == listOf("period-1")) {
                "the first period was not open before the boundary"
            }
            check(closedIds(at(all, BOUNDARY + 3600).single()) == listOf("period-2")) {
                "capture off did not close the second period"
            }
        }
    }

    private fun loginDuringBattleScriptOnNewGameDay(): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(BOUNDARY - 900, "login/top", login(A, serverTime = BOUNDARY - 900))
        b.resp(BOUNDARY - 800, "gacha/draw", gacha(A, 4800, 5010))
        b.op(BOUNDARY - 400, "scriptStart", "battle" to "true", "server" to "KR")
        b.resp(BOUNDARY - 300, "battle/setup", setup(94000201))
        b.resp(BOUNDARY - 200, "battle/result", result(A, 250, 50, 100))
        b.resp(BOUNDARY + 30, "login/top", login(A, grant = 30, serverTime = BOUNDARY + 30))
        b.resp(BOUNDARY + 100, "battle/result", result(A, 400, 90, 100))
        b.op(BOUNDARY + 200, "scriptEnd")
        b.op(BOUNDARY + 201, "finishRun", "timesRan" to "2")
        b.resp(BOUNDARY + 500, "gacha/draw", gacha(A, 3000, 5011))
        b.op(BOUNDARY + 900, "captureOff")
        return SyntheticFlow("loginDuringBattleScriptOnNewGameDay", b.steps) { all ->
            check(closedIds(at(all, BOUNDARY - 400).single()) == listOf("period-1")) {
                "the script start did not close the open period"
            }
            val login = at(all, BOUNDARY + 30).single()
            check(closedCount(login) == 0 && openCount(login) == 0) {
                "the login inside the script touched the outside log"
            }
            check(field(login, "newLogin") == "true") { "the login was not a new login" }
            check(all.any { field(it, "capturedBattle") != null }) { "no captured battle was delivered" }
            check(openIds(at(all, BOUNDARY + 500).single()) == listOf("period-2")) {
                "the period did not open after the script"
            }
            check(at(all, BOUNDARY + 201).single()["gains"].toString().contains("94000201")) {
                "the run gains are missing"
            }
        }
    }

    private fun gameDayBoundaryOtherServerScript(): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(T0 + 10, "login/top", login(A))
        b.resp(T0 + 20, "login/top", login(J), server = "JP")
        b.resp(T0 + 60, "gacha/draw", gacha(A, 4800, 5010))
        b.resp(T0 + 120, "gacha/draw", gacha(J, 4700, 5020), server = "JP")
        b.op(BOUNDARY - 100, "scriptStart", "battle" to "true", "server" to "KR")
        b.resp(BOUNDARY - 50, "gacha/draw", gacha(A, 4000, 5012))
        b.resp(BOUNDARY + 30, "login/top", login(J, grant = 20, serverTime = BOUNDARY + 30), server = "JP")
        b.resp(BOUNDARY + 90, "gacha/draw", gacha(J, 3900, 5021), server = "JP")
        b.op(BOUNDARY + 200, "scriptEnd")
        b.op(BOUNDARY + 201, "discardRun")
        b.op(BOUNDARY + 900, "captureOff")
        return SyntheticFlow("krAndJpAccountsActiveTogetherAcrossTheGameDay", b.steps) { all ->
            val krAndJp = at(all, T0 + 120).single()
            check(openCount(krAndJp) == 2) {
                "both servers should hold an open period at once: ${krAndJp["outsideOpen"]}"
            }
            check(closedIds(at(all, BOUNDARY - 100).single()) == listOf("period-1")) {
                "the KR script closed more or less than the KR period"
            }
            check(closedIds(at(all, BOUNDARY + 30).single()) == listOf("period-2")) {
                "the JP login did not close the JP period of the old day"
            }
            check(field(at(all, T0 + 120).single(), "routedId") == J)
            check(at(all, BOUNDARY + 90).single()["currentServers"]!!.jsonObject.size == 2) {
                "both servers should have a current account"
            }
        }
    }

    private fun twoAccountsAlternateOnTheSameServer(): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(T0 + 10, "login/top", login(A))
        b.resp(T0 + 60, "gacha/draw", gacha(A, 4800, 5010))
        b.resp(T0 + 120, "login/top", login(B, fruit = 3, exp = 7, serverTime = T0 + 120))
        b.resp(T0 + 180, "gacha/draw", gacha(B, 4900, 5030))
        b.resp(T0 + 240, "present/receive", item(A, 100, 40))
        b.resp(T0 + 300, "present/receive", item(B, 100, 41))
        b.resp(
            T0 + 360,
            "home/top",
            """{"response":[{"nid":"home","resCode":"00"}],"cache":{"updated":{"userItem":[{"itemId":100,"num":42}]}}}""",
        )
        b.resp(T0 + 420, "login/top", login(A, fruit = 44, serverTime = T0 + 420))
        b.resp(T0 + 480, "present/receive", item(A, 100, 45))
        b.op(T0 + 600, "captureOff")
        return SyntheticFlow("twoAccountsAlternateOnTheSameServer", b.steps) { all ->
            check(closedIds(at(all, T0 + 120).single()) == listOf("period-1")) {
                "the second account's login did not close the first account's period"
            }
            check(field(at(all, T0 + 240).single(), "routedId") == A) {
                "a row with the first account's id did not route there"
            }
            check(field(at(all, T0 + 360).single(), "routedId") == B) {
                "a response without ids did not route to the current account"
            }
            check(
                all.last()["files"]!!.jsonObject.keys.count {
                    it.endsWith("account-state.json")
                } == 2,
            ) { "both accounts should have a state file" }
        }
    }

    private fun failedLoginAndLoginWithoutUserGame(): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(T0 + 10, "login/top", login(A))
        b.resp(T0 + 70, "login/top", login(A, resCode = "99", exp = 150, serverTime = T0 + 70))
        b.resp(T0 + 130, "login/top", login(A, game = false, fruit = 77, serverTime = T0 + 130))
        b.resp(
            T0 + 190,
            "login/top",
            """{"response":[{"nid":"login","resCode":"00"}],"cache":{"replaced":{"userGame":[],"userItem":[{"userId":"$A","itemId":100,"num":1}]},"serverTime":${T0 + 190}}}""",
        )
        b.resp(
            T0 + 250,
            "login/top",
            """{"response":[{"nid":"login","resCode":"99"}],"cache":{"serverTime":${T0 + 250}}}""",
        )
        b.resp(T0 + 310, "login/top", login(B, resCode = "99"))
        b.resp(T0 + 370, "login/top", login(A, grant = 10, serverTime = T0 + 370))
        b.op(T0 + 600, "captureOff")
        return SyntheticFlow("failedLoginAndLoginWithoutUserGame", b.steps) { all ->
            val failed = at(all, T0 + 70).single()
            check(field(failed, "newLogin") == "false" && field(failed, "apply") == "changed") {
                "a failed login must merge as an ordinary response"
            }
            check(field(at(all, T0 + 130).single(), "apply") == "unchanged") {
                "a login without userGame rows must leave the state alone"
            }
            check(field(at(all, T0 + 190).single(), "apply") == "unchanged") {
                "a login with an empty userGame must leave the state alone"
            }
            check(field(at(all, T0 + 250).single(), "apply") == "changed") {
                "a failed login with only a serverTime still changes the state"
            }
            check(field(at(all, T0 + 310).single(), "apply") == "noState") {
                "a failed login of an unknown account has no state to merge into"
            }
            check(field(at(all, T0 + 370).single(), "newLogin") == "true")
        }
    }

    private fun deletedRowsWithOddKeys(): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(T0 + 10, "login/top", login(A))
        fun deleted(t: Long, table: String, rows: String) =
            b.resp(t, "item/use", """{"cache":{"deleted":{"$table":[$rows]}}}""")
        b.resp(
            T0 + 60,
            "item/use",
            """{"cache":{"replaced":{"userItem":[{"userId":"$A","itemId":100,"num":1},{"userId":"$A","itemId":100,"num":2},{"userId":"$A","itemId":6001,"num":5}],
            "userFoo":[{"fooId":1,"v":1},{"id":null,"fooId":2},{"barId":3,"fooId":3},{"v":9},5]}}}""",
        )
        deleted(T0 + 120, "userItem", """{}""")
        deleted(T0 + 180, "userItem", """{"itemId":null}""")
        deleted(T0 + 240, "userItem", """{"itemId":{"x":1}}""")
        deleted(T0 + 300, "userItem", """{"itemId":[1]}""")
        deleted(T0 + 360, "userItem", """5, "text", null""")
        deleted(T0 + 420, "userFoo", """{"fooId":1},{"id":null},{"barId":3,"fooId":3},{"v":9}""")
        deleted(T0 + 480, "userUnknownTable", """{"itemId":1}""")
        deleted(T0 + 540, "userItem", """{"itemId":"100"}""")
        b.resp(T0 + 600, "item/use", """{"cache":{"updated":{"userBrandNew":[]}}}""")
        b.resp(
            T0 + 660,
            "item/use",
            """{"cache":{"updated":{"userItem":[{"num":6001,"itemId":6001,"userId":"$A"}]}}}""",
        )
        b.resp(T0 + 720, "item/use", """{"cache":{"updated":{"userItem":[{"userId":"$A","itemId":"6001","num":5}]}}}""")
        b.resp(T0 + 780, "item/use", """{"cache":{"updated":{"userItem":[{"userId":"$A","itemId":6001,"num":5.0}]}}}""")
        b.resp(T0 + 840, "item/use", """{"cache":{"deleted":{"userGame":[{"userId":"$A"}]}}}""")
        b.op(T0 + 900, "captureOff")
        return SyntheticFlow("deletedRowsWithOddKeys", b.steps) { all ->
            val shas = all.filter { field(it, "op") == "response" && field(it, "path") == "item/use" }.map {
                it["files"]!!.jsonObject.entries.single { entry ->
                    entry.key.endsWith("$A/account-state.json")
                }.value.jsonObject["sha256"]!!.jsonPrimitive.content
            }
            check(shas.distinct().size >= 6) {
                "the odd keys should change the state in several different ways, got ${shas.distinct().size}"
            }
            check(field(at(all, T0 + 720).single(), "apply") == "changed") {
                "a string key must count as the same row but a changed value still changes it"
            }
            check(field(at(all, T0 + 480).single(), "apply") == "unchanged") {
                "deleting from an unknown table must not change anything"
            }
        }
    }

    private fun battleResultCarriesUserFollower(): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(T0 + 10, "login/top", login(A))
        b.resp(T0 + 70, "friend/top", friendTop(A, T0 + 70), deflate = true)
        b.resp(T0 + 130, "follower/list", followerList(A))
        b.op(T0 + 200, "scriptStart", "battle" to "true", "server" to "KR")
        b.resp(T0 + 260, "battle/setup", setup(94000101))
        b.resp(
            T0 + 320,
            "battle/result",
            result(A, 250, 60, 100, extra = ""","userFollower":[{"followerInfo":[${follower(1, "90001", 100800)}]}]"""),
        )
        b.resp(
            T0 + 380,
            "battle/result",
            result(
                A,
                300,
                70,
                100,
                extra = ""","userFollower":[{"userId":"$A","followerInfo":[${follower(2, "90003", 100900)}]}]""",
            ),
        )
        b.op(T0 + 440, "scriptEnd")
        b.op(T0 + 441, "finishRun")
        b.op(T0 + 600, "captureOff")
        return SyntheticFlow("battleResultCarriesUserFollower", b.steps) { all ->
            check(field(at(all, T0 + 70).single(), "friendTarget") == A) { "friend/top did not find its owner" }
            check(
                responses(all, "battle/result").any {
                    field(it, "rosterChanged") == "true"
                },
            ) { "no battle result changed the roster" }
            check(
                responses(all, "battle/result").all {
                    field(it, "capturedBattle") != null
                },
            ) { "a battle result was not delivered" }
            check(all.last()["files"]!!.jsonObject.keys.any { it.endsWith("friends.json") })
        }
    }

    private fun runWithSeveralBattles(): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(T0 + 10, "login/top", login(A))
        b.op(T0 + 100, "scriptStart", "battle" to "true", "server" to "KR")
        b.resp(T0 + 160, "battle/setup", setup(94000101))
        b.resp(T0 + 220, "battle/result", result(A, 250, 60, 100))
        b.resp(T0 + 280, "item/use", item(A, 100, 8))
        b.resp(T0 + 340, "battle/setup", """{"cache":{"updated":{"userBattle":[{"id":12,"questId":94000102}]}}}""")
        b.resp(T0 + 400, "battle/result", result(A, 320, 90, 150))
        b.resp(T0 + 460, "battle/result", result(A, 390, 120, 150))
        b.op(T0 + 520, "scriptEnd")
        b.op(T0 + 521, "finishRun", "timesRan" to "3")
        b.op(T0 + 900, "captureOff")
        return SyntheticFlow("runWithSeveralBattles", b.steps) { all ->
            check(
                responses(all, "battle/result").count {
                    field(it, "capturedBattle") != null
                } == 3,
            ) { "three captured battles expected" }
            val gains = at(all, T0 + 521).single()["gains"].toString()
            check(gains.contains("94000101") && gains.split("\"questId\"").size == 4) {
                "the run gains do not hold three battles of the quest: $gains"
            }
            check(
                all.none {
                    it["op"]!!.jsonPrimitive.content == "response" && openCount(it) > 0
                },
            ) { "an outside period opened during the script" }
        }
    }

    private fun runDiscarded(): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(T0 + 10, "login/top", login(A))
        b.op(T0 + 100, "scriptStart", "battle" to "true", "server" to "KR")
        b.resp(T0 + 160, "battle/setup", setup(94000101))
        b.resp(T0 + 220, "battle/result", result(A, 250, 60, 100))
        b.op(T0 + 280, "discardRun")
        b.resp(T0 + 340, "battle/result", result(A, 320, 90, 150))
        b.op(T0 + 400, "finishRun")
        b.op(T0 + 900, "captureOff")
        return SyntheticFlow("runDiscarded", b.steps) { all ->
            check(
                responses(all, "battle/result").count {
                    field(it, "capturedBattle") != null
                } == 1,
            ) { "only the first battle should be delivered" }
            check(at(all, T0 + 400).single()["gains"].toString() == "null") { "a discarded run must not give gains" }
        }
    }

    private fun accountDeletedWhileOutsidePeriodOpen(): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(T0 + 10, "login/top", login(A))
        b.resp(T0 + 60, "gacha/draw", gacha(A, 4800, 5010))
        b.op(T0 + 120, "deleteAccount", "id" to A)
        b.resp(T0 + 180, "item/use", """{"cache":{"updated":{"userItem":[{"itemId":100,"num":5}]}}}""")
        b.resp(T0 + 240, "item/use", item(A, 100, 6))
        b.resp(T0 + 300, "login/top", login(A, serverTime = T0 + 300))
        b.resp(T0 + 360, "gacha/draw", gacha(A, 4000, 5011))
        b.op(T0 + 900, "captureOff")
        return SyntheticFlow("accountDeletedWhileOutsidePeriodOpen", b.steps) { all ->
            val before = at(all, T0 + 60).single()
            check(
                openIds(before) == listOf("period-1") &&
                    before["files"]!!.jsonObject.keys.any {
                        it.endsWith("outside-period.json")
                    },
            ) { "no open period before the delete" }
            val deleted = at(all, T0 + 120).single()
            check(openCount(deleted) == 0 && closedCount(deleted) == 0) {
                "the delete must drop the period, not close it"
            }
            check(
                deleted["files"]!!.jsonObject.keys.none {
                    it.contains("accounts/$A/")
                },
            ) { "the account folder is still there" }
            check(field(at(all, T0 + 180).single(), "apply") == "mergeFailure") {
                "a response with no account must find nothing"
            }
            check(field(at(all, T0 + 240).single(), "apply") == "noState") {
                "a response for the deleted account has no state"
            }
            check(openIds(at(all, T0 + 360).single()) == listOf("period-2")) {
                "a new period did not open after the new login"
            }
        }
    }

    private fun appRestartRestoresTheBaseline(): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(T0 + 10, "login/top", login(A))
        b.resp(T0 + 60, "gacha/draw", gacha(A, 4800, 5010))
        b.resp(T0 + 120, "present/receive", item(A, 100, 12))
        b.op(T0 + 200, "tick")
        b.op(T0 + 300, "appStart")
        b.op(T0 + 301, "captureOn")
        b.resp(T0 + 360, "present/receive", item(A, 100, 13))
        b.op(T0 + 900, "captureOff")
        return SyntheticFlow("appRestartRestoresTheBaseline", b.steps) { all ->
            val restart = at(all, T0 + 300).single()
            check(openIds(restart) == listOf("period-1")) { "the open period did not survive the restart" }
            val before = at(all, T0 + 200).single()["files"]!!.jsonObject.entries.single {
                it.key.endsWith("$A/account-state.json")
            }.value.jsonObject["sha256"]
            val after = restart["files"]!!.jsonObject.entries.single {
                it.key.endsWith("$A/account-state.json")
            }.value.jsonObject["sha256"]
            check(before != after) { "the baseline restore did not rewrite the state file" }
            check(openIds(at(all, T0 + 360).single()) == listOf("period-1")) { "the restored period did not continue" }
        }
    }

    private fun appRestartWithANewerSummarySkipsTheBaseline(): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(T0 + 10, "login/top", login(A))
        b.resp(T0 + 60, "gacha/draw", gacha(A, 4800, 5010))
        b.op(T0 + 100, "tick")
        b.op(T0 + 110, "stashFile", "path" to "capture/accounts/$A/outside-period.json", "slot" to "old")
        b.resp(T0 + 600, "present/receive", item(A, 100, 12))
        b.op(T0 + 700, "tick")
        b.op(T0 + 710, "unstashFile", "path" to "capture/accounts/$A/outside-period.json", "slot" to "old")
        b.op(T0 + 800, "appStart")
        b.op(T0 + 801, "captureOn")
        b.op(T0 + 900, "captureOff")
        return SyntheticFlow("appRestartWithANewerSummarySkipsTheBaseline", b.steps) { all ->
            val restart = at(all, T0 + 800).single()
            check(openIds(restart) == listOf("period-1")) { "the stale period was not loaded" }
            check(restart["save"] == null) { "a skipped restore must not leave anything to save at the start" }
            fun stateSha(record: JsonObject) = record["files"]!!.jsonObject.entries.single {
                it.key.endsWith("$A/account-state.json")
            }.value.jsonObject["sha256"]
            check(stateSha(restart) == stateSha(at(all, T0 + 710).single())) {
                "the restart rewrote the state file although the summary is newer than the baseline"
            }
        }
    }

    fun twoServersRestartWithOpenPeriodsClosingAtDifferentSeconds(kr: String = A, jp: String = J): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(T0 + 10, "login/top", login(kr))
        b.resp(T0 + 20, "login/top", login(jp), server = "JP")
        b.resp(T0 + 60, "gacha/draw", gacha(kr, 4800, 5010))
        b.resp(T0 + 120, "gacha/draw", gacha(jp, 4700, 5020), server = "JP")
        b.op(T0 + 200, "tick")
        b.op(T0 + 300, "appStart")
        b.op(T0 + 301, "captureOn")
        b.op(T0 + 400, "scriptStart", "battle" to "true", "server" to "KR")
        b.op(T0 + 500, "captureOff")
        return SyntheticFlow("twoServersRestartWithOpenPeriodsClosingAtDifferentSeconds", b.steps) { all ->
            val restart = at(all, T0 + 300).single()
            check(openIds(restart).sorted() == listOf("period-1", "period-2")) {
                "both periods should survive the restart: ${restart["outsideOpen"]}"
            }
            check(closedIds(at(all, T0 + 400).single()) == listOf("period-1")) {
                "the KR script did not close the KR period alone"
            }
            check(closedIds(at(all, T0 + 500).single()) == listOf("period-2")) {
                "capture off did not close the JP period"
            }
        }
    }

    fun twoServersSavedAndClosedInOneStep(kr: String = A, jp: String = J): SyntheticFlow {
        val b = Builder()
        b.op(T0, "appStart")
        b.resp(T0 + 10, "login/top", login(kr))
        b.resp(T0 + 11, "login/top", login(jp), server = "JP")
        b.op(T0 + 11, "save")
        b.op(T0 + 20, "captureOn")
        b.resp(T0 + 30, "gacha/draw", gacha(kr, 4800, 5010))
        b.resp(T0 + 31, "gacha/draw", gacha(jp, 4700, 5020), server = "JP")
        b.op(T0 + 100, "captureOff")
        return SyntheticFlow("twoServersSavedAndClosedInOneStep", b.steps) { all ->
            check(
                at(all, T0 + 11).any {
                    it["op"]!!.jsonPrimitive.content == "save" &&
                        it["written"]!!.jsonArray.size == 2
                },
            ) { "one save did not write both accounts" }
            check(at(all, T0 + 31).any { openCount(it) == 2 }) { "both servers should hold an open period" }
            check(closedIds(at(all, T0 + 100).single()).sorted() == listOf("period-1", "period-2")) {
                "capture off did not close both periods in one step"
            }
        }
    }

    private fun anUnsavedAccountStaysResidentAfterAnotherLogin(): SyntheticFlow {
        val b = Builder()
        b.op(T0, "appStart")
        b.resp(T0 + 10, "login/top", login(A))
        b.resp(T0 + 20, "gacha/draw", gacha(A, 4800, 5010))
        b.resp(T0 + 21, "login/top", login(B, serverTime = T0 + 21))
        return SyntheticFlow("anUnsavedAccountStaysResidentAfterAnotherLogin", b.steps) { all ->
            val second = at(all, T0 + 21).single()
            fun ids(key: String) = second[key]!!.jsonArray.map { it.jsonPrimitive.content }
            check(field(second, "routedId") == B && field(second, "current") == B) {
                "the second login did not become current"
            }
            check(A in ids("unsaved") && A in ids("resident")) {
                "the first account must stay resident until its save: ${second["resident"]}"
            }
        }
    }

    private fun lifecycleCallsRenameFlushAndDeletes(): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(T0 + 10, "login/top", login(A))
        b.resp(T0 + 20, "login/top", login(B, serverTime = T0 + 20))
        b.resp(T0 + 60, "gacha/draw", gacha(B, 4800, 5010))
        b.op(T0 + 61, "rename", "id" to B, "name" to "  Renamed  ")
        b.op(T0 + 100, "flush")
        b.resp(T0 + 120, "gacha/draw", gacha(B, 4700, 5011))
        b.op(T0 + 130, "serviceStop")
        b.op(T0 + 131, "captureOff")
        b.op(T0 + 140, "captureOn")
        b.resp(T0 + 200, "gacha/draw", gacha(B, 4600, 5012))
        b.op(T0 + 210, "captureOff")
        b.op(T0 + 220, "deleteOutsideEntry", "id" to "period-1")
        b.op(T0 + 230, "save")
        b.op(T0 + 240, "clearOutsideEntries")
        b.op(T0 + 250, "deleteAccount", "id" to A)
        b.op(T0 + 260, "deleteAll")
        return SyntheticFlow("lifecycleCallsRenameFlushAndDeletes", b.steps) { all ->
            check(closedIds(at(all, T0 + 130).single()) == listOf("period-1")) {
                "the service stop did not close the period"
            }
            check(closedIds(at(all, T0 + 210).single()) == listOf("period-2")) {
                "capture off did not close the second period"
            }
            val renamed = at(all, T0 + 61).single()
            check(
                renamed["pendingSaves"]!!.jsonArray.map {
                    it.jsonPrimitive.content
                }.contains(B),
            ) { "the rename did not schedule a save" }
            check(
                all.last()["files"]!!.jsonObject.keys.none {
                    it.contains("accounts/")
                },
            ) { "delete all left account files behind" }
            check(all.any { field(it, "op") == "autoSave" }) { "no scheduled save ran" }
        }
    }

    private fun servants(id: String, from: Int, count: Int, lv: Int) = (from until from + count).joinToString(",") {
        """{"userId":"$id","id":$it,"svtId":${100100 + it % 400},"lv":$lv,"exp":${it * 37},"limitCount":4,""" +
            """"skillLv1":10,"skillLv2":9,"skillLv3":8,"hp":${1000 + it},"atk":${900 + it},"createdAt":1700000000}"""
    }

    private fun largeLogin(id: String, lv: Int) = login(id).replace(
        """"userSvt":[{"userId":"$id","id":5001,"svtId":100100,"lv":80},{"userId":"$id","id":5002,"svtId":100300,"lv":70}]""",
        """"userSvt":[${servants(id, 5001, 1200, lv)}]""",
    ).also { check(it.length > 160_000) { "the large login is too small to hold a row index" } }

    private fun largeServantTableThroughBattlesAndALogin(): SyntheticFlow {
        val b = Builder()
        b.start(T0)
        b.resp(T0 + 10, "login/top", largeLogin(A, 80))
        b.op(T0 + 100, "scriptStart", "battle" to "true", "server" to "KR")
        b.resp(T0 + 160, "battle/setup", setup(94000101))
        b.resp(T0 + 220, "battle/result", result(A, 250, 60, 100, ""","userSvt":[${servants(A, 5001, 6, 81)}]"""))
        b.resp(T0 + 230, "battle/result", result(A, 250, 60, 100, ""","userSvt":[${servants(A, 5001, 6, 81)}]"""))
        b.resp(
            T0 + 280,
            "item/use",
            """{"cache":{"updated":{"userSvt":[${servants(
                A,
                9001,
                1,
                1,
            )},${servants(A, 5003, 1, 90)},${servants(A, 9001, 1, 2)}]}}}""",
        )
        b.resp(T0 + 340, "battle/setup", """{"cache":{"updated":{"userBattle":[{"id":12,"questId":94000102}]}}}""")
        b.resp(
            T0 + 400,
            "battle/result",
            result(A, 320, 90, 150, ""","userSvt":[${servants(A, 5001, 6, 82)},${servants(A, 9001, 1, 3)}]"""),
        )
        b.resp(T0 + 460, "item/use", """{"cache":{"deleted":{"userSvt":[{"userId":"$A","id":5010}]}}}""")
        b.resp(T0 + 520, "battle/result", result(A, 390, 120, 150, ""","userSvt":[${servants(A, 5011, 2, 90)}]"""))
        b.op(T0 + 580, "scriptEnd")
        b.op(T0 + 581, "finishRun", "timesRan" to "3")
        b.resp(T0 + 640, "login/top", largeLogin(A, 85))
        b.resp(T0 + 700, "item/use", """{"cache":{"updated":{"userSvt":[${servants(A, 5001, 1, 86)}]}}}""")
        b.op(T0 + 900, "captureOff")
        return SyntheticFlow("largeServantTableThroughBattlesAndALogin", b.steps) { all ->
            check(responses(all, "battle/result").size == 4) { "four battle results expected" }
        }
    }

    val largeServantTable: () -> SyntheticFlow = ::largeServantTableThroughBattlesAndALogin

    val all: List<() -> SyntheticFlow> = listOf(
        ::gameDayBoundaryOutsideBattleScript,
        ::loginDuringBattleScriptOnNewGameDay,
        ::gameDayBoundaryOtherServerScript,
        ::twoAccountsAlternateOnTheSameServer,
        ::failedLoginAndLoginWithoutUserGame,
        ::deletedRowsWithOddKeys,
        ::battleResultCarriesUserFollower,
        ::runWithSeveralBattles,
        ::runDiscarded,
        ::accountDeletedWhileOutsidePeriodOpen,
        ::appRestartRestoresTheBaseline,
        ::appRestartWithANewerSummarySkipsTheBaseline,
        ::lifecycleCallsRenameFlushAndDeletes,
        { twoServersRestartWithOpenPeriodsClosingAtDifferentSeconds() },
        { twoServersSavedAndClosedInOneStep() },
        ::anUnsavedAccountStaysResidentAfterAnotherLogin,
    )
}
