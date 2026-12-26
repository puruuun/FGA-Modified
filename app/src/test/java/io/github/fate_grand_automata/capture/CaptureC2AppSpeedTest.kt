package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// #952, docs/qa/capture-c2-speed.md
class CaptureC2AppSpeedTest {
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

    private fun median(values: List<Double>) = values.sorted()[values.size / 2]

    private var now = t0

    private fun measure(setup: () -> Unit, block: () -> Unit): List<Double> {
        repeat(warmUp) {
            setup()
            block()
        }
        return (1..rounds).map {
            setup()
            val start = System.nanoTime()
            block()
            (System.nanoTime() - start) / 1e6
        }
    }

    private fun save(id: String) {
        val method = CaptureTracker::class.java.declaredMethods.first { it.name == "save" && it.parameterCount == 1 }
        method.isAccessible = true
        method.invoke(CaptureTracker, id)
    }

    private fun entry() =
        BattleLogEntry("entry", now * 1000, "config", "reason", "reason", 1, null, 0, 0, 0, 0, 0, 0L, 0L, 0, 0.0, 0)

    private fun oneCore(engineCore: Boolean, root: File): Map<String, List<Double>> {
        val engine = CaptureEngine(true, HostEngine.native, DiskRunner.Direct)
        if (engineCore) {
            engine.outsideClear()
            engine.outsideSetRunning(false, 1)
            engine.outsideScriptEnd()
            engine.runDiscard()
            engine.clearAccounts()
        }
        OutsideLogRepository.resetForTest()
        CaptureTracker.restartForTest()
        CaptureTracker.scheduler = object : CaptureScheduler {
            override fun execute(task: () -> Unit) = task()
            override fun schedule(delaySeconds: Long, task: () -> Unit): () -> Unit = {}
        }
        CaptureTracker.diskRunner = DiskRunner.Direct
        CaptureTracker.clockSeconds = { now }
        var periods = 0
        CaptureTracker.periodId = { "period-${++periods}" }
        CaptureTracker.parser = RustCaptureParser(true, HostEngine.parserNative)
        CaptureTracker.core = if (engineCore) CaptureTracker.NativeCore(engine) else KotlinCaptureCore()
        CaptureTracker.initAt(File(root, "capture"), File(root, "files")) { 100 }
        CaptureTracker.setRunning(true)
        val loginBytes = login().toByteArray(Charsets.UTF_8)
        val topBytes = friendTop().toByteArray(Charsets.UTF_8)
        val listBytes = followerList().toByteArray(Charsets.UTF_8)
        val battle = battleResult()
        fun respond(path: String, body: ByteArray) = CaptureTracker.onGameResponse("$host/$path", body, null)
        now = t0
        respond("login/top", loginBytes)
        now += 1
        respond("friend/top", topBytes)
        now += 1
        respond("follower/list", listBytes)
        now += 1
        respond("home/top", bytes(home, 1))
        now += 1
        respond("item/use", bytes(item, 9))
        assertTrue(File(root, "capture/accounts/7001/outside-period.json").isFile)
        save("7001")
        assertTrue(File(root, "capture/accounts/7001/account-state.json").length() > 4_000_000)
        val results = linkedMapOf<String, List<Double>>()
        var counter = 1000L
        fun row(label: String, path: String, body: () -> ByteArray) {
            var prepared = ByteArray(0)
            results[label] = measure({
                now += 1
                prepared = body()
            }) { respond(path, prepared) }
        }
        row("login/top", "login/top") { loginBytes }
        row("friend/top", "friend/top") { topBytes }
        row("follower/list", "follower/list") { listBytes }
        row("home/top", "home/top") { bytes(home, ++counter) }
        row("item/use outside", "item/use") { bytes(item, ++counter) }
        results["save account-state.json"] =
            measure({
                now += 1
                respond("home/top", bytes(home, ++counter))
            }) { save("7001") }
        results["script start"] =
            measure({
                now += 1
                CaptureTracker.finishRun(entry())
            }) { CaptureTracker.startRun("KR") }
        results["script end"] =
            measure({
                now += 1
                CaptureTracker.startRun("KR")
            }) { CaptureTracker.finishRun(entry()) }
        CaptureTracker.startRun("KR")
        val token = CaptureTracker.battleInbox.token()
        row("battle/result in a run", "battle/result") { bytes(battle, ++counter) }
        assertTrue(CaptureTracker.battleInbox.token() > token)
        CaptureTracker.finishRun(entry())
        assertEquals(0, CaptureTracker.droppedCount.value)
        if (engineCore) assertEquals(null, engine.unavailable.value)
        return results
    }

    @Test fun bothCoresThroughTheTrackerOnThePc() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        assumeTrue(System.getenv("FGA_C2_SPEED_OUT") != null, "FGA_C2_SPEED_OUT is not set")
        val previousScheduler = CaptureTracker.scheduler
        val previousDisk = CaptureTracker.diskRunner
        val previousClock = CaptureTracker.clockSeconds
        val previousPeriodId = CaptureTracker.periodId
        val previousParser = CaptureTracker.parser
        val previousCore = CaptureTracker.core
        try {
            val runs = mutableListOf<Pair<String, Map<String, List<Double>>>>()
            for (run in 1..2) {
                val order = if (run % 2 == 1) listOf(false, true) else listOf(true, false)
                for (engineCore in order) {
                    val name = if (engineCore) "engine" else "kotlin"
                    runs += "$name#$run" to oneCore(engineCore, File(directory, "$name-$run"))
                    File(directory, "$name-$run").deleteRecursively()
                }
            }
            for ((name, results) in runs) {
                results.forEach { (label, values) ->
                    println(
                        "C2-5b PC APP %-8s %-26s median %.4f ms rounds %s".format(
                            name,
                            label,
                            median(values),
                            values.joinToString {
                                "%.4f".format(it)
                            },
                        ),
                    )
                }
            }
            println(
                "C2-5b PC APP warm-up=$warmUp rounds=$rounds servants=$servants friends=$friends dropRows=$dropRows",
            )
        } finally {
            OutsideLogRepository.resetForTest()
            CaptureTracker.restartForTest()
            CaptureTracker.scheduler = previousScheduler
            CaptureTracker.diskRunner = previousDisk
            CaptureTracker.clockSeconds = previousClock
            CaptureTracker.periodId = previousPeriodId
            CaptureTracker.parser = previousParser
            CaptureTracker.core = previousCore
        }
    }
}
