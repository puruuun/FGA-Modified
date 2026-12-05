package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The shared capture corpus (design 0027, C-5, C-9, C1-2a): synthetic responses with the Kotlin parser's output as
 * golden files, which the Rust parser must reproduce byte for byte. [corpusMatchesTheKotlinParser] runs in CI, so a
 * change of the Kotlin parser or of kotlinx that alters any output fails here; the Rust side then follows the new
 * output, or the bump waits (docs/agents/dependencies.md).
 */
class CaptureCorpusTest {
    private val folder = File(requireNotNull(System.getProperty("fga.captureCorpus")) { "fga.captureCorpus" })
    private val parser = KotlinCaptureParser()

    private fun golden(path: String, body: ByteArray, encoding: String?): ByteArray =
        ParsedResponseJson.encode(parser.parse("https://${CaptureNames.GAME_HOST}/$path", body, encoding)).toByteArray(Charsets.UTF_8)

    private fun metaText(case: CorpusCase): String =
        JsonObject(linkedMapOf("path" to JsonPrimitive(case.path), "contentEncoding" to JsonPrimitive(case.contentEncoding))).toString()

    private fun viewTableText(): String = JsonObject(CaptureView.TABLE.mapValuesTo(LinkedHashMap()) { (_, paths) ->
        JsonArray(paths.map { JsonPrimitive(it) })
    }).toString()

    @Test fun writeCorpus() {
        assumeTrue(System.getenv("FGA_CAPTURE_CORPUS_WRITE") == "1", "FGA_CAPTURE_CORPUS_WRITE is not set")
        folder.mkdirs()
        folder.listFiles { f -> f.isFile && f.name != ".gitattributes" }!!.forEach { assertTrue(it.delete(), it.path) }
        for (case in CaptureCorpusCases.all) {
            File(folder, "${case.name}.body").writeBytes(case.body)
            File(folder, "${case.name}.meta.json").writeBytes(metaText(case).toByteArray(Charsets.UTF_8))
            File(folder, "${case.name}.golden.json").writeBytes(golden(case.path, case.body, case.contentEncoding))
        }
        File(folder, "view-table.json").writeBytes(viewTableText().toByteArray(Charsets.UTF_8))
        val goldens = CaptureCorpusCases.all.map { File(folder, "${it.name}.golden.json").readText() }
        println("CORPUS cases=${CaptureCorpusCases.all.size} nullGoldens=${goldens.count { it == "null" }} bytes=${folder.listFiles()!!.sumOf { it.length() }}")
    }

    @Test fun corpusMatchesTheKotlinParser() {
        val problems = ArrayList<String>()
        val table = File(folder, "view-table.json")
        if (!table.exists() || table.readText(Charsets.UTF_8) != viewTableText()) problems += "view-table.json differs from CaptureView.TABLE"
        val expectedFiles = CaptureCorpusCases.all.flatMap { listOf("${it.name}.body", "${it.name}.meta.json", "${it.name}.golden.json") }.toSet() +
            "view-table.json"
        val onDisk = folder.listFiles { f -> f.name != ".gitattributes" }!!.map { it.name }.toSet()
        (expectedFiles - onDisk).sorted().forEach { problems += "missing file $it" }
        (onDisk - expectedFiles).sorted().forEach { problems += "stale file $it" }

        val names = CaptureCorpusCases.all.map { it.name }
        val diskNames = onDisk.filter { it.endsWith(".body") }.map { it.removeSuffix(".body") }
        assertEquals(names.sorted(), diskNames.sorted(), "case names on disk and in the list")

        for (case in CaptureCorpusCases.all) {
            val body = File(folder, "${case.name}.body")
            val meta = File(folder, "${case.name}.meta.json")
            val goldenFile = File(folder, "${case.name}.golden.json")
            if (!body.exists() || !meta.exists() || !goldenFile.exists()) continue
            val info = Json.parseToJsonElement(meta.readText(Charsets.UTF_8)).jsonObject
            val path = (info.getValue("path") as JsonPrimitive).content
            val encoding = (info.getValue("contentEncoding") as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
            val actual = golden(path, body.readBytes(), encoding)
            if (!actual.contentEquals(goldenFile.readBytes())) problems += "golden differs: ${case.name}"
            if (meta.readText(Charsets.UTF_8) != metaText(case)) problems += "meta differs: ${case.name}"
            if (path != case.path || encoding != case.contentEncoding) problems += "meta differs from the list: ${case.name}"
        }
        assertTrue(problems.isEmpty(), "${problems.size} problems, first: ${problems.take(15)}")
    }

    @Test fun caseNamesAreUniqueAndFolderSafe() {
        val names = CaptureCorpusCases.all.map { it.name }
        assertEquals(names.size, names.toSet().size)
        assertTrue(names.all { Regex("[a-z0-9]+(-[a-z0-9]+)*").matches(it) && it.length <= 60 }, names.filter { it.length > 60 }.toString())
    }
}
