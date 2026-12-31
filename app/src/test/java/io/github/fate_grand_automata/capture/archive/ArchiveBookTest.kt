package io.github.fate_grand_automata.capture.archive

import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.GameDate
import io.github.fate_grand_automata.capture.OutsideLogEntry
import io.github.fate_grand_automata.scripts.capture.AccountDelta
import io.github.fate_grand_automata.scripts.capture.BattleGains
import io.github.fate_grand_automata.scripts.capture.ChangeSource
import io.github.fate_grand_automata.scripts.capture.OutsidePeriod
import io.github.fate_grand_automata.scripts.capture.RunGains
import io.github.fate_grand_automata.scripts.capture.SourceDelta
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.GZIPInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class LocalArchiveFolder(
    val root: File,
    private val onCreate: (File) -> Unit = {},
    private val onRead: (String) -> Unit = {},
) : ArchiveFolder {
    override fun names() = root.list().orEmpty().toSet()
    override fun folder(name: String, create: Boolean): ArchiveFolder? {
        val file = File(root, name)
        if (create) file.mkdirs()
        return if (file.isDirectory) LocalArchiveFolder(file, onCreate, onRead) else null
    }
    override fun read(name: String) = File(root, name).takeIf { it.isFile }?.let {
        onRead(name)
        it.inputStream()
    }
    override fun create(name: String, bytes: ByteArray) {
        val file = File(root, name)
        check(file.createNewFile())
        file.writeBytes(bytes)
        onCreate(file)
    }
    override fun remove(name: String) {
        check(File(root, name).delete())
    }
}

class ArchiveBookTest {
    @TempDir lateinit var root: File
    private val original = 1_797_188_400L
    private val kr = ArchiveOwner.of("KR", "secret-70001")!!
    private val jp = ArchiveOwner.of("JP", "secret-70001")!!
    private val kw = ArchiveOwner.of("KR", "secret-70002")!!
    private val selected get() = File(root, "archive")
    private val pending get() = File(root, "private")
    private val disk get() = LocalArchiveFolder(selected)

    @Test fun aSmallReportBudgetKeepsAllSummariesAndCanReadTheRequestedPartInANarrowerWindow() {
        val limited = ArchiveBook(pending, detailBudget = 150)
        for (i in 0..4) assertTrue(limited.stage(kr, ArchiveRecord.day(day(i, i + 1L))))
        assertTrue(limited.flush(disk))
        val all = limited.read(kr, disk, ArchiveDetail.Items)
        assertEquals(5, all.days.size)
        assertTrue(all.limited)
        assertFalse(all.damaged)
        val target = all.days.first().date
        val selected = limited.read(kr, disk, ArchiveDetail.Items, target, target)
        assertFalse(selected.limited)
        val first = selected.days.first()
        assertEquals(mapOf(711L to 1L, 722L to 0L), first.items)
        assertEquals(0L, first.items?.get(722L))
        assertEquals(setOf(711L, 722L), first.items?.keys)
        assertNull(first.items?.get(723L))
        assertEquals(15L, first.coins?.get(101L))
        assertTrue(selected.days.drop(1).all { it.items == null })
    }
    private fun day(n: Int, value: Long) = (original + 86400L * n).let {
        ArchiveDay(
            GameDate.of(it),
            it,
            mapOf("1" to value),
            mapOf(711L to value, 722L to 0L),
            mapOf(101L to 15L),
            mapOf(101L to ArchiveBond(value, 4, "caster")),
        )
    }
    private fun book() = ArchiveBook(pending)
    private fun packs() = selected.walkTopDown().filter { it.isFile }.toList()
    private fun plain() = packs().joinToString("\n") {
        GZIPInputStream(it.inputStream()).bufferedReader().use { it.readText() }
    }

