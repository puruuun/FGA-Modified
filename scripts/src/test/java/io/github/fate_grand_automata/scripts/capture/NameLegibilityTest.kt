package io.github.fate_grand_automata.scripts.capture

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NameLegibilityTest {
    private val white = 0xFFFFFFFF.toInt()
    private val nearBlack = 0xFF121212.toInt()

    private fun assertSameHue(a: Int, b: Int) {
        val d = abs(NameLegibility.hue(a) - NameLegibility.hue(b))
        assertTrue(minOf(d, 360 - d) < 3.0, "hue ${NameLegibility.hue(a)} vs ${NameLegibility.hue(b)}")
    }

    @Test fun lightColourOnLightBackgroundGoesDarkerToThreeToOne() {
        val pale = 0xFFFFFF99.toInt()
        val out = NameLegibility.readable(pale, white)
        assertTrue(NameLegibility.contrast(out, white) >= 3.0)
        assertTrue(NameLegibility.contrast(pale, white) < 3.0)
        assertSameHue(pale, out)
        assertTrue((out shr 16 and 0xFF) < (pale shr 16 and 0xFF))
    }

    @Test fun darkColourOnDarkBackgroundGoesLighterToThreeToOne() {
        val navy = 0xFF000080.toInt()
        val out = NameLegibility.readable(navy, nearBlack)
        assertTrue(NameLegibility.contrast(out, nearBlack) >= 3.0)
        assertTrue(NameLegibility.contrast(navy, nearBlack) < 3.0)
        assertSameHue(navy, out)
        assertTrue((out and 0xFF) > (navy and 0xFF))
    }

    @Test fun colourAlreadyReadableIsUnchanged() {
        val pink = 0xFFCC0000.toInt()
        assertTrue(NameLegibility.contrast(pink, white) >= 3.0)
        assertEquals(pink, NameLegibility.readable(pink, white))
    }

    @Test fun alphaIsKept() {
        val out = NameLegibility.readable(0xFFFFFF99.toInt(), white)
        assertEquals(0xFF, out ushr 24)
    }

    @Test fun contrastOfBlackOnWhiteIsTwentyOne() =
        assertEquals(21.0, NameLegibility.contrast(0xFF000000.toInt(), white), 0.001)
}
