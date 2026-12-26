package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.CaptureNames
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// #952, docs/qa/capture-c2-speed.md
class CaptureC2ScriptSpeedTest {
    @TempDir lateinit var directory: File

    private val warmUp = 20
    private val rounds = 30
    private val servants = 26_500
    private val dropRows = 60
    private val host = "https://${CaptureNames.GAME_HOST}"
    private val calls = listOf("outsideScriptStart", "startRun", "finishRun")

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

    private fun item(n: Long) = """{"response":[{"nid":"item","resCode":"00"}],"cache":{"updated":{"userItem":[""" +
        (1..20).joinToString(",") { """{"userId":"7001","itemId":${100 + it},"num":${n * 7 + it}}""" } +
        """]},"serverTime":1800000070}}"""

    private fun battleResult(n: Long): String {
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
            (1..dropRows).joinToString(",") { """{"userId":"7001","itemId":${6500 + it},"num":${it * 3 + n}}""" } +
            """],"userQuest":[{"userId":"7001","questId":94000001,"questPhase":1,"clearNum":10,""" +
            """"challengeNum":10,"isEternalOpen":false,"keyCountRemain":0}],""" +
            """"userGame":[{"userId":"7001","name":"Probe","lv":150,"exp":$n,"qp":2500,"actMax":140,"actRecoverAt":1800000300}]},"serverTime":1800000000}}"""
    }

    private fun median(values: List<Double>) = values.sorted()[values.size / 2]

    private class Stages : EngineTimer {
        val nanos = LinkedHashMap<String, Long>()
        val details = LinkedHashMap<String, Long>()
        override fun call(name: String, jniNanos: Long, decodeNanos: Long) {
            nanos.merge("$name jni", jniNanos, Long::plus)
            nanos.merge("$name decode", decodeNanos, Long::plus)
        }
        override fun diskWait(name: String, waitNanos: Long) {
            nanos.merge("$name wait", waitNanos, Long::plus)
        }
        override fun callOf(name: String, label: String, jniNanos: Long, decodeNanos: Long) {
            call(name, jniNanos, decodeNanos)
            details.merge("call $label jni", jniNanos, Long::plus)
            details.merge("call $label decode", decodeNanos, Long::plus)
        }
        override fun read(path: String) {
            details.merge("read $path count", 1_000_000L, Long::plus)
        }
        fun take(): Map<String, Long> = LinkedHashMap(nanos).also { nanos.clear() }
        fun takeDetails(): Map<String, Long> = LinkedHashMap(details).also { details.clear() }
    }

    private class Round(val total: Double, val stages: Map<String, Long>, val details: Map<String, Long>)

    private class Pass(
        val results: Map<String, List<Round>>,
        val bare: Map<String, List<Double>>,
        val reply: ByteArray?,
    )

