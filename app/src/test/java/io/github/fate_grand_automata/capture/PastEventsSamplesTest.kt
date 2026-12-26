package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser
import io.github.fate_grand_automata.scripts.capture.applyParsed
import io.github.fate_grand_automata.scripts.event.EventListing
import io.github.fate_grand_automata.scripts.event.PastEvents
import io.github.fate_grand_automata.scripts.event.WarQuestIndex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PastEventsSamplesTest {
    @Test fun theKr20261207SampleWithAndWithoutTheWarIndex() {
        val samples = System.getenv("FGA_CAPTURE_SAMPLES")?.let(::File)
        val atlas = System.getenv("FGA_ATLAS_EXPORT")?.let(::File)
        assumeTrue(samples != null && samples.isDirectory, "FGA_CAPTURE_SAMPLES is not set")
        assumeTrue(atlas != null && atlas.isDirectory, "FGA_ATLAS_EXPORT is not set")
        val folder = samples!!.walkTopDown().firstOrNull {
            it.isDirectory && it.name == "20261207" && it.parentFile?.name == "KR"
        }
        assumeTrue(folder != null, "no KR/20261207 sample")
        val hosts = CaptureNames.HOST_SERVERS.entries.associate { (host, server) -> server to host }
        val parser = KotlinCaptureParser()
        var state: AccountState? = null
        var now = 0L
        folder!!.listFiles()!!.filter { it.name.endsWith(".meta.json") }.sortedBy { it.name }.forEach { meta ->
            val info = Json.parseToJsonElement(meta.readText()).jsonObject
            fun field(key: String) = (info[key] as? JsonPrimitive)?.contentOrNull
            val payload = File(folder, meta.name.removeSuffix(".meta.json") + ".body").readBytes()
            if (field("status")?.toIntOrNull() !in 200..299 || payload.isEmpty()) return@forEach
            val target = "https://${hosts.getValue(field("server")!!)}/${field("path")}"
            if (CaptureNames.isAccountPath(target) || CaptureNames.server(target) == null) return@forEach
            val parsed = parser.parse(target, payload, field("contentEncoding")) ?: return@forEach
            val time = (info["time"] as? JsonPrimitive)?.longOrNull ?: return@forEach
            now = maxOf(now, time)
            state = AccountState.applyParsed(state, target, parsed, time) ?: state
        }
        val raw = assertNotNull(eventInfoRawTables(assertNotNull(state)))
        val events = assertNotNull(EventListing.parse(File(atlas, "basic_event_KR.json").readText()))
        val wanted = WarQuestIndex.wantedWars(events)
        val index = assertNotNull(
            File(atlas, "nice_war_KR.json").inputStream().buffered().use { WarQuestIndex.parse(it, wanted) },
        )
        val records = pastEventRecords(raw)
        val withIndex = PastEvents.list(events, records, index, now) { null }
        val withoutIndex = PastEvents.list(events, records, null, now) { null }
        val ended = events.filter { EventListing.qualifies(it) && it.endedAt <= now }
        val anyTime = records.quests.filter { it.clearNum > 0 }.flatMap { q -> index.warsOf(q.questId) }.toSet()
            .let { wars -> ended.count { e -> e.warIds.any { it in wars } } }
        val dated = withIndex.count { it.joinedAt != null }
        fun year(t: Long) = java.time.Instant.ofEpochSecond(t).atZone(java.time.ZoneOffset.UTC).year
        val byYear = withIndex.groupingBy { year(it.endedAt) }.eachCount().toSortedMap()
        val qualifyingByYear = ended.groupingBy { year(it.endedAt) }.eachCount().toSortedMap()
        println(
            "PAST EVENTS KR 20261207 | qualifying ended ${ended.size} | wanted wars ${wanted.size} | " +
                "indexed wars ${index.questsByWar.size} quests ${index.questCount} | " +
                "with index ${withIndex.size} (dated $dated) | quest candidates ignoring periods $anyTime | " +
                "without index ${withoutIndex.size} | without-index rows inside with-index " +
                "${withoutIndex.count { r -> withIndex.any { it.eventId == r.eventId } }}",
        )
        println("PAST EVENTS KR 20261207 | rows by end year $byYear | qualifying by end year $qualifyingByYear")
        assertTrue(withoutIndex.map { it.eventId }.toSet().all { id -> withIndex.any { it.eventId == id } })
    }
}
