package io.github.fate_grand_automata.capture.archive

import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.GameDate
import io.github.fate_grand_automata.capture.OutsideLogEntry
import io.github.fate_grand_automata.scripts.capture.AccountDelta
import io.github.fate_grand_automata.scripts.capture.ChangeSource
import io.github.fate_grand_automata.scripts.capture.OutsidePeriod
import io.github.fate_grand_automata.scripts.capture.SourceDelta
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GrowthTransferTest {
    @TempDir lateinit var tmp: File
    private val original = 1_797_192_000L
    private val owner = ArchiveOwner.of("KR", "synthetic-owner-707")!!
    private val alt = ArchiveOwner.of("KR", "synthetic-owner-708")!!
    private val jp = ArchiveOwner.of("JP", "synthetic-owner-707")!!
    private val source get() = LocalArchiveFolder(File(tmp, "old"))
    private val target get() = LocalArchiveFolder(File(tmp, "new"))
    private val backup get() = File(tmp, "record.zip")
    private val book by lazy { ArchiveBook(File(tmp, "queue")) }

    private fun day(n: Int, value: Long, later: Long = 0L): ArchiveDay {
        val t = original + 86400L * n + later
        return ArchiveDay(
            GameDate.of(t),
            t,
            mapOf("level" to 155L, "bond" to value, "otherSummons" to 15L),
            mapOf(7L to value),
            mapOf(771L to 19L),
            mapOf(77L to ArchiveBond(value, 5, "caster")),
        )
    }

    private fun sample() {
        val time = original * 1000
        val run = battleLogFixture("test-run").copy(
            endedAt = time,
            accountName = "secret-raw",
            configName = "secret-script",
        )
        val outside = OutsideLogEntry(
            "test-period",
            "synthetic-owner-707",
            "secret-raw",
            time,
            time + 5,
            OutsidePeriod(
                "synthetic-owner-707",
                time,
                time + 5,
                listOf(SourceDelta(ChangeSource(ChangeSource.Group.Other, "private-path"), AccountDelta(qp = 504))),
                total = AccountDelta(qp = 504),
            ),
        )
        assertTrue(book.stage(owner, ArchiveRecord.run(run)))
        assertTrue(book.stage(owner, ArchiveRecord.outside(outside)))
        assertTrue(book.stage(owner, ArchiveRecord.day(day(0, 100))))
        assertTrue(book.stage(owner, ArchiveRecord.day(day(32, 200))))
        assertTrue(book.stage(alt, ArchiveRecord.day(day(0, 993))))
        assertTrue(book.stage(jp, ArchiveRecord.day(day(0, 999))))
        assertTrue(book.flush(source))
        backup.outputStream().use { GrowthTransfer.export(source, owner, "테스트 마스터", it) }
    }

    @Test fun readsWholeHistoryBeforeLoginWithoutRewritingLiveFiles() {
        sample()
        val report = GrowthTransfer.inspect(backup)
        assertEquals(owner, report.owner)
        assertEquals("테스트 마스터", report.name)
        assertEquals(2, report.days)
        assertEquals(1, report.runs)
        assertEquals(1, report.outside)
        assertEquals(day(32, 200).date, report.last)
        assertTrue(GrowthTransfer.restore(backup, report, target))
        assertEquals(listOf(report), GrowthTransfer.imported(target))
        val read = book.read(owner, target, ArchiveDetail.Both)
        assertFalse(read.damaged)
        assertEquals(listOf(day(0, 100), day(32, 200)), read.days)
        val logs = book.logs(owner, target, null) {}
        assertEquals(listOf(day(0, 100).date), logs.dates)
        val events = book.logs(owner, target, logs.dates.single()) {}
        assertFalse(events.damaged)
        assertEquals(2, events.records.size)
        assertEquals(504L, events.records.single { it.outside != null }.outside?.total?.qp)
        assertTrue(book.read(alt, target).days.isEmpty())
        assertTrue(book.read(jp, target).days.isEmpty())
        val before = target.root.walk().count()
        assertFalse(GrowthTransfer.restore(backup, report, target))
        assertEquals(before, target.root.walk().count())
        val text = ZipFile(backup).use { zip ->
            zip.entries().asSequence().joinToString { entry ->
                val stream = zip.getInputStream(entry)
                val data = if (entry.name.endsWith(".gz")) GZIPInputStream(stream) else stream
                data.bufferedReader().use { entry.name + it.readText() }
            }
        }
        for (raw in listOf("synthetic-owner-707", "secret-raw", "secret-script", "private-path", alt.code, jp.code)) {
            assertFalse(raw in text)
        }
    }

    @Test fun existingAndExtendedBondDetailsRoundTripTogether() {
        val old = day(0, 90)
        val counts = (100000L..100599L).associateWith { it % 12 }
        val current = day(1, 100).copy(
            values = old.values.toMutableMap().apply { storeBondExceeds(counts) },
            bonds = counts.keys.associateWith { ArchiveBond(123, 10, "caster") },
        )
        for (row in listOf(old, current)) assertTrue(book.stage(jp, ArchiveRecord.day(row)))
        assertTrue(book.flush(source))
        val report = backup.outputStream().use { GrowthTransfer.export(source, jp, "マスター", it) }
        assertTrue(GrowthTransfer.restore(backup, report, target))
        val days = book.read(jp, target, ArchiveDetail.Bonds).days
        assertTrue(days.first().bondExceeds().isEmpty())
        assertEquals(counts, days.last().bondExceeds())
        assertEquals(current.bonds, days.last().bonds)
    }

    @Test fun preservesBothSidesOfTheGameDayBoundary() {
        val early = day(0, 90, -3601)
        val current = day(0, 120, -3600)
        assertEquals("2026-12-13", early.date)
        assertEquals("2026-12-14", current.date)
        for (row in listOf(early, current)) assertTrue(book.stage(jp, ArchiveRecord.day(row)))
        assertTrue(book.flush(source))
        val report = backup.outputStream().use { GrowthTransfer.export(source, jp, "マスター", it) }
        assertTrue(GrowthTransfer.restore(backup, report, target))
        assertEquals(listOf(early, current), book.read(jp, target, ArchiveDetail.Both).days)
    }

    @Test fun newerCompleteDaysWinTiesStayLocalAndReexportWorks() {
        sample()
        for (row in listOf(day(0, 550), day(32, 13, -1), day(36, 230))) {
            assertTrue(book.stage(owner, ArchiveRecord.day(row)))
        }
        assertTrue(book.flush(target))
        val before = target.root.walk().filter { it.isFile }.associateWith { it.readBytes().toList() }
        assertTrue(GrowthTransfer.restore(backup, GrowthTransfer.inspect(backup), target))
        before.forEach { (file, bytes) -> assertEquals(bytes, file.readBytes().toList()) }
        val expected = listOf(day(0, 550), day(32, 200), day(36, 230))
        assertEquals(expected, book.read(owner, target, ArchiveDetail.Both).days)
        val exported = File(tmp, "second.zip")
        exported.outputStream().use { GrowthTransfer.export(target, owner, "マスター", it) }
        val phone = LocalArchiveFolder(File(tmp, "third"))
        assertTrue(GrowthTransfer.restore(exported, GrowthTransfer.inspect(exported), phone))
        assertEquals(expected, book.read(owner, phone, ArchiveDetail.Both).days)
        assertTrue(book.stage(owner, ArchiveRecord.day(day(32, 600, 1))))
        assertTrue(book.flush(target))
        assertEquals(day(32, 600, 1), book.read(owner, target, ArchiveDetail.Both).days[1])
    }

    @Test fun damagedMixedOrIncompleteFilesNeverPublishRecords() {
        sample()
        val report = GrowthTransfer.inspect(backup)
        val broken = File(tmp, "bad.zip")
        broken.writeBytes(backup.readBytes().dropLast(10).toByteArray())
        assertFails { GrowthTransfer.inspect(broken) }
        for (fault in listOf("owner", "revision", "missing", "name", "path", "oversize", "digest")) {
            ZipFile(backup).use { source ->
                ZipOutputStream(broken.outputStream()).use { out ->
                    for (entry in source.entries().asSequence()) {
                        var name = entry.name
                        var bytes = source.getInputStream(entry).use { it.readBytes() }
                        if (fault == "digest" && name == "growth-history.json") {
                            bytes = bytes.decodeToString().replace(report.digest, "f".repeat(64)).toByteArray()
                        }
                        if (name.endsWith("items.gz")) {
                            val pack = ArchivePack.decode(bytes.inputStream())
                            when (fault) {
                                "owner" -> bytes = pack.copy(owner = jp).bytes()

                                "revision" -> bytes = pack.copy(
                                    rows = listOf(
                                        ArchiveRecord.day(
                                            day(
                                                if (pack.month ==
                                                    day(0, 0).date.take(7)
                                                ) {
                                                    0
                                                } else {
                                                    32
                                                },
                                                42,
                                            ),
                                        ).project("items"),
                                    ),
                                ).bytes()

                                "missing" -> continue

                                "name" -> name = name.replace("items", "invalid")

                                "path" -> name = "../$name"

                                "oversize" -> bytes = ByteArray(ArchivePack.MAX_BYTES + 1)
                            }
                        }
                        out.putNextEntry(ZipEntry(name))
                        out.write(bytes)
                        out.closeEntry()
                    }
                }
            }
            assertFails(fault) { GrowthTransfer.inspect(broken) }
            assertFails(fault) { GrowthTransfer.restore(broken, report, target) }
            assertTrue(book.read(owner, target).days.isEmpty())
            assertTrue(GrowthTransfer.imported(target).isEmpty())
        }
    }

    @Test fun anInterruptedCopyNeverPublishesEvenWhenItsFirstPartWasReadBack() {
        sample()
        val report = GrowthTransfer.inspect(backup)
        val parts = mutableListOf<File>()
        val interrupted = LocalArchiveFolder(target.root, onCreate = { file ->
            parts.add(file)
            if (parts.size == 4) check(parts.first().renameTo(File(tmp, "unavailable.gz")))
        })
        assertFails { GrowthTransfer.restore(backup, report, interrupted) }
        assertTrue(GrowthTransfer.imported(target).isEmpty())
        assertTrue(book.read(owner, target).days.isEmpty())
        assertTrue(GrowthTransfer.restore(backup, report, target))
        assertEquals(2, book.read(owner, target, ArchiveDetail.Both).days.size)
    }

    @Test fun missingRunIsReportedAndTheOriginalFileRepairsTheWholeAccount() {
        sample()
        val report = GrowthTransfer.inspect(backup)
        assertTrue(GrowthTransfer.restore(backup, report, target))
        val missing = target.root.walk().single { it.name.startsWith("runs-") }
        check(missing.renameTo(File(tmp, "moved.gz")))
        assertTrue(book.logs(owner, target, null) {}.damaged)
        assertTrue(book.logs(owner, target, report.first) {}.damaged)
        assertFails {
            File(tmp, "missing-run.zip").outputStream().use { GrowthTransfer.export(target, owner, "test", it) }
        }
        assertTrue(GrowthTransfer.restore(backup, report, target))
        val logs = book.logs(owner, target, report.first) {}
        assertFalse(logs.damaged)
        assertEquals(2, logs.records.size)
        assertEquals(listOf(report), GrowthTransfer.imported(target))
        assertFalse(GrowthTransfer.restore(backup, report, target))
        val saved = File(tmp, "new.zip")
        saved.outputStream().use { GrowthTransfer.export(target, owner, report.name, it) }
        assertEquals(report, GrowthTransfer.inspect(saved))
    }

    @Test fun aCorruptedPartOrLostMonthCanBeRestoredWithoutChangingOtherAccounts() {
        sample()
        val report = GrowthTransfer.inspect(backup)
        assertTrue(book.stage(jp, ArchiveRecord.day(day(1, 321))))
        assertTrue(book.flush(target))
        assertTrue(GrowthTransfer.restore(backup, report, target))
        val base = target.root.resolve("KR").resolve(owner.code)
        fun current() = base.listFiles()!!.filter { it.isDirectory }.maxBy { it.name }
        val file = current().walk().first { it.name.startsWith("items-") }
        file.writeBytes(byteArrayOf(1, 2, 3))
        assertTrue(book.read(owner, target, ArchiveDetail.Both).damaged)
        assertTrue(GrowthTransfer.restore(backup, report, target))
        assertFalse(book.read(owner, target, ArchiveDetail.Both).damaged)
        assertTrue(file.readBytes().contentEquals(byteArrayOf(1, 2, 3)))
        check(current().resolve(report.last.take(7)).renameTo(File(tmp, "missing-month")))
        assertTrue(book.read(owner, target).damaged)
        assertFails {
            File(tmp, "missing-month.zip").outputStream().use { GrowthTransfer.export(target, owner, "test", it) }
        }
        assertTrue(GrowthTransfer.restore(backup, report, target))
        assertEquals(listOf(day(0, 100), day(32, 200)), book.read(owner, target, ArchiveDetail.Both).days)
        assertEquals(listOf(day(1, 321)), book.read(jp, target, ArchiveDetail.Both).days)
    }

    @Test fun failedReceiptAndDamagedLayerDoNotHideHealthyLocalDays() {
        sample()
        val report = GrowthTransfer.inspect(backup)
        val local = day(1, 321)
        assertTrue(book.stage(owner, ArchiveRecord.day(local)))
        assertTrue(book.flush(target))
        assertTrue(GrowthTransfer.restore(backup, report, target))
        val account = target.root.resolve("KR").resolve(owner.code)
        val receipt = account.listFiles()!!.single { it.isFile }
        val marker = receipt.readBytes()
        receipt.writeBytes(ByteArray(5000))
        assertTrue(GrowthTransfer.imported(target).isEmpty())
        val fromLocal = book.read(owner, target)
        assertTrue(fromLocal.damaged)
        assertEquals(listOf(local.date), fromLocal.days.map { it.date })
        receipt.writeBytes(marker)
        val layer = account.listFiles()!!.single { it.isDirectory && it.name.startsWith("received-") }
        val summary = layer.resolve("2026-12").listFiles()!!.single { it.name.startsWith("summary-") }
        val bytes = summary.readBytes()
        summary.writeBytes(bytes.dropLast(9).toByteArray())
        val broken = book.read(owner, target, ArchiveDetail.Both)
        assertTrue(broken.damaged)
        assertEquals(local, broken.days.single { it.date == local.date })
        assertFails {
            File(tmp, "bad-export.zip").outputStream().use { GrowthTransfer.export(target, owner, "sample", it) }
        }
        summary.writeBytes(bytes)
        val recovered = book.read(owner, target, ArchiveDetail.Both)
        assertFalse(recovered.damaged)
        assertEquals(listOf(day(0, 100), local, day(32, 200)), recovered.days)
    }

    @Test fun exportRequiresDrainingOnlyTheSelectedAccountAndKeepsTheFullRange() = runBlocking {
        sample()
        val service = ArchiveService(book, { false }, { "here" }, { _, _ -> source })
        val result = File(tmp, "out.zip")
        assertTrue(book.stage(alt, ArchiveRecord.day(day(1, 113))))
        assertEquals(2, service.exportGrowth(owner, "Master", result, "here").days)
        assertTrue(book.stage(owner, ArchiveRecord.day(day(2, 170))))
        assertFails { service.exportGrowth(owner, "Master", result, "here") }
        assertTrue(book.flush(source))
        val complete = service.exportGrowth(owner, "Master", result, "here")
        assertEquals(3, complete.days)
        assertEquals(complete, GrowthTransfer.inspect(result))
        assertFails { service.exportGrowth(owner, "Master", result, "other") }
        assertEquals(complete, GrowthTransfer.inspect(result))
    }

    @Test fun undoingTheSelectionBeforeTheReceiptLeavesTheImportInvisible() {
        sample()
        val report = GrowthTransfer.inspect(backup)
        var stop = false
        val changed = LocalArchiveFolder(target.root, onCreate = { stop = true })
        assertFails { GrowthTransfer.restore(backup, report, changed) { check(!stop) } }
        assertTrue(target.root.walk().none { it.isFile })
        assertTrue(GrowthTransfer.imported(target).isEmpty())
        assertTrue(book.read(owner, target).days.isEmpty())
        assertTrue(GrowthTransfer.restore(backup, report, target))
        assertFalse(GrowthTransfer.restore(backup, report, target))
    }

    @Test fun failedReceiptReadBackCleansUpOnlyTheNewFiles() {
        sample()
        val local = day(7, 888)
        assertTrue(book.stage(owner, ArchiveRecord.day(local)))
        assertTrue(book.flush(target))
        val before = target.root.walk().filter { it.isFile }.associateWith { it.readBytes().toList() }
        val bad = LocalArchiveFolder(target.root, onRead = {
            if (it.startsWith("received-")) throw java.io.IOException("lost access")
        })
        val report = GrowthTransfer.inspect(backup)
        assertFails { GrowthTransfer.restore(backup, report, bad) }
        assertEquals(before, target.root.walk().filter { it.isFile }.associateWith { it.readBytes().toList() })
        assertTrue(GrowthTransfer.imported(target).isEmpty())
        assertEquals(listOf(local), book.read(owner, target, ArchiveDetail.Both).days)
        assertTrue(GrowthTransfer.restore(backup, report, target))
        assertEquals(3, book.read(owner, target).days.size)
    }

    @Test fun failedWriteIsInvisibleThenRetryCanFinish() {
        sample()
        var n = 0
        val bad = LocalArchiveFolder(target.root, onCreate = {
            if (++n == 3) throw java.io.IOException("write interrupted")
        })
        val report = GrowthTransfer.inspect(backup)
        assertFails { GrowthTransfer.restore(backup, report, bad) }
        assertTrue(target.root.walk().none { it.isFile })
        assertTrue(GrowthTransfer.imported(target).isEmpty())
        assertTrue(book.read(owner, target).days.isEmpty())
        assertTrue(GrowthTransfer.restore(backup, report, target))
        assertEquals(2, book.read(owner, target).days.size)
    }
}
