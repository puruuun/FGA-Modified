package io.github.fate_grand_automata.scripts.capture

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

internal class CorpusCase(val name: String, val path: String, val body: ByteArray, val contentEncoding: String?)

internal object CaptureCorpusCases {
    const val TREE = "home/top"
    const val LOGIN = "login/top"
    const val FRIEND = "friend/top"

    object Nesting {
        const val TREE_KEPT = 396
        const val TREE_SKIPPED = 398
        const val LOGIN_KEPT = 395

        const val STREAM_SKIPPED_PROBED = 1_000
        const val FRIEND_KEPT = 396
        const val LOGIN_RESPONSE = 398
        const val LOGIN_SERVER_TIME = 398
        const val LOGIN_DISCARDED_ROWS = 395
        const val FRIEND_OWN_ROWS = 396
        const val FRIEND_VALIDATED_ROWS = 396
    }

    val all: List<CorpusCase> by lazy { Builder().also(::build).cases }

    fun b(vararg parts: Any): ByteArray {
        val out = ByteArrayOutputStream()
        for (part in parts) {
            when (part) {
                is String -> out.write(part.toByteArray(Charsets.UTF_8))
                is ByteArray -> out.write(part)
                is Int -> out.write(part)
                else -> error("part")
            }
        }
        return out.toByteArray()
    }

    fun hex(text: String): ByteArray =
        text.trim().split(' ').filter { it.isNotEmpty() }.map { it.toInt(16) }.let { list ->
            ByteArray(list.size) { list[it].toByte() }
        }

    fun kept(lit: ByteArray): ByteArray = b(
        """{"cache":{"replaced":{"userItem":[{"itemId":""",
        lit,
        """}],"tblFriend":[{"friendId":""",
        lit,
        """}]},"updated":{"userItem":[{"itemId":""",
        lit,
        """}]}}}""",
    )

    fun skipped(lit: ByteArray): ByteArray =
        b("""{"unk":""", lit, ""","cache":{"updated":{"userItem":[{"itemId":1}]}}}""")

    const val BASE =
        """{"response":[{"nid":"login","resCode":"00"}],"cache":{"replaced":{"userGame":[{"userId":"1"}],""" +
            """"userItem":[{"itemId":1}],"tblFriend":[{"friendId":2}]},"updated":{"userItem":[{"itemId":3}]},"serverTime":1800000000}}"""

    private const val ROWS = """"userItem":[{"itemId":1}]"""

    fun rawDeflate(data: ByteArray, level: Int = Deflater.BEST_COMPRESSION): ByteArray = deflate(data, level, true)

    fun zlib(data: ByteArray, level: Int = Deflater.BEST_COMPRESSION): ByteArray = deflate(data, level, false)

    private fun deflate(data: ByteArray, level: Int, nowrap: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        val deflater = Deflater(level, nowrap)
        try {
            DeflaterOutputStream(out, deflater, 8192).use { it.write(data) }
        } finally {
            deflater.end()
        }
        return out.toByteArray()
    }

    fun gzip(data: ByteArray): ByteArray {
        val crc = CRC32().also { it.update(data) }.value
        return b(hex("1f 8b 08 00 00 00 00 00 00 ff"), rawDeflate(data), le32(crc), le32(data.size.toLong()))
    }

    private fun le32(value: Long) = ByteArray(4) { (value shr (8 * it)).toByte() }

    fun nest(depth: Int): String = "[".repeat(depth) + "]".repeat(depth)

    private class Builder {
        val cases = ArrayList<CorpusCase>()
        private val names = HashSet<String>()

        fun add(name: String, path: String, body: ByteArray, encoding: String? = null) {
            require(Regex("[a-z0-9]+(-[a-z0-9]+)*").matches(name)) { "name $name" }
            require(names.add(name)) { "duplicate $name" }
            cases += CorpusCase(name, path, body, encoding)
        }

        fun tri(name: String, body: ByteArray, encoding: String? = null) {
            add("$name-tree", TREE, body, encoding)
            add("$name-login", LOGIN, body, encoding)
            add("$name-friend", FRIEND, body, encoding)
        }

        fun tri(name: String, text: String, encoding: String? = null) =
            tri(name, text.toByteArray(Charsets.UTF_8), encoding)
    }

    private fun build(c: Builder) {
        literals(c)
        duplicateKeys(c)
        escapes(c)
        surrogates(c)
        whitespace(c)
        topLevel(c)
        nesting(c)
        skippedValues(c)
        invalidUtf8(c)
        decoding(c)
        decodedLimit(c)
        rustEdges(c)
        inflaterChecks(c)
        viewTable(c)
        sectionsAndShapes(c)
        loginCases(c)
        friendCases(c)
        streamingRules(c)
    }

    private val SKIPPED_LITERALS =
        setOf("abc", "zero-one", "nan", "e400", "space", "quote", "backslash", "ctrl", "non-ascii", "colon", "int23")

    private fun literals(c: Builder) {
        val literals = listOf(
            "abc" to "abc",
            "zero-one" to "01",
            "one-dot" to "1.",
            "plus-one" to "+1",
            "dot-five" to ".5",
            "one-e" to "1e",
            "minus" to "-",
            "one-fifty" to "1.50",
            "cap-e-plus" to "1E+05",
            "minus-zero" to "-0",
            "true-upper" to "TRUE",
            "true-title" to "True", "nul" to "nul", "int23" to "12345678901234567890123", "hex" to "0x10",
            "underscore" to "1_000", "infinity" to "Infinity", "nan" to "NaN", "e400" to "1e400",
            "true" to "true", "false" to "false", "null" to "null", "int" to "1", "float-exp" to "-1.5e3",
            "float-long" to "0.1000000000000000055511151231257827",
            "space" to "a b", "tab" to "a\tb", "quote" to "a\"b", "backslash" to "a\\b", "ctrl" to "a\u0001b",
            "apostrophe" to "a'b", "slash" to "a/b", "hash" to "a#b", "non-ascii" to "a\u00e9b", "colon" to "a:b",
            "lbrace" to "a{b", "lbracket" to "a[b", "comma-pair" to "a,b", "star" to "a*b", "percent" to "a%b",
        )
        for ((slug, text) in literals) {
            val lit = text.toByteArray(Charsets.UTF_8)
            c.tri("lit-$slug-kept", kept(lit))
            if (slug in SKIPPED_LITERALS) c.tri("lit-$slug-skipped", skipped(lit))
        }
        c.tri("lit-key-row", """{"cache":{"updated":{"userItem":[{abc:1}]}}}""")
        c.tri("lit-key-table", """{"cache":{"updated":{abc:[{"itemId":1}]}}}""")
        c.tri("lit-key-top", """{abc:1,"cache":{"updated":{$ROWS}}}""")
        c.tri("lit-cache-value", """{"cache":abc}""")
        c.tri("lit-section-value", """{"cache":{"updated":abc}}""")
        c.tri("lit-table-value", """{"cache":{"updated":{"userItem":abc}}}""")
        c.tri("lit-response-value", """{"response":abc,"cache":{"updated":{$ROWS}}}""")
        c.tri("lit-servertime-number", """{"cache":{"updated":{$ROWS},"serverTime":1800000000.5}}""")
        c.tri("lit-servertime-word", """{"cache":{"updated":{$ROWS},"serverTime":abc}}""")
        c.tri("lit-servertime-big", """{"cache":{"updated":{$ROWS},"serverTime":12345678901234567890123}}""")
        c.tri("lit-end-of-body", """{"cache":{"updated":{$ROWS}},"unk":abc}""")
        c.tri("lit-then-brace", """{"unk":abc}""")
        c.tri("lit-array-elements", """{"cache":{"updated":{"userItem":[abc,01,1.,+1,NaN,0x10]}}}""")
    }

    private fun duplicateKeys(c: Builder) {
        val one = """{"itemId":1}"""
        val two = """{"itemId":2}"""
        c.tri("dup-top-unknown", """{"unk":1,"cache":{"updated":{"userItem":[$one]}},"unk":2}""")
        c.tri("dup-top-cache", """{"cache":{"updated":{"userItem":[$one]}},"cache":{"updated":{"userItem":[$two]}}}""")
        c.tri(
            "dup-top-cache-other-table",
            """{"cache":{"updated":{"userItem":[$one]}},"cache":{"updated":{"userSvt":[$two]}}}""",
        )
        c.tri("dup-cache-valid-then-string", """{"cache":{"updated":{"userItem":[$one]}},"cache":"x"}""")
        c.tri("dup-cache-string-then-valid", """{"cache":"x","cache":{"updated":{"userItem":[$one]}}}""")
        c.tri("dup-cache-valid-then-null", """{"cache":{"updated":{"userItem":[$one]}},"cache":null}""")
        c.tri("dup-cache-null-then-valid", """{"cache":null,"cache":{"updated":{"userItem":[$one]}}}""")
        c.tri("dup-cache-valid-then-array", """{"cache":{"updated":{"userItem":[$one]}},"cache":[1]}""")
        c.tri("dup-in-cache-replaced", """{"cache":{"replaced":{"userItem":[$one]},"replaced":{"userItem":[$two]}}}""")
        c.tri("dup-in-cache-updated", """{"cache":{"updated":{"userItem":[$one]},"updated":{"userSvt":[$two]}}}""")
        c.tri("dup-in-cache-servertime", """{"cache":{"updated":{$ROWS},"serverTime":1,"serverTime":2}}""")
        c.tri("dup-in-cache-servertime-null", """{"cache":{"updated":{$ROWS},"serverTime":1,"serverTime":null}}""")
        c.tri(
            "dup-in-cache-servertime-null-first",
            """{"cache":{"updated":{$ROWS},"serverTime":null,"serverTime":7}}""",
        )
        c.tri("dup-section-valid-then-string", """{"cache":{"updated":{"userItem":[$one]},"updated":"x"}}""")
        c.tri("dup-section-string-then-valid", """{"cache":{"updated":"x","updated":{"userItem":[$one]}}}""")
        c.tri("dup-section-valid-then-array", """{"cache":{"updated":{"userItem":[$one]},"updated":[1]}}""")
        c.tri("dup-table", """{"cache":{"updated":{"userItem":[$one],"userItem":[$two]}}}""")
        c.tri("dup-table-order", """{"cache":{"updated":{"userItem":[$one],"userSvt":[$one],"userItem":[$two]}}}""")
        c.tri("dup-table-valid-then-string", """{"cache":{"updated":{"userItem":[$one],"userItem":"x"}}}""")
        c.tri("dup-table-string-then-valid", """{"cache":{"updated":{"userItem":"x","userItem":[$one]}}}""")
        c.tri("dup-table-valid-then-object", """{"cache":{"updated":{"userItem":[$one],"userItem":{"a":1}}}}""")
        c.tri("dup-table-replaced", """{"cache":{"replaced":{"userItem":[$one],"userItem":[$two]}}}""")
        c.tri("dup-table-replaced-wrong-last", """{"cache":{"replaced":{"userItem":[$one],"userItem":5}}}""")
        c.tri("dup-row-key", """{"cache":{"updated":{"userItem":[{"itemId":1,"itemId":2}]}}}""")
        c.tri("dup-row-key-order", """{"cache":{"updated":{"userItem":[{"b":1,"a":1,"b":2,"c":3,"a":4}]}}}""")
        c.tri("dup-row-key-replaced", """{"cache":{"replaced":{"userItem":[{"itemId":1,"itemId":2,"n":1}]}}}""")
        c.tri("dup-nested", """{"cache":{"updated":{"userItem":[{"itemId":{"a":1,"a":2,"a":{"b":1,"b":2}}}]}}}""")
        c.tri("dup-nested-array", """{"cache":{"updated":{"userItem":[[{"a":1,"a":2}],{"x":[{"a":1,"a":2}]}]}}}""")
        c.tri("dup-response", """{"response":[1],"response":[2],"cache":{"updated":{$ROWS}}}""")
        c.tri("dup-response-array-then-string", """{"response":[1],"response":"x","cache":{"updated":{$ROWS}}}""")
        c.tri("dup-response-string-then-array", """{"response":"x","response":[1],"cache":{"updated":{$ROWS}}}""")
        c.tri(
            "dup-friend-table",
            """{"cache":{"replaced":{"tblFriend":[{"friendId":1}],"tblFriend":[{"friendId":2}]}}}""",
        )
        c.tri(
            "dup-friend-table-wrong-last",
            """{"cache":{"replaced":{"tblFriend":[{"friendId":1}],"tblFriend":"x"}}}""",
        )
        c.tri(
            "dup-other-user-game",
            """{"cache":{"updated":{"otherUserGame":[{"userId":"1"}],"otherUserGame":[{"userId":"2"}]}}}""",
        )
        c.tri(
            "dup-other-user-game-wrong-last",
            """{"cache":{"updated":{"otherUserGame":[{"userId":"1"}],"otherUserGame":"x"}}}""",
        )
        c.tri("dup-escaped-key", """{"cache":{"updated":{"userItem":[{"a":1,"\u0061":2,"b":3}]}}}""")
        c.tri(
            "dup-case-differs",
            """{"cache":{"updated":{"userItem":[{"a":1,"A":2}]}},"Cache":{"updated":{"userItem":[$two]}}}""",
        )
    }

