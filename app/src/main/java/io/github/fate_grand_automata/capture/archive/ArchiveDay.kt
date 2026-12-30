package io.github.fate_grand_automata.capture.archive

import kotlinx.serialization.Serializable

@Serializable
internal data class ArchiveBond(val points: Long?, val level: Long?, val className: String? = null)

@Serializable
internal data class ArchiveDay(
    val date: String,
    val savedAt: Long,
    val values: Map<String, Long>,
    val items: Map<Long, Long>? = null,
    val coins: Map<Long, Long>? = null,
    val bonds: Map<Long, ArchiveBond>? = null,
)

internal fun fruitRecovery(id: Long, count: Long?, maxAp: Long?): Long? {
    if (count == null || count < 0) return null
    if (count == 0L && (id in 100L..102L || id == 104L)) return 0
    val cap = maxAp?.takeIf { it > 0 }
    val rate = when (id) {
        100L -> cap ?: return null
        101L -> cap?.let { it / 2 + it % 2 } ?: return null
        104L -> 40L
        102L -> 10L
        else -> return null
    }
    return if (count > Long.MAX_VALUE / rate) null else count * rate
}
