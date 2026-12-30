package io.github.fate_grand_automata.capture.archive

import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.GameDate
import io.github.fate_grand_automata.capture.OutsideLogEntry
import io.github.fate_grand_automata.scripts.capture.BattleGains
import io.github.fate_grand_automata.scripts.capture.OutsidePeriod
import io.github.fate_grand_automata.scripts.capture.RunGains
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArchiveHistoryTest {
    @TempDir lateinit var root: File
    private val kr = ArchiveOwner.of("KR", "400")!!
    private val jp = ArchiveOwner.of("JP", "400")!!
    private val book by lazy { ArchiveBook(File(root, "queue")) }
    private val opened = mutableListOf<String>()
    private val tree by lazy { LocalArchiveFolder(File(root, "tree"), onRead = { opened += it }) }
    private var saving = true
    private var mounted = true
    private val service by lazy { ArchiveService(book, { saving }, { "root" }, { _, _ -> tree.takeIf { mounted } }) }
    private val reset = 1_797_188_400L
    private val time = reset + 3600
    private val date = GameDate.of(time)
    private val recent =
        ArchiveDay(
            date,
            time,
            mapOf("login" to 20L),
            items = mapOf(42L to 90),
            bonds = mapOf(88L to ArchiveBond(75L, 3L)),
        )
    private val run = ArchiveRecord.run(
        battleLogFixture("1").copy(
            accountId = "400",
            endedAt = time * 1000,
            totalTime = 1500,
            gains = RunGains(battles = listOf(BattleGains(5, qp = 50))),
        ),
    )
    private val outside = ArchiveRecord.outside(
        OutsideLogEntry(
            "2",
            "400",
            "name",
            time * 1000,
            time * 1000 + 1,
            OutsidePeriod(
                "400",
                time * 1000,
            ),
        ),
    )

    @Test fun manualImportUpdatesOnlyNewerObservationsInPendingAndStoredDays() = runBlocking {
        val initial = recent.copy(values = mapOf("fp" to 3L))
        val newer = recent.copy(savedAt = time + 10, values = mapOf("fp" to 9L))
        for ((owner, online) in listOf(kr to true, jp to false)) {
            mounted = online
            assertTrue(service.importHistory(owner, flowOf(ArchiveRecord.day(initial))))
            val empty = ArchiveDay(date, time + 10, emptyMap())
            assertTrue(
                service.importHistory(
                    owner,
                    flowOf(
                        ArchiveRecord.day(newer),
                        ArchiveRecord.day(empty),
                        ArchiveRecord.day(initial),
                        ArchiveRecord.legacy(empty.copy(savedAt = time + 20)),
                    ),
                ),
            )
            assertEquals(9L, service.days(owner).days.single().values["fp"])
            mounted = true
            service.sync()
            assertEquals(newer.copy(items = null), service.days(owner, ArchiveDetail.Bonds).days.single())
            mounted = false
            assertTrue(service.importHistory(owner, flowOf(ArchiveRecord.day(empty))))
            mounted = true
            service.sync()
            assertEquals(newer.copy(bonds = null), service.days(owner, ArchiveDetail.Items).days.single())
        }
    }

    @Test fun repairedBattlesReplaceOnlyIncompleteRunsInPendingAndStoredHistory() = runBlocking {
        val entry = battleLogFixture("same").copy(endedAt = time * 1000, totalTime = 1)
        val partial = ArchiveRecord.run(entry.copy(gains = RunGains(storedBattleCount = 1)))
        fun full(qp: Long) =
            ArchiveRecord.run(entry.copy(gains = RunGains(battles = listOf(BattleGains(time, qp = qp)))))
        for ((owner, online) in listOf(kr to true, jp to false)) {
            mounted = online
            assertTrue(book.stage(owner, partial))
            service.sync()
            assertTrue(service.importHistory(owner, flowOf(full(1337))))
            assertEquals(listOf(full(1337)), service.logs(owner, date).records)
            mounted = true
            service.sync()
            assertTrue(service.importHistory(owner, flowOf(full(1337), full(4))))
            mounted = false
            assertFalse(service.importHistory(owner, flowOf(partial)))
            mounted = true
            assertEquals(listOf(full(1337)), service.logs(owner, date).records)
            service.sync()
            assertEquals(listOf(full(1337)), service.logs(owner, date).records)
        }
    }

    @Test fun aBurstOfShortLogsPreservesEveryCommittedEntryAndTheLastSameDayUpdate() = runBlocking {
        mounted = false
        repeat(55) { i ->
            service.offer(
                kr,
                ArchiveRecord.run(battleLogFixture("run-$i").copy(endedAt = time * 1000 + i, totalTime = 1500)),
            )
            service.offer(kr, ArchiveRecord.day(recent.copy(values = mapOf("login" to i.toLong()))))
        }
        service.sync()
        assertFalse(service.status.value.overflow)
        assertEquals(55, service.logs(kr, date).records.size)
        assertEquals(54L, service.days(kr).days.single().values["login"])
        mounted = true
        service.sync()
        assertEquals(55, service.logs(kr, date).records.size)
        assertEquals(0, book.pendingCount())
    }

    @Test fun aRunEndingAtFourStillBelongsToItsStartingGameDay() = runBlocking {
        val closing = ArchiveRecord.run(battleLogFixture("end").copy(endedAt = reset * 1000, totalTime = 1500))
        val opening = ArchiveRecord.run(battleLogFixture("start").copy(endedAt = reset * 1000 + 1500, totalTime = 1500))
        assertEquals("2026-12-13", closing.date)
        assertEquals("2026-12-14", opening.date)
        assertTrue(service.importHistory(jp, flowOf(closing, opening)))
        assertEquals(listOf(closing), service.logs(jp, closing.date).records)
        assertEquals(listOf(opening), service.logs(jp, opening.date).records)
    }

    @Test fun importingOldRowsCannotEraseRicherDaysIncludingPendingAndRepeatedLogs() = runBlocking {
        val legacy = ArchiveRecord.day(recent.copy(items = null, values = emptyMap(), bonds = null))
        val past = recent.copy(date = GameDate.of(time - 86400), savedAt = time - 86400)
        val records = flowOf(legacy, ArchiveRecord.day(past), run, outside)
        book.stage(kr, ArchiveRecord.day(recent))
        assertTrue(service.importHistory(kr, records))
        assertTrue(service.importHistory(kr, records))
        val days = service.days(kr, ArchiveDetail.Bonds).days
        assertEquals(2, days.size)
        assertEquals(20L, days.last().values["login"])
        assertEquals(75L, days.last().bonds?.get(88L)?.points)
        assertEquals(90L, service.days(kr, ArchiveDetail.Items).days.last().items?.get(42L))
        assertEquals(2, service.logs(kr, date).records.size)
        assertTrue(service.logs(jp, date).records.isEmpty())
        assertTrue(service.days(jp).days.isEmpty())
    }

    @Test fun logListingReadsNoPayloadAndOneDayNeverLoadsAnother() = runBlocking {
        val tomorrow = ArchiveRecord.run(
            battleLogFixture("day2").copy(endedAt = (time + 86400) * 1000, totalTime = 200),
        )
        assertTrue(service.importHistory(kr, flowOf(run, tomorrow, outside)))
        opened.clear()
        saving = false
        assertEquals(listOf(tomorrow.date, date), service.logs(kr, null).dates)
        assertTrue(opened.isEmpty())
        val selected = service.logs(kr, date)
        assertFalse(selected.damaged)
        assertEquals(2, selected.records.size)
        assertEquals(50L, selected.records.mapNotNull { it.run }.single().gains?.battles?.single()?.qp)
        assertTrue(opened.none { it.startsWith(tomorrow.group + "-") })
        assertFalse(service.importHistory(kr, flowOf(ArchiveRecord.day(recent))))
        assertTrue(service.days(kr).days.isEmpty())
    }

    @Test fun pendingLogsSurviveMissingFolderAndBrokenRecordsAreNotPresentedAsEmptySuccess() = runBlocking {
        mounted = false
        assertTrue(service.importHistory(kr, flowOf(run, outside)))
        assertEquals(2, book.pendingCount())
        assertEquals(setOf(run, outside), service.logs(kr, date).records.toSet())
        mounted = true
        service.sync()
        val file = tree.root.walk().first { it.name.startsWith("runs-") }
        file.writeText("invalid")
        val result = service.logs(kr, date)
        assertTrue(result.damaged)
        assertEquals(listOf(outside), result.records)
        assertEquals(0, book.pendingCount())
    }

    @Test fun folderSwitchDuringImportStopsReadingAndAnOffScreenAccountCannotOverwriteTheNextOne() = runBlocking {
        var location = "first"
        val other = ArchiveService(book, { true }, { location }, { _, _ -> tree })
        val stream = kotlinx.coroutines.flow.flow {
            emit(run)
            location = "second"
            emit(outside)
        }
        assertFalse(other.importHistory(kr, stream))
        assertEquals(1, book.pendingCount())
        assertTrue(other.logs(jp, date).records.isEmpty())
        assertEquals(listOf(run), other.logs(kr, date).records)
    }
}
