package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.locations.SupportScreenLocations
import io.github.lib_automata.Location
import io.github.lib_automata.Region
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Replays `SupportScreen.refreshAvailable()` (grayscale 720p game area, `refreshRegion`, TM_CCOEFF_NORMED,
 * default similarity 0.8) with the bundled Kr `support_refresh.png`. The En arrow scores only 0.64-0.68 on KR
 * because the KR button has a different frame and label, so KR needs its own template (#771).
 */
class SupportRefreshTemplateReferenceTest {
    private val similarity = 0.8

    private val krSupportFrames =
        (162..216).filter { it in krAuditFrames }.map { "support-score-audit/$it.png" } +
            listOf("Kr/wide-2560/27.webp", "Kr/wide-2560/28.webp")

    // Frames that are not the support screen, or the support screen while the refresh button is cooling down.
    private val negativeFrames = listOf(
        "Kr/fp-sell/22.png", "Kr/fp-sell/23.png", "Kr/fp-sell/15.png", "Kr/fp-sell/38.png",
        "Kr/skill-level/12.png", "Kr/skill-level/10.png", "Kr/skill-level/23.png",
        "Kr/servant-enhancement/servant-enhancement-no-servant.png",
        "Kr/servant-enhancement/servant-enhancement-servant.png",
        "Kr/ce-enhance/07.webp", "Kr/ce-enhance/01.webp", "Kr/ce-enhance/12.webp",
        "Kr/battle/battle-screen.png",
        "Kr/friend-summon/friend_summon_free.png", "Kr/friend-summon/friend_summon_result.png",
        "Kr/weekly-route/25.webp", "Kr/weekly-route/26.webp", "Kr/weekly-route/38.webp",
        "Kr/wide-2560/29.webp", "Kr/wide-2560/31.webp", "Kr/wide-2560/39.webp", "Kr/wide-2560/40.webp",
        // JP cooldown: the button shows a countdown number instead of the arrow.
        "support-score-audit/180.png"
    )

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

    private fun template(path: String): Mat {
        nu.pattern.OpenCV.loadLocally()
        val color = Imgcodecs.imread(RepoFiles.appAsset(path).absolutePath)
        check(!color.empty()) { "cannot read template $path" }
        val gray = Mat()
        Imgproc.cvtColor(color, gray, Imgproc.COLOR_BGR2GRAY)
        return gray
    }

    /**
     * Game area at 720p for frames up to 21:9: wider than 18:9 is full-bleed, otherwise 16:9 centred. Frames wider
     * than 21:9 would first lose their blue side borders in `FgoGameAreaManager`; none of these frames is that wide
     * (the 2560x1080 MuMu captures are committed only as already-trimmed crops).
     */
    private fun gameArea(file: String): Mat {
        val color = Imgcodecs.imread(RepoFiles.referenceImage(file).absolutePath)
        check(!color.empty()) { "cannot read $file" }
        val gray = Mat()
        Imgproc.cvtColor(color, gray, Imgproc.COLOR_BGR2GRAY)
        val scaled = if (gray.rows() == 720) gray else Mat().also {
            Imgproc.resize(gray, it, Size((gray.cols() * 720 / gray.rows()).toDouble(), 720.0), 0.0, 0.0, Imgproc.INTER_AREA)
        }
        if (scaled.cols() * 9 > 720 * 18 || scaled.cols() <= 1280) return scaled
        val x = (scaled.cols() - 1280) / 2
        return scaled.submat(0, 720, x, x + 1280)
    }

    private fun score(file: String, template: Mat): Double {
        val frame = gameArea(file)
        val region = SupportScreenLocations(transforms(frame.cols() * 2)).refreshRegion * 0.5
        val crop = frame.submat(region.y, region.y + region.height, region.x, region.x + region.width)
        val result = Mat()
        Imgproc.matchTemplate(crop, template, result, Imgproc.TM_CCOEFF_NORMED)
        return Core.minMaxLoc(result).maxVal
    }

    @Test
    fun `Kr support_refresh template is 31x26`() {
        val t = template("Kr/support_refresh.png")
        assertEquals(31, t.cols())
        assertEquals(26, t.rows())
    }

    @Test
    fun `Kr template finds the refresh arrow on every KR support frame`() {
        val t = template("Kr/support_refresh.png")
        for (file in krSupportFrames) {
            val s = score(file, t)
            println("SUPPORT_REFRESH positive $file ${"%.4f".format(s)}")
            assertTrue(s >= similarity, "$file expected >= $similarity, got $s")
        }
    }

    @Test
    fun `Kr template stays below the threshold off the support screen and on the cooldown frame`() {
        val t = template("Kr/support_refresh.png")
        for (file in negativeFrames) {
            val s = score(file, t)
            println("SUPPORT_REFRESH negative $file ${"%.4f".format(s)}")
            assertTrue(s < similarity, "$file expected < $similarity, got $s")
        }
    }

    /**
     * The KR cooldown and loading captures (owner's wide 2560x1080 device) are committed only as the 88x83
     * `refreshRegion` crop at 720p, so they are matched directly. A faded arrow while the list loads must not
     * count as available.
     */
    private fun cropScore(file: String, template: Mat): Double {
        val color = Imgcodecs.imread(RepoFiles.referenceImage(file).absolutePath)
        check(!color.empty()) { "cannot read $file" }
        val gray = Mat()
        Imgproc.cvtColor(color, gray, Imgproc.COLOR_BGR2GRAY)
        val result = Mat()
        Imgproc.matchTemplate(gray, template, result, Imgproc.TM_CCOEFF_NORMED)
        return Core.minMaxLoc(result).maxVal
    }

    @Test
    fun `Kr template matches the available button crop but not the cooldown or loading crops`() {
        val t = template("Kr/support_refresh.png")
        val available = cropScore("Kr/support-refresh/available.png", t)
        println("SUPPORT_REFRESH crop available $available")
        assertTrue(available >= similarity, "available expected >= $similarity, got $available")
        for (name in listOf("cooldown-9", "cooldown-worst", "loading-worst")) {
            val s = cropScore("Kr/support-refresh/$name.png", t)
            println("SUPPORT_REFRESH crop $name $s")
            assertTrue(s < similarity, "$name expected < $similarity, got $s")
        }
    }

    private companion object {
        val krAuditFrames = setOf(
            162, 167, 168, 169, 170, 174, 175, 184, 185, 186, 191, 192, 193, 195, 196,
            202, 203, 204, 205, 207, 208, 209, 215, 216
        )
    }
}
