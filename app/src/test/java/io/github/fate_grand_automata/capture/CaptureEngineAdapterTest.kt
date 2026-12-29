package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountRouting
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

// #952, docs/qa/capture-c2.md
class CaptureEngineAdapterTest {
    @TempDir lateinit var directory: File

    private val disk = RecordingDisk()
    private val native = FakeEngineNative(disk)
    private val engine = CaptureEngine(true, native, disk)
    private fun r(name: String) = EngineReplies[name]
    private fun code(value: Int) = byteArrayOf(value.toByte())
    private fun text(reply: kotlinx.serialization.json.JsonObject, key: String) =
        (reply[key] as? JsonPrimitive)?.contentOrNull
    private fun kr(path: String) = "https://yfgo-game.netmarble.com/$path"

    private val trackerWarnings = mutableListOf<String>()

    @AfterEach fun restoreTracker() {
        if (trackerSet) {
            CaptureTracker.restartForTest()
            CaptureTracker.core = previousCore
            CaptureTracker.diskRunner = previousDisk
            CaptureTracker.scheduler = previousScheduler
            CaptureTracker.warned = {}
            OutsideLogRepository.resetForTest()
        }
    }

    private var trackerSet = false
    private val previousCore = CaptureTracker.core
    private val previousDisk = CaptureTracker.diskRunner
    private val previousScheduler = CaptureTracker.scheduler

    private fun tracker(): FakeEngineNative {
        trackerSet = true
        OutsideLogRepository.resetForTest()
        CaptureTracker.restartForTest()
        CaptureTracker.diskRunner = disk
        CaptureTracker.scheduler = object : CaptureScheduler {
            override fun execute(task: () -> Unit) = task()
            override fun schedule(delaySeconds: Long, task: () -> Unit): () -> Unit = {}
        }
        CaptureTracker.warned = { trackerWarnings += it }
        CaptureTracker.core = CaptureTracker.NativeCore(engine)
        CaptureTracker.initAt(directory, directory) { 100 }
        native.calls.clear()
        return native
    }

    @Test fun parseRowsGiveTheRoutingFactsAndTheView() {
        native.queue("parse", r("parse.login"), r("parse.conflict"), r("parse.friendTopOwned"), r("parse.followerList"))
        val login = engine.parse("login/top", byteArrayOf(), null)!!
        assertEquals(1L, login.handle)
        assertEquals("70001", login.ownId)
        assertTrue(login.replacesAccount)
        assertNull(login.view)
        assertEquals(AccountRouting.CONFLICT, engine.parse("item/use", byteArrayOf(), null)!!.ownId)
        assertEquals("70001", engine.parse("friend/top", byteArrayOf(), null)!!.friendOwner)
        val list = engine.parse("follower/list", byteArrayOf(), null)!!
        assertTrue(list.hasFollowerInfo)
        assertTrue(list.view!!.containsKey("cache"))
    }

    @Test fun theExactSwitchReachesTheEngineMergeOnEveryCall() {
        native.queue("merge", r("merge.changed"), r("merge.changed"), r("merge.changed"))
        engine.merge(1, "70001", true, true, true, 1)
        engine.exact = true
        engine.merge(1, "70001", true, true, true, 2)
        engine.exact = false
        engine.merge(1, "70001", true, true, true, 3)
        assertEquals(listOf(false, true, false), native.calls.filter { it.method == "merge" }.map { it.args.last() })
    }

    @Test fun mergeRosterRestoreAndReadRowsDecode() {
        native.queue("merge", r("merge.changed"))
        val changed = engine.merge(1, "70001", true, true, true, 1)
        assertEquals("changed", text(changed, "result"))
        assertEquals(9, engine.indexed(changed)!!.summary.goldenApples)
        native.queue("roster", r("roster.changed"))
        assertEquals("changed", text(engine.roster(1, "70001", false, false, 1), "roster"))
        native.queue("restore", r("restore.restored"))
        assertEquals("restored", text(engine.restore(0, 0, false), "restore"))
        native.queue("readState", r("readState.resident"), r("readState.same"), r("readState.unreadable"))
        val read = engine.readState("70001", null, false) as EngineState.Read
        assertEquals(1L, read.generation)
        assertEquals(
            listOf("userGame", "tblUserGame", "userItem", "userSvt", "userSvtCollection"),
            read.state.tables.keys.toList(),
        )
        assertEquals(1800000010L, read.state.lastUpdateTime)
        assertEquals(1L, (engine.readState("70001", 1, false) as EngineState.Same).generation)
        assertEquals(EngineState.Unreadable, engine.readState("70003", null, true))
        assertEquals(EngineState.None, engine.readState("70002", null, false))
        val fromDisk = engine.readState("70001", null, true) as EngineState.Read
        assertNull(fromDisk.generation)
        assertEquals(1800000070L, fromDisk.state.lastUpdateTime)
    }

    @Test fun runRowsGiveTheBattleAndTheGains() {
        native.queue("run", r("run.delivered"), r("run.failure"))
        val ran = engine.run(1, "KR", 1)
        assertTrue(ran.delivered)
        assertEquals(mapOf(6001L to 2L, 1L to 1000L), ran.battle!!.drops)
        assertEquals("tooLarge", engine.run(1, "KR", 1).failure)
        native.queue("runStart", r("runStart.failure"))
        assertEquals(
            "tooLarge",
            engine.runStart(
                true,
                "KR",
                EngineIndexView(listOf("70001"), listOf("70001"), listOf("KR" to "70001")),
            ).failure,
        )
        val view = EngineIndexView(listOf("70001"), listOf("70001"), listOf("KR" to "70001"))
        val gains = engine.runFinish(view, 3)
        assertTrue(gains.hadRun)
        assertEquals(1100L, gains.gains!!.qp)
        val call = native.calls.last()
        assertEquals(listOf(listOf("70001"), listOf("70001"), listOf("KR", "70001"), true, 3), call.args)
        native.queue("runFinish", r("runFinish.none"))
        assertFalse(engine.runFinish(view, null).hadRun)
        assertEquals(false, native.calls.last().args[3])
    }

