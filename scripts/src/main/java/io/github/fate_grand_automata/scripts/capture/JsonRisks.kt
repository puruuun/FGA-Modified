package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json

internal object JsonRisks {
    private class ObjectKeys {
        private val order = ArrayList<String>()
        private val names = HashSet<String>()
        private var next = 0

        fun rewind() {
            next = 0
        }

        fun add(text: String, start: Int, end: Int, decoded: String?): Boolean {
            if (next < order.size) {
                val expected = order[next]
                val same = if (decoded != null) {
                    decoded == expected
                } else {
                    end - start == expected.length && text.regionMatches(start, expected, 0, expected.length)
                }
                if (same) {
                    next++
                    return true
                }
                while (order.size > next) names.remove(order.removeAt(order.lastIndex))
            }
            val name = decoded ?: text.substring(start, end)
            if (!names.add(name)) return false
            order.add(name)
            next++
            return true
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    fun found(text: String): Boolean {
        val maxDepth = Json.configuration.maxNestingDepth
        val keys = ArrayList<ObjectKeys?>()
        val spare = ArrayDeque<ObjectKeys>()
        var i = 0
        val n = text.length
        while (i < n) {
            when (text[i]) {
                '{', '[' -> {
                    if (keys.size >= maxDepth) return true
                    keys.add(if (text[i] == '{') spare.removeLastOrNull() ?: ObjectKeys() else null)
                }

                '}', ']' -> if (keys.isNotEmpty()) {
                    keys.removeAt(keys.lastIndex)?.let {
                        it.rewind()
                        spare.addLast(it)
                    }
                }

                '"' -> {
                    val start = i + 1
                    i = start
                    var escaped = false
                    while (i < n && text[i] != '"') {
                        if (text[i] == '\\') {
                            escaped = true
                            i++
                        }
                        i++
                    }
                    if (i >= n) return false
                    val decoded = if (escaped) unescape(text.substring(start, i)) ?: return true else null
                    var j = i + 1
                    while (j < n && text[j].isWhitespace()) j++
                    val top = keys.lastOrNull()
                    if (j < n && text[j] == ':' && top != null && !top.add(text, start, i, decoded)) return true
                }
            }
            i++
        }
        return false
    }

    private fun unescape(raw: String): String? {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c != '\\' || i + 1 >= raw.length) {
                sb.append(c)
                i++
                continue
            }
            when (val e = raw[i + 1]) {
                'u' -> {
                    val unit = raw.substring(i + 2, minOf(i + 6, raw.length)).toIntOrNull(16) ?: return null
                    sb.append(unit.toChar())
                    i += 6
                }

                'n' -> {
                    sb.append('\n')
                    i += 2
                }

                't' -> {
                    sb.append('\t')
                    i += 2
                }

                'r' -> {
                    sb.append('\r')
                    i += 2
                }

                'b' -> {
                    sb.append('\b')
                    i += 2
                }

                'f' -> {
                    sb.append('\u000C')
                    i += 2
                }

                else -> {
                    sb.append(e)
                    i += 2
                }
            }
        }
        val s = sb.toString()
        for (k in s.indices) {
            val ch = s[k]
            if (Character.isHighSurrogate(ch)) {
                if (k + 1 >= s.length || !Character.isLowSurrogate(s[k + 1])) return null
            } else if (Character.isLowSurrogate(ch) && (k == 0 || !Character.isHighSurrogate(s[k - 1]))) {
                return null
            }
        }
        return s
    }
}
