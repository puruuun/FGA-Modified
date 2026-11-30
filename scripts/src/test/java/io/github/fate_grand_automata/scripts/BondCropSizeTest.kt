package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.BondLocations
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.modules.BondCrop
import io.github.lib_automata.Location
import io.github.lib_automata.Region
import kotlin.test.Test

/**
 * The bond engine refuses a crop outside the sizes listed in native/fga-sensing/src/readers/bond/crop-size.txt (its
 * Rust test reads the same file), so every region [BondLocations] cuts for a [BondCrop] must be that size at 720p,
 * on 16:9 and wide screens.
 */
class BondCropSizeTest {
    private fun table(): Map<String, List<Int>> = RepoFiles.bondCropSize.readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .associate { line -> line.trim().split(' ').let { it[0] to it.drop(1).map(String::toInt) } }

    private fun locations(width: Int) = BondLocations(object : IScriptAreaTransforms {
        override val scriptArea = Region(0, 0, width, 1440)
        override val isWide = scriptArea.size.isWide()
        override val gameServer: GameServer = GameServer.Kr
        override val canLongSwipe = false
        override fun Location.xFromCenter() = this + Location(scriptArea.center.x, 0)
        override fun Region.xFromCenter() = this + Location(scriptArea.center.x, 0)
        override fun Location.xFromRight() = this + Location(scriptArea.right, 0)
        override fun Region.xFromRight() = this + Location(scriptArea.right, 0)
        override fun Location.yFromBottom() = this + Location(0, scriptArea.bottom)
        override fun Region.yFromBottom() = this + Location(0, scriptArea.bottom)
    })

    @Test fun `every crop kind is in the table, with a one pixel slack`() {
        assertThat(table().keys).isEqualTo(BondCrop.entries.map { it.name.lowercase() }.toSet() + "slack")
        assertThat(table().getValue("slack")).isEqualTo(listOf(1))
    }

    @Test fun `the locations cut exactly the table's sizes on 16 9 and wide screens`() {
        val table = table()
        for (width in listOf(2560, 3413)) {
            val loc = locations(width)
            val regions = (0..4).map { BondCrop.Gain to loc.gainText(it) } +
                (BondCrop.Level to loc.reachedLevel(loc.popupArrow))
            for ((crop, region) in regions) {
                assertThat(listOf(region.width / 2, region.height / 2), "$crop at $width")
                    .isEqualTo(table.getValue(crop.name.lowercase()))
            }
        }
    }
}
