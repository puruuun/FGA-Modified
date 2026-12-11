package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.locations.SupportNpLayout
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelReader
import io.github.lib_automata.Region
import io.github.lib_automata.Size
import kotlin.test.Test
import kotlin.test.assertTrue

// native/fga-sensing/src/readers/np_level/crop-size.txt
class SupportNpLevelCropSizeTest {
    private fun bounds(): Map<String, Int> = RepoFiles.npCropSize.readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .associate { line -> line.trim().split(' ').let { it[0] to it[1].toInt() } }

    private val templates = listOf(Size(31, 24), Size(38, 25))

    private fun matches(): List<Pair<Size, Int>> = templates.flatMap { template ->
        val fast = listOf(template to SupportNpLayout.DIGIT_WIDTH)
        val squeezed = SupportNpLevelReader.squeezeWidths(template.width).map { width ->
            Size(width, template.height) to SupportNpLevelReader.squeezedDigitWidth(template.width, width)
        }
        val uniform = SupportNpLevelReader.RECOVERY_PREFIX_SCALES.map { (template * it) to SupportNpLayout.DIGIT_WIDTH }
        fast + squeezed + uniform
    }

    @Test
    fun `the shared table holds the four bounds`() {
        assertThat(bounds().keys).isEqualTo(setOf("min_width", "max_width", "min_height", "max_height"))
    }

    @Test
    fun `every suffix the reader can cut lies inside the engine's crop sizes`() {
        val b = bounds()
        for ((match, digitWidth) in matches()) {
            val suffix = SupportNpLayout.suffixRegion(Region(0, 0, match.width * 2, match.height * 2), digitWidth)
            val widths = listOf(suffix.width / 2 - 1, (suffix.width + 1) / 2)
            val heights = listOf(suffix.height / 2 - 1, (suffix.height + 1) / 2)
            for (w in widths) {
                assertTrue(
                    w in b["min_width"]!!..b["max_width"]!!,
                    "width $w after $match, digit $digitWidth",
                )
            }
            for (h in heights) assertTrue(h in b["min_height"]!!..b["max_height"]!!, "height $h after $match")
        }
    }

    @Test
    fun `the bounds are no wider than one pixel past what the reader cuts`() {
        val b = bounds()
        val sizes = matches().map { (match, digitWidth) ->
            SupportNpLayout.suffixRegion(Region(0, 0, match.width * 2, match.height * 2), digitWidth).let {
                Size(it.width / 2, it.height / 2)
            }
        }
        assertThat(b["min_width"]).isEqualTo(sizes.minOf { it.width } - 1)
        assertThat(b["max_width"]).isEqualTo(sizes.maxOf { it.width } + 1)
        assertThat(b["min_height"]).isEqualTo(sizes.minOf { it.height } - 1)
        assertThat(b["max_height"]).isEqualTo(sizes.maxOf { it.height } + 1)
    }
}