    @Test fun outsideRowsGiveEveryEffect() {
        native.queue("outside", r("outside.open"))
        val opened = engine.outside(1, "KR", mapOf("70001" to "KR"), 1, "p")
        assertTrue(opened.periodIdUsed)
        assertEquals(listOf("70001", "KR"), native.calls.last().args[2])
        assertTrue(opened.effects.any { it is EngineEffect.Write })
        val published = opened.effects.filterIsInstance<EngineEffect.Publish>().single().entries.single()
        assertEquals("period-1", published.id)
        assertEquals(1800000060000L, published.startedAt)
        native.queue("outsideSetRunning", r("outsideSetRunning.off"))
        val closed = engine.outsideSetRunning(false, 1)
        val save = closed.effects[0] as EngineEffect.Save
        assertEquals("70001", save.account)
        assertFalse(save.unlessStateFile)
        assertEquals("period-1", (closed.effects[1] as EngineEffect.HandOver).entry.id)
        native.queue("outsideClear", r("outsideClear"))
        assertEquals("70001", (engine.outsideClear().effects[0] as EngineEffect.Delete).account)
        native.queue("outsideLoad", r("outsideLoad.restores"))
        val loaded = engine.outsideLoad(listOf("70001"))
        assertEquals("70001", loaded.restores.single().account)
        native.queue("stoppedAt", r("stoppedAt.notOk"))
        assertEquals(false to false, engine.stoppedAt(1))
        assertEquals(listOf("70001"), engine.outsideAccounts())
        native.queue("outsideDelete", r("outsideDelete.unsafeId"))
        assertEquals("unsafeId", engine.outsideDelete("bad id").failure)
    }

    @Test fun folderAndSaveRowsDecode() {
        val listed = engine.loadAndAdoptFolder("70001") as EngineFolder.Listed
        assertEquals("Sample 70001", listed.indexed.summary.masterName)
        native.queue("adoptFolder", r("adoptFolder.unreadable"))
        assertEquals("unreadable", (engine.loadAndAdoptFolder("70003") as EngineFolder.Dropped).reason)
        assertTrue(engine.saveState("70001"))
        native.queue("saveState", r("saveState.notHeld"))
        assertFalse(engine.saveState("70002"))
        assertEquals(true to false, engine.prefetch("70001"))
        native.queue("prefetch", r("prefetch.unreadable"))
        assertEquals(false to true, engine.prefetch("70003"))
        native.queue("diagnose", r("diagnose.ready"))
        assertEquals("ready", engine.diagnose(1, "KR", 1))
    }

    @Test fun eachCodeBecomesItsFailure() {
        native.queue("merge", code(11))
        assertFailsWith<RustCaptureOutOfMemory> { engine.merge(1, "70001", true, true, true, 1) }
        native.queue("merge", code(103))
        assertFailsWith<CaptureEngineTooLarge> { engine.merge(1, "70001", true, true, true, 1) }
        native.queue("saveState", code(104))
        assertFailsWith<CaptureEngineIo> { engine.saveState("70001") }
        native.queue("merge", code(101))
        assertFailsWith<RustCaptureFailure> { engine.merge(1, "70001", true, true, true, 1) }
        assertNull(engine.unavailable.value)
        for (refused in 2..10) {
            native.queue("parse", code(refused))
            assertNull(engine.parse("item/use", byteArrayOf(), null))
        }
        assertNull(engine.unavailable.value)
        native.queue("merge", code(100))
        native.queue("status", r("status.unavailable"))
        assertFailsWith<RustCaptureFailure> { engine.merge(1, "70001", true, true, true, 1) }
        assertEquals(CaptureEngineUnavailable.Stopped("retain"), engine.unavailable.value)
    }

    @Test fun codeUnavailableStopsWithTheCallKindFromStatus() {
        native.queue("merge", code(102))
        native.queue("status", r("status.unavailable"))
        assertFailsWith<CaptureEngineStopped> { engine.merge(1, "70001", true, true, true, 1) }
        assertEquals(CaptureEngineUnavailable.Stopped("retain"), engine.unavailable.value)
        native.calls.clear()
        assertNull(engine.parse("item/use", byteArrayOf(), null))
        assertFailsWith<CaptureEngineStopped> { engine.retain(emptyList()) }
        assertTrue(native.calls.isEmpty())
    }

    @Test fun aBadReplyIsAFailure() {
        for (bad in listOf("[1]", "{\"schema\":2}", "{\"schema\":\"1\"}", "{\"schema\":1", "x", "")) {
            native.queue("retain", bad.toByteArray())
            assertFailsWith<RustCaptureFailure>(bad) { engine.retain(emptyList()) }
        }
        native.queue("retain", null)
        assertFailsWith<RustCaptureFailure> { engine.retain(emptyList()) }
        assertNull(engine.unavailable.value)
    }

    @Test fun aParseReplyThatDoesNotDecodeReleasesItsHandle() {
        for (bad in listOf(
            "{\"schema\":1,\"handle\":7,\"userId\":",
            "{\"schema\":2,\"handle\":8,\"userId\":null}",
            "{\"schema\":1,\"handle\":9,\"userId\":null,\"conflict\":false,\"friendOwner\":null,\"hasFollowerInfo\":false,\"replacesAccount\":false,\"view\":[]}",
        )) {
            native.queue("parse", bad.toByteArray())
            native.calls.clear()
            assertFailsWith<RustCaptureFailure> { engine.parse("item/use", byteArrayOf(), null) }
            assertEquals("release", native.calls.last().method)
        }
        assertEquals(listOf(9L), native.calls.filter { it.method == "release" }.map { it.args[0] })
        native.queue("parse", "{\"schema\":1,\"userId\":null}".toByteArray())
        assertFailsWith<RustCaptureFailure> { engine.parse("item/use", byteArrayOf(), null) }
        assertEquals(7L, CaptureEngine.handleOf("{\"schema\":1,\"handle\":7,\"x\"".toByteArray()))
        assertNull(CaptureEngine.handleOf("{\"schema\":1,\"handles\":7,".toByteArray()))
    }

    @Test fun needsDiskLoadsOnDiskWithinItsBound() {
        native.queue("merge", r("merge.needsDisk"), r("merge.afterLoad"))
        assertEquals("changed", text(engine.merge(1, "70001", true, true, true, 1), "result"))
        assertEquals(listOf("merge", "load", "merge"), native.names())
        assertEquals(listOf(false, true, false), native.calls.map { it.onDisk })
        native.calls.clear()
        native.queue("merge", r("merge.needsDisk"), r("merge.needsDisk"))
        assertFailsWith<RustCaptureFailure> { engine.merge(1, "70001", true, true, true, 1) }
        assertEquals(listOf("merge", "load", "merge"), native.names())
        native.queue("roster", r("roster.needsDisk"), r("roster.needsDisk"))
        assertFailsWith<RustCaptureFailure> { engine.roster(1, "70001", true, true, 1) }
        native.queue("restore", r("restore.needsDisk"), r("restore.needsDisk"))
        assertFailsWith<RustCaptureFailure> { engine.restore(0, 0, false) }
        val view = EngineIndexView(listOf("70001"), listOf("70001"), listOf("KR" to "70001"))
        native.queue("runStart", r("runStart.needsDisk"), r("runStart.needsDisk"), r("runStart.afterLoad"))
        assertEquals("70001", engine.runStart(true, "KR", view).accountId)
        native.queue("runStart", r("runStart.needsDisk"), r("runStart.needsDisk"), r("runStart.needsDisk"))
        assertFailsWith<RustCaptureFailure> { engine.runStart(true, "KR", view) }
        native.queue("runFinish", r("runStart.needsDisk"), r("runStart.needsDisk"), r("runStart.needsDisk"))
        assertFailsWith<RustCaptureFailure> { engine.runFinish(view, 1) }
        native.queue("merge", r("merge.needsDisk"))
        native.queue("load", code(104))
        assertFailsWith<CaptureEngineIo> { engine.merge(1, "70001", true, true, true, 1) }
        assertNull(engine.unavailable.value)
    }

