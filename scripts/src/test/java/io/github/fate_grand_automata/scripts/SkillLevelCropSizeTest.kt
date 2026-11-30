package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.locations.SkillLevelLocations
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import io.github.fate_grand_automata.scripts.modules.SkillLevelMode
import io.github.lib_automata.Location
import io.github.lib_automata.RealScale
import io.github.lib_automata.Region
import io.github.lib_automata.Size
import kotlin.test.Test

/**
 * The skill level engine refuses a crop outside the sizes listed in
 * native/fga-sensing/src/readers/skill_level/crop-size.txt (its Rust test reads the same file), so
 * every region [SkillLevelLocations] cuts for a [SkillLevelCrop] must be that size at 720p, on 16:9, wide and
 * letterboxed 16:10 screens.
 */
class SkillLevelCropSizeTest {
    private fun table(): Map<String, List<Int>> = RepoFiles.skillCropSize.readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .associate { line -> line.trim().split(' ').let { it[0] to it.drop(1).map(String::toInt) } }

    /** The script area [io.github.fate_grand_automata.scripts.locations.ScriptAreaTransforms] derives from a screen. */
    private fun scriptAreaOf(screen: Size): Size {
        val manager = FgoGameAreaManager(screen) { Location() }
        return manager.gameArea.size * (1 / RealScale(manager).scriptToScreen)
    }

    private fun locations(width: Int): SkillLevelLocations = locations(Size(width, 1440))

    private fun locations(script: Size): SkillLevelLocations = SkillLevelLocations(object : IScriptAreaTransforms {
        override val scriptArea = Region(Location(), script)
        override val isWide = scriptArea.size.isWide()
        override val gameServer: GameServer = GameServers.default
        override val canLongSwipe = false
        override fun Location.xFromCenter() = this + Location(scriptArea.center.x, 0)
        override fun Region.xFromCenter() = this + Location(scriptArea.center.x, 0)
        override fun Location.xFromRight() = this + Location(scriptArea.right, 0)
        override fun Region.xFromRight() = this + Location(scriptArea.right, 0)
        override fun Location.yFromBottom() = this + Location(0, scriptArea.bottom)
        override fun Region.yFromBottom() = this + Location(0, scriptArea.bottom)
    })

    private fun name(crop: SkillLevelCrop) = crop.name.replace(Regex("([a-z])([A-Z])"), "$1_$2").lowercase()

    @Test fun `every crop kind is in the table, with a one pixel slack`() {
        val table = table()
        assertThat(table.keys).isEqualTo(SkillLevelCrop.entries.map(::name).toSet() + "slack")
        assertThat(table.getValue("slack")).isEqualTo(listOf(1))
    }

    private fun assertTableSizes(loc: SkillLevelLocations, screen: String) {
        val table = table()
        val regions = SkillLevelMode.entries.flatMap { mode ->
            listOf(SkillLevelCrop.current(mode) to loc.currentLevel(mode), SkillLevelCrop.next(mode) to loc.nextLevel(mode))
        } + (0..2).map { SkillLevelCrop.SkillPanel to loc.panelLevel(SkillLevelMode.Skill, it) }
        for ((crop, region) in regions) {
            assertThat(listOf(region.width / 2, region.height / 2), "$crop at $screen").isEqualTo(table.getValue(name(crop)))
        }
    }

    @Test fun `the locations cut exactly the table's sizes on letterboxed 16 10 screens, scaled by width`() {
        for (screen in listOf(Size(2560, 1600), Size(3040, 1904))) {
            val script = scriptAreaOf(screen)
            assertThat(script, "script area of $screen").isEqualTo(Size(2560, 1440))
            assertTableSizes(locations(script), "$screen")
        }
    }

    @Test fun `the locations cut exactly the table's sizes on 16 9 and wide screens`() {
        for (width in listOf(2560, 3413)) assertTableSizes(locations(width), "width $width")
    }
}
