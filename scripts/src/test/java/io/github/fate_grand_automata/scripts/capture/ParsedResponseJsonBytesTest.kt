package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

// #879, docs/design/0027-capture-rust.md
class ParsedResponseJsonBytesTest {
    private fun goldens(folder: File): List<File> =
        folder.walkTopDown().filter { it.isFile && it.name.endsWith(".golden.json") }.sortedBy { it.path }.toList()

    private fun sameAsText(file: File): Boolean {
        val bytes = file.readBytes()
        val fromText = runCatching { ParsedResponseJson.decode(String(bytes, Charsets.UTF_8)) }
        val fromBytes = runCatching { ParsedResponseJson.decode(bytes) }
        return if (fromText.isSuccess) {
            fromBytes.isSuccess && fromText.getOrNull() == fromBytes.getOrNull() &&
                ParsedResponseJson.encode(fromText.getOrNull()) == ParsedResponseJson.encode(fromBytes.getOrNull())
        } else {
            fromBytes.exceptionOrNull()?.let {
                it.javaClass == fromText.exceptionOrNull()!!.javaClass &&
                    it.message == fromText.exceptionOrNull()!!.message
            } == true
        }
    }

    private fun refused(file: File): Boolean = runCatching { ParsedResponseJson.decode(file.readBytes()) }.isFailure

    @Test fun bytesDecodeLikeTheTextOnEveryCorpusGolden() {
        val folder = File(requireNotNull(System.getProperty("fga.captureCorpus")) { "fga.captureCorpus" })
        val files = goldens(folder)
        assertTrue(files.size > 2000, "${files.size} goldens")
        assertTrue(files.any { it.readText() == "null" } && files.any { it.readText().startsWith("{") })
        assertEquals(emptyList(), files.filter(::refused).map { it.name })
        assertEquals(emptyList(), files.filterNot(::sameAsText).map { it.name })
    }

    private fun hasLoneSurrogate(text: String): Boolean = text.indices.any { i ->
        val c = text[i]
        (c.isHighSurrogate() && (i + 1 >= text.length || !text[i + 1].isLowSurrogate())) ||
            (c.isLowSurrogate() && (i == 0 || !text[i - 1].isHighSurrogate()))
    }

    @Test fun decodedCorpusGoldensEqualTheKotlinParserExceptLoneSurrogates() {
        val folder = File(requireNotNull(System.getProperty("fga.captureCorpus")) { "fga.captureCorpus" })
        val parser = KotlinCaptureParser()
        val differ = mutableListOf<String>()
        var surrogates = 0
        for (golden in goldens(folder)) {
            val stem = golden.name.removeSuffix(".golden.json")
            val meta = Json.parseToJsonElement(File(folder, "$stem.meta.json").readText(Charsets.UTF_8)).jsonObject
            val path = (meta.getValue("path") as JsonPrimitive).content
            val encoding = (meta["contentEncoding"] as? JsonPrimitive)?.contentOrNull
            val kotlin = parser.parse(
                "https://${CaptureNames.GAME_HOST}/$path",
                File(folder, "$stem.body").readBytes(),
                encoding,
            )
            if (kotlin != null && hasLoneSurrogate(ParsedResponseJson.encode(kotlin))) {
                surrogates++
                continue
            }
            if (kotlin != ParsedResponseJson.decode(golden.readBytes())) differ += stem
        }
        println("CORPUS decoded goldens: loneSurrogate=$surrogates differ=${differ.size}")
        assertTrue(surrogates > 0)
        assertEquals(emptyList(), differ)
    }

    @Test fun bytesDecodeLikeTheTextOnEveryLocalGolden() {
        val roots = System.getenv(
            "FGA_CAPTURE_GOLDEN_DIRS",
        )?.split(File.pathSeparatorChar)?.filter(String::isNotBlank)?.map(::File)
        assumeTrue(roots != null, "FGA_CAPTURE_GOLDEN_DIRS is not set")
        val files = roots!!.flatMap { root ->
            assertTrue(root.isDirectory, root.path)
            goldens(root)
        }
        val failed = files.filterNot(::sameAsText)
        println(
            "LOCAL GOLDENS files=${files.size} roots=${roots.size} differ=${failed.size} refusedByBoth=${files.count(
                ::refused,
            )}",
        )
        assertTrue(files.isNotEmpty())
        assertEquals(emptyList(), failed.map { it.path })
    }

    @Test fun bytesKeepWhatTheTextKeeps() {
        val parsed = KotlinCaptureParser().parse(
            "https://${CaptureNames.GAME_HOST}/home/top",
            """{"response":[{"nid":"home","resCode":"00","x":"한글 \ud83d\ude00 \u0001"}],"cache":{"updated":{"userItem":[{"itemId":1,"num":1.50}]},"serverTime":0}}"""
                .toByteArray(),
            null,
        )
        val text = ParsedResponseJson.encode(parsed)
        assertEquals(parsed, ParsedResponseJson.decode(text.toByteArray(Charsets.UTF_8)))
        assertNull(ParsedResponseJson.decode("null".toByteArray()))
    }
}
