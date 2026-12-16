package io.github.fate_grand_automata.ui.home

import io.github.fate_grand_automata.capture.DailyChange
import io.github.fate_grand_automata.capture.DailyChanges
import io.github.fate_grand_automata.capture.STORM_POD_ID
import io.github.fate_grand_automata.prefs.core.RecentChangePrefsCore
import io.github.fate_grand_automata.ui.account.FRUIT_ORDER
import io.github.fate_grand_automata.ui.account.RESOURCE_ORDER
import io.github.fate_grand_automata.ui.account.TEAPOT_ROW
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

internal enum class ChangeMarker { Up, Down, Same, Unknown }

internal fun changeMarker(change: Long?): ChangeMarker = when {
    change == null -> ChangeMarker.Unknown
    change > 0 -> ChangeMarker.Up
    change < 0 -> ChangeMarker.Down
    else -> ChangeMarker.Same
}

internal data class ChangesAccount(val id: String, val name: String, val updatedAt: Long)

internal data class RecentChangesView(val titleDays: Int, val collecting: Boolean, val changes: DailyChanges)

internal val HOME_NOT_DEFAULT_KEYS: Set<String> = setOf(
    TEAPOT_ROW,
    STORM_POD_ID.toString(),
    "3",
    "18",
    "103",
)

internal val HOME_DEFAULT_ITEM_KEYS: List<String> =
    RESOURCE_ORDER.filter { it !in HOME_NOT_DEFAULT_KEYS } + FRUIT_ORDER.map { it.toString() }

internal fun homeItemKeys(raw: String): List<String> = RecentChangePrefsCore.decodeItems(raw) ?: HOME_DEFAULT_ITEM_KEYS

internal fun recentChangesView(period: Int, changes: DailyChanges): RecentChangesView {
    val collecting = changes.baseDate == null || changes.days <= 0
    return RecentChangesView(
        titleDays = if (collecting) period else changes.days,
        collecting = collecting,
        changes = if (collecting) changes.withoutChanges() else changes,
    )
}

internal fun DailyChanges.withoutChanges(): DailyChanges = copy(
    items = items.map { it.copy(change = null) },
    servants = servants.map { it.copy(change = null) },
)

internal fun RecentChangesView.hasValues(): Boolean = changes.items.isNotEmpty() || changes.servants.isNotEmpty()

internal fun List<DailyChange>.byKey(): Map<String, DailyChange> = associateBy { it.key }

internal const val QP_KEY = "1"
internal const val COMPACT_FROM = 10_000L
internal const val COMPACT_ALWAYS_FROM = 100_000_000L

internal fun usesCompactUnits(key: String, current: Long?): Boolean =
    key == QP_KEY || (current != null && abs(current) >= COMPACT_ALWAYS_FROM)

internal fun compactCount(value: Long, language: String): String {
    val magnitude = abs(value)
    val sign = if (value < 0) "-" else ""
    if (magnitude < COMPACT_FROM) return NumberFormat.getIntegerInstance(Locale.US).format(value)
    val grouped = NumberFormat.getIntegerInstance(Locale.US)
    val body = when (language) {
        "ko", "ja" -> eastAsianUnits(magnitude, if (language == "ko") "만" to "억" else "万" to "億", grouped)
        else -> westernUnits(magnitude)
    }
    return sign + body
}

private fun eastAsianUnits(magnitude: Long, units: Pair<String, String>, grouped: NumberFormat): String =
    if (magnitude >= COMPACT_ALWAYS_FROM) {
        val tenths = magnitude / (COMPACT_ALWAYS_FROM / 10)
        val whole = grouped.format(tenths / 10)
        (if (tenths % 10 == 0L) whole else "$whole.${tenths % 10}") + units.second
    } else {
        grouped.format(magnitude / COMPACT_FROM) + units.first
    }

private fun westernUnits(magnitude: Long): String {
    val (divisor, suffix) = when {
        magnitude >= 1_000_000_000L -> 1_000_000_000L to "B"
        magnitude >= 1_000_000L -> 1_000_000L to "M"
        else -> 1_000L to "K"
    }
    val whole = magnitude / divisor
    val decimals = when {
        whole >= 100 -> 0
        whole >= 10 -> 1
        else -> 2
    }
    val scale = when (decimals) {
        0 -> 1L
        1 -> 10L
        else -> 100L
    }
    val scaled = magnitude * scale / divisor
    val text = if (decimals == 0) {
        scaled.toString()
    } else {
        val fraction = (scaled % scale).toString().padStart(decimals, '0').trimEnd('0')
        if (fraction.isEmpty()) (scaled / scale).toString() else "${scaled / scale}.$fraction"
    }
    return text + suffix
}
