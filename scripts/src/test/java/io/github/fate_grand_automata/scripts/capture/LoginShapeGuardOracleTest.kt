package io.github.fate_grand_automata.scripts.capture

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertTrue

class LoginShapeGuardOracleTest {
    private fun reference(input: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val held = ByteArrayOutputStream()
        var depth = 0
        val isObject = BooleanArray(4)
        val expectKey = BooleanArray(4)
        val currentKey = arrayOfNulls<String>(4)
        var inString = false
        var escape = false
        var capturing = false
        var badKey = false
        val key = ByteArrayOutputStream()
        var afterKey = false
        var holding = false
        fun emit(c: Int) {
            if (holding) held.write(c) else out.write(c)
        }
        fun wrong(first: Int): Boolean {
            val k = currentKey[depth] ?: return false
            val notObject = first != '{'.code && first != 'n'.code
            val sections = setOf("replaced", "updated", "deleted")
            return when (depth) {
                1 -> isObject[1] && k == "cache" && notObject

                2 -> isObject[1] && isObject[2] && currentKey[1] == "cache" && k in sections && notObject

                3 -> isObject[1] &&
                    isObject[2] &&
                    isObject[3] &&
                    currentKey[1] == "cache" &&
                    currentKey[2] in sections &&
                    k in AccountState.OTHER_PLAYER_TABLES && first != '['.code

                else -> false
            }
        }
        fun flush(rename: Boolean) {
            val b = held.toByteArray()
            if (rename &&
                b.isNotEmpty()
            ) {
                out.write(b[0].toInt())
                out.write('~'.code)
                out.write(
                    b,
                    1,
                    b.size - 1,
                )
            } else {
                out.write(
                    b,
                    0,
                    b.size,
                )
            }
            held.reset()
            holding = false
            afterKey = false
        }
        for (byte in input) {
            val c = byte.toInt() and 0xff
            if (afterKey) {
                if (c == ' '.code || c == '\t'.code || c == '\r'.code || c == '\n'.code || c == ':'.code) {
                    held.write(c)
                    continue
                }
                flush(wrong(c))
            }
            if (inString) {
                emit(c)
                when {
                    escape -> {
                        escape = false
                        if (capturing) badKey = true
                    }

                    c == '\\'.code -> {
                        escape = true
                        if (capturing) badKey = true
                    }

                    c == '"'.code -> {
                        inString = false
                        if (capturing) {
                            capturing = false
                            currentKey[depth] =
                                if (badKey || key.size() > 64) null else String(key.toByteArray(), Charsets.UTF_8)
                            expectKey[depth] = false
                            afterKey = true
                        }
                    }

                    capturing -> key.write(c)
                }
                continue
            }
            when (c) {
                '"'.code -> {
                    if (depth in 1..3 && isObject[depth] && expectKey[depth]) {
                        holding = true
                        held.reset()
                        capturing = true
                        badKey = false
                        key.reset()
                    }
                    emit(c)
                    inString = true
                }

                '{'.code, '['.code -> {
                    depth++
                    if (depth <= 3) {
                        isObject[depth] = c == '{'.code
                        expectKey[depth] = c == '{'.code
                        currentKey[depth] = null
                    }
                    emit(c)
                }

                '}'.code, ']'.code -> {
                    if (depth > 0) depth--
                    emit(c)
                }

                ','.code -> {
                    if (depth in 1..3 && isObject[depth]) expectKey[depth] = true
                    emit(c)
                }

                else -> emit(c)
            }
        }
        if (holding) flush(false)
        return out.toByteArray()
    }

