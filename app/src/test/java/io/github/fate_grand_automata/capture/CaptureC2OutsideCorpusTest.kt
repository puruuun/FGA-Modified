package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountDelta
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.ChangeSource
import io.github.fate_grand_automata.scripts.capture.LoginBreakdown
import io.github.fate_grand_automata.scripts.capture.LoginGrant
import io.github.fate_grand_automata.scripts.capture.OutsidePeriod
import io.github.fate_grand_automata.scripts.capture.add
import io.github.fate_grand_automata.scripts.capture.between
import io.github.fate_grand_automata.scripts.capture.gameDay
import io.github.fate_grand_automata.scripts.capture.of
import io.github.fate_grand_automata.scripts.capture.withLogin
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// docs/design/0027-capture-rust.md, docs/qa/capture-c2.md, #952
internal object OutsideCorpus {
    const val T = 1_800_000_000L
    const val KR = "https://${CaptureNames.GAME_HOST}"
    const val JP = "https://${CaptureNames.JP_HOST}"

    fun kst(day: Int, hour: Int, minute: Int = 0, second: Int = 0) =
        LocalDateTime.of(2026, 11, day, hour, minute, second).toEpochSecond(ZoneOffset.ofHours(9))

    @Suppress("UNCHECKED_CAST")
    val pendingSerializer: KSerializer<Any> by lazy {
        val type = Class.forName("io.github.fate_grand_automata.capture.CaptureOutsideSession\$Pending")
        val companion = type.getDeclaredField("Companion").apply { isAccessible = true }.get(null)
        companion.javaClass.getDeclaredMethod("serializer").apply {
            isAccessible = true
        }.invoke(companion) as KSerializer<Any>
    }

    private val pendingType by lazy {
        Class.forName("io.github.fate_grand_automata.capture.CaptureOutsideSession\$Pending")
    }

    fun decodePending(bytes: ByteArray): Any = bytes.inputStream().use { Json.decodeFromStream(pendingSerializer, it) }

    fun encodePending(value: Any): ByteArray = ByteArrayOutputStream().also {
        Json.encodeToStream(pendingSerializer, value, it)
    }.toByteArray()

    fun mergedPending(value: Any): Any {
        fun get(name: String) = pendingType.getDeclaredMethod(name).apply { isAccessible = true }.invoke(value)
        val period = (get("getPeriod") as OutsidePeriod).mergeDuplicateSources()
        val constructor = pendingType.getDeclaredConstructor(
            String::class.java,
            OutsidePeriod::class.java,
            Map::class.java,
            Long::class.javaPrimitiveType,
        )
            .apply { isAccessible = true }
        return constructor.newInstance(get("getId"), period, get("getResourceBaseline"), get("getBaselineTime"))
    }

    fun period(text: String): OutsidePeriod = Json.decodeFromString(OutsidePeriod.serializer(), text)
    fun periodText(period: OutsidePeriod) = Json.encodeToString(OutsidePeriod.serializer(), period)
    fun delta(text: String): AccountDelta = Json.decodeFromString(AccountDelta.serializer(), text)
    fun deltaText(delta: AccountDelta) = Json.encodeToString(AccountDelta.serializer(), delta)
    fun source(text: String): ChangeSource = Json.decodeFromString(ChangeSource.serializer(), text)
    fun sourceText(source: ChangeSource) = Json.encodeToString(ChangeSource.serializer(), source)
    fun loginText(login: LoginBreakdown) = Json.encodeToString(LoginBreakdown.serializer(), login)

    fun state(vararg tables: Pair<String, String>, login: String = "[]", update: Long = 1): AccountState =
        AccountState(linkedMapOf(*tables), login, null, 1, update)

    fun stateJson(state: AccountState?): JsonElement = if (state == null) {
        JsonNull
    } else {
        buildJsonObject {
            put(
                "tables",
                buildJsonArray {
                    state.rawTables.forEach { (name, rows) ->
                        add(
                            buildJsonArray {
                                add(JsonPrimitive(name))
                                add(JsonPrimitive(rows))
                            },
                        )
                    }
                },
            )
            put("login", state.rawLoginResponse)
            put("snapshot", state.snapshotTime)
            put("update", state.lastUpdateTime)
        }
    }

    fun lines(items: List<JsonElement>) = items.joinToString(",\n", "[\n", "\n]\n").toByteArray(Charsets.UTF_8)

    fun betweenCases(): List<JsonElement> {
        val big = Long.MAX_VALUE
        val small = Long.MIN_VALUE
        val cards = """[{"svtId":10},{"svtId":10},{"svtId":20},2,{"svtId":"30"},{"lv":1}]"""
        val cases = listOf<Triple<String, AccountState?, AccountState?>>(
            Triple("both-missing", null, null),
            Triple("previous-missing", null, state("userItem" to """[{"itemId":100,"num":1}]""")),
            Triple("next-missing", state("userItem" to """[{"itemId":100,"num":1}]"""), null),
            Triple(
                "items-keep-the-old-order-then-the-new",
                state("userItem" to """[{"itemId":100,"num":10},{"itemId":6001,"num":5},{"itemId":7,"num":1}]"""),
                state("userItem" to """[{"itemId":6001,"num":7},{"itemId":100,"num":8},{"itemId":9,"num":2}]"""),
            ),
            Triple(
                "items-odd-rows-quoted-and-duplicated",
                state(
                    "userItem" to
                        """[1,{"num":3},{"itemId":"100","num":"10"},{"itemId":101,"num":null},{"itemId":102},{"itemId":100,"num":12}]""",
                ),
                state(
                    "userItem" to
                        """[{"itemId":100,"num":1e1},{"itemId":"101","num":"4"},{"itemId":102,"num":-5},{"itemId":1.5,"num":1},{"itemId":true,"num":2}]""",
                ),
            ),
            Triple(
                "q9-game-row-prefers-user-game-and-friend-point-prefers-tbl-user-game",
                state("tblUserGame" to """[{"qp":5,"friendPoint":100}]"""),
                state(
                    "userGame" to """[{"qp":7,"friendPoint":1}]""",
                    "tblUserGame" to """[{"qp":1,"friendPoint":90}]""",
                ),
            ),
            Triple(
                "friend-point-falls-back-to-user-game",
                state("userGame" to """[{"friendPoint":50}]"""),
                state("userGame" to """[{"friendPoint":40}]"""),
            ),
            Triple(
                "q14-friend-point-is-zero-when-one-side-lacks-it",
                state("tblUserGame" to """[{"friendPoint":5}]""", "userItem" to """[{"itemId":100,"num":2}]"""),
                state("tblUserGame" to """[{}]""", "userItem" to """[{"itemId":100,"num":1}]"""),
            ),
            Triple(
                "q14-missing-field-counts-as-the-negative",
                state("userGame" to """[{"qp":100,"mana":3,"rarePri":2,"freeStone":1,"chargeStone":4}]"""),
                state("userGame" to """[{}]"""),
            ),
            Triple(
                "q10-quoted-numbers-and-silent-wrap",
                state(
                    "userGame" to """[{"qp":"-1","mana":$small,"rarePri":"1E2","freeStone":-0}]""",
                    "userItem" to """[{"itemId":1,"num":$small}]""",
                ),
                state(
                    "userGame" to """[{"qp":$big,"mana":1,"rarePri":7,"freeStone":0}]""",
                    "userItem" to """[{"itemId":1,"num":$big}]""",
                ),
            ),
            Triple(
                "cards-count-rows-in-both-tables",
                state(
                    "userSvt" to cards,
                    "userSvtStorage" to """[{"svtId":10}]""",
                    "userCommandCode" to """[{"commandCodeId":30},{"commandCodeId":"31"}]""",
                ),
                state(
                    "userSvt" to """[{"svtId":20},{"svtId":40}]""",
                    "userSvtStorage" to "[]",
                    "userCommandCode" to "[]",
                ),
            ),
            Triple(
                "cards-unchanged-while-items-change",
                state("userSvt" to cards, "userItem" to """[{"itemId":100,"num":3}]"""),
                state("userSvt" to cards, "userItem" to """[{"itemId":100,"num":2}]"""),
            ),
            Triple(
                "cards-appear-and-vanish",
                state("userCommandCode" to """[{"commandCodeId":30}]"""),
                state("userSvtStorage" to """[{"svtId":10}]"""),
            ),
            Triple(
                "a-card-table-that-is-not-an-array-gives-an-empty-delta",
                state("userSvt" to """{"a":1}""", "userItem" to """[{"itemId":100,"num":3}]"""),
                state("userSvt" to """{"a":1}""", "userItem" to """[{"itemId":100,"num":2}]"""),
            ),
            Triple(
                "an-item-table-that-is-not-an-array-gives-an-empty-delta",
                state("userItem" to "null", "userGame" to """[{"qp":1}]"""),
                state("userItem" to "[]", "userGame" to """[{"qp":2}]"""),
            ),
            Triple(
                "the-next-tbl-user-game-is-not-read-when-the-old-friend-point-is-missing",
                state("userGame" to """[{"qp":1}]"""),
                state("userGame" to """[{"qp":2}]""", "tblUserGame" to """{"x":1}"""),
            ),
            Triple(
                "the-next-tbl-user-game-is-read-when-the-old-friend-point-exists",
                state("userGame" to """[{"qp":1,"friendPoint":3}]"""),
                state("userGame" to """[{"qp":2}]""", "tblUserGame" to """{"x":1}"""),
            ),
            Triple(
                "the-first-game-row-must-be-an-object",
                state("userGame" to """[1,{"qp":5}]"""),
                state("userGame" to """[{"qp":5}]"""),
            ),
            Triple(
                "an-empty-user-game-does-not-fall-back",
                state("userGame" to """[{"qp":4}]"""),
                state("userGame" to "[]", "tblUserGame" to """[{"qp":5}]"""),
            ),
            Triple(
                "the-same-state-gives-an-empty-delta",
                state("userItem" to """[{"itemId":100,"num":3}]""", "userSvt" to cards),
                state("userItem" to """[{"itemId":100,"num":3}]""", "userSvt" to cards),
            ),
            Triple(
                "strings-and-objects-are-not-numbers",
                state("userGame" to """[{"qp":{"a":1},"mana":"x","rarePri":[1]}]"""),
                state("userGame" to """[{"qp":3,"mana":"12","rarePri":true}]"""),
            ),
        )
        return cases.map { (name, previous, next) ->
            val delta = AccountDelta.between(previous, next)
            buildJsonObject {
                put("name", name)
                put("previous", stateJson(previous))
                put("next", stateJson(next))
                put("delta", deltaText(delta))
                put("isEmpty", delta.isEmpty)
            }
        }
    }

