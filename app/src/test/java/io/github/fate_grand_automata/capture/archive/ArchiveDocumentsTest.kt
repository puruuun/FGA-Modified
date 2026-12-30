package io.github.fate_grand_automata.capture.archive

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
class ArchiveDocumentsTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext<Application>()
    private val local = "content://com.android.externalstorage.documents/tree/primary%3AMy%20FGA"
    private val card = "content://com.android.externalstorage.documents/tree/4FA9-31BC%3Afga"

    @Test fun onlyLocalTreeRootsCanReceiveData() {
        assertEquals("primary:My FGA", ArchiveDocuments.label(local))
        assertEquals("4FA9-31BC:fga", ArchiveDocuments.label(card))
        for (key in listOf(
            "", "file:///sdcard/fga", "content://cloud.documents/tree/primary%3Adata",
            local.replace("externalstorage", "externalstorage.other"),
            local.replace("content:", "http:"), "$local/document/other", "$local?invalid=true",
            local.replace("My%20FGA", "..%2Fdata"), local.replace("primary%3A", ""),
        )) {
            assertNull(ArchiveDocuments.label(key))
            assertFails { ArchiveDocuments.open(context, key, true) }
        }
    }

    @Test fun missingGrantDoesNotCreateDataOrSwitchFolders() {
        val core = PrefsCore(PrefMaker(context.getSharedPreferences("archive-test", Context.MODE_PRIVATE)), context)
        core.dirRoot.set(local)
        assertTrue(core.logRetention.archiveEnabled.get())
        assertEquals(local, ArchiveDocuments.location(core))
        assertFails { ArchiveDocuments.open(context, local, true) }
        assertFalse(ArchiveDocuments.select(context, core, Uri.parse("content://cloud.documents/tree/primary%3Afga")))
        assertEquals(local, ArchiveDocuments.location(core))
        core.logRetention.archiveFolder.set(card)
        assertEquals(card, ArchiveDocuments.location(core))
        assertEquals(local, core.dirRoot.get())
        core.logRetention.archiveEnabled.set(false)
        assertFalse(core.logRetention.archiveEnabled.get())
    }
}
