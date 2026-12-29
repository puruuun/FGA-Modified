package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.CapturedBattle
import io.github.fate_grand_automata.scripts.capture.ChaldeaExport
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal object HostEngine {
    val path: String? = System.getenv("FGA_C2_ENGINE_LIB")
    private val loaded: String? by lazy {
        try {
            System.load(File(path!!).absolutePath)
            null
        } catch (error: UnsatisfiedLinkError) {
            error.message ?: error.toString()
        }
    }

    val native = object : CaptureEngineNative by RustCaptureEngineNative {
        override fun loadLibrary(): String? = loaded
    }

    val parserNative = object : CaptureNative by RustCaptureNative {
        override fun loadLibrary(): String? = loaded
    }
}

internal class TrackerDriver(
    private val root: File,
    private val engineCore: Boolean,
    private val disk: RecordingDisk,
    exact: Boolean = false,
    native: CaptureEngineNative = HostEngine.native,
) {
    class Step(val name: String, val record: Map<String, String>, val switches: Int)

    private val captureDir = File(root, "capture")
    private val filesDir = File(root, "files")
    private var time = 0L
    private var sequence = 0L
    private var periods = 0
    private val pending = LinkedHashMap<Long, Triple<Long, Long, () -> Unit>>()
    private val stash = mutableMapOf<String, ByteArray>()
    val warnings = mutableListOf<String>()
    private var sessionStarted = false
    private var token = 0L
    val engine = CaptureEngine(true, native, disk).also { it.exact = exact }
    private val parser = RustCaptureParser(true, HostEngine.parserNative)
    val steps = mutableListOf<Step>()

    private val scheduler = object : CaptureScheduler {
        override fun execute(task: () -> Unit) = task()
        override fun schedule(delaySeconds: Long, task: () -> Unit): () -> Unit {
            val key = ++sequence
            pending[key] = Triple(time + delaySeconds, key, task)
            return { pending.remove(key) }
        }
    }

    private fun install() {
        CaptureTracker.scheduler = scheduler
        CaptureTracker.diskRunner = disk
        CaptureTracker.warned = { warnings += "t=$time $it" }
        CaptureTracker.clockSeconds = { time }
        CaptureTracker.periodId = { "period-${++periods}" }
        CaptureTracker.parser = parser
        CaptureTracker.core = if (engineCore) CaptureTracker.NativeCore(engine) else KotlinCaptureCore()
    }

    private fun newProcess() {
        pending.clear()
        sessionStarted = false
        if (engineCore && engine.available()) {
            engine.outsideClear()
            engine.outsideSetRunning(false, time)
            engine.outsideScriptEnd()
            engine.runDiscard()
            engine.clearAccounts()
        }
        OutsideLogRepository.resetForTest()
        CaptureTracker.restartForTest()
        install()
        CaptureTracker.initAt(captureDir, filesDir) { 100 }
    }

    private fun privateCall(name: String, vararg args: Any?) {
        val method = CaptureTracker::class.java.declaredMethods.first {
            it.name == name &&
                it.parameterCount == args.size
        }
        method.isAccessible = true
        method.invoke(CaptureTracker, *args)
    }

    private fun drain(upTo: Long) {
        while (true) {
            val next =
                pending.values.filter { it.first <= upTo }.minWithOrNull(compareBy({ it.first }, { it.second }))
                    ?: return
            pending.remove(next.second)
            time = next.first
            val before = disk.switches
            next.third()
            steps += snapshot("autoSave", before)
        }
    }

    fun run(flow: List<FlowStep>) {
        install()
        for (step in flow) {
            drain(step.time)
            time = step.time
            val before = disk.switches
            val name = when (step) {
                is Respond -> {
                    token = CaptureTracker.battleInbox.token()
                    CaptureTracker.onGameResponse(step.target, step.payload, step.encoding)
                    "respond ${CaptureNames.path(step.target)}"
                }

                is Op -> operate(step)
            }
            steps += snapshot(name, before)
        }
        steps += finalRecord()
    }

    private val extra = mutableMapOf<String, String>()

    private fun operate(op: Op): String {
        fun arg(key: String, default: String? = null) = op.args[key] ?: default ?: error("missing argument $key")
        when (op.name) {
            "appStart" -> newProcess()

            "captureOn" -> CaptureTracker.setRunning(true)

            "captureOff" -> CaptureTracker.setRunning(false)

            "serviceStop" -> CaptureTracker.serviceStop()

            "scriptStart" -> {
                val battle = arg("battle", "true") == "true"
                val server = arg("server", "KR")
                CaptureTracker.discardRun()
                CaptureTracker.outsideScriptStart(battle, server)
                if (battle && arg("startRun", "true") == "true") CaptureTracker.startRun(server)
            }

            "startRunSession" -> {
                val server = arg("server", "KR")
                if (arg("once", "false") != "true" || (!sessionStarted && CaptureTracker.currentIdOf(server) != null)) {
                    CaptureTracker.startRun(server)
                    sessionStarted = true
                }
            }

            "scriptEnd" -> CaptureTracker.endRunCollection()

            "finishRun" -> {
                val entry = CaptureTracker.finishRun(entry(arg("timesRan", "1").toInt()))
                extra["gains"] = entry.gains.toString()
                extra["entryAccount"] = "${entry.accountId} ${entry.accountName}"
            }

            "discardRun" -> CaptureTracker.discardRun()

            "deleteAccount" -> CaptureTracker.delete(arg("id"))

            "deleteAll" -> CaptureTracker.delete()

            "deleteOutsideEntry" -> CaptureTracker.deleteOutsideEntry(arg("id"))

            "clearOutsideEntries" -> CaptureTracker.clearOutsideEntries()

            "rename" -> CaptureTracker.rename(arg("id"), arg("name"))

            "save" -> {
                privateCall("save", op.args["id"])
            }

            "flush" -> {
                pending.clear()
                privateCall("save", null)
            }

            "tick" -> Unit

            "stashFile" -> stash[arg("slot")] = File(root, arg("path")).readBytes()

            "unstashFile" -> File(root, arg("path")).writeBytes(stash.getValue(arg("slot")))

            else -> error("unknown op ${op.name}")
        }
        return op.name
    }

    private fun entry(timesRan: Int) = BattleLogEntry(
        "entry", time * 1000, "config", "reason", "reason", timesRan, null, 0, 0, 0, 0, 0, 0L, 0L, 0, 0.0, 0,
    )

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
        "%02x".format(it)
    }

    private fun files(): Map<String, String> = root.walkTopDown().filter { it.isFile }
        .associate { it.relativeTo(root).invariantSeparatorsPath to sha(it.readBytes()) }.toSortedMap()

    @Suppress("UNCHECKED_CAST")
    private fun battles(): String {
        val field = CaptureBattleInbox::class.java.getDeclaredField("results").apply { isAccessible = true }
        val results = field.get(CaptureTracker.battleInbox) as ArrayDeque<Pair<Long, CapturedBattle?>>
        return results.filter { it.first > token }.map { it.second }.toString().also {
            token =
                CaptureTracker.battleInbox.token()
        }
    }

    private fun snapshot(name: String, before: Int): Step {
        val record = sortedMapOf<String, String>()
        files().forEach { (path, hash) -> record["file $path"] = hash }
        record["accounts"] = CaptureTracker.accountSummaries(time).toString()
        record["current"] =
            "${CaptureTracker.currentId.value} KR=${CaptureTracker.currentIdOf(
                "KR",
            )} JP=${CaptureTracker.currentIdOf("JP")}"
        record["open"] = CaptureTracker.openOutsideEntries.value.toString()
        record["outsideLog"] = OutsideLogRepository.entries.value.toString()
        record["battles"] = battles()
        record["dropped"] = CaptureTracker.droppedCounts.value.toSortedMap().toString()
        record["warnings"] = warnings.toString()
        extra.forEach { (k, v) -> record[k] = v }
        extra.clear()
        return Step(name, record, disk.switches - before)
    }

    private fun finalRecord(): Step {
        val record = sortedMapOf<String, String>()
        for (account in CaptureTracker.accountSummaries(time)) {
            record["state ${account.id}"] =
                CaptureTracker.snapshot(account.id)?.second?.let { ChaldeaExport.body(it).toString() }.toString()
        }
        return Step("final", record, 0)
    }
}

