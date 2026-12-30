package io.github.fate_grand_automata.capture.archive

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ArchiveServiceTest {
    @TempDir lateinit var root: File
    private val owner = ArchiveOwner.of("JP", "70007")!!
    private val record = ArchiveRecord.day(ArchiveDay("2026-12-14", 1_797_188_400, mapOf("login" to 8)))
    private var enabled = true
    private var location = "local"
    private val book by lazy { ArchiveBook(File(root, "queue")) }

    @Test fun offNeverCreatesFilesAndOldHistoryIsStillReadable() = runBlocking {
        val store = LocalArchiveFolder(File(root, "tree"))
        var opened = 0
        val service = ArchiveService(book, { enabled }, { location }, { _, _ ->
            opened++
            store
        })
        enabled = false
        service.offer(owner, record)
        service.sync()
        assertEquals(0, opened)
        assertTrue(root.listFiles().orEmpty().isEmpty())
        enabled = true
        service.offer(owner, record)
        service.sync()
        assertEquals(1, book.read(owner, store).days.size)
        enabled = false
        service.offer(owner, ArchiveRecord.day(record.day!!.copy(values = mapOf("login" to 10L))))
        service.sync()
        assertEquals(8L, service.days(owner).days.single().values["login"])
        assertEquals(0, book.pendingCount())
    }

    @Test fun folderLossLeavesCurrentDayAndRestartRecoversIt() = runBlocking {
        val store = LocalArchiveFolder(File(root, "tree"))
        val failed = ArchiveService(book, { enabled }, { location }, { _, _ -> null })
        failed.offer(owner, record)
        failed.sync()
        assertEquals(1, book.pendingCount())
        assertTrue(failed.status.value.unavailable)
        assertEquals(8L, failed.days(owner).days.single().values["login"])
        val resumed = ArchiveService(ArchiveBook(File(root, "queue")), { enabled }, { location }, { _, _ -> store })
        resumed.sync()
        assertFalse(resumed.status.value.unavailable)
        assertEquals(0, book.pendingCount())
        assertEquals(8L, book.read(owner, store).days.single().values["login"])
    }

    @Test fun slowProviderNeverBlocksTheNextCaptureAndSwitchingFoldersKeepsThePendingCopy() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val slow = LocalArchiveFolder(File(root, "slow"), {
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
        })
        val service = ArchiveService(book, { enabled }, { location }, { key, _ -> if (key == "local") slow else null })
        service.offer(owner, record)
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            service.offer(owner, ArchiveRecord.day(record.day!!.copy(values = mapOf("login" to 9L))))
            location = "lost"
        } finally {
            release.countDown()
        }
        service.sync()
        assertEquals(9L, book.read(owner, null).days.single().values["login"])
        assertEquals(1, book.pendingCount())
    }

    @Test fun disablingDuringACopyStopsPublishingAndPreservesOlderData() = runBlocking {
        val stable = LocalArchiveFolder(File(root, "tree"))
        book.stage(owner, record)
        assertTrue(book.flush(stable))
        book.stage(owner, ArchiveRecord.day(record.day!!.copy(values = mapOf("login" to 44L))))
        val stop = LocalArchiveFolder(File(root, "tree"), { enabled = false })
        val service = ArchiveService(book, { enabled }, { location }, { _, _ -> stop })
        service.sync()
        assertEquals(1, book.pendingCount())
        assertEquals(8L, ArchiveBook(File(root, "empty")).read(owner, stable).days.single().values["login"])
    }
}
