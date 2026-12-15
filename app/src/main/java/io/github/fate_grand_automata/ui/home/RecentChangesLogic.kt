package io.github.fate_grand_automata.ui.home

import io.github.fate_grand_automata.capture.DailyChange
import io.github.fate_grand_automata.capture.DailyChanges
import io.github.fate_grand_automata.capture.STORM_POD_ID
import io.github.fate_grand_automata.ui.account.TEAPOT_ROW

internal enum class ChangeMarker { Up, Down, Same, Unknown }

internal fun changeMarker(change: Long?): ChangeMarker = when {
    change == null -> ChangeMarker.Unknown
    change > 0 -> ChangeMarker.Up
    change < 0 -> ChangeMarker.Down
    else -> ChangeMarker.Same
}

internal data class ChangesAccount(val id: String, val name: String, val updatedAt: Long)

internal data class RecentChangesView(val titleDays: Int, val collecting: Boolean, val changes: DailyChanges)

internal val HOME_HIDDEN_RESOURCE_KEYS: Set<String> = setOf(
    TEAPOT_ROW,
    STORM_POD_ID.toString(),
    "3",
    "18",
    "103",
)

internal fun recentChangesView(period: Int, all: DailyChanges): RecentChangesView {
    val changes = all.copy(resources = all.resources.filter { it.key !in HOME_HIDDEN_RESOURCE_KEYS })
    val collecting = changes.baseDate == null || changes.days <= 0
    return RecentChangesView(
        titleDays = if (collecting) period else changes.days,
        collecting = collecting,
        changes = if (collecting) changes.withoutChanges() else changes,
    )
}

internal fun DailyChanges.withoutChanges(): DailyChanges = copy(
    resources = resources.map { it.copy(change = null) },
    fruits = fruits.map { it.copy(change = null) },
    servants = servants.map { it.copy(change = null) },
)

internal fun RecentChangesView.hasValues(): Boolean =
    changes.resources.isNotEmpty() || changes.fruits.isNotEmpty() || changes.servants.isNotEmpty()

internal fun List<DailyChange>.byKey(): Map<String, DailyChange> = associateBy { it.key }