    private fun escapes(c: Builder) {
        fun value(vararg parts: Any) = kept(b("\"", *parts, "\""))
        val allRaw = ByteArray(32) { it.toByte() }
        val allEscaped = (0..0x1f).joinToString("") { "\\u%04x".format(it) }
        c.tri("esc-control-raw-all", value("a", allRaw, "b"))
        c.tri("esc-control-raw-all-skipped", skipped(b("\"a", allRaw, "b\"")))
        c.tri("esc-control-escaped-all", value("a$allEscaped" + "b"))
        c.tri("esc-control-escaped-all-upper", value("a" + (0..0x1f).joinToString("") { "\\u%04X".format(it) } + "b"))
        for (code in listOf(0x00, 0x01, 0x08, 0x09, 0x0a, 0x0c, 0x0d, 0x1f, 0x7f)) {
            c.tri("esc-control-raw-%02x".format(code), value("a", code, "b"))
            c.tri("esc-control-esc-%02x".format(code), value("a\\u%04x".format(code) + "b"))
        }
        c.tri(
            "esc-control-raw-in-key",
            kept(b("1")).let { b("""{"cache":{"updated":{"userItem":[{"a""", 1, """b":1}]}}}""") },
        )
        c.tri("esc-control-escaped-in-key", """{"cache":{"updated":{"userItem":[{"a\u0001b":1,"c\n":2}]}}}""")
        c.tri("esc-short-forms", value("""\b\t\n\f\r\"\\\/"""))
        c.tri("esc-short-forms-key", """{"cache":{"updated":{"userItem":[{"\b\t\n\f\r\"\\\/":1}]}}}""")
        c.tri("esc-del-raw-in-key", b("""{"cache":{"updated":{"userItem":[{"a""", 0x7f, """b":1}]}}}"""))
        c.tri("esc-line-separator-raw", value("a\u2028b\u2029c"))
        c.tri("esc-line-separator-escaped", value("""a\u2028b\u2029c"""))
        c.tri("esc-solidus", value("""a\/b/c"""))
        c.tri("esc-hex-lower", value("""\u00e9\u00fa\u20ac\ud83d\ude00"""))
        c.tri("esc-hex-upper", value("""\u00E9\u00FA\u20AC\uD83D\uDE00"""))
        c.tri("esc-hex-mixed", value("""\u00E9\u00fA\u20aC"""))
        c.tri("esc-ascii-as-escape", value("""\u0041\u0061\u0022\u005c\u002f"""))
        c.tri("esc-key-as-escape", """{"cache":{"updated":{"userItem":[{"\u0069temId":1}]}}}""")
        c.tri("esc-invalid-x", value("""a\xb"""))
        c.tri("esc-invalid-a", value("""a\ab"""))
        c.tri("esc-invalid-apostrophe", value("""a\'b"""))
        c.tri("esc-invalid-zero", value("""a\0b"""))
        c.tri("esc-invalid-cap-u", value("""a\U0041b"""))
        c.tri("esc-invalid-skipped", skipped("\"a\\xb\"".toByteArray()))
        c.tri("esc-invalid-key", """{"cache":{"updated":{"userItem":[{"a\xb":1}]}}}""")
        c.tri("esc-short-u3", value("""a\u123"""))
        c.tri("esc-short-u0", value("""a\u"""))
        c.tri("esc-short-u2", value("""a\u12"""))
        c.tri("esc-bad-hex", value("""a\u12G4b"""))
        c.tri("esc-bad-hex-sign", value("""a\u+123b"""))
        c.tri("esc-bad-hex-space", value("""a\u 123b"""))
        c.tri("esc-short-u-skipped", skipped("\"a\\u12\"".toByteArray()))
        c.tri("esc-backslash-at-end", kept(b("\"abc\\")))
        c.tri("esc-unterminated-string", kept(b("\"abc")))
        c.tri("esc-fullwidth-digits", value("""a\uff11b"""))
    }

    private fun surrogates(c: Builder) {
        fun value(text: String) = kept(b("\"", text, "\""))
        c.tri("sur-high", value("""a\ud800b"""))
        c.tri("sur-low", value("""a\udc00b"""))
        c.tri("sur-two-high", value("""a\ud800\ud800b"""))
        c.tri("sur-two-low", value("""a\udc00\udc00b"""))
        c.tri("sur-low-then-high", value("""a\udc00\ud800b"""))
        c.tri("sur-high-at-end", value("""a\ud800"""))
        c.tri("sur-low-at-start", value("""\udc00a"""))
        c.tri("sur-high-then-bmp", value("""\ud800\u0041"""))
        c.tri("sur-valid-pair", value("""a\ud83d\ude00b"""))
        c.tri("sur-valid-pair-upper", value("""a\uD83D\uDE00b"""))
        c.tri("sur-max-pair", value("""\udbff\udfff"""))
        c.tri("sur-three", value("""\ud800\udc00\udc00"""))
        c.tri("sur-high-then-pair", value("""\ud800\ud83d\ude00"""))
        c.tri("sur-split-by-escape", value("""\ud83d\n\ude00"""))
        c.tri("sur-in-skipped", skipped("\"\\ud800\"".toByteArray()))
        c.tri("sur-in-row-key", """{"cache":{"updated":{"userItem":[{"k\ud800":1}]}}}""")
        c.tri("sur-in-row-key-replaced", """{"cache":{"replaced":{"userItem":[{"k\udc00":1}]}}}""")
        c.tri("sur-in-table-name", """{"cache":{"updated":{"t\ud800":[{"itemId":1}]}}}""")
        c.tri("sur-in-table-name-replaced", """{"cache":{"replaced":{"t\udc00":[{"itemId":1}]}}}""")
        c.tri("sur-in-section-name", """{"cache":{"s\ud800":{"userItem":[{"itemId":1}]},"updated":{$ROWS}}}""")
        c.tri("sur-in-top-key", """{"k\ud800":1,"cache":{"updated":{$ROWS}}}""")
        c.tri("sur-stored-row", """{"cache":{"replaced":{"userItem":[{"itemId":1,"name":"\ud800","n2":"\udc00x"}]}}}""")
        c.tri(
            "sur-stored-row-two",
            """{"cache":{"replaced":{"userItem":[{"a":"\ud800\ud800"}],"userSvt":[{"a":"\udc00\ud800"}]}}}""",
        )
        c.tri("sur-in-friend-row", """{"cache":{"replaced":{"tblFriend":[{"friendId":"\ud800"}]}}}""")
        c.tri(
            "sur-in-userid",
            """{"cache":{"replaced":{"userItem":[{"userId":"\ud800"}]},"updated":{"userItem":[{"userId":"a\udc00"}]}}}""",
        )
        c.tri("sur-in-servertime", """{"cache":{"updated":{$ROWS},"serverTime":"\ud800"}}""")
        c.tri("sur-in-response", """{"response":["\ud800"],"cache":{"updated":{$ROWS}}}""")
        c.tri(
            "sur-in-response-login-row",
            """{"response":[{"nid":"login\ud800","resCode":"00"}],"cache":{"updated":{$ROWS}}}""",
        )
        c.tri("sur-in-response-key", """{"response":[{"a\udc00":1}],"cache":{"updated":{$ROWS}}}""")
    }

    private fun whitespace(c: Builder) {
        fun spaced(w: String) =
            "{$w\"cache\"$w:$w{$w\"replaced\"$w:$w{$w\"tblFriend\"$w:$w[$w{$w\"friendId\"$w:${w}1$w}$w]$w,$w" +
                "\"userItem\"$w:$w[$w{$w\"itemId\"$w:${w}2$w}$w]$w}$w,$w\"updated\"$w:$w{$w\"userItem\"$w:$w[$w]$w}$w}$w}"
        c.tri("ws-space", spaced(" "))
        c.tri("ws-tab", spaced("\t"))
        c.tri("ws-lf", spaced("\n"))
        c.tri("ws-cr", spaced("\r"))
        c.tri("ws-crlf", spaced("\r\n"))
        c.tri("ws-mixed", spaced(" \t\r\n \n"))
        c.tri("ws-leading", " \t\r\n" + spaced(""))
        c.tri("ws-trailing", spaced("") + " \t\r\n")
        c.tri("ws-bom-start", b(hex("ef bb bf"), spaced("")))
        c.tri("ws-bom-between", b("""{"cache":""", hex("ef bb bf"), """{"updated":{"userItem":[]}}}"""))
        c.tri("ws-bom-trailing", b(spaced(""), hex("ef bb bf")))
        c.tri("ws-vt-between", b("""{"cache":""", 0x0b, """{"updated":{"userItem":[]}}}"""))
        c.tri("ws-vt-start", b(0x0b, spaced("")))
        c.tri("ws-vt-trailing", b(spaced(""), 0x0b))
        c.tri("ws-ff-between", b("""{"cache":""", 0x0c, """{"updated":{"userItem":[]}}}"""))
        c.tri("ws-nbsp-between", b("""{"cache":""", hex("c2 a0"), """{"updated":{"userItem":[]}}}"""))
        c.tri("ws-nbsp-start", b(hex("c2 a0"), spaced("")))
        c.tri("ws-nbsp-trailing", b(spaced(""), hex("c2 a0")))
        c.tri("ws-nbsp-in-literal", b("""{"cache":{"updated":{"userItem":[{"itemId":a""", hex("c2 a0"), """b}]}}}"""))
        c.tri("ws-ideographic-space", b("""{"cache":""", hex("e3 80 80"), """{"updated":{"userItem":[]}}}"""))
        c.tri("ws-nul-between", b("""{"cache":""", 0x00, """{"updated":{"userItem":[]}}}"""))
        c.tri("ws-skipped-vt", b("""{"unk":[1,""", 0x0b, """2],"cache":{"updated":{$ROWS}}}"""))
        c.tri("ws-in-string-kept", kept(b("\" \t a b \"")))
    }

    private fun topLevel(c: Builder) {
        val body = """{"cache":{"updated":{$ROWS}}}"""
        c.tri("top-ok", body)
        c.tri("top-empty-object", "{}")
        c.tri("top-trailing-newline", body + "\n")
        c.tri("top-trailing-text", "$body x")
        c.tri("top-trailing-comma", "$body,")
        c.tri("top-second-object", body + body)
        c.tri("top-second-object-spaced", "$body $body")
        c.tri("top-extra-brace", "$body}")
        c.tri("top-extra-bracket", "$body]")
        c.tri("top-empty-body", "")
        c.tri("top-whitespace-only", " \n\t")
        c.tri("top-array", "[]")
        c.tri("top-array-of-object", "[$body]")
        c.tri("top-null", "null")
        c.tri("top-string", "\"x\"")
        c.tri("top-number", "1")
        c.tri("top-true", "true")
        c.tri("top-literal", "abc")
        c.tri("top-open-only", "{")
        c.tri("top-open-key", "{\"cache\"")
        c.tri("top-open-colon", "{\"cache\":")
        c.tri("top-open-value", "{\"cache\":{")
        c.tri("top-truncated", body.dropLast(3))
        c.tri("top-truncated-in-string", "{\"cache\":{\"updated\":{\"userItem\":[{\"itemId\":\"ab")
        c.tri("top-trailing-nul", b(body, 0x00))
        c.tri("top-trailing-garbage-byte", b(body, 0xff))
    }

