package io.github.fate_grand_automata.scripts.weekly

import io.github.lib_automata.ImageFeatureMatch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

data class MapFit(
    val score: Double,
    val scaleX: Double,
    val scaleY: Double,
    val originX: Double,
    val originY: Double,
    val inliers: Int,
    val rms: Double,
    val spanX: Double,
    val spanY: Double,
) {
    fun screenX(mapX: Double) = originX + scaleX * mapX
    fun screenY(mapY: Double) = originY + scaleY * mapY
    fun mapX(screenX: Double) = (screenX - originX) / scaleX
    fun mapY(screenY: Double) = (screenY - originY) / scaleY
}

class MapLocalizer {
    companion object {
        const val MIN_INLIERS = 18
        const val MIN_RATIO = 0.55
        const val MAX_RMS = 2.0
        const val INLIER_DISTANCE = 3.0
        private const val INLIER_DISTANCE_SQUARED = INLIER_DISTANCE * INLIER_DISTANCE
        fun accepts(f: MapFit?): Boolean =
            f != null && listOf(f.score, f.scaleX, f.scaleY, f.originX, f.originY, f.rms).all { it.isFinite() } &&
                f.score >= MIN_RATIO && f.inliers >= MIN_INLIERS && f.rms <= MAX_RMS &&
                f.spanX >= 160 && f.spanY >= 100 &&
                f.scaleX in 0.35..3.5 && f.scaleY in 0.35..3.5 && abs(f.scaleX / f.scaleY - 1) <= 0.15

        const val SAME_VIEW_SHIFT = 2.0

        fun sameView(f: MapFit?): Boolean =
            f != null && abs(f.originX) <= SAME_VIEW_SHIFT && abs(f.originY) <= SAME_VIEW_SHIFT

        fun fit(points: List<ImageFeatureMatch>, range: ClosedFloatingPointRange<Double> = 0.35..3.5): MapFit? {
            val matches = points.filter {
                it.mapX.isFinite() && it.mapY.isFinite() && it.screenX.isFinite() && it.screenY.isFinite()
            }.toTypedArray()
            if (matches.size < MIN_INLIERS) return null
            data class Axis(val scale: Double, val offset: Double)
            fun axis(q: List<ImageFeatureMatch>, x: Boolean): Axis? {
                val am = q.sumOf { if (x) it.mapX else it.mapY } / q.size
                val bm = q.sumOf { if (x) it.screenX else it.screenY } / q.size
                var variance = 0.0
                var covariance = 0.0
                for (point in q) {
                    val a = (if (x) point.mapX else point.mapY) - am
                    val b = (if (x) point.screenX else point.screenY) - bm
                    variance += a.pow(2)
                    covariance += a * b
                }
                if (variance < 1e-8) return null
                val scale = covariance / variance
                return Axis(scale, bm - scale * am)
            }
            fun compatible(x: Axis, y: Axis) =
                x.scale in range && y.scale in range && abs(x.scale / y.scale - 1) <= 0.15
            fun residual(e: ImageFeatureMatch, x: Axis, y: Axis) =
                hypot(e.screenX - x.offset - x.scale * e.mapX, e.screenY - y.offset - y.scale * e.mapY)
            fun isInlier(e: ImageFeatureMatch, x: Axis, y: Axis): Boolean {
                val dx = e.screenX - x.offset - x.scale * e.mapX
                val dy = e.screenY - y.offset - y.scale * e.mapY
                val squaredDistance = dx * dx + dy * dy
                return when {
                    squaredDistance <= INLIER_DISTANCE_SQUARED / 2 -> true
                    squaredDistance >= INLIER_DISTANCE_SQUARED * 2 -> false
                    else -> hypot(dx, dy) <= INLIER_DISTANCE
                }
            }
            val random = Random(9009)
            var bestCount = 0
            var winner: Pair<Axis, Axis>? = null
            repeat(1000) {
                val a = matches[random.nextInt(matches.size)]
                val b = matches[random.nextInt(matches.size)]
                if (abs(a.mapX - b.mapX) < 30 || abs(a.mapY - b.mapY) < 30) return@repeat
                val pair = listOf(a, b)
                val x = axis(pair, true) ?: return@repeat
                val y = axis(pair, false) ?: return@repeat
                if (!compatible(x, y)) return@repeat
                val count = matches.count { isInlier(it, x, y) }
                if (count > bestCount) {
                    bestCount = count
                    winner = x to y
                }
            }
            val (initialX, initialY) = winner ?: return null
            var best = matches.filter { residual(it, initialX, initialY) <= INLIER_DISTANCE }
            if (best.size < MIN_INLIERS) return null
            var x = axis(best, true) ?: return null
            var y = axis(best, false) ?: return null
            repeat(2) {
                best = matches.filter { residual(it, x, y) <= INLIER_DISTANCE }
                if (best.size < MIN_INLIERS) return null
                x = axis(best, true) ?: return null
                y = axis(best, false) ?: return null
            }
            if (!compatible(x, y)) return null
            val f = MapFit(
                best.size.toDouble() / matches.size, x.scale, y.scale, x.offset, y.offset, best.size,
                sqrt(best.sumOf { residual(it, x, y).pow(2) } / best.size),
                best.maxOf {
                    it.screenX
                } - best.minOf { it.screenX },
                best.maxOf { it.screenY } - best.minOf { it.screenY },
            )
            return f.takeIf(::accepts)
        }
    }
}
