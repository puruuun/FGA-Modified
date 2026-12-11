package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.locations.FpSellLocations
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.locations.Locations
import io.github.fate_grand_automata.scripts.locations.MasterLocations
import io.github.fate_grand_automata.scripts.locations.QuestPanelLocations
import io.github.fate_grand_automata.scripts.locations.SkillLevelLocations
import io.github.fate_grand_automata.scripts.locations.SupportScreenLocations
import io.github.fate_grand_automata.scripts.locations.WIDE_EDGE_INSET
import io.github.fate_grand_automata.scripts.locations.WeeklyRouteLocations
import io.github.fate_grand_automata.scripts.modules.SkillLevelMode
import io.github.fate_grand_automata.scripts.weekly.MapView
import io.github.lib_automata.CompareBy
import io.github.lib_automata.Location
import io.github.lib_automata.Region
import io.github.lib_automata.Size
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// docs/design/0012-widescreen-audit.md
class WideScreenLocationsTest {
    private fun transforms(width: Int): IScriptAreaTransforms = object : IScriptAreaTransforms {
        override val scriptArea = Region(0, 0, width, 1440)
        override val isWide = scriptArea.size.isWide()
        override val gameServer: GameServer = GameServers.default
        override val canLongSwipe = false
        override fun Location.xFromCenter() = this + Location(scriptArea.center.x, 0)
        override fun Region.xFromCenter() = this + Location(scriptArea.center.x, 0)
        override fun Location.xFromRight() = this + Location(scriptArea.right, 0)
        override fun Region.xFromRight() = this + Location(scriptArea.right, 0)
        override fun Location.yFromBottom() = this + Location(0, scriptArea.bottom)
        override fun Region.yFromBottom() = this + Location(0, scriptArea.bottom)
    }

    private val sixteenNine = transforms(2560)
    private val twentyOneNine = transforms(3360)

    @Test fun `Grand bond region grows six 720p pixels downward only across screen shapes`() {
        for ((width, offset) in listOf(2560 to 94, 3360 to 537, 3414 to 564)) {
            val loc = SupportScreenLocations(transforms(width))
            assertEquals(Region(348 + offset, 192, 53, 55), loc.bondCeRegion)
            assertEquals(Region(348 + offset, 550, 53, 55), loc.bondCeRegion.copy(y = 358 + loc.bondCeRegion.y))
        }
    }

    @Test fun `friend request send mirrors reject around the centre on 16 9 and wide screens`() {
        for (transforms in listOf(sixteenNine, twentyOneNine)) {
            val loc = Locations(transforms, mockk(), mockk(), mockk(), mockk(), mockk(), mockk(), mockk(), mockk())
            val centre = transforms.scriptArea.center.x
            assertEquals(Location(centre - 680, 1200), loc.resultFriendRequestRejectClick)
            assertEquals(Location(centre + 680, 1200), loc.resultFriendRequestSendClick)
            assertEquals(2 * centre, loc.resultFriendRequestRejectClick.x + loc.resultFriendRequestSendClick.x)
        }
    }

    @Test fun `weekly and FP scrollbar template windows follow their measured safe edges`() {
        assertEquals(Region(2478, 178, 74, 38), WeeklyRouteLocations(sixteenNine).topScrollbarRegion)
        assertEquals(Region(2478, 1152, 74, 34), WeeklyRouteLocations(sixteenNine).bottomScrollbarRegion)
        assertEquals(Region(3107, 178, 74, 38), WeeklyRouteLocations(twentyOneNine).topScrollbarRegion)
        assertEquals(Region(3107, 1152, 74, 34), WeeklyRouteLocations(twentyOneNine).bottomScrollbarRegion)
        assertEquals(Region(2006, 1330, 72, 34), FpSellLocations(sixteenNine).bottomScrollbarRegion)
        assertEquals(Region(2635, 1330, 72, 34), FpSellLocations(twentyOneNine).bottomScrollbarRegion)
    }

    @Test fun `scrollbar end boxes follow the right edge minus the wide inset on every ratio`() {
        // #122
        for (width in listOf(2560, 2880, 3120, 3360)) {
            val inset = if (width <= 2880) 0 else WIDE_EDGE_INSET
            val t = transforms(width)
            assertEquals(Region(width - inset - 82, 178, 74, 38), WeeklyRouteLocations(t).topScrollbarRegion)
            assertEquals(Region(width - inset - 82, 1152, 74, 34), WeeklyRouteLocations(t).bottomScrollbarRegion)
            assertEquals(Region(width - inset - 554, 1330, 72, 34), FpSellLocations(t).bottomScrollbarRegion)
        }
        val phone = transforms(3120)
        assertEquals(Region(2395, 1330, 72, 34), FpSellLocations(phone).bottomScrollbarRegion)
        assertEquals(Region(2867, 178, 74, 38), WeeklyRouteLocations(phone).topScrollbarRegion)
    }

