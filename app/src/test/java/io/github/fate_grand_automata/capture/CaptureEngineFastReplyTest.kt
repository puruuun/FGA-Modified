package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.battlelog.BattleLogEntry
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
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
        replies.forEach { (method, reply) -> native.queue(method, reply) }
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
        "${finished.failure} ${finished.accountId} ${finished.hadRun} $finishedPart $gainsPart ${finished.unreadable} ${native.names()}"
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
        val (native, engine) = engine(false, "runFinish" to asked)
        val finished = engine.runFinish(view, 3, FinishPart.Gains)
        assertEquals(listOf("runFinish", "load", "runFinish"), native.names())
        assertEquals(1100L, finished.gains!!.qp)
        val (bounded, boundedEngine) = engine(false)
        bounded.queue("runFinish", asked, asked, asked)
        assertFailsWith<RustCaptureFailure> { boundedEngine.runFinish(view, 3, FinishPart.Gains) }
        assertEquals(listOf("runFinish", "load", "runFinish", "load", "runFinish"), bounded.names())
    }

    @Test fun thePartTheCallerDoesNotUseIsNotReadOnTheFastPathOnly() {
        val reply = EngineReplies["runFinish.gains"].toString(Charsets.UTF_8)
            .replace("\"finished\":{", "\"finished\":{\"unknownField\":1,").toByteArray(Charsets.UTF_8)
        val fast = engine(false, "runFinish" to reply).second.runFinish(view, 3, FinishPart.Gains)
        assertEquals(1100L, fast.gains!!.qp)
        assertFailsWith<SerializationException> {
            engine(true, "runFinish" to reply).second.runFinish(view, 3, FinishPart.Gains)
        }
        assertFailsWith<SerializationException> {
            engine(false, "runFinish" to reply).second.runFinish(view, 3, FinishPart.Finished)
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

    private fun trackerOn(exact: Boolean): CaptureEngine {
        trackerSet = true
        val (_, engine) = engine(exact)
        OutsideLogRepository.resetForTest()
        CaptureTracker.restartForTest()
        CaptureTracker.diskRunner = DiskRunner.Direct
        CaptureTracker.scheduler = object : CaptureScheduler {
            override fun execute(task: () -> Unit) = task()
            override fun schedule(delaySeconds: Long, task: () -> Unit): () -> Unit = {}
        }
        CaptureTracker.core = CaptureCore.Engine(engine)
        CaptureTracker.initAt(directory, directory) { 100 }
        return engine
    }

    @Test fun theTrackerTakesTheFinishedRunWithoutAnEntryAndTheGainsWithOne() {
        val expected = engine(true).second.runFinish(view, 3, null)
        for (exact in listOf(false, true)) {
            trackerOn(exact)
            assertEquals(expected.finished, CaptureTracker.finishRun(), "exact=$exact")
            assertEquals(expected.gains, CaptureTracker.finishRun(battleEntry(3)).gains, "exact=$exact")
        }
    }
}
