package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.CapturedBattle
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser
import io.github.fate_grand_automata.scripts.capture.applyParsed
import io.github.fate_grand_automata.scripts.capture.parse
import io.github.fate_grand_automata.scripts.util.replaceFile
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// docs/qa/capture-c2-speed.md
class CaptureC2EngineSpeedTest {
    @TempDir lateinit var directory: File

    private val warmUp = 20
    private val rounds = 5
    private val servants = 26_500
    private val friends = 6000
    private val dropRows = 60
    private val t0 = 1_800_000_100L
    private val host = "https://${CaptureNames.GAME_HOST}"

    private fun login() =
        """{"response":[{"nid":"login","resCode":"00","success":{"addFriendPoint":0}}],"cache":{"replaced":{""" +
            """"userGame":[{"userId":"7001","name":"Probe","exp":100,"qp":1000,"freeStone":3,"actMax":140,""" +
            """"actRecoverAt":1800000000}],""" +
            """"tblUserGame":[{"userId":"7001","friendPoint":5000,"createdAt":5,"flag":0}],""" +
            """"userItem":[{"userId":"7001","itemId":100,"num":10}],"userSvt":[""" +
            (1..servants).joinToString(",") {
                """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it % 400},"lv":${it % 120},""" +
                    """"exp":${it * 37},"limitCount":4,""" +
                    """"skillLv1":10,"skillLv2":9,"skillLv3":8,"treasureDeviceLv1":1,"hp":${1000 + it},"atk":${900 + it},"createdAt":1700000000}"""
            } +
            """]},"serverTime":1800000000}}"""

    private fun follower(user: Int, type: Int?, updatedAt: Long) = """{${type?.let {
        "\"type\":$it,"
    } ?: ""}"userId":"$user","userName":"Friend $user","userLv":150,"mainSupportDeckIds":[1],""" +
        """"userSvtLeaderHash":[""" + (1..8).joinToString(",") { deck ->
            """{"supportDeckId":$deck,"classId":$deck,"svtId":${100100 + user % 300},"lv":90,""" +
                """"treasureDeviceLv":1,"skillLv1":10,""" +
                """"skillLv2":9,"skillLv3":8,"appendPassiveSkill":[{"skillId":3001000,"skillLv":10}],""" +
                """"equipTarget1":{"svtId":9400340,"limitCount":4,"lv":100},"updatedAt":$updatedAt}"""
        } + "]}"

    private fun friendTop() = """{"response":[{"nid":"friend","resCode":"00"}],"cache":{"replaced":{"tblFriend":[""" +
        (1..friends).joinToString(",") { """{"userId":"7001","friendId":"${80000 + it}","status":3}""" } +
        """]},"updated":{"otherUserGame":[""" +
        (1..friends).joinToString(",") { follower(80000 + it, null, 1799990000) } +
        """],"userGame":[{"userId":"7001","name":"Probe"}]},"serverTime":1800000050}}"""

    private fun followerList() = """{"response":[{"nid":"follower_list","resCode":"00"}],""" +
        """"cache":{"updated":{"userFollower":[{"userId":"7001","followerInfo":[""" +
        (1..20).joinToString(",") { follower(80000 + it * 250, 1, 1799999000) } +
        """]}]},"serverTime":1800000060}}"""

    private val home = """{"response":[{"nid":"home","resCode":"00","success":{}}],"cache":{"updated":{"userGame":[""" +
        """{"userId":"7001","name":"Probe","exp":@N@,"qp":1000,"freeStone":3,"actMax":140,"actRecoverAt":1800000000}]},"serverTime":1800000070}}"""

    private val item = """{"response":[{"nid":"item_use","resCode":"00","success":{}}],""" +
        """"cache":{"updated":{"userItem":[{"userId":"7001","itemId":100,"num":@N@}]}}}"""

