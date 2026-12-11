package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// #747
class AccountStateOddTablesTest {
    private val login = "https://x/login/top"
    private val ok = """"response":[{"nid":"login","resCode":"00"}]"""
    private val game = """{"userId":"7"}"""
    private val odd = listOf("""{"a":1}""", "\"s\"", "5", "null", "true", "[1]", "[]", "{}")

    private val previous = AccountState.reduce(
        null,
        login,
        Json.parseToJsonElement(
            """{$ok,"cache":{"replaced":{"userGame":[$game],"userItem":[{"itemId":1,"num":1}],"q":[{"id":1}]},"serverTime":3}}""",
        ).jsonObject,
        1,
    )

    private fun assertSame(text: String, label: String = text) {
        for (before in listOf(null, previous)) {
            val expected = AccountState.reduce(before, login, Json.parseToJsonElement(text).jsonObject, 9)
            val read = AccountState.readLogin(text.byteInputStream(), login)
            assertEquals(expected?.toJson(), read.reducer(before, 9)?.toJson(), label)
            assertEquals(
                AccountRouting.userId(login, Json.parseToJsonElement(text).jsonObject, "cur"),
                AccountRouting.userId(login, read.routing, "cur"),
                label,
            )
            val slow = AccountState.readLogin(
                object : InputStream() {
                    private val bytes = ByteArrayInputStream(text.toByteArray())
                    override fun read() = bytes.read()
                    override fun read(b: ByteArray, off: Int, len: Int) = bytes.read(b, off, minOf(len, 1))
                },
                login,
            )
            assertEquals(expected?.toJson(), slow.reducer(before, 9)?.toJson(), "$label (1 byte)")
        }
    }

    @Test fun anOddOtherPlayersTableIsIgnoredLikeReduce() {
        for (v in odd) {
            for (section in listOf("replaced", "updated", "deleted")) {
                for (table in AccountState.OTHER_PLAYER_TABLES) {
                    val others = """"$table":$v"""
                    val body = if (section ==
                        "replaced"
                    ) {
                        """{$ok,"cache":{"replaced":{"userGame":[$game],$others,"q":[{"id":1}]}}}"""
                    } else {
                        """{$ok,"cache":{"replaced":{"userGame":[$game]},"$section":{$others,"userItem":[{"itemId":2,"num":2}]}}}"""
                    }
                    assertSame(body)
                }
            }
        }
    }

    @Test fun anOddOwnOrUnknownTableIsIgnoredLikeReduce() {
        for (v in odd) {
            assertSame("""{$ok,"cache":{"replaced":{"userGame":[$game],"unknown":$v,"userItem":$v}}}""")
            assertSame(
                """{$ok,"cache":{"replaced":{"userGame":[$game]},"updated":{"unknown":$v,"userItem":$v,"y":[{"id":1}]}}}""",
            )
            assertSame("""{$ok,"cache":{"replaced":{"userGame":[$game]},"deleted":{"unknown":$v,"userItem":$v}}}""")
        }
    }

    @Test fun anOddCacheSectionIsIgnoredLikeReduce() {
        for (v in odd) {
            assertSame("""{$ok,"cache":$v}""")
            assertSame("""{$ok,"cache":{"replaced":$v}}""")
            assertSame("""{$ok,"cache":{"replaced":{"userGame":[$game]},"updated":$v,"deleted":$v,"serverTime":4}}""")
            assertSame("""{"response":$v,"cache":{"replaced":{"userGame":[$game]}}}""")
            assertSame("""{$ok,"cache":{"replaced":{"userGame":[$game]},"serverTime":$v}}""")
        }
    }

    @Test fun rowsThatAreNotObjectsAndKeysThatAreUnknownAreIgnoredLikeReduce() {
        for (v in odd) {
            assertSame(
                """{$ok,"cache":{"replaced":{"userGame":[$game,$v],"q":[$v,1,{"id":1}]},"updated":{"q":[$v,{"id":2}]},"deleted":{"q":[$v]}}}""",
            )
            assertSame("""{$ok,"extra":$v,"cache":{"replaced":{"userGame":[$game]},"extra":$v}}""")
        }
    }

    @Test fun aRepeatedKeyKeepsItsLastValueAsReduceDoes() {
        assertSame("""{$ok,"cache":{"replaced":{"userGame":[$game],"q":[1],"q":"s"}}}""")
        assertSame("""{$ok,"cache":{"replaced":{"userGame":[$game],"q":"s","q":[1]}}}""")
        assertSame("""{$ok,"cache":{"replaced":{"userGame":[$game],"q":[1],"x":[2],"q":"s","q":[3]}}}""")
        assertSame("""{$ok,"cache":{"replaced":{"userGame":[$game]},"updated":{"q":[{"id":1}],"q":"s"}}}""")
    }

