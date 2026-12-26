package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.scripts.capture.OutsidePeriod
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertFailsWith

// #952, docs/qa/capture-c2-speed.md
class CaptureEngineFastReplyTest {
    @TempDir lateinit var directory: File

    private val view = EngineIndexView(listOf("70001"), listOf("70001"), listOf("KR" to "70001"))

    private fun engine(exact: Boolean, vararg replies: Pair<String, ByteArray>): Pair<FakeEngineNative, CaptureEngine> {
        val native = FakeEngineNative()
        replies.forEach { (method, reply) ->
            native.queue(method, reply)
            if (method == "runFinish") native.queue("runFinishPart", reply)
        }
        return native to CaptureEngine(true, native, DiskRunner.Direct).also { it.exact = exact }
    }

    private fun describe(outcome: EngineOutcome): String = buildString {
        append("failure=${outcome.failure} used=${outcome.periodIdUsed} effects=[")
        for (effect in outcome.effects) {
            when (effect) {
                is EngineEffect.Save -> append("save ${effect.account} ${effect.unlessStateFile};")
                is EngineEffect.Write -> append("write ${effect.account};")
                is EngineEffect.Delete -> append("delete ${effect.account};")
                is EngineEffect.HandOver -> append("handOver ${entry(effect.entry)};")
                is EngineEffect.Publish -> append("publish ${effect.entries.map(::entry)};")
            }
        }
        append("] restores=${outcome.restores.size} warnings=${outcome.warnings}")
    }

    private fun entry(entry: EngineEntry) =
        "${entry.id} ${entry.accountId} ${entry.startedAt} ${entry.endedAt} ${entry.period}"

    private fun outcomeOn(exact: Boolean, reply: ByteArray): String = try {
        describe(engine(exact, "outsideClear" to reply).second.outsideClear())
    } catch (failure: Exception) {
        "${failure.javaClass.simpleName}: ${failure.message}"
    }

    private fun finishOn(exact: Boolean, part: FinishPart, reply: ByteArray): String = try {
        val (native, engine) = engine(exact, "runFinish" to reply)
        val finished = engine.runFinish(view, 3, part)
        val finishedPart = finished.finished.takeIf { part == FinishPart.Finished }
        val gainsPart = finished.gains.takeIf { part == FinishPart.Gains }
        val names = native.names().map { if (it == "runFinishPart") "runFinish" else it }
        "${finished.failure} ${finished.accountId} ${finished.hadRun} $finishedPart $gainsPart ${finished.unreadable} $names"
    } catch (failure: Exception) {
        "${failure.javaClass.simpleName}: ${failure.message}"
    }

    @Test fun everyEngineReplyReadsAsTheSameOutcomeOnBothPaths() {
        for ((name, reply) in EngineReplies.all) {
            assertEquals(outcomeOn(true, reply), outcomeOn(false, reply), name)
        }
    }

    @Test fun everyEngineReplyReadsAsTheSameRunFinishOnBothPathsForTheUsedPart() {
        for ((name, reply) in EngineReplies.all) {
            for (part in FinishPart.entries) {
                assertEquals(finishOn(true, part, reply), finishOn(false, part, reply), "$name $part")
            }
        }
    }

    @Test fun aReplyOffTheEngineLayoutReadsOnTheFastPathAsTheFullDecoderReadsIt() {
        val head = "{\"schema\":1,\"failure\":null,\"accountId\":\"1\",\"hadRun\":true,"
        val replies = listOf(
            "{\"schema\":1,\"needsDisk\":[}",
            "{\"schema\":1,\"needsDisk\":\"state\",\"id\":BROKEN}",
            "$head\"gains\":{},\"unreadable\":0,\"extra\":[}",
            "{\"schema\":1,\"failure\":[},\"failure\":null,\"accountId\":\"1\",\"hadRun\":true,\"gains\":{},\"unreadable\":0}",
            "$head\"finished\":{},\"gains\":\"BROKEN\",\"unreadable\":0}",
            "$head\"gains\":{},\"finished\":\"BROKEN\",\"unreadable\":0}",
            "$head\"finished\":{},\"gains\":{\"qp\":[}},\"unreadable\":0}",
        )
        for (text in replies) {
            val reply = text.toByteArray()
            for (part in FinishPart.entries) {
                val exact = finishOn(true, part, reply)
                assertEquals(exact, finishOn(false, part, reply), "$text $part")
            }
        }
    }

