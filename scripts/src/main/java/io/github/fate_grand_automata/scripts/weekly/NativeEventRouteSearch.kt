package io.github.fate_grand_automata.scripts.weekly

class NativeEventRouteSearch(private val call: (IntArray) -> IntArray?) {
    internal fun solve(targets: List<Int>, costs: List<Int>, gains: List<List<Int>>, maxNodes: Int): IntArray? {
        val n = costs.size
        val m = targets.size
        val words = 4L + n + m + n.toLong() * m
        if (n == 0 || m == 0 || words > MAX_INPUT_WORDS || gains.size != n || gains.any { it.size != m }) return null

        val request = IntArray(words.toInt())
        request[0] = MAGIC
        request[1] = n
        request[2] = m
        request[3] = maxNodes
        var offset = 4
        for (target in targets) request[offset++] = target
        for (cost in costs) request[offset++] = cost
        for (row in gains) for (gain in row) request[offset++] = gain

        val reply = call(request) ?: return null
        if (reply.size < 2 || reply[0] != MAGIC) return null
        if (reply.size == 2) {
            when (reply[1]) {
                1 -> error("weekly solver node limit reached; no proven route")
                2 -> error("infeasible weekly route")
                3 -> error("simplex did not converge")
            }
        }
        if (reply.size != n + 2 || reply[1] != 0) return null
        val counts = reply.copyOfRange(2, reply.size)
        if (counts.any { it !in 0..1000 }) return null
        if (targets.indices.any { k ->
                counts.indices.sumOf { counts[it].toLong() * gains[it][k] } < targets[k]
            }
        ) {
            return null
        }
        return counts
    }

    private companion object {
        const val MAGIC = 0x46524731
        const val MAX_INPUT_WORDS = 1 shl 18
    }
}
