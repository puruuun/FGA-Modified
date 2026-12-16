package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.ui.account.FRUIT_ORDER
import io.github.fate_grand_automata.ui.account.RESOURCE_ORDER

internal val DailyChanges.fruits: List<DailyChange>
    get() = items.filter { it.key in FRUIT_ORDER.map(Long::toString) }

internal val DailyChanges.resources: List<DailyChange>
    get() = items.filter { it.key in RESOURCE_ORDER }