    fun plusCases(): List<JsonElement> {
        val pairs = listOf(
            """{"items":{"1":2,"3":4},"qp":1,"svts":{"5":1}}""" to
                """{"items":{"3":-4,"6":1},"qp":${Long.MAX_VALUE},"friendPoint":-2,"svts":{"5":-1},"commandCodes":{"7":1}}""",
            """{"items":{"1":0}}""" to "{}",
            "{}" to """{"items":{"9":${Long.MIN_VALUE}}}""",
            """{"items":{"9":${Long.MIN_VALUE}},"mana":-3}""" to """{"items":{"9":-1},"mana":3}""",
            """{"svts":{"2":0},"commandCodes":{"4":0}}""" to """{"svts":{"2":0}}""",
        )
        return pairs.map { (a, b) ->
            val sum = delta(a) + delta(b)
            buildJsonObject {
                put("a", a)
                put("b", b)
                put("sum", deltaText(sum))
                put("aIsEmpty", delta(a).isEmpty)
                put("aIsDefault", delta(a) == AccountDelta())
            }
        }
    }

    private val shop = """{"group":"Shop"}"""
    private val summon = """{"group":"Summon"}"""
    private val shopScript = """{"group":"Shop","script":true}"""
    private val otherA = """{"group":"Other","path":"a/b"}"""
    private val otherB = """{"group":"Other","path":"a/c"}"""
    private val login = """{"group":"Login"}"""

    private class AddStep(
        val source: String? = null,
        val delta: String? = null,
        val now: Long = 0,
        val login: String? = null,
        val loginNull: Boolean = false,
    )

    fun addCases(): List<JsonElement> {
        val start = """{"accountId":"7001","startedAt":$T}"""
        val duplicated = """{"accountId":"7001","startedAt":$T,"endedAt":${T + 50},"sources":[
            {"source":{"group":"Other"},"delta":{"items":{"100":-1}},"fruitUsed":{"100":1,"103":4}},
            {"source":{"group":"Shop"},"delta":{"qp":-5}},
            {"source":{"group":"Other"},"delta":{"items":{"100":-2},"qp":3},"fruitUsed":{"101":2,"100":0}}],
            "total":{"items":{"100":-3},"qp":-2},"fruitUsed":{"100":3,"101":0,"102":0,"104":0}}"""
        val cases = listOf(
            "the-first-change-opens-the-period" to
                (start to listOf(AddStep(shop, """{"items":{"100":-2},"qp":-100}""", T + 10))),
            "q15-the-same-source-moves-to-the-end" to (
                start to listOf(
                    AddStep(shop, """{"items":{"100":-1}}""", T + 10),
                    AddStep(
                        summon,
                        """{"friendPoint":-200,"svts":{"10":1}}""",
                        T + 20,
                    ),
                    AddStep(shop, """{"items":{"100":-1,"6001":5}}""", T + 30),
                )
                ),
            "fruit-usage-keeps-zeros-and-claims-never-erase-it" to (
                start to listOf(
                    AddStep(shop, """{"items":{"100":-1}}""", T + 10),
                    AddStep(
                        shop,
                        """{"items":{"100":3,"101":-2}}""",
                        T + 20,
                    ),
                    AddStep(summon, """{"items":{"104":-1,"102":1}}""", T + 30),
                )
                ),
            "an-empty-delta-changes-nothing" to
                (start to listOf(AddStep(shop, """{"items":{"100":0}}""", T + 10), AddStep(shop, "{}", T + 20))),
            "q15-duplicated-sources-of-a-loaded-period-merge-at-the-end" to
                (duplicated to listOf(AddStep("""{"group":"Other"}""", """{"items":{"100":-4}}""", T + 60))),
            "the-end-time-never-goes-back" to
                (
                    """{"accountId":"7001","startedAt":$T,"endedAt":${T + 100}}""" to
                        listOf(AddStep(shop, """{"qp":1}""", T + 10))
                    ),
            "q10-fruit-usage-wraps-silently" to
                (
                    start to listOf(
                        AddStep(shop, """{"items":{"100":${Long.MIN_VALUE},"101":-1}}""", T + 10),
                        AddStep(shop, """{"items":{"101":${Long.MIN_VALUE}}}""", T + 20),
                    )
                    ),
            "the-script-flag-and-the-path-keep-sources-apart" to (
                start to listOf(
                    AddStep(shop, """{"qp":1}""", T + 1),
                    AddStep(shopScript, """{"qp":2}""", T + 2),
                    AddStep(
                        otherA,
                        """{"qp":3}""",
                        T + 3,
                    ),
                    AddStep(otherB, """{"qp":4}""", T + 4),
                    AddStep(shop, """{"qp":5}""", T + 5),
                )
                ),
            "logins-append-in-order" to (
                start to listOf(
                    AddStep(login, """{"friendPoint":30}""", T + 1),
                    AddStep(login = """{"at":${T + 1},"friend":30,"normal":{"svtId":1,"friendPoint":5}}"""),
                    AddStep(loginNull = true),
                    AddStep(login, """{"friendPoint":7}""", T + 9),
                    AddStep(login = """{"at":${T + 9},"follow":7}"""),
                )
                ),
        )
        return cases.map { (name, pair) ->
            val (first, steps) = pair
            var period = period(first)
            buildJsonObject {
                put("name", name)
                put("period", periodText(period))
                put(
                    "steps",
                    buildJsonArray {
                        for (step in steps) {
                            add(
                                buildJsonObject {
                                    if (step.source != null) {
                                        put("source", step.source)
                                        put("delta", step.delta)
                                        put("now", step.now)
                                        period = period.add(source(step.source), delta(step.delta!!), step.now)
                                    } else {
                                        val breakdown = step.login?.let {
                                            Json.decodeFromString(LoginBreakdown.serializer(), it)
                                        }
                                        put("login", step.login?.let { loginText(breakdown!!) })
                                        period = period.withLogin(breakdown)
                                    }
                                    put("result", periodText(period))
                                    put("isEmpty", period.isEmpty)
                                },
                            )
                        }
                    },
                )
            }
        }
    }

