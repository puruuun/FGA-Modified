package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.entrypoints.AutoGiftBox
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.lib_automata.Location
import kotlin.test.Test

/**
 * The gift box count engine refuses a crop that is not the size listed in
 * native/fga-sensing/src/readers/gift_count/crop-size.txt (its Rust test reads the same file), so the region
 * [AutoGiftBox.countRegion] cuts must be that size of its server at 720p, wherever the check box matched.
 */
class GiftCountCropSizeTest {
    private fun table(): Map<String, List<Int>> = RepoFiles.giftCropSize.readLines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .associate { line -> line.trim().split(' ').let { it[0] to it.drop(1).map(String::toInt) } }

    @Test fun `the table lists KR and JP with a one pixel slack`() {
        assertThat(table().keys).isEqualTo(setOf("kr", "jp", "slack"))
        assertThat(table().getValue("slack")).isEqualTo(listOf(1))
    }

    @Test fun `the region is the table's size of its server at 720p`() {
        val table = table()
        for ((server, name) in listOf(GameServer.Kr to "kr", GameServer.Jp.Original to "jp")) {
            for (location in listOf(Location(1640, 500), Location(1700, 1100), Location(1627, 350))) {
                val region = AutoGiftBox.countRegion(server, location)
                assertThat(listOf(region.width / 2, region.height / 2), "$server at $location").isEqualTo(table.getValue(name))
            }
        }
    }

    @Test fun `the region keeps the offsets the Tesseract read has always used`() {
        val check = Location(1700, 600)
        assertThat(AutoGiftBox.countRegion(GameServer.Jp.Original, check).let { listOf(it.x, it.y) }).isEqualTo(listOf(700, 485))
        assertThat(AutoGiftBox.countRegion(GameServer.Kr, check).let { listOf(it.x, it.y) }).isEqualTo(listOf(690, 485))
    }
}
