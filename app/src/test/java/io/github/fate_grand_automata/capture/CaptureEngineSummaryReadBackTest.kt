package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.RejectedExecutionException
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// #952
class CaptureEngineSummaryReadBackTest {
    @TempDir lateinit var directory: File

    private val writer = dailySummaryWriter { GameNameMap() }
    private val target = "https://yfgo-game.netmarble.com/login/top"

    private fun login(fruit: Int, golden: Int) = Json.parseToJsonElement(
        """{"response":[{"nid":"login","resCode":"00","success":{"addFriendPoint":0}}],
        "cache":{"replaced":{
          "userGame":[{"userId":"70001","name":"Sample 70001","exp":100,"qp":1000,"mana":1,"rarePri":1,"freeStone":3,
            "chargeStone":0,"actMax":140,"actRecoverAt":1800000000}],
          "tblUserGame":[{"userId":"70001","friendPoint":5000,"createdAt":5,"flag":0}],
          "userItem":[{"userId":"70001","itemId":100,"num":$golden},{"userId":"70001","itemId":101,"num":$fruit}],
          "userSvt":[{"userId":"70001","id":5001,"svtId":100100,"lv":80}]
        },"serverTime":1800000000}}""",
    ).jsonObject

    private class KotlinCore(val states: List<ByteArray>, val summary: File)

    private fun kotlinCore(times: List<Long>): KotlinCore {
        val root = File(directory, "kotlin")
        val store = kotlinAccounts({}, RecordingDisk(), writer).apply { load(root) }
        val states = times.mapIndexed { i, time ->
            store.apply(target, login(5 + i, 10 + 20 * i), time)
            store.save()
            File(root, "accounts/70001/account-state.json").readBytes()
        }
        return KotlinCore(states, DailySummaryStore.file(File(root, "accounts"), "70001"))
    }

    private fun timeOf(state: ByteArray) = state.inputStream().use(AccountState::fromStreamChecked).first.lastUpdateTime

    private inner class EngineCore {
        val root = File(directory, "engine")
        val warnings = mutableListOf<String>()
        val disk = RecordingDisk(deferPosts = true)
        val native = FakeEngineNative(disk)
        private val engine = CaptureEngine(true, native, disk)
        private val held = ArrayDeque<ByteArray>()
        val store = CaptureAccounts(
            warnings::add,
            disk,
            writer,
            CaptureAccounts.NativeStorage(engine, warnings::add),
        ).also {
            it.load(root)
        }
        val stateFile get() = File(root, "accounts/70001/account-state.json")
        val summary get() = DailySummaryStore.file(File(root, "accounts"), "70001")

        init {
            native.onCall = { call ->
                if (call.method == "saveState") {
                    stateFile.parentFile!!.mkdirs()
                    stateFile.writeBytes(held.last())
                }
            }
        }

        fun merge(state: ByteArray) {
            val reply = EngineReplies["merge.login"].toString(Charsets.UTF_8)
                .replace(Regex("\"lastUpdateTime\":\\d+"), "\"lastUpdateTime\":${timeOf(state)}")
            native.queue("merge", reply.toByteArray(Charsets.UTF_8))
            held.addLast(state)
            store.apply(target, EngineParsed(1, "70001", null, false, true, null), timeOf(state), engine)
        }
    }

    @Test fun mismatchedOrFailedSummaryRepliesFallBackToEachSavedDay() {
        val kotlin = kotlinCore(listOf(SyntheticFlows.T0 + 10, SyntheticFlows.BOUNDARY + 60))
        val engine = EngineCore()
        engine.native.queue(
            "saveState",
            """{"schema":1,"saved":"written","generation":77}""".toByteArray(),
            EngineReplies["saveState.written"],
        )
        engine.native.queue("readSummary", EngineReplies["readState.resident"], byteArrayOf(11))
        for (state in kotlin.states) {
            engine.merge(state)
            engine.store.save()
            engine.disk.drainPosted()
        }
        assertEquals(2, engine.native.names().count { it == "readSummary" })
        assertContentEquals(kotlin.summary.readBytes(), engine.summary.readBytes())
        assertEquals(emptyList(), engine.warnings)
    }

    @Test fun olderSaveReplyReadsTheFileWithoutCallingANewerEntryPoint() {
        val kotlin = kotlinCore(listOf(SyntheticFlows.T0 + 10))
        val engine = EngineCore()
        engine.native.queue("saveState", """{"schema":1,"saved":"written"}""".toByteArray())
        engine.merge(kotlin.states.single())
        engine.store.save()
        engine.disk.drainPosted()
        assertFalse("readSummary" in engine.native.names())
        assertContentEquals(kotlin.summary.readBytes(), engine.summary.readBytes())
    }

