package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals

// #879, docs/design/0027-capture-rust.md
class CaptureParseTimingTest {
    private class Body(
        val name: String,
        val path: String,
        val payload: ByteArray,
        val encoding: String?,
        val host: String = CaptureNames.GAME_HOST,
    ) {
        val target = "https://$host/$path"
    }

    private fun deflate(json: String): ByteArray = ByteArrayOutputStream().also { out ->
        DeflaterOutputStream(out, Deflater(Deflater.DEFAULT_COMPRESSION, true)).use {
            it.write(json.toByteArray(Charsets.UTF_8))
        }
    }.toByteArray()

    private fun localLargest(samples: File, paths: List<String>): List<Body> {
        val hosts = CaptureNames.HOST_SERVERS.entries.associate { (host, server) -> server to host }
        val metas = samples.walkTopDown().filter {
            it.isFile && it.name.endsWith(".meta.json")
        }.sortedBy { it.path }.toList()
        return paths.mapNotNull { want ->
            metas.mapNotNull { meta ->
                val info = Json.parseToJsonElement(meta.readText()).jsonObject
                fun field(key: String) = (info[key] as? JsonPrimitive)?.contentOrNull
                if (field("path") != want) return@mapNotNull null
                val payload = File(meta.parentFile, meta.name.removeSuffix(".meta.json") + ".body").readBytes()
                val encoding = field("contentEncoding")
                val decoded = runCatching { BodyDecoder.decode(payload, encoding).size }.getOrDefault(-1)
                decoded to Body("local largest $want", want, payload, encoding, hosts.getValue(field("server")!!))
            }.maxByOrNull { it.first }?.second
        }
    }

    private fun millis(rounds: Int, block: () -> Unit): Pair<Double, Double> {
        repeat(WARM_UP) { block() }
        val times = (1..rounds).map {
            val started = System.nanoTime()
            block()
            (System.nanoTime() - started) / 1_000_000.0
        }.sorted()
        return times.first() to times[times.size / 2]
    }

    private fun Pair<Double, Double>.show() = "%.2f / %.2f".format(first, second)

    @Test fun kotlinParseAndReplyDecodeTimes() {
        assumeTrue(System.getenv("FGA_CAPTURE_TIMING") != null, "FGA_CAPTURE_TIMING is not set")
        val rounds = System.getenv("FGA_CAPTURE_TIMING_ROUNDS")?.toIntOrNull() ?: 11
        val bodies = mutableListOf(
            Body("probe login-top-5mb", "login/top", deflate(CaptureTimingBodies.login(26_500)), "deflate"),
            Body("probe friend-top-13mb", "friend/top", deflate(CaptureTimingBodies.friendTop(6_000)), "deflate"),
            Body(
                "probe battle-result-typical",
                "battle/result",
                deflate(CaptureTimingBodies.battleResult(CaptureTimingBodies.BATTLE_ROWS)),
                "deflate",
            ),
        )
        System.getenv("FGA_CAPTURE_SAMPLES")?.let(::File)?.let {
            bodies += localLargest(it, listOf("login/top", "friend/top", "battle/result", "home/top", "gamedata/top"))
        }
        val parser = KotlinCaptureParser()
        println(
            "TIMING | Body | Decoded | Reply | Kotlin parse | decode(bytes) | decode(String(bytes)) | String chars |",
        )
        for (body in bodies) {
            val decoded = BodyDecoder.decode(body.payload, body.encoding).size
            val parsed = parser.parse(body.target, body.payload, body.encoding)
            val reply = ParsedResponseJson.encode(parsed).toByteArray(Charsets.UTF_8)
            assertEquals(parsed, ParsedResponseJson.decode(reply), body.name)
            val text = String(reply, Charsets.UTF_8)
            val kotlin = millis(rounds) { parser.parse(body.target, body.payload, body.encoding) }
            val fromBytes = millis(rounds) { ParsedResponseJson.decode(reply) }
            val fromString = millis(rounds) { ParsedResponseJson.decode(String(reply, Charsets.UTF_8)) }
            println(
                "TIMING | ${body.name} | $decoded | ${reply.size} | ${kotlin.show()} | ${fromBytes.show()} | ${fromString.show()} | ${text.length} |",
            )
        }
    }

    private companion object {
        const val WARM_UP = 5
    }
}