    fun mergeCases(): List<JsonElement> {
        val texts = listOf(
            """{"accountId":"7001","startedAt":$T}""",
            """{"accountId":"7001","startedAt":$T,"sources":[{"source":{"group":"Shop"},"delta":{"qp":1}},{"source":{"group":"Summon"},"delta":{"qp":2}}]}""",
            """{"accountId":"7001","startedAt":$T,"sources":[{"source":{"group":"Shop"},"delta":{"qp":1,"items":{"100":-1}},"fruitUsed":{"100":1,"103":2}},
                {"source":{"group":"Summon"},"delta":{"qp":2}},{"source":{"group":"Shop"},"delta":{"qp":-1,"items":{"100":1,"6":2}},"fruitUsed":{"101":0,"100":2}},
                {"source":{"group":"Shop"},"delta":{"mana":4}}]}""",
            """{"accountId":"7001","startedAt":$T,"sources":[{"source":{"group":"Other","path":"x"},"delta":{"qp":1}},{"source":{"group":"Other"},"delta":{"qp":2}},
                {"source":{"group":"Other"},"delta":{"qp":${Long.MAX_VALUE}}},{"source":{"group":"Other","path":"x"},"delta":{"qp":-1}}]}""",
        )
        return texts.map { text ->
            val period = period(text)
            buildJsonObject {
                put("period", periodText(period))
                put("merged", periodText(period.mergeDuplicateSources()))
                put("isEmpty", period.isEmpty)
            }
        }
    }

    fun loginCases(): List<JsonElement> {
        val texts = listOf(
            """[{"nid":"login","resCode":"00","success":{"addFriendPoint":30,"addFollowFriendPoint":20,"addRecommendSupportFriendPoint":10,
                "topAddFriendPointSvt":{"svtId":100100,"friendPoint":15},"topAddFriendPointSvtEQ":{"svtId":0,"friendPoint":0},
                "topAddFriendPointSvtGrand":{"svtId":200100,"friendPoint":5}}}]""",
            """[{"nid":"login","resCode":"00","success":{"addFriendPoint":-30,"addFollowFriendPoint":"20","addRecommendSupportFriendPoint":5.5,
                "topAddFriendPointSvt":{"svtId":"1","friendPoint":2},"topAddFriendPointSvtEQ":{"svtId":3,"friendPoint":-2},"topAddFriendPointSvtGrand":7}}]""",
            """[{"nid":{"a":1},"resCode":"00","success":{"addFriendPoint":9}},{"nid":"login","resCode":"00","success":"no"},
                {"nid":"login","resCode":"00","success":{"addFriendPoint":1e2}},{"nid":"login","resCode":"00","success":{"addFriendPoint":7}}]""",
            """[{"nid":"login","resCode":"01","success":{"addFriendPoint":9}}]""",
            """[{"nid":"login","resCode":00,"success":{"addFriendPoint":9}}]""",
            """{"nid":"login","resCode":"00","success":{"addFriendPoint":9}}""",
            """[{"nid":"login","resCode":"00","success":{"addFriendPoint":9}""",
            "[]",
            "",
            """[ 1, "x", null, { "nid" : "login" , "resCode" : "00", "success" : { "addFriendPoint" : 3, "addFriendPoint" : 4 } } ]""",
            """[{"nid":"login","resCode":"00","success":{"addFriendPoint":${Long.MAX_VALUE},"addFollowFriendPoint":${Long.MAX_VALUE}}}]""",
            """[{"nid":"login","resCode":"00","success":{"addFriendPoint":null,"topAddFriendPointSvt":null}}]""",
            """[{"nid":"login","resCode":"00","success":{}}]""",
            """[{"nid":"login","resCode":"00"}]""",
        )
        return texts.map { text ->
            val breakdown = LoginGrant.breakdown(text, T + 5)
            buildJsonObject {
                put("text", text)
                put("at", T + 5)
                put("breakdown", breakdown?.let { JsonPrimitive(loginText(it)) } ?: JsonNull)
                put("friendPoints", LoginGrant.friendPoints(text))
            }
        }
    }

    fun sourceCases(): List<JsonElement> {
        val targets = listOf(
            "$KR/present/receive?x=1", "$KR/shop/buy", "$KR/shop/Verify", "$KR/shopVerify", "$KR/gacha/draw",
            "$KR/boxGacha/draw", "$KR/card/combine", "$KR/svtCombine/execute", "$KR/svt", "$KR/item/recover",
            "$KR/item/recover2", "$KR/battle/result", "$KR/eventMission/receive", "$KR/mission/receive",
            "$KR/login/top", "$KR/", "$JP/present/receive#frag", "$JP/item/use",
            "$JP/Present/receive", "not a url", "$KR/%E3%81%82/x", "$KR//present/receive", "$KR/a b",
        )
        return targets.map { target ->
            buildJsonObject {
                put("target", target)
                put("path", CaptureNames.path(target))
                put("source", sourceText(ChangeSource.of(target)))
            }
        }
    }

    fun gameDayCases(): List<JsonElement> {
        val instants = listOf(
            Long.MIN_VALUE, Long.MIN_VALUE + 1, Long.MIN_VALUE + 14_400_000 - 1, Long.MIN_VALUE + 14_400_000,
            Long.MAX_VALUE, Long.MAX_VALUE - 1,
            0, -1, 1, 14_400_000 - 1, 14_400_000, -32_400_000, -18_000_001, -18_000_000,
            -12_219_292_800_000, -12_219_292_800_001, -12_219_292_800_000 - 86_400_000 * 10,
            -12_219_292_800_000 - 86_400_000 * 11,
            -12_219_324_000_000, -12_219_324_000_001, -62_135_596_800_000, -62_135_596_800_001,
            -62_167_219_200_000, -62_198_755_200_000,
            -1_000_000_000_000_000, 1_000_000_000_000_000, -9_000_000_000_000_000, 9_000_000_000_000_000,
            951_782_400_000, 951_868_800_000, 4_107_542_400_000, 253_402_300_799_999, -30_610_224_000_000,
        )
        return instants.map { ms ->
            val day = gameDay(ms)
            buildJsonObject {
                put("epochMs", ms)
                put("year", day.year)
                put("month", day.month)
                put("day", day.day)
            }
        }
    }

