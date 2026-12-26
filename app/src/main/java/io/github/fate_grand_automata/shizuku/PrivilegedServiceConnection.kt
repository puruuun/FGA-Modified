package io.github.fate_grand_automata.shizuku

import io.github.fate_grand_automata.util.KnownException

interface PrivilegedServiceConnection {
    fun connect()
    fun connectedOrNull(): IShizukuService?
    fun service(): IShizukuService
    fun <T> call(block: (IShizukuService) -> T): T
    fun disconnect()
    fun unavailableReason(): KnownException.Reason
}
