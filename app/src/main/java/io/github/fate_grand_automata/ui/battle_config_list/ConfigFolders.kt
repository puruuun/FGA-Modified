package io.github.fate_grand_automata.ui.battle_config_list

data class FolderItem(val id: String, val name: String, val folder: String)

sealed class ConfigEntry {
    data class Folder(val key: String, val displayName: String, val items: List<FolderItem>) : ConfigEntry()
    data class Unfiled(val item: FolderItem) : ConfigEntry()
}

sealed class FolderNameResult {
    data class Valid(val name: String) : FolderNameResult()
    object Blank : FolderNameResult()
    object TooLong : FolderNameResult()
}

object ConfigFolders {
    const val MAX_NAME_LENGTH = 30

    fun key(folder: String) = folder.trim().lowercase()

    private val byName = compareBy<FolderItem, String>(String.CASE_INSENSITIVE_ORDER) { it.name }

    fun group(items: List<FolderItem>): List<ConfigEntry> = group(items, byName)

    internal fun group(items: List<FolderItem>, memberOrder: Comparator<FolderItem>): List<ConfigEntry> {
        val sorted = items.sortedWith(byName)
        val folders = sorted
            .filter { key(it.folder).isNotEmpty() }
            .groupBy { key(it.folder) }
            .map { (key, members) ->
                ConfigEntry.Folder(key, members.first().folder.trim(), members.sortedWith(memberOrder))
            }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.displayName })
        val unfiled = sorted
            .filter { key(it.folder).isEmpty() }
            .sortedWith(memberOrder)
            .map { ConfigEntry.Unfiled(it) }
        return folders + unfiled
    }

    fun normalizeName(input: String, existing: Collection<String>): FolderNameResult {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return FolderNameResult.Blank
        if (trimmed.length > MAX_NAME_LENGTH) return FolderNameResult.TooLong
        val match = existing.firstOrNull { key(it) == key(trimmed) }
        return FolderNameResult.Valid(match?.trim() ?: trimmed)
    }
}
