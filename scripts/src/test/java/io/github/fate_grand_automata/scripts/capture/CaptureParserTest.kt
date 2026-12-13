package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CaptureParserTest {
    private val parser = KotlinCaptureParser()
    private fun url(path: String) = "https://${CaptureNames.GAME_HOST}/$path"
    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    private fun rawDeflate(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, Deflater(Deflater.DEFAULT_COMPRESSION, true)).use { it.write(text.toByteArray()) }
        return out.toByteArray()
    }

    private val login = SyntheticAccount.loginBody(megabytes = 0.3, tables = 8)

    private val bodies = listOf(
        "login/top" to login,
        "login/top" to
            """{"response":[{"nid":"login","resCode":"00"}],"cache":{"replaced":{"userItem":[{"userId":"7001","itemId":3,"num":3}]}}}""",
        "login/top" to
            """{"response":[{"nid":"login","resCode":"99"}],"cache":{"replaced":{"userGame":[{"userId":"7001"}]}}}""",
        "login/top" to """{"response":[{"nid":"login","resCode":"00"}]}""",
        "home/top" to
            """{"response":[{"nid":"home","resCode":"00"}],"cache":{"updated":{"userItem":[{"userId":"7001","itemId":100,"num":5},
            {"userId":"7001","itemId":100,"num":6}],"userNew":[{"userId":"7001","newId":1}]},"serverTime":1800000100}}""",
        "present/receive" to
            """{"cache":{"deleted":{"userPresentBox":[{"presentId":1}],"userItem":[{"userId":"7001","itemId":101}]},
            "replaced":{"userPresentBox":[{"presentId":2}],"otherUserGame":[{"userId":"3"}]},"serverTime":null}}""",
        "home/top" to """{"response":[{"nid":"home","resCode":"00"}]}""",
        "gacha/draw" to
            """{"response":"odd","cache":{"replaced":[1],"updated":{"userSvt":"x","userItem":[{"userId":"7001","itemId":7,"num":1}]}}}""",
        "battle/result" to
            """{"response":[{"success":{"resultDropInfos":[{"type":2,"objectId":6001,"num":2}],"myDeck":{"svts":[]}}}],
            "cache":{"updated":{"userSvtCollection":[{"userId":"7001","svtId":100100,"friendship":10}]}}}""",
    )

    private fun reduced(previous: AccountState?, path: String, text: String) =
        AccountState.reduce(previous, url(path), obj(text), 50)

    @Test fun parsedReduceEqualsTheBodyReducerForEveryShape() {
        val previous = assertNotNull(reduced(null, "login/top", login))
        for ((path, text) in bodies) {
            for (before in listOf(null, previous)) {
                for (payload in listOf(text.toByteArray() to null, rawDeflate(text) to "deflate")) {
                    val parsed = assertNotNull(parser.parse(url(path), payload.first, payload.second), "$path $text")
                    val expected = reduced(before, path, text)
                    assertEquals(
                        expected?.toJson(),
                        AccountState.applyParsed(before, url(path), parsed, 50)?.toJson(),
                        "$path $text",
                    )
                }
            }
        }
    }

    @Test fun loginReaderAndParserShareOneReducePath() {
        val previous = reduced(null, "login/top", login)
        for ((path, text) in bodies.filter { it.first == "login/top" }) {
            for (before in listOf(null, previous)) {
                val read = AccountState.readLogin(text.byteInputStream(), url(path))
                val parsed = assertNotNull(parser.parse(url(path), text.toByteArray(), null))
                assertEquals(
                    read.reducer(before, 50)?.toJson(),
                    AccountState.applyParsed(before, url(path), parsed, 50)?.toJson(),
                )
                assertEquals(read.replacesAccount, parsed.replacesAccount)
                assertEquals(read.routing, parsed.view)
            }
        }
        assertTrue(assertNotNull(parser.parse(url("login/top"), login.toByteArray(), null)).replacesAccount)
    }

    @Test fun aBodyWithoutCacheHasNoSectionsAndKeepsThePreviousState() {
        val previous = reduced(null, "login/top", login)
        val parsed =
            assertNotNull(parser.parse(url("home/top"), """{"response":[{"nid":"home"}]}""".toByteArray(), null))
        assertNull(parsed.sections)
        assertNull(parsed.responseText)
        assertSame(previous, AccountState.applyParsed(previous, url("home/top"), parsed, 60))
        val loginParsed = assertNotNull(parser.parse(url("login/top"), """{"response":[]}""".toByteArray(), null))
        assertNull(loginParsed.sections)
    }

    @Test fun responseTextIsForLoginOnlyAndTheStateIsUnchanged() {
        val text = """{"response":[{"nid":"login","resCode":"00"}],"cache":{"replaced":{"userGame":[{"userId":"7001"}]},
            "updated":{"userItem":[{"userId":"7001","itemId":1,"num":2}]}}}"""
        val previous = reduced(null, "login/top", login)
        for (path in listOf("home/top", "present/receive", "battle/result", "gamedata/top")) {
            val parsed = assertNotNull(parser.parse(url(path), text.toByteArray(), null), path)
            assertNull(parsed.responseText, path)
            for (before in listOf(null, previous)) {
                assertEquals(
                    reduced(before, path, text)?.toJson(),
                    AccountState.applyParsed(before, url(path), parsed, 50)?.toJson(),
                    path,
                )
            }
        }
        val loginParsed = assertNotNull(parser.parse(url("login/top"), text.toByteArray(), null))
        assertEquals("""[{"nid":"login","resCode":"00"}]""", loginParsed.responseText)
        assertTrue(loginParsed.replacesAccount)
        assertEquals(
            reduced(null, "login/top", text)?.toJson(),
            AccountState.applyParsed(null, url("login/top"), loginParsed, 50)?.toJson(),
        )
        assertNull(
            AccountState.applyParsed(
                null,
                url("home/top"),
                assertNotNull(parser.parse(url("home/top"), text.toByteArray(), null)),
                50,
            ),
        )
    }

    @Test fun anAccountPathNeverChangesTheState() {
        val previous = reduced(null, "login/top", login)
        val parsed = assertNotNull(
            parser.parse(
                url("NetmarbleService/GetToken"),
                """{"cache":{"replaced":{"userGame":[{"userId":"9"}]}}}""".toByteArray(),
                null,
            ),
        )
        assertSame(previous, AccountState.applyParsed(previous, url("NetmarbleService/GetToken"), parsed, 60))
    }

    @Test fun friendTopViewIsTheStreamedRoster() {
        val text = """{"cache":{"replaced":{"tblFriend":[{"userId":"1","friendId":"2"},{"userId":"2","friendId":"1"}]},
            "updated":{"otherUserGame":[{"userId":"2","userName":"F"}],"userItem":[{"userId":"1","itemId":1}]},"serverTime":9}}"""
        val parsed = assertNotNull(parser.parse(url("friend/top"), rawDeflate(text), "deflate"))
        assertEquals(FriendTopStream.parse(text.byteInputStream()), parsed.view)
        assertFalse(parsed.replacesAccount)
    }

    @Test fun refusedPayloadsAreNull() {
        for (path in listOf("home/top", "login/top", "friend/top")) {
            assertNull(parser.parse(url(path), "[1,2]".toByteArray(), null), path)
            assertNull(parser.parse(url(path), """{"cache":""".toByteArray(), null), path)
            assertNull(parser.parse(url(path), byteArrayOf(1, 2, 3), "deflate"), path)
            assertNull(parser.parse(url(path), ByteArray(0), null), path)
        }
        assertNull(parser.parse(url("home/top"), "{}".toByteArray(), "br"))
    }

    @Test fun viewKeepsOnlyTheListedPaths() {
        val body =
            obj(
                """{"response":[{"success":{"resultDropInfos":[1],"other":2,"myDeck":{"svts":[3],"x":4}}},{"second":1}],
            "cache":{"updated":{"userFollower":[{"a":1}],"userGame":[{"userId":"1"}],"userPresentBox":[{"id":1}]},
            "replaced":{"userSvt":[{"userId":"1"}],"userShop":[{"id":1}]},"serverTime":5},"extra":{"big":[1,2,3]}}""",
            )
        assertEquals(
            obj(
                """{"response":[{"success":{"resultDropInfos":[1],"myDeck":{"svts":[3]}}}],
            "cache":{"updated":{"userFollower":[{"a":1}],"userGame":[{"userId":"1"}]},"replaced":{"userSvt":[{"userId":"1"}]}}}""",
            ),
            CaptureView.cut("battle/result", body),
        )
        assertEquals(
            obj("""{"cache":{"updated":{"userGame":[{"userId":"1"}]},"replaced":{"userSvt":[{"userId":"1"}]}}}"""),
            CaptureView.cut("home/top", body),
        )
        assertSame(body, CaptureView.cut("follower/list", body))
        assertEquals(JsonObject(emptyMap()), CaptureView.cut("home/top", obj("""{"response":[]}""")))
    }

    @Test fun viewKeepsPrimitivesAndNullsContainersOfTheWrongKind() {
        val body = obj("""{"cache":{"updated":[1,2],"replaced":"text","deleted":null},"response":{"success":1}}""")
        assertEquals(
            obj("""{"cache":{"updated":null,"replaced":"text","deleted":null},"response":null}"""),
            CaptureView.cut("battle/result", body),
        )
        assertEquals(obj("""{"response":[]}"""), CaptureView.cut("battle/result", obj("""{"response":[]}""")))
        assertEquals(JsonNull, CaptureView.cut("home/top", obj("""{"cache":[]}"""))["cache"])
    }

    @Test fun viewPathListIsPinned() {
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
        val routing = listOf("replaced", "updated", "deleted").flatMap { s -> own.map { "cache.$s.$it" } }
        assertEquals(
            mapOf(
                "*" to routing,
                "follower/list" to listOf("$"),
                "battle/setup" to routing + listOf("cache.updated.battle", "cache.updated.userBattle"),
                "battle/result" to routing + listOf(
                    "cache.updated.userFollower",
                    "cache.updated.tblUserGame",
                    "cache.updated.battle",
                    "cache.updated.userBattle",
                    "response[0].success.resultDropInfos", "response[0].success.phaseClearQp",
                    "response[0].success.firstClearRewardQp", "response[0].success.oldUserGame",
                    "response[0].success.oldUserSvtCollection", "response[0].success.oldUserSvt",
                    "response[0].success.myDeck.svts",
                ),
            ),
            CaptureView.TABLE,
        )
        assertEquals(listOf("*", "follower/list", "battle/setup", "battle/result"), CaptureView.TABLE.keys.toList())
    }

    @Test fun goldenRoundTripIsExactAndByteStable() {
        val previous = reduced(null, "login/top", login)
        val samples = bodies + ("friend/top" to """{"cache":{"replaced":{"tblFriend":[]},"serverTime":"7"}}""")
        for ((path, body) in samples) {
            val parsed = parser.parse(url(path), body.toByteArray(), null)
            val text = ParsedResponseJson.encode(parsed)
            val back = ParsedResponseJson.decode(text)
            assertEquals(parsed, back, path)
            assertEquals(text, ParsedResponseJson.encode(back), path)
            assertEquals(text, ParsedResponseJson.encode(parser.parse(url(path), body.toByteArray(), null)), path)
            for (before in listOf(null, previous)) {
                assertEquals(
                    parsed?.let { AccountState.applyParsed(before, url(path), it, 70)?.toJson() },
                    back?.let { AccountState.applyParsed(before, url(path), it, 70)?.toJson() },
                    path,
                )
            }
        }
        assertEquals("null", ParsedResponseJson.encode(null))
        assertNull(ParsedResponseJson.decode("null"))
    }

    @Test fun goldenFormatIsPinned() {
        val parsed = parser.parse(
            url("login/top"),
            """{"response":[{"r":"é\n"}],"cache":{"replaced":{"t":[{"a":1.50,"b":"😀"}],"u":{"x":1}},"updated":{"v":[]},"serverTime":12}}"""
                .toByteArray(),
            null,
        )
        assertEquals(
            """{"schema":2,"view":{"cache":{}},"responseText":"[{\"r\":\"é\\n\"}]",""" +
                """"sections":{"replaced":{"t":"[{\"a\":1.50,\"b\":\"😀\"}]"},"updated":{"v":[]},"deleted":{},""" +
                """"serverTime":12},""" +
                """"replacesAccount":false}""",
            ParsedResponseJson.encode(parsed),
        )
        val noCache = parser.parse(url("home/top"), "{}".toByteArray(), null)
        assertEquals(
            """{"schema":2,"view":{},"responseText":null,"sections":null,"replacesAccount":false}""",
            ParsedResponseJson.encode(noCache),
        )
    }

    @Test fun decodeRejectsWhatEncodeCannotWrite() {
        val good = """{"schema":2,"view":{},"responseText":null,"sections":null,"replacesAccount":false}"""
        assertNotNull(ParsedResponseJson.decode(good))
        for (bad in listOf(
            good.replace("\"schema\":2", "\"schema\":1"),
            good.replace("\"replacesAccount\":false", "\"replacesAccount\":\"false\""),
            """{"view":{},"schema":2,"responseText":null,"sections":null,"replacesAccount":false}""",
            good.replace(
                "\"sections\":null",
                """"sections":{"replaced":{"t":[1]},"updated":{},"deleted":{},"serverTime":null}""",
            ),
            good.replace("\"responseText\":null", "\"responseText\":[1]"),
        )) {
            kotlin.test.assertFails(bad) { ParsedResponseJson.decode(bad) }
        }
        val sections = ParsedResponseJson.decode(
            good.replace(
                "\"sections\":null",
                """"sections":{"replaced":{"t":"[1]"},"updated":{"u":[2]},"deleted":{},"serverTime":null}""",
            ),
        )!!.sections!!
        assertEquals(mapOf("t" to "[1]"), sections.replaced)
        assertEquals(mapOf("u" to JsonArray(listOf(Json.parseToJsonElement("2")))), sections.updated)
        assertNull(sections.serverTime)
    }
}
