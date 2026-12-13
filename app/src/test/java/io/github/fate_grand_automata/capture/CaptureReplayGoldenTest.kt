package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.CaptureNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// docs/design/0027-capture-rust.md, docs/qa/capture-c2.md
class CaptureReplayGoldenTest {
    @TempDir lateinit var directory: File

    private fun golden(name: String, steps: List<FlowStep>, folder: File): String {
        val text = StringBuilder()
        goldenLines(name, steps, folder) { text.append(it).append('\n') }
        return text.toString()
    }

    private fun goldenLines(name: String, steps: List<FlowStep>, folder: File, line: (String) -> Unit) {
        var counter = 0
        val harness = CaptureReplayHarness(folder, nextPeriodId = { "period-${++counter}" })
        line(
            buildJsonObject {
                put("format", 1)
                put("flow", name)
            }.toString(),
        )
        harness.run(steps) { line(it.toString()) }
        line(harness.finalRecord().toString())
    }

    private fun runSynthetic(flow: SyntheticFlow, label: String): Pair<String, List<JsonObject>> {
        val text = golden(flow.name, flow.steps, File(directory, label))
        val records = text.lines().drop(1).filter { it.isNotBlank() }.map { Json.parseToJsonElement(it).jsonObject }
        return text to records
    }

    private fun committedNames(): Set<String> {
        val folder = File(assertNotNull(javaClass.getResource("/capture-c2")).toURI())
        return folder.list().orEmpty().filter {
            it.endsWith(".golden.jsonl")
        }.map { it.removeSuffix(".golden.jsonl") }.toSet() +
            folder.list().orEmpty().filterNot { it.endsWith(".golden.jsonl") }.map { "unexpected file $it" }
    }

    private val listsSortedById =
        setOf("written", "save", "flush", "resident", "unsaved", "pendingSaves", "outsideOpen", "outsideClosed")

