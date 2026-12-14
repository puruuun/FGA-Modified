package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.OutsidePeriod
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// docs/design/0027-capture-rust.md, #952
internal class OldFilesCase(val name: String, val covers: String, val before: Map<String, ByteArray>)

internal object OldFilesCases {
    const val NOW = 1_800_000_000L
    const val LAST = 1_790_000_000L

    private fun text(value: String) = value.toByteArray(Charsets.UTF_8)

    fun state(
        userId: String?,
        name: String = "Old Master",
        last: Long = LAST,
        extraTables: List<Pair<String, String>> = emptyList(),
        userGameRows: String? = null,
    ): String {
        val id = userId?.let { "\"userId\":\"$it\"," }.orEmpty()
        val game =
            userGameRows ?: """[{$id"name":"$name","lv":90,"qp":777,"actMax":142,"actRecoverAt":${NOW + 600},""" +
                """"friendPoint":12}]"""
        val tables = linkedMapOf(
            "userGame" to game,
            "userItem" to """[{"userId":"$userId","itemId":100,"num":5},{"userId":"$userId","itemId":16,"num":30}]""",
            "userSvtCollection" to """[{"userId":"$userId","svtId":100100,"friendship":1000}]""",
            "userSvt" to """[{"userId":"$userId","id":1,"svtId":100100,"lv":80}]""",
        )
        extraTables.forEach { (k, v) -> tables[k] = v }
        return AccountState(tables, "[{\"nid\":\"login\",\"resCode\":\"00\"}]", null, last - 1000, last).toJson()
    }

    private fun friends(grand: Boolean = false) = if (grand) {
        """{"updatedAt":1789999000,"friends":{"80001":{"userId":"80001","name":"Friend A","lv":120,"friendCode":"123 456 789","mainDeckIds":[1],"eventDeckIds":[],"lastLogin":1789990000,"slots":[{"deckId":1,"classId":1,"svtId":100100,"lv":90,"np":1,"skills":[10,9,8],"appends":[10,null,null,null,null],"ceId":9400340,"ceLimitCount":4,"ceLv":100,"ce2Id":9400350,"ce2LimitCount":4,"ce2Lv":100,"updatedAt":1789990000,"grand":true}],"grandSlots":[{"seat":1,"svtId":100100,"lv":90,"np":1,"skills":[10,9,8],"appends":[10,null,null,null,null],"ce1":{"id":1,"limitCount":4,"lv":100},"ce3":{"id":2,"limitCount":0,"lv":1},"bondCeId":3,"bondEffect":"NpCharge"}]}}}"""
    } else {
        """{"updatedAt":1789999000,"friends":{"80001":{"userId":"80001","name":"Friend A","lv":120,"friendCode":"123 456 789","mainDeckIds":[1],"lastLogin":1789990000,"slots":[{"deckId":1,"classId":1,"svtId":100100,"lv":90,"np":1,"skills":[10,9,8],"appends":[10,null,null,null,null],"ceId":9400340,"ceLimitCount":4,"ceLv":100,"updatedAt":1789990000}]},"80002":{"userId":"80002"}}}"""
    }

    private fun summaryJson(id: String, name: String? = "Old Master", last: Long = LAST, friendCount: Int? = null) =
        buildJsonObject {
            put("userId", id)
            put("gameName", name)
            put(
                "summary",
                buildJsonObject {
                    put("masterName", name ?: "")
                    put("level", 90)
                    put("ap", 100)
                    put("apMax", 142)
                    put("carryOverActPoint", 0)
                    put("stone", 0)
                    put("freeStone", 0)
                    put("chargeStone", 0)
                    put("fragments", 30)
                    put("goldenApples", 5)
                    put("silverApples", 0)
                    put("bronzeApples", 0)
                    put("copperApples", 0)
                    put("bronzeSaplings", 0)
                    put("tickets", 0)
                    put("manaPrisms", 0)
                    put("rarePrisms", 0)
                    put("qp", 777)
                    put("snapshotTime", last - 1000)
                    put("lastUpdateTime", last)
                    put("actRecoverAt", NOW + 600)
                },
            )
            friendCount?.let {
                put("friendCount", it)
                put("friendUpdatedAt", 1789999000)
            }
        }.toString()