    fun periodFileCases(): List<Pair<String, String>> {
        val p = """{"accountId":"7001","startedAt":$T"""
        val base = """"userGame":[{"userId":"7001","name":"Old Master","qp":9}],"tblUserGame":[{"friendPoint":5}],""" +
            """"userItem":[{"itemId":100,"num":3}]"""
        return listOf(
            "modern" to
                """{"id":"period-1","period":$p,"endedAt":${T + 9},"sources":[{"source":{"group":"Login"},"delta":{"friendPoint":30}},
                {"source":{"group":"Shop","script":true},"delta":{"items":{"100":-1},"qp":-5},"fruitUsed":{"100":1,"101":0,"102":0,"104":0}},
                {"source":{"group":"Other","path":"odd/path"},"delta":{"svts":{"10":1},"commandCodes":{"30":-1}}}],
                "total":{"items":{"100":-1},"qp":-5,"svts":{"10":1},"commandCodes":{"30":-1},"friendPoint":30},"fruitUsed":{"100":1,"101":0,"102":0,"104":0},
                "logins":[{"at":${T + 1},"friend":20,"follow":5,"recommend":5,"normal":{"svtId":100100,"friendPoint":10},"event":null}]},
                "resourceBaseline":{$base,"userSvt":[{"svtId":10}]},"baselineTime":${T + 9}}""",
            "without-logins-and-script" to
                """{"id":"period-2","period":$p,"sources":[{"source":{"group":"Shop"},"delta":{"items":{"100":-2}}}],"total":{"items":{"100":-2}}}}""",
            "duplicated-source" to
                """{"id":"period-3","period":$p,"sources":[{"source":{"group":"Shop"},"delta":{"items":{"100":-1}},"fruitUsed":{"100":1}},
                {"source":{"group":"Shop"},"delta":{"items":{"100":-2,"101":3},"qp":5},"fruitUsed":{"100":2,"101":0}}]}}""",
            "unknown-source-names-read-as-other" to
                """{"id":"period-4","period":$p,"sources":[{"source":{"group":"Raid"},"delta":{"qp":1}},
                {"source":{"group":"Bingo","path":"bingo/draw"},"delta":{"qp":2}},{"source":{"group":"Other"},"delta":{"qp":3}},{"source":{"group":"Fishing"},"delta":{"qp":4}}]}}""",
            "checkpoint-without-card-tables" to
                """{"id":"period-5","period":$p},"resourceBaseline":{$base},"baselineTime":$T}""",
            "baseline-text-is-made-canonical" to
                """{ "id" : "period-6" , "period" : $p } , "resourceBaseline" : { "userItem" : [ { "itemId" : 100 , "num" : 3 , "num" : 4 } , 1.50 , "é\n" , null ] , "userGame" : { "a" : [ ] } , "userItem" : [ ] } }""",
            "quoted-numbers-everywhere" to
                """{"id":"period-7","period":{"accountId":"7001","startedAt":"$T","endedAt":"1e9","sources":[{"source":{"group":"Shop","script":false},"delta":{"items":{"100":"-1"},"qp":"2"},"fruitUsed":{"100":"1"}}],
                "logins":[{"at":"5","friend":"6","normal":{"svtId":"1","friendPoint":"2"}}]},"baselineTime":"77"}""",
            "duplicate-top-level-keys" to
                """{"id":"period-a","period":$p,"sources":[{"source":{"group":"Shop"},"delta":{"qp":1}}]},"id":"period-b","period":$p,"endedAt":${T + 5}},"baselineTime":1,"baselineTime":2}""",
            "duplicate-map-keys" to
                """{"id":"period-8","period":$p,"fruitUsed":{"100":1,"101":2,"100":3},"total":{"items":{"5":1,"6":2,"5":0}}}}""",
            "duplicate-lists" to
                """{"id":"period-9","period":$p,"sources":[{"source":{"group":"Shop"},"delta":{"qp":1}}],"sources":[{"source":{"group":"Summon"},"delta":{"qp":2}}],"logins":[{"at":1}],"logins":[]}}""",
            "pretty-printed" to
                "{\n  \"id\": \"period-10\",\n  \"period\": {\n    \"accountId\": \"7001\",\n    \"startedAt\": $T\n  }\n}\n",
            "escaped-strings" to
                """{"id":"period-1\n","period":{"accountId":"7001","startedAt":$T,"sources":[{"source":{"group":"Other","path":"a\"b\\cé\t"},"delta":{"qp":1}}]}}""",
            "script-variants" to
                """{"id":"period-11","period":$p,"sources":[{"source":{"group":"Shop","script":TRUE},"delta":{"qp":1}},{"source":{"group":"Summon","script":"true"},"delta":{"qp":1}},{"source":{"group":"Lottery","script":"False"},"delta":{"qp":1}}]}}""",
            "path-null-and-event-null" to
                """{"id":"period-12","period":$p,"sources":[{"source":{"group":"Other","path":null},"delta":{}}],"logins":[{"normal":null,"event":null,"grand":null}]}}""",
            "baseline-null-value" to
                """{"id":"period-13","period":$p},"resourceBaseline":{"userItem":null},"baselineTime":0}""",
            "big-and-small-numbers" to
                """{"id":"period-14","period":{"accountId":"7001","startedAt":${Long.MIN_VALUE},"endedAt":${Long.MAX_VALUE},"total":{"qp":-0,"mana":1E2}}}""",
            "unknown-top-level-key" to """{"id":"period-x","period":$p},"extra":1}""",
            "unknown-period-key" to """{"id":"period-x","period":$p,"extra":1}}""",
            "unknown-source-key" to
                """{"id":"period-x","period":$p,"sources":[{"source":{"group":"Shop","extra":1},"delta":{}}]}}""",
            "unknown-delta-key" to """{"id":"period-x","period":$p,"total":{"extra":1}}}""",
            "unknown-login-key" to """{"id":"period-x","period":$p,"logins":[{"extra":1}]}}""",
            "unknown-top-servant-key" to
                """{"id":"period-x","period":$p,"logins":[{"normal":{"svtId":1,"friendPoint":2,"x":3}}]}}""",
            "top-servant-without-friend-point" to """{"id":"period-x","period":$p,""" +
                """"logins":[{"normal":{"svtId":1}}]}}""",
            "group-is-a-number" to """{"id":"period-x","period":$p,"sources":[{"source":{"group":3},"delta":{}}]}}""",
            "group-is-null" to """{"id":"period-x","period":$p,"sources":[{"source":{"group":null},"delta":{}}]}}""",
            "group-is-missing" to """{"id":"period-x","period":$p,"sources":[{"source":{},"delta":{}}]}}""",
            "delta-is-missing" to """{"id":"period-x","period":$p,"sources":[{"source":{"group":"Shop"}}]}}""",
            "delta-is-null" to """{"id":"period-x","period":$p,"sources":[{"source":{"group":"Shop"},""" +
                """"delta":null}]}}""",
            "logins-is-null" to """{"id":"period-x","period":$p,"logins":null}}""",
            "id-is-missing" to """{"period":$p}}""",
            "id-is-a-number" to """{"id":5,"period":$p}}""",
            "period-is-missing" to """{"id":"period-x"}""",
            "account-id-is-missing" to """{"id":"period-x","period":{"startedAt":$T}}""",
            "started-at-is-missing" to """{"id":"period-x","period":{"accountId":"7001"}}""",
            "started-at-is-fractional" to """{"id":"period-x","period":{"accountId":"7001","startedAt":1.5}}""",
            "started-at-overflows" to
                """{"id":"period-x","period":{"accountId":"7001","startedAt":9223372036854775808}}""",
            "map-key-is-not-a-number" to """{"id":"period-x","period":$p,"fruitUsed":{"a":1}}}""",
            "map-value-is-null" to """{"id":"period-x","period":$p,"fruitUsed":{"100":null}}}""",
            "trailing-text" to """{"id":"period-x","period":$p}} x""",
            "not-an-object" to """[{"id":"period-x"}]""",
            "empty-file" to "",
            "truncated" to """{"id":"period-x","period":$p""",
        ) + surrogates.map { (name, text) ->
            name to
                """{"id":"p$text","period":{"accountId":"7001$text","startedAt":$T,"sources":[{"source":{"group":"Shop","path":"shop/$text"},"delta":{"qp":1}}]}}"""
        }
    }

    val surrogates = listOf(
        "a-lone-high-surrogate" to """a\uD800b""",
        "a-lone-low-surrogate" to """a\uDC00b""",
        "a-surrogate-pair" to """a\uD83D\uDE00b""",
        "a-high-surrogate-at-the-end" to """ab\uD83D""",
        "a-reversed-surrogate-pair" to """a\uDE00\uD83Db""",
    )

    fun periodFileValues(): List<JsonElement> = periodFileCases().map { (name, text) ->
        val decoded = runCatching { decodePending(text.toByteArray(Charsets.UTF_8)) }
        buildJsonObject {
            put("name", name)
            put("text", text)
            decoded.fold({ value ->
                fun written(key: String, pending: Any) = runCatching {
                    encodePending(pending)
                }.fold({ put(key, String(it, Charsets.UTF_8)) }, { put("${key}Failure", it.javaClass.simpleName) })
                written("written", value)
                written("merged", mergedPending(value))
            }, { put("failure", it.javaClass.simpleName) })
        }
    }
}

internal class OutsideRun(private val root: File) {
    private val captureDir = File(root, "capture")
    private val accountsDir = File(captureDir, "accounts")
    private var time = 0L
    private var counter = 0
    private var warnings = 0
    private var failHandOver = false
    private lateinit var accounts: CaptureAccounts
    private lateinit var session: CaptureOutsideSession
    private val closed = mutableListOf<OutsideLogEntry>()
    private val handOverFiles = mutableListOf<JsonObject>()
    private val states = mutableListOf<String>()
    val calls = mutableListOf<JsonObject>()

    fun statesJson() = JsonArray(states.map(::JsonPrimitive))

