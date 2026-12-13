package io.github.fate_grand_automata.util

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.IStorageProvider
import io.github.fate_grand_automata.SupportImageKind
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.util.portraits.ServantPortraitFolder
import io.github.fate_grand_automata.util.portraits.ServantPortraitMetadata
import io.github.fate_grand_automata.util.portraits.SupportFolderRename
import io.github.lib_automata.Pattern
import timber.log.Timber
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class StorageProvider @Inject constructor(val prefsCore: PrefsCore, @param:ApplicationContext val context: Context) :
    IStorageProvider {
    fun DocumentFile?.getOrCreateDir(name: String) = this?.findFile(name)?.takeIf { it.isDirectory }
        ?: this?.createDirectory(name)
        ?: throw KnownException(KnownException.Reason.CouldNotCreateDirectory(name))

    fun DocumentFile?.getOrCreateFile(name: String, mime: String = mimeAny) =
        this?.findFile(name)?.takeIf { !it.isDirectory }
            ?: this?.createFile(mime, name)
            ?: throw KnownException(KnownException.Reason.CouldNotCreateFile(name))

    val resolver: ContentResolver = context.contentResolver
    private var dirRoot: DocumentFile? = null

    val mimeAny = "*/*"
    val mimePng = "image/png"

    val rootDirName
        get() = dirRoot?.name

    private val recordingFile: DocumentFile
        get() {
            val sdf = SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.getDefault())
            val timeString = sdf.format(Date())
            return dirRoot.getOrCreateFile("record-$timeString.mp4")
        }

    val recordingFileDescriptor
        get() = resolver.openFileDescriptor(recordingFile.uri, "rw")
            ?: throw KnownException(KnownException.Reason.CouldNotOpenFileForRecording)

    private val persistablePermission =
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    fun setRoot(rootUri: Uri) {
        prefsCore.dirRoot.get().let { prevDir ->
            // Don't release permission if user picked the same directory again
            if (prevDir.isNotBlank() && prevDir != rootUri.toString()) {
                try {
                    resolver.releasePersistableUriPermission(prevDir.toUri(), persistablePermission)
                } catch (e: Exception) {
                    Timber.e(e, "Error on releasing persistable URI")
                }
            }
        }

        // The new folder may contain support images from an older app version
        if (prefsCore.dirRoot.get() != rootUri.toString()) {
            prefsCore.supportImagesExtractedVersion.resetToDefault()
        }

        prefsCore.dirRoot.set(rootUri.toString())
        resolver.takePersistableUriPermission(rootUri, persistablePermission)

        dirRoot = DocumentFile.fromTreeUri(context, rootUri)
    }

    init {
        prefsCore.dirRoot.get().let { dir ->
            if (dir.isNotBlank()) {
                dirRoot = DocumentFile.fromTreeUri(context, dir.toUri())
            }
        }
    }

    override val supportImageTempDir: File by lazy {
        File(context.cacheDir, "support").apply {
            mkdirs()
        }
    }

    private val supportFolderName = "support"

    val shouldExtractSupportImages
        get() = dirRoot?.findFile(supportFolderName) == null

    /**
     * True when the support images were extracted by a different app version,
     * which might not have contained all default support images.
     */
    val areSupportImagesOutdated
        get() = prefsCore.supportImagesExtractedVersion.get() != BuildConfig.VERSION_CODE &&
            !shouldExtractSupportImages

    fun markSupportImagesExtracted() = prefsCore.supportImagesExtractedVersion.set(BuildConfig.VERSION_CODE)

    private val supportImageFolder
        get() = dirRoot.getOrCreateDir(supportFolderName)

    private val supportServantFolder
        get() = supportImageFolder.getOrCreateDir("servant")

    private val supportCEFolder
        get() = supportImageFolder.getOrCreateDir("ce")

    private val supportFriendFolder
        get() = supportImageFolder.getOrCreateDir("friend")

    private val supportNpFolder
        get() = supportImageFolder.getOrCreateDir("np")

    private val SupportImageKind.imageFolder
        get() = when (this) {
            SupportImageKind.Servant -> supportServantFolder
            SupportImageKind.CE -> supportCEFolder
            SupportImageKind.Friend -> supportFriendFolder
            SupportImageKind.NoblePhantasm -> supportNpFolder
        }

    fun supportImageWriter(kind: SupportImageKind) = SupportImageWriter(resolver, kind, kind.imageFolder.uri)

    override fun writeSupportImage(kind: SupportImageKind, name: String): OutputStream =
        supportImageWriter(kind).write(name)

    /** NP naming saves append to an entry instead of truncating an earlier image (0006 D-14). */
    fun appendNoblePhantasmImage(name: String): OutputStream {
        val folder = supportNpFolder.getOrCreateDir(name.substringBefore('/'))
        val stem = if ('/' in name) name.substringAfter('/') else "image"
        val fileName = SupportImageNaming.nextFileName(folder.listFiles().mapNotNull { it.name }.toSet(), stem)
        val file = folder.createFile(mimePng, fileName)
            ?: throw KnownException(KnownException.Reason.CouldNotCreateFile(fileName))
        return resolver.openOutputStream(file.uri)
            ?: throw KnownException(
                KnownException.Reason.CouldNotOpenSupportFileForWriting(SupportImageKind.NoblePhantasm, name),
            )
    }

    override fun readSupportImage(kind: SupportImageKind, name: String): List<InputStream> {
        val folder = kind.imageFolder
        val file = folder.findFile(name)
            // Older exported configs can still refer to No.444 after its folder is named.
            ?: (
                if (kind in setOf(SupportImageKind.Servant, SupportImageKind.CE) &&
                    ServantPortraitFolder.number(name) != null
                ) {
                    val resolved = ServantPortraitFolder.resolve(
                        name,
                        folder.listFiles().filter {
                            it.isDirectory
                        }.mapNotNull { it.name },
                    )
                    resolved?.let(folder::findFile)
                } else {
                    null
                }
                )
            ?: throw KnownException(
                KnownException.Reason.CouldNotOpenSupportFileForReading(kind, name),
            )

        val files: List<DocumentFile> = if (file.isDirectory) {
            file.listFiles()
                .takeUnless { it.isEmpty() }
                ?.filter { it.name != null && !it.name!!.lowercase().contains("nomedia") }
                ?: throw KnownException(KnownException.Reason.SupportFolderIsEmpty(kind, name))
        } else {
            listOf(file)
        }

        return files.map {
            resolver.openInputStream(it.uri)
                ?: throw KnownException(
                    KnownException.Reason.CouldNotOpenSupportFileForReading(kind, name),
                )
        }
    }

    /** Read-only lookup for import previews: never creates directories. */
    fun existingSupportEntries(kind: SupportImageKind): List<String> {
        val sub = when (kind) {
            SupportImageKind.Servant -> "servant"
            SupportImageKind.CE -> "ce"
            else -> return emptyList()
        }
        return dirRoot?.findFile(supportFolderName)?.findFile(sub)?.listFiles().orEmpty()
            .filter {
                (it.isFile && it.name?.endsWith(".png", true) == true) ||
                    (
                        it.isDirectory &&
                            it.listFiles().any { child -> child.isFile && child.name?.endsWith(".png", true) == true }
                        )
            }
            .mapNotNull { it.name }
    }

    /** Read-only, so it never creates the support folders the way [list] does. */
    fun supportThumbnails(kind: SupportImageKind) = SupportThumbnailIndex {
        dirRoot?.findFile(supportFolderName)?.findFile(SupportThumbnailIndex.folderName(kind))?.takeIf {
            it.isDirectory
        }
    }

    /**
     * Deletes servant folders or CE entries from the user's support folder and returns the names that are gone.
     * Read-only lookup of the folder: it never creates one.
     */
    fun deleteSupportEntries(
        kind: SupportImageKind,
        names: Set<String>,
        delete: (DocumentFile) -> Boolean = DocumentFile::delete,
    ): Set<String> {
        require(kind == SupportImageKind.Servant || kind == SupportImageKind.CE)
        val folder = dirRoot?.findFile(supportFolderName)?.findFile(SupportThumbnailIndex.folderName(kind))
            ?.takeIf { it.isDirectory } ?: return emptySet()
        val removed = deleteSupportEntries(folder, names, delete)
        removeFromSelections(kind, removed)
        return removed
    }

    // A preferred image that no longer exists stops the script at the first support screen, so every config
    // drops the entries that are really gone, and nothing else in it changes.
    private fun removeFromSelections(kind: SupportImageKind, removed: Set<String>) {
        if (removed.isEmpty()) return
        for (id in prefsCore.battleConfigList.get()) {
            val support = prefsCore.forBattleConfig(id).support
            val preferred = if (kind == SupportImageKind.CE) support.preferredCEs else support.preferredServants
            val selected = preferred.get()
            if (selected.any { it in removed }) preferred.set(selected - removed)
        }
    }

    override fun list(kind: SupportImageKind) = kind.imageFolder
        .listFiles()
        .mapNotNull { it.name }
        .filterNot { it.lowercase().contains("nomedia") }

    fun prepareServantPortraitFolder(metadata: ServantPortraitMetadata): String =
        prepareSupportPortraitFolder(SupportImageKind.Servant, metadata.collectionNo, metadata.name)

    fun prepareSupportPortraitFolder(
        kind: SupportImageKind,
        number: Int,
        name: String,
        region: String? = null,
        updateSelections: Boolean = true,
    ): String {
        require(kind == SupportImageKind.Servant || kind == SupportImageKind.CE)
        val folderName = ServantPortraitFolder.name(number, name, region)
        val folder = kind.imageFolder
        val existing = ServantPortraitFolder.resolve(
            folderName,
            folder.listFiles().filter {
                it.isDirectory
            }.mapNotNull { it.name },
        )
        // A picker download must not rewrite stored preferences or invalidate its pending keys.
        if (!updateSelections && existing != null) return existing
        if (existing != null && existing != folderName) {
            val previous = folder.findFile(existing)
            val moved = previous != null && SupportFolderRename.confirmed(
                source = existing,
                destination = folderName,
                exists = { folder.findFile(it) != null },
                rename = { previous.renameTo(folderName) },
            )
            if (!moved || folder.findFile(folderName)?.isDirectory != true) {
                throw KnownException(KnownException.Reason.CouldNotCreateDirectory(folderName))
            }
        } else {
            folder.getOrCreateDir(folderName)
        }
        // Preserve all battle profiles when a generated folder acquires or changes its name.
        for (id in if (updateSelections) prefsCore.battleConfigList.get() else emptySet()) {
            val support = prefsCore.forBattleConfig(id).support
            val preferred = if (kind == SupportImageKind.CE) support.preferredCEs else support.preferredServants
            val selected = preferred.get()
            val renamed = ServantPortraitFolder.renameSelections(selected, number, folderName)
            if (selected != renamed) preferred.set(renamed)
        }
        return folderName
    }

    private val dropsFolder
        get() = dirRoot.getOrCreateDir("drops")

    override fun dropScreenshot(patterns: List<Pattern>) {
        val sdf = SimpleDateFormat("yyyy-MM-dd-hh-mm-ss", Locale.getDefault())
        val timeString = sdf.format(Date())

        try {
            for ((i, pattern) in patterns.withIndex()) {
                val dropFileName = "$timeString.$i.png"

                val file = dropsFolder.createFile(mimePng, dropFileName)
                    ?: throw KnownException(KnownException.Reason.CouldNotCreateDropScreenshotFile)

                resolver.openOutputStream(file.uri)?.use { stream ->
                    pattern.save(stream)
                }
            }
        } finally {
            // Also the copies after a failed one, which the loop never reached
            patterns.forEach { it.close() }
        }
    }

    private val bondFolder
        get() = dirRoot.getOrCreateDir("bond")

    override fun dropBondScreenShot(pattern: Pattern, server: GameServer) {
        val sdf = SimpleDateFormat("yyyy-MM-dd-hh-mm-ss", Locale.getDefault())
        val timeString = sdf.format(Date())

        val dropFileName = "bond-${server.simple.uppercase()}-$timeString.png"

        pattern.use {
            val file = bondFolder.createFile(mimePng, dropFileName)
                ?: throw KnownException(KnownException.Reason.CouldNotCreateDropScreenshotFile)

            resolver.openOutputStream(file.uri)?.use { stream ->
                pattern.save(stream)
            }
        }
    }

    override fun dump(name: String, image: Pattern) {
        image.use {
            if (BuildConfig.DEBUG) {
                val file = dirRoot
                    .getOrCreateDir("dump")
                    .getOrCreateFile(name)

                resolver.openOutputStream(file.uri)?.use { stream ->
                    image.save(stream)
                }
            }
        }
    }

    override fun createNoMediaFile() {
        supportImageFolder.getOrCreateFile(".nomedia")
    }

    override fun writeDiagnosticFile(path: String, mimeType: String, write: (OutputStream) -> Unit) {
        val names = path.split('/')
        var folder: DocumentFile? = dirRoot.getOrCreateDir("diagnostics")
        for (name in names.dropLast(1)) {
            folder = folder.getOrCreateDir(name)
        }
        val file = folder.getOrCreateFile(names.last(), mimeType)
        // "wt" truncates: a rewritten diagnostic file (map.log) must not keep stale bytes.
        resolver.openOutputStream(file.uri, "wt")?.use(write)
            ?: error("Could not open diagnostic file: $path")
    }
}