    @Test fun anEngineThatIsNotThereStopsRecordingWithItsReason() {
        val missing = CaptureEngine(false, native, disk)
        assertFalse(missing.available())
        assertEquals(CaptureEngineUnavailable.NotPackaged, missing.unavailable.value)
        assertNull(missing.parse("item/use", byteArrayOf(), null))
        assertFailsWith<CaptureEngineStopped> { missing.retain(emptyList()) }
        native.loadFailure = "boom"
        val broken = CaptureEngine(true, native, disk)
        assertNull(broken.parse("item/use", byteArrayOf(), null))
        assertEquals(CaptureEngineUnavailable.LoadFailed("boom"), broken.unavailable.value)
        assertTrue(native.calls.isEmpty())
    }

    @Test fun aBuildWithoutTheEngineReportsItIsNotPackaged() {
        org.junit.jupiter.api.Assumptions.assumeFalse(
            io.github.fate_grand_automata.BuildConfig.NATIVE_READER,
            "this build packages the engine",
        )
        assertFalse(CaptureTracker.captureEngine.available())
        assertEquals(CaptureEngineUnavailable.NotPackaged, CaptureTracker.captureEngine.unavailable.value)
        assertEquals(CaptureEngineUnavailable.NotPackaged, CaptureTracker.engineUnavailable.value)
    }

    @Test fun onlyTheDiskCallsRunInsideTheDiskRunner() {
        val view = EngineIndexView(emptyList(), emptyList(), emptyList())
        engine.open(directory)
        engine.parse("item/use", byteArrayOf(), null)
        engine.release(1)
        engine.diagnose(1, "KR", 1)
        engine.writeDiagnostic(1)
        engine.roster(1, "70001", false, false, 1)
        engine.writeRoster(1)
        engine.merge(1, "70001", true, true, true, 1)
        engine.run(1, "KR", 1)
        engine.outside(1, "KR", emptyMap(), 1, "p")
        engine.effect(0)
        engine.stoppedAt(0)
        engine.outsideLoad(emptyList())
        engine.restore(0, 0, false)
        engine.outsideSetRunning(true, 1)
        engine.outsideScriptStart(true, "KR", emptyMap(), 1)
        engine.outsideScriptEnd()
        engine.outsideServiceStop(1)
        engine.outsideDelete("70001")
        engine.outsideClear()
        engine.outsideDeleteEntry("p")
        engine.outsidePublish()
        engine.outsideAccounts()
        engine.runSetRunning(true, view)
        engine.runStart(true, "KR", view)
        engine.runStopCollection(view)
        engine.runFinish(view, 1)
        engine.runDiscard()
        engine.loadAndAdoptFolder("70001")
        native.queue("merge", r("merge.needsDisk"), r("merge.afterLoad"))
        engine.merge(1, "70001", true, true, true, 1)
        engine.prefetch("70001")
        engine.saveState("70001")
        engine.retain(emptyList())
        engine.dropAccount("70001")
        engine.clearAccounts()
        engine.readState("70001", null, false)
        engine.readState("70001", null, true)
        engine.status()
        val onDisk = native.calls.filter { it.onDisk }.map {
            if (it.method ==
                "readState"
            ) {
                "readState(${it.args[2]})"
            } else {
                it.method
            }
        }.toSet()
        assertEquals(
            setOf("load", "writeRoster", "writeDiagnostic", "saveState", "prefetch", "loadFolder", "readState(true)"),
            onDisk,
        )
        assertTrue(native.calls.filter { it.method == "readState" && it.args[2] == false }.none { it.onDisk })
        assertEquals(38, native.names().toSet().size)
        val names = native.names()
        val loadFolder = names.indexOf("loadFolder")
        assertEquals("adoptFolder", names[loadFolder + 1])
    }

    private fun accounts(warnings: MutableList<String> = mutableListOf()): CaptureAccounts =
        CaptureAccounts(warnings::add, disk, storage = CaptureAccounts.NativeStorage(engine, warnings::add)).apply {
            load(directory)
        }

    private fun parsedLogin() = EngineParsed(1, "70001", null, false, true, null)

    @Test fun retainRunsAtTheThreeTrimSitesWithCurrentAndDirtyKept() {
        val store = accounts()
        native.calls.clear()
        store.apply(kr("login/top"), parsedLogin(), 10, engine)
        assertEquals(listOf("merge", "retain"), native.names())
        assertEquals(listOf(listOf("70001")), native.calls.filter { it.method == "retain" }.map { it.args[0] })
        native.calls.clear()
        store.save()
        assertEquals(listOf("saveState", "retain"), native.names())
        assertEquals(listOf("70001"), native.calls.last().args[0])
        native.calls.clear()
        native.queue("restore", r("restore.restored"))
        store.restoreResourceBaseline(0, "70001", engine)
        assertEquals(listOf("restore", "retain"), native.names())
        native.calls.clear()
        store.rename("70001", "x")
        store.accounts(1)
        store.friendTarget(kr("friend/top"), EngineParsed(2, null, "70001", false, false, null))
        assertTrue(native.calls.none { it.method == "retain" })
    }

    @Test fun keepHoldsEveryCurrentAndDirtyAccount() {
        val store = accounts()
        store.apply(kr("login/top"), parsedLogin(), 10, engine)
        store.save()
        val jpLogin = EngineParsed(2, "70002", null, false, true, null)
        store.apply("https://game.fate-go.jp/login/top", jpLogin, 20, engine)
        assertEquals(setOf("70001", "70002"), store.keep())
        assertEquals(listOf("70001", "70002"), native.calls.last { it.method == "retain" }.args[0])
    }

    @Test fun theEngineForgetsAnAccountOnlyAfterItsFolderIsGone() {
        val store = accounts()
        store.apply(kr("login/top"), parsedLogin(), 10, engine)
        store.save()
        val folder = File(directory, "accounts/70001")
        assertTrue(folder.isDirectory)
        val seen = mutableListOf<Boolean>()
        native.onCall =
            {
                if (it.method == "dropAccount" ||
                    it.method == "clearAccounts"
                ) {
                    seen += File(directory, "accounts/70001").exists()
                }
            }
        store.delete("70001")
        store.apply(kr("login/top"), parsedLogin(), 20, engine)
        store.save()
        store.clear()
        assertEquals(listOf(false, false), seen)
        assertEquals(listOf("dropAccount"), native.names().filter { it == "dropAccount" })
    }