    private fun period(
        id: String,
        sources: String = "[]",
        total: String = "{}",
        fruit: String = "{}",
        extra: String = "",
        baseline: String? = null,
        baselineTime: Long = LAST + 500,
        pendingId: String = "period-$id",
        logins: String? = null,
    ): String {
        val loginPart = logins?.let { ""","logins":$it""" }.orEmpty()
        val baselinePart = baseline?.let { ""","resourceBaseline":$it,"baselineTime":$baselineTime""" }.orEmpty()
        return """{"id":"$pendingId","period":{"accountId":"$id","startedAt":${LAST + 100},""" +
            """"endedAt":${LAST + 200},"sources":$sources,"total":$total,""" +
            """"fruitUsed":$fruit$loginPart$extra}$baselinePart}"""
    }

    private val SHOP = """{"source":{"group":"Shop"},"delta":{"items":{"100":-2},"qp":-100},"fruitUsed":{"100":2}}"""

    val all: List<OldFilesCase> by lazy { build() }

    private fun build(): List<OldFilesCase> {
        val out = ArrayList<OldFilesCase>()
        fun case(name: String, covers: String, vararg files: Pair<String, String>) {
            out += OldFilesCase(name, covers, files.associate { it.first to text(it.second) })
        }
        fun folder(
            id: String,
            state: String? = state(id),
            account: String? = null,
            summary: String? = null,
            friends: String? = null,
            periodText: String? = null,
        ): Array<Pair<String, String>> = listOfNotNull(
            state?.let { "accounts/$id/account-state.json" to it },
            account?.let { "accounts/$id/account.json" to it },
            summary?.let { "accounts/$id/summary.json" to it },
            friends?.let { "accounts/$id/friends.json" to it },
            periodText?.let { "accounts/$id/outside-period.json" to it },
        ).toTypedArray()

        case("folder-without-summary-readable", "folder without summary", *folder("7001"))
        case(
            "folder-without-summary-with-metadata-and-friends",
            "folder without summary; friends",
            *folder("7001", account = """{"customName":"Mine","server":"JP"}""", friends = friends()),
        )
        case(
            "folder-without-summary-friends-unreadable",
            "folder without summary; friends unreadable",
            *folder("7001", friends = "[]"),
        )
        case(
            "folder-without-summary-other-player-tables",
            "folder without summary; other player tables",
            *folder(
                "7001",
                state = state(
                    "7001",
                    extraTables = listOf(
                        "otherUserGame" to """[{"userId":"1"}]""",
                        "userFollower" to """[{"userId":"2"}]""",
                        "userRecommendFollower" to """[{"userId":"3"}]""",
                    ),
                ),
            ),
        )
        case(
            "folder-without-summary-one-other-player-table",
            "folder without summary; other player tables",
            *folder("7001", state = state("7001", extraTables = listOf("userFollower" to """[]"""))),
        )
        case(
            "folder-without-summary-unreadable-state",
            "folder without summary; " +
                "unreadable state",
            *folder("7001", state = "{broken"),
        )
        case(
            "folder-without-summary-state-with-a-bad-earlier-table",
            "folder without summary; unreadable state",
            *folder(
                "7001",
                state = state("7001").replaceFirst("{\"tables\":{", "{\"tables\":{\"userGame\":1,"),
            ),
        )
        case(
            "folder-without-summary-state-with-a-bad-earlier-snapshot-time",
            "folder without summary; unreadable state",
            *folder(
                "7001",
                state = state("7001").replaceFirst("\"snapshotTime\":", "\"snapshotTime\":\"bad\",\"snapshotTime\":"),
            ),
        )
        case(
            "folder-without-summary-state-with-a-bad-earlier-tables-object",
            "folder without summary; unreadable state",
            *folder(
                "7001",
                state = state("7001").replaceFirst("{\"tables\":", "{\"tables\":{\"userGame\":1},\"tables\":"),
            ),
        )
        case(
            "folder-without-summary-missing-state",
            "folder without summary; " +
                "unreadable state",
            *folder("7001", state = null, account = """{"server":"JP"}"""),
        )
        case(
            "folder-without-summary-unknown-top-level-key",
            "unknown key",
            *folder("7001", state = state("7001").replaceFirst("{\"tables\"", "{\"extra\":1,\"tables\"")),
        )
        case("folder-without-summary-id-differs-from-folder-name", "id differs", *folder("7001", state = state("7009")))
        case("folder-without-summary-no-user-id", "id differs", *folder("7001", state = state(null)))
        case(
            "folder-without-summary-two-user-ids",
            "id differs",
            *folder("7001", state = state("7001", userGameRows = """[{"userId":"7001"},{"userId":"7002"}]""")),
        )
        case(
            "folder-without-summary-same-user-id-twice",
            "single account id",
            *folder(
                "7001",
                state = state("7001", userGameRows = """[{"userId":"7001","name":"A"},{"userId":"7001","name":"B"}]"""),
            ),
        )
        case(
            "folder-without-summary-numeric-user-id",
            "single account id",
            *folder("7001", state = state("7001", userGameRows = """[{"userId":7001,"name":"A"}]""")),
        )
        case(
            "folder-with-a-space-in-its-name-is-ignored",
            "unsafe folder",
            *folder("70 01", state = state("70 01")),
            *folder("7001"),
        )
        case(
            "folder-with-unsafe-name-is-ignored",
            "unsafe folder",
            *folder("a.b", state = state("a.b")),
            *folder("7001"),
        )
        case(
            "folder-summary-id-differs-from-folder-name",
            "summary id differs",
            *folder("7001", summary = summaryJson("7009")),
        )
        case("folder-summary-unreadable-state-is-rebuilt", "summary unreadable", *folder("7001", summary = "{oops"))
        case(
            "folder-with-summary-state-is-not-read-at-start",
            "summary present; state unreadable",
            *folder("7001", state = "{broken", summary = summaryJson("7001")),
        )
        case(
            "folder-with-summary-unknown-top-level-key",
            "unknown key",
            *folder(
                "7001",
                state = state("7001").replaceFirst("{\"tables\"", "{\"extra\":1,\"tables\""),
                summary = summaryJson("7001"),
            ),
        )
        case(
            "folder-with-summary-and-friends-before-grand-fields",
            "friends before grand fields",
            *folder("7001", summary = summaryJson("7001", friendCount = 2), friends = friends()),
        )
        case(
            "folder-with-summary-and-friends-with-grand-fields",
            "friends current format",
            *folder("7001", summary = summaryJson("7001", friendCount = 1), friends = friends(grand = true)),
        )
        case(
            "folder-account-json-unreadable-falls-back-to-kr",
            "account.json unreadable",
            *folder("7001", account = "{", summary = summaryJson("7001")),
        )
        case(
            "folder-summary-without-optional-fields",
            "summary old",
            *folder(
                "7001",
                summary = """{"userId":"7001","summary":{"masterName":"Old","level":1,"ap":0,"apMax":0,""" +
                    """"carryOverActPoint":0,"stone":0,"freeStone":0,"chargeStone":0,"fragments":0,""" +
                    """"goldenApples":0,"silverApples":0,"bronzeApples":0,"copperApples":0,""" +
                    """"bronzeSaplings":0,"tickets":0,"manaPrisms":0,"rarePrisms":0,"qp":0,""" +
                    """"snapshotTime":1,"lastUpdateTime":2}}""",
            ),
        )

        case(
            "markers-current-and-per-server",
            "current markers",
            *folder("7001", account = """{"server":"KR"}""", summary = summaryJson("7001", last = LAST)),
            *folder("7002", account = """{"server":"JP"}""", summary = summaryJson("7002", last = LAST + 10)),
            "accounts/current" to "7001",
            "accounts/current-KR" to "7001",
            "accounts/current-JP" to "7002",
        )
        case(
            "markers-pointing-at-missing-accounts",
            "current markers",
            *folder("7001", summary = summaryJson("7001")),
            "accounts/current" to "9999",
            "accounts/current-KR" to "9999",
            "accounts/current-JP" to "7001",
        )
        case(
            "markers-absent-newest-account-is-current",
            "current markers",
            *folder("7001", summary = summaryJson("7001", last = LAST)),
            *folder(
                "7002",
                summary = summaryJson(
                    "7002",
                    last =
                    LAST + 10,
                ),
            ),
            *folder("7003", summary = summaryJson("7003", last = LAST + 10)),
        )
        case(
            "markers-per-server-label-mismatch",
            "current markers",
            *folder("7001", account = """{"server":"JP"}""", summary = summaryJson("7001")),
            "accounts/current-KR" to "7001",
        )

        val shopPeriod =
            period("7001", sources = "[$SHOP]", total = """{"items":{"100":-2},"qp":-100}""", fruit = """{"100":2}""")
        case(
            "period-without-logins-and-script-fields",
            "period file without logins; " +
                "entry without script",
            *folder("7001", summary = summaryJson("7001"), periodText = shopPeriod),
        )
        case(
            "period-with-logins",
            "period file with logins",
            *folder(
                "7001",
                summary = summaryJson("7001"),
                periodText = period(
                    "7001",
                    sources = """[{"source":{"group":"Login","script":false},"delta":{"friendPoint":15}}]""",
                    total = """{"friendPoint":15}""",
                    logins =
                    """[{"at":${LAST + 150},"friend":10,"follow":5,"normal":{"svtId":100100,""" +
                        """"friendPoint":3}}]""",
                ),
            ),
        )
        case(
            "period-duplicated-source",
            "duplicated source",
            *folder(
                "7001",
                summary = summaryJson("7001"),
                periodText = period(
                    "7001",
                    sources = """[{"source":{"group":"Shop"},"delta":{"items":{"100":-2}},"fruitUsed":{"100":2}},""" +
                        """{"source":{"group":"Shop"},"delta":{"items":{"100":-1,"101":3},"qp":5},""" +
                        """"fruitUsed":{"100":1,"101":0}}]""",
                    total = """{"items":{"100":-3,"101":3},"qp":-95}""",
                ),
            ),
        )
        case(
            "period-unknown-source-name-reads-as-other",
            "unknown source name",
            *folder(
                "7001",
                summary = summaryJson("7001"),
                periodText = period(
                    "7001",
                    sources = """[{"source":{"group":"Gizmo"},"delta":{"mana":4}},{"source":{"group":"Widget"},""" +
                        """"delta":{"mana":6}}]""",
                    total = """{"mana":10}""",
                ),
            ),
        )
        case(
            "period-unknown-source-name-with-path",
            "unknown source name",
            *folder(
                "7001",
                summary = summaryJson("7001"),
                periodText = period(
                    "7001",
                    sources = """[{"source":{"group":"Gizmo","path":"a/b"},"delta":{"mana":4}},""" +
                        """{"source":{"group":"Other","path":"a/b"},"delta":{"mana":6}}]""",
                    total = """{"mana":10}""",
                ),
            ),
        )
        case(
            "period-entry-with-script-flag",
            "entry with script",
            *folder(
                "7001",
                summary = summaryJson("7001"),
                periodText = period(
                    "7001",
                    sources = """[{"source":{"group":"Shop","script":true},"delta":{"qp":-5}},""" +
                        """{"source":{"group":"Shop"},"delta":{"qp":-6}}]""",
                    total = """{"qp":-11}""",
                ),
            ),
        )
        case(
            "period-empty-delta-period-is-not-published",
            "empty period",
            *folder(
                "7001",
                summary = summaryJson("7001"),
                periodText = period("7001", sources = """[{"source":{"group":"Shop"},"delta":{}}]"""),
            ),
        )
        case(
            "period-checkpoint-without-card-tables",
            "old checkpoint without card tables",
            *folder(
                "7001",
                summary = summaryJson("7001"),
                periodText = period(
                    "7001",
                    sources = "[$SHOP]",
                    total = """{"items":{"100":-2}}""",
                    baseline = """{"userGame":[{"userId":"7001","name":"Baseline Master","qp":9}],""" +
                        """"userItem":[{"userId":"7001","itemId":100,"num":2}]}""",
                ),
            ),
        )
        case(
            "period-checkpoint-with-card-tables",
            "checkpoint with card tables; table order",
            *folder(
                "7001",
                summary = summaryJson("7001"),
                periodText = period(
                    "7001",
                    sources = "[$SHOP]",
                    total = """{"items":{"100":-2}}""",
                    baseline = """{"userSvt":[{"userId":"7001","id":1,"svtId":100100,"lv":99}],""" +
                        """"userItem":[{"userId":"7001","itemId":100,"num":2}],""" +
                        """"userGame":[{"userId":"7001","name":"Baseline Master","qp":9}],""" +
                        """"userCommandCode":[]}""",
                ),
            ),
        )
        case(
            "period-checkpoint-older-than-the-summary-is-not-restored",
            "baseline time",
            *folder(
                "7001",
                summary = summaryJson("7001"),
                periodText = period(
                    "7001",
                    sources = "[$SHOP]",
                    baseline = """{"userGame":[{"userId":"7001","name":"Baseline Master"}]}""",
                    baselineTime = LAST - 1,
                ),
            ),
        )
        case(
            "period-checkpoint-at-the-summary-time-is-restored",
            "baseline time",
            *folder(
                "7001",
                summary = summaryJson("7001"),
                periodText = period(
                    "7001",
                    sources = "[$SHOP]",
                    baseline = """{"userGame":[{"userId":"7001","name":"Baseline Master"}]}""",
                    baselineTime = LAST,
                ),
            ),
        )
        case(
            "period-checkpoint-with-a-non-resource-table",
            "baseline tables",
            *folder(
                "7001",
                summary = summaryJson("7001"),
                periodText = period(
                    "7001",
                    sources = "[$SHOP]",
                    baseline = """{"userGame":[{"userId":"7001","name":"Baseline Master"}],""" +
                        """"userSvtCollection":[{"svtId":1}],"tblUserGame":[{"userId":"7001",""" +
                        """"friendPoint":3}]}""",
                ),
            ),
        )
        case(
            "period-checkpoint-without-state-file",
            "baseline without state",
            *folder(
                "7001",
                state = null,
                summary = summaryJson("7001"),
                periodText = period(
                    "7001",
                    sources = "[$SHOP]",
                    baseline = """{"userGame":[{"userId":"7001","name":"Baseline Master"}]}""",
                ),
            ),
        )
        case(
            "period-account-id-differs-from-the-folder",
            "period account id",
            *folder("7001", summary = summaryJson("7001"), periodText = period("7002", sources = "[$SHOP]")),
        )
        case(
            "period-file-unreadable",
            "period unreadable",
            *folder("7001", summary = summaryJson("7001"), periodText = "{bad"),
        )
        case(
            "period-file-unknown-top-level-key",
            "period unknown key",
            *folder(
                "7001",
                summary = summaryJson("7001"),
                periodText = period("7001", sources = "[$SHOP]").replaceFirst("{\"id\"", "{\"extra\":1,\"id\""),
            ),
        )
        case(
            "period-file-without-an-account-summary-is-not-read",
            "period of an unlisted account",
            *folder("7001", state = "{broken", periodText = period("7001", sources = "[$SHOP]")),
        )
        case(
            "periods-of-two-accounts",
            "two periods",
            *folder("7001", summary = summaryJson("7001"), periodText = period("7001", sources = "[$SHOP]")),
            *folder(
                "7002",
                summary = summaryJson("7002", last = LAST + 60),
                periodText = period(
                    "7002",
                    sources = """[{"source":{"group":"Summon"},"delta":{"qp":-300}}]""",
                    baseline = """{"userGame":[{"userId":"7002","name":"B"}]}""",
                    baselineTime = LAST + 100,
                ),
            ),
        )
        case(
            "periods-and-warnings-of-several-accounts",
            "several periods; unreadable folders",
            *folder("7001", summary = summaryJson("7001"), periodText = period("7001", sources = "[$SHOP]")),
            *folder(
                "7002",
                summary = summaryJson("7002", last = LAST + 60),
                periodText = period("7002", sources = "[$SHOP]"),
            ),
            *folder("7003", summary = summaryJson("7003", last = LAST + 90), periodText = "{bad"),
            *folder("7004", state = "{broken"),
            *folder("7005", state = "{broken"),
            *folder("7006", summary = summaryJson("7006"), periodText = period("7007", sources = "[$SHOP]")),
        )
        return out
    }
}

