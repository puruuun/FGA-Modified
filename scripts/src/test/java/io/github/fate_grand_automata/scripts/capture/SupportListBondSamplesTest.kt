package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SupportListBondSamplesTest {
    private class Sample(val root: JsonObject)

    private fun jpFollowerLists(samples: File): List<Sample> = samples.walkTopDown()
        .filter { it.isFile && it.name.endsWith(".meta.json") }
        .sortedBy { it.path }
        .mapNotNull { meta ->
            val info = Json.parseToJsonElement(meta.readText()).jsonObject
            fun field(key: String) = (info[key] as? JsonPrimitive)?.contentOrNull
            if (field("path") != SupportListFilter.PATH || field("server") != "JP") return@mapNotNull null
            val payload = File(meta.parentFile, meta.name.removeSuffix(".meta.json") + ".body").readBytes()
            val text = String(BodyDecoder.decode(payload, field("contentEncoding")), Charsets.UTF_8)
            Sample(Json.parseToJsonElement(text).jsonObject)
        }.toList()

    private fun infos(root: JsonObject): List<JsonObject> {
        val followers = (root["cache"] as JsonObject)["updated"]!!.jsonObject["userFollower"] as JsonArray
        return followers.flatMap {
            ((it as JsonObject)["followerInfo"] as JsonArray).map { info -> info as JsonObject }
        }
    }

    private fun grandIds(root: JsonObject): List<Long> = infos(root).flatMap { info ->
        (info["userSvtGrandHash"] as? JsonArray).orEmpty()
            .mapNotNull { ((it as JsonObject)["svtId"] as? JsonPrimitive)?.longOrNull }
            .filter { it > 0 }
    }

    @Test fun theBondConditionOnTheJpFollowerListSamples() {
        val samples = System.getenv("FGA_CAPTURE_SAMPLES")?.let(::File)
        assumeTrue(samples != null && samples.isDirectory, "FGA_CAPTURE_SAMPLES is not set")
        val lists = jpFollowerLists(samples!!)
        var withStatistics = 0
        var withoutStatistics = 0
        for ((index, sample) in lists.withIndex()) {
            val before = grandIds(sample.root)
            val classes = before.associateWith { (it / 100_000L).toInt() }
            val criteria = SupportListCriteria(grandServant = true, servantClassIds = classes, grandBondTotalMin = 180)
            val result = assertNotNull(SupportListFilter.filter(sample.root, criteria))
            val skipped = result.second.bondSkipped
            val after = grandIds(result.first)
            if (skipped) withoutStatistics++ else withStatistics++
            println(
                "BOND180 | list ${index + 1} | statistics ${if (skipped) "no" else "yes"} | " +
                    "followers ${infos(sample.root).size} | grand slots ${before.size} > ${after.size}",
            )
            assertTrue(after.size <= before.size)
            if (skipped) assertEquals(before.size, after.size)
        }
        println("BOND180 | lists with statistics $withStatistics | without $withoutStatistics")
        assertEquals(3, withStatistics)
        assertEquals(2, withoutStatistics)
    }
}