    private fun nesting(c: Builder) {
        fun keptTree(n: Int) = """{"cache":{"updated":{"userItem":[${nest(n)}]}}}"""
        fun skippedBody(n: Int) = """{"unk":[${nest(n)}],"cache":{"updated":{$ROWS}}}"""
        fun friendKept(n: Int) = """{"cache":{"replaced":{"tblFriend":[${nest(n)}]}}}"""
        fun pair(name: String, path: String, ok: Int, text: (Int) -> String) {
            c.add("nest-$name-last-ok", path, text(ok).toByteArray())
            c.add("nest-$name-first-refused", path, text(ok + 1).toByteArray())
        }
        pair("tree-kept", TREE, Nesting.TREE_KEPT, ::keptTree)
        pair("tree-skipped", TREE, Nesting.TREE_SKIPPED, ::skippedBody)
        pair("login-kept", LOGIN, Nesting.LOGIN_KEPT, ::keptTree)
        for ((reader, path) in listOf("login" to LOGIN, "friend" to FRIEND)) {
            for (n in listOf(Nesting.TREE_SKIPPED, Nesting.TREE_SKIPPED + 1, Nesting.STREAM_SKIPPED_PROBED)) {
                c.add("nest-$reader-skipped-$n", path, skippedBody(n).toByteArray())
            }
        }
        pair("friend-kept", FRIEND, Nesting.FRIEND_KEPT, ::friendKept)
        fun objects(n: Int) = "{\"a\":".repeat(n) + "1" + "}".repeat(n)
        fun mixed(n: Int) = "[{\"a\":".repeat(n) + "1" + "}]".repeat(n)
        for ((path, ok) in listOf(
            TREE to Nesting.TREE_KEPT,
            LOGIN to Nesting.LOGIN_KEPT,
            FRIEND to Nesting.FRIEND_KEPT,
        )) {
            val reader = path.substringBefore('/')
            val array = if (path == FRIEND) "replaced\":{\"tblFriend" else "updated\":{\"userItem"
            for (n in listOf(ok / 2 + 1)) {
                c.add("nest-$reader-objects-$n", path, """{"cache":{"$array":[${objects(n)}]}}}""".toByteArray())
                c.add("nest-$reader-mixed-$n", path, """{"cache":{"$array":[${mixed(n)}]}}}""".toByteArray())
            }
        }
        c.tri("nest-unclosed-skipped", "{\"unk\":" + "[".repeat(50) + ",\"cache\":{\"updated\":{$ROWS}}}")
        c.tri("nest-extra-close-skipped", "{\"unk\":[1]],\"cache\":{\"updated\":{$ROWS}}}")
    }

    private fun skippedValues(c: Builder) {
        val bad = listOf(
            "missing-comma" to "[1 2]",
            "missing-comma-object" to """{"a":1 "b":2}""",
            "missing-colon" to """{"a" 1}""",
            "double-colon" to """{"a"::1}""",
            "trailing-comma-array" to "[1,]",
            "trailing-comma-object" to """{"a":1,}""",
            "leading-comma" to "[,1]",
            "empty-element" to "[1,,2]",
            "bracket-mismatch" to "[1}",
            "bracket-mismatch-object" to """{"a":1]""",
            "bad-escape" to "\"a\\xb\"",
            "short-unicode" to "\"a\\u12\"",
            "raw-control" to "\"a\u0001b\"",
            "bad-literal" to "[1 x]",
            "bad-literal-char" to "[@]",
            "bad-literal-quote" to "[a\"b]",
            "unterminated-string" to "\"abc",
            "unterminated-array" to "[1,2",
            "unquoted-key" to "{a:1}",
            "number-key" to "{1:1}",
            "single-quote" to "'a'",
            "valid" to """{"a":[1,{"b":null}],"c":"d"}""",
        )
        for ((slug, text) in bad) {
            c.tri("skip-top-$slug", """{"unk":$text,"cache":{"updated":{$ROWS}}}""")
            c.tri("skip-cache-$slug", """{"cache":{"unk":$text,"updated":{$ROWS}}}""")
            c.tri("skip-section-$slug", """{"cache":{"updated":{"unk":$text,$ROWS}}}""")
        }
        c.tri("skip-after-body", """{"cache":{"updated":{$ROWS}},"unk":[1 2]}""")
        c.tri("skip-section-last", """{"cache":{"updated":{$ROWS,"unk":[1,]}}}""")
        c.tri("skip-unknown-section", """{"cache":{"unknown":{"a":[1 2]},"updated":{$ROWS}}}""")
        c.tri("skip-key-with-bad-escape", """{"cache":{"updated":{$ROWS}},"un\xk":1}""")
    }

    private fun invalidUtf8(c: Builder) {
        val sequences = listOf(
            "c3", "e3-81", "f0-9f-98", "80", "c0-af", "c1-bf", "ed-a0-80", "ed-bf-bf", "ed-9f-bf", "f4-90-80-80",
            "f5-80-80-80",
            "f8-88-80-80-80",
            "ff",
            "fe",
            "e3-81-41",
            "f0-9f-41-41",
            "e0-80-80",
            "e0-9f-bf",
            "f0-80-80-80",
            "f0-8f-bf-bf", "c3-c3-a9", "e3-e3-81-82", "80-80", "ed-a0-80-ed-b0-80",
            "c3-a9", "e3-81-82", "f0-9f-98-80", "f4-8f-bf-bf", "ef-bf-bd",
        )
        for (slug in sequences) {
            val raw = hex(slug.replace('-', ' '))
            c.tri("utf8-value-$slug", kept(b("\"a", raw, "b\"")))
            if (slug in listOf("c3", "e3-81", "ed-a0-80", "ff", "f0-9f-98")) {
                c.tri(
                    "utf8-value-end-$slug",
                    kept(b("\"a", raw, "\"")),
                )
            }
        }
        for (slug in listOf("c3", "ed-a0-80", "ff", "f0-9f-98")) {
            val raw = hex(slug.replace('-', ' '))
            c.tri("utf8-key-$slug", b("""{"cache":{"updated":{"userItem":[{"k""", raw, """x":1}]}}}"""))
            c.tri("utf8-literal-$slug", kept(b("a", raw, "b")))
            c.tri("utf8-skipped-$slug", skipped(b("\"a", raw, "b\"")))
            c.tri("utf8-table-name-$slug", b("""{"cache":{"updated":{"t""", raw, """":[{"itemId":1}]}}}"""))
        }
        c.tri("utf8-between-tokens", b("""{"cache":{"updated":{"userItem":[{"itemId":1}]}}}""", hex("c3")))
        c.tri("utf8-in-response", b("""{"response":[{"a":"""", hex("e3 81"), """"}],"cache":{"updated":{$ROWS}}}"""))
        c.tri("utf8-in-userid", b("""{"cache":{"replaced":{"userItem":[{"userId":"1""", hex("ff"), """"}]}}}"""))
        c.tri("utf8-bom-in-string", kept(b("\"a", hex("ef bb bf"), "b\"")))
        c.tri("utf8-overlong-slash", kept(b("\"a", hex("c0 af"), "b\"")))
        c.tri("utf8-supplementary", kept(b("\"", hex("f0 9f 98 80"), hex("f0 9f 8f bf"), "\"")))
    }

