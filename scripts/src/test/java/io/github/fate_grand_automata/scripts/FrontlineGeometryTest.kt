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
    private fun regions(size: Size, server: GameServer = GameServer.Kr): List<Region> {
        val prefs = mockk<IPreferences> { every { gameServer } returns server }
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
        val regular = listOf(139, 290, 457, 608, 774, 925).map { Region(it, 634, 24, 24) }
        val wide = listOf(189, 340, 507, 658, 824, 975).map { Region(it, 613, 24, 24) }
        for (width in listOf(1280, 1366, 1439, 1440, 1441, 1500, 1544, 1600, 1680, 1707)) {
            for (server in listOf(GameServer.Kr, GameServer.Jp.Original)) {
                assertEquals(if (width > 1440) wide else regular, regions(Size(width, 720), server), "width $width")
            }
        }
        assertEquals(regular, regions(Size(3040, 1904)))
        assertEquals(regular, regions(Size(1920, 1200)))
        assertEquals(wide, regions(Size(2560, 1080)))
    }

    @Test
    fun otherServersKeepTheOriginalRightRegion() {
        assertEquals(Region(268, 613, 60, 60), regions(Size(1280, 720), GameServer.Cn)[1])
        assertEquals(Region(322, 592, 60, 60), regions(Size(1544, 720), GameServer.Cn)[1])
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
                    assertTrue(peak.maxLoc.x in 3.0..8.0 && peak.maxLoc.y in 3.0..8.0)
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
