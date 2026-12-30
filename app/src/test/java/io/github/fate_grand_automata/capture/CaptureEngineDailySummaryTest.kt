package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.battlelog.BattleLogRepository
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.archive.ArchiveBook
import io.github.fate_grand_automata.capture.archive.ArchiveIntake
import io.github.fate_grand_automata.capture.archive.ArchiveOwner
import io.github.fate_grand_automata.capture.archive.ArchiveReceiver
import io.github.fate_grand_automata.capture.archive.ArchiveRecord
import io.github.fate_grand_automata.capture.archive.ArchiveService
import io.github.fate_grand_automata.capture.archive.LocalArchiveFolder
import io.github.fate_grand_automata.capture.archive.retainedHistory
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.BattleGains
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.OutsidePeriod
import io.github.fate_grand_automata.scripts.capture.RunGains
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CaptureEngineDailySummaryTest {
    @TempDir lateinit var directory: File

    private val previousScheduler = CaptureTracker.scheduler
    private val previousDisk = CaptureTracker.diskRunner
    private val previousClock = CaptureTracker.clockSeconds
    private val previousPeriodId = CaptureTracker.periodId
    private val previousParser = CaptureTracker.parser
    private val previousCore = CaptureTracker.core
    private val previousArchive = ArchiveIntake.receiver

    @AfterEach fun restore() {
        ArchiveIntake.receiver = previousArchive
        if (HostEngine.path == null) return
        OutsideLogRepository.resetForTest()
        CaptureTracker.restartForTest()
        CaptureTracker.scheduler = previousScheduler
        CaptureTracker.diskRunner = previousDisk
        CaptureTracker.warned = {}
        CaptureTracker.clockSeconds = previousClock
        CaptureTracker.periodId = previousPeriodId
        CaptureTracker.parser = previousParser
        CaptureTracker.core = previousCore
    }

    private class Ran(val driver: TrackerDriver, val disk: RecordingDisk, val root: File) {
        fun summaries(): Map<String, ByteArray> = File(root, "capture/accounts").listFiles().orEmpty()
            .filter { it.isFile && it.name.endsWith(".daily-summary.json") }
            .associate { it.name to it.readBytes() }.toSortedMap()

        fun rows(id: String): List<DailySummaryRow> =
            DailySummaryStore.rows(File(root, "capture/accounts/$id.daily-summary.json"))

        fun summaryWarnings() = driver.warnings.filter { "daily summary" in it }
    }

    private fun run(
        name: String,
        engineCore: Boolean,
        flow: List<FlowStep>,
        deferPosts: Boolean = false,
        drain: Boolean = true,
        native: (File) -> CaptureEngineNative = { HostEngine.native },
    ): Ran {
        val root = File(directory, name)
        val disk = RecordingDisk(deferPosts)
        val driver = TrackerDriver(root, engineCore, disk, native = native(File(root, "capture/accounts")))
        driver.run(flow)
        if (drain) disk.drainPosted()
        if (engineCore) assertEquals(null, driver.engine.unavailable.value, name)
        return Ran(driver, disk, root)
    }

    private fun assertSameSummaries(label: String, kotlin: Ran, engine: Ran) {
        val k = kotlin.summaries()
        val e = engine.summaries()
        assertEquals(k.keys, e.keys, label)
        for (key in k.keys) assertTrue(k.getValue(key).contentEquals(e.getValue(key)), "$label $key")
    }

    private fun login(id: String, fruit: Int, golden: Int) =
        """{"response":[{"nid":"login","resCode":"00","success":{"addFriendPoint":0}}],
        "cache":{"replaced":{
          "userGame":[{"userId":"$id","name":"Sample $id","exp":100,"qp":1000,"mana":1,"rarePri":1,"freeStone":3,
            "chargeStone":0,"actMax":140,"actRecoverAt":1800000000}],
          "tblUserGame":[{"userId":"$id","friendPoint":5000,"createdAt":5,"flag":0}],
          "userItem":[{"userId":"$id","itemId":100,"num":$golden},{"userId":"$id","itemId":101,"num":$fruit}],
          "userSvt":[{"userId":"$id","id":5001,"svtId":100100,"lv":80}]
        },"serverTime":1800000000}}"""

    private fun respond(t: Long, json: String) =
        Respond(t, "https://${CaptureNames.GAME_HOST}/login/top", json.toByteArray(Charsets.UTF_8), null)

    private fun loadArchivePair(): Ran {
        val t = 1_797_188_400L
        val jp = login("7011", 4, 2).replace(
            """"userSvt":""",
            """"userLogin":[{"totalLoginCount":21}],"userSvtCoin":[{"svtId":100100,"num":33}],"userSvt":""",
        )
        return run(
            "pair",
            true,
            listOf(
                Op(t, "appStart"),
                Op(t + 1, "captureOn"),
                respond(t + 2, login("7001", 2, 5)),
                Op(t + 3, "flush"),
                Respond(t + 4, "https://${CaptureNames.JP_HOST}/login/top", jp.toByteArray(), null),
                Op(t + 5, "flush"),
            ),
        )
    }

    @Test fun damagedDetailReportsPartialImportAndRecoveryRestoresExactlyOneRun() {
        assumeTrue(HostEngine.path != null)
        val live = loadArchivePair()
        val repo = BattleLogRepository(live.root)
        val profile = CaptureTracker.accounts.value.single { it.id == "7011" }
        val owner = ArchiveOwner.of("JP", "7011")!!
        val tree = LocalArchiveFolder(File(directory, "tree"))
        val service = ArchiveService(ArchiveBook(File(directory, "q")), { true }, { "loc" }, { _, _ -> tree })
        val time = 1_797_198_400L
        fun entry(id: String, offset: Long) = battleLogFixture(id).copy(
            accountId = "7011",
            endedAt = time * 1000 + offset,
            totalTime = 1,
            gains = RunGains(battles = listOf(BattleGains(time, qp = 1337L + offset))),
        )
        runBlocking {
            repo.add(entry("synthetic", 0))
            repo.add(entry("intact", -10))
            val detail = File(live.root, "battle-log/details/synthetic.json")
            val original = detail.readBytes()
            suspend fun loadHistory() =
                service.importHistory(owner, retainedHistory(profile, GameNameMap(), null, repo))
            suspend fun qp() = service.logs(owner, GameDate.of(time)).records.mapNotNull {
                it.run?.gains?.battles?.singleOrNull()?.qp
            }
            detail.writeText("invalid")
            assertFalse(loadHistory())
            assertEquals(listOf(1327L), qp())
            detail.writeText("[]")
            assertFalse(loadHistory())
            detail.writeBytes(original)
            repeat(2) { assertTrue(loadHistory()) }
            assertEquals(listOf(1337L, 1327L), qp())
        }
    }

    @Test fun archiveObservesEachSavedAccountWithItsOwnServerEvenAcrossRestarts() {
        assumeTrue(HostEngine.path != null)
        val days = mutableMapOf<ArchiveOwner, ArchiveRecord>()
        ArchiveIntake.receiver = ArchiveReceiver { owner, record -> if (record.day != null) days[owner] = record }
        val result = loadArchivePair()
        assertTrue(result.summaryWarnings().isEmpty())
        assertEquals(2, days.size)
        val kr = days.getValue(ArchiveOwner.of("KR", "7001")!!).day!!
        val jp = days.getValue(ArchiveOwner.of("JP", "7011")!!).day!!
        assertEquals(5L, kr.values["100"])
        assertEquals(2L, jp.values["100"])
        assertEquals(21L, jp.values["login"])
        assertEquals(5000L, jp.values["fp"])
        assertEquals(33L, jp.coins?.get(100100))
        assertEquals(560L, jp.values["recovery"])
        val before = result.summaries()
        ArchiveIntake.receiver = null
        result.driver.run(
            listOf(
                Op(1_797_188_500L, "appStart"),
                Op(1_797_188_501L, "captureOn"),
                respond(1_797_188_502L, login("7001", 3, 9)),
                Op(1_797_188_504L, "flush"),
            ),
        )
        result.disk.drainPosted()
        assertEquals(kr, days.getValue(ArchiveOwner.of("KR", "7001")!!).day)
        assertFalse(
            before.getValue(
                "7001.daily-summary.json",
            ).contentEquals(result.summaries().getValue("7001.daily-summary.json")),
        )
    }

    @Test fun collectorForwardsSuccessfulRunsWithDetailAndOutsideRecordsBeforeTheSourceLimitEvictsThem() {
        assumeTrue(HostEngine.path != null)
        val result = loadArchivePair()
        val received = mutableListOf<Pair<ArchiveOwner, ArchiveRecord>>()
        ArchiveIntake.receiver = ArchiveReceiver { owner, record -> received += owner to record }
        val repo = BattleLogRepository(result.root) { 50 }
        val end = 1_797_188_400_000L
        runBlocking {
            for (i in 1..51) {
                repo.add(
                    battleLogFixture("run-$i").copy(
                        accountId = "7011",
                        endedAt = end + i,
                        gains = RunGains(battles = listOf(BattleGains(end, qp = i.toLong()))),
                    ),
                )
                OutsideLogRepository.add(
                    OutsideLogEntry("out-$i", "7001", "A", end, end + i, OutsidePeriod("7001", end, end + i)),
                )
            }
            repo.add(battleLogFixture("uncaptured").copy(endedAt = end, accountId = null))
            assertEquals(50, repo.entries.first().size)
            assertTrue(repo.battles("run-1").isNullOrEmpty())
            assertEquals(51, received.count { it.first == ArchiveOwner.of("KR", "7001") && it.second.outside != null })
            val battles = received.filter { it.first == ArchiveOwner.of("JP", "7011") }.mapNotNull { it.second.run }
            assertEquals((1L..51L).toList(), battles.map { it.gains?.battles?.single()?.qp })
            val before = received.size
            val blocked = File(result.root, "bad").also { it.writeText("unchanged") }
            BattleLogRepository(blocked).add(battleLogFixture("failed").copy(accountId = "7011"))
            assertEquals(before, received.size)
            assertEquals("unchanged", blocked.readText())
            ArchiveIntake.receiver = ArchiveReceiver { _, _ -> throw java.io.IOException("archive unavailable") }
            repo.add(battleLogFixture("after").copy(accountId = "7011", endedAt = end + 100))
            assertEquals("after", repo.entries.first().first().id)
        }
    }

    @Test fun everySyntheticFlowWritesTheSameDailySummaryBytesOnBothCores() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        var files = 0
        val flows = SyntheticFlows.all + SyntheticFlows.largeServantTable
        flows.forEachIndexed { i, build ->
            val flow = build()
            val kotlin = run("k$i", false, flow.steps)
            val engine = run("e$i", true, flow.steps)
            assertSameSummaries(flow.name, kotlin, engine)
            assertEquals(emptyList(), engine.summaryWarnings(), flow.name)
            files += kotlin.summaries().size
        }
        println("C2 DAILY SUMMARY synthetic flows=${flows.size} summaryFiles=$files")
        assertTrue(files > 0)
    }

    @Test fun aSecondEngineSaveWaitsForThePendingReadBackSoEachSavedDayKeepsItsRow() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val t0 = SyntheticFlows.T0
        val nextDay = SyntheticFlows.BOUNDARY + 60
        val flow = listOf(
            Op(t0, "appStart"),
            Op(t0 + 1, "captureOn"),
            respond(t0 + 10, login("70001", 5, 10)),
            Op(t0 + 11, "flush"),
            respond(nextDay, login("70001", 6, 30)),
            Op(nextDay + 1, "flush"),
        )
        val kotlin = run("k", false, flow, deferPosts = true)
        val engine = run("e", true, flow, deferPosts = true)
        assertEquals(2, kotlin.rows("70001").size)
        assertEquals(kotlin.rows("70001"), engine.rows("70001"))
        assertSameSummaries("two days", kotlin, engine)
        assertEquals(emptyList(), engine.summaryWarnings())
    }

    @Test fun theTrackerPostsSummaryJobsThroughItsDiskRunnerOnBothCores() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val t0 = SyntheticFlows.T0
        val flow = listOf(
            Op(t0, "appStart"),
            Op(t0 + 1, "captureOn"),
            respond(t0 + 10, login("70001", 5, 10)),
            Op(t0 + 11, "flush"),
        )
        for (engineCore in listOf(false, true)) {
            val ran = run("p$engineCore", engineCore, flow, deferPosts = true, drain = false)
            assertTrue(ran.disk.pending > 0, "engine=$engineCore")
            assertEquals(emptyMap(), ran.summaries(), "engine=$engineCore")
            ran.disk.drainPosted()
            assertEquals(setOf("70001.daily-summary.json"), ran.summaries().keys, "engine=$engineCore")
        }
    }

    @Test fun deletingAnAccountOnTheEngineRunsAfterItsPendingSummaryAndLeavesNoSummaryFile() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val t0 = SyntheticFlows.T0
        val flow = listOf(
            Op(t0, "appStart"),
            Op(t0 + 1, "captureOn"),
            respond(t0 + 10, login("70001", 5, 10)),
            respond(t0 + 20, login("70002", 7, 11)),
            Op(t0 + 21, "flush"),
            Op(t0 + 30, "deleteAccount", mapOf("id" to "70001")),
        )
        val engine = run("e", true, flow, deferPosts = true)
        val kotlin = run("k", false, flow, deferPosts = true)
        assertFalse(File(engine.root, "capture/accounts/70001").exists())
        assertEquals(setOf("70002.daily-summary.json"), engine.summaries().keys)
        assertEquals(emptyList(), engine.summaryWarnings())
        assertSameSummaries("delete", kotlin, engine)
    }

    @Test fun deletingEveryAccountOnTheEngineRunsAfterThePendingSummariesAndLeavesNoSummaryFile() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val t0 = SyntheticFlows.T0
        val flow = listOf(
            Op(t0, "appStart"),
            Op(t0 + 1, "captureOn"),
            respond(t0 + 10, login("70001", 5, 10)),
            Op(t0 + 11, "flush"),
            Op(t0 + 30, "deleteAll"),
        )
        val engine = run("e", true, flow, deferPosts = true)
        assertEquals(emptyMap(), engine.summaries())
        assertEquals(emptyList(), engine.summaryWarnings())
    }

    @Test fun aSecondEngineSaveOnTheSameGameDayDoesNotWaitAndWritesTheSameBytesAsKotlin() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val t0 = SyntheticFlows.T0
        val flow = listOf(
            Op(t0, "appStart"),
            Op(t0 + 1, "captureOn"),
            respond(t0 + 10, login("70001", 5, 10)),
            Op(t0 + 11, "flush"),
            respond(t0 + 600, login("70001", 6, 30)),
            Op(t0 + 601, "flush"),
        )
        val kotlin = run("k", false, flow, deferPosts = true, drain = false)
        val engine = run("e", true, flow, deferPosts = true, drain = false)
        assertEquals(0, kotlin.disk.waits)
        assertEquals(0, engine.disk.waits)
        assertEquals(2, engine.disk.pending)
        kotlin.disk.drainPosted()
        engine.disk.drainPosted()
        assertEquals(1, kotlin.rows("70001").size)
        assertSameSummaries("same day", kotlin, engine)
        assertEquals(emptyList(), engine.summaryWarnings())
    }

    @Test fun aDeferredSummaryUsesOnlyThePersistedGeneration() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val t = SyntheticFlows.T0
        val start = listOf(
            Op(t, "appStart"),
            Op(t + 1, "captureOn"),
            respond(t + 10, login("70001", 5, 10)),
            Op(t + 11, "flush"),
        )
        val expected = run("reference", false, start)
        val answers = mutableListOf<String>()
        val watch = object : CaptureEngineNative by HostEngine.native {
            override fun readSummary(id: String, generation: Long): ByteArray? {
                val result = HostEngine.native.readSummary(id, generation)
                answers += result?.let { String(it, Charsets.UTF_8).substringBefore('\n') }.orEmpty()
                return result
            }
        }
        val saved = run("saved", true, start, deferPosts = true, drain = false, native = { watch })
        assertTrue(answers.isEmpty())
        saved.disk.drainPosted()
        assertTrue(answers.single().contains("\"resident\""))
        assertSameSummaries("resident", expected, saved)
        answers.clear()
        val changed = run(
            "changed",
            true,
            start + respond(t + 12, login("70001", 7, 35)),
            deferPosts = true,
            drain = false,
            native = { watch },
        )
        changed.disk.drainPosted()
        assertTrue(answers.single().contains("\"none\""))
        assertSameSummaries("changed", expected, changed)
    }

    private class SaveWatch(private val accounts: File) : CaptureEngineNative by HostEngine.native {
        var saves = 0
        val mismatches = mutableListOf<String>()

        override fun saveState(id: String): ByteArray? {
            val indexed = CaptureTracker.accountSummaries(0).firstOrNull { it.id == id }?.lastUpdateTime
            val reply = HostEngine.native.saveState(id)
            if (reply != null && "\"saved\":\"written\"" in String(reply, Charsets.UTF_8)) {
                saves++
                val written = File(accounts, "$id/account-state.json").inputStream().buffered()
                    .use(AccountState::fromStreamChecked).first.lastUpdateTime
                if (indexed != written) mismatches += "$id index=$indexed state=$written"
            }
            return reply
        }
    }

    private fun assertIndexTimesMatchWrittenStates(label: String, flows: List<List<FlowStep>>) {
        var saves = 0
        flows.forEachIndexed { i, flow ->
            var watch: SaveWatch? = null
            run("w$i", true, flow, native = { accounts -> SaveWatch(accounts).also { watch = it } })
            assertEquals(emptyList(), watch!!.mismatches, "$label $i")
            saves += watch!!.saves
        }
        println("C2 DAILY SUMMARY index times $label flows=${flows.size} saves=$saves")
        assertTrue(saves > 0)
    }

    @Test fun theIndexTimeOfEveryEngineSaveIsTheLastUpdateTimeOfTheStateTheEngineWrites() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val flows = (SyntheticFlows.all + SyntheticFlows.largeServantTable).map { it().steps }
        assertIndexTimesMatchWrittenStates("synthetic", flows)
    }

    @Test fun theIndexTimeOfEveryEngineSaveInTheRecordedFlowsIsTheLastUpdateTimeOfTheWrittenState() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val samples = System.getenv("FGA_CAPTURE_SAMPLES")?.let(::File)
        assumeTrue(samples != null, "FGA_CAPTURE_SAMPLES is not set")
        assertIndexTimesMatchWrittenStates("recorded", RecordedFlows.all(samples!!))
    }
}