    @Test fun combinedComparisonKeepsDetailsWithinOneWindowOneOwnerAndOneBudget() {
        val b = book()
        val first = day(0, 2)
        val second = day(1, 17)
        b.stage(kr, ArchiveRecord.day(first))
        b.stage(kr, ArchiveRecord.day(second))
        b.stage(jp, ArchiveRecord.day(day(1, 92)))
        val mixed = ArchiveDetail.Both
        fun checkRows() {
            val report = b.read(kr, disk, mixed, second.date, second.date)
            assertFalse(report.damaged)
            assertEquals(first.copy(items = null, coins = null, bonds = null), report.days.first())
            assertEquals(second, report.days.last())
            assertEquals(92L, b.read(jp, disk, mixed).days.single().bonds?.get(101L)?.points)
            val limited = ArchiveBook(pending, detailBudget = 220).read(kr, disk, mixed)
            assertTrue(limited.limited)
            assertEquals(listOf(first.values, second.values), limited.days.map { it.values })
            assertTrue(limited.days.all { it.items == null && it.bonds == null && it.coins == null })
        }
        checkRows()
        assertTrue(b.flush(disk))
        checkRows()
    }

    @Test fun aMixedReportKeepsTheMatchingHalfWhenOneDetailRevisionIsStale() {
        val b = book()
        val a = day(0, 41)
        val newer = day(0, 42)
        b.stage(kr, ArchiveRecord.day(a))
        assertTrue(b.flush(disk))
        fun items() = packs().single { it.name.startsWith("items-") }
        val oldItems = items().readBytes()
        b.stage(kr, ArchiveRecord.day(newer))
        assertTrue(b.flush(disk))
        val current = items().readBytes()
        items().writeBytes(oldItems)
        val partial = b.read(kr, disk, ArchiveDetail.Both)
        assertTrue(partial.damaged)
        assertEquals(newer.copy(items = null, coins = null), partial.days.single())
        items().writeBytes(current)
        val complete = b.read(kr, disk, ArchiveDetail.Both)
        assertFalse(complete.damaged)
        assertEquals(newer, complete.days.single())
    }

    @Test fun priorDaysSurviveRestartsRolloverAndRepeatedWritesAtTheSameTimestamp() {
        val first = book()
        for (i in 0..42) first.stage(kr, ArchiveRecord.day(day(i, i.toLong())))
        first.stage(kr, ArchiveRecord.day(day(42, 90)))
        first.stage(jp, ArchiveRecord.day(day(0, 91)))
        first.stage(kw, ArchiveRecord.day(day(1, 92)))
        assertEquals(45, book().pendingCount())
        assertTrue(book().flush(disk))
        assertEquals(0, book().pendingCount())
        val result = book().read(kr, disk)
        assertFalse(result.damaged)
        assertEquals(43, result.days.size)
        assertEquals(0L, result.days.first().values["1"])
        assertEquals(90L, result.days.last().values["1"])
        assertEquals(91L, book().read(jp, disk).days.single().values["1"])
        assertEquals(92L, book().read(kw, disk).days.single().values["1"])
        assertTrue(packs().none { "secret" in it.path })
        assertTrue(packs().any { "/KR/" in it.invariantSeparatorsPath && "/2027-01/" in it.invariantSeparatorsPath })
        assertTrue(packs().size <= 12)
    }

    @Test fun failedOrInterruptedCopyPreservesGoodVersionAndDurableQueue() {
        val b = book()
        b.stage(kr, ArchiveRecord.day(day(0, 5)))
        assertTrue(b.flush(disk))
        val prior = plain()
        b.stage(kr, ArchiveRecord.day(day(0, 8)))
        val broken = LocalArchiveFolder(selected, { f -> f.writeBytes(f.readBytes().dropLast(4).toByteArray()) })
        assertFalse(b.flush(broken))
        assertEquals(1, book().pendingCount())
        assertEquals(prior, plain())
        assertEquals(8L, book().read(kr, null).days.single().values["1"])
        var present = true
        assertFalse(book().flush(LocalArchiveFolder(selected, { present = false })) { present })
        assertEquals(1, book().pendingCount())
        assertEquals(prior, plain())
        assertTrue(book().flush(disk))
        assertEquals(0, book().pendingCount())
        assertEquals(8L, book().read(kr, disk).days.single().values["1"])
    }