    private fun ref(state: AccountState?): JsonElement {
        state ?: return JsonNull
        val text = state.toJson()
        val at = states.indexOf(text).takeIf { it >= 0 } ?: states.size.also { states += text }
        return JsonPrimitive(at)
    }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
        "%02x".format(it)
    }

    private fun files(): JsonObject = buildJsonObject {
        val folders = accountsDir.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }
        put(
            "periods",
            buildJsonObject {
                for (folder in folders) {
                    val file = File(folder, "outside-period.json")
                    when {
                        file.isFile -> put(folder.name, file.readText())
                        file.isDirectory -> put(folder.name, "<directory>")
                    }
                }
            },
        )
        put(
            "states",
            buildJsonObject {
                for (folder in folders) {
                    File(folder, "account-state.json").takeIf {
                        it.isFile
                    }?.let { put(folder.name, sha256(it.readBytes())) }
                }
            },
        )
    }

    private fun entry(e: OutsideLogEntry) = buildJsonObject {
        put("id", e.id)
        put("accountId", e.accountId)
        put("accountName", e.accountName)
        put("startedAt", e.startedAt)
        put("endedAt", e.endedAt)
        put("period", OutsideCorpus.periodText(e.period))
        entryUtf16(e)?.let { put("utf16", it) }
    }

    private fun newProcess() {
        accounts = kotlinAccounts()
        session = CaptureOutsideSession(accounts, { e ->
            closed += e
            handOverFiles += files()
            if (failHandOver) {
                failHandOver = false
                throw java.io.IOException("hand-over failed")
            }
        }, { time }, warn = { warnings++ }, periodId = { "period-${++counter}" })
    }

    private fun record(name: String, input: JsonObject.() -> JsonObject = { this }, block: () -> Unit) {
        val candidate = "period-${counter + 1}"
        val before = counter
        val warned = warnings
        closed.clear()
        handOverFiles.clear()
        val error = runCatching(block).exceptionOrNull()
        val failure = error?.javaClass?.simpleName
        calls += buildJsonObject {
            put("call", name)
            put("t", time)
            JsonObject(mapOf()).input().forEach { (k, v) -> put(k, v) }
            put("periodId", candidate)
            put("servers", buildJsonObject { accounts.ids.sorted().forEach { put(it, accounts.serverOf(it)) } })
            put("names", buildJsonObject { accounts.ids.sorted().forEach { put(it, accounts.displayName(it)) } })
            put(
                "expect",
                buildJsonObject {
                    put("failure", failure)
                    error?.let { put("failedIn", outsideFailedIn(it)) }
                    put("periodIdUsed", counter != before)
                    put("warnings", warnings - warned)
                    put("handOvers", JsonArray(closed.map(::entry)))
                    put("handOverFiles", JsonArray(handOverFiles.toList()))
                    put("open", JsonArray(session.openEntries.value.map(::entry)))
                    put("files", files())
                },
            )
        }
    }

    private fun with(vararg pairs: Pair<String, JsonElement>): JsonObject.() -> JsonObject = {
        JsonObject(this + pairs)
    }

    fun at(t: Long) = apply { time = t }

    fun restart() = apply {
        newProcess()
        accounts.load(captureDir)
        accounts.listFoldersByName()
        val known = accounts.accounts(time).associate { it.id to it.lastUpdateTime }
        val ids = accounts.ids.toList()
        record(
            "load",
            with(
                "ids" to JsonArray(ids.map(::JsonPrimitive)),
                "summaryTimes" to JsonObject(ids.associateWith { JsonPrimitive(known[it]) }),
            ),
        ) { session.load(captureDir) }
        if (accounts.hasUnsaved) record("saveAll") { accounts.save() }
    }

    fun start() = apply {
        restart()
        running(true)
    }

    fun respond(path: String, body: String, host: String = OutsideCorpus.KR) = apply {
        val target = "$host/$path"
        val response =
            checkNotNull(accounts.apply(target, Json.parseToJsonElement(body).jsonObject, time)) {
                "no response for $target"
            }
        val next = response.next
        record(
            "collect",
            with(
                "target" to JsonPrimitive(target),
                "path" to JsonPrimitive(CaptureNames.path(target)),
                "server" to JsonPrimitive(CaptureNames.server(target)),
                "id" to JsonPrimitive(response.id),
                "previous" to ref(response.previous),
                "next" to ref(next),
                "newLogin" to
                    JsonPrimitive(next != null && next.rawLoginResponse !== response.previous?.rawLoginResponse),
                "changed" to JsonPrimitive(next != null && next !== response.previous),
            ),
        ) { session.collect(target, response) }
    }

    fun raw(target: String, id: String, previous: AccountState?, next: AccountState?) = apply {
        record(
            "collect",
            with(
                "target" to JsonPrimitive(target),
                "path" to JsonPrimitive(CaptureNames.path(target)),
                "server" to JsonPrimitive(CaptureNames.server(target)),
                "id" to JsonPrimitive(id),
                "previous" to ref(previous),
                "next" to ref(next),
                "newLogin" to JsonPrimitive(next != null && next.rawLoginResponse !== previous?.rawLoginResponse),
                "changed" to JsonPrimitive(false),
            ),
        ) { session.collect(target, KotlinResponse(id, previous, next)) }
    }

    fun running(value: Boolean) = apply {
        record("setRunning", with("value" to JsonPrimitive(value))) { session.setRunning(value) }
    }
    fun scriptStart(battle: Boolean = true, server: String = "KR") = apply {
        record("scriptStart", with("battle" to JsonPrimitive(battle), "server" to JsonPrimitive(server))) {
            session.scriptStart(battle, server)
        }
    }
    fun scriptEnd() = apply { record("scriptEnd") { session.scriptEnd() } }
    fun serviceStop() = apply { record("serviceStop") { session.serviceStop() } }
    fun delete(id: String) = apply {
        record("delete", with("id" to JsonPrimitive(id))) { session.delete(id) }
        record("dropAccount", with("id" to JsonPrimitive(id))) { accounts.delete(id) }
    }
    fun deletePeriod(id: String) = apply { record("delete", with("id" to JsonPrimitive(id))) { session.delete(id) } }
    fun clear() = apply { record("clear") { session.clear() } }
    fun deleteEntry(id: String) = apply {
        record("deleteEntry", with(*textWithUnits("id", id).toList().toTypedArray())) { session.deleteEntry(id) }
    }
    fun rename(id: String, name: String) = apply {
        accounts.rename(id, name)
        record("publish") { session.publish() }
    }
    fun publish() = apply { record("publish") { session.publish() } }
    fun save() = apply { record("saveAll") { accounts.save() } }
    fun failNextHandOver() = apply { record("failNextHandOver") { failHandOver = true } }
    fun block(id: String) = apply {
        record("block", with("id" to JsonPrimitive(id))) {
            File(accountsDir, "$id/outside-period.json").also {
                it.delete()
                it.mkdirs()
            }.resolve("keep").writeText("x")
        }
    }
    fun unblock(id: String) = apply {
        record("unblock", with("id" to JsonPrimitive(id))) {
            File(accountsDir, "$id/outside-period.json").deleteRecursively()
        }
    }
    fun blockState(id: String) = apply {
        record("blockState", with("id" to JsonPrimitive(id))) {
            File(accountsDir, "$id/account-state.json").also {
                it.delete()
                it.mkdirs()
            }.resolve("keep").writeText("x")
        }
    }
    fun unblockState(id: String) = apply {
        record("unblockState", with("id" to JsonPrimitive(id))) {
            File(accountsDir, "$id/account-state.json").deleteRecursively()
        }
    }
    fun writePeriod(id: String, text: String) = apply {
        record("writePeriod", with("id" to JsonPrimitive(id), "text" to JsonPrimitive(text))) {
            File(accountsDir, "$id/outside-period.json").also { it.parentFile.mkdirs() }.writeText(text)
        }
    }
    fun writePeriodBytes(id: String, bytes: ByteArray) = apply {
        val hex = bytes.joinToString("") { "%02x".format(it) }
        record("writePeriodBytes", with("id" to JsonPrimitive(id), "hex" to JsonPrimitive(hex))) {
            File(accountsDir, "$id/outside-period.json").also { it.parentFile.mkdirs() }.writeBytes(bytes)
        }
    }
}

internal class OutsideScenario(val name: String, val covers: List<String>, val play: OutsideRun.() -> Unit)

internal object OutsideScenarios {
    private const val A = "7001"
    private const val B = "7002"
    private const val J = "8001"
    private val T = OutsideCorpus.T
    private val JP = OutsideCorpus.JP
    private fun kst(day: Int, hour: Int, minute: Int = 0) = OutsideCorpus.kst(day, hour, minute)

    private fun login(
        id: String = A,
        fruit: Long = 10,
        grant: Long = 0,
        resCode: String = "00",
        svts: String = "[]",
        extra: String = "",
        game: Boolean = true,
    ) =
        """{"response":[{"nid":"login","resCode":"$resCode","success":{"addFriendPoint":$grant,"addFollowFriendPoint":0$extra}}],"cache":{"replaced":{
        ${if (game) {
            """"userGame":[{"userId":"$id","name":"Sample $id","qp":20000000,"mana":20,"rarePri":3,"freeStone":90,"chargeStone":10}],
        "tblUserGame":[{"userId":"$id","friendPoint":10000,"createdAt":5,"flag":0}],"""
        } else {
            ""
        }}
        "userItem":[{"userId":"$id","itemId":100,"num":$fruit}],"userSvt":$svts}}}"""

    private fun summon(id: String = A, friendPoint: Long = 9800, cards: Boolean = true) =
        """{"response":[{"nid":"gacha","resCode":"00"}],"cache":{"updated":{
        "tblUserGame":[{"userId":"$id","friendPoint":$friendPoint,"createdAt":5,"flag":0}]
        ${if (cards) ""","userSvt":[{"userId":"$id","id":1002,"svtId":100100,"lv":1},{"userId":"$id","id":1003,"svtId":9700010,"lv":1}]""" else ""}}}}"""

    private fun fruit(id: String = A, num: Long) =
        """{"cache":{"updated":{"userItem":[{"userId":"$id","itemId":100,"num":$num}]}}}"""