    private fun decoding(c: Builder) {
        val plain = BASE.toByteArray(Charsets.UTF_8)
        val half = plain.size / 2
        fun add(name: String, body: ByteArray, encoding: String?) = c.tri("dec-$name", body, encoding)
        add("null", plain, null)
        add("empty-header", plain, "")
        add("identity", plain, "identity")
        add("identity-upper", plain, "IDENTITY")
        add("identity-spaces", plain, "  identity  ")
        add("identity-twice", plain, "identity, identity")
        add("comma-only", plain, ",")
        add("unknown-br", plain, "br")
        add("unknown-compress", plain, "compress")
        add("unknown-q", gzip(plain), "gzip;q=1")
        add("unknown-with-gzip", gzip(plain), "gzip, br")
        add("identity-with-gzip-body", gzip(plain), "identity")
        add("gzip-valid", gzip(plain), "gzip")
        add("gzip-mixed-case", gzip(plain), "GZip")
        add("gzip-spaces", gzip(plain), "  gzip ")
        add("gzip-trailing-comma", gzip(plain), "gzip,")
        add("gzip-leading-comma", gzip(plain), ",gzip")
        add("x-gzip", gzip(plain), "x-gzip")
        add("x-gzip-upper", gzip(plain), "X-GZIP")
        add(
            "gzip-jdk-header",
            java.io.ByteArrayOutputStream().also { o ->
                java.util.zip.GZIPOutputStream(o).use {
                    it.write(
                        plain,
                    )
                }
            }.toByteArray(),
            "gzip",
        )
        add("gzip-truncated", gzip(plain).let { it.copyOf(it.size - 10) }, "gzip")
        add("gzip-truncated-trailer", gzip(plain).let { it.copyOf(it.size - 3) }, "gzip")
        add("gzip-truncated-header", gzip(plain).copyOf(6), "gzip")
        add("gzip-bad-crc", gzip(plain).also { it[it.size - 8] = (it[it.size - 8].toInt() xor 1).toByte() }, "gzip")
        add("gzip-bad-size", gzip(plain).also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }, "gzip")
        add("gzip-bad-magic", gzip(plain).also { it[0] = 0x1e }, "gzip")
        add("gzip-bad-method", gzip(plain).also { it[2] = 7 }, "gzip")
        add("gzip-trailing-bytes", b(gzip(plain), "trailing"), "gzip")
        add("gzip-trailing-zeros", b(gzip(plain), ByteArray(4)), "gzip")
        add("gzip-two-members", b(gzip(plain.copyOf(half)), gzip(plain.copyOfRange(half, plain.size))), "gzip")
        add(
            "gzip-two-members-second-bad",
            b(gzip(plain.copyOf(half)), gzip(plain.copyOfRange(half, plain.size)).let { it.copyOf(it.size - 10) }),
            "gzip",
        )
        add("gzip-empty-member", b(gzip(ByteArray(0)), gzip(plain)), "gzip")
        add("gzip-of-empty", gzip(ByteArray(0)), "gzip")
        add(
            "gzip-with-name",
            b(
                hex("1f 8b 08 08 00 00 00 00 00 ff"),
                "a.json",
                0,
                rawDeflate(plain),
                le32(CRC32().also { it.update(plain) }.value),
                le32(plain.size.toLong()),
            ),
            "gzip",
        )
        add(
            "gzip-stored-block",
            b(
                hex("1f 8b 08 00 00 00 00 00 00 ff 01"),
                le16(plain.size),
                le16(plain.size.inv() and 0xffff),
                plain,
                le32(CRC32().also { it.update(plain) }.value),
                le32(plain.size.toLong()),
            ),
            "gzip",
        )
        add("zlib-valid", zlib(plain), "zlib")
        add("zlib-level0", zlib(plain, 0), "zlib")
        add("zlib-bad-adler", zlib(plain).also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }, "zlib")
        add("zlib-truncated", zlib(plain).let { it.copyOf(it.size - 6) }, "zlib")
        add("zlib-truncated-adler", zlib(plain).let { it.copyOf(it.size - 2) }, "zlib")
        add("zlib-bad-header", zlib(plain).also { it[1] = (it[1].toInt() xor 1).toByte() }, "zlib")
        add("zlib-trailing-bytes", b(zlib(plain), "trailing"), "zlib")
        add("zlib-raw-body", rawDeflate(plain), "zlib")
        add("deflate-zlib-header", zlib(plain), "deflate")
        add(
            "deflate-zlib-bad-adler",
            zlib(plain).also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() },
            "deflate",
        )
        add("deflate-zlib-truncated", zlib(plain).let { it.copyOf(it.size - 6) }, "deflate")
        add("deflate-raw", rawDeflate(plain), "deflate")
        add("deflate-raw-upper", rawDeflate(plain), "DEFLATE")
        add("deflate-raw-truncated", rawDeflate(plain).let { it.copyOf(it.size - 4) }, "deflate")
        add("deflate-raw-trailing-bytes", b(rawDeflate(plain), "trailing"), "deflate")
        add("deflate-raw-level0", rawDeflate(plain, 0), "deflate")
        add("deflate-raw-level1", rawDeflate(plain, 1), "deflate")
        add("deflate-gzip-body", gzip(plain), "deflate")
        add("deflate-raw-looks-like-zlib", rawLookingLikeZlib(plain), "deflate")
        add("deflate-raw-looks-like-zlib-gzip-hdr", b(rawLookingLikeZlib(plain)), "gzip")
        add("deflate-corrupt-block-type", hex("ff ff ff ff ff ff"), "deflate")
        add(
            "deflate-corrupt-middle",
            rawDeflate(plain).also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0x55).toByte() },
            "deflate",
        )
        add(
            "deflate-corrupt-zlib-middle",
            zlib(plain).also { it[it.size / 2] = (it[it.size / 2].toInt() xor 0x55).toByte() },
            "deflate",
        )
        add("deflate-text-body", plain, "deflate")
        add("deflate-one-byte", hex("78"), "deflate")
        add("deflate-two-byte-zlib-header-only", hex("78 9c"), "deflate")
        add("deflate-empty-final-block", hex("03 00"), "deflate")
        add("two-gzip-then-deflate", zlib(gzip(plain)), "gzip, deflate")
        add("two-deflate-then-gzip", gzip(zlib(plain)), "deflate, gzip")
        add("two-wrong-order", zlib(gzip(plain)), "deflate, gzip")
        add("two-identity-gzip", gzip(plain), "identity, gzip")
        add("two-gzip-identity", gzip(plain), "gzip, identity")
        add("two-gzip-gzip", gzip(gzip(plain)), "gzip, gzip")
        add("three-layers", rawDeflate(zlib(gzip(plain))), "gzip, zlib, deflate")
        add("two-with-empty-token", gzip(plain), "gzip, ,")
        add("empty-gzip", ByteArray(0), "gzip")
        add("empty-x-gzip", ByteArray(0), "x-gzip")
        add("empty-zlib", ByteArray(0), "zlib")
        add("empty-deflate", ByteArray(0), "deflate")
        add("empty-identity", ByteArray(0), "identity")
        add("empty-null", ByteArray(0), null)
        add("empty-two", ByteArray(0), "gzip, deflate")
        add("empty-unknown", ByteArray(0), "br")
        add("deflate-of-empty", rawDeflate(ByteArray(0)), "deflate")
        add("zlib-of-empty", zlib(ByteArray(0)), "zlib")
        add("deflate-of-whitespace", rawDeflate(" ".toByteArray()), "deflate")
        add("gzip-of-array", gzip("[1]".toByteArray()), "gzip")
        add("deflate-of-bad-json", rawDeflate("{\"a\":".toByteArray()), "deflate")
        add(
            "deflate-split-utf8",
            rawDeflate(b("""{"cache":{"updated":{"userItem":[{"itemId":"""", hex("f0 9f 98 80"), """"}]}}}""")),
            "deflate",
        )
    }

    private fun le16(value: Int) = byteArrayOf(value.toByte(), (value shr 8).toByte())

    private fun rawLookingLikeZlib(data: ByteArray): ByteArray {
        val first = 29
        require(data.size > first)
        val rest = data.size - first
        return b(
            hex("08 1d 00 e2 ff"),
            data.copyOf(first),
            0x01,
            le16(rest),
            le16(rest.inv() and 0xffff),
            data.copyOfRange(first, data.size),
        )
    }

    private fun padded(size: Int): ByteArray {
        val head = """{"unk":""""
        val tail = """","cache":{"updated":{"userItem":[{"itemId":1}]}}}"""
        val fill = size - head.length - tail.length
        require(fill > 0)
        val out = ByteArray(size)
        val prefix = head.toByteArray()
        val suffix = tail.toByteArray()
        System.arraycopy(prefix, 0, out, 0, prefix.size)
        java.util.Arrays.fill(out, prefix.size, prefix.size + fill, 'x'.code.toByte())
        System.arraycopy(suffix, 0, out, prefix.size + fill, suffix.size)
        return out
    }

    private fun rustEdges(c: Builder) {
        val plain = BASE.toByteArray(Charsets.UTF_8)
        fun stored(data: ByteArray, final: Boolean) =
            b(if (final) 1 else 0, le16(data.size), le16(data.size.inv() and 0xffff), data)
        val split = 60
        val fdict = b(hex("08 3c 00 c3 ff"), plain.copyOf(split), stored(plain.copyOfRange(split, plain.size), true))
        c.add("rs-zlib-fdict-raw-valid-deflate", TREE, fdict, "deflate")
        c.add("rs-zlib-fdict-raw-valid-zlib", TREE, fdict, "zlib")
        c.add("rs-zlib-fdict-short", TREE, hex("08 3c 00 c3"), "deflate")
        val wide = 28
        val cinfo8 = b(hex("88 1c 00 e3 ff"), plain.copyOf(wide), stored(plain.copyOfRange(wide, plain.size), true))
        c.add("rs-zlib-cinfo8-raw-valid-deflate", TREE, cinfo8, "deflate")
        c.add("rs-zlib-cinfo8-raw-valid-zlib", TREE, cinfo8, "zlib")
        c.add(
            "rs-deflate-distance-at-start",
            "follower/list",
            hex("53 50 50 a8 56 4a 54 b2 52 02 32 94 6a 01"),
            "deflate",
        )
        c.add(
            "rs-deflate-distance-too-far",
            "follower/list",
            hex("53 50 50 a8 56 4a 54 b2 52 02 b2 94 6a 01"),
            "deflate",
        )
        for ((slug, space) in listOf(
            "1c" to "\u001c", "1f" to "\u001f", "85" to "\u0085", "a0" to "\u00a0", "3000" to "\u3000",
            "2007" to "\u2007", "200b" to "\u200b", "2028" to "\u2028", "feff" to "\ufeff",
        )) {
            c.add("rs-encoding-space-$slug", TREE, gzip(plain), "${space}gzip$space")
        }
        val header = hex("1f 8b 08 02 00 00 00 00 00 ff")
        val headerCrc = (CRC32().also { it.update(header) }.value and 0xffff).toInt()
        fun member(head: ByteArray) =
            b(head, rawDeflate(plain), le32(CRC32().also { it.update(plain) }.value), le32(plain.size.toLong()))
        c.add("rs-gzip-fhcrc-ok", TREE, member(b(header, le16(headerCrc))), "gzip")
        c.add("rs-gzip-fhcrc-bad", TREE, member(b(header, le16(headerCrc xor 1))), "gzip")
        c.add("rs-gzip-fextra", TREE, member(b(hex("1f 8b 08 04 00 00 00 00 00 ff"), le16(3), "abc")), "gzip")
        c.add("rs-gzip-fcomment", TREE, member(b(hex("1f 8b 08 10 00 00 00 00 00 ff"), "note", 0)), "gzip")
        c.add("rs-gzip-trailing-partial-header", TREE, b(gzip(plain), hex("1f 8b 08")), "gzip")
        c.add("rs-gzip-trailing-header-only", TREE, b(gzip(plain), hex("1f 8b 08 00 00 00 00 00 00 ff")), "gzip")
        val surrogateKeys = listOf(
            "escaped-pair-then-raw" to "{\"\\ud83d\\ude00\":1,\"\ud83d\ude00\":2}",
            "two-lone" to """{"\ud800":1,"\udc00":2}""",
            "same-lone" to """{"\ud800":1,"\ud800":2}""",
            "lone-then-raw-pair" to "{\"\\ud83d\ud83d\ude00\":1}",
            "pair-then-lone-low" to """{"a":"\ud83d\ude00\ude00"}""",
        )
        for ((slug, text) in surrogateKeys) c.add("rs-keys-$slug", "follower/list", text.toByteArray(Charsets.UTF_8))
        fun objects(n: Int) = "{\"a\":".repeat(n) + "1" + "}".repeat(n)
        for (n in listOf(Nesting.TREE_SKIPPED + 2, Nesting.TREE_SKIPPED + 3)) {
            c.add(
                "rs-nest-skipped-objects-$n",
                TREE,
                b("""{"unk":""", objects(n - 1), ""","cache":{"updated":{$ROWS}}}"""),
            )
        }
        for (slug in listOf("c3", "e3-81", "e3", "f0-9f-98", "f0-9f", "f0", "f4-8f", "f4-90", "f5", "e0-80", "ed-a0")) {
            c.add("rs-utf8-near-end-$slug", "follower/list", b("{\"a\":b", hex(slug.replace('-', ' ')), "}"))
        }
    }

    private class Bits {
        private val out = ByteArrayOutputStream()
        private var acc = 0
        private var count = 0

        fun put(value: Int, n: Int): Bits {
            for (i in 0 until n) bit((value shr i) and 1)
            return this
        }

        fun code(bits: String): Bits {
            for (ch in bits) bit(ch - '0')
            return this
        }

        fun align(): Bits {
            if (count > 0) flush()
            return this
        }

        fun raw(bytes: ByteArray): Bits {
            align()
            out.write(bytes)
            return this
        }

        fun bytes(): ByteArray = align().out.toByteArray()

        private fun bit(b: Int) {
            acc = acc or (b shl count)
            count++
            if (count == 8) flush()
        }

        private fun flush() {
            out.write(acc)
            acc = 0
            count = 0
        }
    }

    private class Alphabet(val lengths: Map<Int, Int>, val codes: Map<Int, String>)

    private val CODES_A = Alphabet(mapOf(18 to 1, 1 to 2, 16 to 2), mapOf(18 to "0", 1 to "10", 16 to "11"))
    private val CODES_INCOMPLETE = Alphabet(mapOf(18 to 1, 1 to 2), mapOf(18 to "0", 1 to "10"))
    private val CODES_OVERSUBSCRIBED = Alphabet(mapOf(0 to 1, 1 to 1, 18 to 1), mapOf(18 to "0", 1 to "1"))
    private val CODES_C =
        Alphabet(mapOf(1 to 2, 2 to 2, 17 to 2, 18 to 2), mapOf(1 to "00", 2 to "01", 17 to "10", 18 to "11"))
    private val CODE_ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)

    private fun Bits.dynamic(nlen: Int, ndist: Int, alphabet: Alphabet): Bits {
        put(1, 1).put(2, 2).put(nlen - 257, 5).put(ndist - 1, 5)
        val count = maxOf(4, CODE_ORDER.indexOfLast { (alphabet.lengths[it] ?: 0) != 0 } + 1)
        put(count - 4, 4)
        for (i in 0 until count) put(alphabet.lengths[CODE_ORDER[i]] ?: 0, 3)
        return this
    }

    private fun Bits.symbol(alphabet: Alphabet, symbol: Int, extra: Int = 0): Bits {
        code(requireNotNull(alphabet.codes[symbol]) { "symbol $symbol" })
        when (symbol) {
            16 -> put(extra, 2)
            17 -> put(extra, 3)
            18 -> put(extra, 7)
        }
        return this
    }

    private fun Bits.zeros(alphabet: Alphabet, n: Int): Bits {
        var left = n
        while (left >= 11) {
            val run = minOf(left, 138)
            symbol(alphabet, 18, run - 11)
            left -= run
        }
        if (left >= 3) {
            symbol(alphabet, 17, left - 3)
            left = 0
        }
        require(left == 0) { "zeros $n" }
        return this
    }

    private fun Bits.lengths(alphabet: Alphabet, values: IntArray): Bits {
        var at = 0
        while (at < values.size) {
            if (values[at] == 0) {
                var end = at
                while (end < values.size && values[end] == 0) end++
                zeros(alphabet, end - at)
                at = end
            } else {
                symbol(alphabet, values[at])
                at++
            }
        }
        return this
    }

    private fun lens(nlen: Int, lit: Map<Int, Int>, dist: List<Int>): IntArray =
        IntArray(nlen + dist.size) { if (it < nlen) lit[it] ?: 0 else dist[it - nlen] }

    private fun fixedLiteral(byte: Int): String = Integer.toBinaryString(0x30 + byte).padStart(8, '0')

    private fun inflaterChecks(c: Builder) {
        val plain = BASE.toByteArray(Charsets.UTF_8)
        val prefix = b(0, le16(plain.size), le16(plain.size.inv() and 0xffff), plain)
        val space = 32
        val tab = 9
        val newline = 10
        val eob = 256
        val simple = mapOf(space to 1, eob to 1)
        fun add(name: String, stream: ByteArray, output: ByteArray) {
            c.add("rs-infl-$name-raw", TREE, stream, "deflate")
            c.add("rs-infl-$name-raw-friend", FRIEND, stream, "deflate")
            val adler = java.util.zip.Adler32().also { it.update(output) }.value
            val be = ByteArray(4) { (adler shr (24 - 8 * it)).toByte() }
            c.add("rs-infl-$name-zlib", TREE, b(hex("78 9c"), stream, be), "zlib")
            val crc = CRC32().also { it.update(output) }.value
            c.add(
                "rs-infl-$name-gzip",
                TREE,
                b(hex("1f 8b 08 00 00 00 00 00 00 ff"), stream, le32(crc), le32(output.size.toLong())),
                "gzip",
            )
        }
        fun block(name: String, tail: String, bits: Bits) = add(name, b(prefix, bits.bytes()), b(plain, tail))

        block(
            "dynamic-valid",
            " ",
            Bits().dynamic(257, 1, CODES_A).lengths(CODES_A, lens(257, simple, listOf(1))).code("0").code("1"),
        )
        block(
            "codelen-incomplete",
            " ",
            Bits().dynamic(257, 1, CODES_INCOMPLETE).lengths(
                CODES_INCOMPLETE,
                lens(257, simple, listOf(1)),
            ).code("0").code("1"),
        )
        block(
            "codelen-oversubscribed",
            " ",
            Bits().dynamic(257, 1, CODES_OVERSUBSCRIBED).lengths(
                CODES_OVERSUBSCRIBED,
                lens(257, simple, listOf(1)),
            ).code("0").code("1"),
        )
        block("codelen-all-zero", " ", Bits().dynamic(257, 1, Alphabet(emptyMap(), emptyMap())).code("00000000"))
        block(
            "lit-incomplete",
            " ",
            Bits().dynamic(257, 1, CODES_C).lengths(CODES_C, lens(257, mapOf(space to 1, eob to 2), listOf(1))).code(
                "0",
            ).code("10"),
        )
        block(
            "lit-oversubscribed",
            "\u0009",
            Bits().dynamic(257, 1, CODES_C).lengths(
                CODES_C,
                lens(257, mapOf(tab to 2, newline to 2, space to 1, eob to 2), listOf(1)),
            ).code("10").code("00"),
        )
        block(
            "dist-incomplete",
            " ",
            Bits().dynamic(257, 2, CODES_C).lengths(CODES_C, lens(257, simple, listOf(1, 2))).code("0").code("1"),
        )
        block(
            "dist-oversubscribed",
            " ",
            Bits().dynamic(257, 3, CODES_C).lengths(CODES_C, lens(257, simple, listOf(1, 1, 1))).code("0").code("1"),
        )
        block(
            "dist-single-code-valid",
            "    ",
            Bits().dynamic(258, 1, CODES_C).lengths(
                CODES_C,
                lens(258, mapOf(space to 1, eob to 2, 257 to 2), listOf(1)),
            )
                .code("0").code("11").code("0").code("10"),
        )
        block(
            "hlit-287",
            " ",
            Bits().dynamic(287, 1, CODES_C).lengths(CODES_C, lens(287, simple, listOf(1))).code("0").code("1"),
        )
        block(
            "hlit-286-valid",
            " ",
            Bits().dynamic(286, 1, CODES_C).lengths(CODES_C, lens(286, simple, listOf(1))).code("0").code("1"),
        )
        block(
            "hdist-31",
            " ",
            Bits().dynamic(257, 31, CODES_C).lengths(
                CODES_C,
                lens(257, simple, listOf(1) + List(30) { 0 }),
            ).code("0").code("1"),
        )
        block(
            "hdist-30-valid",
            " ",
            Bits().dynamic(257, 30, CODES_C).lengths(
                CODES_C,
                lens(257, simple, listOf(1) + List(29) { 0 }),
            ).code("0").code("1"),
        )
        block(
            "repeat16-first",
            " ",
            Bits().dynamic(257, 1, CODES_A).symbol(CODES_A, 16, 0).zeros(CODES_A, 29).symbol(CODES_A, 1)
                .zeros(CODES_A, 223).symbol(CODES_A, 1).symbol(CODES_A, 1).code("0").code("1"),
        )
        block(
            "repeat-overrun",
            " ",
            Bits().dynamic(257, 1, CODES_A).lengths(
                CODES_A,
                lens(257, simple, emptyList()),
            ).symbol(CODES_A, 16, 0).code("0").code("1"),
        )
        block(
            "missing-eob",
            " ",
            Bits().dynamic(257, 1, CODES_C).lengths(CODES_C, lens(257, mapOf(space to 1, tab to 1), listOf(1))).code(
                "0",
            ).code("1"),
        )
        fun fixed() = Bits().put(1, 1).put(1, 2).code(fixedLiteral(space))
        block("fixed-valid", "    ", fixed().code("0000001").code("00000").code("0000000"))
        block("fixed-symbol-286", "    ", fixed().code("11000110").code("00000").code("0000000"))
        block("fixed-symbol-287", "    ", fixed().code("11000111").code("00000").code("0000000"))
        block("fixed-distance-30", "    ", fixed().code("0000001").code("11110").code("0000000"))
        block("fixed-distance-31", "    ", fixed().code("0000001").code("11111").code("0000000"))
        block("block-type-3", "", Bits().put(1, 1).put(3, 2))
        block(
            "stored-nlen-mismatch",
            "     ",
            Bits().put(1, 1).put(0, 2).raw(b(le16(5), le16(5.inv() and 0xffff xor 1), "     ")),
        )
        val lead = "   {\"a\":\""
        val rest = b("\",", BASE.substring(1))
        fun distance(name: String, extra: Int, copied: ByteArray) {
            val bits = Bits().put(0, 1).put(1, 2)
            for (ch in lead) bits.code(fixedLiteral(ch.code))
            bits.code("0000001").code("00110").put(extra, 2).code("0000000").put(1, 1).put(0, 2)
                .raw(b(le16(rest.size), le16(rest.size.inv() and 0xffff), rest))
            add(name, bits.bytes(), b(lead, copied, rest))
        }
        distance("distance-in-range", 0, "   ".toByteArray())
        distance("distance-too-far", 1, b(0, "  "))
    }

    private fun decodedLimit(c: Builder) {
        val max = BodyDecoder.MAX_DECODED
        for ((suffix, path) in listOf("tree" to TREE, "login" to LOGIN)) {
            c.add("limit-exact-deflate-$suffix", path, rawDeflate(padded(max)), "deflate")
            c.add("limit-over-deflate-$suffix", path, rawDeflate(padded(max + 1)), "deflate")
        }
        c.add("limit-exact-gzip-tree", TREE, gzip(padded(max)), "gzip")
        c.add("limit-over-gzip-tree", TREE, gzip(padded(max + 1)), "gzip")
    }

    private class Node {
        val children = LinkedHashMap<String, Node>()
        var first: Node? = null
        var leaf = false
    }

    private fun viewBody(paths: List<String>): String {
        val root = Node()
        for (path in paths) {
            var node = root
            for (segment in path.split('.')) {
                val isFirst = segment.endsWith("[0]")
                node = node.children.getOrPut(segment.removeSuffix("[0]")) { Node() }
                if (isFirst) node = node.first ?: Node().also { node.first = it }
            }
            node.leaf = true
        }
        fun render(node: Node, depth: Int): String {
            if (node.leaf) return """{"v":$depth,"w":"x","u":[1,2]}"""
            val parts = node.children.map { (key, child) ->
                val inner = child.first?.let { first ->
                    "[" + render(first, depth + 1) + ",{\"second\":1},[2]]"
                } ?: render(child, depth + 1)
                "\"$key\":$inner"
            } + listOf("\"zz\":{\"n\":$depth}", "\"zy\":[1,2]")
            return parts.joinToString(",", "{", "}")
        }
        return render(root, 0)
    }

    private fun viewTable(c: Builder) {
        val whole =
            """{"response":[{"a":1}],"cache":{"updated":{"userGame":[{"userId":"1"}]},"serverTime":1},"other":{"x":[1,2]}}"""
        for ((path, paths) in CaptureView.TABLE) {
            val slug = if (path == CaptureView.DEFAULT) "default" else path.replace('/', '-')
            val apiPath = if (path == CaptureView.DEFAULT) TREE else path
            c.add(
                "view-table-$slug",
                apiPath,
                (if (CaptureView.WHOLE in paths) whole else viewBody(paths)).toByteArray(),
            )
        }
        c.add(
            "view-table-default-second-path",
            "gacha/draw",
            viewBody(CaptureView.TABLE.getValue(CaptureView.DEFAULT)).toByteArray(),
        )
        c.add(
            "view-table-default-login",
            LOGIN,
            viewBody(CaptureView.TABLE.getValue(CaptureView.DEFAULT)).toByteArray(),
        )
        c.add(
            "view-table-default-friend",
            FRIEND,
            viewBody(CaptureView.TABLE.getValue(CaptureView.DEFAULT)).toByteArray(),
        )
        c.add(
            "view-table-near-path",
            "battle/result2",
            viewBody(CaptureView.TABLE.getValue("battle/result")).toByteArray(),
        )
        c.add(
            "view-table-upper-path",
            "Battle/result",
            viewBody(CaptureView.TABLE.getValue("battle/result")).toByteArray(),
        )
        c.add(
            "view-table-path-with-slash-prefix",
            "battle/setup/",
            viewBody(CaptureView.TABLE.getValue("battle/setup")).toByteArray(),
        )
        c.add(
            "view-table-account-path",
            "NetmarbleService/GetToken",
            viewBody(CaptureView.TABLE.getValue(CaptureView.DEFAULT)).toByteArray(),
        )
        c.add(
            "view-table-account-prefix-upper",
            "netmarbleuserdataservice/x",
            viewBody(CaptureView.TABLE.getValue(CaptureView.DEFAULT)).toByteArray(),
        )
        c.add("view-table-empty-path", "", """{"cache":{"updated":{"userGame":[{"userId":"1"}]}}}""".toByteArray())

        val wrong = listOf(
            "response-number" to """{"response":5,"cache":{"updated":{"userGame":[{"userId":"1"}]}}}""",
            "response-string" to """{"response":"s","cache":{"updated":{"userGame":[{"userId":"1"}]}}}""",
            "response-null" to """{"response":null}""",
            "response-object" to """{"response":{"success":{"resultDropInfos":[1]}}}""",
            "response-empty" to """{"response":[]}""",
            "response-first-number" to """{"response":[5,{"success":{"resultDropInfos":[1]}}]}""",
            "response-first-null" to """{"response":[null,{"success":{"resultDropInfos":[1]}}]}""",
            "response-first-array" to """{"response":[[1],{"success":{"resultDropInfos":[1]}}]}""",
            "response-several" to
                """{"response":[{"success":{"resultDropInfos":[1],"phaseClearQp":2,"zz":3}},{"success":{"resultDropInfos":[9]}},7]}""",
            "success-number" to """{"response":[{"success":3}]}""",
            "success-array" to """{"response":[{"success":[1]}]}""",
            "success-null" to """{"response":[{"success":null}]}""",
            "success-fields-wrong" to
                """{"response":[{"success":{"resultDropInfos":5,"phaseClearQp":"s","firstClearRewardQp":null,"oldUserGame":[1],"myDeck":3}}]}""",
            "deck-svts-wrong" to """{"response":[{"success":{"myDeck":{"svts":"x","other":1}}}]}""",
            "deck-array" to """{"response":[{"success":{"myDeck":[1,2]}}]}""",
            "cache-string" to """{"cache":"text","response":[{"success":{"resultDropInfos":[1]}}]}""",
            "cache-array" to """{"cache":[1,2]}""",
            "cache-null" to """{"cache":null}""",
            "cache-number" to """{"cache":5}""",
            "cache-missing" to """{"response":[{"success":{"phaseClearQp":2}}]}""",
            "updated-number" to """{"cache":{"updated":5,"replaced":{"userGame":[{"userId":"1"}]}}}""",
            "updated-string" to """{"cache":{"updated":"s"}}""",
            "updated-array" to """{"cache":{"updated":[1,2]}}""",
            "updated-null" to """{"cache":{"updated":null}}""",
            "updated-tables-wrong" to
                """{"cache":{"updated":{"userGame":5,"userItem":"s","userSvt":null,"userQuest":{"a":1},"userFollower":[1],"battle":[1,2],"userBattle":{"x":1}}}}""",
            "replaced-tables-wrong" to
                """{"cache":{"replaced":{"userGame":true,"userItem":[1],"userSvt":{"a":[1]}}}}""",
            "deleted-tables-wrong" to """{"cache":{"deleted":{"userGame":false,"userItem":["s"]}}}""",
            "siblings-only" to
                """{"cache":{"updated":{"userShop":[{"id":1}]},"replaced":{"userShop":[{"id":1}]},"serverTime":5},"extra":[1]}""",
            "deep-in-primitive-slot" to
                """{"cache":{"updated":{"userGame":[{"userId":"1","deep":{"a":[{"b":1}]}}]}}}""",
            "follower-rows" to
                """{"cache":{"updated":{"userFollower":[{"userId":"1","a":1},{"userId":"2"}],"userGame":[{"userId":"3"}]}}}""",
            "follower-wrong" to """{"cache":{"updated":{"userFollower":"x"}}}""",
        )
        for ((slug, text) in wrong) {
            for (path in listOf(TREE, "battle/result", "follower/list")) {
                c.add("view-wrong-$slug-${path.replace('/', '-')}", path, text.toByteArray())
            }
        }
        c.add("view-follower-list-top-array", "follower/list", "[1]".toByteArray())
        c.add("view-follower-list-bad-json", "follower/list", """{"a":""".toByteArray())
        c.add(
            "view-follower-list-deep",
            "follower/list",
            """{"a":${nest(200)},"cache":{"updated":{"userFollower":[{"userId":"1"}]}}}""".toByteArray(),
        )
        c.add(
            "view-follower-list-literals",
            "follower/list",
            """{"a":abc,"b":01,"c":1.50,"d":-0,"cache":{"updated":{"userFollower":[{"userId":1E+05}]}}}"""
                .toByteArray(),
        )
        c.add(
            "view-follower-list-escapes",
            "follower/list",
            b("""{"a":"\ud800\u00E9\/\u0001","b":"x""", 1, """y","\ud800":1}"""),
        )
        c.add(
            "view-follower-list-dup",
            "follower/list",
            """{"a":1,"b":2,"a":3,"cache":{"updated":{"userFollower":[{"u":1,"u":2}]}}}""".toByteArray(),
        )
        c.add(
            "view-follower-list-utf8",
            "follower/list",
            b("""{"a":"x""", hex("c3"), """y","b":"""", hex("ed a0 80"), """"}"""),
        )
    }

    private fun sectionsAndShapes(c: Builder) {
        c.tri("sec-no-cache", """{"response":[{"nid":"home"}],"unk":1}""")
        c.tri("sec-cache-empty", """{"cache":{}}""")
        c.tri("sec-cache-null", """{"cache":null}""")
        c.tri("sec-cache-string", """{"cache":"x"}""")
        c.tri("sec-cache-array", """{"cache":[1]}""")
        c.tri("sec-cache-number", """{"cache":5}""")
        c.tri("sec-cache-true", """{"cache":true}""")
        c.tri("sec-cache-empty-array", """{"cache":[]}""")
        c.tri("sec-cache-empty-string", """{"cache":""}""")
        c.tri("sec-cache-object-rows", """{"cache":{"replaced":{},"updated":{},"deleted":{}}}""")
        c.tri("sec-cache-unknown-sections", """{"cache":{"other":{"userItem":[{"itemId":1}]},"updated":{$ROWS}}}""")
        for (section in listOf("replaced", "updated", "deleted")) {
            val rows = """"userItem":[{"itemId":1}],"userSvt":[{"svtId":2,"num":3}]"""
            c.tri("sec-$section-rows", """{"cache":{"$section":{$rows}}}""")
            for ((slug, value) in listOf(
                "string" to "\"x\"",
                "array" to "[1]",
                "number" to "5",
                "null" to "null",
                "true" to "true",
                "empty-array" to "[]",
            )) {
                c.tri("sec-$section-$slug", """{"cache":{"$section":$value,"updated":{$ROWS}}}""")
            }
            for ((slug, value) in listOf(
                "string" to "\"x\"",
                "object" to "{\"a\":[1]}",
                "null" to "null",
                "array" to "[{\"id\":1}]",
            )) {
                c.tri(
                    "sec-$section-table-$slug",
                    """{"cache":{"$section":{"userItem":$value,"userSvt":[{"svtId":2}]}}}""",
                )
            }
            for ((slug, value) in listOf(
                "array" to "[{\"userId\":\"9\",\"a\":1}]",
                "string" to "\"x\"",
                "object" to "{\"a\":[1]}",
                "null" to "null",
            )) {
                c.tri(
                    "sec-$section-other-user-game-$slug",
                    """{"cache":{"$section":{"otherUserGame":$value,"userItem":[{"itemId":1}]}}}""",
                )
            }
        }
        for (table in listOf("userFollower", "userRecommendFollower")) {
            for ((slug, value) in listOf(
                "array" to "[{\"userId\":\"9\"}]",
                "string" to "\"x\"",
                "object" to "{\"a\":1}",
                "null" to "null",
            )) {
                c.tri("sec-updated-${table.lowercase()}-$slug", """{"cache":{"updated":{"$table":$value,$ROWS}}}""")
                c.tri("sec-replaced-${table.lowercase()}-$slug", """{"cache":{"replaced":{"$table":$value,$ROWS}}}""")
            }
        }
        c.tri(
            "sec-other-tables-all",
            """{"cache":{"replaced":{"otherUserGame":[{"a":1}],"userFollower":[{"a":2}],"userRecommendFollower":[{"a":3}],$ROWS}}}""",
        )
        c.tri(
            "sec-other-tables-rows-nested",
            """{"cache":{"updated":{"otherUserGame":[{"a":{"b":[1,{"c":2}]}},[3],"s",null],$ROWS}}}""",
        )
        c.tri(
            "sec-other-tables-case",
            """{"cache":{"updated":{"OtherUserGame":[{"a":1}],"otheruserGame":[{"a":1}],$ROWS}}}""",
        )

        for ((slug, value) in listOf(
            "number" to "1800000000", "number-float" to "1.5", "string" to "\"1800000000\"",
            "null" to "null", "object" to "{\"a\":1}", "array" to "[1,2]", "true" to "true",
            "big" to "12345678901234567890123", "exp" to "1E+05",
        )) {
            c.tri("sec-servertime-$slug", """{"cache":{"updated":{$ROWS},"serverTime":$value}}""")
        }
        c.tri("sec-servertime-missing", """{"cache":{"updated":{$ROWS}}}""")
        c.tri("sec-servertime-only", """{"cache":{"serverTime":7}}""")
        c.tri("sec-servertime-top-level", """{"serverTime":7,"cache":{"updated":{$ROWS}}}""")
        c.tri("sec-servertime-in-section", """{"cache":{"updated":{$ROWS,"serverTime":7}}}""")

        for ((slug, value) in listOf(
            "string" to "\"x\"",
            "object" to "{\"a\":1}",
            "rows-not-objects" to "[1,\"s\",null,[2]]",
        )) {
            c.tri("sec-updated-value-$slug", """{"cache":{"updated":{"userItem":$value}}}""")
            c.tri("sec-deleted-value-$slug", """{"cache":{"deleted":{"userItem":$value}}}""")
        }
        c.tri(
            "sec-table-order",
            """{"cache":{"replaced":{"b":[1],"a":[2],"c":[3]},"updated":{"z":[1],"y":[2]},"deleted":{"q":[1],"p":[2]}}}""",
        )
        c.tri(
            "sec-table-names-odd",
            """{"cache":{"replaced":{"":[1],"a b":[2],"é":[3],"a\"b":[4],"a\\b":[5],"a\/b":[6]}}}""",
        )
        c.tri("sec-table-names-control", b("""{"cache":{"replaced":{"a""", 1, """b":[1],"c\n":[2]}}}"""))
        c.tri(
            "sec-rows-numbers",
            """{"cache":{"replaced":{"t":[1,1.0,1.50,-0,1E5,1e-5,0.1,12345678901234567890,1.7976931348623157E308,5e-324]}}}""",
        )
        c.tri(
            "sec-rows-strings",
            """{"cache":{"replaced":{"t":["a","\u00e9","\"","\\","\/","\u0000","\u007f","\u2028","😀",""]}}}""",
        )
        c.tri("sec-rows-keywords", """{"cache":{"replaced":{"t":[true,false,null,{"a":null,"b":true}]}}}""")
        c.tri("sec-rows-nested-empty", """{"cache":{"replaced":{"t":[[],{},[[]],[{}],{"a":{}},{"a":[]}]}}}""")
        c.tri(
            "sec-rows-big-number-key-order",
            """{"cache":{"replaced":{"t":[{"z":1,"a":2,"m":3,"A":4,"1":5,"":6}]}}}""",
        )
        c.tri(
            "sec-many-tables",
            "{\"cache\":{\"replaced\":{" + (0 until 12).joinToString(",") { "\"t$it\":[$it]" } + "}}}",
        )
        c.tri(
            "sec-large-rows",
            "{\"cache\":{\"updated\":{\"userItem\":[" + (0 until 40).joinToString(",") {
                "{\"itemId\":$it,\"num\":${it * 7}}"
            } + "]}}}",
        )
        c.tri(
            "sec-response-array-with-cache",
            """{"response":[{"nid":"home","resCode":"00"}],"cache":{"updated":{$ROWS}}}""",
        )
        c.tri("sec-response-not-array", """{"response":"x","cache":{"updated":{$ROWS}}}""")
        c.tri("sec-response-object", """{"response":{"a":1},"cache":{"updated":{$ROWS}}}""")
        c.tri("sec-response-null", """{"response":null,"cache":{"updated":{$ROWS}}}""")
        c.tri("sec-response-missing-cache-after", """{"cache":{"updated":{$ROWS}},"response":[{"nid":"home"}]}""")
        c.tri("sec-unknown-top-keys", """{"a":1,"b":[1,2],"c":{"d":null},"cache":{"updated":{$ROWS}},"e":"x"}""")
        c.tri("sec-cache-key-case", """{"Cache":{"updated":{$ROWS}},"CACHE":{"updated":{$ROWS}}}""")
        c.tri("sec-cache-key-escaped", """{"\u0063ache":{"updated":{$ROWS}}}""")
        c.tri("sec-section-key-escaped", """{"cache":{"\u0075pdated":{$ROWS}}}""")
        c.tri("sec-cache-key-escaped-wrong", """{"\u0063ache":"x","cache2":1}""")
        c.tri(
            "sec-userid-routing",
            """{"cache":{"replaced":{"userGame":[{"userId":"7001"}],"userItem":[{"userId":"7001","itemId":1}]},"updated":{"userItem":[{"userId":"7002","itemId":1}]},"deleted":{"userItem":[{"userId":"7001","itemId":2}]}}}""",
        )
    }

    private fun loginCases(c: Builder) {
        fun login(name: String, text: String) = c.add("login-$name", LOGIN, text.toByteArray(Charsets.UTF_8))
        val ok = """{"nid":"login","resCode":"00"}"""
        val cache = """"cache":{"replaced":{"userGame":[{"userId":"1"}],"userItem":[{"itemId":1}]},"updated":{$ROWS}}"""
        login("success-own-user-game", """{"response":[$ok],$cache}""")
        login("success-own-user-game-after", """{$cache,"response":[$ok]}""")
        login("success-no-user-game", """{"response":[$ok],"cache":{"replaced":{"userItem":[{"itemId":1}]}}}""")
        login("success-user-game-empty", """{"response":[$ok],"cache":{"replaced":{"userGame":[]}}}""")
        login("success-user-game-not-objects", """{"response":[$ok],"cache":{"replaced":{"userGame":[1,"x",null]}}}""")
        login("success-user-game-mixed", """{"response":[$ok],"cache":{"replaced":{"userGame":[1,{"userId":"2"}]}}}""")
        login("success-user-game-object", """{"response":[$ok],"cache":{"replaced":{"userGame":{"userId":"1"}}}}""")
        login("success-user-game-string", """{"response":[$ok],"cache":{"replaced":{"userGame":"x"}}}""")
        login(
            "success-user-game-in-updated",
            """{"response":[$ok],"cache":{"updated":{"userGame":[{"userId":"1"}]}}}""",
        )
        login(
            "success-user-game-two-rows",
            """{"response":[$ok],"cache":{"replaced":{"userGame":[{"userId":"1"},{"userId":"2"}]}}}""",
        )
        login(
            "success-user-game-twice",
            """{"response":[$ok],"cache":{"replaced":{"userGame":[{"userId":"1"}],"userGame":[{"userId":"2"}]}}}""",
        )
        login(
            "success-user-game-twice-wrong-last",
            """{"response":[$ok],"cache":{"replaced":{"userGame":[{"userId":"1"}],"userGame":"x"}}}""",
        )
        login("success-no-cache", """{"response":[$ok]}""")
        login("success-cache-null", """{"response":[$ok],"cache":null}""")
        login("success-cache-empty", """{"response":[$ok],"cache":{}}""")
        login("fail-rescode", """{"response":[{"nid":"login","resCode":"99"}],$cache}""")
        login("fail-nid", """{"response":[{"nid":"home","resCode":"00"}],$cache}""")
        login("fail-rescode-missing", """{"response":[{"nid":"login"}],$cache}""")
        login("fail-nid-missing", """{"response":[{"resCode":"00"}],$cache}""")
        login("rescode-number", """{"response":[{"nid":"login","resCode":0}],$cache}""")
        login("rescode-number-two", """{"response":[{"nid":"login","resCode":00}],$cache}""")
        login("rescode-literal", """{"response":[{"nid":"login","resCode":abc}],$cache}""")
        login("rescode-null", """{"response":[{"nid":"login","resCode":null}],$cache}""")
        login("rescode-object", """{"response":[{"nid":"login","resCode":{"a":1}}],$cache}""")
        login("nid-object", """{"response":[{"nid":{"a":1},"resCode":"00"}],$cache}""")
        login("nid-array", """{"response":[{"nid":["login"],"resCode":"00"}],$cache}""")
        login("nid-escaped", """{"response":[{"nid":"log\u0069n","resCode":"\u0030\u0030"}],$cache}""")
        login("response-rows-not-objects", """{"response":[1,"x",null,[2],$ok],$cache}""")
        login("response-second-row-ok", """{"response":[{"nid":"home","resCode":"00"},$ok],$cache}""")
        login("response-two-logins", """{"response":[{"nid":"login","resCode":"99"},$ok],$cache}""")
        login(
            "response-extra-fields",
            """{"response":[{"nid":"login","resCode":"00","success":{"a":[1,2,{"b":null}]},"x":1.50}],$cache}""",
        )
        login(
            "response-big-numbers",
            """{"response":[{"nid":"login","resCode":"00","n":12345678901234567890123,"f":1E+05,"z":-0}],$cache}""",
        )
        login("response-literals", """{"response":[{"nid":"login","resCode":"00","a":abc,"b":01,"c":NaN}],$cache}""")
        login(
            "response-escapes",
            """{"response":[{"nid":"login","resCode":"00","t":"\u00e9\n\"\\\/\u0001\ud83d\ude00"}],$cache}""",
        )
        login("response-lone-surrogate", """{"response":[{"nid":"login","resCode":"00","t":"\ud800"}],$cache}""")
        login("response-dup-keys", """{"response":[{"nid":"login","resCode":"00","a":1,"a":2,"nid":"login"}],$cache}""")
        login("response-dup-keys-nid-last", """{"response":[{"nid":"login","resCode":"00","nid":"home"}],$cache}""")
        login("response-empty", """{"response":[],$cache}""")
        login("response-missing", """{$cache}""")
        login("response-string", """{"response":"x",$cache}""")
        login("response-object", """{"response":{"nid":"login","resCode":"00"},$cache}""")
        login("response-number", """{"response":5,$cache}""")
        login("response-null", """{"response":null,$cache}""")
        login("response-true", """{"response":true,$cache}""")
        login("response-twice", """{"response":[{"nid":"login","resCode":"99"}],"response":[$ok],$cache}""")
        login("response-twice-array-then-string", """{"response":[$ok],"response":"x",$cache}""")
        login("response-twice-string-then-array", """{"response":"x","response":[$ok],$cache}""")
        login("response-twice-array-then-null", """{"response":[$ok],"response":null,$cache}""")
        login(
            "response-twice-success-then-fail",
            """{"response":[$ok],"response":[{"nid":"login","resCode":"99"}],$cache}""",
        )
        login("response-key-escaped", """{"\u0072esponse":[$ok],$cache}""")
        login("response-deep", """{"response":[$ok,{"a":${nest(300)}}],$cache}""")
        login("response-unicode", """{"response":[{"nid":"login","resCode":"00","name":"한글 日本語 😀"}],$cache}""")
        login(
            "response-large",
            """{"response":[$ok,""" + (0 until 40).joinToString(",") { "{\"i\":$it,\"s\":\"v$it\"}" } + """],$cache}""",
        )
        login(
            "unknown-keys-everywhere",
            """{"a":1,"response":[$ok],"b":[1,{"c":2}],"cache":{"x":1,"replaced":{"userGame":[{"userId":"1"}],"y":[1]},"updated":{$ROWS},"serverTime":5,"z":{}},"d":null}""",
        )
        login(
            "sections-tables-in-every-section",
            """{"response":[$ok],"cache":{"replaced":{"userGame":[{"userId":"1"}],"userItem":[{"itemId":1}]},"updated":{"userItem":[{"itemId":2}],"userSvt":[{"svtId":3}]},"deleted":{"userItem":[{"itemId":1}]},"serverTime":1800000000}}""",
        )

        val kinds = listOf(
            "string" to "\"x\"",
            "array" to "[1]",
            "empty-array" to "[]",
            "number" to "5",
            "true" to "true",
            "false" to "false",
            "null" to "null", "empty-string" to "\"\"", "object-ok" to "{}",
        )
        for ((slug, value) in kinds) {
            login("guard-cache-$slug", """{"response":[$ok],"cache":$value}""")
            login("guard-cache-$slug-after", """{"cache":$value,"response":[$ok]}""")
            if (slug !in listOf("string", "array", "number", "true", "null", "object-ok")) continue
            for (section in listOf("replaced", "updated", "deleted")) {
                login(
                    "guard-$section-$slug",
                    """{"response":[$ok],"cache":{"$section":$value,"replaced":{"userGame":[{"userId":"1"}]}}}""",
                )
            }
            for (section in listOf("replaced", "updated", "deleted")) {
                for (table in listOf(
                    "otherUserGame",
                    "userFollower",
                    "userRecommendFollower",
                )) {
                    login(
                        "guard-$section-${table.lowercase()}-$slug",
                        """{"response":[$ok],"cache":{"$section":{"$table":$value,"userItem":[{"itemId":1}]},"replaced":{"userGame":[{"userId":"1"}]}}}""",
                    )
                }
            }
        }
        val own = """"replaced":{"userGame":[{"userId":"1"}]}"""
        login("guard-cache-escaped-key", """{"response":[$ok],"\u0063ache":"x",$own}""")
        login("guard-cache-escaped-key-ok", """{"response":[$ok],"\u0063ache":{$own}}""")
        login("guard-cache-escaped-key-then-plain", """{"response":[$ok],"\u0063ache":"x","cache":{$own}}""")
        login("guard-cache-plain-then-escaped-key", """{"response":[$ok],"cache":{$own},"\u0063ache":"x"}""")
        login("guard-cache-partly-escaped", """{"response":[$ok],"cac\u0068e":[1]}""")
        login("guard-section-escaped-key", """{"response":[$ok],"cache":{"\u0072eplaced":"x","updated":{$ROWS}}}""")
        login(
            "guard-section-escaped-key-ok",
            """{"response":[$ok],"cache":{"\u0072eplaced":{"userGame":[{"userId":"1"}]}}}""",
        )
        login(
            "guard-table-escaped-key",
            """{"response":[$ok],"cache":{"replaced":{"\u006fherUserGame":"x","userGame":[{"userId":"1"}]}}}""",
        )
        login(
            "guard-table-escaped-key-array",
            """{"response":[$ok],"cache":{"updated":{"\u006fherUserGame":[{"a":1}],$ROWS}}}""",
        )
        login("guard-cache-slash-escape-key", """{"response":[$ok],"cache\/":"x","cache":{$own}}""")
        login("guard-cache-colon-spaced", """{"response":[$ok],"cache" : "x","cache":{$own}}""")
        login("guard-cache-newline-colon", "{\"response\":[$ok],\"cache\"\n:\n\"x\"}")
        login("guard-cache-tab-colon", "{\"response\":[$ok],\"cache\"\t:\t[1]}")
        login("guard-cache-cr-colon", "{\"response\":[$ok],\"cache\"\r:\r5}")
        login("guard-nested-cache-key", """{"response":[$ok],"x":{"cache":"y"},"cache":{$own}}""")
        login("guard-cache-in-section", """{"response":[$ok],"cache":{"cache":"x",$own}}""")
        login("guard-cache-in-array", """{"response":[$ok],"x":[{"cache":"y"}],"cache":{$own}}""")
        login("guard-cache-key-in-string", """{"response":[$ok],"x":"\"cache\":5","cache":{$own}}""")
        login("guard-key-in-string-with-escaped-quote", """{"response":[$ok],"x":"a\\","cache":"y"}""")
        login("guard-key-64-bytes", """{"response":[$ok],"${"k".repeat(64)}":"x","cache":{$own}}""")
        login("guard-key-65-bytes", """{"response":[$ok],"${"k".repeat(65)}":"x","cache":{$own}}""")
        login("guard-key-long-cache-prefix", """{"response":[$ok],"cache${"x".repeat(70)}":"x","cache":{$own}}""")
        login("guard-key-non-ascii", """{"response":[$ok],"é":"x","cache":{$own}}""")
        login(
            "guard-cache-wrong-with-rows-after",
            """{"response":[$ok],"cache":"x","replaced":{"userGame":[{"userId":"1"}]}}""",
        )
        login(
            "guard-deep-tables-ignored",
            """{"response":[$ok],"cache":{"updated":{"userItem":[{"a":{"cache":"x"}}]},$own}}""",
        )
        login(
            "guard-other-table-rows-deep",
            """{"response":[$ok],"cache":{"updated":{"otherUserGame":[{"a":[[{"b":{"c":"d"}}]]}],$ROWS},$own}}""",
        )
        login(
            "guard-other-table-after-string",
            """{"response":[$ok],"cache":{"updated":{"otherUserGame":"x","userFollower":[{"a":1}],$ROWS},$own}}""",
        )
        login("guard-chunk-boundary-key", """{"response":[$ok],"pad":"${"p".repeat(16380)}","cache":"x"}""")
        login("guard-key-ends-body", """{"response":[$ok],"cache"""")
        login("guard-key-ends-body-colon", """{"response":[$ok],"cache":""")
        login("guard-key-wrong-then-eof", """{"response":[$ok],"cache":"x"""")
    }

    private fun friendCases(c: Builder) {
        fun friend(name: String, text: String) = c.add("friend-$name", FRIEND, text.toByteArray(Charsets.UTF_8))
        val own = listOf(
            "userGame",
            "userItem",
            "userSvt",
            "userSvtCollection",
            "userQuest",
            "userEquip",
            "userEvent",
            "userCommandCode",
        )
        friend(
            "roster",
            """{"cache":{"replaced":{"tblFriend":[{"userId":"1","friendId":"2"},{"userId":"2","friendId":"1"}]},"updated":{"otherUserGame":[{"userId":"2","userName":"F"}],"userItem":[{"userId":"1","itemId":1}]},"serverTime":9}}""",
        )
        for (section in listOf("replaced", "updated", "deleted")) {
            friend(
                "tbl-friend-$section",
                """{"cache":{"$section":{"tblFriend":[{"userId":"1","friendId":"2"},{"friendId":"3","a":[1,{"b":2}]}]}}}""",
            )
            friend(
                "other-user-game-$section",
                """{"cache":{"$section":{"otherUserGame":[{"userId":"2","userName":"F"},{"userId":"3"}]}}}""",
            )
            friend("tbl-friend-$section-empty", """{"cache":{"$section":{"tblFriend":[],"otherUserGame":[]}}}""")
            friend("section-$section-only", """{"cache":{"$section":{}}}""")
            for ((slug, value) in listOf(
                "string" to "\"x\"",
                "object" to "{\"a\":1}",
                "number" to "5",
                "null" to "null",
                "true" to "true",
            )) {
                friend("tbl-friend-$section-$slug", """{"cache":{"$section":{"tblFriend":$value}}}""")
                friend("other-user-game-$section-$slug", """{"cache":{"$section":{"otherUserGame":$value}}}""")
                friend("section-$section-$slug", """{"cache":{"$section":$value}}""")
            }
            for (table in own) {
                friend(
                    "own-$section-${table.lowercase()}",
                    """{"cache":{"$section":{"$table":[{"userId":"7001","a":1},{"userId":"7002"}]}}}""",
                )
            }
        }
        val userIds = listOf(
            "string" to "\"7001\"",
            "number" to "7001",
            "number-float" to "70.5",
            "number-big" to "12345678901234567890123",
            "null" to "null",
            "blank" to "\"\"",
            "spaces" to "\"  \"",
            "tab" to "\"\\t\"",
            "true" to "true",
            "object" to "{\"a\":1}",
            "array" to "[1]",
            "literal" to "abc",
            "escaped" to "\"\\u0037001\"",
            "long" to "\"${"9".repeat(50)}\"",
            "surrogate" to "\"\\ud800\"",
            "padded" to "\" 7001 \"",
        )
        for ((slug, value) in userIds) {
            friend(
                "own-userid-$slug",
                """{"cache":{"replaced":{"userGame":[{"userId":$value}]},"updated":{"userItem":[{"userId":$value}]}}}""",
            )
        }
        friend(
            "own-userid-duplicated",
            """{"cache":{"replaced":{"userGame":[{"userId":"7001"},{"userId":"7001"},{"userId":"7002"},{"userId":"7001"}]}}}""",
        )
        friend(
            "own-userid-duplicated-number-string",
            """{"cache":{"replaced":{"userGame":[{"userId":7001},{"userId":"7001"}]}}}""",
        )
        friend("own-userid-key-twice", """{"cache":{"replaced":{"userGame":[{"userId":"1","userId":"2"}]}}}""")
        friend("own-userid-nested-only", """{"cache":{"replaced":{"userGame":[{"a":{"userId":"5"}}]}}}""")
        friend("own-userid-missing", """{"cache":{"replaced":{"userGame":[{"a":1},{}]}}}""")
        friend(
            "own-rows-not-objects",
            """{"cache":{"replaced":{"userGame":[1,"x",null,[{"userId":"1"}],true,{"userId":"2"}]}}}""",
        )
        friend("own-rows-empty", """{"cache":{"replaced":{"userGame":[]}}}""")
        friend("own-table-not-array", """{"cache":{"replaced":{"userGame":"x"}}}""")
        friend("own-table-object", """{"cache":{"replaced":{"userGame":{"userId":"1"}}}}""")
        friend("own-table-null", """{"cache":{"replaced":{"userGame":null}}}""")
        friend(
            "own-table-twice",
            """{"cache":{"replaced":{"userGame":[{"userId":"1"}],"userGame":[{"userId":"2"}]}}}""",
        )
        friend("own-table-twice-wrong-last", """{"cache":{"replaced":{"userGame":[{"userId":"1"}],"userGame":"x"}}}""")
        friend(
            "own-table-order",
            """{"cache":{"replaced":{"userItem":[{"userId":"1"}],"userGame":[{"userId":"2"}],"userCommandCode":[{"userId":"3"}]}}}""",
        )
        friend(
            "own-tables-in-section-order",
            """{"cache":{"updated":{"userCommandCode":[{"userId":"3"}],"tblFriend":[{"friendId":"1"}],"userGame":[{"userId":"2"}],"otherUserGame":[{"userId":"5"}]}}}""",
        )
        friend(
            "own-other-tables-ignored",
            """{"cache":{"updated":{"userShop":[{"id":1}],"userFollower":[{"userId":"1"}],"userRecommendFollower":[{"userId":"2"}]}}}""",
        )
        friend("own-row-deep", """{"cache":{"replaced":{"userGame":[{"userId":"1","a":${nest(100)}}]}}}""")
        friend("own-row-bad-inside", """{"cache":{"replaced":{"userGame":[{"userId":"1","a":[1 2]}]}}}""")
        friend("own-row-literal", """{"cache":{"replaced":{"userGame":[{"userId":"1","a":abc}]}}}""")
        for ((slug, value) in listOf(
            "number" to "1800000000",
            "string" to "\"1800000000\"",
            "null" to "null",
            "object" to "{\"a\":1}",
            "array" to "[1]",
            "true" to "true",
            "float" to "1.5",
            "big" to "12345678901234567890123",
            "literal" to "abc",
            "empty-string" to "\"\"",
            "escaped" to "\"a\\n\\u00e9\"", "exp" to "1E+05", "negative-zero" to "-0",
        )) {
            friend("servertime-$slug", """{"cache":{"replaced":{"tblFriend":[]},"serverTime":$value}}""")
        }
        friend("servertime-missing", """{"cache":{"replaced":{"tblFriend":[]}}}""")
        friend("servertime-twice", """{"cache":{"replaced":{"tblFriend":[]},"serverTime":1,"serverTime":2}}""")
        friend(
            "servertime-twice-null-last",
            """{"cache":{"replaced":{"tblFriend":[]},"serverTime":1,"serverTime":null}}""",
        )
        friend(
            "servertime-twice-object-last",
            """{"cache":{"replaced":{"tblFriend":[]},"serverTime":1,"serverTime":{"a":1}}}""",
        )
        friend("servertime-first", """{"cache":{"serverTime":7,"replaced":{"tblFriend":[]}}}""")
        friend("servertime-only", """{"cache":{"serverTime":7}}""")
        friend("cache-string", """{"cache":"x"}""")
        friend("cache-array", """{"cache":[1]}""")
        friend("cache-null", """{"cache":null}""")
        friend("cache-number", """{"cache":5}""")
        friend("cache-missing", """{"a":1}""")
        friend("cache-empty", """{"cache":{}}""")
        friend(
            "cache-twice",
            """{"cache":{"replaced":{"tblFriend":[{"friendId":"1"}]}},"cache":{"updated":{"tblFriend":[{"friendId":"2"}]}}}""",
        )
        friend("cache-twice-string-last", """{"cache":{"replaced":{"tblFriend":[{"friendId":"1"}]}},"cache":"x"}""")
        friend("cache-twice-string-first", """{"cache":"x","cache":{"replaced":{"tblFriend":[{"friendId":"1"}]}}}""")
        friend(
            "section-twice",
            """{"cache":{"replaced":{"tblFriend":[{"friendId":"1"}]},"replaced":{"tblFriend":[{"friendId":"2"}]}}}""",
        )
        friend(
            "section-twice-string-last",
            """{"cache":{"replaced":{"tblFriend":[{"friendId":"1"}]},"replaced":"x"}}""",
        )
        friend(
            "section-order",
            """{"cache":{"deleted":{"tblFriend":[{"friendId":"3"}]},"updated":{"tblFriend":[{"friendId":"2"}]},"replaced":{"tblFriend":[{"friendId":"1"}]}}}""",
        )
        friend("unknown-top", """{"a":1,"b":[1,2],"cache":{"replaced":{"tblFriend":[]}},"c":{"d":1}}""")
        friend("unknown-cache", """{"cache":{"a":1,"replaced":{"tblFriend":[]},"b":[1,{"c":2}]}}""")
        friend(
            "unknown-section",
            """{"cache":{"replaced":{"a":1,"tblFriend":[],"b":[1,{"c":2}],"userShop":[{"id":1}]}}}""",
        )
        friend(
            "unknown-section-name",
            """{"cache":{"other":{"tblFriend":[{"friendId":"1"}]},"replaced":{"tblFriend":[]}}}""",
        )
        friend(
            "unknown-row",
            """{"cache":{"replaced":{"tblFriend":[{"friendId":"1","x":{"y":[1,2,{"z":null}]},"n":1.50}]}}}""",
        )
        friend(
            "tbl-friend-rows-not-objects",
            """{"cache":{"replaced":{"tblFriend":[1,"x",null,[2],{"friendId":"1"}]}}}""",
        )
        friend(
            "tbl-friend-rows-numbers",
            """{"cache":{"replaced":{"tblFriend":[{"friendId":1,"n":1.50,"m":12345678901234567890123,"e":1E+05,"z":-0}]}}}""",
        )
        friend(
            "tbl-friend-rows-escapes",
            """{"cache":{"replaced":{"tblFriend":[{"name":"\u00e9\n\"\\\/\u0001😀","k\u0041":1}]}}}""",
        )
        friend("tbl-friend-rows-surrogate", """{"cache":{"replaced":{"tblFriend":[{"name":"\ud800\udc00\ud800"}]}}}""")
        friend("tbl-friend-rows-dup-keys", """{"cache":{"replaced":{"tblFriend":[{"a":1,"b":2,"a":3}]}}}""")
        friend(
            "tbl-friend-large",
            """{"cache":{"replaced":{"tblFriend":[""" + (0 until 120).joinToString(",") {
                "{\"userId\":\"$it\",\"friendId\":\"${it + 1}\"}"
            } + """]}}}""",
        )
        friend(
            "tbl-friend-twice",
            """{"cache":{"replaced":{"tblFriend":[{"friendId":"1"}],"tblFriend":[{"friendId":"2"}]}}}""",
        )
        friend(
            "other-user-game-rows-deep",
            """{"cache":{"updated":{"otherUserGame":[{"userId":"1","a":{"b":[1,{"c":2}]}}]}}}""",
        )
        friend(
            "other-user-game-twice",
            """{"cache":{"updated":{"otherUserGame":[{"userId":"1"}],"otherUserGame":[{"userId":"2"}]}}}""",
        )
        friend(
            "other-user-game-replaced-ignored",
            """{"cache":{"replaced":{"otherUserGame":[{"userId":"1"}],"tblFriend":[]}}}""",
        )
        friend(
            "response-ignored",
            """{"response":[{"nid":"friendTop","resCode":"00"}],"cache":{"replaced":{"tblFriend":[]}}}""",
        )
        friend("response-bad-skipped", """{"response":[1 2],"cache":{"replaced":{"tblFriend":[]}}}""")
    }

    private const val WINDOW = 16384

    private fun streamingRules(c: Builder) {
        fun spaces(n: Int) = " ".repeat(n)
        fun packed(name: String, path: String, text: String) =
            c.add(name, path, rawDeflate(text.toByteArray(Charsets.UTF_8)), "deflate")
        fun nullAt(prefix: String, at: Int, suffix: String) = prefix + spaces(at - prefix.length) + suffix

        val section = """{"cache":{"replaced":"""
        for (back in 0..6) packed("win-friend-section-null-$back", FRIEND, nullAt(section, WINDOW - back, "null}}"))
        val serverTime = """{"cache":{"serverTime":"""
        for (back in 1..5) {
            packed(
                "win-friend-servertime-null-$back",
                FRIEND,
                nullAt(serverTime, WINDOW - back, "null}}"),
            )
        }
        for (back in 3..5) {
            packed(
                "win-friend-servertime-nullx-$back",
                FRIEND,
                nullAt(serverTime, WINDOW - back, "nullx}}"),
            )
        }
        val cache = """{"cache":"""
        for (back in 1..5) packed("win-login-cache-null-$back", LOGIN, nullAt(cache, WINDOW - back, "null}"))

        val long = """{"unk":"""" + "a".repeat(WINDOW + 16) + """","cache":{"replaced":"""
        for (back in 0..5) packed("win-friend-second-window-$back", FRIEND, nullAt(long, 2 * WINDOW - back, "null}}"))

        for (left in listOf(128, 129)) {
            val comma = WINDOW - left
            val head = """{"unk":""" + spaces(comma - 9) + """1,"cache":{"replaced":"""
            val end = if (left == 128) comma + WINDOW else comma + 7 + WINDOW
            for (back in -1..6) {
                packed(
                    "win-friend-refill-$left-${back + 1}",
                    FRIEND,
                    nullAt(head, end - back, "null}}"),
                )
            }
        }

        val hexAt = WINDOW - 3
        val escaped =
            """{"unk":"""" + "a".repeat(hexAt - 10) + "\\u0041" + "b".repeat(40) + """","cache":{"replaced":"""
        for (back in -3..6) {
            packed(
                "win-friend-hex-refill-${back + 3}",
                FRIEND,
                nullAt(escaped, hexAt + WINDOW - back, "null}}"),
            )
        }

        val rows = """"cache":{"updated":{"userItem":[{"itemId":1}]}}"""
        val lenient = listOf(
            "backslash" to b("[", 0x5c, "]"),
            "control" to b("[", 0x01, "]"),
            "colons" to b("[:,:]"),
            "missing-value" to b("""{"a":}"""),
            "bad-escape-in-array" to b("""["a\xb"]"""),
            "short-hex-in-array" to b("""["\u12"]"""),
        )
        for ((slug, value) in lenient) {
            c.add("skip-stream-$slug-login", LOGIN, b("""{"unk":""", value, ",$rows}"))
            c.add("skip-stream-$slug-friend", FRIEND, b("""{"unk":""", value, ",$rows}"))
        }
        fun nestPair(name: String, path: String, ok: Int, text: (Int) -> String) {
            packed("nest-$name-last-ok", path, text(ok))
            packed("nest-$name-first-refused", path, text(ok + 1))
        }
        nestPair("login-response", LOGIN, Nesting.LOGIN_RESPONSE) { n -> """{"response":[${nest(n)}]}""" }
        nestPair("login-servertime", LOGIN, Nesting.LOGIN_SERVER_TIME) { n ->
            """{"cache":{"serverTime":${nest(n)}}}"""
        }
        nestPair("login-discarded-rows", LOGIN, Nesting.LOGIN_DISCARDED_ROWS) { n ->
            """{"cache":{"updated":{"otherUserGame":[${nest(n)}]}}}"""
        }
        nestPair("friend-own-rows", FRIEND, Nesting.FRIEND_OWN_ROWS) { n ->
            """{"cache":{"replaced":{"userGame":[${nest(n)}]}}}"""
        }
        nestPair("friend-validated-rows", FRIEND, Nesting.FRIEND_VALIDATED_ROWS) { n ->
            """{"cache":{"deleted":{"tblFriend":[${nest(n)}]}}}"""
        }

        c.tri("null-table-value", """{"cache":{"updated":{"userItem":null,"userSvt":[{"svtId":1}]}}}""")

        val login = ""","response":[{"nid":"login","resCode":"00"}]}"""
        for (run in listOf(4097, 8193, 20000)) {
            packed(
                "guard-long-run-$run-kept",
                LOGIN,
                """{"cache"""" + spaces(run) + ":" + spaces(3) + """{"updated":{"userItem":[{"a":1}]}}""" + login,
            )
            packed("guard-long-run-$run-renamed", LOGIN, """{"cache"""" + spaces(run) + ":1" + login)
            packed(
                "guard-long-run-$run-section",
                LOGIN,
                """{"cache":{"replaced"""" + spaces(run) + """:"x","updated":{"userItem":[]}}""" + login,
            )
            packed("guard-long-run-$run-colons", LOGIN, """{"cache"""" + spaces(run) + "::{}" + login)
        }
        fun renamedKeys(count: Int) = "{" + "\"cache\":1,".repeat(count) + spaces(16384 - 1 - 10 * count) + """"z":1}"""
        packed("guard-out-array-full", LOGIN, renamedKeys(1024))
        packed("guard-out-array-grows", LOGIN, renamedKeys(1025))
        packed("guard-out-array-stale-at-eof", LOGIN, """{"k"""" + spaces(17408 - 3))
        packed("guard-out-array-past-at-eof", LOGIN, """{"k"""" + spaces(17408 - 2))

        c.tri("probe-one-raw-byte", hex("03"), "deflate")
        c.tri("probe-bad-check", hex("78 9d 03 00"), "deflate")

        val max = BodyDecoder.MAX_DECODED
        for ((suffix, path) in listOf("login" to LOGIN, "friend" to FRIEND)) {
            c.add("limit-exact-gzip-twice-$suffix", path, gzip(gzip(padded(max))), "gzip, gzip")
            c.add("limit-over-gzip-twice-$suffix", path, gzip(gzip(padded(max + 1))), "gzip, gzip")
        }
        val plain = BASE.toByteArray(Charsets.UTF_8)
        val named = b(
            hex("1f 8b 08 08 00 00 00 00 00 ff"),
            ByteArray(max + 1) { 'n'.code.toByte() },
            0,
            rawDeflate(plain),
            le32(CRC32().also { it.update(plain) }.value),
            le32(plain.size.toLong()),
        )
        for ((suffix, path) in listOf("login" to LOGIN, "friend" to FRIEND)) {
            c.add("limit-inner-layer-over-$suffix", path, gzip(gzip(named)), "gzip, gzip, gzip")
        }
    }
}
