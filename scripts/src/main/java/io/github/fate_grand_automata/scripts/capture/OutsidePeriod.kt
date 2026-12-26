package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.Serializable

@Serializable
data class SourceDelta(val source: ChangeSource, val delta: AccountDelta, val fruitUsed: Map<Long, Long> = emptyMap())

@Serializable
data class OutsidePeriod(
    val accountId: String,
    val startedAt: Long,
    val endedAt: Long = startedAt,
    val sources: List<SourceDelta> = emptyList(),
    val total: AccountDelta = AccountDelta(),
    val fruitUsed: Map<Long, Long> = emptyMap(),
    val logins: List<LoginBreakdown> = emptyList(),
) {
    val isEmpty get() = sources.all { it.delta.isEmpty } && fruitUsed.values.all { it == 0L }

    fun mergeDuplicateSources(): OutsidePeriod {
        if (sources.map { it.source }.toSet().size == sources.size) return this
        return copy(
            sources = sources.groupBy { it.source }.map { (source, same) ->
                same.singleOrNull() ?: SourceDelta(
                    source,
                    same.fold(AccountDelta()) { sum, it -> sum + it.delta },
                    same.fold(emptyMap()) { sum, it ->
                        (sum.keys + it.fruitUsed.keys).associateWith { k -> (sum[k] ?: 0L) + (it.fruitUsed[k] ?: 0L) }
                    },
                )
            },
        )
    }
}