    private fun cards(svts: String, storage: String = "[]", codes: String = "[]") =
        """{"cache":{"replaced":{"userSvt":$svts,"userSvtStorage":$storage,"userCommandCode":$codes}}}"""

    private fun noop(id: String = A) = """{"cache":{"updated":{"userItem":[{"userId":"$id","itemId":6001,"num":1}]}}}"""

    val all: List<OutsideScenario> = listOf(
        OutsideScenario(
            "a-first-change-opens-and-later-changes-extend-one-period",
            listOf("record", "publish", "persist"),
        ) {
            at(T).start().at(T + 1).respond("login/top", login()).at(T + 10).respond("item/recover", fruit(num = 8))
            at(
                T + 20,
            ).respond("present/receive", fruit(num = 12)).at(T + 30).respond("gacha/draw", summon(friendPoint = 9600))
            at(T + 40).running(false).at(T + 50).running(false)
        },
        OutsideScenario("a-period-that-holds-only-fruit-changes", listOf("fruit")) {
            at(T).start().respond("login/top", login(fruit = 5)).at(T + 5).respond("item/recover", fruit(num = 4))
            at(
                T + 6,
            ).respond(
                "present/receive",
                fruit(num = 9),
            ).at(T + 7).respond("item/recover", fruit(num = 9)).at(T + 8).serviceStop()
        },
        OutsideScenario(
            "friend-point-summon-and-card-changes-and-a-reload-without-double-counting",
            listOf("restart", "q14"),
        ) {
            at(T).start().respond("login/top", login(svts = """[{"userId":"$A","id":1001,"svtId":100100,"lv":1}]"""))
            at(T + 3).respond("gacha/draw", summon()).at(T + 4).restart().running(true).respond("gacha/draw", summon())
            at(T + 9).respond("gacha/draw", summon(friendPoint = 9600, cards = false)).running(false)
        },
        OutsideScenario("card-only-enhancement-and-shop-and-a-storage-move", listOf("cards", "restart")) {
            at(T).start().respond("login/top", login())
            at(
                T + 1,
            ).respond(
                "present/receive",
                cards(
                    svts = """[{"id":1,"svtId":10},{"id":2,"svtId":10},{"id":3,"svtId":20}]""",
                    codes = """[{"id":1,"commandCodeId":30}]""",
                ),
            )
            save().at(
                T + 2,
            ).respond(
                "svtCombine/execute",
                cards(svts = """[{"id":3,"svtId":20}]""", codes = """[{"id":1,"commandCodeId":30}]"""),
            )
            at(T + 3).respond("card/move", cards(svts = "[]", storage = """[{"id":3,"svtId":20}]""", codes = "[]"))
            at(T + 4).restart().running(true).respond("shop/sell", cards(svts = "[]", storage = "[]")).running(false)
        },
        OutsideScenario("an-old-checkpoint-without-card-tables-keeps-the-saved-cards", listOf("restore", "old-forms")) {
            at(
                T,
            ).start().respond(
                "login/top",
                login(),
            ).respond("present/receive", cards(svts = """[{"id":1,"svtId":10}]""")).save()
            at(T + 2).respond("item/recover", fruit(num = 8))
            writePeriod(
                A,
                """{"id":"period-1","period":{"accountId":"$A","startedAt":${T + 2},"sources":[{"source":{"group":"ApRecovery"},"delta":{"items":{"100":-2}}}],
                "total":{"items":{"100":-2}},"fruitUsed":{"100":2,"101":0,"102":0,"104":0}},"resourceBaseline":{"userGame":[{"userId":"$A","name":"Sample $A","qp":20000000,"mana":20,"rarePri":3,"freeStone":90,"chargeStone":10}],
                "tblUserGame":[{"userId":"$A","friendPoint":10000,"createdAt":5,"flag":0}],"userItem":[{"userId":"$A","itemId":100,"num":8}]},"baselineTime":${T + 2}}""",
            )
            at(T + 3).restart().running(true).respond("shop/sell", cards(svts = "[]")).running(false)
        },
        OutsideScenario("battle-script-closes-and-drops-and-script-end-opens-a-new-period", listOf("script")) {
            at(T).start().respond("login/top", login()).at(T + 5).respond("item/recover", fruit(num = 8))
            at(
                T + 15,
            ).scriptStart().at(
                T + 16,
            ).respond("item/recover", fruit(num = 4)).at(T + 17).respond("login/top", login(fruit = 4, grant = 50))
            scriptEnd().at(T + 20).respond("item/recover", fruit(num = 3)).at(T + 21).running(false)
        },
        OutsideScenario("a-non-battle-script-marks-only-its-changes", listOf("script")) {
            at(T).start().respond("login/top", login()).respond("gacha/draw", summon(cards = false))
            scriptStart(battle = false).at(T + 1).respond("gacha/draw", summon(friendPoint = 9600, cards = false))
            scriptEnd().at(T + 2).respond("gacha/draw", summon(friendPoint = 9400, cards = false)).running(false)
        },
        OutsideScenario(
            "q16-q17-the-first-login-after-four-closes-and-the-grant-opens-the-new-day",
            listOf("q16", "q17", "day-boundary"),
        ) {
            at(kst(10, 21)).start().respond("login/top", login()).respond("item/recover", fruit(num = 8))
            at(
                kst(11, 4, 30),
            ).respond(
                "item/recover",
                fruit(num = 7),
            ).at(kst(11, 4, 31)).respond("login/top", login(fruit = 50, grant = 370))
            at(kst(11, 5)).respond("item/recover", fruit(num = 49)).at(kst(11, 6)).running(false)
        },
        OutsideScenario("a-login-on-the-same-game-day-keeps-the-period", listOf("day-boundary")) {
            at(kst(10, 5)).start().respond("login/top", login()).respond("item/recover", fruit(num = 8))
            at(
                kst(11, 3, 59),
            ).respond(
                "login/top",
                login(fruit = 50, grant = 370),
            ).at(kst(11, 4, 0)).respond("item/recover", fruit(num = 40))
            running(false)
        },
        OutsideScenario("a-day-boundary-inside-a-battle-script", listOf("day-boundary", "script")) {
            at(kst(10, 23)).start().respond("login/top", login()).respond("item/recover", fruit(num = 8))
            at(kst(10, 23, 30)).scriptStart().at(kst(11, 4, 1)).respond("login/top", login(fruit = 8, grant = 100))
            scriptEnd().at(
                kst(11, 4, 2),
            ).respond(
                "item/recover",
                fruit(num = 6),
            ).at(kst(11, 4, 3)).respond("login/top", login(fruit = 6, grant = 20))
            running(false)
        },
        OutsideScenario("a-reload-across-four-resumes-and-the-next-login-closes", listOf("restart", "day-boundary")) {
            at(kst(10, 21)).start().respond("login/top", login()).respond("item/recover", fruit(num = 8))
            at(kst(11, 5)).restart().running(true).respond("login/top", login(fruit = 50, grant = 370)).running(false)
        },
        OutsideScenario("logins-without-a-grant-failed-or-not-replacing-the-snapshot", listOf("login-not-new", "q21")) {
            at(T).start().respond("login/top", login(grant = 30)).at(T + 1).respond("login/top", login(grant = 0))
            at(
                T + 2,
            ).respond(
                "login/top",
                login(grant = 40, resCode = "99"),
            ).at(T + 3).respond("login/top", login(grant = 45, game = false))
            at(
                T + 4,
            ).respond(
                "login/top",
                login(grant = 25, extra = ""","topAddFriendPointSvt":{"svtId":100100,"friendPoint":25}"""),
            )
            at(T + 5).respond("login/top", login(grant = -5)).at(T + 6).running(false)
        },
        OutsideScenario("a-login-grant-is-ignored-when-not-running-and-a-zero-grant-opens-nothing", listOf("running")) {
            at(T).restart().respond("login/top", login(grant = 30)).running(true).respond("login/top", login(grant = 0))
            at(T + 1).serviceStop().at(T + 2).serviceStop()
        },
        OutsideScenario(
            "q17-another-account-on-the-same-server-closes-before-the-script-check",
            listOf("q17", "two-accounts"),
        ) {
            at(T).start().respond("login/top", login()).respond("item/recover", fruit(num = 8)).scriptStart()
            at(
                T + 5,
            ).respond("login/top", login(B, grant = 10)).at(T + 6).respond("item/recover", fruit(B, 3)).scriptEnd()
            at(
                T + 7,
            ).respond(
                "item/recover",
                fruit(B, 2),
            ).at(T + 8).respond("item/recover", fruit(A, 7)).at(T + 9).running(false)
        },
        OutsideScenario("two-servers-at-once-and-a-script-on-the-other-server", listOf("two-servers", "script")) {
            at(
                T,
            ).start().respond(
                "login/top",
                login(J),
                JP,
            ).respond("item/recover", fruit(A, 8)).respond("login/top", login(A))
            respond("item/recover", fruit(A, 8)).respond("item/recover", fruit(J, 7), JP)
            scriptStart(
                battle = false,
                server = "KR",
            ).at(T + 1).respond("item/recover", fruit(A, 6)).respond("item/recover", fruit(J, 5), JP).scriptEnd()
            at(
                T + 30,
            ).scriptStart(
                server = "KR",
            ).respond("item/recover", fruit(A, 4)).respond("item/recover", fruit(J, 3), JP).scriptEnd()
            at(T + 40).respond("login/top", login("8002"), JP).at(T + 50).serviceStop()
        },
        OutsideScenario("an-unknown-server-closes-every-other-account", listOf("unknown-server")) {
            at(
                T,
            ).start().respond(
                "login/top",
                login(A),
            ).respond(
                "item/recover",
                fruit(A, 8),
            ).respond("login/top", login(J), JP).respond("item/recover", fruit(J, 7), JP)
            val previous = OutsideCorpus.state("userItem" to """[{"itemId":100,"num":3}]""", update = T)
            at(T + 5).raw(
                "https://unknown.example/item/recover",
                "9999",
                previous,
                previous.withRawTables(mapOf("userItem" to """[{"itemId":100,"num":2}]"""), T + 5),
            )
            at(T + 6).raw("https://unknown.example/login/top", "9999", previous, previous)
            scriptStart(server = "JP").at(T + 7).raw(
                "https://unknown.example/item/use",
                "9999",
                previous,
                previous.withRawTables(mapOf("userItem" to """[{"itemId":100,"num":1}]"""), T + 7),
            )
            scriptEnd().at(T + 8).running(false)
        },
        OutsideScenario("an-account-deleted-while-its-period-is-open-and-clear", listOf("delete", "clear")) {
            at(T).start().respond("login/top", login(A)).respond("item/recover", fruit(A, 8)).delete(A)
            at(
                T + 1,
            ).respond(
                "login/top",
                login(B),
            ).respond(
                "item/recover",
                fruit(B, 8),
            ).respond("login/top", login(J), JP).respond("item/recover", fruit(J, 1), JP)
            clear().at(
                T + 2,
            ).respond("item/recover", fruit(J, 0), JP).deleteEntry("period-404").deleteEntry("period-3").running(false)
        },
        OutsideScenario("a-rename-followed-by-publish-and-a-frozen-name", listOf("rename")) {
            at(T).start().respond("login/top", login(A)).respond("item/recover", fruit(A, 8)).rename(A, "  Renamed  ")
            at(T + 1).rename(A, " ").publish().running(false)
        },
        OutsideScenario("a-failed-hand-over-keeps-the-period-and-the-retry-uses-the-same-id", listOf("failure")) {
            at(T).start().respond("login/top", login()).respond("item/recover", fruit(num = 8)).failNextHandOver()
            at(T + 1).running(false).at(T + 2).running(false)
        },
        OutsideScenario("a-blocked-period-file-fails-the-write-and-the-delete", listOf("failure")) {
            at(T).start().respond("login/top", login()).block(A).at(T + 1).respond("item/recover", fruit(num = 8))
            at(
                T + 2,
            ).respond("item/recover", fruit(num = 7)).at(T + 3).running(false).unblock(A).at(T + 4).running(false)
        },
        OutsideScenario("a-new-account-saves-before-its-first-period-file", listOf("save-order")) {
            at(T).start().respond("login/top", login(grant = 30)).at(T + 1).respond("item/recover", fruit(num = 9))
            at(T + 2).restart().running(true).at(T + 3).respond("item/recover", fruit(num = 8)).running(false)
        },
        OutsideScenario("old-period-files-read-merge-and-fail", listOf("old-forms", "load")) {
            at(
                T,
            ).start().respond(
                "login/top",
                login(A),
            ).respond("login/top", login(B)).respond("login/top", login(J), JP).save()
            writePeriod(
                A,
                """{"id":"old-a","period":{"accountId":"$A","startedAt":${T - 50},"sources":[{"source":{"group":"Raid"},"delta":{"qp":1}},
                {"source":{"group":"Fishing"},"delta":{"qp":2}},{"source":{"group":"Shop"},"delta":{"items":{"100":-1}}}]}}""",
            )
            writePeriod(B, """{"id":"old-b","period":{"accountId":"$A","startedAt":$T}}""")
            writePeriod(
                J,
                """{"id":"old-j","period":{"accountId":"$J","startedAt":$T,"sources":[{"source":{"group":3},"delta":{}}]}}""",
            )
            at(T + 1).restart().running(true).respond("item/recover", fruit(A, 9)).running(false)
        },
        OutsideScenario("a-huge-start-time-wraps-in-the-game-day", listOf("q10", "day-boundary")) {
            at(T).start().respond("login/top", login(A)).save()
            writePeriod(
                A,
                """{"id":"wrap","period":{"accountId":"$A","startedAt":9223372036854776,"sources":[{"source":{"group":"Shop"},"delta":{"qp":1}}]}}""",
            )
            at(T + 1).restart().running(true).respond("login/top", login(A, grant = 5)).running(false)
        },
        OutsideScenario(
            "q17-an-account-that-moves-to-the-script-server-closes-before-the-script-check",
            listOf("q17", "two-servers", "script"),
        ) {
            at(T).start().respond("login/top", login(A), JP).respond("item/recover", fruit(A, 8), JP)
            at(T + 1).scriptStart(server = "KR").at(T + 2).respond("item/recover", fruit(A, 7))
            at(T + 3).respond("login/top", login(B)).scriptEnd().at(T + 4).running(false)
        },
        OutsideScenario(
            "q10-a-start-time-that-wraps-into-the-same-game-day-keeps-the-period",
            listOf("q10", "day-boundary"),
        ) {
            at(T).start().respond("login/top", login(A)).save()
            writePeriod(
                A,
                """{"id":"wrap-same-day","period":{"accountId":"$A","startedAt":${T + 1 + 18446744073709551L},"sources":[{"source":{"group":"Shop"},"delta":{"qp":1}}]}}""",
            )
            at(T + 1).restart().running(true).respond("login/top", login(A, grant = 5)).running(false)
        },
    ) + OutsideCorpus.surrogates.map { (name, text) ->
        OutsideScenario("a-period-file-string-with-$name", listOf("surrogates")) {
            at(T).start().respond("login/top", login(A)).save()
            writePeriod(
                A,
                """{"id":"p$text","period":{"accountId":"$A","startedAt":$T,"sources":[{"source":{"group":"Shop","path":"shop/$text"},"delta":{"qp":1}}]}}""",
            )
            at(T + 1).restart().running(true).publish().respond("item/recover", fruit(A, 8)).at(T + 2).running(false)
        }
    } + listOf(
        OutsideScenario("a-blocked-state-file-fails-the-save", listOf("failure")) {
            at(T).start().respond("login/top", login(A)).blockState(A)
            at(T + 1).respond("item/recover", fruit(A, 8))
            at(T + 2).unblockState(A).running(false)
        },
        OutsideScenario("an-unsafe-id-fails-the-delete", listOf("failure")) {
            at(
                T,
            ).start().respond(
                "login/top",
                login(),
            ).respond("item/recover", fruit(num = 8)).deletePeriod("../x").deletePeriod("").running(false)
        },
        OutsideScenario("a-checkpoint-newer-than-the-summary-and-one-older", listOf("restore")) {
            at(
                T,
            ).start().respond(
                "login/top",
                login(A),
            ).respond("item/recover", fruit(A, 8)).at(T + 5).respond("present/receive", noop(A))
            at(
                T + 6,
            ).restart().running(
                true,
            ).at(T + 7).respond("item/recover", fruit(A, 7)).save().at(T + 8).respond("present/receive", noop(A))
            writePeriod(
                A,
                """{"id":"stale","period":{"accountId":"$A","startedAt":$T,"sources":[{"source":{"group":"Shop"},"delta":{"qp":1}}]},
                "resourceBaseline":{"userItem":[{"userId":"$A","itemId":100,"num":1}]},"baselineTime":${T + 1}}""",
            )
            at(T + 9).restart().running(true).running(false)
        },
        OutsideScenario("period-file-paths-that-differ-only-in-a-lone-surrogate-stay-apart", listOf("surrogates")) {
            at(T).start().respond("login/top", login(A)).save()
            writePeriod(
                A,
                """{"id":"lone-paths","period":{"accountId":"$A","startedAt":$T,"sources":[
                {"source":{"group":"Other","path":"a\uD800b"},"delta":{"qp":1}},{"source":{"group":"Other","path":"a\uD801b"},"delta":{"qp":2}},
                {"source":{"group":"Other","path":"a?b"},"delta":{"qp":4}},{"source":{"group":"Other","path":"a\uDC00b"},"delta":{"qp":8}},
                {"source":{"group":"Other","path":"a\uD800b"},"delta":{"qp":16}},{"source":{"group":"Other","path":"odd/\uD800"},"delta":{"qp":32}},
                {"source":{"group":"Other","path":"odd/x"},"delta":{"qp":64}}]}}""",
            )
            at(T + 1).restart().running(true).publish().respond("odd/x", fruit(A, 8))
            at(T + 2).restart().running(true).publish().at(T + 3).running(false)
        },
        OutsideScenario(
            "period-ids-that-differ-only-in-a-lone-surrogate-delete-their-own-entry",
            listOf("surrogates", "delete"),
        ) {
            val c = "7003"
            at(
                T,
            ).start().respond(
                "login/top",
                login(A),
            ).respond("login/top", login(B)).respond("login/top", login(c)).save()
            writePeriod(
                A,
                """{"id":"p\uD800","period":{"accountId":"$A","startedAt":$T,"sources":[{"source":{"group":"Shop"},"delta":{"qp":1}}]}}""",
            )
            writePeriod(
                B,
                """{"id":"p\uD801","period":{"accountId":"$B","startedAt":$T,"sources":[{"source":{"group":"Shop"},"delta":{"qp":2}}]}}""",
            )
            writePeriod(
                c,
                """{"id":"p\uDC00","period":{"accountId":"$c","startedAt":$T,"sources":[{"source":{"group":"Shop"},"delta":{"qp":4}}]}}""",
            )
            at(
                T + 1,
            ).restart().running(
                true,
            ).deleteEntry("p?").deleteEntry("p\uD801").deleteEntry("p\uDC00").deleteEntry("p\uD800").running(false)
        },
        OutsideScenario(
            "raw-invalid-bytes-and-an-escaped-replacement-character-read-alike",
            listOf("surrogates", "delete"),
        ) {
            fun utf8(text: String) = text.toByteArray(Charsets.UTF_8)
            val lone = byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte())
            val overlong = byteArrayOf(0xC0.toByte(), 0x80.toByte())
            val cut = byteArrayOf(0xE2.toByte(), 0x82.toByte())
            at(T).start().respond("login/top", login(A)).respond("login/top", login(B)).save()
            writePeriodBytes(
                A,
                utf8("""{"id":"p""") + lone +
                    utf8(
                        """","period":{"accountId":"$A","startedAt":$T,"sources":[{"source":{"group":"Other","path":"a""",
                    ) +
                    lone +
                    utf8(
                        """b"},"delta":{"qp":1}},{"source":{"group":"Other","path":"a\uFFFDb"},"delta":{"qp":2}},{"source":{"group":"Other","path":"c""",
                    ) +
                    overlong + utf8("""d"},"delta":{"qp":4}},{"source":{"group":"Other","path":"e""") + cut +
                    utf8("""f"},"delta":{"qp":8}},{"source":{"group":"Other","path":"odd/x"},"delta":{"qp":16}}]}}"""),
            )
            writePeriod(
                B,
                """{"id":"p\uFFFD","period":{"accountId":"$B","startedAt":$T,"sources":[{"source":{"group":"Shop"},"delta":{"qp":32}}]}}""",
            )
            at(T + 1).restart().running(true).publish().respond("odd/x", fruit(A, 8))
            at(T + 2).deleteEntry("p\uFFFD").deleteEntry("p\uFFFD").at(T + 3).running(false)
        },
        OutsideScenario(
            "a-new-day-login-whose-hand-over-fails-keeps-the-old-period-and-opens-nothing",
            listOf("failure", "day-boundary"),
        ) {
            at(kst(10, 21)).start().respond("login/top", login()).respond("item/recover", fruit(num = 8))
            at(kst(11, 4, 31)).failNextHandOver().respond("login/top", login(fruit = 50, grant = 370))
            publish().at(kst(11, 5)).respond("item/recover", fruit(num = 49)).at(kst(11, 6)).running(false)
        },
        OutsideScenario("a-new-day-login-whose-save-fails-keeps-the-old-period", listOf("failure", "day-boundary")) {
            at(kst(10, 21)).start().respond("login/top", login()).respond("item/recover", fruit(num = 8))
            at(kst(11, 4, 31)).blockState(A).respond("login/top", login(fruit = 50, grant = 370))
            unblockState(
                A,
            ).publish().at(kst(11, 5)).respond("item/recover", fruit(num = 49)).at(kst(11, 6)).running(false)
        },
    )
}

