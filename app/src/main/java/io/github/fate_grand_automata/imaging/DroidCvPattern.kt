package io.github.fate_grand_automata.imaging

import android.graphics.Bitmap
import androidx.core.graphics.createBitmap
import io.github.lib_automata.Match
import io.github.lib_automata.MeanColor
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.Size
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import timber.log.Timber
import java.io.InputStream
import java.io.OutputStream
import kotlin.math.roundToInt
import org.opencv.core.Size as CvSize

class DroidCvPattern(
    private var mat: Mat = Mat(),
    private val ownsMat: Boolean = true,
    override var tag: String = "",
    private val mask: Mat? = null,
) : Pattern {
    private class MaskedMats(val mat: Mat, val mask: Mat?)

    private companion object {
        fun makeMat(stream: InputStream, isColor: Boolean): Mat {
            val byteArray = stream.readBytes()

            return MatOfByte(*byteArray).use {
                Imgcodecs.imdecode(
                    it,
                    if (isColor) Imgcodecs.IMREAD_COLOR else Imgcodecs.IMREAD_GRAYSCALE,
                )
            }
        }

        fun makeMaskedMats(stream: InputStream, isColor: Boolean, filePath: String): MaskedMats {
            val byteArray = stream.readBytes()
            val rgba = MatOfByte(*byteArray).use {
                Imgcodecs.imdecode(it, Imgcodecs.IMREAD_UNCHANGED)
            }
            val colorMat = Mat()
            val alpha = Mat()
            val mask = Mat()
            try {
                if (rgba.channels() != 4) {
                    error("$filePath must have an alpha channel")
                }
                Imgproc.cvtColor(
                    rgba,
                    colorMat,
                    if (isColor) Imgproc.COLOR_BGRA2BGR else Imgproc.COLOR_BGRA2GRAY,
                )
                Core.extractChannel(rgba, alpha, 3)
                Core.compare(alpha, Scalar(0.0), mask, Core.CMP_GT)
                return MaskedMats(colorMat, mask)
            } catch (t: Throwable) {
                colorMat.release()
                mask.release()
                throw t
            } finally {
                alpha.release()
                rgba.release()
            }
        }
    }

    private constructor(mats: MaskedMats, tag: String) : this(mats.mat, tag = tag, mask = mats.mask)

    constructor(stream: InputStream, isColor: Boolean, tag: String = "") : this(makeMat(stream, isColor), tag = tag)

    constructor(
        stream: InputStream,
        isColor: Boolean,
        tag: String = "",
        masked: Boolean,
    ) : this(
        if (masked) makeMaskedMats(stream, isColor, tag) else MaskedMats(makeMat(stream, isColor), null),
        tag = tag,
    )

    override fun toString() = tag.ifBlank { super.toString() }

    override fun close() {
        if (ownsMat) {
            mat.release()
        }
        mask?.release()
    }

    /**
     * Shrinks with INTER_AREA, which the templates' similarity thresholds are tuned for. Enlarges
     * with INTER_CUBIC, since INTER_AREA enlarges blockily and that breaks OCR of upscaled text.
     */
    private fun resize(source: Mat, target: Mat, size: Size) {
        val isEnlarging = size.width > source.width()
        val interpolation = if (isEnlarging) Imgproc.INTER_CUBIC else Imgproc.INTER_AREA

        Imgproc.resize(
            source,
            target,
            CvSize(size.width.toDouble(), size.height.toDouble()),
            0.0,
            0.0,
            interpolation,
        )
    }

    override fun resize(size: Size): Pattern {
        check(mask == null) { "masked template: resize not supported" }
        val resizedMat = Mat().apply { resize(mat, this, size) }

        return DroidCvPattern(resizedMat, tag = tag)
    }

    override fun resize(target: Pattern, size: Size) {
        check(mask == null && (target as? DroidCvPattern)?.mask == null) { "masked template: resize not supported" }
        if (target is DroidCvPattern) {
            resize(mat, target.mat, size)
        }

        target.tag = tag
    }

    private fun sanitizeMaskedResult(result: Mat) {
        val ok = Mat()
        val bad = Mat()
        try {
            // NaN, ±Inf and |value| > 1.01 (outside normal float32 correlation bounds) map to 0.
            Core.inRange(result, Scalar(-1.01), Scalar(1.01), ok)
            Core.bitwise_not(ok, bad)
            result.setTo(Scalar(0.0), bad)
        } finally {
            bad.release()
            ok.release()
        }
    }

    private fun match(template: Pattern): Mat? {
        if (template is DroidCvPattern) {
            if (template.width <= width && template.height <= height) {
                val result = Mat()
                val templateMask = template.mask
                if (templateMask != null) {
                    Imgproc.matchTemplate(
                        mat,
                        template.mat,
                        result,
                        Imgproc.TM_CCOEFF_NORMED,
                        templateMask,
                    )
                    sanitizeMaskedResult(result)
                } else {
                    Imgproc.matchTemplate(
                        mat,
                        template.mat,
                        result,
                        Imgproc.TM_CCOEFF_NORMED,
                    )
                }
                return result
            } else {
                Timber.v("Skipped matching $template: Region out of bounds")
            }
        }
        return null
    }

    override fun findMatches(template: Pattern, similarity: Double) = sequence {
        val result = match(template)

        result?.use {
            while (true) {
                val minMaxLocResult = Core.minMaxLoc(it)
                val score = minMaxLocResult.maxVal

                if (score >= similarity) {
                    val loc = minMaxLocResult.maxLoc
                    val region = Region(
                        loc.x.roundToInt(),
                        loc.y.roundToInt(),
                        template.width,
                        template.height,
                    )

                    val match = Match(region, score)

                    Timber.d("Matched $template with a score of ${match.score}")
                    yield(match)

                    // Flood fill eliminates the problem of nearby points to a high similarity point also having high similarity
                    result.floodFill(loc, 0.3, 0.0)
                } else {
                    Timber.v("Stopped matching $template at score ($score) < similarity ($similarity)")
                    break
                }
            }
        }
    }

    // Reads only the best score, so the result Mat is released before returning
    // instead of staying open in a suspended findMatches sequence
    override fun findBestMatch(template: Pattern, similarity: Double): Match? = match(template)?.use {
        val minMaxLocResult = Core.minMaxLoc(it)
        val score = minMaxLocResult.maxVal

        if (score >= similarity) {
            val loc = minMaxLocResult.maxLoc
            Match(
                Region(
                    loc.x.roundToInt(),
                    loc.y.roundToInt(),
                    template.width,
                    template.height,
                ),
                score,
            ).also { match -> Timber.d("Matched $template with a score of ${match.score}") }
        } else {
            null
        }
    }

    override val width get() = mat.width()
    override val height get() = mat.height()

    override fun crop(region: Region): Pattern {
        check(mask == null) { "masked template: crop not supported" }
        val clippedRegion = Region(0, 0, width, height)
            .clip(region)

        val rect = Rect(clippedRegion.x, clippedRegion.y, clippedRegion.width, clippedRegion.height)

        return DroidCvPattern(Mat(mat, rect), tag = tag)
    }

    fun asBitmap(): Bitmap {
        val bmp = createBitmap(width, height)

        Mat().use {
            val conversion = if (mat.type() == CvType.CV_8UC1) {
                Imgproc.COLOR_GRAY2RGB
            } else {
                Imgproc.COLOR_BGR2RGBA
            }

            Imgproc.cvtColor(mat, it, conversion)
            org.opencv.android.Utils.matToBitmap(it, bmp)
        }

        return bmp
    }

    override fun save(stream: OutputStream) {
        asBitmap().use { bmp ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, stream)
        }
    }

    override fun copy(): Pattern {
        check(mask == null) { "masked template: copy not supported" }
        return DroidCvPattern(mat.clone(), tag = tag)
    }

    override fun stackedWith(other: Pattern): Pattern {
        check(mask == null && (other as? DroidCvPattern)?.mask == null) { "masked template: stackedWith not supported" }
        require(other is DroidCvPattern && other.mat.type() == mat.type()) { "stackedWith needs the same image type" }
        val wide = maxOf(width, other.width)
        fun padded(source: Mat): Mat = if (source.width() == wide) {
            source.clone()
        } else {
            Mat().also {
                Core.copyMakeBorder(source, it, 0, 0, 0, wide - source.width(), Core.BORDER_CONSTANT, Scalar.all(0.0))
            }
        }
        val top = padded(mat)
        val bottom = padded(other.mat)
        val result = Mat()
        Core.vconcat(listOf(top, bottom), result)
        top.release()
        bottom.release()
        return DroidCvPattern(result, tag = "$tag+${other.tag}")
    }

    override fun threshold(value: Double): Pattern {
        check(mask == null) { "masked template: threshold not supported" }
        val result = Mat()

        Imgproc.threshold(mat, result, value * 255, 255.0, Imgproc.THRESH_BINARY)

        return DroidCvPattern(result, tag = "$tag[threshold=$value]")
    }

    override fun featureMatches(scene: Pattern, sceneRegion: Region): List<io.github.lib_automata.ImageFeatureMatch> {
        if (scene !is DroidCvPattern || mat.channels() != 1 || scene.mat.channels() != 1) return emptyList()
        require(
            sceneRegion.x >= 0 && sceneRegion.y >= 0 && sceneRegion.right <= scene.width &&
                sceneRegion.bottom <= scene.height,
        )
        val sift = org.opencv.features.SIFT.create(5000, 3, 0.025)
        val matcher = org.opencv.features.BFMatcher.create(Core.NORM_L2, false)
        val mapKeys = org.opencv.core.MatOfKeyPoint()
        val sceneKeys = org.opencv.core.MatOfKeyPoint()
        val mapDescriptors = Mat()
        val sceneDescriptors = Mat()
        val mask = Mat.zeros(scene.height, scene.width, CvType.CV_8UC1)
        val emptyMask = Mat()
        val matches = mutableListOf<org.opencv.core.MatOfDMatch>()
        try {
            Imgproc.rectangle(
                mask,
                Point(sceneRegion.x.toDouble(), sceneRegion.y.toDouble()),
                Point((sceneRegion.right - 1).toDouble(), (sceneRegion.bottom - 1).toDouble()),
                Scalar(255.0),
                Imgproc.FILLED,
            )
            sift.detectAndCompute(mat, emptyMask, mapKeys, mapDescriptors)
            sift.detectAndCompute(scene.mat, mask, sceneKeys, sceneDescriptors)
            if (mapDescriptors.empty() || sceneDescriptors.rows() < 2) return emptyList()
            matcher.knnMatch(mapDescriptors, sceneDescriptors, matches, 2)
            val mapPoints = mapKeys.toArray()
            val scenePoints = sceneKeys.toArray()
            // A strict nearest/second-nearest ratio and unique scene point prevent repeated map motifs dominating the fit.
            return matches.mapNotNull { pair ->
                val a = pair.toArray()
                a.firstOrNull()?.takeIf { a.size == 2 && it.distance < 0.70 * a[1].distance }
            }.sortedBy { it.distance }.distinctBy { it.trainIdx }.map { m ->
                val a = mapPoints[m.queryIdx].pt
                val b = scenePoints[m.trainIdx].pt
                io.github.lib_automata.ImageFeatureMatch(a.x, a.y, b.x, b.y)
            }
        } finally {
            matches.forEach { it.release() }
            mapKeys.release()
            sceneKeys.release()
            mapDescriptors.release()
            sceneDescriptors.release()
            mask.release()
            emptyMask.release()
            sift.clear()
            matcher.clear()
        }
    }

    override fun isWhite(): Boolean {
        val minMaxLocResult = Core.minMaxLoc(mat)
        // 0 = black, 255 = white
        return minMaxLocResult.minVal >= 200
    }

    override fun isBlack(): Boolean {
        val minMaxLocResult = Core.minMaxLoc(mat)
        // 0 = black, 255 = white
        return minMaxLocResult.maxVal <= 55
    }

    // Colour mats are BGR (decoded with IMREAD_COLOR or converted from the RGBA capture).
    override fun meanColor(): MeanColor? {
        if (mat.empty() || mat.channels() < 3) return null
        val mean = Core.mean(mat)
        return MeanColor(red = mean.`val`[2], green = mean.`val`[1], blue = mean.`val`[0])
    }

    override fun grayPixels(): ByteArray? {
        if (mat.empty() || mat.channels() != 1) return null
        return ByteArray(width * height).also { mat.get(0, 0, it) }
    }

    override fun rgbPixels(): ByteArray? {
        if (mat.empty() || mat.channels() != 3) return null
        return Mat().use { rgb ->
            Imgproc.cvtColor(mat, rgb, Imgproc.COLOR_BGR2RGB)
            ByteArray(width * height * 3).also { rgb.get(0, 0, it) }
        }
    }

    override fun floodFill(x: Double, y: Double, maxDiff: Double, newValue: Double): Pattern {
        val point = Point(x, y)
        this.mat.floodFill(point, maxDiff, newValue)
        return this
    }

    /**
     * Flood fills the mat.
     */
    private fun Mat.floodFill(startingPoint: Point, maxDiff: Double, newValue: Double) {
        Mat().use { mask ->
            Imgproc.floodFill(
                this,
                mask,
                startingPoint,
                Scalar(newValue),
                Rect(),
                Scalar(maxDiff),
                Scalar(maxDiff),
                Imgproc.FLOODFILL_FIXED_RANGE,
            )
        }
    }
}