    @Test fun badMonthIsReportedAndNotReplacedWhileAnotherMonthCanStillBeRead() {
        val b = book()
        b.stage(kr, ArchiveRecord.day(day(0, 3)))
        b.stage(kr, ArchiveRecord.day(day(35, 4)))
        assertTrue(b.flush(disk))
        val pack = packs().single { it.parentFile?.name == "2026-12" && it.name.startsWith("summary-") }
        val damaged = pack.readBytes().copyOf(17)
        pack.writeBytes(damaged)
        val old = book().read(kr, disk)
        assertTrue(old.damaged)
        assertEquals(4L, old.days.single().values["1"])
        b.stage(kr, ArchiveRecord.day(day(0, 5)))
        assertFalse(b.flush(disk))
        assertEquals(1, b.pendingCount())
        assertTrue(pack.readBytes().contentEquals(damaged))
    }

    @Test fun onlyRequestedAccountAndMonthDetailsAreRead() {
        val b = book()
        b.stage(kr, ArchiveRecord.day(day(0, 4)))
        b.stage(kr, ArchiveRecord.day(day(35, 9)))
        assertTrue(b.flush(disk))
        val reads = mutableListOf<String>()
        val volume = LocalArchiveFolder(selected, onRead = { reads += it })
        val base = b.read(kr, volume)
        assertTrue(reads.all { it.startsWith("summary-") })
        assertTrue(base.days.all { it.items == null && it.bonds == null })
        val december = b.read(kr, volume, ArchiveDetail.Items, "2026-12-01", "2026-12-31")
        assertEquals(1, reads.count { it.startsWith("items-") })
        assertEquals(0L, december.days.first().items?.get(722))
        assertEquals(15L, december.days.first().coins?.get(101))
        assertNull(december.days.last().items)
        assertTrue(reads.none { it.startsWith("bonds-") })
        val bond = b.read(kr, volume, ArchiveDetail.Bonds)
        assertEquals(9L, bond.days.last().bonds?.get(101)?.points)
        assertEquals(2, reads.count { it.startsWith("bonds-") })
    }

    @Test fun repeatedEventsAreIdempotentAndDoNotExportNamesOrPaths() {
        val b = book()
        val now = original * 1000
        for (i in 1..55) {
            val record = battleLogFixture("private-run-$i").copy(
                endedAt = now + i,
                accountName = "secret",
                configName = "secret strategy",
                accountId = "secret-70001",
                configId = "secret-config",
                reasonText = "secret message",
                gains = RunGains(battles = listOf(BattleGains(1, qp = 500), BattleGains(2, qp = 200))),
            )
            b.stage(kr, ArchiveRecord.run(record))
            val outside = OutsideLogEntry(
                "private-outside-$i",
                "secret-70001",
                "secret",
                now,
                now + 5,
                OutsidePeriod(
                    "secret-70001",
                    now,
                    now + 5,
                    listOf(SourceDelta(ChangeSource(ChangeSource.Group.Other, "secret"), AccountDelta(qp = 504))),
                ),
            )
            b.stage(kr, ArchiveRecord.outside(outside))
            if (i == 1) {
                assertTrue(b.flush(disk))
                b.stage(kr, ArchiveRecord.run(record))
                b.stage(kr, ArchiveRecord.outside(outside))
            }
        }
        assertTrue(b.flush(disk))
        val decoded = plain()
        assertFalse("secret" in decoded)
        assertFalse("private-run-" in decoded)
        assertFalse("private-outside-" in decoded)
        assertEquals(55, Regex("\\b500\\b").findAll(decoded).count())
        assertEquals(55, Regex("\\b200\\b").findAll(decoded).count())
        assertEquals(55, Regex("\\b504\\b").findAll(decoded).count())
    }

    @Test fun queueLimitNeverDiscardsTheEarlierDayOrSilentlyAcceptsAnUnknownServer() {
        val limited = ArchiveBook(pending, maxEntries = 1)
        assertTrue(limited.stage(kr, ArchiveRecord.day(day(0, 11))))
        assertTrue(limited.stage(kr, ArchiveRecord.day(day(0, 12))))
        assertFalse(limited.stage(kr, ArchiveRecord.day(day(1, 13))))
        assertEquals(12L, book().read(kr, null).days.single().values["1"])
        assertNull(ArchiveOwner.of("Unrecognized", "abc"))
        assertNull(ArchiveOwner.of("KR", ""))
        assertNotNull(ArchiveOwner.of("JP", "known"))
    }
}
