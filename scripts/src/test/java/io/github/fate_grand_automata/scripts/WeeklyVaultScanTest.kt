package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.locations.WeeklyVaultAnchor
import io.github.fate_grand_automata.scripts.modules.VaultColor
import io.github.fate_grand_automata.scripts.modules.VaultPanel
import io.github.fate_grand_automata.scripts.modules.WeeklyVaultPolicy
import io.github.fate_grand_automata.scripts.weekly.ListMotion
import io.github.fate_grand_automata.scripts.weekly.ListScanFrame
import io.github.fate_grand_automata.scripts.weekly.ListScrollbar
import io.github.fate_grand_automata.scripts.weekly.ListSearchDirection
import io.github.fate_grand_automata.scripts.weekly.ListSignature
import io.github.fate_grand_automata.scripts.weekly.WeeklyListScan
import io.github.lib_automata.Location
import io.github.lib_automata.Region
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeeklyVaultScanTest {
    private val down = ListSearchDirection.Down
    private val up = ListSearchDirection.Up
    private var serial = 0
    private fun sig(same: Int? = null): ListSignature {
        val id = same ?: serial++
        val random = Random(id)
        return ListSignature(8, 8, ByteArray(64) { random.nextInt(256).toByte() })
    }
    private fun frame(
        top: Boolean = false,
        bottom: Boolean = false,
        match: String? = null,
        valid: Boolean = true,
        signature: ListSignature? = sig(),
    ) = ListScanFrame(valid, match, ListScrollbar.State(top, bottom), signature)

    private fun scan(
        frames: List<ListScanFrame<String>>,
        directions: MutableList<ListSearchDirection> = mutableListOf(),
    ): WeeklyListScan.ToEnd<String> {
        var i = 0
        return WeeklyListScan.runToEnd(
            { frames[minOf(i++, frames.lastIndex)] },
            { d, _ ->
                directions += d
                check(directions.size < 500) { "runaway scan" }
            },
        )
    }

    @Test fun `the vault scan goes past fourteen scrolls and finds the vault at scroll twenty`() {
        val frames = listOf(frame(top = true)) + List(19) { frame() } + frame(match = "Beginner")
        val directions = mutableListOf<ListSearchDirection>()
        val result = scan(frames, directions)
        assertEquals("Beginner", result.match)
        assertEquals(WeeklyListScan.EndReason.Found, result.end)
        assertEquals(20, result.downScrolls)
        assertEquals(List(20) { down }, directions)
    }

    @Test fun `the vault scan without a vault ends at the scrollbar bottom as not found`() {
        val frames = listOf(frame(top = true)) + List(30) { frame() } + frame(bottom = true)
        val result = scan(frames)
        assertNull(result.match)
        assertEquals(WeeklyListScan.EndReason.ScrollbarBottom, result.end)
        assertEquals(31, result.downScrolls)
        assertTrue(result.scrollbar.bottom)
    }

    @Test fun `a list that stops moving ends the scan once the second scroll in a row changed nothing`() {
        val rest = sig(same = 1000)
        val frames = listOf(frame(top = true)) + List(5) { frame() } + List(3) { frame(signature = rest) }
        val result = scan(frames)
        assertNull(result.match)
        assertEquals(WeeklyListScan.EndReason.UnmovedList, result.end)
        assertEquals(8, result.downScrolls)
    }

    @Test fun `one dropped swipe is no end and the count of unmoved scrolls starts again`() {
        val a = sig(same = 2000)
        val frames = listOf(frame(top = true, signature = a), frame(signature = a), frame(), frame(match = "Beginner"))
        val result = scan(frames)
        assertEquals(WeeklyListScan.EndReason.Found, result.end)
        assertEquals(3, result.downScrolls)
    }

    @Test fun `missing signatures never claim an end`() {
        val frames = listOf(frame(top = true, signature = null)) + List(40) { frame(signature = null) } + frame(
            bottom = true,
            signature = null,
        )
        assertEquals(WeeklyListScan.EndReason.ScrollbarBottom, scan(frames).end)
    }

    @Test fun `the scan ends when the frame leaves the list`() {
        val result = scan(listOf(frame(top = true), frame(), frame(valid = false), frame(match = "never")))
        assertNull(result.match)
        assertEquals(WeeklyListScan.EndReason.LeftList, result.end)
        assertEquals(2, result.downScrolls)
        assertEquals(WeeklyListScan.EndReason.LeftList, scan(listOf(frame(valid = false))).end)
    }

    @Test fun `a stop thrown by the scroll reaches the caller`() {
        class Stop : RuntimeException()
        assertFailsWith<Stop> { WeeklyListScan.runToEnd({ frame(top = true) }, { _, _ -> throw Stop() }) }
    }

    @Test fun `a first frame that is not at the top goes up first and accepts nothing seen on the way`() {
        val directions = mutableListOf<ListSearchDirection>()
        val frames = listOf(frame(match = "Advanced"), frame(top = true), frame(match = "Beginner"))
        val result = scan(frames, directions)
        assertEquals("Beginner", result.match)
        assertEquals(1, result.upScrolls)
        assertEquals(listOf(up, down), directions)
    }

    @Test fun `a first frame at the top is read without any scroll`() {
        val result = scan(listOf(frame(top = true, match = "Beginner")), mutableListOf())
        assertEquals("Beginner", result.match)
        assertEquals(0, result.upScrolls + result.downScrolls)
    }

    @Test fun `a match seen while going up is not taken`() {
        val directions = mutableListOf<ListSearchDirection>()
        val frames = listOf(frame(), frame(match = "Advanced"), frame(top = true), frame(match = "Beginner"))
        val result = scan(frames, directions)
        assertEquals("Beginner", result.match)
        assertEquals(listOf(up, up, down), directions)
    }

    @Test fun `two unmoved scrolls up in the middle of the list do not confirm the top and nothing is accepted`() {
        val rest = sig(same = 3000)
        val directions = mutableListOf<ListSearchDirection>()
        val frames = listOf(
            frame(),
            frame(signature = rest),
            frame(signature = rest),
            frame(signature = rest, match = "Advanced"),
            frame(match = "Beginner"),
        )
        val result = scan(frames, directions)
        assertNull(result.match)
        assertEquals(WeeklyListScan.EndReason.TopNotConfirmed, result.end)
        assertEquals(listOf(up, up, up), directions)
        assertEquals(3, result.upScrolls)
        assertEquals(0, result.downScrolls)
    }

    @Test fun `an unmoved list going up that shows the top template is confirmed`() {
        val rest = sig(same = 3100)
        val frames = listOf(
            frame(),
            frame(signature = rest),
            frame(signature = rest),
            frame(signature = rest, top = true, match = "Beginner"),
        )
        assertEquals("Beginner", scan(frames).match)
    }

    @Test fun `the other scans keep the fourteen scroll cap`() {
        var scrolls = 0
        assertNull(
            WeeklyListScan.run(
                14,
                { ListScanFrame(true, null as String?, ListScrollbar.State(false, false), sig()) },
                { _, _ -> scrolls++ },
            ),
        )
        assertEquals(28, scrolls)
    }

    private fun panel(y: Int, yellow: Boolean = true) = VaultPanel(
        WeeklyVaultAnchor(Location(2194, y)),
        VaultColor(if (yellow) 43.5 else 6.0, 0.9),
        null,
        emptyList(),
        null,
        yellow,
    )

    @Test fun `five yellow vault panels give the topmost whatever the order of the read`() {
        val beginner = panel(330)
        val five = listOf(beginner, panel(704), panel(1080), panel(1454), panel(1828))
        assertEquals(beginner.anchor, WeeklyVaultPolicy.topmostAccepted(five)!!.anchor)
        assertEquals(beginner.anchor, WeeklyVaultPolicy.topmostAccepted(five.shuffled(Random(7)))!!.anchor)
        assertEquals(beginner.anchor, WeeklyVaultPolicy.topmostAccepted(five.reversed())!!.anchor)
        assertNull(WeeklyVaultPolicy.topmostAccepted(five.map { it.copy(accepted = false) }))
        assertEquals(
            beginner.anchor,
            WeeklyVaultPolicy.topmostAccepted(
                listOf(panel(100, yellow = false).copy(accepted = false)) + five,
            )!!.anchor,
        )
    }

    // docs/qa/weekly-vault-scan.md
    private fun firstAcceptedIndex(step: Int, y0: Int, events: Int): Int? {
        val screen = Region(0, 0, 3413, 1440)
        val pitch = 374
        val beginner = events
        val last = events + 4
        val maxOffset = y0 + pitch * last - 1250
        var offset = 0
        while (true) {
            val visible = (0..last).filter { k ->
                val y = y0 + pitch * k - offset
                y >= 200 && y + 24 <= 1340 && WeeklyVaultAnchor(Location(2194, y)).fits(screen)
            }
            val accepted = visible.filter { it >= beginner }
            if (accepted.isNotEmpty()) return accepted.first()
            if (offset >= maxOffset) return null
            offset = minOf(offset + step, maxOffset)
        }
    }

    @Test fun `no step up to the visible list height can skip Beginner and the first accepted panel is Beginner`() {
        for (events in listOf(0, 1, 5, 40)) {
            for (y0 in 200..573 step 7) {
                for (step in 100..1000 step 10) {
                    val first = firstAcceptedIndex(step, y0, events)
                    assertEquals(events, first, "events=$events y0=$y0 step=$step")
                }
            }
        }
        // docs/qa/weekly-vault-scan.md
        assertTrue((200..573 step 7).any { y0 -> (1200..1400 step 10).any { firstAcceptedIndex(it, y0, 40) != 40 } })
    }

    private fun listFrame(name: String): Array<ByteArray> {
        nu.pattern.OpenCV.loadLocally()
        val mat = org.opencv.imgcodecs.Imgcodecs.imread(
            File(RepoFiles.referenceImage("Kr/weekly-vault/$name.webp").path).absolutePath,
            org.opencv.imgcodecs.Imgcodecs.IMREAD_GRAYSCALE,
        )
        check(!mat.empty())
        val rows = 100 until 670
        return Array(rows.count()) { r ->
            ByteArray(585) { c -> mat.get(rows.first + r, mat.cols() - 645 + c)[0].toInt().toByte() }
        }
    }
    private fun signature(rows: List<ByteArray>) = ListSignature(
        rows[0].size,
        rows.size,
        ByteArray(rows.size * rows[0].size).also { out -> rows.forEachIndexed { i, r -> r.copyInto(out, i * r.size) } },
    )

    @Test fun `identical or jittered captures are unmoved and a list shifted by a scroll is not`() {
        for (name in listOf("01", "09", "10", "11", "12", "13", "14")) {
            val rows = listFrame(name)
            val a = signature(rows.toList())
            assertTrue(ListMotion.unmoved(a, signature(rows.toList())), name)
            val random = Random(5)
            val jittered = rows.map { r ->
                ByteArray(r.size) { i -> (((r[i].toInt() and 255) + random.nextInt(-3, 4)).coerceIn(0, 255)).toByte() }
            }
            assertTrue(ListMotion.unmoved(a, signature(jittered)), name)
            for (shift in listOf(1, 2, 4, 40, 290)) {
                val moved = signature(rows.toList().drop(shift))
                val before = signature(rows.toList().dropLast(shift))
                assertFalse(ListMotion.unmoved(before, moved), "$name shift=$shift")
                assertTrue(ListMotion.changedShare(before, moved)!! >= 0.05, "$name shift=$shift")
            }
        }
    }

    @Test fun `different or missing signatures never count as unmoved`() {
        val a = ListSignature(4, 4, ByteArray(16))
        assertFalse(ListMotion.unmoved(a, ListSignature(4, 2, ByteArray(8))))
        assertFalse(ListMotion.unmoved(a, null))
        assertFalse(ListMotion.unmoved(null, a))
        assertFalse(ListMotion.unmoved(a, ListSignature(4, 4, ByteArray(15))))
    }
}
