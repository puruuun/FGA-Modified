package io.github.fate_grand_automata.scripts.capture

fun OutsidePeriod.withLogin(login: LoginBreakdown?) = if (login == null) this else copy(logins = logins + login)

fun OutsidePeriod.add(source: ChangeSource, delta: AccountDelta, now: Long): OutsidePeriod {
    if (delta.isEmpty) return this
    val same = sources.filter { it.source == source }
    val previousDelta = same.fold(AccountDelta()) { sum, it -> sum + it.delta }
    val previousFruit = same.fold(emptyMap<Long, Long>()) { sum, it ->
        (sum.keys + it.fruitUsed.keys).associateWith { k -> (sum[k] ?: 0L) + (it.fruitUsed[k] ?: 0L) }
    }
    fun fruitUsage(prior: Map<Long, Long>) = RunGains.FRUIT_IDS.associateWith {
        (prior[it] ?: 0L) + (-(delta.items[it] ?: 0L)).coerceAtLeast(0L)
    }
    return copy(
        endedAt = maxOf(endedAt, now),
        sources = sources.filterNot { it.source == source } +
            SourceDelta(source, previousDelta + delta, fruitUsage(previousFruit)),
        total = total + delta,
        fruitUsed = fruitUsage(fruitUsed),
    )
}