    @Test fun aLoginWithOneOddTableStillAppliesTheNormalTables() {
        val text = """{$ok,"cache":{"replaced":{"userGame":[$game],"otherUserGame":"x","userItem":[{"itemId":5,"num":9}]},
            "updated":{"userFollower":{"a":1},"q":[{"id":1,"v":1}]},"deleted":"gone","serverTime":6}}"""
        val state = assertNotNull(AccountState.readLogin(text.byteInputStream(), login).reducer(null, 9))
        assertEquals(setOf("userGame", "userItem", "q"), state.rawTables.keys)
        assertEquals("""[{"itemId":5,"num":9}]""", state.rawTables["userItem"])
        assertEquals(JsonPrimitive(6), state.serverTime)
        assertTrue(AccountState.readLogin(text.byteInputStream(), login).replacesAccount)
    }

    @Test fun theGuardDoesNotTouchNamesDeeperInTheRows() {
        assertSame(
            """{$ok,"cache":{"replaced":{"userGame":[{"userId":"7","cache":"s","otherUserGame":5,"replaced":"t"}],"q":[{"cache":"x"}]}}}""",
        )
        assertSame(
            """{$ok,"cache":{"replaced":{"userGame":[$game],"q":[{"id":1}]},"updated":{"q":[{"id":2,"cache":{"replaced":"s"}}]}}}""",
        )
        assertSame("""{$ok , "cache" : { "replaced" : { "userGame" : [ $game ] , "otherUserGame" : "s" } } }""")
        assertSame(
            """[{$ok,"cache":{"replaced":{"userGame":[$game]}}}]""".let {
                """{"x":$it,$ok,"cache":{"replaced":{"userGame":[$game]}}}"""
            },
        )
        assertSame("""{$ok,"cache":{"replaced":{"userGame":[$game],"q":["a\"b\\","é책"]}}}""")
    }

    private fun guarded(text: String) = LoginShapeGuard(text.byteInputStream()).use {
        String(it.readBytes(), Charsets.UTF_8)
    }

    @Test fun aKeyWrittenWithEscapesIsNeverRenamedByTheGuard() {
        val lookalikes = listOf(
            """{$ok,"c\"ache":"s"}""",
            """{$ok,"cache":{"re\"placed":"s"}}""",
            """{$ok,"cache":{"replaced":{"userGame":[$game],"other\"UserGame":"s","userFollower\\":5}}}""",
            """{$ok,"cache":{"replaced":{"userGame":[$game],"\"otherUserGame":5}}}""",
        )
        for (text in lookalikes) {
            assertEquals(text, guarded(text), text)
            assertSame(text)
        }
        val u = "\\u"
        val spelled = listOf(
            """{$ok,"cac${u}0068e":"s"}""",
            """{$ok,"cache":{"replac${u}0065d":"s"}}""",
            """{$ok,"cache":{"replaced":{"userGame":[$game],"otherUser${u}0047ame":"s"}}}""",
            """{$ok,"cache":{"replaced":{"userGame":[$game]},"updated":{"userFollow${u}0065r":{"a":1}}}}""",
        )
        for (text in spelled) {
            assertEquals(text, guarded(text), text)
            AccountState.reduce(null, login, Json.parseToJsonElement(text).jsonObject, 9)
            assertFailsWith<Exception>(text) { AccountState.readLogin(text.byteInputStream(), login) }
        }
        for (text in listOf(
            """{$ok,"cac${u}0068e":{"replaced":{"userGame":[$game]}}}""",
            """{$ok,"cache":{"replac${u}0065d":{"userGame":[$game]}}}""",
            """{$ok,"cache":{"replaced":{"userGame":[$game],"otherUser${u}0047ame":[{"userId":"3"}]}}}""",
            """{$ok,"cache":{"replaced":{"userGame":[$game]},"updated":{"userFollow${u}0065r":[{"a":1}],"q":[{"id":1}]}}}""",
        )) {
            assertEquals(text, guarded(text), text)
            assertSame(text)
        }
    }

    @Test fun aBodyThatCannotBeParsedStillFails() {
        for (text in listOf(
            """{"cache":{"replaced":""",
            """{$ok,"cache":{"replaced":{"otherUserGame":"x""",
            """{$ok,"cache":"s""",
            """{$ok,"cache":{"replaced":{"userGame":[$game],"otherUserGame":"s"}}""",
            """{$ok,"cache":{"replaced":{"otherUserGame":}}}""",
            """not json""",
        )) {
            assertFailsWith<Exception>(text) { AccountState.readLogin(text.byteInputStream(), login) }
        }
    }
}
