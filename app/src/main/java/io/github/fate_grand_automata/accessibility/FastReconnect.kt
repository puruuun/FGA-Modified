package io.github.fate_grand_automata.accessibility

import io.github.fate_grand_automata.BuildConfig
import kotlinx.coroutines.delay

internal suspend fun refreshRegisteredTapper(
    read: () -> String?,
    write: (String) -> Boolean,
    connected: () -> Boolean = { false },
): Boolean {
    val service = "${BuildConfig.APPLICATION_ID}/${TapperService::class.java.name}"
    val original = read() ?: return false
    val entries = original.split(':').toMutableList()
    val index = entries.indexOf(service)
    if (index < 0 || index != entries.lastIndexOf(service)) return false
    entries.removeAt(index)
    val remaining = entries.joinToString(":")
    if (read() != original || connected() || !write(remaining)) return false

    delay(100)
    repeat(2) {
        val latest = read() ?: return@repeat
        if (latest == "null") return false
        val current = if (latest.isEmpty()) mutableListOf() else latest.split(':').toMutableList()
        if (service in current) return true
        current.add(index.coerceAtMost(current.size), service)
        if (read() == latest && write(current.joinToString(":")) && read()?.split(':')?.contains(service) == true) return true
    }
    return false
}

internal fun refreshTapper(read: () -> String?, write: (String) -> Boolean): Boolean {
    val service = "${BuildConfig.APPLICATION_ID}/${TapperService::class.java.name}"
    if (read() != service) return false
    write("")
    if ((read() ?: read()) != "") return false
    if (!write(service) && read() == "") write(service)
    return read() == service
}