    @Test fun theFastPathLeavesThePartTheCallerDoesNotUseEmpty() {
        val (_, engine) = engine(false)
        assertNull(engine.runFinish(view, 3, FinishPart.Finished).gains)
        assertNull(engine.runFinish(view, 3, FinishPart.Gains).finished)
    }

    private fun spanText(reply: ByteArray, span: IntRange) =
        String(reply, span.first, span.last - span.first + 1, Charsets.UTF_8)

    @Test fun theSpansOfEveryEngineReplyHoldTheSameValuesAsItsTree() {
        for ((name, reply) in EngineReplies.all) {
            val tree = runCatching { Json.parseToJsonElement(reply.toString(Charsets.UTF_8)).jsonObject }.getOrNull()
            if (tree == null) {
                assertNull(ReplySpans.of(reply), name)
                continue
            }
            val spans = ReplySpans.of(reply) ?: error("no spans for $name")
            assertEquals(tree.keys, spans.keys, name)
            for ((key, span) in spans) {
                assertEquals(
                    tree[key],
                    Json.parseToJsonElement(spanText(reply, span)),
                    "$name $key",
                )
            }
        }
    }

    @Test fun spansStepOverBracketsAndQuotesInsideStrings() {
        val reply = """{ "a" : "x}]\"{[" , "b":{"c":["}",{"d":"\\\\"}]}, "e" : -12 ,"f":null,"g":[]}  """.toByteArray()
        val tree = Json.parseToJsonElement(reply.toString(Charsets.UTF_8)).jsonObject
        val spans = ReplySpans.of(reply)!!
        assertEquals(tree.keys, spans.keys)
        for ((key, span) in spans) assertEquals(tree[key], Json.parseToJsonElement(spanText(reply, span)), key)
        assertEquals(emptyMap<String, IntRange>(), ReplySpans.of("{ }".toByteArray()))
    }

    @Test fun aReplyTheScannerCannotFollowHasNoSpans() {
        val malformed = listOf(
            " {}", "{\"a\":1", "{\"a\" 1}", "{\"a\":1,}", "{\"a\":}", "{\"a\":1}x", "{\"a\\u0062\":1}",
            "{\"a\":\"open}", "{\"a\":[1}", "[1]", "",
        )
        for (bad in malformed) {
            assertNull(ReplySpans.of(bad.toByteArray()), bad)
        }
    }

    @Test fun theFinishedAndTheGainsOfTheFixtureDiffer() {
        val (_, engine) = engine(true)
        val both = engine.runFinish(view, 3, null)
        assertNotEquals(both.finished, both.gains)
    }

    @Test fun aRunFinishThatNeedsTheDiskLoadsAndAsksAgainOnTheFastPath() {
        val asked = EngineReplies["runStart.needsDisk"]
        val native = FakeEngineNative().apply { queue("runFinishPart", asked) }
        val engine = CaptureEngine(true, native, DiskRunner.Direct)
        val finished = engine.runFinish(view, 3, FinishPart.Gains)
        assertEquals(listOf("runFinishPart", "load", "runFinishPart"), native.names())
        assertEquals(1100L, finished.gains!!.qp)
        val bounded = FakeEngineNative().apply { queue("runFinishPart", asked, asked, asked) }
        val boundedEngine = CaptureEngine(true, bounded, DiskRunner.Direct)
        assertFailsWith<RustCaptureFailure> { boundedEngine.runFinish(view, 3, FinishPart.Gains) }
        assertEquals(listOf("runFinishPart", "load", "runFinishPart", "load", "runFinishPart"), bounded.names())
    }

    @Test fun theFastPathAsksTheEngineForThePartAndTheExactPathForAllFour() {
        for (part in FinishPart.entries) {
            val fast = FakeEngineNative()
            CaptureEngine(true, fast, DiskRunner.Direct).runFinish(view, 3, part)
            assertEquals(listOf("runFinishPart"), fast.names(), "$part")
            assertEquals(part.code, fast.calls.single().args.last(), "$part")
            val exact = FakeEngineNative()
            CaptureEngine(true, exact, DiskRunner.Direct).also { it.exact = true }.runFinish(view, 3, part)
            assertEquals(listOf("runFinish"), exact.names(), "$part")
        }
        val whole = FakeEngineNative()
        CaptureEngine(true, whole, DiskRunner.Direct).runFinish(view, 3, null)
        assertEquals(listOf("runFinish"), whole.names())
    }

