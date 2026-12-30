package io.github.fate_grand_automata.capture.archive

import io.github.fate_grand_automata.capture.GameDate
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArchiveIntegrityTest {
    @TempDir lateinit var root: File
    private val owner = ArchiveOwner.of("JP", "739")!!
    private val book by lazy { ArchiveBook(File(root, "queue")) }
    private val folder by lazy { LocalArchiveFolder(File(root, "folder")) }
    private val stamp = 1_797_188_400L
    private fun entry(n: Long) = ArchiveRecord.day(
        ArchiveDay(
            GameDate.of(stamp),
            stamp,
            mapOf("exp" to n),
            mapOf(44L to n),
            bonds = mapOf(21L to ArchiveBond(n, 5)),
        ),
    )

    @Test fun laterFailureNeverMixesANewItemFileWithOldSummaryOrBondsEvenAtTheSameTimestamp() {
        assertTrue(book.stage(owner, entry(1L)))
        assertTrue(book.flush(folder))
        val old = folder.root.walk().filter { it.isFile }.map { it.name }.toSet()
        assertTrue(book.stage(owner, entry(2L)))
        val failed = LocalArchiveFolder(folder.root, { if (it.name.startsWith("summary-")) it.writeText("") })
        assertFalse(book.flush(failed))
        val clean = ArchiveBook(File(root, "empty"))
        assertEquals(1L, clean.read(owner, folder, ArchiveDetail.Items).days.single().items?.get(44L))
        assertEquals(1L, clean.read(owner, folder, ArchiveDetail.Bonds).days.single().bonds?.get(21L)?.points)
        assertEquals(old, folder.root.walk().filter { it.isFile }.map { it.name }.toSet())
        assertTrue(book.flush(folder))
        assertEquals(2L, clean.read(owner, folder, ArchiveDetail.Items).days.single().items?.get(44L))
        assertEquals(2L, clean.read(owner, folder, ArchiveDetail.Bonds).days.single().bonds?.get(21L)?.points)
    }

    @Test fun summaryDoesNotAcceptDetailRowsAndDetailsDoNotRetainDifferentTables() {
        val full = entry(42)
        val month = full.date.take(7)
        for (part in listOf("summary", "items", "bonds")) {
            assertFailsWith<IllegalArgumentException> { ArchivePack(1, owner, month, part, listOf(full)) }
            val pack = ArchivePack(1, owner, month, part, listOf(full.project(part)))
            assertEquals(pack, ArchivePack.decode(pack.bytes().inputStream()))
        }
    }

    @Test fun aDamagedDateCannotExpandTheChartToSeveralThousandYears() {
        val valid = checkNotNull(entry(42).day)
        assertFailsWith<IllegalArgumentException> { ArchiveRecord.day(valid.copy(date = "9999-01-01")) }
        assertFailsWith<IllegalArgumentException> { ArchiveRecord.day(valid.copy(savedAt = stamp - 1)) }
        assertEquals(valid, ArchiveRecord.day(valid).day)
    }

    @Test fun omittedOrChangedDetailsAreMarkedAndNeverInventZero() {
        book.stage(owner, entry(4L))
        assertTrue(book.flush(folder))
        val f = folder.root.walk().first { it.name.startsWith("items-") }
        check(f.delete())
        val report = book.read(owner, folder, ArchiveDetail.Items)
        assertTrue(report.damaged)
        assertEquals(null, report.days.single().items)
        assertEquals(4L, report.days.single().values["exp"])
    }
}