    private fun battleResult(): String {
        val deck = (1..6).toList()
        return """{"response":[{"nid":"battle_result","resCode":"00","success":{"battleResult":1,""" +
            """"phaseClearQp":1500,""" +
            """"firstClearRewardQp":0,"resultDropInfos":[""" +
            (1..dropRows).joinToString(",") {
                """{"type":1,"objectId":${6500 + it},"num":${1 + it % 3},"limitCount":0,"lv":0,"rarity":0,"isRare":false,"originalNum":1}"""
            } +
            """],"oldUserGame":[{"userId":"7001","name":"Probe","lv":150,"exp":1000000,"qp":1000,""" +
            """"actMax":140,"actRecoverAt":1800000000}],""" +
            """"oldUserSvtCollection":[""" +
            deck.joinToString(",") {
                """{"userId":"7001","svtId":${100100 + it % 400},"friendship":${1000 * (it % 7)},"friendshipRank":5,"status":1}"""
            } +
            """],"oldUserSvt":[""" +
            deck.joinToString(",") {
                """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it},"lv":90,"exp":${it * 37},"limitCount":4}"""
            } +
            """],"myDeck":{"svts":[""" +
            deck.mapIndexed { i, it ->
                """{"id":${i + 1},"userSvtId":${5000 + it},"userSvtEquipIds":[${9000 + it}],"isFollowerSvt":false,"npcFollowerSvtId":0}"""
            }.joinToString(",") +
            """]}}}],"cache":{"updated":{"userItem":[""" +
            (1..dropRows).joinToString(",") { """{"userId":"7001","itemId":${6500 + it},"num":${it * 3}}""" } +
            """],"userSvt":[""" +
            deck.joinToString(",") {
                """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it % 400},"lv":90,"exp":${it * 41},"limitCount":4,"hp":${10000 + it},"atk":${9000 + it}}"""
            } +
            """],"userQuest":[{"userId":"7001","questId":94000001,"questPhase":1,"clearNum":10,""" +
            """"challengeNum":10,"isEternalOpen":false,"keyCountRemain":0}],""" +
            """"userGame":[{"userId":"7001","name":"Probe","lv":150,"exp":@N@,"qp":2500,"actMax":140,"actRecoverAt":1800000300}]},"serverTime":1800000000}}"""
    }

    private fun bytes(template: String, n: Long) = template.replace("@N@", n.toString()).toByteArray(Charsets.UTF_8)

    private class Stages {
        val times = linkedMapOf<String, Double>()
        private var mark = System.nanoTime()
        fun reset() {
            times.clear()
            mark = System.nanoTime()
        }
        fun stage(name: String) {
            val now = System.nanoTime()
            times[name] = (times[name] ?: 0.0) + (now - mark) / 1e6
            mark = now
        }
    }

    private inner class Handler(private val root: File) {
        var now = t0
        private var ids = 0
        val accounts = kotlinAccounts().apply { load(root, migrateLegacy = false) }
        val run = CaptureRunSession { now }
        val outside = CaptureOutsideSession(accounts, {}, { now }, periodId = { "period-${++ids}" }).apply {
            load(root)
            setRunning(true)
        }
        val parser = KotlinCaptureParser()
        val battles = mutableListOf<CapturedBattle?>()
        val stages = Stages()

        init {
            run.setRunning(true, null)
        }

        fun respond(path: String, bytes: ByteArray) {
            stages.reset()
            val target = "$host/$path"
            val parsed = parser.parse(target, bytes, null) ?: return
            val body = parsed.view
            stages.stage("parse")
            accounts.recordFriendFields(target, body, now)
            stages.stage("diagnose")
            val rosterId = accounts.friendTarget(target, body)
            if (rosterId != null) accounts.applyFriends(rosterId, target, body, now)
            stages.stage("roster")
            val response = accounts.apply(target, body, now, loadPrevious = !parsed.replacesAccount) {
                AccountState.applyParsed(it, target, parsed, now)
            } ?: return
            stages.stage("merge")
            run.collect(target, body, response.previous, response.next, response.id)
            if (path == "battle/result" && run.collectingFor(response.id) &&
                (run.expectedServer == null || CaptureNames.server(target) == run.expectedServer)
            ) {
                battles += CapturedBattle.parse(body, response.previous)
            }
            stages.stage("run")
            runCatching { outside.collect(target, response) }
            stages.stage("outside")
        }

        fun scriptStart() {
            runCatching { outside.scriptStart(battle = true, server = "KR") }
            run.start(true, accounts.state("KR"), accounts.currentId("KR"), "KR")
        }

        fun scriptEnd() {
            outside.scriptEnd()
            run.finish(run.accountId?.let(accounts::stateOf) ?: run.expectedServer?.let(accounts::state))
        }

        fun saveState() {
            val state = assertNotNull(accounts.residentState("7001"))
            val folder = File(root, "accounts/7001")
            val temp = File(folder, "account-state.json.tmp")
            temp.outputStream().buffered().use { state.writeTo(it) }
            replaceFile(temp, File(folder, "account-state.json"))
        }
    }

    private fun median(values: List<Double>) = values.sorted()[values.size / 2]

    private fun <S> measure(setup: () -> S, block: (S) -> Any?): List<Double> {
        repeat(warmUp) { block(setup()) }
        return (1..rounds).map {
            val prepared = setup()
            val start = System.nanoTime()
            block(prepared)
            (System.nanoTime() - start) / 1e6
        }
    }

