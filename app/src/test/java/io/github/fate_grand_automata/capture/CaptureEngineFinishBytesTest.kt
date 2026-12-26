package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.scripts.capture.BattleGains
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.GainedItem
import io.github.fate_grand_automata.scripts.capture.RunGains
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.random.Random

// #952, docs/qa/capture-c2-speed.md
class CaptureEngineFinishBytesTest {
    @TempDir lateinit var directory: File

    private val json = Json { maxNestingDepth = 401 }

    private val view = EngineIndexView(listOf("70001"), listOf("70001"), listOf("KR" to "70001"))

    private fun key(part: FinishPart) = if (part == FinishPart.Finished) "finished" else "gains"

    private fun describe(finished: EngineFinished, part: FinishPart): String {
        val used = if (part == FinishPart.Finished) finished.finished else finished.gains
        val other = if (part == FinishPart.Finished) finished.gains else finished.finished
        return "${finished.failure}|${finished.accountId}|${finished.hadRun}|$used|$other|${finished.unreadable}"
    }

    private fun reference(reply: ByteArray, part: FinishPart): String = try {
        val root = json.parseToJsonElement(reply.toString(Charsets.UTF_8)).jsonObject
        val schema = (root["schema"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        fun text(name: String): String? = when (val value = root[name]) {
            null, JsonNull -> null
            is JsonPrimitive -> if (value.isString) value.content else error(name)
            else -> error(name)
        }
        fun primitive(name: String) = (root[name] as? JsonPrimitive)?.takeUnless { it.isString } ?: error(name)
        when {
            schema != 1 -> "schema"

            "needsDisk" in root -> "asked"

            else -> {
                val gains = when (val value = root[key(part)]) {
                    null, JsonNull -> null
                    else -> json.decodeFromJsonElement(RunGains.serializer(), value)
                }
                val finished = EngineFinished(
                    text("failure"),
                    text("accountId"),
                    primitive("hadRun").booleanOrNull ?: error("hadRun"),
                    gains.takeIf { part == FinishPart.Finished },
                    gains.takeIf { part == FinishPart.Gains },
                    (primitive("unreadable").longOrNull ?: error("unreadable")).toInt(),
                )
                describe(finished, part)
            }
        }
    } catch (failure: Exception) {
        "error ${failure.javaClass.simpleName}"
    }

    private fun bytesOf(reply: ByteArray, part: FinishPart): String? =
        FinishBytes(reply, part).read()?.let { describe(it, part) }

    private fun engineOn(exact: Boolean, part: FinishPart, reply: ByteArray): String = try {
        val native = FakeEngineNative().apply {
            queue("runFinish", reply)
            queue("runFinishPart", reply)
        }
        val engine = CaptureEngine(true, native, DiskRunner.Direct).also { it.exact = exact }
        val finished = engine.runFinish(view, 3, part)
        val used = if (part == FinishPart.Finished) finished.finished else finished.gains
        "${finished.failure}|${finished.accountId}|${finished.hadRun}|$used|${finished.unreadable}|${native.names()}"
            .replace("runFinishPart", "runFinish")
    } catch (failure: Exception) {
        "${failure.javaClass.simpleName}: ${failure.message}"
    }

    private fun quoted(value: String?): String = value?.let { Json.encodeToString(String.serializer(), it) } ?: "null"

    private fun written(
        part: FinishPart,
        failure: String?,
        accountId: String?,
        hadRun: Boolean,
        gains: RunGains?,
        unreadable: Long,
    ): ByteArray {
        val gainsText = gains?.let { Json.encodeToString(RunGains.serializer(), it) } ?: "null"
        return (
            "{\"schema\":1,\"failure\":${quoted(failure)},\"accountId\":${quoted(accountId)}," +
                "\"hadRun\":$hadRun,\"${key(part)}\":$gainsText,\"unreadable\":$unreadable}"
            ).toByteArray(Charsets.UTF_8)
    }

    private val run = RunGains(
        battles = listOf(
            BattleGains(
                time = 1_800_000_060,
                questId = 94000101,
                items = listOf(GainedItem(2, 6001, 2)),
                qp = 1100,
                masterExp = 150,
                bond = mapOf(100100L to 50L),
                bondMax = setOf(100100L),
            ),
        ),
        items = listOf(GainedItem(2, 6001, 2, 7)),
        qp = 1100,
        masterExp = 150,
        bond = mapOf(100100L to 50L),
        fruitUsed = mapOf(100L to null, 101L to 2L),
        itemsUsed = mapOf(49L to 1L),
        missingBattles = 1,
        storedBattleCount = 2,
        lastQuestId = 94000101,
        startHoldings = mapOf(6001L to 5L),
    )

    private val canonical: List<Triple<String, FinishPart, ByteArray>> by lazy {
        val out = ArrayList<Triple<String, FinishPart, ByteArray>>()
        for (part in FinishPart.entries) {
            fun add(name: String, reply: ByteArray) = out.add(Triple("$name ${key(part)}", part, reply))
            add("run with times", written(part, null, "70001", true, run, 0))
            add("run of nothing", written(part, null, "70001", true, RunGains(), 0))
            add("run without times", written(part, null, "70001", true, null, 0))
            add("no run", written(part, null, null, false, null, 0))
            add("account with a delete byte", written(part, null, "70001\u007f", true, run, 0))
            add("account with a slash", written(part, null, "70/01", true, run, 0))
            for (failure in listOf("tooLarge", "outOfMemory", "malformed")) {
                add("failure $failure", written(part, failure, "70001", true, null, 0))
                add("failure $failure before a run", written(part, failure, "70001", false, null, 0))
            }
            for (unreadable in listOf(1L, 2L, 7L, Int.MAX_VALUE.toLong(), Int.MAX_VALUE + 1L, Long.MAX_VALUE)) {
                add("unreadable $unreadable", written(part, null, "70001", true, run, unreadable))
                add("unreadable $unreadable no run", written(part, null, null, false, null, unreadable))
            }
        }
        out
    }

    private val escaped: List<Triple<String, FinishPart, ByteArray>> by lazy {
        val texts = listOf("a\"b", "a\\b", "\u0001", "\n", "한", "\ud83d\ude00", "é70001")
        FinishPart.entries.flatMap { part ->
            texts.flatMap { text ->
                listOf(
                    Triple("account $text", part, written(part, null, text, true, run, 0)),
                    Triple("failure $text", part, written(part, text, "70001", true, null, 0)),
                )
            }
        }
    }

    @Test fun everyRunFinishShapeTheEngineWritesReadsFromTheBytesAsTheTreeReadsIt() {
        for ((name, part, reply) in canonical) {
            val read = bytesOf(reply, part)
            assertNotNull(read, name)
            assertEquals(reference(reply, part), read, name)
            assertEquals(engineOn(true, part, reply), engineOn(false, part, reply), name)
        }
    }

    @Test fun theEngineFixturesForThePartReadFromTheBytesAsTheTreeReadsThem() {
        var read = 0
        for ((name, reply) in EngineReplies.all) {
            for (part in FinishPart.entries) {
                val bytes = bytesOf(reply, part) ?: continue
                read++
                assertEquals(reference(reply, part), bytes, "$name $part")
            }
        }
        assertNotNull(bytesOf(EngineReplies["runFinishPart.finished"], FinishPart.Finished))
        assertNotNull(bytesOf(EngineReplies["runFinishPart.gains"], FinishPart.Gains))
        assertEquals(2, read)
    }

    @Test fun aStringWithAnEscapeOrABeyondAsciiByteIsLeftToTheTreeAndReadsTheSame() {
        for ((name, part, reply) in escaped) {
            assertNull(bytesOf(reply, part), name)
            assertNotEquals("error", reference(reply, part).substringBefore(' '), name)
            assertEquals(engineOn(true, part, reply), engineOn(false, part, reply), name)
        }
    }

    @Test fun aReplyOffTheEngineLayoutIsLeftToTheTreeAndReadsTheSame() {
        val gainsReply = written(FinishPart.Gains, null, "70001", true, run, 1).toString(Charsets.UTF_8)
        val variants = listOf(
            gainsReply.replaceFirst("{", "{ "),
            "$gainsReply ",
            gainsReply.replace(":1}", ":01}"),
            gainsReply.replace(":1}", ":\"1\"}"),
            gainsReply.replace(":1}", ":1.0}"),
            gainsReply.replace(":1}", ":-}"),
            gainsReply.replace(":1}", ":9223372036854775808}"),
            gainsReply.replace(":1}", ":null}"),
            gainsReply.replace(",\"unreadable\":1}", "}"),
            gainsReply.replace(",\"unreadable\":1}", ",\"unreadable\":1,\"unreadable\":2}"),
            gainsReply.replace(",\"unreadable\":1}", ",\"unreadable\":1,\"extra\":2}"),
            gainsReply.replace("\"schema\":1", "\"schema\":2"),
            gainsReply.replace("\"schema\":1", "\"schema\":\"1\""),
            gainsReply.replace("\"hadRun\":true", "\"hadRun\":\"true\""),
            gainsReply.replace("\"hadRun\":true", "\"hadRun\":null"),
            gainsReply.replace("\"failure\":null", "\"failure\":1"),
            gainsReply.replace("\"accountId\":\"70001\"", "\"accountId\":70001"),
            gainsReply.replace("\"failure\":null,\"accountId\":\"70001\"", "\"accountId\":\"70001\",\"failure\":null"),
            gainsReply.replace("\"gains\":{", "\"gains\":{\"unknownField\":1,"),
            gainsReply.replace("\"gains\":{", "\"gains\" : {"),
            gainsReply.replace("\"gains\":", "\"finished\":null,\"gains\":"),
            gainsReply.dropLast(1),
            gainsReply.replace("\"unreadable\"", "\"unreadable \""),
        )
        for (variant in variants) {
            assertNotEquals(gainsReply, variant)
            val reply = variant.toByteArray(Charsets.UTF_8)
            assertNull(bytesOf(reply, FinishPart.Gains), variant)
            assertEquals(
                engineOn(true, FinishPart.Gains, reply),
                engineOn(false, FinishPart.Gains, reply),
                variant,
            )
        }
    }

    @Test fun eachPartReaderTakesOnlyItsOwnKey() {
        for ((name, part, reply) in canonical) {
            val other = if (part == FinishPart.Finished) FinishPart.Gains else FinishPart.Finished
            assertNull(bytesOf(reply, other), name)
        }
        assertNull(bytesOf(EngineReplies["runFinish.gains"], FinishPart.Gains))
        assertNull(bytesOf(EngineReplies["runFinish.none"], FinishPart.Finished))
        assertNull(bytesOf(EngineReplies["runStart.needsDisk"], FinishPart.Gains))
    }

    private fun Random.long(): Long = when (nextInt(6)) {
        0 -> 0L
        1 -> nextLong(-3, 4)
        2 -> Long.MAX_VALUE
        3 -> Long.MIN_VALUE
        else -> nextLong()
    }

    private fun Random.int(): Int = when (nextInt(4)) {
        0 -> 0
        1 -> Int.MAX_VALUE
        2 -> Int.MIN_VALUE
        else -> nextInt()
    }

    private fun Random.item() = GainedItem(int(), long(), long(), if (nextBoolean()) long() else null)

    private fun <T> Random.some(max: Int, make: () -> T): List<T> = List(nextInt(max + 1)) { make() }

    private fun Random.gains(): RunGains = RunGains(
        battles = some(3) {
            BattleGains(
                time = long(),
                questId = if (nextBoolean()) long() else null,
                items = some(3) { item() },
                qp = if (nextBoolean()) long() else null,
                masterExp = if (nextBoolean()) long() else null,
                bond = some(3) { long() to long() }.toMap(),
                bondMax = some(3) { long() }.toSet(),
            )
        },
        items = some(4) { item() },
        qp = if (nextBoolean()) long() else null,
        masterExp = if (nextBoolean()) long() else null,
        bond = some(3) { long() to long() }.toMap(),
        bondMax = some(3) { long() }.toSet(),
        fruitUsed = some(3) { long() to if (nextBoolean()) long() else null }.toMap(),
        itemsUsed = some(3) { long() to long() }.toMap(),
        missingBattles = int(),
        storedBattleCount = int(),
        lastQuestId = if (nextBoolean()) long() else null,
        startHoldings = if (nextBoolean()) some(3) { long() to long() }.toMap() else null,
    )

    private val alphabet =
        listOf("7", "0", "a", "Z", "-", "_", "\"", "\\", "\u0000", "\u001f", "\n", "한", "\ud83d\ude00")

    private fun Random.text(): String? =
        if (nextInt(3) == 0) null else List(nextInt(6)) { alphabet[nextInt(alphabet.size)] }.joinToString("")

    @Test fun randomRepliesReadTheSameOnTheBytesTheTreeAndBothEnginePaths() {
        val random = Random(952_4)
        var read = 0
        repeat(3_000) { round ->
            val part = if (random.nextBoolean()) FinishPart.Finished else FinishPart.Gains
            val reply = written(
                part,
                random.text(),
                random.text(),
                random.nextBoolean(),
                if (random.nextInt(4) == 0) null else random.gains(),
                if (random.nextBoolean()) random.nextLong(0, 4) else random.nextLong(0, Long.MAX_VALUE),
            )
            val bytes = bytesOf(reply, part)
            if (bytes != null) {
                read++
                assertEquals(reference(reply, part), bytes, "round $round")
            }
            assertEquals(engineOn(true, part, reply), engineOn(false, part, reply), "round $round")
        }
        assertTrue(read > 500, "read=$read")
    }

    @Test fun singleByteChangesToARunFinishReplyReadTheSameOnTheBytesAndTheTree() {
        val bytes = listOf(
            '"', '\\', '{', '}', '[', ']', ',', ':', ' ', 'n', 'u', 'l', 't', 'f', '0', '1', '9', '-', '.', 'e',
        ).map { it.code.toByte() } + listOf(0x1f, 0x7f, 0xc3.toByte(), 0xed.toByte(), 0xff.toByte())
        val random = Random(952_44)
        val bases = canonical.filter { (name) -> "run with times" in name || "no run" in name }
        var read = 0
        var changed = 0
        repeat(20_000) { round ->
            val (name, part, base) = bases[random.nextInt(bases.size)]
            val mutated = base.toMutableList()
            val at = random.nextInt(mutated.size)
            val byte = bytes[random.nextInt(bytes.size)]
            when (random.nextInt(3)) {
                0 -> mutated[at] = byte
                1 -> mutated.add(at, byte)
                else -> mutated.removeAt(at)
            }
            val reply = mutated.toByteArray()
            if (!reply.contentEquals(base)) changed++
            val got = bytesOf(reply, part) ?: return@repeat
            read++
            assertEquals(reference(reply, part), got, "round $round $name: ${reply.toString(Charsets.UTF_8)}")
        }
        assertTrue(read > 100 && changed > 19_000, "read=$read changed=$changed")
    }

    @Test fun theExactSwitchReadsTheFullReplyAndNeverThePartBytes() {
        val seen = ArrayList<String>()
        val timer = object : EngineTimer {
            override fun call(name: String, jniNanos: Long, decodeNanos: Long) {}
            override fun diskWait(name: String, waitNanos: Long) {}
            override fun read(path: String) {
                seen += path
            }
        }
        for (part in FinishPart.entries) {
            for (exact in listOf(false, true)) {
                val native = FakeEngineNative()
                val engine = CaptureEngine(true, native, DiskRunner.Direct).also {
                    it.exact = exact
                    it.timer = timer
                }
                engine.runFinish(view, 3, part)
                assertEquals(listOf(if (exact) "runFinish" else "runFinishPart"), native.names(), "$part $exact")
            }
        }
        assertEquals(listOf("finishBytes", "finishFull", "finishBytes", "finishFull"), seen)
    }

    private val host = "https://${CaptureNames.GAME_HOST}"

    private fun login() =
        """{"response":[{"nid":"login","resCode":"00","success":{"addFriendPoint":0}}],"cache":{"replaced":{""" +
            """"userGame":[{"userId":"7001","name":"Probe","exp":100,"qp":1000,"freeStone":3,"actMax":140,""" +
            """"actRecoverAt":1800000000}],""" +
            """"tblUserGame":[{"userId":"7001","friendPoint":5000,"createdAt":5,"flag":0}],""" +
            """"userItem":[{"userId":"7001","itemId":100,"num":10}],"userSvt":[""" +
            (1..40).joinToString(",") {
                """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it},"lv":${it % 120},"exp":${it * 37},""" +
                    """"limitCount":4,"skillLv1":10,"skillLv2":9,"skillLv3":8,"treasureDeviceLv1":1,""" +
                    """"hp":${1000 + it},"atk":${900 + it},"createdAt":1700000000}"""
            } +
            """]},"serverTime":1800000000}}"""

    private fun battleResult(random: Random, at: Long): String {
        val drops = List(random.nextInt(0, 12)) { 6500 + random.nextInt(0, 40) }.distinct()
        val qp = random.nextLong(0, 5_000_000_000L)
        return """{"response":[{"nid":"battle_result","resCode":"00","success":{"battleResult":1,""" +
            """"phaseClearQp":${random.nextInt(0, 100_000)},"firstClearRewardQp":0,"resultDropInfos":[""" +
            drops.joinToString(",") {
                """{"type":1,"objectId":$it,"num":${random.nextInt(1, 4)},"limitCount":0,"lv":0,"rarity":0,""" +
                    """"isRare":false,"originalNum":1}"""
            } +
            """],"oldUserGame":[{"userId":"7001","name":"Probe","lv":150,"exp":1000000,"qp":1000,""" +
            """"actMax":140,"actRecoverAt":1800000000}],"oldUserSvtCollection":[""" +
            (1..3).joinToString(",") {
                """{"userId":"7001","svtId":${100100 + it},"friendship":${random.nextInt(0, 9_000_000)},""" +
                    """"friendshipRank":5,"status":1}"""
            } +
            """],"oldUserSvt":[""" +
            (1..3).joinToString(",") {
                """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it},"lv":90,"exp":1,"limitCount":4}"""
            } +
            """],"myDeck":{"svts":[""" +
            (1..3).joinToString(",") {
                """{"id":$it,"userSvtId":${5000 + it},"userSvtEquipIds":[${9000 + it}],"isFollowerSvt":false,""" +
                    """"npcFollowerSvtId":0}"""
            } +
            """]}}}],"cache":{"updated":{"userItem":[""" +
            drops.joinToString(",") { """{"userId":"7001","itemId":$it,"num":${random.nextInt(0, 1_000_000)}}""" } +
            """],"userQuest":[{"userId":"7001","questId":${94000001 + random.nextInt(0, 3)},"questPhase":1,""" +
            """"clearNum":10,"challengeNum":10,"isEternalOpen":false,"keyCountRemain":0}],""" +
            """"userGame":[{"userId":"7001","name":"Probe","lv":150,"exp":${random.nextLong(0, 1_000_000_000)},""" +
            """"qp":$qp,"actMax":140,"actRecoverAt":1800000300}]},"serverTime":$at}}"""
    }

    private fun entry(times: Int) = BattleLogEntry(
        "entry", 1_800_000_000_000L, "config", "reason", "reason", times, null,
        0, 0, 0, 0, 0, 0L, 0L, 0, 0.0, 0,
    )

    @Test fun everyRunFinishReplyTheRealEngineWritesReadsFromTheBytesAsTheTreeReadsIt() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val replies = ArrayList<Pair<FinishPart, ByteArray>>()
        val recording = object : CaptureEngineNative by HostEngine.native {
            override fun runFinishPart(
                ids: Array<String>,
                current: Array<String>,
                serverCurrent: Array<String>,
                hasTimes: Boolean,
                timesRan: Int,
                part: Int,
            ): ByteArray? = HostEngine.native.runFinishPart(ids, current, serverCurrent, hasTimes, timesRan, part)
                ?.also { replies += (if (part == 0) FinishPart.Finished else FinishPart.Gains) to it }
        }
        val engine = CaptureEngine(true, recording, DiskRunner.Direct)
        val previousScheduler = CaptureTracker.scheduler
        val previousDisk = CaptureTracker.diskRunner
        val previousClock = CaptureTracker.clockSeconds
        val previousParser = CaptureTracker.parser
        val previousCore = CaptureTracker.core
        try {
            engine.outsideClear()
            engine.outsideSetRunning(false, 1)
            engine.outsideScriptEnd()
            engine.runDiscard()
            engine.clearAccounts()
            var now = 1_800_000_100L
            OutsideLogRepository.resetForTest()
            CaptureTracker.restartForTest()
            CaptureTracker.scheduler = object : CaptureScheduler {
                override fun execute(task: () -> Unit) = task()
                override fun schedule(delaySeconds: Long, task: () -> Unit): () -> Unit = {}
            }
            CaptureTracker.diskRunner = DiskRunner.Direct
            CaptureTracker.clockSeconds = { now }
            CaptureTracker.parser = RustCaptureParser(true, HostEngine.parserNative)
            CaptureTracker.core = CaptureTracker.NativeCore(engine)
            CaptureTracker.initAt(File(directory, "capture"), File(directory, "files")) { 100 }
            CaptureTracker.setRunning(true)
            fun respond(path: String, body: String) =
                CaptureTracker.onGameResponse("$host/$path", body.toByteArray(Charsets.UTF_8), null)
            respond("login/top", login())
            val random = Random(952_444)
            var withGains = 0
            repeat(120) { round ->
                now += 1
                if (round % 7 != 3) CaptureTracker.startRun("KR")
                repeat(random.nextInt(0, 4)) {
                    now += 1
                    respond("battle/result", battleResult(random, now))
                }
                now += 1
                if (random.nextBoolean()) {
                    CaptureTracker.finishRun()
                } else {
                    if (CaptureTracker.finishRun(entry(random.nextInt(0, 6))).gains != null) withGains++
                }
            }
            assertEquals(null, engine.unavailable.value)
            assertTrue(replies.size >= 120, "replies=${replies.size}")
            assertTrue(withGains > 10, "withGains=$withGains")
            val shapes = HashSet<String>()
            for ((index, pair) in replies.withIndex()) {
                val (part, reply) = pair
                val text = reply.toString(Charsets.UTF_8)
                val bytes = bytesOf(reply, part)
                assertNotNull(bytes, "reply $index: $text")
                assertEquals(reference(reply, part), bytes, "reply $index: $text")
                shapes += "$part ${"\"hadRun\":true" in text} ${"\":null,\"unreadable\"" in text}"
            }
            assertTrue(shapes.size >= 4, "shapes=$shapes")
        } finally {
            OutsideLogRepository.resetForTest()
            CaptureTracker.restartForTest()
            CaptureTracker.scheduler = previousScheduler
            CaptureTracker.diskRunner = previousDisk
            CaptureTracker.clockSeconds = previousClock
            CaptureTracker.parser = previousParser
            CaptureTracker.core = previousCore
        }
    }
}
