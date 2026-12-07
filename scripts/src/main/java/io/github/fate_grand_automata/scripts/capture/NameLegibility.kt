package io.github.fate_grand_automata.scripts.capture

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// owner 2026-12-07, #911
object NameLegibility {
    const val MIN_CONTRAST = 3.0
    private const val STEP = 0.005

    fun contrast(foreground: Int, background: Int): Double {
        val a = luminance(over(foreground, background))
        val b = luminance(background)
        return (max(a, b) + 0.05) / (min(a, b) + 0.05)
    }

    fun readable(argb: Int, background: Int, minContrast: Double = MIN_CONTRAST): Int {
        if (contrast(argb, background) >= minContrast) return argb
        val alpha = argb ushr 24
        val (h, s, l) = toHsl(argb)
        val towardLight = luminance(background) <= 0.179
        var lightness = l
        while (true) {
            lightness = if (towardLight) min(1.0, lightness + STEP) else max(0.0, lightness - STEP)
            val candidate = fromHsl(h, s, lightness, alpha)
            if (contrast(candidate, background) >= minContrast || lightness <= 0.0 || lightness >= 1.0) return candidate
        }
    }

    private fun over(foreground: Int, background: Int): Int {
        val alpha = (foreground ushr 24) / 255.0
        fun channel(shift: Int): Int {
            val f = (foreground shr shift) and 0xFF
            val b = (background shr shift) and 0xFF
            return (f * alpha + b * (1 - alpha)).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun luminance(argb: Int): Double {
        fun linear(shift: Int): Double {
            val c = ((argb shr shift) and 0xFF) / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
    }

    fun hue(argb: Int): Double = toHsl(argb).first

    private fun toHsl(argb: Int): Triple<Double, Double, Double> {
        val r = ((argb shr 16) and 0xFF) / 255.0
        val g = ((argb shr 8) and 0xFF) / 255.0
        val b = (argb and 0xFF) / 255.0
        val hi = max(r, max(g, b))
        val lo = min(r, min(g, b))
        val l = (hi + lo) / 2
        val d = hi - lo
        if (d == 0.0) return Triple(0.0, 0.0, l)
        val s = d / (1 - abs(2 * l - 1))
        val h = when (hi) {
            r -> ((g - b) / d).mod(6.0)
            g -> (b - r) / d + 2
            else -> (r - g) / d + 4
        } * 60
        return Triple(h, s, l)
    }

    private fun fromHsl(h: Double, s: Double, l: Double, alpha: Int): Int {
        val c = (1 - abs(2 * l - 1)) * s
        val x = c * (1 - abs((h / 60).mod(2.0) - 1))
        val m = l - c / 2
        val (r, g, b) = when ((h / 60).toInt().coerceIn(0, 5)) {
            0 -> Triple(c, x, 0.0)
            1 -> Triple(x, c, 0.0)
            2 -> Triple(0.0, c, x)
            3 -> Triple(0.0, x, c)
            4 -> Triple(x, 0.0, c)
            else -> Triple(c, 0.0, x)
        }
        fun byte(v: Double) = ((v + m) * 255).let { Math.round(it).toInt() }.coerceIn(0, 255)
        return (alpha shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
    }
}
