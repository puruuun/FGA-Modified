package io.github.fate_grand_automata.util

import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.SupportImageKind
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class SupportStorageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val root = folder("initial")
    private val prefs = PrefsCore(
        PrefMaker(context.getSharedPreferences("storage-" + System.nanoTime(), Context.MODE_PRIVATE)),
        context,
    )
    private val storage = StorageProvider(prefs, context)

    private fun folder(name: String) = File(context.cacheDir, name + System.nanoTime()).apply { mkdirs() }

    private fun choose(folder: File) {
        StorageProvider::class.java.getDeclaredField("dirRoot").apply {
            isAccessible = true
        }.set(storage, DocumentFile.fromFile(folder))
        prefs.supportImagesExtractedVersion.resetToDefault()
    }

    @Test fun deniedAccessToANewTreeKeepsThePreviousPermissionAndVersion() {
        val original = Uri.parse("content://test/tree/original")
        val denied = Uri.parse("content://test/tree/denied")
        val released = mutableListOf<Uri>()
        val resolver = object : ContentResolver(context) {
            override fun takePersistableUriPermission(uri: Uri, modeFlags: Int) {
                if (uri == denied) throw SecurityException("permission denied")
            }

            override fun releasePersistableUriPermission(uri: Uri, modeFlags: Int) {
                released.add(uri)
            }
        }
        val provider = StorageProvider(
            prefs,
            object : ContextWrapper(context) {
                override fun getContentResolver() = resolver
            },
        )
        provider.setRoot(original)
        val before = checkNotNull(provider.rootUri)
        prefs.supportImagesExtractedVersion.set(BuildConfig.VERSION_CODE)
        assertThrows(SecurityException::class.java) { provider.setRoot(denied) }
        assertEquals(emptyList<Uri>(), released)
        assertEquals(original.toString(), prefs.dirRoot.get())
        assertEquals(before, provider.rootUri)
        assertEquals(BuildConfig.VERSION_CODE, prefs.supportImagesExtractedVersion.get())
    }

    @Test fun cancelledExtractionDoesNotCopyTheNextKindOrMarkSuccess() {
        choose(root)
        val kinds = mutableListOf<SupportImageKind>()
        assertThrows(CancellationException::class.java) {
            runBlocking {
                SupportImageExtractor(context, storage).extractToFolders { kind, directory ->
                    writeImage(directory)
                    kinds.add(kind)
                    cancel()
                }
            }
        }
        assertEquals(listOf(SupportImageKind.Servant), kinds)
        assertTrue(storage.areSupportImagesOutdated)
    }

    @Test fun subfoldersAreNeverOpenedAsSupportImages() {
        choose(root)
        val folder = File(root, "support/servant/caster")
        File(folder, "extra").mkdirs()
        File(folder, ".nomedia").writeText("skip")
        File(folder, "caster.png").writeBytes(byteArrayOf(1, 2, 3))
        val images = storage.readSupportImage(SupportImageKind.Servant, "caster")
        assertEquals(listOf(listOf<Byte>(1, 2, 3)), images.map { it.use { stream -> stream.readBytes().toList() } })
    }

    @Test fun aFolderWithOnlyMetadataAndDirectoriesIsEmpty() {
        choose(root)
        val folder = File(root, "support/ce/bonus")
        File(folder, "empty").mkdirs()
        File(folder, ".NOMEDIA").writeText("skip")
        val error = assertThrows(KnownException::class.java) {
            storage.readSupportImage(SupportImageKind.CE, "bonus")
        }
        assertTrue(error.reason is KnownException.Reason.SupportFolderIsEmpty)
    }

    private fun writeImage(folder: Uri) = File(checkNotNull(folder.path), "card.png").writeText("builtin")

    @Test fun aNewEmptyRootGetsBothKindsAfterAnInterruptedCopy() {
        val next = folder("new")
        choose(root)
        val kinds = mutableListOf<SupportImageKind>()
        runBlocking {
            SupportImageExtractor(context, storage).extractToFolders { kind, directory ->
                writeImage(directory)
                kinds.add(kind)
                if (kinds.size == 1) choose(next)
            }
        }
        assertEquals(listOf(SupportImageKind.Servant, SupportImageKind.Servant, SupportImageKind.CE), kinds)
        for (kind in listOf("servant", "ce")) {
            assertEquals("builtin", File(next, "support/$kind/card.png").readText())
        }
        assertTrue(File(next, "support/.nomedia").isFile)
        assertEquals(BuildConfig.VERSION_CODE, prefs.supportImagesExtractedVersion.get())
    }

    @Test fun changingTheFolderBetweenTheUpdateCheckAndTheFirstCopyPreservesExistingImages() {
        choose(root)
        File(root, "support").mkdirs()
        val pending = SupportImageExtractor(context, storage)
        assertTrue(storage.areSupportImagesOutdated)
        val next = folder("next")
        val existing = File(next, "support/ce/card.png")
        existing.parentFile!!.mkdirs()
        existing.writeText("user")
        choose(next)
        assertThrows(IOException::class.java) {
            runBlocking {
                pending.extractToFolders { _, directory -> writeImage(directory) }
            }
        }
        assertEquals("user", existing.readText())
        assertFalse(File(next, "support/servant").exists())
        assertTrue(storage.areSupportImagesOutdated)
    }

    @Test fun automaticSetupDoesNotOverwriteAnImageThatAppearedAfterTheFolderCheck() {
        choose(root)
        assertTrue(storage.shouldExtractSupportImages)
        val existing = File(root, "support/ce/card.png")
        existing.parentFile!!.mkdirs()
        existing.writeText("user")
        assertThrows(IOException::class.java) {
            runBlocking {
                SupportImageExtractor(context, storage, onlyIfMissing = true).extractToFolders { _, directory ->
                    writeImage(directory)
                }
            }
        }
        assertEquals("user", existing.readText())
        assertFalse(File(root, "support/servant").exists())
        assertTrue(storage.areSupportImagesOutdated)
    }

    @Test fun switchingToAPopulatedFolderNeverOverwritesItsImages() {
        val next = folder("existing")
        val existing = File(next, "support/ce/card.png")
        existing.parentFile!!.mkdirs()
        existing.writeText("user")
        choose(root)
        assertThrows(IOException::class.java) {
            runBlocking {
                SupportImageExtractor(context, storage).extractToFolders { kind, directory ->
                    writeImage(directory)
                    if (kind == SupportImageKind.Servant) choose(next)
                }
            }
        }
        assertEquals("user", existing.readText())
        assertFalse(File(next, "support/servant").exists())
        assertTrue(storage.areSupportImagesOutdated)
    }

    @Test fun aQueuedExtractionAlreadyRetargetedStopsOnAnotherMove() {
        choose(root)
        val next = folder("next")
        val last = folder("last")
        val first = SupportImageExtractor(context, storage)
        val queued = SupportImageExtractor(context, storage)
        val kinds = mutableListOf<SupportImageKind>()
        var stopped = false
        runBlocking {
            val scope = this
            launch {
                first.extractToFolders { _, directory ->
                    writeImage(directory)
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            queued.extractToFolders { nextKind, nextDirectory ->
                                writeImage(nextDirectory)
                                kinds.add(nextKind)
                                choose(last)
                            }
                        } catch (_: IOException) {
                            stopped = true
                        }
                    }
                    choose(next)
                    cancel()
                }
            }
        }
        assertTrue(stopped)
        assertEquals(listOf(SupportImageKind.Servant), kinds)
        assertFalse(File(last, "support").exists())
        assertEquals(prefs.supportImagesExtractedVersion.defaultValue, prefs.supportImagesExtractedVersion.get())
    }

    @Test fun aSecondMoveDuringTheFinalCopyStopsWithoutMarkingTheNewRoot() {
        val second = folder("second")
        val third = folder("third")
        choose(root)
        var copies = 0
        assertThrows(IOException::class.java) {
            runBlocking {
                SupportImageExtractor(context, storage).extractToFolders { kind, directory ->
                    writeImage(directory)
                    copies++
                    if (kind == SupportImageKind.CE) choose(if (copies == 2) second else third)
                }
            }
        }
        assertEquals(4, copies)
        assertFalse(File(third, "support").exists())
        assertEquals(prefs.supportImagesExtractedVersion.defaultValue, prefs.supportImagesExtractedVersion.get())
    }

    @Test fun anUnchangedFolderPropagatesTheOriginalCopyFailure() {
        choose(root)
        val failure = IOException("write failed")
        var copies = 0
        val error = assertThrows(IOException::class.java) {
            runBlocking {
                SupportImageExtractor(context, storage).extractToFolders { _, _ ->
                    copies++
                    throw failure
                }
            }
        }
        assertTrue(generateSequence<Throwable>(error) { it.cause }.any { it === failure })
        assertEquals(1, copies)
        assertTrue(storage.areSupportImagesOutdated)
    }
}
