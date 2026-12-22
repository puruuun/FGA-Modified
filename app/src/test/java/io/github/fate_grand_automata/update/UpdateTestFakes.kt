package io.github.fate_grand_automata.update

import android.content.Intent
import io.github.fate_grand_automata.util.GitHubUpdate
import io.github.fate_grand_automata.util.UpdateReleaseSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

open class FakeConnection(
    url: URL,
    private val code: Int,
    private val location: String? = null,
    private val body: ByteArray = ByteArray(0),
    private val announcedLength: Long = body.size.toLong(),
) : HttpURLConnection(url) {
    var disconnected = false

    override fun connect() {
        connected = true
    }

    override fun disconnect() {
        disconnected = true
    }

    override fun usingProxy() = false

    override fun getResponseCode() = code

    override fun getHeaderField(name: String?): String? =
        if (name.equals("Location", ignoreCase = true)) location else null

    override fun getContentLengthLong() = announcedLength

    override fun getInputStream(): InputStream = ByteArrayInputStream(body)
}

class FakeInspector(
    var installed: PackageFacts? = PackageFacts(PACKAGE, 3107, setOf(SIGNER)),
    var archive: PackageFacts? = PackageFacts(PACKAGE, 3108, setOf(SIGNER)),
) : ApkInspector {
    override fun installed() = installed
    override fun archive(file: File) = archive

    companion object {
        const val PACKAGE = "io.github.fate_grand_automata.cardcount"
        val SIGNER = "11".repeat(32)
    }
}

object TestRelease {
    val apk = ByteArray(2048) { (it % 251).toByte() }
    val digest = ApkVerifier.sha256(apk)
    const val ASSET_URL = "https://github.com/puruuun/FGA-Modified/releases/download/v1.8.7/FGA-mod-1.8.7-arm.apk"

    fun json(sha: String = digest, version: String = "1.8.7") = """{
        "draft": false, "prerelease": false, "tag_name": "v$version",
        "html_url": "https://github.com/puruuun/FGA-Modified/releases/tag/v$version",
        "assets": [{"name":"FGA-mod-$version-arm.apk", "state":"uploaded", "size":${apk.size},
          "digest":"sha256:$sha",
          "browser_download_url":"https://github.com/puruuun/FGA-Modified/releases/download/v$version/FGA-mod-$version-arm.apk"}]
    }"""
}

class MemoryStore : UpdateStore {
    private val checkFlow = MutableStateFlow(true)
    private val automaticFlow = MutableStateFlow(true)
    override var checkEnabled: Boolean
        get() = checkFlow.value
        set(value) {
            checkFlow.value = value
        }
    override var automatic: Boolean
        get() = automaticFlow.value
        set(value) {
            automaticFlow.value = value
        }
    override var mobileData = false
    override var lastCheckAt: Long? = null
    override var lastResult: GitHubUpdate? = null
    override var laterVersion = ""
    override var laterUntil: Long? = null
    override var skippedVersion = ""
    override var declinedVersion = ""
    override var declinedUntil: Long? = null
    override var failedVersion = ""
    var onPendingVersionSet: () -> Unit = {}
    override var pendingVersion = ""
        set(value) {
            onPendingVersionSet()
            field = value
        }
    override var pendingPath = ""
    override var unknownSourcesExplained = false
    override fun checkEnabledChanges(): Flow<Boolean> = checkFlow
    override fun automaticChanges(): Flow<Boolean> = automaticFlow
}

class FakeEnv : UpdateEnvironment {
    override var sdk = 34
    override var installedVersion = "1.8.6"
    override var betaChannel = false
    var now = 10_000_000L
    var conditions = UpdateConditions(
        scriptBusy = false,
        chaldeaJob = false,
        overlayOn = true,
        captureOn = false,
        accessibilityOn = true,
        fgoLastWindow = false,
        screenOn = true,
    )
    var network = NetworkState(connected = true, metered = false)
    var canInstall = true
    var json = TestRelease.json()
    var calls = 0
    var beforeResponse: suspend (Boolean) -> Unit = {}
    var failure: Exception? = null
    val commits = java.util.concurrent.CopyOnWriteArrayList<File>()
    var commitFails = false
    var inspectorHook: () -> Unit = {}
    val inspector = FakeInspector()
    val dir: File = Files.createTempDirectory("update").toFile()

    override fun nowMs() = now
    var onConditions: (() -> Unit)? = null

    override fun conditions(): UpdateConditions {
        onConditions?.let { hook ->
            onConditions = null
            hook()
        }
        return conditions
    }
    override fun network() = network
    override fun canInstallPackages() = canInstall
    override fun downloadDir() = dir
    override fun seam() = UpdateTestSeam("ci", null)
    override fun releaseSource() = object : UpdateReleaseSource {
        override suspend fun releasesJson(beta: Boolean): String {
            calls++
            beforeResponse(beta)
            failure?.let { throw it }
            return json
        }
    }
    override fun inspector(): ApkInspector = object : ApkInspector {
        override fun installed() = inspector.installed()
        override fun archive(file: File): PackageFacts? {
            inspectorHook()
            return inspector.archive(file)
        }
    }
    var lastSession = UpdateInstaller.NO_SESSION
    private var nextSession = SESSION_ID
    override fun commitInstall(file: File, onSession: (Int) -> Unit) {
        lastSession = nextSession++
        onSession(lastSession)
        if (commitFails) throw IOException("session failed")
        commits += file
    }
    var abandoned = 0

    override fun abandonSessions() {
        abandoned++
    }
    val abandonedSessions = mutableListOf<Int>()
    override fun abandonSession(sessionId: Int) {
        abandonedSessions += sessionId
    }
    override fun scheduleDaily(enabled: Boolean) = Unit
    var retryScheduled = false
    var retrySchedules = 0
    var onScheduleRetry: (Boolean) -> Unit = {}
    override fun scheduleRetry(enabled: Boolean) {
        onScheduleRetry(enabled)
        retryScheduled = enabled
        retrySchedules++
    }
}

object TestScopes {
    private val scopes = mutableListOf<CoroutineScope>()

    fun create(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined).also {
        synchronized(scopes) { scopes += it }
    }

    fun cancelAll() = synchronized(scopes) {
        scopes.forEach { it.cancel() }
        scopes.clear()
    }
}

fun testCoordinator(
    store: UpdateStore,
    env: UpdateEnvironment,
    served: ByteArray = TestRelease.apk,
    retryInterval: Duration = UpdateCoordinator.RETRY_INTERVAL,
) = UpdateCoordinator(
    store,
    env,
    ApkDownloader { url -> FakeConnection(url, 200, body = served) },
    TestScopes.create(),
    retryInterval,
)

const val SESSION_ID = 7

const val FGO_PACKAGE = "com.aniplex.fategrandorder"
const val OWN_PACKAGE = "io.github.fate_grand_automata"

fun UpdateCoordinator.screenOpened(launch: (Intent) -> Unit = {}) = screenOpenedWith {
    launch(it)
    true
}

fun UpdateCoordinator.screenOpenedWith(launch: (Intent) -> Boolean) {
    onActivityStarted(coversScreen = true)
    onForeground(launch)
}

fun UpdateCoordinator.screenClosed() {
    onBackground()
    onActivityStopped(changingConfigurations = false)
}

suspend fun awaitRetryEnd(coordinator: UpdateCoordinator) =
    withTimeout(5.seconds) { while (coordinator.retryLoopRunning()) delay(10) }