    @Test fun `the safe area inset exists only on wide screens`() {
        assertEquals(0, sixteenNine.edgeInset)
        assertEquals(WIDE_EDGE_INSET, twentyOneNine.edgeInset)
        with(twentyOneNine) {
            assertEquals(Location(WIDE_EDGE_INSET + 10, 20), Location(10, 20).xFromLeftEdge())
            assertEquals(Location(3360 - WIDE_EDGE_INSET - 10, 20), Location(-10, 20).xFromRightEdge())
        }
        with(sixteenNine) {
            assertEquals(Location(10, 20), Location(10, 20).xFromLeftEdge())
            assertEquals(Location(2550, 20), Location(-10, 20).xFromRightEdge())
        }
    }

    @Test fun `FP sell keeps its 16 9 coordinates`() {
        val loc = FpSellLocations(sixteenNine)
        assertEquals(Location(160, 80), loc.close)
        assertEquals(Region(30, 185, 340, 140), loc.servantTab)
        assertEquals(Location(160, 254), loc.servantTabClick)
        assertEquals(Location(100, 1320), loc.sizeSwitch)
        assertEquals(Region(2170, 1210, 380, 200), loc.menu)
        assertEquals(Region(2100, 1240, 440, 180), loc.confirm)
        assertEquals(Region(150, 338, 1850, 1102), loc.grid)
        assertEquals(156, loc.columnX(0))
        assertEquals(156 + 1599, loc.columnX(6))
    }

    @Test fun `FP sell follows the measured 21 9 layout`() {
        val loc = FpSellLocations(twentyOneNine)
        // docs/design/0012-widescreen-audit.md
        assertEquals(Location(331, 80), loc.close)
        assertEquals(Region(201, 185, 340, 140), loc.servantTab)
        assertEquals(Location(271, 1268), loc.sizeSwitch)
        assertEquals(Region(2799, 1210, 380, 200), loc.menu)
        assertEquals(Region(2729, 1240, 440, 180), loc.confirm)
        assertEquals(Region(560, 338, 1850, 1102), loc.grid)
        assertEquals(566, loc.columnX(0))
        assertEquals(566 + 1599, loc.columnX(6))
    }

    @Test fun `skill level screen keeps 16 9 and moves the measured 21 9 elements`() {
        val old = SkillLevelLocations(sixteenNine)
        assertEquals(Region(720, 730, 1240, 140), old.label)
        assertEquals(Region(340, 0, 340, 180), old.reselect)
        assertEquals(Region(2060, 1260, 500, 180), old.buttonLabel)
        assertEquals(Location(-334, 522) + Location(1280, 0), old.slotClick(SkillLevelMode.Skill, 0))
        assertEquals(Region(2 * (473 - 40 - 640) + 1280, 410, 160, 224), old.slotLock(SkillLevelMode.Skill, 0))

        val wide = SkillLevelLocations(twentyOneNine)
        // docs/design/0012-widescreen-audit.md
        assertEquals(Region(1120, 680, 1240, 140), wide.label)
        assertEquals(Region(511, 0, 340, 180), wide.reselect)
        assertEquals(Region(2745, 1200, 500, 180), wide.buttonLabel)
        assertEquals(Location(1680 + (473 - 640) * 2, 478), wide.slotClick(SkillLevelMode.Skill, 0))
        // docs/design/0012-widescreen-audit.md
        assertEquals(478, wide.slotClick(SkillLevelMode.Append, 0).y)
        assertEquals(366, wide.slotLock(SkillLevelMode.Append, 0).y)
        assertEquals(1680 + (473 - 640) * 2, wide.slotClick(SkillLevelMode.Append, 0).x)
        assertEquals(1680 + (1183 - 640) * 2, wide.slotClick(SkillLevelMode.Append, 4).x)
        assertEquals(522, old.slotClick(SkillLevelMode.Append, 0).y)
        assertEquals(410, old.slotLock(SkillLevelMode.Append, 0).y)
    }

    @Test fun `summon banner arrow is left edge UI`() {
        assertEquals(Region(0, 600, 150, 250), FpSellLocations(sixteenNine).leftArrowRegion)
        assertEquals(Location(50, 720), FpSellLocations(sixteenNine).leftArrow)
        // docs/design/0012-widescreen-audit.md
        val wide = FpSellLocations(twentyOneNine).leftArrowRegion
        assertTrue(228 >= wide.x && 260 <= wide.right)
        assertEquals(Region(171, 600, 150, 250), wide)
    }

