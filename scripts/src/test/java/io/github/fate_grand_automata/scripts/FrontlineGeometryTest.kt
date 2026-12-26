package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.BattleScreenLocations
import io.github.fate_grand_automata.scripts.locations.ScriptAreaTransforms
import io.github.fate_grand_automata.scripts.models.FieldSlot
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.lib_automata.Location
import io.github.lib_automata.RealScale
import io.github.lib_automata.RealTransformer
import io.github.lib_automata.Region
import io.github.lib_automata.Size
import io.mockk.every
import io.mockk.mockk
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FrontlineGeometryTest {
    private val prefs = mockk<IPreferences> { every { gameServer } returns GameServer.Kr }

    private fun regions(size: Size): List<Region> {
        val area = FgoGameAreaManager(size) { Location(11, 17) }
        val scale = RealScale(area)
        val transform = RealTransformer(area, scale)
        val script = ScriptAreaTransforms(prefs, scale, area, mockk(relaxed = true))
        val locations = BattleScreenLocations(script, mockk(relaxed = true))
        return FieldSlot.list.flatMap {
            listOf(
                transform.toImage(locations.servantHpLeft(it)),
                transform.toImage(locations.servantPresentRegion(it)),
            )
        }
    }

    @Test
    fun regionsFollowBattleLayoutWithoutOverlapsOrWindowOffsets() {
        val regular = listOf(
            Region(139, 634, 24, 24),
            Region(268, 613, 60, 60),
            Region(457, 634, 24, 24),
            Region(586, 613, 60, 60),
            Region(774, 634, 24, 24),
            Region(903, 613, 60, 60),
        )
        val wide = listOf(
            Region(189, 613, 24, 24),
            Region(322, 592, 60, 60),
            Region(507, 613, 24, 24),
            Region(640, 592, 60, 60),
            Region(824, 613, 24, 24),
            Region(957, 592, 60, 60),
        )
        for (width in listOf(1280, 1366, 1439, 1440, 1441, 1500, 1544, 1600, 1680, 1707)) {
            assertEquals(if (width > 1440) wide else regular, regions(Size(width, 720)), "width $width")
        }
        assertEquals(regular, regions(Size(3040, 1904)))
        assertEquals(regular, regions(Size(1920, 1200)))
        assertEquals(wide, regions(Size(2560, 1080)))
    }

    @Test
    fun bothEndsMatchTheThreeKoreanHpBars() {
        nu.pattern.OpenCV.loadLocally()
        val raw = Imgcodecs.imread(RepoFiles.referenceImage("Kr/battle/battle-screen.png").absolutePath)
        val gray = Mat()
        try {
            Imgproc.cvtColor(raw, gray, Imgproc.COLOR_BGR2GRAY)
            val boxes = regions(Size(gray.cols(), gray.rows()))
            for ((i, region) in boxes.withIndex()) {
                val left = i % 2 == 0
                val image = if (left) Images.ServantHpLeft else Images.ServantExist
                val asset = RepoFiles.appAsset("En/" + image.path)
                val template = Imgcodecs.imread(asset.absolutePath, Imgcodecs.IMREAD_GRAYSCALE)
                val window = gray.submat(Rect(region.x, region.y, region.width, region.height))
                val scores = Mat()
                try {
                    assertEquals(13, template.cols())
                    assertEquals(14, template.rows())
                    Imgproc.matchTemplate(window, template, scores, Imgproc.TM_CCOEFF_NORMED)
                    val peak = Core.minMaxLoc(scores)
                    assertTrue(peak.maxVal >= 0.70, "$region ${peak.maxVal}")
                    val center = if (left) 3.0..8.0 else 21.0..26.0
                    assertTrue(peak.maxLoc.x in center && peak.maxLoc.y in center)
                } finally {
                    scores.release()
                    window.release()
                    template.release()
                }
            }
        } finally {
            gray.release()
            raw.release()
        }
    }
}
