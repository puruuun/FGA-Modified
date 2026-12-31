package io.github.fate_grand_automata.capture.archive

import io.github.fate_grand_automata.capture.DailySummaryStore
import io.github.fate_grand_automata.capture.GachaSummary
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.dailySummaryWriter
import io.github.fate_grand_automata.scripts.capture.AccountState
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNull

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArchiveCountersTest {
    @get:Rule val folder = TemporaryFolder()
    private val root get() = folder.root
    private val stamp = 1_797_188_400L
    private val games = GameNameMap(gachas = mapOf(31L to GachaSummary(31, "FP", "friendPoint")))
    private fun current(vararg tables: Pair<String, String>) =
        archiveDay(AccountState(tables.toMap(), "[]", snapshotTime = stamp, lastUpdateTime = stamp), games).values

    @Test fun countClearsAtTheFurthestPhaseOnceAndExcludeFriendPointDraws() {
        val values = current(
            "userQuest" to """
                [{"questId":10,"questPhase":1,"clearNum":21},{"questId":10,"questPhase":2,"clearNum":9},
                 {"questId":20,"clearNum":4},{"questId":20,"clearNum":3}]
            """,
            "userGacha" to """[{"gachaId":31,"num":888},{"gachaId":8,"num":11},{"gachaId":8,"num":1}]""",
        )
        assertEquals(13L, values["questClears"])
        assertEquals(12L, values["otherSummons"])
    }

    @Test fun distinguishEmptyFromMissingInvalidOrOverflowedCounts() {
        val empty = current("userQuest" to "[]", "userGacha" to "[]")
        assertEquals(0L, empty["questClears"])
        assertEquals(0L, empty["otherSummons"])
        val invalid = current(
            "userQuest" to """[{"questId":1,"clearNum":-3}]""",
            "userGacha" to """[{"gachaId":5,"num":9223372036854775807},{"gachaId":7,"num":1}]""",
        )
        for (values in listOf(current(), invalid)) {
            assertNull(values["questClears"])
            assertNull(values["otherSummons"])
        }
    }

    @Test fun savedCounterSourceUsesTheSameSnapshotAndAppliesRegionSpecificGroups() {
        val path = File(root, "state.json")
        val names = File(root, "names").also { it.mkdirs() }
        File(names, "jp_nice_war_summary.json").writeText(
            """[{"id":44,"parentWarId":8395,"quests":[{"id":5,"name":"A"},{"id":6,"name":"A"}]}]""",
        )
        File(names, "jp_nice_gacha_summary.json").writeText(
            """[{"id":25,"name":"Other FP","type":"friendPoint"}]""",
        )
        val raw = AccountState(
            mapOf(
                "userQuest" to """[{"questId":5,"clearNum":10},{"questId":6,"clearNum":5}]""",
                "userGacha" to """[{"gachaId":25,"num":81},{"gachaId":2,"num":3}]""",
            ),
            "[]",
            snapshotTime = stamp - 5,
            lastUpdateTime = stamp,
        )
        path.bufferedWriter().use { raw.writeTo(it) }
        val light = raw.withRawTables(emptyMap())
        val cache = ArchiveCounterCatalog(names)
        val jp = cache.get("JP")
        assertEquals(mapOf("questClears" to 10L, "otherSummons" to 3L), jp.read(light, path))
        assertEquals(jp.read(raw), jp.read(light, path))
        assertEquals(mapOf("questClears" to 15L, "otherSummons" to 84L), cache.get("KR").read(light, path))
        assertEquals(emptyMap(), jp.read(light.withRawTables(emptyMap(), stamp + 1), path))
        path.writeText("{")
        assertEquals(emptyMap(), jp.read(light, path))
    }

    @Test fun savedSummariesUseTheSameRegionalNamesAsTheDashboard() {
        val accounts = File(root, "accounts").also { it.mkdirs() }
        val names = File(root, "names").also { it.mkdirs() }
        val seen = mutableListOf<ArchiveRecord>()
        val initial = ArchiveIntake.receiver
        try {
            ArchiveIntake.receiver = ArchiveReceiver { _, record -> seen.add(record) }
            val writer = dailySummaryWriter { GameNameMap() }
            for ((region, friendId) in listOf("KR" to 21, "JP" to 22)) {
                val prefix = if (region == "JP") "jp_" else ""
                File(names, "${prefix}nice_war_summary.json").writeText(
                    """[{"id":44,"parentWarId":8395,"quests":[{"id":5,"name":"A"},{"id":6,"name":"A"}]}]""",
                )
                File(names, "${prefix}nice_gacha_summary.json").writeText(
                    """[{"id":$friendId,"name":"FP","type":"friendPoint"}]""",
                )
                val data = AccountState(
                    mapOf(
                        "userQuest" to """[{"questId":5,"clearNum":7},{"questId":6,"clearNum":5}]""",
                        "userGacha" to """[{"gachaId":$friendId,"num":81},{"gachaId":2,"num":3}]""",
                    ),
                    "[]",
                    snapshotTime = stamp,
                    lastUpdateTime = stamp,
                )
                val id = "qa-$region"
                val saved = File(accounts, "$id.json")
                saved.bufferedWriter().use { data.writeTo(it) }
                writer.writeFor(DailySummaryStore.file(accounts, id), data.withRawTables(emptyMap()), id, region, saved)
            }
        } finally {
            ArchiveIntake.receiver = initial
        }
        assertEquals(listOf(3L, 3L), seen.map { it.day?.values?.get("otherSummons") })
        assertEquals(listOf(7L, 7L), seen.map { it.day?.values?.get("questClears") })
    }

    @Test fun dailyWriterReadsCountersOnlyForActiveArchive() {
        val original = ArchiveIntake.receiver
        val seen = mutableListOf<ArchiveRecord>()
        val saved = File(root, "state.json")
        val raw = AccountState(
            mapOf(
                "userGacha" to """[{"gachaId":1,"num":250},{"gachaId":3,"num":11}]""",
                "userQuest" to """[{"questId":11,"clearNum":3306}]""",
            ),
            "[]",
            snapshotTime = stamp,
            lastUpdateTime = stamp,
        )
        val light = raw.withRawTables(emptyMap())
        val writer = dailySummaryWriter { GameNameMap() }
        val file = File(root, "sample.daily-summary.json")
        saved.bufferedWriter().use { raw.writeTo(it) }
        try {
            ArchiveIntake.receiver = ArchiveReceiver { _, record -> seen.add(record) }
            writer.writeFor(file, light, "qa", "KR", saved)
            ArchiveIntake.receiver = null
            writer.writeFor(file, light, "qa", "KR", saved)
        } finally {
            ArchiveIntake.receiver = original
        }
        val values = checkNotNull(seen.single().day).values
        assertEquals(3306L, values["questClears"])
        assertEquals(11L, values["otherSummons"])
    }
}