    @Test fun thePartReplyOfTheEngineReadsAsTheSameRunAsItsFullReplyOnTheExactPath() {
        for (part in FinishPart.entries) {
            val exact = engine(true).second.runFinish(view, 3, part)
            val fast = engine(false).second.runFinish(view, 3, part)
            assertEquals(exact.failure, fast.failure, "$part")
            assertEquals(exact.accountId, fast.accountId, "$part")
            assertEquals(exact.hadRun, fast.hadRun, "$part")
            assertEquals(exact.unreadable, fast.unreadable, "$part")
            when (part) {
                FinishPart.Finished -> assertEquals(exact.finished, fast.finished)
                FinishPart.Gains -> assertEquals(exact.gains, fast.gains)
            }
        }
    }

    @Test fun anUnknownKeyInsideTheAskedPartFailsOnBothPaths() {
        for ((part, key) in listOf(FinishPart.Finished to "finished", FinishPart.Gains to "gains")) {
            val reply = EngineReplies["runFinish.gains"].toString(Charsets.UTF_8)
                .replace("\"$key\":{", "\"$key\":{\"unknownField\":1,").toByteArray(Charsets.UTF_8)
            for (exact in listOf(true, false)) {
                assertFailsWith<SerializationException>("$part $exact") {
                    engine(exact, "runFinish" to reply).second.runFinish(view, 3, part)
                }
            }
        }
    }

    @Test fun aNullHandOverBesideAPublishListFailsLikeTheExactPath() {
        val reply = (
            """{"schema":1,"failure":null,"periodIdUsed":false,"effects":[{"handOver":null,""" +
                """"publish":[]}]}"""
            ).toByteArray()
        assertEquals("RustCaptureFailure: the capture engine's reply has a bad entry", outcomeOn(true, reply))
        assertEquals(outcomeOn(true, reply), outcomeOn(false, reply))
    }

    @Test fun aNullOrMissingPeriodFailsLikeTheExactPath() {
        for (period in listOf(",\"period\":null", "")) {
            val reply = (
                """{"schema":1,"failure":null,"periodIdUsed":false,"effects":[{"publish":[""" +
                    """{"id":"p","accountId":"70001","startedAt":1,"endedAt":2$period}]}]}"""
                ).toByteArray()
            val exact = outcomeOn(true, reply)
            assertEquals(false, exact.startsWith("failure="), exact)
            assertEquals(exact, outcomeOn(false, reply), period)
        }
    }

    @Test fun anEffectWithAnUnknownKeyOrAnEmptyEffectReadsLikeTheExactPath() {
        for (effect in listOf(
            """{"save":"70001","unlessStateFile":true,"extra":1}""",
            "{}",
            """{"write":null}""",
            """{"publish":null}""",
        )) {
            val reply = """{"schema":1,"failure":null,"periodIdUsed":false,"effects":[$effect]}""".toByteArray()
            assertEquals(outcomeOn(true, reply), outcomeOn(false, reply), effect)
        }
    }

    private fun battleEntry(times: Int) = BattleLogEntry(
        "entry", 1_800_000_000_000L, "config", "reason", "reason", times, null,
        0, 0, 0, 0, 0, 0L, 0L, 0, 0.0, 0,
    )

    private val previousCore = CaptureTracker.core
    private val previousDisk = CaptureTracker.diskRunner
    private val previousScheduler = CaptureTracker.scheduler
    private var trackerSet = false

    @AfterEach fun restoreTracker() {
        if (!trackerSet) return
        CaptureTracker.restartForTest()
        CaptureTracker.core = previousCore
        CaptureTracker.diskRunner = previousDisk
        CaptureTracker.scheduler = previousScheduler
        OutsideLogRepository.resetForTest()
    }

    private fun trackerOn(exact: Boolean): CaptureEngine = trackerWith(exact).second

