package io.github.fate_grand_automata.scripts.capture

import java.io.InputStream

/**
 * Lets the streaming login reader skip a value of the wrong JSON type, as [AccountState.reduce] does.
 *
 * kotlinx.serialization cannot look at the next token before it commits to a type, so a string where an object is
 * expected (or an object where an array is expected) throws. This stream passes the body through unchanged except
 * for those values: it renames their key by a leading `~`, and the reader then ignores the unknown key. It tracks
 * only the three levels `cache`, `cache.replaced|updated|deleted` and the other players' tables below them.
 *
 * - `cache` and `cache.replaced|updated|deleted` that are neither an object nor null are renamed;
 * - an other player's table (see [AccountState.OTHER_PLAYER_TABLES]) that is not an array is renamed. Valid ones stay
 *   untouched, so they are still discarded row by row.
 *
 * Speed: the body is tens of MB and is read on the proxy connection's thread, so only the bytes that can change the
 * state are looked at. Runs of bytes are copied in bulk, string contents are skipped to the next quote or backslash,
 * and a key is held back byte by byte only until the first byte of its value shows whether it must be renamed. The
 * held bytes are one key plus the whitespace around its colon.
 *
 * A key written with an escape (`"cache"`) is not recognised, so its value is not checked.
 * Duplicated `cache` or section keys are not special-cased: [AccountState.reduce] keeps the last duplicate, this stream
 * keeps the last duplicate that is valid.
 */
internal class LoginShapeGuard(private val source: InputStream) : InputStream() {
    private val chunk = ByteArray(CHUNK)
    private var out = ByteArray(CHUNK + 1024)

    /** Where the bytes ready to be read are: [out], or [chunk] itself when the whole chunk passed unchanged. */
    private var ready = out
    private var outLength = 0
    private var outPosition = 0
    private var eof = false

    private var depth = 0
    private val isObject = BooleanArray(4)
    private val expectKey = BooleanArray(4)
    private val currentKey = arrayOfNulls<String>(4)

    private var inString = false
    private var escape = false

    /** Set from the opening quote of a key at depth 1..3 until the first byte of its value. */
    private var holding = false
    private var capturing = false
    private var badKey = false
    private val keyBytes = ByteArray(KEY_LIMIT)
    private var keyLength = 0
    private var held = ByteArray(128)
    private var heldLength = 0