// #952, docs/qa/capture-c2.md
class CaptureEngineEqualityTest {
    @TempDir lateinit var directory: File

    private val previousScheduler = CaptureTracker.scheduler
    private val previousDisk = CaptureTracker.diskRunner
    private val previousClock = CaptureTracker.clockSeconds
    private val previousPeriodId = CaptureTracker.periodId
    private val previousParser = CaptureTracker.parser
    private val previousCore = CaptureTracker.core

    @AfterEach fun restore() {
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

    class Compared(
        val steps: Int,
        val differences: List<String>,
        val switchDifferences: List<String>,
        val files: Int,
        val switches: Int,
        val parses: Int,
    )

    class Side(val name: String, val engineCore: Boolean, val exact: Boolean)

    private val kotlinSide = Side("kotlin", false, false)

    private fun compare(
        label: String,
        flow: List<FlowStep>,
        index: Int,
        showValues: Boolean,
        exact: Boolean = false,
        left: Side = kotlinSide,
        right: Side = Side("engine", true, exact),
    ): Compared {
        val kotlin = TrackerDriver(File(directory, "k$index"), left.engineCore, RecordingDisk(), left.exact)
            .also { it.run(flow) }
        val engine = TrackerDriver(File(directory, "e$index"), right.engineCore, RecordingDisk(), right.exact)
            .also { it.run(flow) }
        if (left.engineCore) assertEquals(null, kotlin.engine.unavailable.value, label)
        assertEquals(null, engine.engine.unavailable.value, label)
        val differences = mutableListOf<String>()
        val switches = mutableListOf<String>()
        if (kotlin.steps.size !=
            engine.steps.size
        ) {
            differences += "$label: ${kotlin.steps.size} steps against ${engine.steps.size}"
        }
        for ((n, pair) in kotlin.steps.zip(engine.steps).withIndex()) {
            val (k, e) = pair
            if (k.name != e.name) differences += "$label #$n: step ${k.name} against ${e.name}"
            for (key in (k.record.keys + e.record.keys).toSortedSet()) {
                val a = k.record[key]
                val b = e.record[key]
                if (a != b) {
                    differences += if (showValues) {
                        "$label #$n ${k.name} $key:\n  ${left.name}=$a\n  ${right.name}=$b"
                    } else {
                        "$label #$n ${k.name} $key"
                    }
                }
            }
            if (k.switches != e.switches) {
                switches += "$label #$n ${k.name}: ${left.name}=${k.switches} ${right.name}=${e.switches}"
            }
        }
        File(directory, "k$index").deleteRecursively()
        File(directory, "e$index").deleteRecursively()
        val files =
            engine.steps.filter {
                it.name != "final"
            }.maxOfOrNull { s -> s.record.keys.count { it.startsWith("file ") } }
                ?: 0
        return Compared(
            kotlin.steps.size,
            differences,
            switches,
            files,
            engine.steps.sumOf {
                it.switches
            },
            engine.steps.count { it.name.startsWith("respond") },
        )
    }

    private fun report(kind: String, results: List<Compared>) {
        println(
            "C2-5b EQUALITY $kind flows=${results.size} steps=${results.sumOf { it.steps }} " +
                "differences=${results.sumOf {
                    it.differences.size
                }} switchDifferences=${results.sumOf { it.switchDifferences.size }} " +
                "responses=${results.sumOf {
                    it.parses
                }} maxFiles=${results.sumOf { it.files }} switches=${results.sumOf { it.switches }}",
        )
        results.flatMap { it.differences }.forEach { println("DIFF $it") }
        results.flatMap { it.switchDifferences }.forEach { println("SWITCH $it") }
    }

    @Test fun syntheticFlowsGiveTheSameFilesAndStateOnBothCores() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val results = SyntheticFlows.all.mapIndexed { i, build ->
            val flow = build()
            compare(flow.name, flow.steps, i, showValues = true)
        }
        report("synthetic", results)
        assertEquals(16, results.size)
        assertEquals(emptyList(), results.flatMap { it.differences })
        assertEquals(emptyList(), results.flatMap { it.switchDifferences })
    }

    @Test fun syntheticFlowsGiveTheSameFilesAndStateWithTheFastRepliesOff() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val results = SyntheticFlows.all.mapIndexed { i, build ->
            val flow = build()
            compare(flow.name, flow.steps, i, showValues = true, exact = true)
        }
        report("synthetic exact", results)
        assertEquals(16, results.size)
        assertEquals(emptyList(), results.flatMap { it.differences })
        assertEquals(emptyList(), results.flatMap { it.switchDifferences })
    }

    @Test fun aLargeServantTableGivesTheSameFilesAndStateOnBothCoresWithTheSwitchOffAndOn() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val flow = SyntheticFlows.largeServantTable()
        val results = listOf(false, true).mapIndexed { i, exact ->
            compare(flow.name, flow.steps, 40 + i, showValues = true, exact = exact)
        }
        report("large table", results)
        assertEquals(emptyList(), results.flatMap { it.differences })
        assertEquals(emptyList(), results.flatMap { it.switchDifferences })
    }

    @Test fun everySyntheticFlowGivesTheSameFilesAndStateWithAndWithoutTheRowIndex() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val flows = SyntheticFlows.all + SyntheticFlows.largeServantTable
        val results = flows.mapIndexed { i, build ->
            val flow = build()
            compare(
                flow.name,
                flow.steps,
                60 + i,
                showValues = true,
                left = Side("index", true, false),
                right = Side("exact", true, true),
            )
        }
        report("index against exact", results)
        assertEquals(17, results.size)
        assertEquals(emptyList(), results.flatMap { it.differences })
        assertEquals(emptyList(), results.flatMap { it.switchDifferences })
    }

    @Test fun eventQueriesUseTheSameTablesAndTimesAcrossTheNativeBoundary() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val engine = CaptureEngine(true, HostEngine.native, RecordingDisk())
        engine.open(directory)
        val id = "70001"
        val original = AccountState(
            mapOf(
                "userEvent" to """[{"eventId":81}]""",
                "userQuest" to """[{"questId":23}]""",
                "userEventMission" to """[{"missionId":52}]""",
                "userSvt" to """[{"name":"테스트・テスト"}]""",
                "userGame" to """[{"userId":"70001"}]""",
            ),
            "[{}]",
            JsonPrimitive(42),
            100,
            200,
        )
        val file = File(directory, "accounts/$id/account-state.json")
        file.parentFile!!.mkdirs()
        file.outputStream().use { original.writeTo(it) }
        val expected = mapOf(
            EventQuery.Info to setOf("userEvent", "userQuest", "userEventMission"),
            EventQuery.Missions to setOf("userQuest", "userEventMission"),
            EventQuery.Names to setOf("userSvt"),
        )
        engine.dropAccount(id)
        try {
            for (disk in listOf(true, false)) {
                if (!disk) assertEquals(true to false, engine.prefetch(id))
                for ((query, keys) in expected) {
                    val read = engine.readState(id, null, disk, query) as EngineState.Read
                    assertEquals(disk, read.generation == null)
                    assertEquals(original.rawTables.filterKeys { it in keys }, read.state.rawTables)
                    assertEquals("", read.state.rawLoginResponse)
                    assertEquals(null, read.state.serverTime)
                    assertEquals(original.snapshotTime, read.state.snapshotTime)
                    assertEquals(original.lastUpdateTime, read.state.lastUpdateTime)
                }
                assertEquals(original, (engine.readState(id, null, disk) as EngineState.Read).state)
            }
        } finally {
            engine.dropAccount(id)
        }
    }

    @Test fun walkthroughNameQueriesKeepTheSameListsAndOriginalState() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val engine = CaptureEngine(true, HostEngine.native, RecordingDisk())
        engine.open(directory)
        val id = "70001"
        val owned = """[{"id":6,"svtId":42},{"id":7,"svtId":42},{"id":8,"svtId":87}]"""
        val original = AccountState(
            mapOf("userSvt" to owned, "userItem" to """[{"itemId":8}]""", "userQuest" to "[]"),
            "[{}]",
            JsonPrimitive(42),
            100,
            200,
        )
        val file = File(directory, "accounts/$id/account-state.json")
        file.parentFile!!.mkdirs()
        file.outputStream().use { original.writeTo(it) }
        fun resolve(tag: String, state: AccountState, jp: Boolean): Pair<GameNameMap, List<String>> {
            val urls = mutableListOf<String>()
            val cache = GameNames(File(directory, tag), { url ->
                urls += url
                when {
                    "/KR/basic_servant" in url -> """[{"id":42,"name":"KR servant"}]"""
                    "/JP/basic_equip" in url -> """[{"id":87,"name":"JP card"}]"""
                    else -> """[{"id":8,"name":"Item"}]"""
                }
            }, { 1000 }, { false })
            return runBlocking { cache.dashboard(listOf(state), jp) } to urls
        }
        engine.dropAccount(id)
        try {
            for (disk in listOf(true, false)) {
                if (!disk) assertEquals(true to false, engine.prefetch(id))
                fun read(query: EventQuery?) = engine.readState(id, null, disk, query) as EngineState.Read
                val legacy = read(EventQuery.Names)
                assertEquals(original.rawTables - "userQuest", legacy.state.rawTables)
                for (query in listOf(EventQuery.NamesKr, EventQuery.NamesJp)) {
                    val jp = query == EventQuery.NamesJp
                    val result = read(query)
                    val kept = legacy.state.rawTables - "userSvt"
                    val expected = if (jp) kept else kept + ("userSvt" to """[{"svtId":42},{"svtId":87}]""")
                    assertEquals(legacy.state.withRawTables(expected), result.state)
                    assertEquals(legacy.generation, result.generation)
                    if (!disk) {
                        val same = engine.readState(id, legacy.generation, false, query)
                        assertTrue(same is EngineState.Same && same.generation == legacy.generation)
                        val resolved = resolve("after-$query", result.state, jp)
                        assertEquals(resolve("before-$query", legacy.state, jp), resolved)
                        assertEquals("KR servant", resolved.first.servants[42])
                        assertEquals("JP card", resolved.first.equips[87])
                    }
                }
                assertEquals(legacy.state, read(EventQuery.Names).state)
                assertEquals(original, read(null).state)
            }
        } finally {
            engine.dropAccount(id)
        }
    }

    @Test fun missionColumnsKeepRawResultsOnDiskAndInMemory() {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val engine = CaptureEngine(true, HostEngine.native, RecordingDisk())
        engine.open(directory)
        val id = "70001"
        val state = AccountState(
            mapOf(
                "userEvent" to """[{"eventId":7}]""",
                "userEventMission" to
                    """[{"missionId":7001,"missionProgressType":4,"updatedAt":87},{"missionId":7001,"missionProgressType":5}]""",
                "userEventMissionConditionDetail" to
                    """[{"conditionDetailId":3,"missionTargetId":1,"progressNum":9000000000},""" +
                    """{"conditionDetailId":3,"missionTargetId":2,"progressNum":7}]""",
                "userQuest" to """[{"questId":7,"clearNum":4,"questPhase":1},{"questId":7,"questPhase":2}]""",
                "userItem" to """[{"itemId":4,"num":1}]""",
            ),
            "[{}]",
            JsonPrimitive(42),
            100,
            200,
        )
        val file = File(directory, "accounts/$id/account-state.json")
        file.parentFile!!.mkdirs()
        file.outputStream().use { state.writeTo(it) }
        val raw = eventMissionRawTables(state)
        engine.dropAccount(id)
        try {
            for (disk in listOf(true, false)) {
                if (!disk) assertEquals(true to false, engine.prefetch(id))
                val result = engine.readState(id, null, disk, EventQuery.MissionProgress) as EngineState.Read
                assertTrue(result.state.rawTables.isEmpty())
                val packed = eventMissionRawTables(result.state, result.missionRows)
                assertEquals(200L, packed?.lastUpdateTime)
                val joined = engine.readState(id, null, disk, EventQuery.RunningMissions) as EngineState.Read
                assertEquals(EventQuery.RunningMissions, joined.query)
                assertTrue(joined.missionRows?.stamps != null)
                val info = eventInfoRawTables(joined.state, joined.missionRows)!!
                val plain = engine.readState(id, null, disk, EventQuery.Running) as EngineState.Read
                assertEquals(EventQuery.Running, plain.query)
                assertTrue("userQuest" !in plain.state.rawTables)
                val expected = eventAccountData(eventInfoRawTables(state)!!, 7)
                assertEquals(expected, eventAccountData(info, 7))
                assertEquals(expected, eventAccountData(eventInfoRawTables(plain.state)!!, 7))
                val combined = eventMissionRawTables(joined.state, joined.missionRows)
                for (wanted in listOf(emptySet(), setOf(7), setOf(8))) {
                    assertEquals(eventMissionAccount(raw, wanted), eventMissionAccount(packed, wanted))
                    assertEquals(eventMissionAccount(raw, wanted), eventMissionAccount(combined, wanted))
                }
                val all = engine.readState(id, null, disk) as EngineState.Read
                assertEquals(state, all.state)
                if (!disk) {
                    val same = engine.readState(id, all.generation, false, EventQuery.MissionProgress)
                    assertTrue(same is EngineState.Same && same.generation == all.generation)
                }
            }
        } finally {
            engine.dropAccount(id)
        }
    }

    @Test fun recordedFlowsGiveTheSameFilesAndStateOnBothCores() = recordedFlows(exact = false)

    @Test fun recordedFlowsGiveTheSameFilesAndStateWithTheFastRepliesOff() = recordedFlows(exact = true)

    private fun recordedFlows(exact: Boolean) {
        assumeTrue(HostEngine.path != null, "FGA_C2_ENGINE_LIB is not set")
        val samples = System.getenv("FGA_CAPTURE_SAMPLES")?.let(::File)
        assumeTrue(samples != null, "FGA_CAPTURE_SAMPLES is not set")
        val results = RecordedFlows.all(samples!!).mapIndexed { index, steps ->
            compare("recorded-$index", steps, 100 + index, showValues = false, exact = exact)
        }
        report(if (exact) "recorded exact" else "recorded", results)
        assertTrue(results.isNotEmpty())
        assertEquals(emptyList(), results.flatMap { it.differences })
        assertEquals(emptyList(), results.flatMap { it.switchDifferences })
    }
}