    private fun trackerWith(exact: Boolean): Pair<FakeEngineNative, CaptureEngine> {
        trackerSet = true
        val (native, engine) = engine(exact)
        OutsideLogRepository.resetForTest()
        CaptureTracker.restartForTest()
        CaptureTracker.diskRunner = DiskRunner.Direct
        CaptureTracker.scheduler = object : CaptureScheduler {
            override fun execute(task: () -> Unit) = task()
            override fun schedule(delaySeconds: Long, task: () -> Unit): () -> Unit = {}
        }
        CaptureTracker.core = CaptureTracker.NativeCore(engine)
        CaptureTracker.initAt(directory, directory) { 100 }
        return native to engine
    }

    @Test fun theTrackerTakesTheFinishedRunWithoutAnEntryAndTheGainsWithOne() {
        val expected = engine(true).second.runFinish(view, 3, null)
        for (exact in listOf(false, true)) {
            trackerOn(exact)
            assertEquals(expected.finished, CaptureTracker.finishRun(), "exact=$exact")
            assertEquals(expected.gains, CaptureTracker.finishRun(battleEntry(3)).gains, "exact=$exact")
        }
    }

    @Test fun aScriptStartReadsTheOpenPeriodsOnlyOnTheExactPath() {
        for (exact in listOf(false, true)) {
            val (native, _) = trackerWith(exact)
            native.calls.clear()
            CaptureTracker.outsideScriptStart(true, "KR")
            val expected = if (exact) listOf("outsideAccounts", "outsideScriptStart") else listOf("outsideScriptStart")
            assertEquals(expected, native.names().filter { it.startsWith("outside") }, "exact=$exact")
            restoreTracker()
        }
    }

    @Test fun theServersOfTheIndexGoInOneCallOnlyWithinTheEngineListBounds() {
        fun accounts(count: Int, length: Int = 5) = (1..count).associate { it.toString().padStart(length, '0') to "KR" }
        assertTrue(CaptureEngine.fitsList(emptyMap()))
        assertTrue(CaptureEngine.fitsList(accounts(2048)))
        assertFalse(CaptureEngine.fitsList(accounts(2049)))
        assertTrue(CaptureEngine.fitsList(mapOf("7".repeat(65536) to "KR")))
        assertFalse(CaptureEngine.fitsList(mapOf("7".repeat(65537) to "KR")))
        assertTrue(CaptureEngine.fitsList(accounts(4, 65534)))
        assertFalse(CaptureEngine.fitsList(accounts(5, 65534)))
    }

    @Test fun aListWithAnUnpairedSurrogateIsLeftToTheOpenPeriodsLikeTheEngineRefusesIt() {
        assertTrue(CaptureEngine.fitsList(mapOf("70001" to "KR", "\ud83d\ude00" to "J\ud83d\ude00P")))
        for (bad in listOf("\ud800", "\udc00", "a\ud800b", "\udc00\ud800", "\ud83d")) {
            assertFalse(CaptureEngine.fitsList(mapOf("70001" to "KR", bad to "KR")), "account ${bad.map { it.code }}")
            assertFalse(CaptureEngine.fitsList(mapOf("70001" to "KR", "80001" to bad)), "server ${bad.map { it.code }}")
        }
    }

    @Test fun theListBoundsAreTheOnesTheEngineChecks() {
        val source = File(System.getProperty("fga.captureC2Engine"), "../../../../fga-ffi/src/capture_engine_jni.rs")
            .readText()
        assertTrue("pub const MAX_LIST: usize = ${CaptureEngine.MAX_LIST};" in source)
        assertTrue("pub const MAX_LIST_UNITS: usize = 1 << 18;" in source)
        assertEquals(1 shl 18, CaptureEngine.MAX_LIST_UNITS)
        assertTrue("pub const MAX_TEXT_UNITS: usize = MAX_TEXT_BYTES;" in source)
        val text = File(System.getProperty("fga.captureC2Engine"), "../../../../fga-ffi/src/capture_jni.rs").readText()
        assertTrue("pub const MAX_TEXT_BYTES: usize = 64 * 1024;" in text)
        assertEquals(64 * 1024, CaptureEngine.MAX_TEXT_UNITS)
    }

    private val periodJson = Json { maxNestingDepth = 401 }