    override fun read(): Int {
        if (!fill()) return -1
        return ready[outPosition++].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!fill()) return -1
        val n = minOf(len, outLength - outPosition)
        System.arraycopy(ready, outPosition, b, off, n)
        outPosition += n
        return n
    }

    /** The decoder above reads on while bytes are available; a plain 0 makes it return after every short read. */
    override fun available() = outLength - outPosition

    override fun close() = source.close()

    private fun fill(): Boolean {
        while (outPosition >= outLength) {
            if (eof) return false
            outPosition = 0
            outLength = 0
            ready = out
            val n = source.read(chunk)
            if (n < 0) {
                eof = true
                if (holding) flushHeld(rename = false)
            } else {
                scan(n)
            }
        }
        return true
    }

    private fun ensure(extra: Int) {
        if (outLength + extra > out.size) out = out.copyOf(maxOf(out.size * 2, outLength + extra))
    }

    private fun copyRun(from: Int, to: Int) {
        if (to <= from) return
        ensure(to - from)
        System.arraycopy(chunk, from, out, outLength, to - from)
        outLength += to - from
    }

    private fun hold(c: Int) {
        if (heldLength == held.size) held = held.copyOf(held.size * 2)
        held[heldLength++] = c.toByte()
    }

    private fun flushHeld(rename: Boolean) {
        ensure(heldLength + 1)
        if (rename && heldLength > 0) {
            out[outLength++] = held[0]
            out[outLength++] = '~'.code.toByte()
            System.arraycopy(held, 1, out, outLength, heldLength - 1)
            outLength += heldLength - 1
        } else {
            System.arraycopy(held, 0, out, outLength, heldLength)
            outLength += heldLength
        }
        heldLength = 0
        holding = false
        capturing = false
    }

    private fun scan(n: Int) {
        val chunk = chunk
        var i = 0
        var runStart = 0
        while (i < n) {
            if (holding) {
                val c = chunk[i].toInt() and 0xff
                if (capturing) {
                    hold(c)
                    when {
                        escape -> escape = false

                        c == BACKSLASH -> {
                            escape = true
                            badKey = true
                        }

                        c == QUOTE -> {
                            inString = false
                            capturing = false
                            currentKey[depth] = if (badKey) null else String(keyBytes, 0, keyLength, Charsets.UTF_8)
                            expectKey[depth] = false
                        }

                        keyLength < keyBytes.size -> keyBytes[keyLength++] = c.toByte()

                        else -> badKey = true
                    }
                    i++
                } else if (c == ' '.code || c == '\t'.code || c == '\r'.code || c == '\n'.code || c == ':'.code) {
                    hold(c)
                    i++
                } else {
                    flushHeld(rename = wrongType(c))
                    runStart = i
                }
                continue
            }
            if (inString) {
                if (escape) {
                    escape = false
                    i++
                    continue
                }
                while (i < n) {
                    val c = chunk[i].toInt()
                    if (c == QUOTE || c == BACKSLASH) break
                    i++
                }
                if (i >= n) break
                if (chunk[i].toInt() == BACKSLASH) escape = true else inString = false
                i++
                continue
            }
            if (depth > 3) {
                // The rows: nothing below the other players' tables can change, only where this level ends.
                var d = depth
                var inside = false
                var escaped = false
                while (i < n) {
                    val c = chunk[i++].toInt()
                    if (inside) {
                        if (escaped) {
                            escaped = false
                        } else if (c == BACKSLASH) {
                            escaped = true
                        } else if (c == QUOTE) {
                            inside = false
                        }
                    } else if (c == QUOTE) {
                        inside = true
                    } else if (c == '{'.code || c == '['.code) {
                        d++
                    } else if (c == '}'.code || c == ']'.code) {
                        d--
                        if (d <= 3) break
                    }
                }
                depth = d
                inString = inside
                escape = escaped
                continue
            }
            while (i < n && !SPECIAL[chunk[i].toInt() and 0xff]) i++
            if (i >= n) break
            when (chunk[i].toInt()) {
                QUOTE -> {
                    if (depth in 1..3 && isObject[depth] && expectKey[depth]) {
                        copyRun(runStart, i)
                        holding = true
                        capturing = true
                        badKey = false
                        keyLength = 0
                        heldLength = 0
                        hold(QUOTE)
                    }
                    inString = true
                }

                '{'.code -> open(true)

                '['.code -> open(false)

                '}'.code, ']'.code -> if (depth > 0) depth--

                ','.code -> if (depth in 1..3 && isObject[depth]) expectKey[depth] = true
            }
            i++
        }
        if (holding) return
        if (outLength == 0 && runStart == 0) {
            ready = chunk
            outLength = n
        } else {
            copyRun(runStart, n)
        }
    }

    private fun open(obj: Boolean) {
        depth++
        if (depth <= 3) {
            isObject[depth] = obj
            expectKey[depth] = obj
            currentKey[depth] = null
        }
    }

    /** [first] is the first byte of the value of the key just read at the current depth. */
    private fun wrongType(first: Int): Boolean {
        val key = currentKey[depth] ?: return false
        val notObject = first != '{'.code && first != 'n'.code
        return when (depth) {
            1 -> isObject[1] && key == "cache" && notObject

            2 -> isObject[1] && isObject[2] && currentKey[1] == "cache" && key in SECTIONS && notObject

            3 -> isObject[1] && isObject[2] && isObject[3] && currentKey[1] == "cache" && currentKey[2] in SECTIONS &&
                key in AccountState.OTHER_PLAYER_TABLES && first != '['.code

            else -> false
        }
    }

    private companion object {
        const val CHUNK = 16384
        const val KEY_LIMIT = 64
        const val QUOTE = '"'.code
        const val BACKSLASH = '\\'.code
        val SECTIONS = setOf("replaced", "updated", "deleted")
        val SPECIAL = BooleanArray(256).also { for (c in "\"{[]},") it[c.code] = true }
    }
}
