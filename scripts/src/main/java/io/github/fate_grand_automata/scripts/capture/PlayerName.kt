package io.github.fate_grand_automata.scripts.capture

// #911
data class NameSegment(val text: String, val argb: Int?)

object PlayerName {
    private val COLOUR_TAG = Regex("""\[([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})]""")
    private const val POP_TAG = "[-]"

    fun segments(name: String): List<NameSegment> {
        if (name.isEmpty()) return emptyList()
        val out = mutableListOf<NameSegment>()
        val stack = ArrayDeque<Int>()
        val text = StringBuilder()

        fun flush() {
            if (text.isNotEmpty()) {
                val colour = stack.lastOrNull()
                val last = out.lastOrNull()
                if (last != null && last.argb == colour) {
                    out[out.lastIndex] = NameSegment(last.text + text, colour)
                } else {
                    out += NameSegment(text.toString(), colour)
                }
                text.clear()
            }
        }

        var i = 0
        while (i < name.length) {
            if (name[i] == '[') {
                if (name.startsWith(POP_TAG, i)) {
                    flush()
                    stack.removeLastOrNull()
                    i += POP_TAG.length
                    continue
                }
                val match = COLOUR_TAG.matchAt(name, i)
                if (match != null) {
                    flush()
                    stack.addLast(argbOf(match.groupValues[1]))
                    i += match.value.length
                    continue
                }
            }
            text.append(name[i])
            i++
        }
        flush()
        return out
    }

    fun plain(name: String): String = segments(name).joinToString("") { it.text }

    private fun argbOf(hex: String): Int {
        val rgb = hex.substring(0, 6).toInt(16)
        val alpha = if (hex.length == 8) hex.substring(6, 8).toInt(16) else 0xFF
        return (alpha shl 24) or rgb
    }
}