    private fun bytesOf(reply: ByteArray): EngineOutcome? =
        OutcomeBytes(reply) { periodJson.decodeFromString(OutsidePeriod.serializer(), it) }.read()

    @Test fun theByteReaderReadsEveryOutcomeTheEngineWritesAsTheExactPathDoes() {
        var read = 0
        var handOvers = 0
        var entries = 0
        for ((name, reply) in EngineReplies.all) {
            val outcome = bytesOf(reply) ?: continue
            read++
            assertEquals(outcomeOn(true, reply), describe(outcome), name)
            handOvers += outcome.effects.count { it is EngineEffect.HandOver }
            entries += outcome.effects.filterIsInstance<EngineEffect.Publish>().sumOf { it.entries.size }
        }
        val outcomes = EngineReplies.all.filterValues {
            val text = it.toString(Charsets.UTF_8)
            "\"effects\":" in text && "\"restores\":" !in text
        }
        assertEquals(outcomes.size, read)
        assertTrue(handOvers > 0 && entries > 0, "handOvers=$handOvers entries=$entries")
    }

    @Test fun aReplyOffTheEngineLayoutIsLeftToTheOtherReadersAndReadsLikeTheExactPath() {
        val (name, base) = EngineReplies.all.entries.first { (_, reply) ->
            bytesOf(reply)?.effects?.any { it is EngineEffect.HandOver } == true
        }
        val text = base.toString(Charsets.UTF_8)
        val entryId = Regex("\"handOver\":\\{\"id\":\"([^\"]+)\"").find(text)!!.groupValues[1]
        val started = Regex("\"startedAt\":(-?[0-9]+)").find(text)!!.groupValues[1]
        val variants = listOf(
            text.replaceFirst("{", "{ "),
            "$text ",
            text.replaceFirst("\"id\":\"$entryId\"", "\"id\":\"$entryId\\u0041\""),
            text.replaceFirst("\"id\":\"$entryId\"", "\"id\":\"$entryId\\\"\""),
            text.replaceFirst("\"id\":\"$entryId\"", "\"id\":\"${entryId}한\""),
            text.replaceFirst("\"startedAt\":$started", "\"startedAt\":0$started"),
            text.replaceFirst("\"startedAt\":$started", "\"startedAt\":\"$started\""),
            text.replaceFirst("\"startedAt\":$started", "\"startedAt\":$started.0"),
            text.replaceFirst("\"startedAt\":$started", "\"startedAt\":99999999999999999999"),
            text.replaceFirst("\"schema\":1", "\"schema\":2"),
            text.replaceFirst("\"failure\":null", "\"failure\":1"),
            text.replaceFirst("\"periodIdUsed\":", "\"extra\":1,\"periodIdUsed\":"),
            text.replaceFirst("{\"handOver\":", "{\"extra\":1,\"handOver\":"),
            text.replaceFirst(",\"period\":{", ",\"period\":{\"unknown\":1,"),
            text.replaceFirst(",\"period\":", ",\"other\":1,\"period\":"),
        )
        for (variant in variants) {
            assertNotEquals(text, variant)
            val reply = variant.toByteArray(Charsets.UTF_8)
            assertNull(bytesOf(reply), "$name: $variant")
            assertEquals(outcomeOn(true, reply), outcomeOn(false, reply), "$name: $variant")
        }
    }

    @Test fun aReplyWithOnlyTheSchemaReadsTheSameOnBothPaths() {
        fun statusOn(exact: Boolean, reply: String): String = try {
            engine(exact, "status" to reply.toByteArray()).second.status().toString()
        } catch (failure: Exception) {
            "${failure.javaClass.simpleName}: ${failure.message}"
        }
        for (reply in listOf(
            "{\"schema\":1}",
            "{\"schema\":1} ",
            "{\"schema\":2}",
            "{\"schema\":\"1\"}",
            "{\"schema\":1,\"x\":1}",
        )) {
            assertEquals(statusOn(true, reply), statusOn(false, reply), reply)
        }
        assertEquals("{\"schema\":1}", statusOn(false, "{\"schema\":1}"))
        for (exact in listOf(false, true)) {
            val (native, engine) = engine(exact, "effect" to "{\"schema\":1}".toByteArray())
            engine.effect(0)
            assertEquals(listOf("effect"), native.names())
        }
    }
}
