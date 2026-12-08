package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import kotlinx.serialization.json.Json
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

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun stateBytes(state: AccountState) = state.toJson().toByteArray(Charsets.UTF_8)

    private fun export(name: String, steps: List<FlowStep>, folder: File, full: Boolean, line: (String) -> Unit) {
        var counter = 0
        val chain = mutableMapOf<String, ByteArray?>()
        val lastApply = mutableMapOf<String, Int>()
        val indexOf = java.util.IdentityHashMap<FlowStep, Int>().also { map -> steps.forEachIndexed { i, step -> map[step] = i } }
        var traces = 0
        line(buildJsonObject { put("format", 1); put("flow", name); put("full", full) }.toString())
        val harness = CaptureReplayHarness(folder, nextPeriodId = { "period-${++counter}" }, onMerge = { trace ->
            check(trace.responseId == null || trace.responseId == trace.id) { "$name: the traced account ${trace.id} differs from ${trace.responseId}" }
            val at = indexOf.getValue(trace.step)
            val since = lastApply[trace.id] ?: -1
            val previousBytes = trace.previous?.let(::stateBytes)
            val previous: JsonElement = when {
                previousBytes == null -> JsonNull
                chain[trace.id]?.contentEquals(previousBytes) == true -> JsonPrimitive("chain")
                else -> buildJsonObject {
                    put("reset", String(previousBytes, Charsets.UTF_8))
                    put("after", buildJsonArray {
                        steps.subList(since + 1, at).filterIsInstance<Op>().forEach { add(JsonPrimitive(it.name)) }
                    })
                }
            }
            if (previousBytes != null) chain[trace.id] = previousBytes
            lastApply[trace.id] = at
            val next = trace.next
            val changed = trace.apply == "changed" && next != null
            val nextBytes = if (changed) stateBytes(next!!) else null
            if (nextBytes != null) chain[trace.id] = nextBytes
            line(buildJsonObject {
                put("n", traces++)
                put("step", at)
                put("t", trace.step.time)
                put("target", trace.step.target)
                put("encoding", trace.step.encoding)
                put("payload", Base64.getEncoder().encodeToString(trace.step.payload))
                put("id", trace.id)
                put("loadPrevious", trace.loadPrevious)
                put("previous", previous)
                put("apply", trace.apply)
                put("newLogin", trace.newLogin)
                put("state", if (nextBytes == null) JsonNull else buildJsonObject {
                    put("sha256", sha256(nextBytes))
                    put("len", nextBytes.size)
                    if (full) put("utf8", String(nextBytes, Charsets.UTF_8))
                })
                put("summary", if (changed) summaryJson.encodeToJsonElement(AccountSummary.serializer(), AccountSummary.from(next!!, trace.step.time)) else JsonNull)
            }.toString())
        })
        harness.run(steps) {}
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
            File(folder, "${flow.name}.jsonl").writeBytes(synthetic(flow, "write-${flow.name}").toByteArray(Charsets.UTF_8))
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
            assertEquals(committed, synthetic(flow, "check-${flow.name}"), "steps of ${flow.name} differ; run with FGA_C2_STEPS_WRITE=1")
        }
    }

    @Test fun theSyntheticStepsHoldEveryReachableResultAndAReset() {
        val seen = mutableSetOf<String>()
        var resets = 0
        for (build in SyntheticFlows.all) {
            val flow = build()
            synthetic(flow, "kinds-${flow.name}").lines().drop(1).filter { it.isNotBlank() }.forEach {
                val record = Json.parseToJsonElement(it).jsonObject
                seen += (record.getValue("apply") as JsonPrimitive).content
                if (record["previous"] is JsonObject) resets += 1
            }
        }
        assertEquals(setOf("noState", "unchanged", "changed"), seen)
        assertTrue(resets > 0)
    }

    @Test fun recordedStepsOutsideTheRepository() {
        val samples = System.getenv("FGA_CAPTURE_SAMPLES")?.let(::File)
        val out = System.getenv("FGA_C2_STEPS_OUT")?.let(::File)
        assumeTrue(samples != null && out != null, "FGA_CAPTURE_SAMPLES and FGA_C2_STEPS_OUT are not both set")
        val hosts = CaptureNames.HOST_SERVERS.entries.associate { (host, server) -> server to host }
        val folders = samples!!.walkTopDown().filter { it.isDirectory && it.listFiles()?.any { f -> f.name.endsWith(".meta.json") } == true }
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
                if (field("status")?.toIntOrNull() !in 200..299 || payload.isEmpty()) null
                else Respond(0, "https://${hosts.getValue(field("server")!!)}/${field("path")}", payload, field("contentEncoding"))
            }
            delivered.forEachIndexed { i, r ->
                val t = 1_800_000_060L + 60L * i
                steps += Op(t, "startRunSession", mapOf("once" to "true", "server" to server))
                steps += Respond(t, r.target, r.payload, r.encoding)
            }
            steps += Op(1_800_000_060L + 60L * delivered.size, "captureOff")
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