    private fun canonical(element: JsonElement, key: String = ""): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.entries.filter { it.key != "sha256" }.sortedBy { it.key }.associate {
                it.key to
                    canonical(it.value, it.key)
            },
        )

        is JsonArray -> JsonArray(
            element.map { canonical(it) }.let { items ->
                if (key in
                    listsSortedById
                ) {
                    items.sortedBy { it.toString() }
                } else {
                    items
                }
            },
        )

        else -> element
    }

    @Test fun theHarnessSortsHoldWhenTheCreationOrderIsNotTheSortedOrder() {
        val flow = SyntheticFlows.twoServersSavedAndClosedInOneStep(kr = "80001", jp = "70001")
        val records = runSynthetic(flow, "sorts").second.filter { it["final"] == null }
        fun ids(record: JsonObject, key: String) = record.getValue(key).jsonArray.map {
            val entry = it.jsonObject
            entry.getValue("accountId").jsonPrimitive.content to entry.getValue("id").jsonPrimitive.content
        }
        val writtenLists = records.mapNotNull {
            it["written"] as? JsonArray
        }.map { list -> list.map { it.jsonPrimitive.content } }
        assertTrue(writtenLists.any { it.size == 2 }, "no save wrote both accounts")
        writtenLists.forEach { assertEquals(it.sorted(), it, "written") }
        assertTrue(records.any { it.getValue("outsideOpen").jsonArray.size == 2 }, "no step shows both open periods")
        assertTrue(records.any { it.getValue("outsideClosed").jsonArray.size == 2 }, "no step closes both periods")
        records.forEach {
            assertEquals(
                ids(it, "outsideOpen").sortedWith(
                    compareBy({ x ->
                        x.first
                    }, { x -> x.second }),
                ),
                ids(it, "outsideOpen"),
                "outsideOpen",
            )
            assertEquals(
                ids(it, "outsideClosed").sortedWith(
                    compareBy({ x ->
                        x.first
                    }, { x -> x.second }),
                ),
                ids(it, "outsideClosed"),
                "outsideClosed",
            )
        }
    }

    private fun firstDifference(a: JsonElement, b: JsonElement, path: String): String? {
        if (a == b) return null
        if (a is JsonObject && b is JsonObject) {
            for (key in a.keys + b.keys) {
                val x = a[key]
                val y = b[key]
                if (x == null || y == null) return "$path/$key only on one side"
                firstDifference(x, y, "$path/$key")?.let { return it }
            }
        }
        if (a is JsonArray && b is JsonArray && a.size == b.size) {
            for (i in a.indices) firstDifference(a[i], b[i], "$path[$i]")?.let { return it }
        }
        val x = a.toString()
        val y = b.toString()
        val at = x.zip(y).indexOfFirst { it.first != it.second }.let { if (it < 0) minOf(x.length, y.length) else it }
        return "$path at $at: ${x.drop(maxOf(0, at - 80)).take(200)} vs ${y.drop(maxOf(0, at - 80)).take(200)}"
    }

    @Test fun theGoldenDoesNotDependOnTheOrderTheFileSystemListsTheAccountFolders() {
        val normal = SyntheticFlows.twoServersRestartWithOpenPeriodsClosingAtDifferentSeconds()
        val swapped = SyntheticFlows.twoServersRestartWithOpenPeriodsClosingAtDifferentSeconds(
            kr = "80001",
            jp = "70001",
        )
        val first = runSynthetic(normal, "order-a").first
        val second = runSynthetic(swapped, "order-b").first
            .replace("80001", "@first@").replace("70001", "80001").replace("@first@", "70001")
        val a = first.lines().filter { it.isNotBlank() }.map { canonical(Json.parseToJsonElement(it)) }
        val b = second.lines().filter { it.isNotBlank() }.map { canonical(Json.parseToJsonElement(it)) }
        assertEquals(a.size, b.size)
        a.indices.forEach { assertEquals(null, firstDifference(a[it], b[it], "line $it"), "line $it") }
    }

    private fun committed(name: String): String? =
        javaClass.getResourceAsStream("/capture-c2/$name.golden.jsonl")?.use {
            String(it.readBytes(), Charsets.UTF_8).replace("\r\n", "\n")
        }

    @Test fun everySyntheticFlowHappensAsItsNameSays() {
        for (build in SyntheticFlows.all) {
            val flow = build()
            val (_, records) = runSynthetic(flow, "expect-${flow.name}")
            try {
                flow.expect(records.filter { it["final"] == null })
            } catch (e: AssertionError) {
                throw AssertionError("${flow.name}: ${e.message}", e)
            }
        }
    }

    @Test fun everySyntheticFlowGivesTheSameRecordTwice() {
        for (build in SyntheticFlows.all) {
            val flow = build()
            assertEquals(
                runSynthetic(flow, "a-${flow.name}").first,
                runSynthetic(flow, "b-${flow.name}").first,
                flow.name,
            )
        }
    }

    @Test fun committedSyntheticGoldensMatchWhatTheHarnessProducesNow() {
        val names = SyntheticFlows.all.map { it().name }
        assertEquals(names.size, names.toSet().size)
        assertEquals(names.toSet(), committedNames(), "the golden files and the flow names differ")
        for (build in SyntheticFlows.all) {
            val flow = build()
            val expected =
                assertNotNull(committed(flow.name), "no committed golden for ${flow.name}; run with FGA_C2_GOLDEN_OUT")
            assertEquals(expected, runSynthetic(flow, "check-${flow.name}").first, "golden of ${flow.name} differs")
        }
    }

    @Test fun writeSyntheticGoldensWhenAFolderIsGiven() {
        val out = System.getenv("FGA_C2_GOLDEN_OUT")?.let(::File)
        assumeTrue(out != null, "FGA_C2_GOLDEN_OUT is not set")
        val target = File(out!!, "synthetic").also { it.mkdirs() }
        for (build in SyntheticFlows.all) {
            val flow = build()
            File(
                target,
                "${flow.name}.golden.jsonl",
            ).writeBytes(runSynthetic(flow, "write-${flow.name}").first.toByteArray(Charsets.UTF_8))
        }
        println("C2 GOLDEN synthetic flows=${SyntheticFlows.all.size} folder=${target.path}")
    }

    private class Recorded(
        val stem: String,
        val status: String?,
        val target: String,
        val payload: ByteArray,
        val encoding: String?,
    )

    private fun recordedFolders(samples: File): List<Pair<File, List<Recorded>>> {
        val hosts = CaptureNames.HOST_SERVERS.entries.associate { (host, server) -> server to host }
        return samples.walkTopDown().filter {
            it.isDirectory &&
                it.listFiles()?.any { f -> f.name.endsWith(".meta.json") } == true
        }
            .sortedBy { it.path }.toList().map { folder ->
                folder to
                    folder.listFiles()!!.filter { it.name.endsWith(".meta.json") }.sortedBy { it.name }.map { meta ->
                        val info = Json.parseToJsonElement(meta.readText()).jsonObject
                        fun field(key: String) = (info[key] as? JsonPrimitive)?.contentOrNull
                        val stem = meta.name.removeSuffix(".meta.json")
                        Recorded(
                            stem,
                            field("status"),
                            "https://${hosts.getValue(field("server")!!)}/${field("path")}",
                            File(folder, "$stem.body").readBytes(),
                            field("contentEncoding"),
                        )
                    }
            }
    }

    @Test fun recordedFlowsReplayTheSameTwiceAndWriteGoldensOutsideTheRepository() {
        val samples = System.getenv("FGA_CAPTURE_SAMPLES")?.let(::File)
        assumeTrue(samples != null, "FGA_CAPTURE_SAMPLES is not set")
        val out = System.getenv("FGA_C2_GOLDEN_OUT")?.let { File(it, "recorded") }
        val perServer = sortedMapOf<String, IntArray>()
        var goldens = 0
        var bytes = 0L
        val failures = mutableListOf<String>()
        val folders = recordedFolders(samples!!)
        for ((index, entry) in folders.withIndex()) {
            val (folder, recorded) = entry
            val server = folder.parentFile.name
            val delivered = recorded.filter { it.status?.toIntOrNull() in 200..299 && it.payload.isNotEmpty() }
            val steps = mutableListOf<FlowStep>(Op(1_800_000_000L, "appStart"), Op(1_800_000_001L, "captureOn"))
            delivered.forEachIndexed { i, r ->
                val t = 1_800_000_060L + 60L * i
                steps += Op(t, "startRunSession", mapOf("once" to "true", "server" to server))
                steps += Respond(t, r.target, r.payload, r.encoding)
            }
            steps += Op(1_800_000_060L + 60L * delivered.size, "captureOff")
            val file = out?.let { File(File(it, server), "${folder.name}.golden.jsonl") }
            file?.parentFile?.mkdirs()
            val writer = file?.outputStream()?.buffered()
            val digestA = java.security.MessageDigest.getInstance("SHA-256")
            writer.use { sink ->
                goldenLines("recorded-$server", steps, File(directory, "rec$index-a")) {
                    val bytes = (it + "\n").toByteArray(Charsets.UTF_8)
                    digestA.update(bytes)
                    sink?.write(bytes)
                }
            }
            val digestB = java.security.MessageDigest.getInstance("SHA-256")
            goldenLines("recorded-$server", steps, File(directory, "rec$index-b")) {
                digestB.update((it + "\n").toByteArray(Charsets.UTF_8))
            }
            if (!digestA.digest().contentEquals(digestB.digest())) failures += "$server/${folder.name}"
            File(directory, "rec$index-a").deleteRecursively()
            File(directory, "rec$index-b").deleteRecursively()
            val counts = perServer.getOrPut(server) { IntArray(3) }
            counts[0] += 1
            counts[1] += recorded.size
            counts[2] += delivered.size
            if (file != null) {
                goldens += 1
                bytes += file.length()
            }
        }
        perServer.forEach { (server, c) ->
            println("C2 RECORDED server=$server folders=${c[0]} responses=${c[1]} delivered=${c[2]}")
        }
        println("C2 RECORDED folders=${folders.size} goldens=$goldens bytes=$bytes unstable=${failures.size}")
        assertTrue(folders.isNotEmpty())
        assertEquals(emptyList(), failures)
    }
}
