package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.modules.FaceCardGrouping
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// #1058, scripts/src/main/java/io/github/fate_grand_automata/scripts/locations/AttackScreenLocations.kt
class SupportTagTemplateReferenceTest {
    private val cardX = mapOf("A" to -985, "B" to -470, "C" to 41, "D" to 554, "E" to 1068)

    private fun gray(path: java.io.File): Mat {
        val mat = Imgcodecs.imread(path.absolutePath, Imgcodecs.IMREAD_GRAYSCALE)
        check(!mat.empty()) { "cannot read $path" }
        return mat
    }

    private fun tagScores(frame: Mat, template: Mat): Map<String, Double> {
        val center = frame.cols() / 2.0
        return cardX.mapValues { (_, x) ->
            val left = (center + (x - 50) / 2.0).roundToInt()
            val roi = Rect(left, 345, 125, 130)
            val crop = frame.submat(roi)
            val result = Mat()
            try {
                Imgproc.matchTemplate(crop, template, result, Imgproc.TM_CCOEFF_NORMED)
                org.opencv.core.Core.minMaxLoc(result).maxVal
            } finally {
                result.release()
                crop.release()
            }
        }
    }

    private fun scoresOf(relative: String, width: Int): Map<String, Double> {
        nu.pattern.OpenCV.loadLocally()
        val template = gray(RepoFiles.appAsset("En/support.png"))
        val frame = gray(RepoFiles.referenceImage(relative))
        try {
            assertEquals(width, frame.cols(), "$relative width")
            assertEquals(720, frame.rows(), "$relative height")
            return tagScores(frame, template).also { println("SUPPORT_TAG $relative $it") }
        } finally {
            frame.release()
            template.release()
        }
    }

    @Test
    fun `the SUPPORT tag is found on tagged cards and not on untagged cards of the buffed screenshot`() {
        val scores = scoresOf("En/battle/battle-card-selection-buffed-support.webp", 1584)
        for (card in listOf("A", "D")) {
            assertTrue(scores.getValue(card) >= FaceCardGrouping.SUPPORT_TAG_SIMILARITY, "card $card ${scores[card]}")
        }
        for (card in listOf("B", "C", "E")) {
            assertTrue(scores.getValue(card) < FaceCardGrouping.SUPPORT_TAG_SIMILARITY, "card $card ${scores[card]}")
        }
    }

    @Test
    fun `the SUPPORT tag is found on all five cards when maximum buffs cover its plus sign`() {
        val scores = scoresOf("Jp/battle/battle-card-selection-max-buffed-support.webp", 1280)
        for (card in cardX.keys) {
            assertTrue(scores.getValue(card) >= FaceCardGrouping.SUPPORT_TAG_SIMILARITY, "card $card ${scores[card]}")
        }
    }
}
