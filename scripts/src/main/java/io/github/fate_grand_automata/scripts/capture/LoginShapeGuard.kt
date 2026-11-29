package io.github.fate_grand_automata.scripts.capture

import java.io.ByteArrayOutputStream
import java.io.InputStream

/**
 * Lets the streaming login reader skip a value of the wrong JSON type, as [AccountState.reduce] does.
 *
 * kotlinx.serialization cannot look at the next token before it commits to a type, so a string where an object is
 * expected (or an object where an array is expected) throws. This stream passes the body through unchanged except
 * for those values: it renames their key by a leading `~`, and the reader then ignores the unknown key. It tracks
 * only the three levels `cache`, `cache.replaced|updated|deleted` and the other players' tables below them, so the
 * rest of the body (the megabytes of rows) is copied byte by byte.
 *
 * - `cache` and `cache.replaced|updated|deleted` that are neither an object nor null are renamed;
 * - an other player's table (see [AccountState.OTHER_PLAYER_TABLES]) that is not an array is renamed. Valid ones stay
 *   untouched, so they are still discarded row by row.
 *
 * A value inside a duplicated key is not special-cased: [AccountState.reduce] keeps the last duplicate, this stream
 * keeps the last duplicate that is valid.
 */
internal class LoginShapeGuard(private val source: InputStream) : InputStream() {
    private val chunk = ByteArray(8192)
    private var out = ByteArrayOutputStream()
    private var pending = ByteArray(0)
    private var pos = 0
    private var eof = false

    private var depth = 0
    private val isObject = BooleanArray(4)
    private val expectKey = BooleanArray(4)
    private val currentKey = arrayOfNulls<String>(4)

    private var inString = false
    private var escape = false
    private var capturing = false
    private var badKey = false
    private val keyBytes = ByteArray(KEY_LIMIT)
    private var keyLength = 0
    private var afterKey = false
    private val held = ByteArrayOutputStream()
    private var holding = false

    override fun read(): Int {
        if (!fill()) return -1
        return pending[pos++].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!fill()) return -1
        val n = minOf(len, pending.size - pos)
        System.arraycopy(pending, pos, b, off, n)
        pos += n
        return n
    }

    override fun close() = source.close()

    private fun fill(): Boolean {
        while (pos >= pending.size) {
            if (eof) return false
            val n = source.read(chunk)
            if (n < 0) {
                eof = true
                if (holding) flushHeld(rename = false)
            } else {
                for (i in 0 until n) process(chunk[i].toInt() and 0xff)
            }
            pending = out.toByteArray()
            out.reset()
            pos = 0
        }
        return true
    }

    private fun emit(c: Int) {
        if (holding) held.write(c) else out.write(c)
    }

    private fun flushHeld(rename: Boolean) {
        val bytes = held.toByteArray()
        if (rename && bytes.isNotEmpty()) {
            out.write(bytes[0].toInt())
            out.write('~'.code)
            out.write(bytes, 1, bytes.size - 1)
        } else out.write(bytes, 0, bytes.size)
        held.reset()
        holding = false
        afterKey = false
    }

    private fun process(c: Int) {
        if (afterKey) {
            if (c == ' '.code || c == '\t'.code || c == '\r'.code || c == '\n'.code || c == ':'.code) { held.write(c); return }
            flushHeld(rename = wrongType(c))
        }
        if (inString) {
            emit(c)
            when {
                escape -> { escape = false; if (capturing) badKey = true }
                c == '\\'.code -> { escape = true; if (capturing) badKey = true }
                c == '"'.code -> {
                    inString = false
                    if (capturing) {
                        capturing = false
                        currentKey[depth] = if (badKey) null else String(keyBytes, 0, keyLength, Charsets.UTF_8)
                        expectKey[depth] = false
                        afterKey = true
                    }
                }
                capturing -> if (keyLength < keyBytes.size) keyBytes[keyLength++] = c.toByte() else badKey = true
            }
            return
        }
        when (c) {
            '"'.code -> {
                if (depth in 1..3 && isObject[depth] && expectKey[depth]) {
                    holding = true
                    held.reset()
                    capturing = true
                    badKey = false
                    keyLength = 0
                }
                emit(c)
                inString = true
            }
            '{'.code -> { open(true); emit(c) }
            '['.code -> { open(false); emit(c) }
            '}'.code, ']'.code -> { if (depth > 0) depth--; emit(c) }
            ','.code -> { if (depth in 1..3 && isObject[depth]) expectKey[depth] = true; emit(c) }
            else -> emit(c)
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
        const val KEY_LIMIT = 64
        val SECTIONS = setOf("replaced", "updated", "deleted")
    }
}
