package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

// docs/design/0027-capture-rust.md
class CaptureGoldenGenerator {
    @Test fun writeGoldens() {
        val samples = System.getenv("FGA_CAPTURE_SAMPLES")?.let(::File)
        val out = System.getenv("FGA_CAPTURE_GOLDEN_OUT")?.let(::File)
        assumeTrue(samples != null && out != null, "FGA_CAPTURE_SAMPLES and FGA_CAPTURE_GOLDEN_OUT are not set")
        samples!!
        out!!
        val parser = KotlinCaptureParser()
        val hosts = CaptureNames.HOST_SERVERS.entries.associate { (host, server) -> server to host }
        val counts = sortedMapOf<String, Int>()
        val sizes = mutableListOf<Triple<String, Long, Int>>()
        var written = 0
        val metas = samples.walkTopDown().filter {
            it.isFile && it.name.endsWith(".meta.json")
        }.sortedBy { it.path }.toList()
        for (meta in metas) {
            val stem = meta.name.removeSuffix(".meta.json")
            val folder = meta.parentFile
            val server = folder.parentFile.name
            val info = Json.parseToJsonElement(meta.readText()).jsonObject
            fun field(key: String) = (info[key] as? JsonPrimitive)?.contentOrNull
            val path = field("path")!!
            val target = "https://${hosts.getValue(field("server")!!)}/$path"
            val payload = File(folder, "$stem.body").readBytes()
            val encoding = field("contentEncoding")
            val parsed = parser.parse(target, payload, encoding)
            val text = ParsedResponseJson.encode(parsed)
            assertEquals(parsed, ParsedResponseJson.decode(text), meta.path)
            val dest = File(out, "$server/${folder.name}/$stem.golden.json")
            dest.parentFile.mkdirs()
            dest.writeText(text, Charsets.UTF_8)
            written++
            counts.merge("$server $path${if (parsed == null) " (null)" else ""}", 1, Int::plus)
            if (parsed == null) {
                val reason = runCatching { BodyDecoder.decode(payload, encoding) }.fold(
                    {
                        if (it.isEmpty()) {
                            "empty body"
                        } else {
                            runCatching { Json.parseToJsonElement(String(it, Charsets.UTF_8)) }
                                .fold({ "not an object: ${it::class.simpleName}" }, { "json: ${it::class.simpleName}" })
                        }
                    },
                    { "decode: ${it::class.simpleName}" },
                )
                println(
                    "GOLDEN null $server/${folder.name}/$stem status=${field(
                        "status",
                    )} wire=${payload.size} reason=$reason",
                )
            } else {
                val decoded = runCatching { BodyDecoder.decode(payload, encoding).size.toLong() }.getOrDefault(-1)
                sizes += Triple("$server/${folder.name}/$stem", decoded, parsed.view.toString().toByteArray().size)
            }
        }
        counts.forEach { (key, n) -> println("GOLDEN count $key = $n") }
        sizes.sortedByDescending {
            it.second
        }.forEach { (name, decoded, view) -> println("GOLDEN size $name decoded=$decoded view=$view") }
        println("GOLDEN written=$written")
    }
}