internal object RecordedFlows {
    fun all(samples: File): List<List<FlowStep>> {
        val hosts = CaptureNames.HOST_SERVERS.entries.associate { (host, server) -> server to host }
        val folders = samples.walkTopDown().filter {
            it.isDirectory &&
                it.listFiles()?.any { f -> f.name.endsWith(".meta.json") } == true
        }
            .sortedBy { it.path }.toList()
        return folders.map { folder ->
            val server = folder.parentFile.name
            val steps = mutableListOf<FlowStep>(Op(1_800_000_000L, "appStart"), Op(1_800_000_001L, "captureOn"))
            val delivered = folder.listFiles()!!.filter {
                it.name.endsWith(".meta.json")
            }.sortedBy { it.name }.mapNotNull { meta ->
                val info = Json.parseToJsonElement(meta.readText()).jsonObject
                fun field(key: String) = (info[key] as? JsonPrimitive)?.contentOrNull
                val stem = meta.name.removeSuffix(".meta.json")
                val body = File(folder, "$stem.body").readBytes()
                if (field("status")?.toIntOrNull() !in 200..299 || body.isEmpty()) {
                    null
                } else {
                    Respond(
                        0,
                        "https://${hosts.getValue(field("server")!!)}/${field("path")}",
                        body,
                        field("contentEncoding"),
                    )
                }
            }
            delivered.forEachIndexed { i, r ->
                val t = 1_800_000_060L + 60L * i
                steps += Op(t, "startRunSession", mapOf("once" to "true", "server" to server))
                steps += Respond(t, r.target, r.payload, r.encoding)
            }
            steps += Op(1_800_000_060L + 60L * delivered.size, "captureOff")
            steps += Op(1_800_000_070L + 60L * delivered.size, "appStart")
            steps
        }
    }
}