class CaptureC2OldFilesCorpusTest {
    @TempDir lateinit var scratch: File
    private val folder = File(requireNotNull(System.getProperty("fga.captureC2OldFiles")) { "fga.captureC2OldFiles" })
    private val full = Json { encodeDefaults = true }

    private fun walk(root: File): Map<String, ByteArray> {
        if (!root.exists()) return emptyMap()
        return root.walkTopDown().filter { it.isFile }.associate {
            it.relativeTo(root).invariantSeparatorsPath to
                it.readBytes()
        }
            .toSortedMap()
    }

    private fun listingFree(entries: List<OutsideLogEntry>): List<OutsideLogEntry> = entries.sortedWith(
        compareBy({
            it.accountId
        }, { it.id }),
    )

    private fun listingFreeWarnings(warnings: List<String>): List<String> = warnings.sorted()

    private fun run(case: OldFilesCase, index: Int): Pair<JsonObject, Map<String, ByteArray>> {
        val capture = File(scratch, "case-$index/capture")
        case.before.forEach { (rel, bytes) -> File(capture, rel).apply { parentFile.mkdirs() }.writeBytes(bytes) }
        val warnings = ArrayList<String>()
        var outsideWarnings = 0
        val accounts = CaptureAccounts(warn = { warnings += it })
        val written = ArrayList<OutsideLogEntry>()
        accounts.load(capture)
        val session = CaptureOutsideSession(accounts, written::add, { OldFilesCases.NOW }, { outsideWarnings += 1 })
        session.load(capture)
        if (accounts.hasUnsaved) accounts.save()
        val after = walk(capture)
        val statuses = (case.before.keys + after.keys).toSortedSet().associateWith { rel ->
            val before = case.before[rel]
            val now = after[rel]
            when {
                before == null -> "created"
                now == null -> "deleted"
                before.contentEquals(now) -> "unchanged"
                else -> "written"
            }
        }
        val golden = buildJsonObject {
            put("currentId", accounts.currentId)
            put(
                "currentServers",
                JsonObject(
                    accounts.currentServers.toSortedMap().mapValues {
                        JsonPrimitive(it.value)
                    },
                ),
            )
            put(
                "accounts",
                JsonArray(
                    accounts.accounts(OldFilesCases.NOW).map { account ->
                        buildJsonObject {
                            put("id", account.id)
                            put("displayName", account.displayName)
                            put("server", account.server)
                            put("lastUpdateTime", account.lastUpdateTime)
                            put(
                                "summary",
                                full.encodeToJsonElement(
                                    io.github.fate_grand_automata.scripts.capture.AccountSummary.serializer(),
                                    account.summary,
                                ),
                            )
                            put("friendCount", account.friendCount)
                            put("friendUpdatedAt", account.friendUpdatedAt)
                            put(
                                "roster",
                                accounts.roster(account.id)?.let { Json.parseToJsonElement(it.toJson()) } ?: JsonNull,
                            )
                            val state = accounts.readState(account.id)
                            put(
                                "state",
                                if (state == null) {
                                    JsonNull
                                } else {
                                    buildJsonObject {
                                        put("tables", JsonArray(state.rawTables.keys.map { JsonPrimitive(it) }))
                                        put("snapshotTime", state.snapshotTime)
                                        put("lastUpdateTime", state.lastUpdateTime)
                                    }
                                },
                            )
                        }
                    },
                ),
            )
            put(
                "openPeriods",
                JsonArray(
                    listingFree(session.openEntries.value).map { entry ->
                        buildJsonObject {
                            put("id", entry.id)
                            put("accountId", entry.accountId)
                            put("accountName", entry.accountName)
                            put("startedAt", entry.startedAt)
                            put("endedAt", entry.endedAt)
                            put("period", full.encodeToJsonElement(OutsidePeriod.serializer(), entry.period))
                        }
                    },
                ),
            )
            put("closedEntries", written.size)
            put("warnings", JsonArray(listingFreeWarnings(warnings).map { JsonPrimitive(it) }))
            put("outsideWarnings", outsideWarnings)
            put("files", JsonObject(statuses.mapValues { JsonPrimitive(it.value) }))
        }
        val changed = after.filter { (rel, bytes) -> case.before[rel]?.contentEquals(bytes) != true }
        return golden to changed
    }

