package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.LotteryLocations
import io.github.fate_grand_automata.scripts.locations.ScriptAreaTransforms
import io.github.fate_grand_automata.scripts.locations.SupportScreenLocations
import io.github.fate_grand_automata.scripts.modules.Support
import io.github.fate_grand_automata.scripts.supportSelection.SupportBoundsFinder
import io.github.lib_automata.Match
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ServerTemplateReferenceTest {
    private fun frame(file: String, server: GameServer, check: (Mat, ScriptAreaTransforms) -> Unit) {
        nu.pattern.OpenCV.loadLocally()
        val color = Imgcodecs.imread(RepoFiles.referenceImage(file).absolutePath)
        val gray = Mat()
        try {
            assertEquals(720, color.rows())
            Imgproc.cvtColor(color, gray, Imgproc.COLOR_BGR2GRAY)
            val transforms = ScriptAreaTransforms(
                mockk { every { gameServer } returns server },
                mockk { every { scriptToScreen } returns 0.5 },
                mockk { every { gameArea } returns Region(0, 0, gray.cols(), gray.rows()) },
                mockk { every { canLongSwipe } returns false },
            )
            check(gray, transforms)
        } finally {
            gray.release()
            color.release()
        }
    }

    private fun Mat.best(search: Region, file: String): Match {
        val area = search * 0.5
        val crop = submat(area.y, area.y + area.height, area.x, area.x + area.width)
        val template = Imgcodecs.imread(RepoFiles.appAsset(file).absolutePath, Imgcodecs.IMREAD_GRAYSCALE)
        val scores = Mat()
        try {
            Imgproc.matchTemplate(crop, template, scores, Imgproc.TM_CCOEFF_NORMED)
            val peak = Core.minMaxLoc(scores)
            val bounds = Region(
                area.x + peak.maxLoc.x.toInt(),
                area.y + peak.maxLoc.y.toInt(),
                template.cols(),
                template.rows(),
            )
            return Match(bounds * 2.0, peak.maxVal)
        } finally {
            scores.release()
            template.release()
            crop.release()
        }
    }

    @Test
    fun `KR Grand support marker places both built-in CEs inside their slots`() {
        frame("Kr/support/support-grand-16x9.png", GameServer.Kr) { gray, transforms ->
            val loc = SupportScreenLocations(transforms)
            val marker = gray.best(loc.confirmSetupButtonRegion.copy(height = 720), "Kr/support_region_tool.png")
            assertTrue(marker.score >= Support.SUPPORT_REGION_TOOL_SIMILARITY)
            val api = mockk<IFgoAutomataApi>(relaxed = true)
            every { api.locations.support } returns loc
            every {
                with(api) { loc.confirmSetupButtonRegion.findAll(any(), Support.SUPPORT_REGION_TOOL_SIMILARITY) }
            } returns
                listOf(marker)
            val row = SupportBoundsFinder(api).all().single().region
            val search = row.clip(loc.grandCeListRegion)
            for ((file, slot) in listOf("Black Grail" to loc.grandCeRegion1, "Chaldea Teatime" to loc.grandCeRegion3)) {
                val ce = gray.best(search, "Support/ce/$file.png")
                assertTrue(ce.score >= 0.8, "$file $ce")
                assertTrue(ce.region in slot.copy(y = search.y + slot.y), "$file $ce $row $slot")
            }
        }
    }

    @Test
    fun `EN full present box matches the lottery warning only`() {
        for ((file, expected) in listOf(
            "lottery/lottery-present-box-full.png" to true,
            "gift-box/gift-box-gold-embers.png" to false,
        )) {
            frame("En/$file", GameServer.En.Original) { gray, transforms ->
                val match = gray.best(LotteryLocations(transforms).fullPresentBoxRegion, "En/StopGifts.png")
                assertEquals(expected, match.score >= 0.8, "$file $match")
            }
        }
    }
}
