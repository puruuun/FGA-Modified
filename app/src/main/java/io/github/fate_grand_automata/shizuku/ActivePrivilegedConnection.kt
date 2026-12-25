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

    private fun active(): PrivilegedServiceConnection = if (prefsCore.useRootControl.get()) root else shizuku

    override fun connect() = active().connect()

    override fun connectedOrNull(): IShizukuService? = active().connectedOrNull()

    override fun service(): IShizukuService = active().service()

    override fun <T> call(block: (IShizukuService) -> T): T = active().call(block)

    override fun disconnect() {
        shizuku.disconnect()
        root.disconnect()
    }

    override fun unavailableReason(): KnownException.Reason = active().unavailableReason()
}