    @Test fun kotlinEngineTimesOnThePc() {
        val out = System.getenv("FGA_C2_SPEED_OUT")?.let(::File)
        assumeTrue(out != null, "FGA_C2_SPEED_OUT is not set")
        out!!.mkdirs()
        val bodies = linkedMapOf(
            "engine-login.json" to login(),
            "engine-friend-top.json" to friendTop(),
            "engine-follower-list.json" to followerList(),
            "engine-home.json" to home,
            "engine-item.json" to item,
            "engine-battle-result.json" to battleResult(),
        )
        bodies.forEach { (name, text) -> File(out, name).writeText(text, Charsets.UTF_8) }
        val loginBytes = bodies.getValue("engine-login.json").toByteArray(Charsets.UTF_8)
        val topBytes = bodies.getValue("engine-friend-top.json").toByteArray(Charsets.UTF_8)
        val listBytes = bodies.getValue("engine-follower-list.json").toByteArray(Charsets.UTF_8)
        val battle = battleResult()

        val root = File(directory, "capture")
        val h = Handler(root)
        h.now = t0
        h.respond("login/top", loginBytes)
        h.now = t0 + 1
        h.respond("friend/top", topBytes)
        h.now = t0 + 2
        h.respond("follower/list", listBytes)
        h.now = t0 + 3
        h.respond("home/top", bytes(home, 1))
        h.now = t0 + 4
        h.respond("item/use", bytes(item, 9))
        assertTrue(File(root, "accounts/7001/outside-period.json").isFile)
        h.now = t0 + 5
        h.scriptStart()
        h.now = t0 + 6
        h.respond("battle/result", bytes(battle, 1))
        assertEquals(1, h.battles.size)
        h.now = t0 + 7
        h.scriptEnd()
        h.saveState()
        File(root, "accounts/7001/account-state.json").copyTo(File(out, "engine-kotlin-state.json"), overwrite = true)
        File(root, "accounts/7001/friends.json").copyTo(File(out, "engine-kotlin-friends.json"), overwrite = true)

        val results = linkedMapOf<String, List<Double>>()
        val stages = linkedMapOf<String, Map<String, Double>>()
        var counter = 1000L
        fun respondRow(label: String, path: String, body: () -> ByteArray) {
            val stageRounds = mutableListOf<Map<String, Double>>()
            results[label] = measure({
                h.now += 1
                body()
            }) {
                h.respond(path, it)
                stageRounds += LinkedHashMap(h.stages.times)
            }
            val last = stageRounds.takeLast(rounds)
            stages[label] = last.first().keys.associateWith { key -> median(last.map { it[key] ?: 0.0 }) }
        }
        respondRow("login/top", "login/top") { loginBytes }
        respondRow("friend/top", "friend/top") { topBytes }
        respondRow("follower/list", "follower/list") { listBytes }
        respondRow("home/top", "home/top") { bytes(home, ++counter) }
        respondRow("item/use outside", "item/use") { bytes(item, ++counter) }
        results["save account-state.json"] = measure({ }) { h.saveState() }
        results["script start"] = measure({
            h.now += 1
            h.scriptEnd()
        }) { h.scriptStart() }
        results["script end"] = measure({
            h.now += 1
            h.scriptStart()
        }) { h.scriptEnd() }
        h.scriptStart()
        respondRow("battle/result in a run", "battle/result") { bytes(battle, ++counter) }
        h.scriptEnd()

        val text = StringBuilder("{")
        results.entries.forEachIndexed { i, (label, values) ->
            if (i > 0) text.append(',')
            text.append("\"").append(label).append("\":{\"median\":").append(median(values)).append(",\"rounds\":")
                .append(values.joinToString(",", "[", "]")).append('}')
        }
        text.append('}')
        File(out, "engine-kotlin.json").writeText(text.toString(), Charsets.UTF_8)
        results.forEach { (label, values) ->
            println(
                "C2 PC KOTLIN ENGINE %-28s median %.4f ms rounds %s".format(
                    label,
                    median(values),
                    values.joinToString {
                        "%.4f".format(it)
                    },
                ),
            )
            stages[label]?.let { s ->
                println(
                    "C2 PC KOTLIN ENGINE %-28s stages %s".format(
                        "",
                        s.entries.joinToString {
                            "${it.key} %.4f".format(it.value)
                        },
                    ),
                )
            }
        }
        println(
            "C2 PC KOTLIN ENGINE warm-up=$warmUp rounds=$rounds login bytes=${loginBytes.size} friend/top " +
                "bytes=${topBytes.size} " +
                "follower/list bytes=${listBytes.size} state bytes=${File(out, "engine-kotlin-state.json").length()} " +
                "friends.json bytes=${File(out, "engine-kotlin-friends.json").length()}",
        )
    }
}
