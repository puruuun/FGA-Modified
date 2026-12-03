package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.locations.QuestPanelAnchor
import io.github.fate_grand_automata.scripts.locations.QuestPanelLocations
import io.github.fate_grand_automata.scripts.locations.WeeklyVaultAnchor
import io.github.fate_grand_automata.scripts.modules.WeeklyCrop
import io.github.lib_automata.Location
import io.github.lib_automata.Region
import kotlin.test.Test

/**
 * The weekly route engine refuses a crop outside the sizes listed in
 * native/fga-sensing/src/readers/weekly/crop-size.txt (its Rust test reads the same file): an AP crop must be its size
 * and a name or spot ink crop must fit its band, so the regions the app cuts must be those sizes at 720p.
 */
class WeeklyCropSizeTest {
    private fun table(): Map<String, List<Int>> = RepoFiles.weeklyCropSize.readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .associate { line -> line.trim().split(' ').let { it[0] to it.drop(1).map(String::toInt) } }

    private fun name(crop: WeeklyCrop) = crop.name.replace(Regex("([a-z])([A-Z])"), "$1_$2").lowercase()

    private val transforms = object : IScriptAreaTransforms {
        override val scriptArea = Region(0, 0, 2560, 1440)
        override val isWide = false
        override val gameServer: GameServer = GameServer.Jp.Original
        override val canLongSwipe = false
        override fun Location.xFromCenter() = this + Location(scriptArea.center.x, 0)
        override fun Region.xFromCenter() = this + Location(scriptArea.center.x, 0)
        override fun Location.xFromRight() = this + Location(scriptArea.right, 0)
        override fun Region.xFromRight() = this + Location(scriptArea.right, 0)
        override fun Location.yFromBottom() = this + Location(0, scriptArea.bottom)
        override fun Region.yFromBottom() = this + Location(0, scriptArea.bottom)
    }

    @Test fun `every crop kind is in the table, with a one pixel slack`() {
        assertThat(table().keys).isEqualTo(WeeklyCrop.entries.map(::name).toSet() + "slack")
        assertThat(table().getValue("slack")).isEqualTo(listOf(1))
    }

    @Test fun `the regions the app cuts are the table's sizes`() {
        val table = table()
        val anchor = QuestPanelAnchor(Location(1300, 300))
        val spot = QuestPanelLocations(transforms).enlargedSpotName
        val regions = listOf(
            WeeklyCrop.PanelAp to anchor.ap,
            WeeklyCrop.VaultAp to WeeklyVaultAnchor(Location(400, 400)).ap,
            WeeklyCrop.Name to anchor.name,
            WeeklyCrop.Spot to spot,
            // KR reads the same two bands on the Korean recogniser.
            WeeklyCrop.KrName to anchor.name,
            WeeklyCrop.KrSpot to spot,
            WeeklyCrop.VaultName to WeeklyVaultAnchor(Location(400, 400)).name,
            WeeklyCrop.KrVaultName to WeeklyVaultAnchor(Location(400, 400)).name,
        )
        assertThat(regions.map { it.first }.toSet()).isEqualTo(WeeklyCrop.entries.toSet())
        for ((crop, region) in regions) {
            assertThat(listOf(region.width / 2, region.height / 2), "$crop").isEqualTo(table.getValue(name(crop)))
        }
    }

    @Test fun `the slot name band is the anchored one's size`() {
        // Both stop short of the recommended-level column (PR #812, owner decision 2026-12-03).
        val slot = QuestPanelLocations(transforms).name
        val anchored = QuestPanelAnchor(Location(1300, 300)).name
        assertThat(listOf(slot.width, slot.height)).isEqualTo(listOf(anchored.width, anchored.height))
    }
}
