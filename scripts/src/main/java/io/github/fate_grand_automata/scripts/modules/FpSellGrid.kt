package io.github.fate_grand_automata.scripts.modules

object FpSellGrid {
    data class Result(val seven: Boolean, val tops: List<Int>, val readable: Boolean = seven)
    private fun pixel(data: ByteArray, width: Int, x: Int, y: Int) = data[y * width + x].toInt() and 255
    private fun edge(data: ByteArray, width: Int, y: Int, x: Int, rising: Boolean): Double = (-7..8).maxOf { offset ->
        val a = pixel(data, width, (x + offset - 1).coerceIn(0, width - 1), y)
        val b = pixel(data, width, (x + offset).coerceIn(0, width - 1), y)
        maxOf(0, if (rising) b - a else a - b).toDouble()
    }

    fun read(
        data: ByteArray,
        width: Int,
        height: Int,
        columns: List<Int>,
        originY: Int,
        pitch: Int,
        cardHeight: Int,
    ): Result? {
        if (width <= 0 || pitch <= 0 || height < pitch || data.size != width * height ||
            columns.size !in 5..7
        ) {
            return null
        }
        val row = DoubleArray(columns.size)
        val prefix = DoubleArray(height + 1)
        for (y in 0 until height) {
            for (i in row.indices) row[i] = edge(data, width, y, columns[i], true)
            row.sort()
            prefix[y + 1] = prefix[y] + row[row.size / 2]
        }
        val scale = pitch / 142.0
        val frameBand = (15 * scale).toInt()..(110 * scale).toInt()
        val gapBand = (130 * scale).toInt()..(139 * scale).toInt()
        fun mean(phase: Int, band: IntRange): Double {
            val first = (phase + band.first - originY).mod(pitch)
            val length = band.last - band.first + 1
            var sum = 0.0
            var count = 0
            for (start in first - pitch until height step pitch) {
                val from = start.coerceAtLeast(0)
                val end = (start + length).coerceIn(0, height)
                sum += prefix[end] - prefix[from]
                count += end - from
            }
            return sum / count
        }
        fun score(phase: Int) = mean(phase, frameBand) - mean(phase, gapBand)
        val phase = (0 until pitch).maxByOrNull { score(it) } ?: return null
        val readable = score(phase) >= 30.0
        val tops = generateSequence(phase) { it + pitch }.takeWhile { it < originY + height }
            .filter { it + cardHeight > originY }.toList()
        return Result(columns.size == 7 && readable, tops, readable)
    }

    fun present(data: ByteArray, width: Int, height: Int, left: Int, cardWidth: Int): Boolean {
        if (width < cardWidth || height == 0 || data.size != width * height) return false
        val bands = listOf(0 until height / 2, height / 2 until height)
        return bands.all { rows ->
            val leftMean = rows.map { edge(data, width, it, left, true) }.average()
            val rightMean = rows.map { edge(data, width, it, left + cardWidth, false) }.average()
            leftMean >= 12.0 && rightMean >= 12.0
        }
    }
}
