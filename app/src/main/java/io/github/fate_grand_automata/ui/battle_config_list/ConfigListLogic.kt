package io.github.fate_grand_automata.ui.battle_config_list

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers

internal val TwoPaneMinWidth = 840.dp
internal const val USAGE_WINDOW = 100

internal fun isTwoPane(width: Dp): Boolean = width >= TwoPaneMinWidth

internal enum class ConfigSort(val key: String) {
    Name("name"),
    Recent("recent"),
    Frequent("frequent"),
    ;

    companion object {
        fun fromKey(key: String) = entries.firstOrNull { it.key == key } ?: Name
    }
}

internal data class ConfigRef(val id: String, val name: String)

internal data class ConfigUsage(
    val lastRun: BattleLogEntry?,
    val windowSessions: Int,
    val windowRuns: Int,
    val windowNewest: Long,
)

internal class ConfigMatcher(configs: List<ConfigRef>) {
    private val ids = configs.mapTo(HashSet()) { it.id }
    private val idByUniqueName = configs.groupBy { it.name }
        .filterValues { it.size == 1 }
        .mapValues { it.value.single().id }

    fun match(entry: BattleLogEntry): String? {
        val id = entry.configId
        if (id != null) return id.takeIf { it in ids }
        return idByUniqueName[entry.configName]
    }
}

internal fun matchConfigId(entry: BattleLogEntry, configs: List<ConfigRef>): String? =
    ConfigMatcher(configs).match(entry)

internal fun configUsage(entries: List<BattleLogEntry>, configs: List<ConfigRef>): Map<String, ConfigUsage> {
    val matcher = ConfigMatcher(configs)
    val sorted = entries.sortedByDescending { it.endedAt }
    val lastRun = HashMap<String, BattleLogEntry>()
    sorted.forEach { entry ->
        val id = matcher.match(entry) ?: return@forEach
        lastRun.putIfAbsent(id, entry)
    }
    val windowed = HashMap<String, MutableList<BattleLogEntry>>()
    sorted.take(USAGE_WINDOW).forEach { entry ->
        val id = matcher.match(entry) ?: return@forEach
        windowed.getOrPut(id) { mutableListOf() }.add(entry)
    }
    return configs.associate { config ->
        val records = windowed[config.id].orEmpty()
        config.id to ConfigUsage(
            lastRun = lastRun[config.id],
            windowSessions = records.size,
            windowRuns = records.sumOf { it.timesRan },
            windowNewest = records.maxOfOrNull { it.endedAt } ?: 0L,
        )
    }
}

private val byNameThenId = compareBy<FolderItem, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
    .thenBy { it.id }

internal fun sortComparator(sort: ConfigSort, usage: Map<String, ConfigUsage>): Comparator<FolderItem> = when (sort) {
    ConfigSort.Name -> byNameThenId

    ConfigSort.Recent -> compareByDescending<FolderItem> { usage[it.id]?.lastRun != null }
        .thenByDescending { usage[it.id]?.lastRun?.endedAt ?: 0L }
        .then(byNameThenId)

    ConfigSort.Frequent -> compareByDescending<FolderItem> { (usage[it.id]?.windowSessions ?: 0) > 0 }
        .thenByDescending { usage[it.id]?.windowSessions ?: 0 }
        .thenByDescending { usage[it.id]?.windowRuns ?: 0 }
        .thenByDescending { usage[it.id]?.windowNewest ?: 0L }
        .then(byNameThenId)
}

internal data class ServerChipCount(val server: GameServer, val count: Int)

internal fun serverChips(servers: List<GameServer?>): List<ServerChipCount> = servers
    .filterNotNull()
    .groupingBy { it }
    .eachCount()
    .map { (server, count) -> ServerChipCount(server, count) }
    .sortedBy { GameServers.values.indexOf(it.server) }

internal fun matchesServerChip(chip: String?, server: GameServer?): Boolean =
    chip == null || server?.serialize() == chip

internal fun effectiveServerChip(chip: String?, available: List<ServerChipCount>): String? =
    chip?.takeIf { key -> available.any { it.server.serialize() == key } }

internal fun effectiveSelection(selectedId: String?, order: List<String>): String? =
    selectedId?.takeIf { it in order } ?: order.firstOrNull()

internal fun selectionAfterDelete(order: List<String>, deletedId: String): String? {
    val index = order.indexOf(deletedId)
    if (index < 0) return order.firstOrNull()
    val remaining = order.filterNot { it == deletedId }
    return remaining.getOrNull(index) ?: remaining.lastOrNull()
}

internal fun displayOrder(entries: List<ConfigEntry>): List<String> = entries.flatMap { entry ->
    when (entry) {
        is ConfigEntry.Folder -> entry.items.map { it.id }
        is ConfigEntry.Unfiled -> listOf(entry.item.id)
    }
}
