package io.github.fate_grand_automata.shizuku

import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.root.RootServiceConnection
import io.github.fate_grand_automata.util.KnownException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ActivePrivilegedConnection internal constructor(
    private val prefsCore: PrefsCore,
    private val shizuku: PrivilegedServiceConnection,
    private val root: PrivilegedServiceConnection,
) : PrivilegedServiceConnection {
    @Inject
    constructor(
        prefsCore: PrefsCore,
        shizuku: ShizukuConnection,
        root: RootServiceConnection,
    ) : this(prefsCore, shizuku as PrivilegedServiceConnection, root as PrivilegedServiceConnection)

    private fun active(): PrivilegedServiceConnection? = when {
        prefsCore.useRootControl.get() -> root
        prefsCore.useShizuku.get() -> shizuku
        else -> null
    }

    private fun selected() = active() ?: throw KnownException(KnownException.Reason.ScreenCaptureStopped)

    override fun connect() {
        active()?.connect()
    }

    override fun connectedOrNull(): IShizukuService? = active()?.connectedOrNull()

    override fun service(): IShizukuService = selected().service()

    override fun <T> call(block: (IShizukuService) -> T): T = selected().call(block)

    override fun disconnect() {
        shizuku.disconnect()
        root.disconnect()
    }

    override fun unavailableReason(): KnownException.Reason =
        active()?.unavailableReason() ?: KnownException.Reason.ScreenCaptureStopped
}
