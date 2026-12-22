package io.github.fate_grand_automata.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.util.GitHubHttpException
import io.github.fate_grand_automata.util.GitHubUpdate
import io.github.fate_grand_automata.util.GitHubUpdateChecker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

data class DownloadProgress(val bytes: Long, val total: Long)

data class UpdateUiState(
    val update: GitHubUpdate? = null,
    val inAppInstall: Boolean = false,
    val ready: Boolean = false,
    val failed: Boolean = false,
    val download: DownloadProgress? = null,
    val downloadFailed: Boolean = false,
    val explainUnknownSources: Boolean = false,
    val installing: Boolean = false,
)

sealed interface ManualCheckState {
    data object Idle : ManualCheckState

    data object Checking : ManualCheckState

    data class Found(val version: String) : ManualCheckState

    data class UpToDate(val version: String) : ManualCheckState

    data object NetworkFailure : ManualCheckState

    data object RateLimited : ManualCheckState
}

@Singleton
class UpdateCoordinator internal constructor(
    private val store: UpdateStore,
    private val env: UpdateEnvironment,
    private val downloader: ApkDownloader,
    private val scope: CoroutineScope,
    private val retryInterval: Duration = RETRY_INTERVAL,
) {
    @Inject constructor(@ApplicationContext context: Context, prefsCore: PrefsCore) : this(
        PrefsUpdateStore(prefsCore),
        AndroidUpdateEnvironment(context),
        ApkDownloader(),
        CoroutineScope(SupervisorJob() + Dispatchers.Default),
    )

    private val checker = GitHubUpdateChecker()
    private val verifier by lazy { ApkVerifier(env.inspector()) }
    private val checkMutex = Mutex()
    private val installMutex = Mutex()
    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()
    private val _manualCheck = MutableStateFlow<ManualCheckState>(ManualCheckState.Idle)
    val manualCheck: StateFlow<ManualCheckState> = _manualCheck.asStateFlow()

    private class ManualOffer(
        val version: String,
        val checksOff: Boolean,
        val skipped: Boolean,
        val postponedUntil: Long?,
    )

    @Volatile private var manualOffer: ManualOffer? = null

    private var lastManualAt: Long? = null

    private var lastManualResult: ManualCheckState? = null

    @Volatile private var current: GitHubUpdate? = null

    @Volatile private var dismissed = false

    @Volatile private var downloadJob: Job? = null

    private val downloadLock = Any()

    @Volatile private var installAfterDownload = false

    @Volatile private var requestedOffer: ManualOffer? = null

    @Volatile private var progress: DownloadProgress? = null

    @Volatile private var downloadFailed = false

    @Volatile private var manualExplain = false

    @Volatile private var installing = false

    private class HeldConfirm(val session: InstallSession, val intent: Intent) {
        val version get() = session.version
        val sessionId get() = session.id
    }

    private class InstallSession(val id: Int, val version: String, val offer: ManualOffer?)

    @Volatile private var activeSession: InstallSession? = null

    @Volatile private var pendingConfirm: HeldConfirm? = null

    private val confirmLock = Any()

    @Volatile private var launcher: ((Intent) -> Boolean)? = null

    private val activities = ActivityCount()

    private val editors = ActivityCount()

    private var started = false

    private var settingsWatched = false

    private val retryLock = Any()

    private var retryJob: Job? = null

    private val scheduleLock = Any()

    private var retryScheduled: Boolean? = null

    fun start() {
        synchronized(this) {
            if (started) return
            started = true
        }
        scope.launch {
            installMutex.withLock {
                synchronized(confirmLock) {
                    if (!InstallGuard.committed.value && activeSession == null && pendingConfirm == null) {
                        runCatching { env.abandonSessions() }
                            .onFailure { Timber.w(it, "Could not abandon old update sessions") }
                    }
                }
            }
            cleanupPending()
            ensureRetryLoop()
        }
    }

    internal fun anyActivityStarted() = activities.any

    internal fun editorOpen() = editors.any

    internal fun retryLoopRunning(): Boolean = synchronized(retryLock) { retryJob != null }

    private fun retryWanted(): Boolean {
        val version = store.pendingVersion
        return version.isNotEmpty() &&
            store.checkEnabled &&
            store.automatic &&
            UpdatePolicy.silentInstallSupported(env.sdk) &&
            version != store.skippedVersion &&
            version != store.failedVersion &&
            !declinedNow(version) &&
            pendingConfirm == null &&
            env.canInstallPackages() &&
            (current ?: storedResult())?.let { it.version == version && inAppAllowed(it) } == true
    }

    private fun ensureRetryLoop() {
        synchronized(retryLock) {
            if (retryJob != null || !retryWanted()) return
            retryJob = scope.launch {
                while (true) {
                    delay(retryInterval)
                    val ended = synchronized(retryLock) {
                        if (retryWanted()) {
                            false
                        } else {
                            retryJob = null
                            true
                        }
                    }
                    if (ended) {
                        scheduleRetry()
                        return@launch
                    }
                    runCatching {
                        tryAutoInstall()
                    }.onFailure { Timber.w(it, "Automatic update install attempt failed") }
                }
            }
        }
    }

    private fun watchSettings() {
        synchronized(this) {
            if (settingsWatched) return
            settingsWatched = true
        }
        scope.launch {
            combine(store.checkEnabledChanges(), store.automaticChanges()) { check, automatic -> check to automatic }
                .distinctUntilChanged()
                .collect { (check, _) ->
                    env.scheduleDaily(check)
                    cleanupPending()
                    updateRetry()
                }
        }
    }

    fun onActivityStarted(coversScreen: Boolean) {
        activities.opened()
        if (coversScreen) ForegroundGame.onOwnActivityStarted()
    }

    fun onActivityStopped(changingConfigurations: Boolean) {
        activities.closed(changingConfigurations)
    }

    fun onEditorCreated() {
        editors.opened()
    }

    fun onEditorDestroyed(changingConfigurations: Boolean) {
        editors.closed(changingConfigurations)
    }

    fun onForeground(launch: (Intent) -> Boolean) {
        watchSettings()
        launcher = launch
        dismissed = busy()
        pendingConfirm?.let { held ->
            if (!confirmWanted(held.session)) {
                dropConfirm(held)
            } else if ((!laterNow(held.version) || held.session.offer?.postponedUntil == store.laterUntil) &&
                InstallGuard.beginInstall { UpdatePolicy.manualBlock(conditions()) == null }
            ) {
                launchConfirm(launch, held)
            }
        }
        publish()
        scope.launch { checkAndAct() }
    }

    fun onBackground() {
        launcher = null
    }

    suspend fun backgroundRun() {
        checkAndAct()
        downloadJob?.join()
    }

    suspend fun checkAndAct() {
        val update = check() ?: return
        actAutomatically(update)
    }

    suspend fun check(): GitHubUpdate? = checkMutex.withLock {
        cleanupPending()
        if (!store.checkEnabled) {
            if (manualOffer == null && !downloading() && !installing) current = null
            publish()
            return null
        }
        val now = env.nowMs()
        val seam = env.seam()
        val update = if (seam.active || UpdatePolicy.shouldCallGitHub(now, store.lastCheckAt)) {
            store.lastCheckAt = now
            try {
                checker.findUpdate(env.installedVersion, env.betaChannel, seam.releaseSource() ?: env.releaseSource())
                    .also { store.lastResult = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "GitHub update check failed")
                storedResult()
            }
        } else {
            storedResult()
        }
        current = update
        cleanupPending()
        publish()
        update
    }

    fun checkNow(): Job {
        synchronized(this) {
            if (_manualCheck.value == ManualCheckState.Checking) return Job().apply { complete() }
            _manualCheck.value = ManualCheckState.Checking
        }
        return scope.launch {
            try {
                performManualCheck()
            } catch (e: CancellationException) {
                _manualCheck.value = ManualCheckState.Idle
                throw e
            }
        }
    }

    fun manualResultSeen() {
        synchronized(this) {
            if (_manualCheck.value != ManualCheckState.Checking) _manualCheck.value = ManualCheckState.Idle
        }
    }

    private suspend fun performManualCheck(): Unit = checkMutex.withLock {
        if (downloading() || installing || progress != null) {
            _manualCheck.value = ManualCheckState.Idle
            dismissed = false
            publish()
            return
        }
        val now = env.nowMs()
        val previous = lastManualResult
        val result = if (previous != null && !UpdatePolicy.manualMayCallGitHub(now, lastManualAt)) {
            previous
        } else {
            lastManualAt = now
            store.lastCheckAt = now
            fetchManualResult().also { lastManualResult = it }
        }
        if (result is ManualCheckState.Found) {
            val update = storedResult()?.takeIf { it.version == result.version }
            if (update != null) {
                current = update
                dismissed = busy()
                manualOffer = if (dismissed) {
                    null
                } else {
                    ManualOffer(
                        update.version,
                        !store.checkEnabled,
                        store.skippedVersion == update.version,
                        store.laterUntil.takeIf { laterNow(update.version) },
                    )
                }
            }
        } else if (result is ManualCheckState.UpToDate) {
            manualOffer = null
        }
        publish()
        _manualCheck.value = result
    }

    private suspend fun fetchManualResult(): ManualCheckState = try {
        val update = checker.findUpdate(
            env.installedVersion,
            env.betaChannel,
            env.seam().releaseSource() ?: env.releaseSource(),
            manual = true,
        )
        store.lastResult = update
        current = update
        cleanupPending()
        if (update != null) ManualCheckState.Found(update.version) else ManualCheckState.UpToDate(env.installedVersion)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Timber.w(e, "Manual GitHub update check failed")
        if (e is GitHubHttpException && e.rateLimited) ManualCheckState.RateLimited else ManualCheckState.NetworkFailure
    }

    private fun storedResult(): GitHubUpdate? = store.lastResult?.takeIf {
        GitHubUpdateChecker.isNewerFor(it.version, env.installedVersion, env.betaChannel)
    }

    private fun inAppAllowed(update: GitHubUpdate) = UpdatePolicy.inAppInstallSupported(env.sdk) &&
        update.sha256 != null &&
        update.apkName.isNotEmpty() &&
        store.failedVersion != update.version

    private fun autoEligible(update: GitHubUpdate) =
        store.checkEnabled && store.automatic && inAppAllowed(update) && store.skippedVersion != update.version

    private fun pendingFile(update: GitHubUpdate): File? {
        if (store.pendingVersion != update.version) return null
        return File(store.pendingPath).takeIf { it.isFile }
    }

    private fun actAutomatically(update: GitHubUpdate) {
        if (!autoEligible(update)) return
        if (pendingFile(update) != null) {
            updateRetry()
            scope.launch { tryAutoInstall() }
            return
        }
        if (downloading()) return
        val net = env.network()
        if (UpdatePolicy.downloadAllowed(net.connected, net.metered, store.mobileData)) {
            startDownload(update, manual = false)
        }
    }

    suspend fun tryAutoInstall(): Boolean {
        if (attemptAutoInstall()) return true
        cleanupPending()
        updateRetry()
        return false
    }

    private suspend fun attemptAutoInstall(): Boolean {
        val update = current ?: storedResult() ?: return false
        if (!autoEligible(update) || pendingConfirm != null || declinedNow(update.version)) return false
        if (!UpdatePolicy.silentInstallSupported(env.sdk)) return false
        if (pendingFile(update) == null) return false
        if (!UpdatePolicy.automaticInstallAllowed(conditions())) return false
        return install(update, manual = false)
    }

    fun updateNow() {
        val update = current ?: return
        if (!inAppAllowed(update) || installing) return
        if (busy()) {
            closeQuietly()
            return
        }
        downloadFailed = false
        if (!env.canInstallPackages()) {
            manualExplain = true
            publish()
            return
        }
        if (pendingFile(update) != null) {
            requestedOffer = manualOffer
            scope.launch {
                try {
                    install(update, manual = true)
                } finally {
                    requestedOffer = null
                }
            }
            return
        }
        if (downloading()) {
            requestedOffer = manualOffer
            installAfterDownload = true
            return
        }
        if (UpdatePolicy.manualDownloadHeld(env.network().metered, store.mobileData)) {
            publish()
            return
        }
        startDownload(update, manual = true)
    }

    fun dialogTick(): Boolean {
        if (_state.value.update != null && !installing && busy()) closeQuietly()
        return wifiOnly()
    }

    fun wifiOnly(): Boolean {
        val update = current ?: return false
        if (!inAppAllowed(update) || pendingFile(update) != null || progress != null) return false
        return UpdatePolicy.manualDownloadHeld(env.network().metered, store.mobileData)
    }

    private fun busy(): Boolean = UpdatePolicy.manualBlock(conditions()) != null

    private fun conditions(): UpdateConditions =
        env.conditions().copy(appInFront = activities.any, editorOpen = editors.any)

    private fun declinedNow(version: String): Boolean =
        UpdatePolicy.declinedHold(version, store.declinedVersion, store.declinedUntil, env.nowMs())

    private fun closeQuietly() {
        dismissed = true
        manualOffer = null
        installAfterDownload = false
        manualExplain = false
        publish()
    }

    fun cancelDownload() {
        downloadJob?.cancel()
    }

    fun later() {
        val update = current ?: return
        manualOffer = null
        store.laterVersion = update.version
        store.laterUntil = env.nowMs() + UpdatePolicy.laterDuration.inWholeMilliseconds
        publish()
    }

    fun skip() {
        val update = current ?: return
        manualOffer = null
        store.skippedVersion = update.version
        cancelDownload()
        if (store.pendingVersion == update.version) clearPending() else updateRetry()
        publish()
    }

    fun dismiss() {
        manualOffer = null
        dismissed = true
        publish()
    }

    fun unknownSourcesExplained() {
        store.unknownSourcesExplained = true
        manualExplain = false
        publish()
    }

    private fun downloading(): Boolean = downloadJob?.isCompleted == false

    private fun startDownload(update: GitHubUpdate, manual: Boolean) {
        val job = synchronized(downloadLock) {
            if (downloading()) return
            requestedOffer = manualOffer.takeIf { manual }
            installAfterDownload = manual
            downloadFailed = false
            progress = DownloadProgress(0, update.apkSize)
            scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) { download(update) }.also { downloadJob = it }
        }
        publish()
        job.start()
    }

    private suspend fun download(update: GitHubUpdate) {
        val dir = env.downloadDir()
        try {
            var lastPercent = -1L
            val file = downloader.download(update, dir, env.seam().assetFile(update.apkName)) { bytes, total ->
                val percent = if (total > 0) bytes * 100 / total else 0
                if (percent != lastPercent) {
                    lastPercent = percent
                    progress = DownloadProgress(bytes, total)
                    publish()
                }
            }
            val failure = verifier.verify(file, update.sha256)
            progress = null
            if (failure != null) {
                Timber.w("Update ${update.version} failed verification: $failure")
                markFailed(update.version)
                return
            }
            store.pendingPath = file.absolutePath
            store.pendingVersion = update.version
            updateRetry()
            publish()
            if (installAfterDownload) install(update, manual = true) else tryAutoInstall()
        } catch (e: CancellationException) {
            ApkDownloader.clear(dir)
            progress = null
            publish()
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Update download failed")
            ApkDownloader.clear(dir)
            progress = null
            downloadFailed = installAfterDownload
            publish()
        } finally {
            requestedOffer = null
        }
    }

    private suspend fun install(update: GitHubUpdate, manual: Boolean): Boolean = installMutex.withLock {
        if (!inAppAllowed(update) || InstallGuard.committed.value) return false
        val file = pendingFile(update) ?: return false
        if (!env.canInstallPackages()) {
            if (manual) manualExplain = true
            publish()
            return false
        }
        if (!manual && !UpdatePolicy.silentInstallSupported(env.sdk)) return false
        val gate = {
            val c = conditions()
            if (manual) {
                UpdatePolicy.manualBlock(c) == null
            } else {
                UpdatePolicy.automaticInstallAllowed(c) && pendingConfirm == null && !declinedNow(update.version)
            }
        }
        if (!gate()) {
            if (manual) closeQuietly()
            return false
        }
        val failure = verifier.verify(file, update.sha256)
        if (failure != null) {
            Timber.w("Update ${update.version} failed verification before install: $failure")
            markFailed(update.version)
            return false
        }
        if (!InstallGuard.beginInstall(gate)) {
            if (manual) closeQuietly()
            return false
        }
        val replaced = synchronized(confirmLock) { pendingConfirm.also { pendingConfirm = null } }
        if (replaced != null) {
            Timber.i("A new install replaces the held confirmation of session ${replaced.sessionId}")
            runCatching { env.abandonSession(replaced.sessionId) }
                .onFailure { Timber.w(it, "Could not abandon update session ${replaced.sessionId}") }
        }
        installing = true
        publish()
        try {
            Timber.i("Installing update ${update.version} (${if (manual) "manual" else "automatic"})")
            val offer = requestedOffer?.takeIf { manual && it.version == update.version }
            env.commitInstall(file) { id -> activeSession = InstallSession(id, update.version, offer) }
            true
        } catch (e: Exception) {
            Timber.e(e, "Update install could not be committed")
            activeSession = null
            InstallGuard.installEnded()
            installing = false
            markFailed(update.version)
            false
        }
    }

    fun onInstallStatus(status: InstallStatus) {
        val id = status.sessionId
        val (active, held, otherActive) = synchronized(confirmLock) {
            val active = activeSession?.takeIf { id != UpdateInstaller.NO_SESSION && it.id == id }
            if (active != null) activeSession = null
            val held = if (active == null) pendingConfirm?.takeIf { it.sessionId == id } else null
            Triple(active, held, active == null && activeSession != null)
        }
        val session = active ?: held?.session
        if (id == UpdateInstaller.NO_SESSION || session == null) {
            Timber.w("Ignoring $status: session $id is not the current update install")
            if (status is InstallStatus.PendingUserAction) abandonLater(id)
            return
        }
        if (held != null && otherActive) {
            Timber.i("Ignoring $status of held session $id while another install is active")
            dropConfirm(held)
            return
        }
        val version = session.version
        when (status) {
            is InstallStatus.Success -> {
                manualOffer = null
                clearPending()
                publish()
            }

            is InstallStatus.PendingUserAction -> {
                val confirm = HeldConfirm(session, status.confirm)
                if (active != null) installing = false
                if (!confirmWanted(session)) {
                    Timber.i("Install confirmation for $version is no longer wanted")
                    abandonLater(id)
                    if (active != null) InstallGuard.installEnded()
                    updateRetry()
                    publish()
                    return
                }
                synchronized(confirmLock) { pendingConfirm.also { pendingConfirm = confirm } }
                    ?.takeIf { it.sessionId != id }
                    ?.let { abandonLater(it.sessionId) }
                if (active != null) InstallGuard.installEnded()
                val launch = launcher
                if (launch != null &&
                    InstallGuard.beginInstall { UpdatePolicy.manualBlock(conditions()) == null }
                ) {
                    launchConfirm(launch, confirm)
                } else {
                    updateRetry()
                }
                publish()
            }

            is InstallStatus.Failure -> {
                manualOffer = null
                if (active != null) installing = false
                pendingConfirm?.takeIf { it.sessionId == id || it.version == version }?.let(::dropConfirm)
                if (status.status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                    Timber.i("Update install of $version was declined")
                    val until = env.nowMs() + UpdatePolicy.laterDuration.inWholeMilliseconds
                    store.laterVersion = version
                    store.laterUntil = until
                    store.declinedVersion = version
                    store.declinedUntil = until
                    if (active != null) InstallGuard.installEnded()
                    updateRetry()
                    publish()
                } else {
                    Timber.w("Update install of $version failed: ${status.status} ${status.message}")
                    markFailed(version)
                    if (active != null) InstallGuard.installEnded()
                }
            }
        }
    }

    private fun launchConfirm(launch: (Intent) -> Boolean, held: HeldConfirm) {
        val taken = synchronized(confirmLock) {
            (pendingConfirm === held).also {
                if (it) {
                    pendingConfirm = null
                    activeSession = held.session
                }
            }
        }
        if (!taken) {
            InstallGuard.installEnded()
            updateRetry()
            return
        }
        installing = true
        if (!launch(held.intent)) {
            Timber.w("Could not open the update install confirmation")
            val kept = synchronized(confirmLock) {
                if (activeSession?.id == held.sessionId) activeSession = null
                (pendingConfirm == null && confirmWanted(held.session)).also { if (it) pendingConfirm = held }
            }
            if (!kept) abandonLater(held.sessionId)
            installing = false
            InstallGuard.installEnded()
        }
        updateRetry()
    }

    private fun laterNow(version: String) =
        UpdatePolicy.laterHold(version, store.laterVersion, store.laterUntil, env.nowMs())

    private fun confirmWanted(session: InstallSession) = session.version.isNotEmpty() &&
        session.version == store.pendingVersion &&
        (store.checkEnabled || session.offer?.checksOff == true) &&
        (session.version != store.skippedVersion || session.offer?.skipped == true) &&
        session.version != store.failedVersion

    private fun dropConfirm(held: HeldConfirm) {
        val dropped = synchronized(confirmLock) {
            (pendingConfirm === held).also { if (it) pendingConfirm = null }
        }
        if (dropped) {
            Timber.i("Dropping the held install confirmation for ${held.version}")
            abandonLater(held.sessionId)
        }
    }

    private fun abandonLater(sessionId: Int) {
        if (sessionId == UpdateInstaller.NO_SESSION) return
        scope.launch {
            installMutex.withLock {
                runCatching { env.abandonSession(sessionId) }
                    .onFailure { Timber.w(it, "Could not abandon update session $sessionId") }
            }
        }
    }

    private fun markFailed(version: String) {
        store.failedVersion = version
        if (store.pendingVersion.isEmpty() || store.pendingVersion == version) clearPending() else updateRetry()
        publish()
    }

    private fun clearPending() {
        val path = store.pendingPath
        store.pendingVersion = ""
        store.pendingPath = ""
        pendingConfirm?.let(::dropConfirm)
        path.takeIf { it.isNotEmpty() }?.let { File(it).delete() }
        if (!downloading()) ApkDownloader.clear(env.downloadDir())
        updateRetry()
    }

    private fun cleanupPending() {
        pendingConfirm?.takeIf { !confirmWanted(it.session) }?.let(::dropConfirm)
        val version = store.pendingVersion
        if (version.isEmpty()) {
            if (!downloading()) ApkDownloader.clear(env.downloadDir())
            return
        }
        val stillNewer = GitHubUpdateChecker.isNewerFor(version, env.installedVersion, env.betaChannel)
        val latest = current ?: storedResult()
        val superseded = latest != null && GitHubUpdateChecker.isNewerFor(latest.version, version, env.betaChannel)
        val requested = (activeSession ?: pendingConfirm?.session)?.takeIf { it.version == version }?.offer
        val verifying = requestedOffer?.takeIf { it.version == version }
        val disabled = !store.checkEnabled && requested?.checksOff != true && verifying?.checksOff != true
        if (disabled || !stillNewer || superseded || !File(store.pendingPath).isFile) clearPending()
    }

    private fun updateRetry() {
        scheduleRetry()
        ensureRetryLoop()
    }

    private fun scheduleRetry() = synchronized(scheduleLock) {
        val wanted = retryWanted()
        if (retryScheduled != wanted) {
            env.scheduleRetry(wanted)
            retryScheduled = wanted
        }
    }

    private fun publish() {
        val update = current
        val visible = update != null && !dismissed && (
            manualOffer?.version == update.version ||
                !UpdatePolicy.isHidden(
                    update.version,
                    store.skippedVersion,
                    store.laterVersion,
                    store.laterUntil,
                    env.nowMs(),
                ) ||
                progress != null || installing
            )
        _state.value = if (!visible) {
            UpdateUiState()
        } else {
            val inApp = inAppAllowed(update)
            UpdateUiState(
                update = update,
                inAppInstall = inApp,
                ready = pendingFile(update) != null,
                failed = store.failedVersion == update.version,
                download = progress,
                downloadFailed = downloadFailed,
                explainUnknownSources = inApp && !env.canInstallPackages() &&
                    (manualExplain || (store.automatic && !store.unknownSourcesExplained)),
                installing = installing,
            )
        }
    }

    fun refresh() = publish()

    companion object {
        val RETRY_INTERVAL = 15.seconds
    }
}
