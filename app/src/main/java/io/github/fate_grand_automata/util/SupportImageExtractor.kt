package io.github.fate_grand_automata.util

import android.content.Context
import android.content.res.AssetManager
import android.net.Uri
import io.github.fate_grand_automata.SupportImageKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.IOException
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

class SupportImageExtractor(
    val context: Context,
    val storageProvider: StorageProvider,
    private val onlyIfMissing: Boolean = false,
) {
    private val requested = storageProvider.rootUri
    private val SupportImageKind.assetFolder get() = assetFolder(this)

    private fun extract(kind: SupportImageKind, folder: Uri) {
        val assetFolder = kind.assetFolder
        val assets = context.assets
        val writer = SupportImageWriter(storageProvider.resolver, kind, folder)

        for (assetFileName in assets.list(assetFolder)!!) {
            val assetPath = "$assetFolder/$assetFileName"
            val subFiles = assets.list(assetPath) ?: emptyArray()

            // This is a folder
            if (subFiles.isNotEmpty()) {
                for (subFileName in subFiles) {
                    val subAssetPath = "$assetPath/$subFileName"
                    val subOutName = "$assetFileName/$subFileName"

                    copyAssetToFile(
                        assets,
                        subAssetPath,
                        writer,
                        subOutName,
                    )
                }
            } else {
                copyAssetToFile(
                    assets,
                    assetPath,
                    writer,
                    assetFileName,
                )
            }
        }
    }

    private fun copyAssetToFile(Assets: AssetManager, AssetPath: String, writer: SupportImageWriter, fileName: String) {
        // this should prevent
        val originalDigest = MessageDigest.getInstance("SHA-256")
        val copiedFileDigest = MessageDigest.getInstance("SHA-256")
        do {
            originalDigest.reset()
            copiedFileDigest.reset()

            val assetStream = DigestInputStream(Assets.open(AssetPath), originalDigest)
            assetStream.use {
                val outStream = DigestOutputStream(writer.write(fileName), copiedFileDigest)
                outStream.use {
                    assetStream.copyTo(outStream)
                }
            }
            if (!MessageDigest.isEqual(originalDigest.digest(), copiedFileDigest.digest())) {
                Timber.w("Digests were not equal")
            }
        } while (!MessageDigest.isEqual(originalDigest.digest(), copiedFileDigest.digest()))
    }

    suspend fun extract() = extractToFolders(::extract)

    internal suspend fun extractToFolders(copy: (SupportImageKind, Uri) -> Unit) {
        // Concurrent extractions would both create missing files, leading to "name (1).png" duplicates
        extractionLock.withLock {
            withContext(Dispatchers.IO) {
                repeat(2) { attempt ->
                    val root = storageProvider.rootUri ?: throw IOException("No support folder")
                    val retry = attempt > 0 || root != requested
                    try {
                        val (servants, ces) = storageProvider.extractionFolders(root, onlyIfMissing || retry)
                        copy(SupportImageKind.Servant, servants)
                        ensureActive()
                        if (storageProvider.rootUri != root) throw IOException("Support folder changed")
                        copy(SupportImageKind.CE, ces)
                        ensureActive()
                        storageProvider.markSupportImagesExtracted(root)
                        return@withContext
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (retry || storageProvider.rootUri == root) throw e
                        Timber.w(e, "Support folder changed during extraction")
                    }
                }
            }
        }
    }

    companion object {
        private val extractionLock = Mutex()

        private fun assetFolder(kind: SupportImageKind) = "Support/" + when (kind) {
            SupportImageKind.Servant -> "servant"
            SupportImageKind.CE -> "ce"
            SupportImageKind.Friend -> "friend"
            SupportImageKind.NoblePhantasm -> "np"
        }

        fun builtInEntries(assets: AssetManager, kind: SupportImageKind): Set<String> =
            assets.list(assetFolder(kind))?.map { it.substringBefore('/') }?.toSet().orEmpty()
    }
}