    private fun onePass(engineCore: Boolean, exact: Boolean, root: File): Pass {
        var lastFinish: ByteArray? = null
        val recording = object : CaptureEngineNative by HostEngine.native {
            override fun runFinishPart(
                ids: Array<String>,
                current: Array<String>,
                serverCurrent: Array<String>,
                hasTimes: Boolean,
                timesRan: Int,
                part: Int,
            ): ByteArray? = HostEngine.native.runFinishPart(ids, current, serverCurrent, hasTimes, timesRan, part)
                .also { lastFinish = it }
        }
        val engine = CaptureEngine(true, recording, DiskRunner.Direct)
        engine.exact = exact
        if (engineCore) {
            engine.outsideClear()
            engine.outsideSetRunning(false, 1)
            engine.outsideScriptEnd()
            engine.runDiscard()
            engine.clearAccounts()
        }
        val pending = ArrayList<() -> Unit>()
        var now = 1_800_000_100L
        OutsideLogRepository.resetForTest()
        CaptureTracker.restartForTest()
        CaptureTracker.scheduler = object : CaptureScheduler {
            override fun execute(task: () -> Unit) = task()
            override fun schedule(delaySeconds: Long, task: () -> Unit): () -> Unit {
                pending += task
                return { pending.remove(task) }
            }
        }
        CaptureTracker.diskRunner = DiskRunner.Direct
        CaptureTracker.clockSeconds = { now }
        var periods = 0
        CaptureTracker.periodId = { "period-${++periods}" }
        CaptureTracker.parser = RustCaptureParser(true, HostEngine.parserNative)
        CaptureTracker.core = if (engineCore) CaptureTracker.NativeCore(engine) else KotlinCaptureCore()
        CaptureTracker.initAt(File(root, "capture"), File(root, "files")) { 100 }
        CaptureTracker.setRunning(true)
        fun respond(path: String, body: String) =
            CaptureTracker.onGameResponse("$host/$path", body.toByteArray(Charsets.UTF_8), null)
        fun settle() {
            while (pending.isNotEmpty()) pending.removeAt(0)()
        }
        respond("login/top", login())
        settle()
        assertTrue(File(root, "capture/accounts/7001/account-state.json").length() > 4_000_000)
        val stages = Stages()
        captureWriteTimer = CaptureWriteTimer { name, nanos -> stages.details.merge("write $name", nanos, Long::plus) }
        val results = calls.associateWith { ArrayList<Round>() }
        val bare = calls.associateWith { ArrayList<Double>() }
        var timed = true
        fun step(name: String, keep: Boolean, block: () -> Unit) {
            if (!timed) {
                val start = System.nanoTime()
                block()
                if (keep) bare.getValue(name) += (System.nanoTime() - start) / 1e6
                return
            }
            if (engineCore) engine.timer = stages
            stages.take()
            stages.takeDetails()
            val start = System.nanoTime()
            try {
                block()
            } finally {
                engine.timer = null
            }
            val millis = (System.nanoTime() - start) / 1e6
            val round = Round(millis, stages.take(), stages.takeDetails())
            if (keep) results.getValue(name) += round
        }
        var counter = 0L
        for (round in 1..2 * (warmUp + rounds)) {
            timed = round <= warmUp + rounds
            val keep = (round - 1) % (warmUp + rounds) >= warmUp
            val logged = OutsideLogRepository.entries.value.size
            now += 1
            respond("item/use", item(++counter))
            assertTrue(File(root, "capture/accounts/7001/outside-period.json").isFile)
            settle()
            now += 1
            step("outsideScriptStart", keep) { CaptureTracker.outsideScriptStart(true, "KR") }
            assertEquals(logged + 1, OutsideLogRepository.entries.value.size)
            now += 1
            step("startRun", keep) { CaptureTracker.startRun("KR") }
            now += 1
            respond("battle/result", battleResult(++counter))
            now += 1
            step("finishRun", keep) { assertTrue(CaptureTracker.finishRun() != null) }
            settle()
        }
        assertEquals(0, CaptureTracker.droppedCount.value)
        if (engineCore) assertEquals(null, engine.unavailable.value)
        return Pass(results, bare, lastFinish)
    }

    private fun perCall(batches: Int = 40, size: Int = 500, block: () -> Any?): Double {
        var sink = 0
        repeat(5 * size) { sink += block().hashCode() }
        val each = (1..batches).map {
            val start = System.nanoTime()
            repeat(size) { sink += block().hashCode() }
            (System.nanoTime() - start) / 1e6 / size
        }
        assertTrue(sink != Int.MIN_VALUE || each.isNotEmpty())
        return median(each)
    }