class CaptureC2OutsideCorpusTest {
    @TempDir lateinit var directory: File

    private val folder get() = File(
        System.getProperty("fga.captureC2Outside") ?: error("fga.captureC2Outside is not set"),
    )

    private fun files(): Map<String, ByteArray> {
        val out = sortedMapOf<String, ByteArray>()
        out["values/between.json"] = OutsideCorpus.lines(OutsideCorpus.betweenCases())
        out["values/plus.json"] = OutsideCorpus.lines(OutsideCorpus.plusCases())
        out["values/add.json"] = OutsideCorpus.lines(OutsideCorpus.addCases())
        out["values/merge.json"] = OutsideCorpus.lines(OutsideCorpus.mergeCases())
        out["values/login.json"] = OutsideCorpus.lines(OutsideCorpus.loginCases())
        out["values/source.json"] = OutsideCorpus.lines(OutsideCorpus.sourceCases())
        out["values/game-day.json"] = OutsideCorpus.lines(OutsideCorpus.gameDayCases())
        out["values/period-file.json"] = OutsideCorpus.lines(OutsideCorpus.periodFileValues())
        for (scenario in OutsideScenarios.all) {
            val run = OutsideRun(File(directory, scenario.name))
            run.(scenario.play)()
            out["sessions/${scenario.name}.json"] = buildJsonObject {
                put("covers", JsonArray(scenario.covers.map(::JsonPrimitive)))
                put("states", run.statesJson())
                put("calls", JsonArray(run.calls))
            }.toString().toByteArray(Charsets.UTF_8)
        }
        return out
    }

