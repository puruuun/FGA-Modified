package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SupportListProcessingTest {
    private val criteria = SupportListCriteria(servantIds = setOf(100L))

    @Test fun aRemovedSupportDoesNotNeedItsUnusedSlotDetails() {
        var reads = 0
        val details = mapOf("lv" to JsonPrimitive(90))
        val tracked = object : Map<String, JsonElement> by details {
            override val entries: Set<Map.Entry<String, JsonElement>>
                get() {
                    reads++
                    return details.entries
                }
        }
        fun support(id: Int) = buildJsonObject {
            put("type", 1)
            val slot = buildJsonObject {
                put("svtId", id)
                if (id != 100) put("equipTarget1", JsonObject(tracked))
            }
            put("userSvtLeaderHash", JsonArray(listOf(slot)))
        }
        val kept = support(100)
        val group = JsonObject(mapOf("followerInfo" to JsonArray(listOf(support(300), kept))))
        val updated = JsonObject(mapOf("userFollower" to JsonArray(listOf(group))))
        val root = JsonObject(mapOf("cache" to JsonObject(mapOf("updated" to updated))))
        val (out, counts) = assertNotNull(SupportListFilter.filter(root, criteria))
        val result = out.getValue("cache").jsonObject.getValue("updated").jsonObject
        val followers = result.getValue("userFollower").jsonArray.single().jsonObject
        assertEquals(JsonArray(listOf(kept)), followers.getValue("followerInfo"))
        assertEquals(SupportListCounts(2, 1, 2, 1), counts)
        assertEquals(0, reads)
    }

    private fun payload(extra: String): ByteArray {
        val keep = """{"type":1,"userSvtLeaderHash":[{"svtId":100}]}"""
        val remove = """{"type":2,"userSvtLeaderHash":[{"svtId":300}]}"""
        val infos = "[$keep,$remove]"
        return """{"cache":{"updated":{"userFollower":[{"followerInfo":$infos}]}},"meta":$extra}""".toByteArray()
    }

    @Test fun aDuplicateEscapedKeyAfterRepeatedObjectsKeepsTheOriginalReply() {
        val first = """{"id":1,"name":"가","level":2}"""
        val last = """{"id":2,"name":"名","other":0,"\u0069d":4}"""
        val wire = payload("""[$first,{"id":9},$first,$last]""")
        val copy = wire.copyOf()
        assertNull(SupportListFilter.apply(wire, null, criteria))
        assertContentEquals(copy, wire)
    }

    @Test fun keyOrderAndLateEscapesAreIndependentAcrossObjects() {
        val rows = """[{"Aa":1,"BB":2},{"Aa":3},{"BB":4,"Aa":5},{"Aa":6,"BB":7,"\u540d":"\uac00\ud83d\ude00"}]"""
        val result = assertNotNull(SupportListFilter.apply(payload(rows), null, criteria))
        val expectedRows = """[{"Aa":1,"BB":2},{"Aa":3},{"BB":4,"Aa":5},{"Aa":6,"BB":7,"名":"가😀"}]"""
        val kept = """[{"type":1,"userSvtLeaderHash":[{"svtId":100}]}]"""
        val expected = """{"cache":{"updated":{"userFollower":[{"followerInfo":$kept}]}},"meta":$expectedRows}"""
        assertContentEquals(expected.toByteArray(), result.wire)
        assertEquals(SupportListCounts(2, 1, 2, 1), result.counts)
    }

    @Test fun aLateUnpairedSurrogateInAnUnusedFieldKeepsTheOriginalReply() {
        val wire = payload("""[{"note":"시험"},{"note":"\ud83d"}]""")
        assertNull(SupportListFilter.apply(wire, null, criteria))
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun keyTrackingStopsAtTheParsersDepthLimit() {
        val limit = Json.configuration.maxNestingDepth
        val nested = "[".repeat(limit - 1) + "{}" + "]".repeat(limit - 1)
        assertTrue(JsonRisks.found("[$nested]"))
        assertTrue(JsonRisks.found("{\"k\":$nested}"))
        assertFalse(JsonRisks.found(nested))
        assertFalse(JsonRisks.found(JsonPrimitive(nested).toString()))
    }
}