    private fun printSplit(pass: String, reply: ByteArray) {
        val json = kotlinx.serialization.json.Json { maxNestingDepth = 401 }
        val spans = ReplySpans.of(reply) ?: error("no spans")
        val scalars = listOf("schema", "failure", "accountId", "hadRun", "unreadable").mapNotNull { spans[it] }
        val gains = spans["gains"] ?: spans["finished"] ?: error("no gains span")
        val part = if ("gains" in spans) FinishPart.Gains else FinishPart.Finished
        val replyAt = object : CaptureEngineNative by HostEngine.native {
            override fun loadLibrary(): String? = null
            override fun runFinishPart(
                ids: Array<String>,
                current: Array<String>,
                serverCurrent: Array<String>,
                hasTimes: Boolean,
                timesRan: Int,
                part: Int,
            ): ByteArray = reply
        }
        val engine = CaptureEngine(true, replyAt, DiskRunner.Direct)
        val view = EngineIndexView(listOf("7001"), listOf("7001"), listOf("KR" to "7001"))
        val rows = linkedMapOf<String, () -> Any?>(
            "replySpans" to { ReplySpans.of(reply) },
            "fiveScalars" to {
                scalars.map { json.parseToJsonElement(String(reply, it.first, it.last - it.first + 1, Charsets.UTF_8)) }
            },
            "gainsBytes" to { GainsBytes(reply, gains.first, gains.last + 1).read() },
            "finishBytes" to { FinishBytes(reply, part).read() },
            "engineDecode" to { engine.runFinish(view, 0, part) },
        )
        for ((name, block) in rows) {
            println(
                "C2-5s-4 PC SPLIT %-12s %-14s bytes=%d per call %.5f ms".format(
                    pass,
                    name,
                    reply.size,
                    perCall(block = block),
                ),
            )
        }
    }

    private fun print(pass: String, results: Map<String, List<Round>>) {
        for ((call, list) in results) {
            println(
                "C2-5s-1 PC SCRIPT %-12s %-20s total median %.4f ms".format(
                    pass,
                    call,
                    median(
                        list.map {
                            it.total
                        },
                    ),
                ),
            )
            val stageNames = list.flatMap { it.stages.keys }.toSortedSet()
            for (name in stageNames) {
                println(
                    "C2-5s-1 PC SCRIPT %-12s %-20s stage %-26s median %.4f ms".format(
                        pass,
                        call,
                        name,
                        median(
                            list.map {
                                (
                                    it.stages[name]
                                        ?: 0L
                                    ) /
                                    1e6
                            },
                        ),
                    ),
                )
            }
            for (name in list.flatMap { it.details.keys }.toSortedSet()) {
                println(
                    "C2-5s-3 PC SCRIPT %-12s %-20s %-34s median %.4f ms".format(
                        pass,
                        call,
                        name,
                        median(list.map { (it.details[name] ?: 0L) / 1e6 }),
                    ),
                )
            }
            val rest = list.map { it.total - it.stages.values.sum() / 1e6 }
            println("C2-5s-1 PC SCRIPT %-12s %-20s kotlin rest median %.4f ms".format(pass, call, median(rest)))
        }
    }

    @Test fun scriptStartAndRunFinishOnBothCoresOnThePc() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        assumeTrue(System.getenv("FGA_C2_SPEED_OUT") != null, "FGA_C2_SPEED_OUT is not set")
        val previousScheduler = CaptureTracker.scheduler
        val previousDisk = CaptureTracker.diskRunner
        val previousClock = CaptureTracker.clockSeconds
        val previousPeriodId = CaptureTracker.periodId
        val previousParser = CaptureTracker.parser
        val previousCore = CaptureTracker.core
        try {
            val order = listOf("kotlin", "exact", "fast", "fast", "exact", "kotlin")
            for ((index, mode) in order.withIndex()) {
                val name = "$mode#${index + 1}"
                val folder = File(directory, name.replace('#', '-'))
                val measured = onePass(mode != "kotlin", mode == "exact", folder)
                print(name, measured.results)
                for ((call, list) in measured.bare) {
                    println("C2-5s-4 PC SCRIPT %-12s %-20s bare median %.4f ms".format(name, call, median(list)))
                }
                if (mode == "fast") printSplit(name, measured.reply ?: error("no runFinishPart reply"))
                folder.deleteRecursively()
            }
            println("C2-5s-1 PC SCRIPT warm-up=$warmUp rounds=$rounds servants=$servants dropRows=$dropRows")
        } finally {
            captureWriteTimer = null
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
