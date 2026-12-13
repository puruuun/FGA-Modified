package io.github.fate_grand_automata.scripts
import io.github.fate_grand_automata.scripts.weekly.MapView
import io.github.fate_grand_automata.scripts.weekly.PlaceholderMap
import io.github.fate_grand_automata.scripts.weekly.VerticalMapDrag
import io.github.fate_grand_automata.scripts.weekly.WarMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

// #91, #78
class WeeklyMapPlanTest {
    private class Case(val width: Int, mapW: Int, val mapH: Int, val spotX: Double, val spotY: Double) {
        val scale = width / mapW.toDouble()
        val range = mapH * scale - 720
        val x = spotX * scale
        fun plan(origin: Double) =
            MapView.planOrigin(x, spotY * scale, (spotY - MapView.ICON_OFFSET_MAP) * scale, origin, range, width, 720)
        fun move(start: Double, target: Double): Double {
            val drag = VerticalMapDrag(target, width, 720)
            var origin = start
            repeat(16) {
                val d = drag.next(origin) ?: return origin
                origin = (origin + d.y).coerceIn(-range, 0.0)
            }
            fail("map movement safety limit")
        }
        fun tap(origin: Double) = assertNotNull(
            MapView.resolveTap(
                x,
                origin + (spotY - MapView.ICON_OFFSET_MAP) * scale,
                x,
                origin + spotY * scale,
                width,
                720,
            ),
        )
    }

    // docs/qa/1.7.0-beta.6-validation.md
    private val fuyuki = Case(1680, 1920, 1240, 1618.0, 766.0)

    // docs/qa/1.7.0-beta.6-validation.md
    private val okeanos = Case(1707, 1920, 1240, 701.0, 1007.0)

    @Test fun `Fuyuki X-E plans on the spot point and gets the beta 4 target`() {
        val plan = assertNotNull(fuyuki.plan(0.0))
        assertEquals("spot", plan.plan)
        assertEquals(MapView.targetOrigin(fuyuki.x, 766.0 * fuyuki.scale, 0.0, fuyuki.range, 1680, 720), plan.target)
        assertEquals(-310.25, plan.target, 0.01)
        val iconOnly = MapView.targetOrigin(
            fuyuki.x,
            (766.0 - MapView.ICON_OFFSET_MAP) * fuyuki.scale,
            0.0,
            fuyuki.range,
            1680,
            720,
        )
        assertNotEquals(plan.target, iconOnly)
        for (start in listOf(0.0, -25.0)) assertEquals(plan.target, fuyuki.plan(start)?.target)
    }

    @Test fun `Okeanos 10352 from a mid-map start plans with the icon and reaches the bottom end`() {
        val start = -300.0
        assertNull(
            MapView.targetOrigin(okeanos.x, okeanos.spotY * okeanos.scale, start, okeanos.range, 1707, 720),
            "the spot can never leave the bubbles",
        )
        val plan = assertNotNull(okeanos.plan(start))
        assertEquals("icon", plan.plan)
        assertEquals(-okeanos.range, plan.target, 1.0)
        val end = okeanos.move(start, plan.target)
        assertEquals(-okeanos.range, end, 2.0)
        val choice = okeanos.tap(end)
        assertEquals("icon", choice.kind)
        assertTrue(choice.point.y < 507, "above the bubbles: ${choice.point.y}")
    }

    @Test fun `Okeanos 10352 starting at the bottom end taps the icon`() {
        val start = -okeanos.range
        val plan = assertNotNull(okeanos.plan(start))
        assertEquals("icon", plan.plan)
        assertNull(VerticalMapDrag(plan.target, 1707, 720).next(start), "already there: no drag")
        val choice = okeanos.tap(start)
        assertEquals("icon", choice.kind)
        assertTrue(MapView.isTappable(choice.point.x, choice.point.y, 1707, 720))
    }

    @Test fun `placeholder maps search the spot point first and the icon only when it finds nothing`() {
        val shin = WarMap(303, "", 2048, 1440)
        val geometry = assertNotNull(PlaceholderMap.geometry(shin, 1280, 720))
        assertEquals("spot", assertNotNull(geometry.target(736.0, 341.0)).plan)
    }
}