    @Test fun `ultra wide 2560x1080 game area is the 21 9 area without the side borders`() {
        // docs/design/0012-widescreen-audit.md
        val manager = FgoGameAreaManager(Size(2560, 1080)) { Location() }
        assertEquals(Region(20, 0, 2520, 1080), manager.gameArea)
        assertEquals(1440, (manager.scriptDimension as CompareBy.Height).height)
        assertEquals(720, (manager.compareDimension as CompareBy.Height).height)
        // docs/design/0012-widescreen-audit.md
        val scriptToScreen = manager.gameArea.height / 1440.0
        assertEquals(3360, (manager.gameArea.width / scriptToScreen).toInt())
        assertTrue(Size(3360, 1440).isWide())
        // docs/design/0012-widescreen-audit.md
        assertEquals(Region(16, 0, 1930, 827), FgoGameAreaManager(Size(1962, 827)) { Location() }.gameArea)
        assertEquals(Region(0, 0, 1680, 720), FgoGameAreaManager(Size(1680, 720)) { Location() }.gameArea)
        assertEquals(Region(0, 0, 1920, 1080), FgoGameAreaManager(Size(1920, 1080)) { Location() }.gameArea)
    }

    @Test fun `quest item party heading and weekly header buttons follow the right and left inset`() {
        assertEquals(Region(10, 30, 380, 140), WeeklyRouteLocations(sixteenNine).topLeftButton)
        assertEquals(Region(181, 30, 380, 140), WeeklyRouteLocations(twentyOneNine).topLeftButton)
        assertEquals(Region(1230, 250, 330, 1100), WeeklyRouteLocations(sixteenNine).panelColumn)
        assertEquals(Region(1859, 250, 330, 1100), WeeklyRouteLocations(twentyOneNine).panelColumn)
    }

    @Test fun `quest panel moves in by the inset on wide screens`() {
        val normal = QuestPanelLocations(sixteenNine)
        val wide = QuestPanelLocations(twentyOneNine)
        assertEquals(Region(1230, 270, 330, 220), normal.freeLabel)
        assertEquals(Region(1859, 270, 330, 220), wide.freeLabel)
        assertEquals(wide.apDigits.x - normal.apDigits.x, 3360 - 2560 - WIDE_EDGE_INSET)
        assertEquals(wide.name.x - normal.name.x, 3360 - 2560 - WIDE_EDGE_INSET)
    }

    @Test fun `map no-tap zones grow by the inset on the wide side only`() {
        assertTrue(MapView.isTappable(240.0, 40.0, 1280, 720))
        assertFalse(MapView.isTappable(100.0, 40.0, 1280, 720))
        // docs/design/0012-widescreen-audit.md
        assertFalse(MapView.isTappable(240.0, 40.0, 1680, 720))
        assertTrue(MapView.isTappable(300.0, 40.0, 1680, 720))
        assertFalse(MapView.isTappable(280.0, 600.0, 1680, 720))
        assertFalse(MapView.isTappable(1365.0, 650.0, 1680, 720))
        assertTrue(MapView.isTappable(1330.0, 560.0, 1680, 720))
        val (from, to) = MapView.dragPath(
            io.github.fate_grand_automata.scripts.weekly.ScreenPoint(2000.0, 0.0),
            1680,
            720,
        )
        assertTrue(from.x >= 372 + WIDE_EDGE_INSET / 2.0 - 0.1 && to.x <= 1680 - 126 - WIDE_EDGE_INSET / 2.0 + 0.1)
    }

    @Test fun `mission popup clear click stays at the horizontal centre and y 100 across screen shapes`() {
        for (transforms in listOf(transforms(2304), sixteenNine, twentyOneNine)) {
            val loc = Locations(transforms, mockk(), mockk(), mockk(), mockk(), mockk(), mockk(), mockk(), mockk())
            assertEquals(Location(transforms.scriptArea.center.x, 100), loc.missionPopupClearClick)
        }
    }

    @Test fun `command spell diamond click uses fixed right-anchored x per layout`() {
        val expectedX = mapOf(
            2560 to 2136,
            2880 to 2456,
            3120 to 2626,
            3200 to 2706,
            3360 to 2866,
        )
        for ((width, x) in expectedX) {
            val loc = MasterLocations(transforms(width), mockk(), mockk(), mockk())
            assertEquals(Location(x, 150), loc.commandSpellClick)
        }
    }
}
