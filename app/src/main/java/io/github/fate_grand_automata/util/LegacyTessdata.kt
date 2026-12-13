package io.github.fate_grand_automata.util

import timber.log.Timber
import java.io.File

/**
 * Versions before issue #811 step 5 copied the Tesseract language data to `filesDir/tessdata` (about 31 MB) and nothing
 * reads it any more. Deletes that one folder, [tessdataDir], and nothing else. A missing folder is a no-op, and a
 * failure is logged and never reaches the caller, since this runs at start-up.
 */
internal fun deleteLegacyTessdata(tessdataDir: File) {
    try {
        if (!tessdataDir.isDirectory) return
        val bytes = tessdataDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val deleted = tessdataDir.deleteRecursively()
        Timber.i(
            "Legacy Tesseract data %s: %d bytes in %s",
            if (deleted) "removed" else "only partly removed",
            bytes,
            tessdataDir.name,
        )
    } catch (e: Exception) {
        Timber.w(e, "Could not remove the legacy Tesseract data")
    }
}
