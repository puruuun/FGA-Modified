package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.BattleGains
import io.github.fate_grand_automata.scripts.capture.GainedItem
import io.github.fate_grand_automata.scripts.capture.RunGains
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class CaptureEngineBytesTest {
    private val json = Json { maxNestingDepth = 401 }

    private fun bytesOf(text: String): RunGains? {
        val reply = "  $text  ".toByteArray(Charsets.UTF_8)
        return GainsBytes(reply, 2, reply.size - 2).read()
    }

    private fun serializer(text: String): RunGains? = json.decodeFromString(RunGains.serializer().nullable, text)

    private val runs: List<String> by lazy {
        val folder = File(System.getProperty("fga.captureC2Engine") ?: error("fga.captureC2Engine is not set"))
            .resolve("../battles/runs")
        folder.listFiles { file -> file.name.endsWith(".golden.json") }!!.sorted().flatMap { file ->
            Json.parseToJsonElement(file.readText()).jsonArray.flatMap { record ->
                listOf("finish", "stored").mapNotNull { key ->
                    record.jsonObject[key]?.jsonPrimitive?.takeIf { it.isString }?.content
                }
            }
        }
    }

    private val replies: List<String> by lazy {
        EngineReplies.all.values.flatMap { reply ->
            val spans = ReplySpans.of(reply) ?: return@flatMap emptyList()
            listOf("finished", "gains", "stored").mapNotNull { key ->
                spans[key]?.let { String(reply, it.first, it.last - it.first + 1, Charsets.UTF_8) }
            }.filter { it.startsWith("{") }
        }
    }

    private val written: List<String> by lazy {
        val battle = BattleGains(
            time = Long.MIN_VALUE,
            questId = Long.MAX_VALUE,
            items = listOf(GainedItem(Int.MIN_VALUE, -1, 0, Long.MIN_VALUE), GainedItem(Int.MAX_VALUE, 0, -0, null)),
            qp = -1,
            masterExp = 0,
            bond = mapOf(Long.MIN_VALUE to Long.MAX_VALUE, 3L to -3L),
            bondMax = setOf(9L, -9L, 9L),
        )
        listOf(
            RunGains(),
            RunGains(battles = listOf(BattleGains(time = 0))),
            RunGains(
                battles = listOf(battle, BattleGains(time = 1, items = listOf(GainedItem(2, 3, 4)))),
                items = listOf(GainedItem(2, 6001, 2, 7)),
                qp = Long.MAX_VALUE,
                masterExp = Long.MIN_VALUE,
                bond = mapOf(100100L to 50L),
                bondMax = setOf(100100L),
                fruitUsed = mapOf(100L to null, 101L to 0L, -102L to -4L),
                itemsUsed = mapOf(49L to 3L),
                missingBattles = Int.MAX_VALUE,
                storedBattleCount = Int.MIN_VALUE,
                lastQuestId = 94000101,
                startHoldings = mapOf(100L to 5L, Long.MAX_VALUE to Long.MIN_VALUE),
            ),
            RunGains(startHoldings = emptyMap()),
        ).map { Json.encodeToString(RunGains.serializer(), it) }
    }

    @Test fun everyRunGainsTheEngineWritesReadsAsTheSerializerReadsIt() {
        val all = runs + replies + written
        assertTrue(runs.size >= 80 && replies.size >= 4, "runs=${runs.size} replies=${replies.size}")
        for (text in all) {
            val read = bytesOf(text)
            val expected = serializer(text)
            assertEquals(expected, read, text)
            assertEquals(
                Json.encodeToString(RunGains.serializer(), expected!!),
                Json.encodeToString(RunGains.serializer(), read!!),
                text,
            )
        }
        for (field in listOf("startHoldings", ":null", "bondMax", "holdings", "missingBattles", "lastQuestId")) {
            assertTrue(all.any { field in it }, field)
        }
    }

    @Test fun numbersAtTheEdgesOfLongReadAsTheSerializerReadsThem() {
        for (value in listOf("0", "-0", "7", "-7", "10", "9223372036854775807", "-9223372036854775808")) {
            assertEquals(serializer("""{"qp":$value}"""), bytesOf("""{"qp":$value}"""), value)
        }
        assertEquals(serializer("""{"missingBattles":-2147483648}"""), bytesOf("""{"missingBattles":-2147483648}"""))
        assertEquals(serializer("""{"missingBattles":2147483647}"""), bytesOf("""{"missingBattles":2147483647}"""))
    }

    @Test fun aRunGainsOffTheEngineLayoutIsLeftToTheSerializer() {
        val base = runs.first { "bondMax" in it && "holdings" in it && ":null" in it }
        val variants = listOf(
            """{"qp":9223372036854775808}""",
            """{"qp":-9223372036854775809}""",
            """{"qp":01}""",
            """{"qp":-}""",
            """{"qp":1.0}""",
            """{"qp":1e3}""",
            """{"qp":"1"}""",
            """{"qp":null}""",
            """{"missingBattles":2147483648}""",
            """{"bond":{"01":1}}""",
            """{"bond":{"1":1,}}""",
            """{"qp":1,"qp":2}""",
            """{"masterExp":1,"qp":2}""",
            """{"unknown":1}""",
            """{ "qp":1}""",
            """{"qp":1} """.trim() + "x",
            "null",
            base.replaceFirst("{", "{ "),
            base.replaceFirst("\"fruitUsed\":", "\"other\":1,\"fruitUsed\":"),
            base.replaceFirst(",\"holdings\":", ",\"extra\":1,\"holdings\":"),
            base.replaceFirst("\"time\":", "\"questId\":1,\"time\":"),
            base.replaceFirst("\"type\":", "\"objectId\":1,\"type\":"),
        )
        for (variant in variants) {
            assertNotEquals(base, variant)
            assertNull(bytesOf(variant), variant)
        }
    }

    @Test fun theReaderStopsAtTheEndOfItsSpan() {
        val text = """{"qp":12}"""
        val reply = "$text,\"more\":1".toByteArray(Charsets.UTF_8)
        assertEquals(RunGains(qp = 12), GainsBytes(reply, 0, text.length).read())
        assertNull(GainsBytes(reply, 0, text.length - 1).read())
        assertNull(GainsBytes(reply, 0, text.length + 1).read())
    }
}
