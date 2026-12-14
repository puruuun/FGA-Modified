package io.github.fate_grand_automata.ui.battle_config_list

import androidx.compose.ui.unit.dp
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNull
import assertk.assertions.isTrue
import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.scripts.enums.GameServer
import kotlin.test.Test

class ConfigListLogicTest {
    private fun record(name: String, endedAt: Long, id: String? = null, timesRan: Int = 8, key: String = "r$endedAt") =
        battleLogFixture(key).copy(configName = name, endedAt = endedAt, configId = id, timesRan = timesRan)

    private fun items(vararg names: String) = names.map { FolderItem(it, it, "") }

    private fun sorted(sort: ConfigSort, usage: Map<String, ConfigUsage>, vararg names: String) =
        items(*names).sortedWith(sortComparator(sort, usage)).map { it.id }

    private fun refs(vararg pairs: Pair<String, String>) = pairs.map { ConfigRef(it.first, it.second) }

    @Test
    fun `839dp is one pane and 840dp is two panes`() {
        assertThat(isTwoPane(839.dp)).isFalse()
        assertThat(isTwoPane(840.dp)).isTrue()
        assertThat(isTwoPane(1020.dp)).isTrue()
    }

    @Test
    fun `sort defaults to name and an unknown key falls back to it`() {
        assertThat(ConfigSort.fromKey("")).isEqualTo(ConfigSort.Name)
        assertThat(ConfigSort.fromKey("nonsense")).isEqualTo(ConfigSort.Name)
        assertThat(ConfigSort.fromKey("recent")).isEqualTo(ConfigSort.Recent)
        assertThat(ConfigSort.fromKey("frequent")).isEqualTo(ConfigSort.Frequent)
    }

    @Test
    fun `name sort is case insensitive and ignores usage`() {
        val usage = configUsage(listOf(record("b", 10, "b")), refs("a" to "a", "b" to "b", "C" to "C"))
        assertThat(sorted(ConfigSort.Name, usage, "b", "C", "a")).containsExactly("a", "b", "C")
    }

    @Test
    fun `recent sort puts the newest run first and never run configs last by name`() {
        val configs = refs("a" to "a", "b" to "b", "c" to "c", "d" to "d")
        val usage = configUsage(listOf(record("c", 50, "c"), record("a", 10, "a")), configs)
        assertThat(sorted(ConfigSort.Recent, usage, "a", "b", "c", "d")).containsExactly("c", "a", "b", "d")
    }

    @Test
    fun `frequent sort counts records in the window then runs then never run by name`() {
        val configs = refs("a" to "a", "b" to "b", "c" to "c", "d" to "d")
        val entries = listOf(
            record("a", 10, "a", timesRan = 3),
            record("b", 20, "b", timesRan = 9),
            record("b", 30, "b", timesRan = 1),
            record("c", 40, "c", timesRan = 5),
            record("c", 50, "c", timesRan = 6),
        )
        val usage = configUsage(entries, configs)
        assertThat(sorted(ConfigSort.Frequent, usage, "a", "b", "c", "d")).containsExactly("c", "b", "a", "d")
    }

    @Test
    fun `frequent sort breaks a tie on records by the larger timesRan sum`() {
        val configs = refs("a" to "a", "b" to "b")
        val entries = listOf(
            record("a", 10, "a", timesRan = 2),
            record("a", 20, "a", timesRan = 2),
            record("b", 30, "b", timesRan = 1),
            record("b", 40, "b", timesRan = 9),
        )
        assertThat(sorted(ConfigSort.Frequent, configUsage(entries, configs), "a", "b")).containsExactly("b", "a")
    }

    @Test
    fun `usage window is the newest hundred records`() {
        val configs = refs("a" to "a", "b" to "b")
        val entries = List(100) { record("b", 1000L + it, "b") } + record("a", 5, "a")
        val usage = configUsage(entries, configs)
        assertThat(usage.getValue("b").windowSessions).isEqualTo(100)
        assertThat(usage.getValue("a").windowSessions).isEqualTo(0)
        assertThat(usage.getValue("a").lastRun?.endedAt).isEqualTo(5L)
    }

