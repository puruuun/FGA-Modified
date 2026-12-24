package io.github.fate_grand_automata.capture.chaldea

import android.os.ParcelFileDescriptor
import android.os.RemoteException
import io.github.fate_grand_automata.BuildConfig
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class ChaldeaSyncClientTest {
    @Test
    fun oneSetupAppliesBothPermissionsAndOnlyFillsMissingGrants() = runBlocking {
        val calls = mutableListOf<String>()
        var canGrant = true
        val service = object : IChaldeaSyncService by ChaldeaSyncService() {
            override fun grantReconnectPermission(): Boolean {
                calls.add("reconnect")
                return canGrant
            }
            override fun setScreenSharing(enabled: Boolean): Boolean {
                calls.add("sharing=$enabled")
                return true
            }
        }
        val session = ChaldeaSyncClient.Session(service) {}
        assertTrue(session.applyServiceSettings(enable = true, granted = false, sharingAllowed = false))
        assertEquals(listOf("reconnect", "sharing=true"), calls)
        calls.clear()
        assertTrue(session.applyServiceSettings(enable = true, granted = true, sharingAllowed = false))
        assertEquals(listOf("sharing=true"), calls)
        calls.clear()
        assertTrue(session.applyServiceSettings(enable = true, granted = false, sharingAllowed = true))
        assertEquals(listOf("reconnect"), calls)
        calls.clear()
        assertTrue(session.applyServiceSettings(enable = true, granted = true, sharingAllowed = true))
        assertTrue(calls.isEmpty())
        assertTrue(session.applyServiceSettings(enable = false, granted = false, sharingAllowed = true))
        assertEquals(listOf("sharing=false"), calls)
        calls.clear()
        canGrant = false
        assertFalse(session.applyServiceSettings(enable = true, granted = false, sharingAllowed = false))
        assertEquals(listOf("reconnect"), calls)
    }

    @Test
    fun initialSetupOnlyRequestsSecureSettingsForThisApp() {
        val commands = mutableListOf<List<String>>()
        val service = ChaldeaSyncService()
        service.processFactory = {
            commands.add(it.toList())
            throw java.io.IOException()
        }
        assertFalse(service.grantReconnectPermission())
        assertEquals(
            listOf(listOf("pm", "grant", "--user", "current", BuildConfig.APPLICATION_ID, "android.permission.WRITE_SECURE_SETTINGS")),
            commands,
        )
    }

    @Test
    fun screenSharingOnlyChangesThisPackageAndReportsCommandFailure() {
        val commands = mutableListOf<List<String>>()
        val service = ChaldeaSyncService()
        service.processFactory = {
            commands.add(it.toList())
            throw java.io.IOException()
        }
        assertFalse(service.setScreenSharing(true))
        assertFalse(service.setScreenSharing(false))
        val prefix = listOf("cmd", "appops", "set", BuildConfig.APPLICATION_ID, "PROJECT_MEDIA")
        assertEquals(listOf(prefix + "allow", prefix + "default"), commands)
    }

    @Test
    fun screenSharingFlushesChangesBeforeReportingSuccess() {
        val commands = mutableListOf<List<String>>()
        val service = ChaldeaSyncService()
        service.processFactory = { args ->
            commands.add(args.toList())
            val status = if (commands.size == 4) 1 else 0
            object : Process() {
                override fun getInputStream() = "".byteInputStream()
                override fun getErrorStream() = "".byteInputStream()
                override fun getOutputStream() = java.io.ByteArrayOutputStream()
                override fun waitFor() = status
                override fun exitValue() = status
                override fun destroy() = Unit
            }
        }
        assertTrue(service.setScreenSharing(true))
        assertFalse(service.setScreenSharing(false))
        val prefix = listOf("cmd", "appops", "set", BuildConfig.APPLICATION_ID, "PROJECT_MEDIA")
        val save = listOf("cmd", "appops", "write-settings")
        assertEquals(listOf(prefix + "allow", save, prefix + "default", save), commands)
    }

    private fun sessionWith(response: () -> String): ChaldeaSyncClient.Session {
        val stub = object : IChaldeaSyncService.Stub() {
            override fun grantReconnectPermission() = false
            override fun setScreenSharing(enabled: Boolean) = false
            override fun destroy() = Unit
            override fun state(): String = """{"state":"NotRunning"}"""
            override fun forceStop(): String = """{"state":"NotRunning"}"""
            override fun prepare(writePipe: ParcelFileDescriptor?): String = "{}"
            override fun commit(
                patchJson: String?,
                expectedSha256: String?,
                allowCreate: Boolean,
                expectedPackage: String?,
                expectedBundleSha256: String?,
            ): String = "{}"
            override fun restore(
                readPipe: ParcelFileDescriptor?,
                expectedSha256: String?,
                packageName: String?,
            ): String = "{}"
            override fun gameData(knownVersion: String?): String = """{"unchanged":true}"""
            override fun gameState(): String = response()
        }
        return ChaldeaSyncClient.Session(stub) {}
    }

    @Test
    fun gameVisibleParsesVisibleResponseAndSurvivesMalformedOrThrowingService() = runBlocking {
        assertTrue(sessionWith { """{"visible":true,"package":"com.netmarble.fgok"}""" }.gameVisible())
        assertFalse(sessionWith { """{"visible":false}""" }.gameVisible())
        assertFalse(sessionWith { "not-json" }.gameVisible())
        assertFalse(sessionWith { throw RemoteException("binder lost") }.gameVisible())
        assertFalse(sessionWith { throw IllegalStateException("binder dead") }.gameVisible())
    }
}
