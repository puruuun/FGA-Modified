package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser
import io.github.fate_grand_automata.scripts.capture.applyParsed
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DailySummarySamplesTest {
    @TempDir lateinit var directory: File

    @Test fun localSamplesWriteOneSummaryFilePerAccount() {
        val samples = System.getenv("FGA_CAPTURE_SAMPLES")?.let(::File)
        assumeTrue(samples != null, "FGA_CAPTURE_SAMPLES is not set")
        val hosts = CaptureNames.HOST_SERVERS.entries.associate { (host, server) -> server to host }
        val folders = samples!!.walkTopDown().filter {
            it.isDirectory && it.listFiles()?.any { f -> f.name.endsWith(".meta.json") } == true
        }.sortedBy { it.path }.toList()
        val parser = KotlinCaptureParser()
        var accounts = 0
        var rows = 0
        var failures = 0
        var writeNanos = 0L
        var saves = 0
        for ((index, folder) in folders.withIndex()) {
            val root = File(directory, "s$index")
            val timed = DailySummaryWriter { file, state ->
                val names = everyCollectedServant(state)
                val start = System.nanoTime()
                try {
                    DailySummaryStore.write(file, DailySummaryStore.row(state, names))
                } finally {
                    writeNanos += System.nanoTime() - start
                    saves++
                }
            }
            val store = kotlinAccounts(warn = {
                if (it ==
                    "writing the daily summary failed"
                ) {
                    failures++
                }
            }, daily = timed).apply { load(root) }
            var time = 1_800_000_000L
            folder.listFiles()!!.filter { it.name.endsWith(".meta.json") }.sortedBy { it.name }.forEach { meta ->
                val info = Json.parseToJsonElement(meta.readText()).jsonObject
                fun field(key: String) = (info[key] as? JsonPrimitive)?.contentOrNull
                val payload = File(folder, meta.name.removeSuffix(".meta.json") + ".body").readBytes()
                if (field("status")?.toIntOrNull() !in 200..299 || payload.isEmpty()) return@forEach
                val target = "https://${hosts.getValue(field("server")!!)}/${field("path")}"
                if (CaptureNames.isAccountPath(target) || CaptureNames.server(target) == null) return@forEach
                val parsed = parser.parse(target, payload, field("contentEncoding")) ?: return@forEach
                time += 60
                store.apply(target, parsed.view, time, loadPrevious = !parsed.replacesAccount) {
                    AccountState.applyParsed(it, target, parsed, time)
                }
                store.save()
            }
            for (id in store.ids) {
                accounts++
                val saved = DailySummaryStore.rows(DailySummaryStore.file(File(root, "accounts"), id))
                assertTrue(saved.isNotEmpty())
                rows += saved.size
            }
        }
        println(
            "DAILY SUMMARY SAMPLES folders=${folders.size} accounts=$accounts rows=$rows saves=$saves " +
                "averageWriteMs=${if (saves == 0) 0 else writeNanos / saves / 1_000_000} warnings=$failures",
        )
        assertTrue(folders.isNotEmpty())
        assertEquals(0, failures)
    }

    private fun everyCollectedServant(state: AccountState) = GameNameMap(
        servantData = DashboardStateTables(state).rows("userSvtCollection").orEmpty()
            .mapNotNull { it.number("svtId") }
            .associateWith { AtlasBasic(it, type = "normal", rarity = 5) },
    )
}
