package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.RunGains

internal object ReplySpans {
    private const val QUOTE = '"'.code.toByte()
    private const val BACKSLASH = '\\'.code.toByte()
    private const val OPEN = '{'.code.toByte()
    private const val CLOSE = '}'.code.toByte()
    private const val OPEN_ARRAY = '['.code.toByte()
    private const val CLOSE_ARRAY = ']'.code.toByte()
    private const val COMMA = ','.code.toByte()
    private const val COLON = ':'.code.toByte()

    private fun space(b: Byte) =
        b == ' '.code.toByte() || b == '\t'.code.toByte() || b == '\n'.code.toByte() || b == '\r'.code.toByte()

    private fun skipSpace(reply: ByteArray, from: Int): Int {
        var at = from
        while (at < reply.size && space(reply[at])) at++
        return at
    }

    private fun stringEnd(reply: ByteArray, from: Int): Int {
        var at = from + 1
        while (at < reply.size) {
            when (reply[at]) {
                BACKSLASH -> at += 2
                QUOTE -> return at + 1
                else -> at++
            }
        }
        return -1
    }

    private fun valueEnd(reply: ByteArray, from: Int): Int {
        if (from >= reply.size) return -1
        return when (reply[from]) {
            QUOTE -> stringEnd(reply, from)

            OPEN, OPEN_ARRAY -> {
                var depth = 0
                var at = from
                while (at < reply.size) {
                    when (reply[at]) {
                        QUOTE -> {
                            at = stringEnd(reply, at)
                            if (at < 0) return -1
                            continue
                        }

                        OPEN, OPEN_ARRAY -> depth++

                        CLOSE, CLOSE_ARRAY -> {
                            depth--
                            if (depth == 0) return at + 1
                        }
                    }
                    at++
                }
                -1
            }

            COMMA, COLON, CLOSE, CLOSE_ARRAY -> -1

            else -> {
                var at = from
                while (at < reply.size && !space(reply[at]) && reply[at] != COMMA && reply[at] != CLOSE &&
                    reply[at] != CLOSE_ARRAY
                ) {
                    at++
                }
                at
            }
        }
    }

    fun of(reply: ByteArray): Map<String, IntRange>? {
        if (reply.isEmpty() || reply[0] != OPEN) return null
        val spans = HashMap<String, IntRange>()
        var at = skipSpace(reply, 1)
        if (at < reply.size && reply[at] == CLOSE) return if (skipSpace(reply, at + 1) == reply.size) spans else null
        while (true) {
            if (at >= reply.size || reply[at] != QUOTE) return null
            val keyEnd = stringEnd(reply, at)
            if (keyEnd < 0) return null
            if ((at + 1 until keyEnd - 1).any { reply[it] == BACKSLASH || reply[it] < 0x20 }) return null
            val key = String(reply, at + 1, keyEnd - at - 2, Charsets.UTF_8)
            at = skipSpace(reply, keyEnd)
            if (at >= reply.size || reply[at] != COLON) return null
            val start = skipSpace(reply, at + 1)
            val end = valueEnd(reply, start)
            if (end < 0) return null
            spans[key] = start until end
            at = skipSpace(reply, end)
            if (at >= reply.size) return null
            when (reply[at]) {
                COMMA -> at = skipSpace(reply, at + 1)
                CLOSE -> return if (skipSpace(reply, at + 1) == reply.size) spans else null
                else -> return null
            }
        }
    }
}

internal class GainsBytes(reply: ByteArray, from: Int, to: Int) : GainsReader(reply, from, to) {
    fun read(): RunGains? = try {
        gains().also { done() }
    } catch (_: Exception) {
        null
    }
}
