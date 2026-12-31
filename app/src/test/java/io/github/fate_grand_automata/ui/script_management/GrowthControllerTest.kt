package io.github.fate_grand_automata.ui.script_management

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.ProviderInfo
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.ExportTestProvider
import io.github.fate_grand_automata.capture.archive.ArchiveBook
import io.github.fate_grand_automata.capture.archive.ArchiveDay
import io.github.fate_grand_automata.capture.archive.ArchiveOwner
import io.github.fate_grand_automata.capture.archive.ArchiveRecord
import io.github.fate_grand_automata.capture.archive.ArchiveService
import io.github.fate_grand_automata.capture.archive.GrowthTransfer
import io.github.fate_grand_automata.capture.archive.LocalArchiveFolder
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GrowthControllerTest {
    @get:Rule val folder = TemporaryFolder()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val owner = ArchiveOwner.of("JP", "test-owner")!!
    private val row = ArchiveDay("2026-12-14", 1_797_192_000L, mapOf("level" to 99L, "bond" to 456L))
    private lateinit var provider: ExportTestProvider
    private lateinit var prefs: PrefsCore
    private lateinit var book: ArchiveBook
    private lateinit var disk: LocalArchiveFolder
    private lateinit var service: ArchiveService

    @Before fun setup() {
        prefs = PrefsCore(PrefMaker(app.getSharedPreferences("growth", Context.MODE_PRIVATE)), app)
        prefs.logRetention.archiveFolder.set("local")
        book = ArchiveBook(folder.newFolder())
        disk = LocalArchiveFolder(folder.newFolder())
        service = ArchiveService(book, { false }, prefs.logRetention.archiveFolder::get, { _, _ -> disk })
        provider = Robolectric.buildContentProvider(ExportTestProvider::class.java).create(
            ProviderInfo().apply {
                authority = ExportTestProvider.AUTHORITY
                exported = true
                grantUriPermissions = true
                readPermission = Manifest.permission.MANAGE_DOCUMENTS
                writePermission = Manifest.permission.MANAGE_DOCUMENTS
            },
        ).get()
        ShadowContentResolver.registerProviderInternal(ExportTestProvider.AUTHORITY, provider)
        val previous = LocalArchiveFolder(folder.newFolder())
        assertTrue(book.stage(owner, ArchiveRecord.day(row)))
        assertTrue(book.flush(previous))
        provider.add("history")
        provider.files.getValue("history").outputStream().use { GrowthTransfer.export(previous, owner, "以前", it) }
    }

    private suspend inline fun <reified T : GrowthPrompt> GrowthController.waitFor(): T {
        withTimeout(10000) { while (prompt !is T) delay(5) }
        return prompt as T
    }

    private suspend fun GrowthController.pick(target: GrowthPrompt.Target, uri: Uri?) {
        val waiting = waitFor<GrowthPrompt.Document>()
        assertEquals(target, waiting.target)
        assertTrue(take(waiting))
        assertFalse(take(waiting))
        result(target, uri)
    }

    private suspend fun GrowthController.done(expected: Int) {
        assertEquals(expected, waitFor<GrowthPrompt.Message>().text)
        assertTrue(File(app.cacheDir, "growth-transfer").listFiles().orEmpty().isEmpty())
        cancel()
        assertEquals(null, prompt)
    }

    @Test fun confirmationPrecedesWritesAndExportUsesOneRestoredProfile() = runBlocking {
        val controller = GrowthController(prefs, this, { service }, { _, _ -> true })
        suspend fun preview() {
            controller.start(app, false)
            controller.pick(GrowthPrompt.Target.Read, provider.uri("history"))
            val report = controller.waitFor<GrowthPrompt.Confirm>().report
            assertEquals(owner, report.owner)
            assertEquals("以前", report.name)
            assertEquals(1, report.days)
        }
        preview()
        assertTrue(disk.names().isEmpty())
        controller.cancel()
        withTimeout(5000) { while (controller.prompt != null) delay(5) }
        assertTrue(disk.names().isEmpty())
        assertTrue(File(app.cacheDir, "growth-transfer").listFiles().orEmpty().isEmpty())
        preview()
        controller.waitFor<GrowthPrompt.Confirm>().result.complete(true)
        controller.done(R.string.growth_imported)
        assertEquals(listOf(row), service.days(owner).days)
        assertTrue(CaptureTracker.accounts.value.isEmpty())
        preview()
        controller.waitFor<GrowthPrompt.Confirm>().result.complete(true)
        controller.done(R.string.growth_duplicate)
        controller.start(app, true)
        val choose = controller.waitFor<GrowthPrompt.Choose>()
        choose.result.complete(choose.accounts.single())
        val uri = provider.add("backup")
        provider.files.getValue("backup").writeBytes(byteArrayOf())
        controller.pick(GrowthPrompt.Target.Save, uri)
        controller.done(R.string.growth_exported)
        assertEquals(
            GrowthTransfer.inspect(provider.files.getValue("history")),
            GrowthTransfer.inspect(provider.files.getValue("backup")),
        )
    }

    @Test fun wrongFileRevokedFolderAndPickerCancellationLeaveNoHistory() = runBlocking {
        val controller = GrowthController(prefs, this, { service }, { _, _ -> true })
        controller.start(app, false)
        controller.pick(GrowthPrompt.Target.Read, provider.add("notgrowth"))
        controller.done(R.string.growth_import_failed)
        controller.start(app, false)
        controller.pick(GrowthPrompt.Target.Read, provider.uri("history"))
        val prompt = controller.waitFor<GrowthPrompt.Confirm>()
        prefs.logRetention.archiveFolder.set("changed")
        prompt.result.complete(true)
        controller.done(R.string.growth_import_failed)
        controller.start(app, false)
        controller.pick(GrowthPrompt.Target.Read, null)
        withTimeout(5000) { while (controller.prompt != null) delay(5) }
        assertTrue(disk.names().isEmpty())
    }

    @Test fun selectedNewDocumentRetainsEveryWrittenByte() = runBlocking {
        val file = provider.files.getValue("history")
        val uri = provider.add("selected")
        val chosen = provider.files.getValue("selected")
        chosen.writeBytes(byteArrayOf())
        GrowthDocuments.write(app.contentResolver, uri, file)
        assertTrue(file.readBytes().contentEquals(chosen.readBytes()))
    }

    @Test fun neverOverwriteAnExistingFileAndRejectNonDocumentInput() = runBlocking {
        val file = provider.files.getValue("history")
        val taken = provider.add("taken")
        assertFails { GrowthDocuments.write(app.contentResolver, taken, file) }
        assertEquals("old-taken", provider.files.getValue("taken").readText())
        assertFails { GrowthDocuments.read(app.contentResolver, Uri.fromFile(file), folder.newFile()) }
        assertFails { GrowthDocuments.transfer(ByteArray(257).inputStream(), null, 256) {} }
        assertEquals(32, GrowthDocuments.transfer(ByteArray(256).inputStream(), null, 256) {}.size)
    }
}