    private fun onDisk(): Map<String, ByteArray> = folder.walkTopDown()
        .filter { it.isFile && it.name != ".gitattributes" }
        .associate { it.relativeTo(folder).invariantSeparatorsPath to it.readBytes() }

    @Test fun writeCorpus() {
        assumeTrue(System.getenv("FGA_C2_OUTSIDE_WRITE") == "1", "FGA_C2_OUTSIDE_WRITE is not set")
        folder.mkdirs()
        folder.walkTopDown().filter {
            it.isFile && it.name != ".gitattributes"
        }.forEach { assertTrue(it.delete(), it.path) }
        val files = files()
        files.forEach { (path, bytes) -> File(folder, path).also { it.parentFile.mkdirs() }.writeBytes(bytes) }
        println("C2 OUTSIDE CORPUS files=${files.size} bytes=${files.values.sumOf { it.size }}")
    }

    @Test fun corpusMatchesTheKotlinOutsideLog() {
        val expected = files()
        val disk = onDisk()
        assertEquals(expected.keys, disk.keys)
        for ((path, bytes) in expected) assertTrue(bytes.contentEquals(disk.getValue(path)), "differs: $path")
    }

    @Test fun everyScenarioReachesWhatItCovers() {
        val sessions = files().filterKeys {
            it.startsWith("sessions/")
        }.mapValues { Json.parseToJsonElement(String(it.value, Charsets.UTF_8)).jsonObject }
        val calls = sessions.values.flatMap { (it["calls"] as JsonArray).map { c -> c.jsonObject } }
        fun expect(c: JsonObject) = c["expect"]!!.jsonObject
        assertTrue(calls.any { (expect(it)["handOvers"] as JsonArray).isNotEmpty() })
        assertTrue(calls.any { expect(it)["failure"] !is JsonNull })
        assertTrue(calls.any { expect(it)["warnings"]!!.jsonPrimitive.content != "0" })
        assertTrue(
            calls.any {
                it["call"]!!.jsonPrimitive.content == "collect" &&
                    it["newLogin"]!!.jsonPrimitive.content == "false" &&
                    it["path"]!!.jsonPrimitive.content == "login/top"
            },
        )
        assertTrue(calls.any { it["call"]!!.jsonPrimitive.content == "collect" && it["server"] is JsonNull })
        val names = OutsideScenarios.all.map { it.name }
        assertEquals(names.size, names.toSet().size)
    }
}
