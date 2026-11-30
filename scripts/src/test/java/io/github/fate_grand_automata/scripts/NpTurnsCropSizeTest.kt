package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.BattleScreenLocations
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.lib_automata.Location
import io.github.lib_automata.Region
import io.mockk.mockk
import kotlin.test.Test

/**
 * The NP change turns engine refuses a crop outside the sizes listed in
 * native/fga-sensing/src/readers/np_turns/crop-size.txt (its Rust test reads the same file), so the region
 * [BattleScreenLocations.servantNpChangeTurnsRegion] cuts must be the listed size of its server at 720p, on 16:9
 * and wide screens.
 */
class NpTurnsCropSizeTest {
    private fun table(): Map<String, List<Int>> = RepoFiles.turnsCropSize.readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .associate { line -> line.trim().split(' ').let { it[0] to it.drop(1).map(String::toInt) } }

    private fun battle(server: GameServer, width: Int): BattleScreenLocations {
        val transforms = object : IScriptAreaTransforms {
            override val scriptArea = Region(0, 0, width, 1440)
            override val isWide = scriptArea.size.isWide()
            override val gameServer = server
            override val canLongSwipe = false
            override fun Location.xFromCenter() = this + Location(scriptArea.center.x, 0)
            override fun Region.xFromCenter() = this + Location(scriptArea.center.x, 0)
            override fun Location.xFromRight() = this + Location(scriptArea.right, 0)
            override fun Region.xFromRight() = this + Location(scriptArea.right, 0)
            override fun Location.yFromBottom() = this + Location(0, scriptArea.bottom)
            override fun Region.yFromBottom() = this + Location(0, scriptArea.bottom)
        }
        return BattleScreenLocations(transforms, mockk(relaxed = true))
    }

    @Test fun `the table lists KR and JP with a one pixel slack`() {
        assertThat(table().keys).isEqualTo(setOf("kr", "jp", "slack"))
        assertThat(table().getValue("slack")).isEqualTo(listOf(1))
    }

    @Test fun `the region is the table's size of its server on 16 9 and wide screens`() {
        val table = table()
        for ((server, name) in listOf(GameServer.Kr to "kr", GameServer.Jp.Original to "jp")) {
            for (width in listOf(2560, 3413)) {
                val region = battle(server, width).servantNpChangeTurnsRegion
                assertThat(listOf(region.width / 2, region.height / 2), "$server at $width").isEqualTo(table.getValue(name))
            }
        }
    }
}