    @Test
    fun `a record matches its config by id even after a rename`() {
        val entry = record("old name", 10, id = "x")
        assertThat(matchConfigId(entry, refs("x" to "new name", "y" to "old name"))).isEqualTo("x")
    }

    @Test
    fun `a record with an id of a deleted config matches nothing`() {
        val entry = record("same", 10, id = "gone")
        assertThat(matchConfigId(entry, refs("y" to "same"))).isNull()
    }

    @Test
    fun `a record without an id matches the one config with that name`() {
        val entry = record("90", 10)
        assertThat(matchConfigId(entry, refs("kr" to "90", "other" to "91"))).isEqualTo("kr")
    }

    @Test
    fun `a record without an id and with an ambiguous name counts for no config`() {
        val entry = record("90", 10)
        val configs = refs("kr" to "90", "jp" to "90")
        assertThat(matchConfigId(entry, configs)).isNull()
        val usage = configUsage(listOf(entry), configs)
        assertThat(usage.getValue("kr").lastRun).isNull()
        assertThat(usage.getValue("jp").windowSessions).isEqualTo(0)
    }

    @Test
    fun `deleting selects the next config then the previous one then nothing`() {
        val order = listOf("a", "b", "c")
        assertThat(selectionAfterDelete(order, "a")).isEqualTo("b")
        assertThat(selectionAfterDelete(order, "b")).isEqualTo("c")
        assertThat(selectionAfterDelete(order, "c")).isEqualTo("b")
        assertThat(selectionAfterDelete(listOf("a"), "a")).isNull()
    }

    @Test
    fun `selection falls back to the first config when the selected one is not listed`() {
        assertThat(effectiveSelection("b", listOf("a", "b"))).isEqualTo("b")
        assertThat(effectiveSelection("zzz", listOf("a", "b"))).isEqualTo("a")
        assertThat(effectiveSelection(null, listOf("a", "b"))).isEqualTo("a")
        assertThat(effectiveSelection("a", emptyList())).isNull()
    }

    @Test
    fun `server chips count configs per server in game server order and skip unset ones`() {
        val chips = serverChips(listOf(GameServer.Kr, GameServer.Jp.Original, null, GameServer.Kr))
        assertThat(chips.map { it.server to it.count })
            .containsExactly(GameServer.Jp.Original to 1, GameServer.Kr to 2)
        assertThat(serverChips(listOf(null, null))).isEmpty()
    }

    @Test
    fun `a chip for a server that no longer has configs falls back to all`() {
        val chips = serverChips(listOf(GameServer.Kr))
        assertThat(effectiveServerChip(GameServer.Kr.serialize(), chips)).isEqualTo(GameServer.Kr.serialize())
        assertThat(effectiveServerChip(GameServer.Jp.Original.serialize(), chips)).isNull()
        assertThat(effectiveServerChip(null, chips)).isNull()
    }

    @Test
    fun `chip matching keeps only the chosen server`() {
        assertThat(matchesServerChip(null, null)).isTrue()
        assertThat(matchesServerChip(GameServer.Kr.serialize(), GameServer.Kr)).isTrue()
        assertThat(matchesServerChip(GameServer.Kr.serialize(), GameServer.Jp.Original)).isFalse()
        assertThat(matchesServerChip(GameServer.Kr.serialize(), null)).isFalse()
    }

    @Test
    fun `folders keep their name order while the sort applies inside them`() {
        val usage = configUsage(
            listOf(record("z", 99, "z")),
            refs("a" to "a", "z" to "z"),
        )
        val entries = ConfigFolders.group(
            listOf(FolderItem("a", "a", "F"), FolderItem("z", "z", "F"), FolderItem("m", "m", "")),
            sortComparator(ConfigSort.Recent, usage),
        )
        assertThat(displayOrder(entries)).containsExactly("z", "a", "m")
    }
}
