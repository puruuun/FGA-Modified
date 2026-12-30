package io.github.fate_grand_automata.capture.archive

import android.content.Context
import io.github.fate_grand_automata.prefs.core.PrefsCore
import java.io.File

internal object AccountArchive {
    @Volatile var service: ArchiveService? = null
        private set

    fun start(context: Context, prefs: PrefsCore) {
        val app = context.applicationContext
        val config = prefs.logRetention
        service = ArchiveService(
            book = ArchiveBook(File(app.noBackupFilesDir, "archive-pending")),
            enabled = config.archiveEnabled::get,
            location = { ArchiveDocuments.location(prefs) },
            open = { key, create -> ArchiveDocuments.open(app, key, create) },
            lost = { config.archiveOverflow.set(true) },
        )
        update(config.archiveEnabled.get())
    }

    fun update(enabled: Boolean) {
        ArchiveIntake.receiver = if (enabled) service else null
        if (enabled) service?.requestSync()
    }

    fun afterCapture() {
        if (ArchiveIntake.receiver === service) service?.afterCapture()
    }
}
