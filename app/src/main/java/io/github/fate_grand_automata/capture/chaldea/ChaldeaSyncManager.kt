package io.github.fate_grand_automata.capture.chaldea

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import io.github.fate_grand_automata.capture.CaptureConsent
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.GameNames
import io.github.fate_grand_automata.capture.ProcessRootShell
import io.github.fate_grand_automata.capture.RootShell
import io.github.fate_grand_automata.capture.captureSafely
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaAccess
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaAccessMode
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaAccountSource
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaBackupStore
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaCollectionNumbers
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaRunState
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaServer
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaSyncCode
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaSyncEnv
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaSyncNowOutcome
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaSyncScheduler
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaSyncSession
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaSyncStatus
import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaSyncStore
import io.github.fate_grand_automata.scripts.capture.chaldea.ProbeKind
import io.github.fate_grand_automata.scripts.capture.chaldea.ProbeTicket
import io.github.fate_grand_automata.scripts.capture.chaldea.RootProbe
import io.github.fate_grand_automata.scripts.capture.chaldea.RootProbePolicy
import io.github.fate_grand_automata.scripts.capture.chaldea.RootState
import io.github.fate_grand_automata.scripts.capture.chaldea.ShizukuPermissionRequester
import io.github.fate_grand_automata.scripts.capture.chaldea.ShizukuState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuProvider
import timber.log.Timber
import java.io.File
import java.util.concurrent.Executors

// #355
internal interface ChaldeaSyncHooks {
    fun onAccountsSaved(ids: Collection<String>)
    fun onAccountDeleted(id: String?)
    fun onScriptStart()
    fun onScriptEnd()
}

object ChaldeaSyncManager {
    private const val PERMISSION_REQUEST_CODE = 3551
    private const val COLLECTION_REFRESH_INTERVAL_MS = 3_600_000L

    @Volatile private var scheduler: ChaldeaSyncScheduler? = null

    @Volatile internal var hooks: ChaldeaSyncHooks? = null
    private var app: Application? = null
    private var prefs: PrefsCore? = null
    private var client: ChaldeaSyncClient? = null
    private var rootClient: ChaldeaRootClient? = null

    // #362
    @Volatile private var rootPolicy: RootProbePolicy? = null

    @Volatile private var enabledNow = false

    internal val isOn: Boolean get() = enabledNow
    internal val isProbeBusy: Boolean get() = rootPolicy?.busy == true
    private val lock = Any()
    private val accessLock = Any()
    private var statusJob: Job? = null
    private var scriptJob: Job? = null
    private var resultsJob: Job? = null
    private var collectionJobRunning = false
    private var lastCollectionFinishedAt: Long? = null
    private var collectionGen = 0
    private var collectionDownloadDeferred = false

    @Volatile internal var collectionJob: Job? = null

    @Volatile internal var applyCount: Int = 0
    internal var settingsDispatcher: CoroutineDispatcher = Dispatchers.Default
    internal val isCollectionDownloadDeferred: Boolean get() = synchronized(lock) { collectionDownloadDeferred }

    @Volatile private var scriptRunningNow = false
    internal val isScriptRunning: Boolean get() = scriptRunningNow
    private val scriptActiveFlow = MutableStateFlow(false)

    internal val scriptActive: StateFlow<Boolean> = scriptActiveFlow.asStateFlow()

    @Volatile private var cachedGameNames: GameNames? = null
    internal var collectionClock: () -> Long = SystemClock::elapsedRealtime
    internal var gameNamesFactory: (Application) -> GameNames = { GameNames(File(it.filesDir, "capture/names")) }
    internal var accountSourceFactory: ((Application) -> ChaldeaAccountSource)? = null
    internal var onSettingsChangedForTest: (() -> Unit)? = null

    private var settingsScope: CoroutineScope? = null
    private var settingsJob: Job? = null

    private val _shizukuState = MutableStateFlow(ShizukuState.NotRunning)
    val shizukuState: StateFlow<ShizukuState> = _shizukuState.asStateFlow()
    private val _access = MutableStateFlow(ChaldeaAccess(RootState.Unchecked, ShizukuState.NotRunning))

    val access: StateFlow<ChaldeaAccess> = _access.asStateFlow()

    internal var probeShell: RootShell = ProcessRootShell()
    internal var shizukuOpener: suspend () -> ChaldeaSyncSession? = { client?.open() }
    internal var rootOpener: suspend () -> ChaldeaSyncSession? = { rootClient?.open() }
    internal var shizukuStateReader: (Application) -> ShizukuState = ShizukuStateReader::current

