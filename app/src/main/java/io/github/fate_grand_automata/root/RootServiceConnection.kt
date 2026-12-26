package io.github.fate_grand_automata.root

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.shizuku.IShizukuService
import io.github.fate_grand_automata.shizuku.PrivilegedServiceConnection
import io.github.fate_grand_automata.util.KnownException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

private const val DEFAULT_TIMEOUT_MS = 10_000L

internal fun openRootControlShell(
    cachedShell: () -> Shell? = { Shell.getCachedShell() },
    getShell: () -> Shell = { Shell.getShell() },
): Boolean {
    cachedShell()?.takeIf { !it.isRoot }?.let { runCatching { it.close() } }
    return getShell().isRoot
}

@Singleton
class RootServiceConnection internal constructor(
    private val context: Context,
    private val isRootShell: () -> Boolean,
    private val bindService: (Intent, ServiceConnection) -> Unit,
    private val unbindService: (ServiceConnection) -> Unit,
    private val runOnMain: (Runnable) -> Unit,
    private val runAsync: (Runnable) -> Unit,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) : PrivilegedServiceConnection {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        context = context,
        isRootShell = ::openRootControlShell,
        bindService = { intent, conn -> RootService.bind(intent, conn) },
        unbindService = { conn -> RootService.unbind(conn) },
        runOnMain = defaultMainRunner(),
        runAsync = defaultAsyncRunner(),
        timeoutMs = DEFAULT_TIMEOUT_MS,
    )

    private sealed interface BindState {
        object Idle : BindState
        data class Connecting(val generation: Long) : BindState
        data class Connected(val generation: Long, val service: IShizukuService) : BindState
        data class Failed(val generation: Long, val reason: KnownException.Reason) : BindState
    }

    private val lock = Any()
    private val state = MutableStateFlow<BindState>(BindState.Idle)
    private var generation = 0L
    private var activeConnection: ServiceConnection? = null

    override fun connect() {
        beginConnection()
    }

    private fun beginConnection(): Long {
        val gen = synchronized(lock) {
            when (state.value) {
                is BindState.Connected, is BindState.Connecting -> return generation

                is BindState.Idle, is BindState.Failed -> {
                    val next = ++generation
                    state.value = BindState.Connecting(next)
                    next
                }
            }
        }

        runAsync {
            val hasRoot = runCatching { isRootShell() }.getOrDefault(false)
            if (!hasRoot) {
                synchronized(lock) {
                    if (generation == gen) {
                        state.value = BindState.Failed(gen, KnownException.Reason.RootServiceUnavailable)
                    }
                }
                return@runAsync
            }

            val connection = createServiceConnection(gen)
            val intent = Intent(context, PrivilegedRootService::class.java)
            runOnMain {
                synchronized(lock) {
                    if (generation != gen) {
                        return@runOnMain
                    }
                    activeConnection = connection
                }

                runCatching { bindService(intent, connection) }
                    .onFailure {
                        Timber.e(it, "Failed to bind PrivilegedRootService")
                        synchronized(lock) {
                            if (generation == gen) {
                                activeConnection = null
                                state.value = BindState.Failed(gen, KnownException.Reason.RootServiceConnectionLost)
                            }
                        }
                    }
            }
        }
        return gen
    }

    private fun createServiceConnection(gen: Long): ServiceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val staleOrDead = synchronized(lock) {
                if (generation != gen || activeConnection !== this) {
                    true
                } else if (binder == null || !binder.pingBinder()) {
                    Timber.e("RootService returned a dead binder")
                    activeConnection = null
                    state.value = BindState.Failed(gen, KnownException.Reason.RootServiceConnectionLost)
                    true
                } else {
                    Timber.i("Root user service connected")
                    state.value = BindState.Connected(gen, IShizukuService.Stub.asInterface(binder))
                    false
                }
            }

            if (staleOrDead) {
                runOnMain { runCatching { unbindService(this) } }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Timber.w("Root user service disconnected")
            synchronized(lock) {
                if (generation != gen || activeConnection !== this) return
                activeConnection = null
                state.value = BindState.Failed(gen, KnownException.Reason.RootServiceConnectionLost)
            }
            runOnMain { runCatching { unbindService(this) } }
        }
    }

    override fun connectedOrNull(): IShizukuService? = (state.value as? BindState.Connected)?.service

    override fun service(): IShizukuService = awaitConnection().service

    private fun awaitConnection(): BindState.Connected {
        (state.value as? BindState.Connected)?.let { return it }
        val gen = beginConnection()
        val resolved = runBlocking {
            withTimeoutOrNull(timeoutMs) {
                state.first { it !is BindState.Connecting || it.generation != gen }
            }
        }

        if (resolved is BindState.Connected && resolved.generation == gen) return resolved
        if (resolved is BindState.Failed && resolved.generation == gen) throw KnownException(resolved.reason)
        if (resolved == null) disconnect(gen)
        throw KnownException(KnownException.Reason.RootServiceConnectionLost)
    }

    override fun <T> call(block: (IShizukuService) -> T): T {
        val bound = awaitConnection()
        return try {
            block(bound.service)
        } catch (e: RemoteException) {
            Timber.e(e, "Root user service died")
            disconnect(bound.generation)
            throw KnownException(KnownException.Reason.RootServiceConnectionLost)
        }
    }

    override fun disconnect() = disconnect(null)

    private fun disconnect(expectedGeneration: Long?) {
        val toUnbind = synchronized(lock) {
            if (expectedGeneration != null && generation != expectedGeneration) return
            generation++
            val current = activeConnection
            activeConnection = null
            state.value = BindState.Idle
            current
        }

        if (toUnbind != null) {
            runOnMain { runCatching { unbindService(toUnbind) } }
        }
    }

    override fun unavailableReason(): KnownException.Reason =
        (state.value as? BindState.Failed)?.reason ?: KnownException.Reason.RootServiceConnectionLost

    private companion object {
        fun defaultMainRunner(): (Runnable) -> Unit {
            val main = Handler(Looper.getMainLooper())
            return { runnable ->
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    runnable.run()
                } else {
                    main.post(runnable)
                }
            }
        }

        fun defaultAsyncRunner(): (Runnable) -> Unit {
            val executor = Executors.newSingleThreadExecutor { task ->
                Thread(task, "fga-root-control-bind").apply { isDaemon = true }
            }
            return executor::execute
        }
    }
}
