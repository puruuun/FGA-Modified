package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountRouting
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.FriendRoster
import io.github.fate_grand_automata.scripts.capture.OutsidePeriod
import io.github.fate_grand_automata.scripts.capture.bodyUserId
import io.github.fate_grand_automata.scripts.capture.friendOwner
import io.github.fate_grand_automata.scripts.capture.from
import io.github.fate_grand_automata.scripts.capture.hasFollowerInfo
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// docs/design/0027-capture-rust.md, docs/qa/capture-c2.md
class CaptureC2StepsExportTest {
    @TempDir lateinit var directory: File

    private val summaryJson = Json { encodeDefaults = true }

    private fun stepsFolder() = File(System.getProperty("fga.captureC2Steps") ?: error("fga.captureC2Steps is not set"))

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
        "%02x".format(it)
    }

    private fun stateBytes(state: AccountState) = state.toJson().toByteArray(Charsets.UTF_8)

    private fun bytesRecord(bytes: ByteArray?, full: Boolean): JsonElement = if (bytes ==
        null
    ) {
        JsonNull
    } else {
        buildJsonObject {
            put("sha256", sha256(bytes))
            put("len", bytes.size)
            if (full) put("utf8", String(bytes, Charsets.UTF_8))
        }
    }

    private fun idKind(id: String?): JsonElement = buildJsonObject {
        when (id) {
            null -> put("kind", "none")

            AccountRouting.CONFLICT -> put("kind", "conflict")

            else -> {
                put("kind", "one")
                put("id", id)
            }
        }
    }

    private fun export(name: String, steps: List<FlowStep>, folder: File, full: Boolean, line: (String) -> Unit) {
        var counter = 0
        val chain = mutableMapOf<String, ByteArray?>()
        val friendsChain = mutableMapOf<String, ByteArray>()
        val lastApply = mutableMapOf<String, Int>()
        val indexOf = java.util.IdentityHashMap<FlowStep, Int>().also { map ->
            steps.forEachIndexed { i, step ->
                map[step] =
                    i
            }
        }
        var traces = 0
        var pendingStep: Respond? = null
        var mergePart: Map<String, JsonElement>? = null
        var rosterPart: JsonElement? = null
        var runStep: FlowStep? = null
        val runCalls = mutableListOf<JsonObject>()
        var runPart: JsonObject? = null
        var outsideStep: FlowStep? = null
        val outsideCalls = mutableListOf<JsonObject>()
        fun entry(e: OutsideLogEntry) = buildJsonObject {
            put("id", e.id)
            put("accountId", e.accountId)
            put("accountName", e.accountName)
            put("startedAt", e.startedAt)
            put("endedAt", e.endedAt)
            put("period", Json.encodeToString(OutsidePeriod.serializer(), e.period))
            entryUtf16(e)?.let { put("utf16", it) }
        }
        fun periodFiles(files: Map<String, ByteArray>) = JsonObject(files.mapValues { bytesRecord(it.value, full) })
        fun stateRef(state: AccountState?): JsonElement {
            val bytes = state?.let(::stateBytes) ?: return JsonNull
            val id = chain.entries.firstOrNull { it.value?.contentEquals(bytes) == true }?.key
            return if (id !=
                null
            ) {
                buildJsonObject { put("chain", id) }
            } else {
                buildJsonObject { put("reset", String(bytes, Charsets.UTF_8)) }
            }
        }
        fun opCall(trace: RunTrace, after: Map<String, JsonElement>) = buildJsonObject {
            put("call", trace.call)
            trace.fields.forEach { (key, value) -> put(key, value) }
            if (trace.call !in setOf("newSession", "discard")) put("state", stateRef(trace.state))
            if (trace.call == "finish") {
                val timesRan = (trace.fields.getValue("timesRan") as JsonPrimitive).content.toInt()
                put("finish", BattleCorpusCases.runText(trace.gains))
                put("stored", BattleCorpusCases.storedText(trace.gains, timesRan))
                put("detail", BattleCorpusCases.detailText(trace.gains))
            }
            after.forEach { (key, value) -> put(key, value) }
            trace.index?.let { put("index", it) }
        }
        line(
            buildJsonObject {
                put("format", 5)
                put("flow", name)
                put("full", full)
            }.toString(),
        )
        val harness = CaptureReplayHarness(folder, nextPeriodId = { "period-${++counter}" }, onMerge = { trace ->
            check(trace.responseId == null || trace.responseId == trace.id) {
                "$name: the traced account ${trace.id} differs from ${trace.responseId}"
            }
            check(pendingStep == null || pendingStep === trace.step)
            pendingStep = trace.step
            val at = indexOf.getValue(trace.step)
            val since = lastApply[trace.id] ?: -1
            val previousBytes = trace.previous?.let(::stateBytes)
            val previous: JsonElement = when {
                previousBytes == null -> JsonNull

                chain[trace.id]?.contentEquals(previousBytes) == true -> JsonPrimitive("chain")

                else -> buildJsonObject {
                    put("reset", String(previousBytes, Charsets.UTF_8))
                    put(
                        "after",
                        buildJsonArray {
                            steps.subList(since + 1, at).filterIsInstance<Op>().forEach { add(JsonPrimitive(it.name)) }
                        },
                    )
                }
            }
            if (previousBytes != null) chain[trace.id] = previousBytes
            lastApply[trace.id] = at
            val next = trace.next
            val changed = trace.apply == "changed" && next != null
            val nextBytes = if (changed) stateBytes(next!!) else null
            if (nextBytes != null) chain[trace.id] = nextBytes
            mergePart = linkedMapOf(
                "id" to JsonPrimitive(trace.id),
                "loadPrevious" to JsonPrimitive(trace.loadPrevious),
                "previous" to previous,
                "apply" to JsonPrimitive(trace.apply),
                "newLogin" to JsonPrimitive(trace.newLogin),
                "state" to bytesRecord(nextBytes, full),
                "summary" to
                    if (changed) {
                        summaryJson.encodeToJsonElement(
                            AccountSummary.serializer(),
                            AccountSummary.from(next!!, trace.step.time),
                        )
                    } else {
                        JsonNull
                    },
                "indexBefore" to trace.indexBefore,
                "indexAfter" to trace.indexAfter,
            )
        }, onRoster = { trace ->
            check(pendingStep == null || pendingStep === trace.step)
            pendingStep = trace.step
            val target = trace.step.target
            val id = trace.rosterId
            val before = trace.friendsBefore
            rosterPart = buildJsonObject {
                put(
                    "facts",
                    buildJsonObject {
                        put("userId", idKind(AccountRouting.bodyUserId(target, trace.view)))
                        put("friendOwner", AccountRouting.friendOwner(trace.view))
                        put("hasFollowerInfo", FriendRoster.hasFollowerInfo(trace.view))
                        put("replacesAccount", trace.replacesAccount)
                    },
                )
                put("target", id)
                put("friendCountBefore", trace.friendCountBefore)
                put(
                    "previous",
                    when {
                        id == null || before == null -> JsonNull
                        friendsChain[id]?.contentEquals(before) == true -> JsonPrimitive("chain")
                        else -> buildJsonObject { put("reset", String(before, Charsets.UTF_8)) }
                    },
                )
                put("changed", trace.changed)
                put("friends", bytesRecord(trace.friendsAfter, full))
                put("friendCount", trace.friendCount)
                put("friendUpdatedAt", trace.friendUpdatedAt)
                put("diagnostic", bytesRecord(trace.diagnostic, full))
            }
            if (id != null && trace.friendsAfter != null) friendsChain[id] = trace.friendsAfter
        }, onRun = { trace ->
            check(runStep == null || runStep === trace.step)
            runStep = trace.step
            val after = mapOf(
                "accountId" to JsonPrimitive(trace.accountId),
                "expectedServer" to JsonPrimitive(trace.expectedServer),
            )
            if (trace.call == "collect") {
                check(trace.step is Respond && runPart == null)
                runPart = JsonObject(
                    trace.fields + ("delivered" to JsonPrimitive(trace.delivered)) +
                        ("battle" to JsonPrimitive(BattleCorpusCases.battleJson(trace.battle).toString())) + after,
                )
            } else {
                check(trace.step is Op)
                runCalls += opCall(trace, after)
            }
        }, onOutside = { trace ->
            check(outsideStep == null || outsideStep === trace.step)
            outsideStep = trace.step
            outsideCalls += buildJsonObject {
                put("call", trace.call)
                trace.fields.forEach { (key, value) -> put(key, value) }
                put("periodId", if (trace.periodIdUsed) "period-$counter" else "period-${counter + 1}")
                put("periodIdUsed", trace.periodIdUsed)
                put("servers", JsonObject(trace.servers.mapValues { JsonPrimitive(it.value) }))
                put("names", JsonObject(trace.names.mapValues { JsonPrimitive(it.value) }))
                put("failure", trace.failure)
                trace.failedIn?.let { put("failedIn", it) }
                put("handOvers", JsonArray(trace.handOvers.map(::entry)))
                put("open", JsonArray(trace.open.map(::entry)))
                put("filesBefore", periodFiles(trace.filesBefore))
                put("files", periodFiles(trace.files))
                put("indexBefore", trace.indexBefore)
                put("index", trace.index)
            }
        })
        harness.run(steps) {
            val ran = (runStep as? Op) ?: (outsideStep as? Op)
            if (ran != null && (runCalls.isNotEmpty() || outsideCalls.isNotEmpty())) {
                check(runStep == null || runStep === ran)
                check(outsideStep == null || outsideStep === ran)
                runStep = null
                outsideStep = null
                line(
                    buildJsonObject {
                        put("n", traces++)
                        put("step", indexOf.getValue(ran))
                        put("t", ran.time)
                        put("op", ran.name)
                        if (runCalls.isNotEmpty()) put("run", JsonArray(runCalls.toList()))
                        if (outsideCalls.isNotEmpty()) put("outside", JsonArray(outsideCalls.toList()))
                    }.toString(),
                )
                runCalls.clear()
                outsideCalls.clear()
                return@run
            }
            val step = pendingStep ?: return@run
            check(runStep == null || runStep === step)
            check(outsideStep == null || outsideStep === step)
            runStep = null
            outsideStep = null
            pendingStep = null
            line(
                buildJsonObject {
                    put("n", traces++)
                    put("step", indexOf.getValue(step))
                    put("t", step.time)
                    put("target", step.target)
                    put("encoding", step.encoding)
                    put("payload", Base64.getEncoder().encodeToString(step.payload))
                    mergePart?.forEach { (key, value) -> put(key, value) }
                    rosterPart?.let { put("roster", it) }
                    runPart?.let { put("run", it) }
                    if (outsideCalls.isNotEmpty()) put("outside", JsonArray(outsideCalls.toList()))
                }.toString(),
            )
            outsideCalls.clear()
            mergePart = null
            rosterPart = null
            runPart = null
        }
    }

    private fun synthetic(flow: SyntheticFlow, label: String): String {
        val text = StringBuilder()
        export(flow.name, flow.steps, File(directory, label), full = true) { text.append(it).append('\n') }
        return text.toString()
    }

    @Test fun writeStepsWhenAsked() {
        assumeTrue(System.getenv("FGA_C2_STEPS_WRITE") == "1", "FGA_C2_STEPS_WRITE is not 1")
        val folder = stepsFolder().also { it.mkdirs() }
        folder.listFiles().orEmpty().filter { it.name.endsWith(".jsonl") }.forEach { it.delete() }
        for (build in SyntheticFlows.all) {
            val flow = build()
            File(
                folder,
                "${flow.name}.jsonl",
            ).writeBytes(synthetic(flow, "write-${flow.name}").toByteArray(Charsets.UTF_8))
        }
        println("C2 STEPS synthetic flows=${SyntheticFlows.all.size} folder=${folder.path}")
    }

    @Test fun committedStepsMatchWhatTheExporterProducesNow() {
        val folder = stepsFolder()
        val names = SyntheticFlows.all.map { it().name }
        val files = folder.list().orEmpty().filter { it != ".gitattributes" }.toSet()
        assertEquals(names.map { "$it.jsonl" }.toSet(), files, "the step files and the flow names differ")
        for (build in SyntheticFlows.all) {
            val flow = build()
            val committed = String(File(folder, "${flow.name}.jsonl").readBytes(), Charsets.UTF_8)
            assertEquals(
                committed,
                synthetic(flow, "check-${flow.name}"),
                "steps of ${flow.name} differ; run with FGA_C2_STEPS_WRITE=1",
            )
        }
    }

    @Test fun theSyntheticStepsHoldEveryReachableResultAndAReset() {
        val seen = mutableSetOf<String>()
        var resets = 0
        var rosterLines = 0
        var rosterChanges = 0
        var diagnostics = 0
        var opLines = 0
        var delivered = 0
        var finishedRuns = 0
        for (build in SyntheticFlows.all) {
            val flow = build()
            synthetic(flow, "kinds-${flow.name}").lines().drop(1).filter { it.isNotBlank() }.forEach {
                val record = Json.parseToJsonElement(it).jsonObject
                (record["apply"] as? JsonPrimitive)?.let { apply -> seen += apply.content }
                (record["run"] as? JsonObject)?.let { run ->
                    if ((run["delivered"] as JsonPrimitive).content ==
                        "true"
                    ) {
                        delivered += 1
                    }
                }
                (record["run"] as? JsonArray)?.let { calls ->
                    opLines += 1
                    finishedRuns += calls.count { (it.jsonObject["finish"] as? JsonPrimitive)?.isString == true }
                }
                if (record["previous"] is JsonObject) resets += 1
                (record["roster"] as? JsonObject)?.let { roster ->
                    rosterLines += 1
                    if ((roster["changed"] as JsonPrimitive).content == "true") rosterChanges += 1
                    if (roster["diagnostic"] is JsonObject) diagnostics += 1
                }
            }
        }
        assertEquals(setOf("noState", "unchanged", "changed"), seen)
        assertTrue(resets > 0)
        assertTrue(rosterLines > 0 && rosterChanges > 0 && diagnostics > 0)
        assertTrue(opLines > 0 && delivered > 0 && finishedRuns > 0)
    }

    @Test fun recordedStepsOutsideTheRepository() {
        val samples = System.getenv("FGA_CAPTURE_SAMPLES")?.let(::File)
        val out = System.getenv("FGA_C2_STEPS_OUT")?.let(::File)
        assumeTrue(samples != null && out != null, "FGA_CAPTURE_SAMPLES and FGA_C2_STEPS_OUT are not both set")
        val hosts = CaptureNames.HOST_SERVERS.entries.associate { (host, server) -> server to host }
        val folders = samples!!.walkTopDown().filter {
            it.isDirectory &&
                it.listFiles()?.any { f -> f.name.endsWith(".meta.json") } == true
        }
            .sortedBy { it.path }.toList()
        var lines = 0
        folders.forEachIndexed { index, folder ->
            val server = folder.parentFile.name
            val steps = mutableListOf<FlowStep>(Op(1_800_000_000L, "appStart"), Op(1_800_000_001L, "captureOn"))
            val metas = folder.listFiles()!!.filter { it.name.endsWith(".meta.json") }.sortedBy { it.name }
            val delivered = metas.mapNotNull { meta ->
                val info = Json.parseToJsonElement(meta.readText()).jsonObject
                fun field(key: String) = (info[key] as? JsonPrimitive)?.contentOrNull
                val stem = meta.name.removeSuffix(".meta.json")
                val payload = File(folder, "$stem.body").readBytes()
                if (field("status")?.toIntOrNull() !in 200..299 || payload.isEmpty()) {
                    null
                } else {
                    Respond(
                        0,
                        "https://${hosts.getValue(field("server")!!)}/${field("path")}",
                        payload,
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
            steps +=
                Op(
                    1_800_000_061L + 60L * delivered.size,
                    "finishRun",
                    mapOf(
                        "timesRan" to delivered.count {
                            it.target.endsWith("/battle/result")
                        }.toString(),
                    ),
                )
            val file = File(File(out, server), "${folder.name}.jsonl").also { it.parentFile.mkdirs() }
            file.outputStream().buffered().use { sink ->
                export("recorded-$server", steps, File(directory, "rec$index"), full = false) {
                    sink.write((it + "\n").toByteArray(Charsets.UTF_8))
                    lines += 1
                }
            }
            File(directory, "rec$index").deleteRecursively()
        }
        println("C2 STEPS recorded folders=${folders.size} lines=$lines")
        assertTrue(folders.isNotEmpty())
    }
}