    private class Slow(private val data: ByteArray, private val max: Int) : InputStream() {
        private var pos = 0
        override fun read() = if (pos < data.size) data[pos++].toInt() and 0xff else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (pos >= data.size) return -1
            val n = minOf(len, max, data.size - pos)
            System.arraycopy(data, pos, b, off, n)
            pos += n
            return n
        }
    }

    private val keys = listOf(
        "cache",
        "replaced",
        "updated",
        "deleted",
        "otherUserGame",
        "userFollower",
        "userRecommendFollower",
        "userGame",
        "userItem",
        "q",
        "response",
        "serverTime",
        "~cache",
        "c\\\"ache",
        "cac\\u0068e",
        "replac\\u0065d",
        "otherUser\\u0047ame",
        "x\\\\",
        "",
        "k".repeat(70), "otherUserGame" + "g".repeat(60), "Cache",
    )

    private fun Random.ws() = if (nextInt(4) == 0) listOf(" ", "\n", "\t", "  \r\n")[nextInt(4)] else ""

    private fun Random.string(): String {
        val parts = listOf(
            "a",
            "\\\"",
            "\\\\",
            "{",
            "}",
            "[",
            "]",
            ",",
            ":",
            "\"cache\":",
            "\\u00e9",
            "안",
            "x".repeat(40),
            "\\n",
        )
        return "\"" + (0 until nextInt(6)).joinToString("") { parts[nextInt(parts.size)] } + "\""
    }

    private fun Random.value(depth: Int): String = when (nextInt(if (depth > 5) 5 else 9)) {
        0 -> "null"

        1 -> "true"

        2 -> nextInt(1000).toString()

        3 -> string()

        4 -> "-1.5e3"

        5, 6 -> "[" + ws() + (0 until nextInt(4)).joinToString("," + ws()) { value(depth + 1) } + ws() + "]"

        else -> "{" + ws() + (0 until nextInt(5)).joinToString("," + ws()) {
            val key = if (nextInt(3) > 0) keys[nextInt(keys.size)] else "k${nextInt(9)}"
            "\"$key\"" + ws() + ":" + ws() + value(depth + 1)
        } + ws() + "}"
    }

    private fun Random.body(): String {
        fun table(name: String) = "\"$name\":" + ws() +
            (
                if (nextInt(3) == 0) {
                    value(3)
                } else {
                    "[" + (0 until nextInt(3)).joinToString(",") {
                        "{\"id\":${nextInt(9)}}"
                    } + "]"
                }
                )
        fun section(name: String): String {
            val names =
                listOf("otherUserGame", "userFollower", "userRecommendFollower", "userGame", "userItem", "q") + keys
            val tables = (0 until nextInt(5)).joinToString(",") { table(names[nextInt(names.size)]) }
            return "\"$name\":" + ws() + (if (nextInt(5) == 0) value(2) else "{" + ws() + tables + ws() + "}")
        }
        val cache = (0 until nextInt(5)).joinToString(",") {
            section(listOf("replaced", "updated", "deleted", "other")[nextInt(4)])
        } +
            (if (nextInt(3) == 0) ",\"serverTime\":" + value(3) else "")
        val body = "{" + ws() + "\"response\":" + value(2) + "," + ws() + "\"cache\":" + ws() +
            (if (nextInt(6) == 0) value(1) else "{$cache}") + (
                if (nextInt(4) == 0) ",\"cache\":" + value(1) else ""
                ) + ws() + "}"
        return when (nextInt(12)) {
            0 -> "[$body]"
            1 -> value(0)
            2 -> "{\"x\":$body}"
            else -> body
        }
    }

    private fun InputStream.readAll(size: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(size)
        while (true) {
            val n = read(buf, 0, size)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    @Test fun randomBodiesGiveTheSameBytesAsTheByteAtATimeReference() {
        val random = Random(747)
        var cases = 0
        var renamed = 0
        var runs = 0
        repeat(4000) {
            var text = random.body().toByteArray(Charsets.UTF_8)
            if (random.nextInt(3) == 0 && text.isNotEmpty()) {
                val damaged = text.toMutableList()
                repeat(1 + random.nextInt(3)) {
                    val at = random.nextInt(damaged.size.coerceAtLeast(1)).coerceAtMost(damaged.size)
                    when (random.nextInt(3)) {
                        0 -> if (at < damaged.size) damaged.removeAt(at)

                        1 ->
                            damaged.add(at, "\"{}[]:,\\ ".random(kotlin.random.Random(random.nextLong())).code.toByte())

                        else -> damaged.subList(at, damaged.size).clear()
                    }
                }
                text = damaged.toByteArray()
            }
            val expected = reference(text)
            cases++
            if (!expected.contentEquals(text)) renamed++
            for (max in listOf(1, 2, 7, 8192)) {
                for (readSize in listOf(1, 3, 8192)) {
                    val got = LoginShapeGuard(Slow(text, max)).use { it.readAll(readSize) }
                    assertContentEquals(expected, got, "chunk=$max read=$readSize ${String(text, Charsets.UTF_8)}")
                    runs++
                }
                val single = LoginShapeGuard(Slow(text, max)).use { g ->
                    ByteArrayOutputStream().also { o ->
                        while (true) {
                            val c = g.read()
                            if (c < 0) break
                            o.write(c)
                        }
                    }.toByteArray()
                }
                assertContentEquals(expected, single, "chunk=$max read()=1 ${String(text, Charsets.UTF_8)}")
                runs++
            }
        }
        println("ORACLE cases=$cases renamedCases=$renamed guardRuns=$runs")
        assertTrue(renamed > 200, "the generator must reach the rename path often enough: $renamed")
    }

    @Test fun aLargeBodyKeepsEveryByteWhenNothingIsWrong() {
        val bytes = SyntheticAccount.loginBody(megabytes = 3.0).toByteArray()
        assertContentEquals(bytes, LoginShapeGuard(ByteArrayInputStream(bytes)).use { it.readAll(5000) })
    }

    @Test fun expandedOutputAndLongKeysReadOnlyTheCurrentBuffer() {
        for (size in listOf(17407, 17408, 17409, 65536)) {
            val spaces = " ".repeat(size)
            val valid = """{"cache"$spaces:{"updated":{"userItem":[]}}}"""
            val renamed = """{"cache"$spaces:1}"""
            val longKey = """{"${"x".repeat(size)}":1}"""
            val incomplete = """{"k"""" + " ".repeat(size - 3)
            for (body in listOf(valid, renamed, longKey, incomplete)) {
                val bytes = body.toByteArray()
                val out = LoginShapeGuard(bytes.inputStream()).use { it.readAll(5000) }
                assertTrue(reference(bytes).contentEquals(out), "length=$size")
            }
        }
    }
}