    internal fun probeTimeoutSeconds(kind: ProbeKind): Long = when (kind) {
        ProbeKind.Interactive -> 30L
        ProbeKind.Silent -> 5L
    }

    private val defaultProbeRunner: (ProbeKind) -> RootState = { kind ->
        try {
            val out = probeShell.run(listOf("su", "-c", "id"), "", probeTimeoutSeconds(kind))
            RootProbe.parse(out.exitCode, out.lines, out.timedOut)
        } catch (t: Throwable) {
            RootState.Unavailable
        }
    }

    internal var probeRunner: (ProbeKind) -> RootState = defaultProbeRunner
    private val probeScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }

    private val rootProbeScope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
    private val _status = MutableStateFlow<ChaldeaSyncStatus>(ChaldeaSyncStatus.Idle)
    val status: StateFlow<ChaldeaSyncStatus> = _status.asStateFlow()
    private val _serverResults = MutableStateFlow<Map<ChaldeaServer, ChaldeaSyncStatus>>(emptyMap())

    val serverResults: StateFlow<Map<ChaldeaServer, ChaldeaSyncStatus>> = _serverResults.asStateFlow()
    private val permission = ShizukuPermissionRequester()

    internal val permissionRequester: ShizukuPermissionRequester get() = permission
    private val _scriptRunning = MutableStateFlow(false)
    val scriptRunning: StateFlow<Boolean> = _scriptRunning.asStateFlow()

    private val scopeDispatcher by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread({
                runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND) }
                r.run()
            }, "chaldea-sync").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    }
    private val scope by lazy { CoroutineScope(SupervisorJob() + scopeDispatcher) }

    private val binderReceived = Shizuku.OnBinderReceivedListener { refreshShizuku() }
    private val binderDead = Shizuku.OnBinderDeadListener { refreshShizuku() }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, _ ->
        synchronized(lock) { permission.released() }
        refreshShizuku()
    }
    private val resumeCallback = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            // #355
            synchronized(lock) { permission.released() }
            refreshShizuku()
            scheduler?.onForeground()
        }
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
        override fun onActivityStarted(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivityStopped(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    internal fun resetForTest() {
        val previousSettingsJob: Job?
        synchronized(lock) {
            previousSettingsJob = settingsJob
            settingsJob = null
            settingsScope = null
        }
        if (previousSettingsJob != null) {
            runBlocking { previousSettingsJob.cancelAndJoin() }
        }
        statusJob?.cancel()
        statusJob = null
        scriptJob?.cancel()
        scriptJob = null
        resultsJob?.cancel()
        resultsJob = null
        scope.coroutineContext[Job]?.cancelChildren()
        probeScope.coroutineContext[Job]?.cancelChildren()
        rootProbeScope.coroutineContext[Job]?.cancelChildren()
        app = null
        prefs = null
        client = null
        rootClient = null
        rootPolicy = null
        shizukuOpener = { client?.open() }
        rootOpener = { rootClient?.open() }
        shizukuStateReader = ShizukuStateReader::current
        probeShell = ProcessRootShell()
        probeRunner = defaultProbeRunner
        ChaldeaJobTracker.resetForTest()
        settingsDispatcher = Dispatchers.Default
        synchronized(lock) {
            permission.disarm()
            collectionJobRunning = false
            lastCollectionFinishedAt = null
            collectionGen++
            collectionDownloadDeferred = false
        }
        scriptRunningNow = false
        scriptActiveFlow.value = false
        collectionJob = null
        applyCount = 0
        cachedGameNames = null
        collectionClock = SystemClock::elapsedRealtime
        gameNamesFactory = { GameNames(File(it.filesDir, "capture/names")) }
        accountSourceFactory = null
        onSettingsChangedForTest = null
        _shizukuState.value = ShizukuState.NotRunning
        _access.value = ChaldeaAccess(RootState.Unchecked, ShizukuState.NotRunning)
        _status.value = ChaldeaSyncStatus.Idle
        _serverResults.value = emptyMap()
        _scriptRunning.value = false
        enabledNow = false
        scheduler = null
        hooks = null
    }

    fun init(application: Application, prefsCore: PrefsCore) {
        if (app != null) return
        app = application
        prefs = prefsCore
        client = ChaldeaSyncClient(application)
        rootClient = ChaldeaRootClient(application)
        rootPolicy = RootProbePolicy(
            storedFlag = { prefsCore.chaldeaSyncRootGranted.get() },
            setStoredFlag = { prefsCore.chaldeaSyncRootGranted.set(it) },
        )
        ShizukuProviderReset.resetToDefault(application)
        val settings = CoroutineScope(SupervisorJob() + settingsDispatcher)
        settingsScope = settings
        settingsJob = settings.launch {
            combine(
                prefsCore.chaldeaSyncEnabled.asFlow(),
                prefsCore.captureTrackerEnabled.asFlow(),
                prefsCore.captureConsentVersion.asFlow(),
            ) { sync, tracker, consent -> sync to (tracker && CaptureConsent.agreed(consent)) }
                .distinctUntilChanged()
                .collect { (sync, _) -> captureSafely("chaldeaSettings") { apply(sync) } }
        }
    }

    internal fun env(): ChaldeaSyncEnv = object : ChaldeaSyncEnv {
        override fun enabled(): Boolean {
            val p = prefs ?: return false
            return p.chaldeaSyncEnabled.get() && p.captureTrackerEnabled.get() &&
                CaptureConsent.agreed(p.captureConsentVersion.get())
        }

        override fun closeMinutes(): Int =
            prefs?.chaldeaSyncCloseMinutes?.get()?.takeIf { it in listOf(0, 10, 30, 60) } ?: 30
        override fun stopMinutes(): Int =
            prefs?.chaldeaSyncStopMinutes?.get()?.takeIf { it in listOf(10, 30, 60) } ?: 10
        override fun screenOn(): Boolean {
            val pm = app?.getSystemService(PowerManager::class.java) ?: return true
            return pm.isInteractive
        }

        override fun access(): ChaldeaAccess {
            startProbe(rootPolicy?.onRound())
            return currentAccess()
        }

        override suspend fun openSession(): ChaldeaSyncSession? = ChaldeaJobTracker.track(openUntracked())

        private suspend fun openUntracked(): ChaldeaSyncSession? = when (currentAccess().mode) {
            ChaldeaAccessMode.Root -> {
                val session = rootOpener()
                if (session != null) {
                    rootPolicy?.onRootBindSucceeded()
                } else {
                    rootPolicy?.onRootBindFailed()
                    publishAccess()
                }
                session
            }

            ChaldeaAccessMode.Shizuku -> shizukuOpener()

            null -> null
        }
    }

    private fun accounts(application: Application): ChaldeaAccountSource = object : ChaldeaAccountSource {
        override fun load(userId: String): ChaldeaAccountSource.Loaded? {
            CaptureTracker.init(application)
            val server = when (CaptureTracker.serverOf(userId)) {
                "KR" -> ChaldeaServer.Kr
                "JP" -> ChaldeaServer.Jp
                else -> return null
            }
            val state = CaptureTracker.snapshot(userId)?.second ?: return null
            return ChaldeaAccountSource.Loaded(server, state)
        }

        override fun currentIds(): Map<ChaldeaServer, String> {
            CaptureTracker.init(application)
            return buildMap {
                CaptureTracker.currentIdOf("KR")?.let { put(ChaldeaServer.Kr, it) }
                CaptureTracker.currentIdOf("JP")?.let { put(ChaldeaServer.Jp, it) }
            }
        }

        override fun collectionNumbers(): ChaldeaCollectionNumbers = gameNamesFor(application).collectionNumbers()
    }

    private fun gameNamesFor(application: Application): GameNames = cachedGameNames ?: synchronized(lock) {
        cachedGameNames ?: gameNamesFactory(application).also { cachedGameNames = it }
    }

    private fun startCollectionDownload(application: Application, fromScriptEnd: Boolean = false) {
        val (shouldLaunch, gen) = synchronized(lock) {
            val lastFinished = lastCollectionFinishedAt
            val tooSoon =
                lastFinished != null && collectionClock() - lastFinished in 0 until COLLECTION_REFRESH_INTERVAL_MS
            when {
                collectionJobRunning || !enabledNow || tooSoon -> false to collectionGen

                !fromScriptEnd && (scriptRunningNow || _scriptRunning.value) -> {
                    collectionDownloadDeferred = true
                    false to collectionGen
                }

                else -> {
                    collectionJobRunning = true
                    collectionDownloadDeferred = false
                    true to collectionGen
                }
            }
        }
        if (!shouldLaunch) return
        val job = probeScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            val deferredAgain = synchronized(lock) {
                if (gen != collectionGen) {
                    true
                } else if (scriptRunningNow) {
                    collectionJobRunning = false
                    collectionDownloadDeferred = true
                    true
                } else {
                    false
                }
            }
            if (deferredAgain) return@launch
            var stoppedEarly = false
            try {
                val updated = captureSafely("chaldeaCollectionLists", false) {
                    gameNamesFor(application).ensureChaldeaCollectionLists {
                        synchronized(lock) {
                            (scriptRunningNow || gen != collectionGen || !enabledNow).also {
                                if (it) stoppedEarly = true
                            }
                        }
                    }
                }
                if (updated && enabledNow && synchronized(lock) { gen == collectionGen }) notifySettingsChanged()
            } finally {
                val resumeAfterEarlyStop = synchronized(lock) {
                    if (gen != collectionGen) {
                        false
                    } else {
                        collectionJobRunning = false
                        if (stoppedEarly) {
                            if (enabledNow && scriptRunningNow) {
                                collectionDownloadDeferred = true
                                false
                            } else {
                                enabledNow
                            }
                        } else {
                            lastCollectionFinishedAt = collectionClock()
                            false
                        }
                    }
                }
                if (resumeAfterEarlyStop) startCollectionDownload(application, fromScriptEnd = true)
            }
        }
        collectionJob = job
        job.start()
    }

    internal fun apply(syncOn: Boolean) {
        val application = app ?: return
        val change = synchronized(lock) {
            if (!syncOn) permission.disarm()
            when {
                syncOn && !enabledNow -> {
                    enabledNow = true
                    1
                }

                !syncOn && enabledNow -> {
                    enabledNow = false
                    collectionDownloadDeferred = false
                    2
                }

                else -> 0
            }
        }
        if (change == 1) {
            try {
                setUp(application)
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                Timber.w("Chaldea sync: switching on failed: %s", t.javaClass.simpleName)
                synchronized(lock) {
                    enabledNow = false
                    collectionDownloadDeferred = false
                    permission.disarm()
                }
                tearDown(application)
                _status.value = ChaldeaSyncStatus.Failed(ChaldeaSyncCode.ServiceError)
            }
        } else if (change == 2) {
            tearDown(application)
        }
        notifySettingsChanged()
        applyCount++
    }

    private fun setUp(application: Application) {
        startProbe(rootPolicy?.onSettingsOn())
        runCatching { Shizuku.addBinderReceivedListenerSticky(binderReceived) }
        runCatching { Shizuku.addBinderDeadListener(binderDead) }
        runCatching { Shizuku.addRequestPermissionResultListener(permissionResult) }
        application.registerActivityLifecycleCallbacks(resumeCallback)
        runCatching { ShizukuProvider.requestBinderForNonProviderProcess(application) }
        refreshShizuku()
        synchronized(lock) { if (scheduler == null) createScheduler(application) }
        startCollectionDownload(application)
    }

    private fun tearDown(application: Application) {
        rootPolicy?.onSwitchedOff()
        rootProbeScope.coroutineContext[Job]?.cancelChildren()
        publishAccess()
        probeScope.launch { ChaldeaRootClient.closeShell() }
        runCatching { application.unregisterActivityLifecycleCallbacks(resumeCallback) }
        runCatching { Shizuku.removeBinderReceivedListener(binderReceived) }
        runCatching { Shizuku.removeBinderDeadListener(binderDead) }
        runCatching { Shizuku.removeRequestPermissionResultListener(permissionResult) }
    }

    private fun notifySettingsChanged() {
        val s = scheduler ?: return
        s.onSettingsChanged()
        onSettingsChangedForTest?.invoke()
    }

    private fun createScheduler(application: Application) {
        val s = ChaldeaSyncScheduler(
            scope = scope,
            env = env(),
            accounts = accountSourceFactory?.invoke(application) ?: accounts(application),
            store = ChaldeaSyncStore(File(application.filesDir, "chaldea-sync")),
            backups = ChaldeaBackupStore(File(application.filesDir, "chaldea-backup")),
            clock = SystemClock::elapsedRealtime,
        )
        scheduler = s
        hooks = object : ChaldeaSyncHooks {
            override fun onAccountsSaved(ids: Collection<String>) = s.onAccountSaved(ids)
            override fun onAccountDeleted(id: String?) = s.onAccountDeleted(id)
            override fun onScriptStart() = s.onScriptStart()
            override fun onScriptEnd() = s.onScriptEnd()
        }
        statusJob = scope.launch { s.status.collect { _status.value = it } }
        scriptJob = scope.launch { s.scriptRunningState.collect { _scriptRunning.value = it } }
        resultsJob = scope.launch { s.serverResults.collect { _serverResults.value = it } }
    }

    fun refreshShizuku() {
        val application = app ?: return
        if (!enabledNow) return
        val state = captureShizuku(application)
        val changed: Boolean
        synchronized(accessLock) {
            changed = _shizukuState.value != state
            _shizukuState.value = state
            _access.value = currentAccess()
        }
        if (changed) scheduler?.onAccessChanged()
        requestPermissionIfWanted()
    }

    private fun requestPermissionIfWanted() {
        val policy = rootPolicy
        val ask = synchronized(lock) {
            if (policy !=
                null
            ) {
                policy.shouldRequestShizukuPermission(permission, _shizukuState.value)
            } else {
                permission.shouldRequest(_shizukuState.value)
            }
        }
        if (ask) runCatching { Shizuku.requestPermission(PERMISSION_REQUEST_CODE) }
    }

    private fun captureShizuku(application: Application): ShizukuState = try {
        shizukuStateReader(application)
    } catch (t: Throwable) {
        Timber.w("Chaldea sync: reading the Shizuku state failed: %s", t.javaClass.simpleName)
        ShizukuState.NotRunning
    }

    fun onUserTurnedOff() {
        synchronized(lock) { permission.disarm() }
        if (!enabledNow) {
            rootPolicy?.onSwitchedOff()
            rootProbeScope.coroutineContext[Job]?.cancelChildren()
        }
    }

    fun onUserTurnedOn() {
        synchronized(lock) { permission.arm() }
        startProbe(rootPolicy?.onUserTurnedOn())
        if (enabledNow) refreshShizuku()
    }

    suspend fun syncNow(confirmed: ChaldeaRunState?): ChaldeaSyncNowOutcome {
        currentCoroutineContext().ensureActive()
        rootPolicy?.onSyncNow()?.let { ticket ->
            try {
                rootProbeScope.async { runProbe(ticket) }.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                return ChaldeaSyncNowOutcome.Unavailable(ChaldeaSyncStatus.Idle)
            }
        }
        return scheduler?.syncNow(confirmed) ?: ChaldeaSyncNowOutcome.Unavailable(ChaldeaSyncStatus.Idle)
    }

    private fun currentAccess() = ChaldeaAccess(rootPolicy?.state ?: RootState.Unchecked, _shizukuState.value)

    private fun publishAccess() {
        synchronized(accessLock) {
            _access.value = currentAccess()
        }
    }

    private fun startProbe(ticket: ProbeTicket?) {
        if (ticket == null) return
        rootProbeScope.launch { runProbe(ticket) }
    }

    private suspend fun runProbe(ticket: ProbeTicket) {
        var result = RootState.Unavailable
        try {
            result = captureSafely("chaldeaRootProbe", RootState.Unavailable) {
                runInterruptible(Dispatchers.IO) { probeRunner(ticket.kind) }
            }
        } finally {
            finishProbe(ticket, result)
        }
    }

    private fun finishProbe(ticket: ProbeTicket, result: RootState) {
        val policy = rootPolicy ?: return
        val changed = policy.onProbeResult(ticket, result)
        publishAccess()
        if (changed) scheduler?.onAccessChanged()
        if (result != RootState.Granted) refreshShizuku()
    }

    fun onAccountsSaved(ids: Collection<String>) {
        hooks?.onAccountsSaved(ids)
        if (ids.isNotEmpty()) {
            val application = synchronized(lock) { app }
            if (application != null) startCollectionDownload(application)
        }
    }

    fun onAccountDeleted(id: String?) {
        hooks?.onAccountDeleted(id)
    }

    fun onScriptStart() {
        synchronized(lock) { scriptRunningNow = true }
        scriptActiveFlow.value = true
        rootPolicy?.onScriptStart()
        hooks?.onScriptStart()
    }

    fun onScriptEnd() {
        val (application, deferred) = synchronized(lock) {
            scriptRunningNow = false
            app to collectionDownloadDeferred
        }
        scriptActiveFlow.value = false
        startProbe(rootPolicy?.onScriptEnd())
        hooks?.onScriptEnd()
        if (application != null && deferred) {
            startCollectionDownload(application, fromScriptEnd = true)
        }
    }
}