    private fun files(): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        OldFilesCases.all.forEachIndexed { index, case ->
            case.before.forEach { (rel, bytes) -> out["${case.name}/before/$rel"] = bytes }
            val (golden, changed) = run(case, index)
            changed.forEach { (rel, bytes) -> out["${case.name}/after/$rel"] = bytes }
            out["${case.name}/golden.json"] = golden.toString().toByteArray(Charsets.UTF_8)
        }
        return out
    }

    @Test fun writeCorpus() {
        assumeTrue(System.getenv("FGA_C2_CORPUS_WRITE") == "1", "FGA_C2_CORPUS_WRITE is not set")
        folder.mkdirs()
        folder.listFiles { f -> f.name != ".gitattributes" }!!.forEach { assertTrue(it.deleteRecursively(), it.path) }
        val files = files()
        files.forEach { (rel, bytes) -> File(folder, rel).apply { parentFile.mkdirs() }.writeBytes(bytes) }
        println("C2 OLD FILES CORPUS cases=${OldFilesCases.all.size} files=${files.size}")
    }

    @Test fun corpusMatchesTodaysKotlinLoad() {
        val expected = files()
        val onDisk = folder.walkTopDown().filter {
            it.isFile &&
                !(it.name == ".gitattributes" && it.parentFile == folder)
        }
            .associate { it.relativeTo(folder).invariantSeparatorsPath to it.readBytes() }
        val problems = ArrayList<String>()
        (expected.keys - onDisk.keys).sorted().forEach { problems += "missing file $it" }
        (onDisk.keys - expected.keys).sorted().forEach { problems += "stale file $it" }
        for ((rel, bytes) in expected) {
            val disk = onDisk[rel] ?: continue
            if (!disk.contentEquals(bytes)) problems += "differs: $rel"
        }
        assertTrue(problems.isEmpty(), "${problems.size} problems, first: ${problems.take(15)}")
    }

    @Test fun listingOrderedListsAreSortedBeforeTheyReachTheGolden() {
        fun entry(id: String, account: String) = OutsideLogEntry(id, account, "n", 1, 2, OutsidePeriod(account, 1))
        val listed = listOf(entry("b", "7002"), entry("a", "7001"), entry("c", "7001"))
        assertEquals(listOf("a", "c", "b"), listingFree(listed).map { it.id })
        assertEquals(listingFree(listed), listingFree(listed.reversed()))
        assertEquals(listOf("a", "b"), listingFreeWarnings(listOf("b", "a")))
    }

    @Test fun theGoldenDoesNotDependOnTheOrderTheFoldersWereCreatedIn() {
        val case = OldFilesCases.all.first { it.name == "periods-of-two-accounts" }
        val reversed = OldFilesCase(
            case.name,
            case.covers,
            case.before.entries.reversed().associate {
                it.key to
                    it.value
            },
        )
        assertEquals(run(case, 900).first.toString(), run(reversed, 901).first.toString())
    }

    @Test fun caseNamesAreUniqueAndFolderSafe() {
        val names = OldFilesCases.all.map { it.name }
        assertEquals(names.size, names.toSet().size)
        assertTrue(names.all { Regex("[a-z0-9]+(-[a-z0-9]+)*").matches(it) })
    }

    @Test fun everyOldFormatInTheDesignHasACase() {
        val covers = OldFilesCases.all.map { it.covers }.toSet()
        for (needed in listOf(
            "folder without summary", "folder without summary; other player tables",
            "folder without summary; " +
                "unreadable state",
            "id differs", "single account id", "unsafe folder", "friends before grand fields",
            "period file without logins; " +
                "entry without script",
            "duplicated source",
            "unknown source name", "old checkpoint without card tables", "unknown key",
        )) {
            assertTrue(needed in covers, needed)
        }
    }
}