    @Test fun aLeftoverFolderIsLoadedAndAdoptedBackToBack() {
        File(directory, "accounts/70001").mkdirs()
        File(directory, "accounts/70001/account-state.json").writeText("{}")
        val store = accounts()
        val names = native.names()
        assertEquals(listOf("open", "loadFolder", "adoptFolder"), names.take(3))
        assertTrue(native.calls[1].onDisk)
        assertFalse(native.calls[2].onDisk)
        assertTrue("70001" in store)
    }

    @Test fun anUnavailableEngineRecordsNothingCountsNothingAndSkipsTheLifecycle() {
        tracker()
        native.queue("parse", code(102))
        native.queue("status", r("status.unavailable"))
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        assertEquals(CaptureEngineUnavailable.Stopped("retain"), CaptureTracker.engineUnavailable.value)
        assertEquals(0, CaptureTracker.droppedCount.value)
        native.calls.clear()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        CaptureTracker.startRun("KR")
        CaptureTracker.endRunCollection()
        CaptureTracker.finishRun()
        CaptureTracker.discardRun()
        CaptureTracker.outsideScriptStart()
        CaptureTracker.serviceStop()
        CaptureTracker.delete()
        assertTrue(native.calls.isEmpty())
        assertTrue(CaptureTracker.accounts.value.isEmpty())
        assertEquals(0, CaptureTracker.droppedCount.value)
    }

    @Test fun anAccountTheIndexDidNotTakeIsMergedAgainAsOneTheIndexDoesNotHold() {
        tracker()
        val noSummary = r("merge.login").toString(Charsets.UTF_8)
            .replace(Regex("\"summary\":\\{[^}]*\\}"), "\"summary\":null").toByteArray()
        native.queue("merge", noSummary, r("merge.login"))
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        assertEquals(1, CaptureTracker.droppedCount(CaptureDropReason.HandlerFailure))
        assertTrue(CaptureTracker.accounts.value.isEmpty())
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        assertEquals(listOf(false, false), native.calls.filter { it.method == "merge" }.map { it.args[3] })
        assertEquals(1, CaptureTracker.droppedCount(CaptureDropReason.HandlerFailure))
        assertEquals(listOf("70001"), CaptureTracker.accounts.value.map { it.id })
    }

    @Test fun aStopInTheMiddleOfAResponseIsNotCountedAndReleasesTheHandle() {
        tracker()
        native.queue("merge", code(102))
        native.queue("status", r("status.unavailable"))
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        assertEquals(0, CaptureTracker.droppedCount.value)
        assertEquals(listOf("parse", "diagnose", "merge", "status"), native.names())
        assertEquals(CaptureEngineUnavailable.Stopped("retain"), CaptureTracker.engineUnavailable.value)
    }

    @Test fun responseSiteCodesAreCountedAndOutsideSiteCodesAreWarnings() {
        tracker()
        native.queue("merge", code(11))
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        assertEquals(1, CaptureTracker.droppedCount(CaptureDropReason.OutOfMemory))
        native.queue("merge", code(103))
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        assertEquals(1, CaptureTracker.droppedCount(CaptureDropReason.TooLarge))
        native.queue("merge", r("merge.tooLarge"))
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        assertEquals(2, CaptureTracker.droppedCount(CaptureDropReason.TooLarge))
        native.queue("merge", code(104))
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        assertEquals(1, CaptureTracker.droppedCount(CaptureDropReason.HandlerFailure))
        native.queue("outside", code(104))
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.queue("outside", code(101))
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        assertEquals(4, CaptureTracker.droppedCount.value)
        assertEquals(2, trackerWarnings.count { it.startsWith("outside log storage failed") })
        native.queue("merge", code(100))
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        assertEquals(2, CaptureTracker.droppedCount(CaptureDropReason.HandlerFailure))
        assertNull(CaptureTracker.engineUnavailable.value)
        assertEquals(7, native.calls.count { it.method == "release" })
    }