    @Test fun aSecondSaveOnTheSameGameDayDoesNotWaitAndEndsWithTheKotlinSummaryBytes() {
        val kotlin = kotlinCore(listOf(SyntheticFlows.T0 + 10, SyntheticFlows.T0 + 600))
        val engine = EngineCore()
        engine.merge(kotlin.states[0])
        engine.store.save()
        engine.merge(kotlin.states[1])
        engine.store.save()
        assertEquals(0, engine.disk.waits)
        assertEquals(2, engine.disk.pending)
        engine.disk.drainPosted()
        assertEquals(1, DailySummaryStore.rows(engine.summary).size)
        assertContentEquals(kotlin.summary.readBytes(), engine.summary.readBytes())
        assertEquals(emptyList(), engine.warnings)
    }

    @Test fun aSecondSaveOnAnotherGameDayWaitsAndKeepsBothRowsAsKotlinDoes() {
        val kotlin = kotlinCore(listOf(SyntheticFlows.T0 + 10, SyntheticFlows.BOUNDARY + 60))
        val engine = EngineCore()
        engine.merge(kotlin.states[0])
        engine.store.save()
        engine.merge(kotlin.states[1])
        engine.store.save()
        assertEquals(1, engine.disk.waits)
        engine.disk.drainPosted()
        assertEquals(2, DailySummaryStore.rows(engine.summary).size)
        assertContentEquals(kotlin.summary.readBytes(), engine.summary.readBytes())
        assertEquals(emptyList(), engine.warnings)
    }

    @Test fun aFailedReadBackWarnsOnceAndLeavesNoPendingRead() {
        val kotlin = kotlinCore(listOf(SyntheticFlows.T0 + 10, SyntheticFlows.BOUNDARY + 60))
        val engine = EngineCore()
        engine.merge(kotlin.states[0])
        engine.store.save()
        assertTrue(engine.stateFile.delete())
        engine.disk.drainPosted()
        assertFalse("readSummary" in engine.native.names())
        assertEquals(listOf("writing the daily summary failed"), engine.warnings)
        engine.merge(kotlin.states[1])
        engine.store.save()
        assertEquals(0, engine.disk.waits)
        engine.disk.drainPosted()
        assertEquals(1, DailySummaryStore.rows(engine.summary).size)
        assertEquals(1, engine.warnings.size)
    }

    @Test fun aStateWithoutAnUpdateTimeSchedulesNoReadBack() {
        val kotlin = kotlinCore(listOf(0))
        assertEquals(0, timeOf(kotlin.states[0]))
        val engine = EngineCore()
        engine.merge(kotlin.states[0])
        assertEquals(listOf("70001"), engine.store.save())
        assertEquals(0, engine.disk.pending)
        assertFalse(engine.summary.exists())
        assertEquals(emptyList(), engine.warnings)
    }

    @Test fun aPostThatThrowsUndoesTheReadRegistration() {
        val kotlin = kotlinCore(listOf(SyntheticFlows.T0 + 10, SyntheticFlows.BOUNDARY + 60))
        val engine = EngineCore()
        engine.merge(kotlin.states[0])
        engine.disk.postFailure = RejectedExecutionException()
        assertFailsWith<RejectedExecutionException> { engine.store.save() }
        engine.disk.postFailure = null
        engine.merge(kotlin.states[1])
        engine.store.save()
        assertEquals(0, engine.disk.waits)
        engine.disk.drainPosted()
        assertEquals(1, DailySummaryStore.rows(engine.summary).size)
        assertEquals(emptyList(), engine.warnings)
    }

    @Test fun deletingAnAccountRunsAfterItsPendingReadBackAndLeavesNoSummaryFile() {
        val kotlin = kotlinCore(listOf(SyntheticFlows.T0 + 10))
        val engine = EngineCore()
        engine.merge(kotlin.states[0])
        engine.store.save()
        assertEquals(1, engine.disk.pending)
        engine.store.delete("70001")
        engine.disk.drainPosted()
        assertFalse(File(engine.root, "accounts/70001").exists())
        assertFalse(engine.summary.exists())
        assertEquals(emptyList(), engine.warnings)
    }

    @Test fun clearingEveryAccountRunsAfterThePendingReadBackAndLeavesNoSummaryFile() {
        val kotlin = kotlinCore(listOf(SyntheticFlows.T0 + 10))
        val engine = EngineCore()
        engine.merge(kotlin.states[0])
        engine.store.save()
        assertEquals(1, engine.disk.pending)
        engine.store.clear()
        engine.disk.drainPosted()
        assertFalse(File(engine.root, "accounts").exists())
        assertEquals(emptyList(), engine.warnings)
    }
}