    @Test fun aSameReplyWithoutAHeldCopyIsReadAgain() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.calls.clear()
        native.queue("readState", r("readState.same"), r("readState.resident"))
        val state = CaptureTracker.loadState("70001")
        assertEquals(1800000010L, state!!.lastUpdateTime)
        assertEquals(
            listOf(listOf("70001", 0L, false), listOf("70001", 0L, false)),
            native.calls.filter { it.method == "readState" }.map { it.args },
        )
    }

    @Test fun aSnapshotReadKeepsNoDashboardCopyButALoadStateReadDoes() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.calls.clear()
        native.queue("readState", r("readState.resident"), r("readState.resident"), r("readState.same"))
        assertEquals(1800000010L, CaptureTracker.snapshot("70001")!!.second.lastUpdateTime)
        CaptureTracker.loadState("70001")
        assertEquals(1800000010L, CaptureTracker.loadState("70001")!!.lastUpdateTime)
        assertEquals(
            listOf(listOf("70001", 0L, false), listOf("70001", 0L, false), listOf("70001", 1L, false)),
            native.calls.filter { it.method == "readState" }.map { it.args },
        )
    }

    private fun missionReply(vararg tables: Pair<String, ByteArray>, disk: Boolean = false): ByteArray {
        val names = tables.joinToString(",") { (name, data) -> """["$name",${data.size}]""" }
        val kind = if (disk) """"disk","generation":null""" else """"resident","generation":2"""
        val header = """{"schema":1,"state":$kind,"snapshotTime":12,"lastUpdateTime":23,""" +
            """"serverTime":null,"loginResponse":0,"tables":[$names]}"""
        return tables.fold((header + "\n").encodeToByteArray()) { bytes, table -> bytes + table.second }
    }

    private fun numbers(rows: Int, vararg values: Long): ByteArray =
        java.nio.ByteBuffer.allocate(4 + values.size * 8).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            putInt(rows)
            values.forEach { putLong(it) }
        }.array()

    @Test fun runningDetailAndMissionsShareOneDiskReadIncludingMissionTimestamps() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.calls.clear()
        val events = """[{"eventId":7}]"""
        val missions = """[{"missionId":7001,"missionProgressType":3,"updatedAt":99}]"""
        val packet = missionReply(
            "userEvent" to events.encodeToByteArray(),
            "userEventMission" to missions.encodeToByteArray(),
            "i64le1.userEventMissionConditionDetail" to numbers(1, 9, 11),
            "i64le1.userQuest" to numbers(1, 71, 2, 5),
            disk = true,
        )
        native.queue("readEventState", r("readState.none"), packet, r("readState.none"), r("readState.unreadable"))
        val read = assertNotNull(CaptureTracker.runningMissions("70001"))
        assertEquals(events, read.info?.events)
        assertEquals(missions, read.info?.missions)
        assertSame(read.info?.missions, read.missions?.missions)
        assertEquals(99L, eventAccountData(assertNotNull(read.info), 7).missions.single().updatedAt)
        assertNull(read.info.quests)
        val progress = assertNotNull(eventMissionAccount(read.missions, setOf(71))).progress
        assertEquals(mapOf(7001 to 3), progress.missionStates)
        assertEquals(mapOf(9 to 11), progress.conditionProgress)
        assertEquals(mapOf(71 to 5), progress.questPhases)
        assertEquals(listOf(false, true), native.calls.map { it.onDisk })
        assertNull(CaptureTracker.runningMissions("70001"))
        assertEquals(listOf(false, true, false, true), native.calls.map { it.onDisk })
        assertTrue(native.calls.all { it.method == "readEventState" && it.args[3] == 8 && it.args[1] == 0L })
    }

    @Test fun oneTimestampedTableFeedsBothReadersWithoutDroppingDuplicatesOrWideValues() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        val payload = numbers(
            5,
            7001, 5, 99,
            7001, 3, 9_000_000_000L,
            -1, 2, 3,
            7022, Long.MAX_VALUE, Long.MIN_VALUE,
            8002, 7, 90,
        )
        val packed = "i64le1.userEventMissionStamp" to payload
        native.calls.clear()
        native.queue(
            "readEventState",
            missionReply("userEvent" to "[]".encodeToByteArray(), packed),
            missionReply(packed),
        )
        val read = assertNotNull(CaptureTracker.runningMissions("70001"))
        val info = assertNotNull(read.info)
        val missions = assertNotNull(read.missions)
        assertNull(info.missions)
        assertNull(missions.missions)
        assertSame(info.missionStamps, missions.rows?.missions)
        val entries = eventAccountData(info, 7).missions
        assertEquals(listOf(7001, 7001, 7022), entries.map { it.missionId })
        assertEquals(listOf(5, 3, Int.MAX_VALUE), entries.map { it.progressType })
        assertEquals(listOf(99L, 9_000_000_000L, Long.MIN_VALUE), entries.map { it.updatedAt })
        val states = mapOf(7001 to 3, 7022 to -1, 8002 to 7)
        assertEquals(states, assertNotNull(eventMissionAccount(missions, emptySet())).progress.missionStates)
        val noEvents = assertNotNull(CaptureTracker.runningMissions("70001"))
        assertNull(noEvents.info)
        assertEquals(states, assertNotNull(eventMissionAccount(noEvents.missions, emptySet())).progress.missionStates)
        assertEquals(listOf(8, 8), native.calls.map { it.args[3] })
    }

    @Test fun runningDetailAndSeparateMissionsRejectUnexpectedTables() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        val unexpected = missionReply("i64le1.userEventMissionStamp" to numbers(1, 7001, 2, 99))
        val absent = missionReply()
        native.calls.clear()
        val quest = missionReply("userQuest" to "[]".encodeToByteArray())
        native.queue("readEventState", unexpected, absent, quest, absent, unexpected, absent)
        assertNull(CaptureTracker.eventInfo("70001"))
        assertNull(CaptureTracker.eventInfo("70001"))
        assertNull(CaptureTracker.eventMissions("70001"))
        assertEquals(listOf(7, 1, 7, 1, 4, 2), native.calls.map { it.args[3] })
    }

    @Test fun anUnsupportedOrMalformedCombinedReadRestartsWithOnlyTheTwoExistingQueries() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        val detail = missionReply("userEvent" to "[]".encodeToByteArray())
        val progress = missionReply("i64le1.userEventMission" to numbers(1, 7, 3))
        val event = "userEvent" to "[{}]".encodeToByteArray()
        val bad = listOf(
            code(CaptureEngine.CODE_BAD_ARGUMENT),
            missionReply(event, "i64le1.userQuest" to numbers(4, 1, 2, 3)),
            missionReply(event, "i64le1.userEventMission" to numbers(1, 9, 2)),
            missionReply(event, "i64le1.userEventMissionStamp" to numbers(1, 7, 3)),
            missionReply(event, "userEventMissionStamp" to "[]".encodeToByteArray()),
            missionReply(
                event,
                "i64le1.userEventMissionStamp" to numbers(1, 7, 3, 12),
                "userEventMission" to "[]".encodeToByteArray(),
            ),
            missionReply(event, event),
            missionReply(event, "userSvt" to "[]".encodeToByteArray()),
            missionReply(event, "userQuest" to "[]".encodeToByteArray(), "i64le1.userQuest" to numbers(1, 7, 2, 1)),
        )
        for (reply in bad) {
            native.calls.clear()
            native.queue("readEventState", reply, detail, progress)
            val result = assertNotNull(CaptureTracker.runningMissions("70001"))
            assertEquals("[]", result.info?.events)
            assertEquals(mapOf(7 to 3), eventMissionAccount(result.missions, emptySet())?.progress?.missionStates)
            assertEquals(listOf(8, 1, 4), native.calls.map { it.args[3] })
        }
        native.calls.clear()
        native.queue("readEventState", code(CaptureEngine.CODE_BAD_ARGUMENT), detail)
        assertEquals("[]", CaptureTracker.eventInfo("70001")?.events)
        assertEquals(listOf(7, 1), native.calls.map { it.args[3] })
    }

    @Test fun aCombinedReadKeepsTheHeldGenerationAndNeverRetriesIoOrMissingAccounts() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.queue("readState", r("readState.resident"), r("readState.same"))
        val copy = CaptureTracker.loadState("70001")
        native.calls.clear()
        native.queue("readEventState", r("readState.same"), code(CaptureEngine.CODE_IO))
        val held = assertNotNull(CaptureTracker.runningMissions("70001"))
        assertEquals(copy?.rawTables?.get("userEvent"), held.info?.events)
        assertEquals(copy?.rawTables?.get("userEventMission"), held.missions?.missions)
        assertNull(CaptureTracker.runningMissions("70001"))
        assertNull(CaptureTracker.runningMissions("70002"))
        assertEquals(List(2) { listOf("70001", 1L, false, 8) }, native.calls.map { it.args })
        assertSame(copy, CaptureTracker.loadState("70001"))
    }

    @Test fun missionProgressCombinesPackedAndOriginalTablesWithoutLosingKotlinRules() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.calls.clear()
        val details = """[{"conditionDetailId":"7","progressNum":"9"},""" +
            """{"conditionDetailId":7,"progressNum":4},{"conditionDetailId":"""
        val reply = missionReply(
            "i64le1.userEventMission" to numbers(3, 8, 4, -1, 9, 8, 5),
            "userEventMissionConditionDetail" to details.encodeToByteArray(),
            "i64le1.userQuest" to numbers(4, 31, 12, -1, 32, 7, 4, 31, 2, 9, 33, 9000000000, 1),
        )
        native.queue("readEventState", reply)
        val tables = CaptureTracker.eventMissions("70001")
        assertEquals(23L, tables?.lastUpdateTime)
        val account = eventMissionAccount(tables, setOf(31, 33))!!
        assertEquals(12L, account.snapshotTime)
        assertEquals(mapOf(8 to 5), account.progress.missionStates)
        assertEquals(mapOf(7 to 9), account.progress.conditionProgress)
        assertEquals(mapOf(31 to 12, 33 to Int.MAX_VALUE), account.progress.questClears)
        assertEquals(mapOf(31 to 9, 33 to 1), account.progress.questPhases)
        assertEquals(mapOf(32 to 7), eventMissionAccount(tables, setOf(32))!!.progress.questClears)
        assertEquals(listOf("70001", 0L, false, 4), native.calls.single().args)
    }

    @Test fun malformedMissionProjectionsRetryOnlyTheOriginalQuery() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        val name = "i64le1.userEventMission"
        val valid = name to numbers(1, 8, 4)
        val original = missionReply(
            "userEventMission" to """[{"missionId":8,"missionProgressType":5}]""".encodeToByteArray(),
        )
        val packet = missionReply(valid)
        for (bad in listOf(
            code(CaptureEngine.CODE_BAD_ARGUMENT),
            packet.copyOf(packet.size - 1),
            packet + 0,
            missionReply(name to numbers(-1, 8, 4)),
            missionReply(name to numbers(1, 8, 4, 1)),
            missionReply(name to numbers(Int.MAX_VALUE)),
            missionReply(name to byteArrayOf(0)),
            missionReply(valid, valid),
            missionReply(valid, "userEventMission" to "[]".encodeToByteArray()),
            missionReply("i64le2.userEventMission" to valid.second),
            missionReply(valid, "i64le1.userQuest" to numbers(1, 4, 2)),
            missionReply(valid, "i64le1.userItem" to numbers(1, 1, 2)),
            missionReply(valid, "userQuest" to "[]".encodeToByteArray()).decodeToString()
                .replace("""["userQuest",2]""", """["userQuest",4294967298]""").encodeToByteArray(),
        )) {
            native.calls.clear()
            native.queue("readEventState", bad, original)
            val account = eventMissionAccount(CaptureTracker.eventMissions("70001"), emptySet())
            assertEquals(mapOf(8 to 5), account?.progress?.missionStates)
            assertEquals(listOf(4, 2), native.calls.map { it.args[3] })
        }
        native.calls.clear()
        native.queue("readEventState", packet, missionReply("i64le1.userQuest" to numbers(1, 7, 2, 3)))
        val restored = eventMissionAccount(CaptureTracker.eventMissions("70001"), emptySet())
        assertEquals(mapOf(8 to 4), restored?.progress?.missionStates)
        assertNull(CaptureTracker.eventMissions("70001"))
        assertEquals(listOf(4, 4), native.calls.map { it.args[3] })
    }

    @Test fun missionProjectionDoesNotRetryEngineFailuresOrKeepPartialReplies() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        val malformed = missionReply("i64le1.userEventMission" to numbers(1, 44))
        for (bad in listOf(code(CaptureEngine.CODE_IO), r("readState.unreadable"))) {
            native.calls.clear()
            native.queue("readEventState", bad)
            assertNull(CaptureTracker.eventMissions("70001"))
            assertEquals(4, native.calls.single().args[3])
        }
        native.calls.clear()
        native.queue("readEventState", malformed, r("readState.unreadable"))
        assertNull(CaptureTracker.eventMissions("70001"))
        assertEquals(listOf(4, 2), native.calls.map { it.args[3] })
    }

    @Test fun eventRetriesKeepTheirQueryAndNeverReplaceTheDashboard() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        val wrong = r("readState.same").decodeToString()
            .replace("\"generation\":1", "\"generation\":2").encodeToByteArray()
        val missions = """{"schema":1,"state":"disk","generation":null,"snapshotTime":12,"lastUpdateTime":23,
            "serverTime":null,"loginResponse":0,"tables":[["userEventMission",2]]}""".replace("\n", "") + "\n[]"
        native.queue("readState", r("readState.resident"), r("readState.same"))
        val dashboard = CaptureTracker.loadState("70001")!!
        native.calls.clear()
        native.queue("readEventState", wrong, r("readState.none"), missions.encodeToByteArray())
        val result = CaptureTracker.eventMissions("70001")!!
        assertEquals("[]", result.missions)
        assertEquals(12L, result.snapshotTime)
        assertEquals(23L, result.lastUpdateTime)
        assertEquals(listOf(1L, 0L, 0L), native.calls.map { it.args[1] })
        assertEquals(listOf(false, false, true), native.calls.map { it.onDisk })
        assertTrue(native.calls.all { it.method == "readEventState" && it.args[3] == 4 })
        assertSame(dashboard, CaptureTracker.loadState("70001"))
    }

    @Test fun anEventReadReusesOnlyConfirmedDataAndDoesNotReadADeletedAccount() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.queue("readState", r("readState.resident"))
        val dashboard = CaptureTracker.loadState("70001")!!
        native.calls.clear()
        native.queue("readEventState", r("readState.same"), r("readState.none"), r("readState.unreadable"))
        val tables = CaptureTracker.walkthroughNames("70001", "KR")!!
        assertEquals(listOf("70001", 1L, false, 5), native.calls.single().args)
        assertSame(dashboard.rawTables.getValue("userItem"), tables.state.rawTables.getValue("userItem"))
        CaptureTracker.releaseState("70001")
        assertNull(CaptureTracker.walkthroughNames("70001", "KR"))
        assertEquals(listOf(1L, 0L, 0L), native.calls.map { it.args[1] })
        CaptureTracker.delete("70001")
        native.calls.clear()
        assertNull(CaptureTracker.eventInfo("70001"))
        assertNull(CaptureTracker.walkthroughNames("70001", "JP"))
        assertTrue(native.calls.isEmpty())
    }

    @Test fun walkthroughNamesFilterOnlyTheJapaneseViewOfAHeldGeneration() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.queue("readState", r("readState.resident"), r("readState.same"))
        val dashboard = CaptureTracker.loadState("70001")!!
        val owned = dashboard.rawTables.getValue("userSvt")
        native.calls.clear()
        native.queue("readEventState", r("readState.same"), r("readState.same"))
        val jp = CaptureTracker.walkthroughNames("70001", "JP")!!
        val kr = CaptureTracker.walkthroughNames("70001", "KR")!!
        assertEquals(dashboard.rawTables - "userSvt", jp.state.rawTables)
        assertSame(owned, kr.state.rawTables["userSvt"])
        assertEquals(listOf(6, 5), native.calls.map { it.args[3] })
        assertTrue(native.calls.all { it.args[1] == 1L })
        assertSame(dashboard, CaptureTracker.loadState("70001"))
        assertSame(owned, dashboard.rawTables["userSvt"])
    }

    @Test fun walkthroughNamesRetryOnlyTheLegacyNameQueryAndKeepTheDiskMode() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        val original = r("readState.resident")
        for ((server, query) in listOf("KR" to 5, "JP" to 6)) {
            for (bad in listOf(code(CaptureEngine.CODE_BAD_ARGUMENT), original.copyOf(original.size - 1))) {
                native.calls.clear()
                native.queue("readEventState", r("readState.none"), bad, original)
                val result = CaptureTracker.walkthroughNames("70001", server)!!
                assertEquals(server == "KR", "userSvt" in result.state.rawTables)
                assertTrue("userItem" in result.state.rawTables)
                assertEquals(listOf(query, query, 3), native.calls.map { it.args[3] })
                assertEquals(listOf(false, true, true), native.calls.map { it.onDisk })
                assertTrue(native.calls.all { it.method == "readEventState" && it.args[0] == "70001" })
            }
        }
        native.calls.clear()
        native.queue("readEventState", original)
        assertTrue("userSvt" in CaptureTracker.walkthroughNames("70001", "other")!!.state.rawTables)
        assertEquals(3, native.calls.single().args[3])
    }

    @Test fun walkthroughNamesStopAtEngineErrorsOrAFailedLegacyRead() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        for (bad in listOf(code(CaptureEngine.CODE_IO), r("readState.unreadable"))) {
            native.calls.clear()
            native.queue("readEventState", bad)
            assertNull(CaptureTracker.walkthroughNames("70001", "JP"))
            assertEquals(6, native.calls.single().args[3])
        }
        native.calls.clear()
        native.queue("readEventState", code(CaptureEngine.CODE_BAD_ARGUMENT), byteArrayOf(0, 1))
        assertNull(CaptureTracker.walkthroughNames("70001", "KR"))
        assertEquals(listOf(5, 3), native.calls.map { it.args[3] })
    }

    @Test fun snapshotsBorrowOnlyTheMatchingDashboardGenerationAndReleaseIt() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.calls.clear()
        native.queue(
            "readState",
            r("readState.resident"),
            r("readState.same"),
            r("readState.same"),
            r("readState.none"),
            r("readState.disk"),
        )
        val dashboard = CaptureTracker.loadState("70001")!!
        val (id, snapshot) = CaptureTracker.snapshot()!!
        assertEquals("70001", id)
        assertEquals(dashboard, snapshot)
        assertNotSame(dashboard.rawTables, snapshot.rawTables)
        assertFailsWith<UnsupportedOperationException> { (dashboard.rawTables as MutableMap<*, *>).clear() }
        assertSame(dashboard, CaptureTracker.loadState(id))
        CaptureTracker.releaseState(id)
        assertEquals(1800000070L, CaptureTracker.snapshot(id)!!.second.lastUpdateTime)
        assertEquals(listOf(0L, 1L, 1L, 0L, 0L), native.calls.filter { it.method == "readState" }.map { it.args[1] })
    }

    @Test fun aSnapshotMissReadsFreshDataWithoutInstallingItAndFallsBackAfterEviction() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.calls.clear()
        val changed = r("readState.resident").decodeToString()
            .replace("\"generation\":1", "\"generation\":2")
            .replace("\"lastUpdateTime\":1800000010", "\"lastUpdateTime\":1800000030").encodeToByteArray()
        native.queue("readState", r("readState.resident"), changed, r("readState.none"), r("readState.disk"))
        CaptureTracker.loadState("70001")
        assertEquals(1800000030L, CaptureTracker.snapshot("70001")!!.second.lastUpdateTime)
        assertEquals(1800000070L, CaptureTracker.snapshot("70001")!!.second.lastUpdateTime)
        assertEquals(
            listOf(0L to false, 1L to false, 1L to false, 1L to true),
            native.calls.filter { it.method == "readState" }.map { it.args[1] to it.args[2] },
        )
    }

    @Test fun aRepeatedSameReplyAfterAnUnconditionalReadCannotExposeAnOldSnapshot() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.calls.clear()
        val wrong = r("readState.same").decodeToString()
            .replace("\"generation\":1", "\"generation\":2").encodeToByteArray()
        native.queue("readState", r("readState.resident"), wrong, r("readState.same"), wrong, r("readState.disk"))
        CaptureTracker.loadState("70001")
        assertNull(CaptureTracker.snapshot("70001"))
        assertEquals(1800000070L, CaptureTracker.snapshot("70001")!!.second.lastUpdateTime)
        assertEquals(listOf(0L, 1L, 0L, 1L, 0L), native.calls.filter { it.method == "readState" }.map { it.args[1] })
    }

    @Test fun aSnapshotForAnotherAccountNeverSendsTheDashboardGeneration() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.queue("parse", r("parse.login").decodeToString().replace("70001", "70002").encodeToByteArray())
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(2), null)
        native.calls.clear()
        val other = r("readState.resident").decodeToString().replace("70001", "70002").encodeToByteArray()
        native.queue("readState", r("readState.resident"), other, r("readState.same"))
        val dashboard = CaptureTracker.loadState("70001")
        val snapshot = CaptureTracker.snapshot("70002")!!
        assertEquals("70002", snapshot.first)
        assertTrue(snapshot.second.rawTables.getValue("userGame").contains("70002"))
        assertSame(dashboard, CaptureTracker.loadState("70001"))
        assertEquals(listOf(0L, 0L, 1L), native.calls.filter { it.method == "readState" }.map { it.args[1] })
    }

    @Test fun aStructuredServerTimeIsReadIndependentlyForASnapshot() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.calls.clear()
        val structured = r("readState.resident").decodeToString()
            .replace("\"serverTime\":1800000000", "\"serverTime\":[1800000000]").encodeToByteArray()
        native.queue("readState", structured, structured)
        val dashboard = CaptureTracker.loadState("70001")!!
        val snapshot = CaptureTracker.snapshot()!!.second
        assertEquals(dashboard, snapshot)
        assertNotSame(dashboard.serverTime, snapshot.serverTime)
        assertEquals(listOf(0L, 0L), native.calls.filter { it.method == "readState" }.map { it.args[1] })
    }

    @Test fun aReleaseDuringLoadPreventsAClosedDashboardFromBeingRetainedAgain() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.calls.clear()
        native.queue(
            "readState",
            r("readState.resident"),
            r("readState.resident"),
            r("readState.resident"),
            r("readState.same"),
        )
        native.onCall = { if (it.method == "readState") CaptureTracker.releaseState("70001") }
        assertEquals(1800000010L, CaptureTracker.loadState("70001")!!.lastUpdateTime)
        native.onCall = {}
        assertEquals(1800000010L, CaptureTracker.snapshot("70001")!!.second.lastUpdateTime)
        native.onCall = { if (it.method == "readState") CaptureTracker.releaseState("70002") }
        val fresh = CaptureTracker.loadState("70001")
        native.onCall = {}
        assertEquals(fresh, CaptureTracker.snapshot("70001")!!.second)
        assertEquals(listOf(0L, 0L, 0L, 1L), native.calls.filter { it.method == "readState" }.map { it.args[1] })
    }

    @Test fun anEngineResetInvalidatesADashboardLoadEvenIfTheSameEngineIsSelectedAgain() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.calls.clear()
        native.queue("readState", r("readState.resident"), r("readState.resident"))
        native.onCall = {
            if (it.method == "readState") {
                CaptureTracker.core = KotlinCaptureCore()
                CaptureTracker.core = CaptureTracker.NativeCore(engine)
            }
        }
        CaptureTracker.loadState("70001")
        native.onCall = {}
        assertEquals(1800000010L, CaptureTracker.snapshot("70001")!!.second.lastUpdateTime)
        assertEquals(listOf(0L, 0L), native.calls.filter { it.method == "readState" }.map { it.args[1] })
    }

    @Test fun aLateDashboardLoadCannotReplaceANewerLoad() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        native.calls.clear()
        fun next(reply: String) = r(reply).decodeToString()
            .replace("\"generation\":1", "\"generation\":2")
            .replace("\"lastUpdateTime\":1800000010", "\"lastUpdateTime\":1800000030").encodeToByteArray()

        native.queue("readState", next("readState.resident"), r("readState.resident"), next("readState.same"))
        native.onCall = {
            if (it.method == "readState") {
                native.onCall = {}
                assertEquals(1800000030L, CaptureTracker.loadState("70001")!!.lastUpdateTime)
            }
        }
        assertEquals(1800000010L, CaptureTracker.loadState("70001")!!.lastUpdateTime)
        assertEquals(1800000030L, CaptureTracker.snapshot("70001")!!.second.lastUpdateTime)
        assertEquals(listOf(0L, 0L, 2L), native.calls.filter { it.method == "readState" }.map { it.args[1] })
    }

    @Test fun aDashboardReadFinishingAfterAnEngineSwapCannotReuseTheOldGeneration() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        val other = FakeEngineNative(disk)
        native.queue("readState", r("readState.resident"))
        native.onCall = { call ->
            if (call.method ==
                "readState"
            ) {
                CaptureTracker.core = CaptureTracker.NativeCore(CaptureEngine(true, other, disk))
            }
        }
        CaptureTracker.loadState("70001")
        other.queue("readState", r("readState.none"), r("readState.disk"))
        assertEquals(1800000070L, CaptureTracker.snapshot()!!.second.lastUpdateTime)
        assertEquals(listOf(0L, 0L), other.calls.filter { it.method == "readState" }.map { it.args[1] })
    }

    @Test fun aMissingGenerationCannotBeConfirmedByTheZeroSentinel() {
        tracker()
        CaptureTracker.onGameResponse(kr("login/top"), byteArrayOf(1), null)
        val noGeneration = r("readState.resident").decodeToString().replace("\"generation\":1", "\"generation\":0")
        val same = r("readState.same").decodeToString().replace("\"generation\":1", "\"generation\":0")
        native.queue("readState", noGeneration.encodeToByteArray(), same.encodeToByteArray(), r("readState.disk"))
        CaptureTracker.loadState("70001")
        assertEquals(1800000070L, CaptureTracker.snapshot()!!.second.lastUpdateTime)
    }

    @Test fun stoppingCollectionGoesOnWhenTheRunCallFails() {
        tracker()
        CaptureTracker.setRunning(true)
        for (failure in listOf(code(100), code(11), "x{".toByteArray(), r("runStart.failure"))) {
            native.calls.clear()
            native.queue("runSetRunning", failure)
            CaptureTracker.setRunning(false)
            assertFalse(CaptureTracker.running.value)
            assertTrue("outsideSetRunning" in native.names(), native.names().toString())
            CaptureTracker.setRunning(true)
            assertTrue(CaptureTracker.running.value)
        }
        assertEquals(4, trackerWarnings.count { it.startsWith("the capture engine failed") })
        assertEquals(0, CaptureTracker.droppedCount.value)
    }

    @Test fun aStopRaceInDropAccountOrClearAccountsIsANoOp() {
        val warnings = mutableListOf<String>()
        val store = accounts(warnings)
        store.apply(kr("login/top"), parsedLogin(), 10, engine)
        store.save()
        native.queue("dropAccount", code(102))
        native.queue("status", r("status.unavailable"))
        store.delete("70001")
        assertFalse(File(directory, "accounts/70001").exists())
        assertFalse("70001" in store)
        val otherNative = FakeEngineNative(disk)
        val other = CaptureEngine(true, otherNative, disk)
        val second = CaptureAccounts(
            warnings::add,
            disk,
            storage = CaptureAccounts.NativeStorage(other, warnings::add),
        ).apply {
            load(directory)
        }
        second.apply(kr("login/top"), parsedLogin(), 10, other)
        second.save()
        otherNative.queue("clearAccounts", code(102))
        otherNative.queue("status", r("status.unavailable"))
        second.clear()
        assertFalse(File(directory, "accounts").exists())
        assertEquals(CaptureEngineUnavailable.Stopped("retain"), other.unavailable.value)
        assertTrue(second.ids.isEmpty())
        assertTrue(warnings.isEmpty(), warnings.toString())
    }

    @Test fun aFailedEffectAsksWhereItStoppedAndPublishesWhenThatFails() {
        tracker()
        native.queue("outside", r("outside.open"))
        native.queue("effect", code(104))
        native.queue("stoppedAt", r("stoppedAt.notOk"))
        CaptureTracker.onGameResponse(kr("item/use"), byteArrayOf(1), null)
        val after = native.names().dropWhile { it != "outside" }
        assertEquals(
            listOf("outside", "saveState", "retain", "effect", "stoppedAt", "outsidePublish", "release"),
            after,
        )
        assertEquals(2, native.calls.single { it.method == "stoppedAt" }.args[0])
        assertTrue(trackerWarnings.contains("outside log storage failed: stopped"))
    }

    @Test fun aUsedPeriodIdIsNotOfferedAgainWhenAskingWhereAFailedEffectStoppedFails() {
        tracker()
        native.queue("outside", r("outside.open"), r("outside.quiet"))
        native.queue("effect", code(104))
        native.queue("stoppedAt", code(11))
        CaptureTracker.onGameResponse(kr("item/use"), byteArrayOf(1), null)
        CaptureTracker.onGameResponse(kr("item/use"), byteArrayOf(1), null)
        assertEquals(1, native.calls.count { it.method == "stoppedAt" })
        assertEquals(0, native.calls.count { it.method == "outsidePublish" })
        val offered = native.calls.filter { it.method == "outside" }.map { it.args[3] }
        assertEquals(2, offered.size)
        assertTrue(offered[0] != offered[1], offered.toString())
    }
}
