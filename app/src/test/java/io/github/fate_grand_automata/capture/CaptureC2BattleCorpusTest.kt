package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.BattleGains
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.CapturedBattle
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser
import io.github.fate_grand_automata.scripts.capture.RunGains
import io.github.fate_grand_automata.scripts.capture.add
import io.github.fate_grand_automata.scripts.capture.applyParsed
import io.github.fate_grand_automata.scripts.capture.finish
import io.github.fate_grand_automata.scripts.capture.parse
import io.github.fate_grand_automata.scripts.capture.start
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// docs/design/0027-capture-rust.md, docs/qa/capture-c2.md, #952
internal class BattleCase(
    val name: String,
    val body: String,
    val prev: String? = null,
    val now: Long = BattleCorpusCases.NOW,
    val server: String = "KR",
    val path: String = "battle/result",
    val covers: List<String> = emptyList(),
)

internal class RunSequence(
    val name: String,
    val states: Map<String, String>,
    val bodies: Map<String, String>,
    val calls: List<JsonObject>,
    val covers: List<String> = emptyList(),
)

internal object BattleCorpusCases {
    const val NOW = 1_800_000_000L
    val KR = "https://${CaptureNames.GAME_HOST}"
    val JP = "https://${CaptureNames.JP_HOST}"
    val ids = listOf("7001", "7002")
    val logJson = Json { ignoreUnknownKeys = true }

    fun battleJson(battle: CapturedBattle?): JsonElement = if (battle == null) {
        JsonNull
    } else {
        buildJsonObject {
            put(
                "drops",
                battle.drops?.let { drops ->
                    JsonObject(
                        drops.entries.associate {
                            it.key.toString() to
                                JsonPrimitive(it.value)
                        },
                    )
                }
                    ?: JsonNull,
            )
            put(
                "bond",
                battle.bond?.let { rows ->
                    JsonArray(
                        rows.map { row ->
                            buildJsonObject {
                                put("slot", row.slot)
                                put("svtId", row.svtId)
                                put("oldRank", row.oldRank)
                                put("newRank", row.newRank)
                                put("cap", row.cap)
                                put("gained", row.gained)
                                put("initPos", row.initPos)
                            }
                        },
                    )
                } ?: JsonNull,
            )
        }
    }

    fun runText(run: RunGains?): JsonElement =
        run?.let { JsonPrimitive(logJson.encodeToString(RunGains.serializer(), it)) } ?: JsonNull

    fun storedText(run: RunGains?, timesRan: Int): JsonElement = runText(run?.withRunCount(timesRan)?.summarized())

    fun detailText(run: RunGains?): JsonElement =
        run?.let { JsonPrimitive(logJson.encodeToString(ListSerializer(BattleGains.serializer()), it.battles)) }
            ?: JsonNull

    fun target(server: String, path: String) = "${if (server == "JP") JP else KR}/$path"

    fun state(vararg tables: Pair<String, String>, login: String = "[]", snapshot: Long = 1, update: Long = 1): String =
        AccountState(
            tables.toMap().mapValues {
                Json.parseToJsonElement(it.value).jsonArray
            },
            Json.parseToJsonElement(login).jsonArray,
            snapshotTime = snapshot,
            lastUpdateTime = update,
        ).toJson()

    fun result(success: String, updated: String = "{}", extraCache: String = "") =
        """{"response":[{"nid":"battle_result","resCode":"00","success":$success}],"cache":{"updated":$updated$extraCache}}"""

    private const val DECK = """[{"id":1,"svtId":10,"userSvtId":1},{"id":2,"svtId":20,"userSvtId":2},
        {"id":3,"svtId":30,"userSvtId":3,"isFollowerSvt":true},{"id":4,"svtId":40,"userSvtId":4,"npcFollowerSvtId":99}]"""
    private const val JP_DECK = """[{"id":1,"svtId":10,"userSvtId":1},{"id":3,"svtId":30,"userSvtId":3,""" +
        """"followerType":1}]"""

    private fun deckResult(old: String, new: String, deck: String = DECK) =
        result("""{"myDeck":{"svts":$deck},"oldUserSvtCollection":$old}""", """{"userSvtCollection":$new}""")

    private fun bondBody(exceed: String, oldRank: String = "10", newRank: String = "10") = result(
        """{"myDeck":{"svts":[{"id":1,"userSvtId":1,"svtId":100}]},"oldUserSvtCollection":[{"svtId":100,"friendship":10,"friendshipRank":$oldRank}]}""",
        """{"userSvtCollection":[{"svtId":100,"friendship":20,"friendshipRank":$newRank,"friendshipExceedCount":$exceed}]}""",
    )

    private fun supportForm(extra: String) = result(
        """{"myDeck":{"svts":[{"id":1,"userSvtId":1,"svtId":100},{"id":2,"userSvtId":2,"svtId":200$extra}]},
        "oldUserSvtCollection":[{"svtId":100,"friendship":10,"friendshipRank":5},{"svtId":200,"friendship":10,"friendshipRank":5}]}""",
        """{"userSvtCollection":[{"svtId":100,"friendship":20,"friendshipRank":5},{"svtId":200,"friendship":20,"friendshipRank":5}]}""",
    )

    private val setupDeck =
        state(
            "battle" to """[{"id":1,"questId":1},{"id":2,"questId":94000101,"battleInfo":{"myDeck":{"svts":[
        {"id":11,"userSvtId":101,"svtId":901,"initPos":1,"isFollowerSvt":false,"followerType":0},
        {"id":12,"userSvtId":102,"svtId":902,"initPos":2,"isFollowerSvt":true,"followerType":1},
        {"id":13,"userSvtId":103,"svtId":903,"initPos":3,"isFollowerSvt":false,"followerType":0}]}}}]""",
        )

    private val fruits = state(
        "userItem" to """[{"userId":"7001","itemId":100,"num":5},{"userId":"7001","itemId":101,"num":4},
        {"userId":"7001","itemId":49,"num":5},{"userId":"7001","itemId":6510,"num":1}]""",
        "userGame" to """[{"userId":"7001","exp":1000}]""",
    )

    val NUMBER_FORMS =
        listOf(
            "\"+5\"", "+5", "\"-5\"", "-5", "\"٥\"", "\"5.0\"", "5.0", "\" 5\"", "\"0x5\"", "\"1e1\"", "1e1",
            "\"5a\"", "true", "null",
        )

    val cases: List<BattleCase> by lazy { buildCases() }

    private fun buildCases(): List<BattleCase> {
        val out = ArrayList<BattleCase>()
        fun add(
            name: String,
            body: String,
            prev: String? = null,
            covers: List<String> = emptyList(),
            server: String = "KR",
            path: String = "battle/result",
            now: Long = NOW,
        ) {
            out +=
                BattleCase(name, body, prev, now, server, path, covers)
        }

        add(
            "gains-items-summed-by-type-and-object-without-qp-twice",
            result(
                """{"resultDropInfos":[
            {"type":2,"objectId":6510,"num":2,"userSvtId":0},{"type":2,"objectId":6510,"num":3},{"type":3,"objectId":6510,"num":1},
            {"type":2,"objectId":1,"num":1000},{"type":2,"objectId":1,"num":2000}]}""",
            ),
            covers = listOf("q15"),
        )
        add(
            "gains-qp-adds-phase-first-clear-and-drops-but-not-reward-infos",
            result(
                """{"phaseClearQp":100,"firstClearRewardQp":200,
            "resultDropInfos":[{"type":2,"objectId":1,"num":300}],"rewardInfos":[{"type":2,"objectId":1,"num":200}]}""",
            ),
        )
        add(
            "gains-exp-and-bond-from-old-result-rows-without-a-snapshot",
            result(
                """{"oldUserGame":[{"exp":100}],
            "oldUserSvtCollection":[{"svtId":10,"friendship":1000},{"svtId":20,"friendship":2000}]}""",
                """{"userGame":[{"exp":300}],"userSvtCollection":[{"svtId":10,"friendship":1500},{"svtId":20,"friendship":2700}],"userQuest":[{"questId":99}]}""",
            ),
            covers = listOf("q12"),
        )
        add(
            "gains-previous-state-is-the-fallback-and-result-old-rows-win",
            result(
                """{"oldUserSvtCollection":[{"svtId":10,"friendship":200}]}""",
                """{"userGame":[{"exp":80}],"userSvtCollection":[{"svtId":10,"friendship":300}]}""",
            ),
            state(
                "userGame" to """[{"exp":50}]""",
                "userSvtCollection" to """[{"svtId":10,"friendship":100}]""",
                "battle" to """[{"questId":9}]""",
            ),
            covers = listOf("q9", "q12"),
        )
        add(
            "gains-missing-fields-are-unknown-and-malformed-rows-are-skipped",
            result(
                """{"phaseClearQp":{},"resultDropInfos":[null,4,{},
            {"type":2,"objectId":1,"num":[]},{"type":2,"objectId":10,"num":-1}],"oldUserSvtCollection":[null,{"svtId":1,"friendship":{}}]}""",
                """{"userGame":[null],"userSvtCollection":[{"svtId":1,"friendship":5}]}""",
            ),
            covers = listOf("q14"),
        )
        add(
            "gains-counters-that-move-backwards-are-skipped",
            result(
                """{"oldUserGame":[{"exp":10}],"oldUserSvtCollection":[{"svtId":1,"friendship":10}]}""",
                """{"userGame":[{"exp":5}],"userSvtCollection":[{"svtId":1,"friendship":2}]}""",
            ),
        )
        for ((suffix, body) in listOf(
            "empty-body" to "{}",
            "response-object" to """{"response":{}}""",
            "success-null" to """{"response":[{"success":null}]}""",
            "response-empty-array" to """{"response":[]}""",
            "first-row-not-an-object" to """{"response":[1,{"success":{}}]}""",
            "success-array" to """{"response":[{"success":[]}]}""",
            "success-on-the-second-row" to
                """{"response":[{},{"success":{}}],"cache":{"updated":{"userQuest":[{"questId":5}]}}}""",
            "response-string" to """{"response":"x"}""",
        )) {
            add("no-result-$suffix", body, state("userItem" to """[{"itemId":100,"num":3}]"""))
        }
        add("no-result-with-an-empty-success-object-is-still-a-battle", result("{}"))
        add(
            "deck-support-and-npc-rows-are-not-bond-even-with-zero-delta",
            deckResult(
                """[{"svtId":10,"friendship":100},{"svtId":30,"friendship":500},{"svtId":40,"friendship":0}]""",
                """[{"svtId":10,"friendship":300},{"svtId":30,"friendship":500},{"svtId":40,"friendship":0}]""",
            ),
        )
        add(
            "deck-official-jp-follower-type-support-is-excluded",
            deckResult(
                """[{"svtId":10,"friendship":0},{"svtId":30,"friendship":0}]""",
                """[{"svtId":10,"friendship":50},{"svtId":30,"friendship":50}]""",
                JP_DECK,
            ),
            server = "JP",
        )
        add(
            "deck-unknown-falls-back-to-all-rows",
            result("{}", """{"userSvtCollection":[{"svtId":30,"friendship":5}]}"""),
            state("userSvtCollection" to """[{"svtId":30,"friendship":1}]"""),
        )
        add(
            "deck-empty-falls-back-to-all-rows",
            result("""{"myDeck":{"svts":[]}}""", """{"userSvtCollection":[{"svtId":30,"friendship":5}]}"""),
            state("userSvtCollection" to """[{"svtId":30,"friendship":1}]"""),
        )
        add(
            "deck-of-supports-only-falls-back-to-all-rows",
            result(
                """{"myDeck":{"svts":[{"svtId":30,"isFollowerSvt":true}]}}""",
                """{"userSvtCollection":[{"svtId":30,"friendship":5},{"svtId":31,"friendship":9}]}""",
            ),
            state("userSvtCollection" to """[{"svtId":30,"friendship":1},{"svtId":31,"friendship":2}]"""),
        )
        add(
            "bond-reaching-rank-10-with-no-exceed-is-max",
            deckResult(
                """[{"svtId":10,"friendship":100,"friendshipRank":9,"friendshipExceedCount":0}]""",
                """[{"svtId":10,"friendship":2555,"friendshipRank":10,"friendshipExceedCount":0}]""",
            ),
        )
        add(
            "bond-reaching-rank-12-with-two-exceed-is-max",
            deckResult(
                """[{"svtId":20,"friendship":100,"friendshipRank":11,"friendshipExceedCount":2}]""",
                """[{"svtId":20,"friendship":900,"friendshipRank":12,"friendshipExceedCount":2}]""",
            ),
            covers = listOf("q11"),
        )
        add(
            "bond-already-at-the-cap-is-not-max-again",
            deckResult(
                """[{"svtId":10,"friendship":100,"friendshipRank":10,"friendshipExceedCount":0}]""",
                """[{"svtId":10,"friendship":400,"friendshipRank":10,"friendshipExceedCount":0}]""",
            ),
        )
        add(
            "bond-rank-increase-below-the-cap-is-not-max",
            deckResult(
                """[{"svtId":20,"friendship":100,"friendshipRank":10,"friendshipExceedCount":2}]""",
                """[{"svtId":20,"friendship":900,"friendshipRank":11,"friendshipExceedCount":2}]""",
            ),
        )
        add(
            "bond-old-rank-from-the-previous-state",
            result(
                """{"myDeck":{"svts":$DECK}}""",
                """{"userSvtCollection":[{"svtId":10,"friendship":900,"friendshipRank":10,"friendshipExceedCount":0}]}""",
            ),
            state("userSvtCollection" to """[{"svtId":10,"friendship":100,"friendshipRank":9}]"""),
        )
        add(
            "bond-exceed-from-the-old-row-when-the-new-row-has-none",
            deckResult(
                """[{"svtId":10,"friendship":100,"friendshipRank":10,"friendshipExceedCount":1}]""",
                """[{"svtId":10,"friendship":900,"friendshipRank":11}]""",
            ),
            covers = listOf("q11"),
        )
        add(
            "bond-new-exceed-out-of-range-does-not-fall-back",
            deckResult(
                """[{"svtId":10,"friendship":100,"friendshipRank":10,"friendshipExceedCount":1}]""",
                """[{"svtId":10,"friendship":900,"friendshipRank":11,"friendshipExceedCount":-1}]""",
            ),
            covers = listOf("q11"),
        )
        add(
            "bond-duplicated-new-rows-keep-the-first-position-and-the-last-value",
            deckResult(
                """[{"svtId":10,"friendship":100,"friendshipRank":9,"friendshipExceedCount":0},{"svtId":20,"friendship":100}]""",
                """[{"svtId":20,"friendship":150},{"svtId":10,"friendship":300,"friendshipRank":10,"friendshipExceedCount":0},
            {"svtId":20,"friendship":170},{"svtId":10,"friendship":50,"friendshipRank":9}]""",
            ),
            covers = listOf("q15"),
        )
        add(
            "bond-duplicated-old-rows-the-last-wins",
            deckResult(
                """[{"svtId":10,"friendship":100},{"svtId":10,"friendship":250}]""",
                """[{"svtId":10,"friendship":300}]""",
            ),
            state("userSvtCollection" to """[{"svtId":10,"friendship":1},{"svtId":10,"friendship":2}]"""),
        )
        add(
            "bond-duplicated-previous-rows-the-last-wins",
            result("{}", """{"userSvtCollection":[{"svtId":10,"friendship":300}]}"""),
            state("userSvtCollection" to """[{"svtId":10,"friendship":1},{"svtId":10,"friendship":200}]"""),
        )
        add(
            "bond-max-order-follows-the-new-rows",
            deckResult(
                """[{"svtId":20,"friendship":1,"friendshipRank":9},{"svtId":10,"friendship":1,"friendshipRank":9}]""",
                """[{"svtId":20,"friendship":5,"friendshipRank":10,"friendshipExceedCount":0},{"svtId":10,"friendship":5,"friendshipRank":10,"friendshipExceedCount":0}]""",
            ),
            covers = listOf("q15"),
        )

        add(
            "captured-only-type-two-drops-are-summed-by-id",
            result(
                """{"resultDropInfos":[
            {"type":2,"objectId":6516,"num":2},{"type":2,"objectId":6516,"num":3},{"type":3,"objectId":6516,"num":99},{"type":2,"objectId":6503,"num":1}]}""",
            ),
            covers = listOf("q15"),
        )
        add("captured-an-empty-drop-list-is-an-empty-map", result("""{"resultDropInfos":[]}"""))
        add(
            "captured-result-local-ids-resolve-through-setup-and-keep-the-deck-order",
            result(
                """{"myDeck":{"svts":[{"id":11,"userSvtId":101},{"id":13,"userSvtId":103}]},
            "oldUserSvtCollection":[{"svtId":903,"friendship":100,"friendshipRank":9,"friendshipExceedCount":0},
            {"svtId":901,"friendship":200,"friendshipRank":12,"friendshipExceedCount":2}]}""",
                """{"userSvtCollection":[{"svtId":901,"friendship":200,"friendshipRank":12,"friendshipExceedCount":2},
            {"svtId":903,"friendship":150,"friendshipRank":10,"friendshipExceedCount":1}]}""",
            ),
            setupDeck,
        )
        add(
            "captured-support-flags-are-excluded-and-missing-rows-never-shift-a-slot",
            result(
                """{"myDeck":{"svts":[
            {"svtId":1},{"svtId":2,"isFollowerSvt":true},{"svtId":3,"followerType":1},{"svtId":4,"npcFollowerSvtId":9},{"svtId":5},null,{"svtId":7}]}}""",
            ),
        )
        add(
            "captured-snapshot-collection-is-the-fallback-and-response-old-values-win",
            result(
                """{"myDeck":{"svts":[{"id":11,"userSvtId":101}]},"oldUserSvtCollection":[{"svtId":901,"friendship":20,"friendshipRank":9,"friendshipExceedCount":0}]}""",
                """{"userSvtCollection":[{"svtId":901,"friendship":30,"friendshipRank":10,"friendshipExceedCount":0}]}""",
            ),
            state(
                "userSvt" to """[{"id":101,"svtId":901}]""",
                "userSvtCollection" to
                    """[{"svtId":901,"friendship":10,"friendshipRank":8,"friendshipExceedCount":0}]""",
            ),
        )
        add("captured-an-unknown-deck-row-has-no-id", result("""{"myDeck":{"svts":[{"id":901}]}}"""))
        for ((suffix, drops) in listOf(
            "null" to "null", "object" to "{}", "null-row" to "[null]",
            "negative-num" to """[{"type":2,"objectId":1,"num":-1}]""",
            "overflowing-total" to
                """[{"type":2,"objectId":1,"num":9223372036854775807},{"type":2,"objectId":1,"num":1}]""",
            "row-without-type" to """[{"type":2,"objectId":5,"num":1},{"objectId":6,"num":1}]""",
            "type-two-without-object-id" to """[{"type":2,"num":1}]""",
            "other-type-without-object-id" to """[{"type":3,"num":1},{"type":2,"objectId":7,"num":2}]""",
            "non-object-after-good-rows" to """[{"type":2,"objectId":7,"num":2},"x"]""",
            "quoted-numbers" to """[{"type":"2","objectId":"7","num":"3"},{"type":2,"objectId":7,"num":"1e1"}]""",
            "number-beyond-long" to """[{"type":2,"objectId":7,"num":92233720368547758070}]""",
            "fraction" to """[{"type":2,"objectId":7,"num":1.5}]""",
            "type-wider-than-int" to """[{"type":4294967298,"objectId":7,"num":1},{"type":2,"objectId":7,"num":1}]""",
        )) {
            add("captured-drops-$suffix", result("""{"resultDropInfos":$drops}"""), covers = listOf("q10"))
        }
        add(
            "captured-more-than-five-own-rows-has-no-bond",
            result("""{"myDeck":{"svts":[{"svtId":1},{"svtId":2},{"svtId":3},{"svtId":4},{"svtId":5},{"svtId":6}]}}"""),
        )
        add(
            "captured-five-own-rows-and-a-support",
            result(
                """{"myDeck":{"svts":[{"svtId":1},{"svtId":2},{"svtId":3},{"svtId":4},{"svtId":5},{"svtId":6,"isFollowerSvt":"TRUE"}]}}""",
            ),
        )
        add("captured-svts-not-an-array-has-no-bond", result("""{"myDeck":{"svts":{"svtId":1}}}"""))
        add("captured-deck-not-an-object-has-no-bond", result("""{"myDeck":[{"svts":[{"svtId":1}]}]}"""))
        add(
            "captured-an-unresolved-id-reads-the-rows-without-a-svt-id",
            result(
                """{"myDeck":{"svts":[{"id":1}]},"oldUserSvtCollection":[{"friendship":10,"friendshipRank":3}]}""",
                """{"userSvtCollection":[{"svtId":"x","friendship":15,"friendshipRank":4,"friendshipExceedCount":0},{"friendship":17,"friendshipRank":5}]}""",
            ),
            state(
                "userSvtCollection" to
                    """[{"friendship":1,"friendshipRank":1},{"svtId":null,"friendship":2,"friendshipRank":2}]""",
            ),
        )
        add(
            "captured-init-pos-out-of-range-is-unknown",
            result("""{"myDeck":{"svts":[{"id":11,"userSvtId":101},{"id":12,"userSvtId":102}]}}"""),
            state(
                "battle" to
                    """[{"battleInfo":{"myDeck":{"svts":[{"id":11,"userSvtId":101,"svtId":901,"initPos":-1},{"id":12,"userSvtId":102,"svtId":902,"initPos":2147483648}]}}}]""",
            ),
        )

        add(
            "resolve-through-the-previous-user-svt-table",
            result(
                """{"myDeck":{"svts":[{"id":1,"userSvtId":5002},{"id":2,"userSvtId":5001}]}}""",
                """{"userSvtCollection":[{"svtId":100101,"friendship":20},{"svtId":100102,"friendship":40},{"svtId":100103,"friendship":40}]}""",
            ),
            state(
                "userSvt" to
                    """[{"id":5001,"svtId":100101},{"id":5002,"svtId":0},{"id":5002,"svtId":100102},{"id":5003,"svtId":100103}]""",
                "userSvtCollection" to
                    """[{"svtId":100101,"friendship":10},{"svtId":100102,"friendship":10},{"svtId":100103,"friendship":10}]""",
            ),
        )
        add(
            "resolve-through-old-user-svt-then-the-storage",
            result(
                """{"myDeck":{"svts":[{"id":1,"userSvtId":7},{"id":2,"userSvtId":8},{"id":3,"userSvtId":9}]},
            "oldUserSvt":[{"id":7,"svtId":700},{"id":8,"svtId":-1},null,{"svtId":800}],"oldUserSvtCollection":[{"svtId":700,"friendship":1},{"svtId":800,"friendship":1},{"svtId":900,"friendship":1}]}""",
                """{"userSvtCollection":[{"svtId":700,"friendship":4},{"svtId":800,"friendship":5},{"svtId":900,"friendship":6},{"svtId":901,"friendship":6}]}""",
            ),
            state(
                "userSvtStorage" to """[{"id":8,"svtId":800},{"id":9,"svtId":900},{"id":9,"svtId":901}]""",
                "userSvt" to """[{"id":7,"svtId":"0"}]""",
            ),
        )
        add(
            "resolve-a-zero-svt-id-falls-through-to-setup",
            result(
                """{"myDeck":{"svts":[{"id":11,"userSvtId":101,"svtId":0},{"id":12,"userSvtId":102,"svtId":-5},{"id":13,"userSvtId":103}]}}""",
                """{"userSvtCollection":[{"svtId":901,"friendship":3},{"svtId":902,"friendship":3},{"svtId":903,"friendship":3}]}""",
            ),
            setupDeck,
        )
        add(
            "resolve-a-support-setup-row-is-never-matched",
            result(
                """{"myDeck":{"svts":[{"id":12,"userSvtId":102}]}}""",
                """{"userSvtCollection":[{"svtId":902,"friendship":3}]}""",
            ),
            setupDeck,
        )
        add(
            "resolve-setup-rows-without-ids-match-deck-rows-without-ids",
            result("""{"myDeck":{"svts":[{"userSvtId":101},{"userSvtId":102}]}}"""),
            state(
                "battle" to
                    """[{"battleInfo":{"myDeck":{"svts":[{"userSvtId":101,"svtId":901,"initPos":4},{"id":1,"userSvtId":102,"svtId":902}]}}}]""",
            ),
        )
        add(
            "resolve-without-a-user-svt-id-nothing-matches",
            result("""{"myDeck":{"svts":[{"id":11}]}}"""),
            state(
                "battle" to """[{"battleInfo":{"myDeck":{"svts":[{"id":11,"svtId":901}]}}}]""",
                "userSvt" to """[{"svtId":5}]""",
            ),
        )
        add(
            "resolve-setup-from-the-last-battle-row-only",
            result("""{"myDeck":{"svts":[{"id":11,"userSvtId":101}]}}"""),
            state("battle" to """[{"battleInfo":{"myDeck":{"svts":[{"id":11,"userSvtId":101,"svtId":901}]}}},5]"""),
        )
        add(
            "resolve-the-first-matching-setup-row-wins",
            result("""{"myDeck":{"svts":[{"id":11,"userSvtId":101}]}}"""),
            state(
                "battle" to
                    """[{"battleInfo":{"myDeck":{"svts":[{"id":11,"userSvtId":101,"svtId":-1,"initPos":7},{"id":11,"userSvtId":101,"svtId":902,"initPos":8}]}}}]""",
                "userSvt" to """[{"id":101,"svtId":903}]""",
            ),
        )

        for ((suffix, extra) in listOf(
            "flag-true" to ",\"isFollowerSvt\":true",
            "flag-false" to ",\"isFollowerSvt\":false",
            "flag-quoted-true" to ",\"isFollowerSvt\":\"true\"", "flag-quoted-false" to ",\"isFollowerSvt\":\"false\"",
            "flag-title-case" to ",\"isFollowerSvt\":\"True\"", "flag-upper-case" to ",\"isFollowerSvt\":\"TRUE\"",
            "flag-one" to ",\"isFollowerSvt\":1",
            "flag-quoted-one" to ",\"isFollowerSvt\":\"1\"", "flag-null" to ",\"isFollowerSvt\":null",
            "flag-empty" to ",\"isFollowerSvt\":\"\"",
            "follower-type-one" to ",\"followerType\":1", "follower-type-zero" to ",\"followerType\":0",
            "follower-type-quoted" to ",\"followerType\":\"2\"",
            "npc-five" to ",\"npcFollowerSvtId\":5", "npc-zero" to ",\"npcFollowerSvtId\":0",
            "npc-fraction" to ",\"npcFollowerSvtId\":0.5", "none" to "",
        )) {
            add("q10-support-$suffix", supportForm(extra), covers = listOf("q10"))
        }
        add(
            "q10-item-type-wider-than-int-is-truncated",
            result(
                """{"resultDropInfos":[{"type":4294967298,"objectId":6001,"num":2},{"type":4294967298,"objectId":1,"num":5}]}""",
            ),
            covers = listOf("q10"),
        )
        add(
            "q10-drop-totals-wrap-in-gains-and-go-null-in-the-captured-battle",
            result(
                """{"resultDropInfos":[{"type":2,"objectId":6001,"num":9223372036854775807},{"type":2,"objectId":6001,"num":1}]}""",
            ),
            covers = listOf("q10"),
        )
        add(
            "q10-qp-sum-wraps",
            result("""{"phaseClearQp":9223372036854775807,"firstClearRewardQp":2}"""),
            covers = listOf("q10"),
        )
        add(
            "q10-quoted-and-exponent-numbers",
            result(
                """{"phaseClearQp":"100","firstClearRewardQp":"1e2","oldUserGame":[{"exp":"10"}],
            "resultDropInfos":[{"type":"2","objectId":"6001","num":"3"},{"type":2,"objectId":6001,"num":" 4"},{"type":2,"objectId":6001,"num":"+5"},{"type":2,"objectId":6001,"num":"6"}]}""",
                """{"userGame":[{"exp":"25"}],"userQuest":[{"questId":"77"}]}""",
            ),
            covers = listOf("q10"),
        )
        add(
            "q10-numbers-beyond-long-and-fractions-are-unknown",
            result(
                """{"phaseClearQp":1.0,"firstClearRewardQp":92233720368547758070,"oldUserGame":[{"exp":1e400}]}""",
                """{"userGame":[{"exp":5}],"userQuest":[{"questId":5.5}],"battle":[{"questId":"0x10"}],"userBattle":[{"questId":-3}]}""",
            ),
            covers = listOf("q10"),
        )
        add(
            "q10-exp-delta-wraps-on-overflow",
            result("""{"oldUserGame":[{"exp":-2}]}""", """{"userGame":[{"exp":9223372036854775807}]}"""),
            covers = listOf("q10"),
        )
        add(
            "q10-bond-delta-wraps-on-overflow",
            result(
                """{"oldUserSvtCollection":[{"svtId":1,"friendship":-9223372036854775808}]}""",
                """{"userSvtCollection":[{"svtId":1,"friendship":9223372036854775807}]}""",
            ),
            covers = listOf("q10"),
        )
        add(
            "q10-negative-numbers",
            result(
                """{"phaseClearQp":-5,"resultDropInfos":[{"type":-2,"objectId":-6,"num":0},{"type":2,"objectId":-7,"num":3}],
            "oldUserGame":[{"exp":-10}],"oldUserSvtCollection":[{"svtId":-1,"friendship":-5,"friendshipRank":-1}]}""",
                """{"userGame":[{"exp":-4}],"userSvtCollection":[{"svtId":-1,"friendship":-2,"friendshipRank":0,"friendshipExceedCount":0}],"userQuest":[{"questId":-9}]}""",
            ),
            covers = listOf("q10"),
        )
        for ((suffix, args) in listOf(
            "five-thousand" to Triple("5000", "10", "10"),
            "1001-from-1005-to-1011" to Triple("1001", "1005", "1011"),
            "1000-from-1005-to-1010" to Triple("1000", "1005", "1010"), "zero" to Triple("0", "9", "10"),
            "negative" to Triple("-1", "9", "10"),
            "int-max-minus-ten" to Triple("2147483637", "10", "10"),
            "int-max-minus-nine" to Triple("2147483638", "10", "10"),
            "quoted" to Triple("\"2\"", "11", "12"), "rank-above-int" to Triple("0", "2147483648", "2147483648"),
            "rank-negative" to Triple("0", "-1", "-1"),
        )) {
            add("q11-exceed-$suffix", bondBody(args.first, args.second, args.third), covers = listOf("q11"))
        }
        add(
            "q12-quest-id-first-updated-user-quest-row",
            result("{}", """{"userQuest":[{"questId":1},{"questId":2}],"battle":[{"questId":3}]}"""),
            covers = listOf("q12"),
        )
        add(
            "q12-quest-id-battle-before-user-battle",
            result("{}", """{"battle":[{"questId":3},{"questId":4}],"userBattle":[{"questId":5}]}"""),
            covers = listOf("q12"),
        )
        add(
            "q12-quest-id-user-battle",
            result("{}", """{"userBattle":[{"questId":5},{"questId":6}]}"""),
            covers = listOf("q12"),
        )
        add(
            "q12-quest-id-first-object-row-of-the-updated-table",
            result("{}", """{"userQuest":[1,{"questId":8}],"battle":[{"questId":3}]}"""),
            covers = listOf("q12"),
        )
        add(
            "q12-quest-id-first-row-without-one-goes-to-the-next-table",
            result("{}", """{"userQuest":[{"id":1},{"questId":2}],"battle":[{"questId":3}]}"""),
            covers = listOf("q12"),
        )
        val questTables = state(
            "userGame" to """[{"userId":"7"}]""",
            "battle" to """[{"id":1,"questId":10},{"id":2,"questId":11}]""",
            "userBattle" to """[{"id":1,"questId":20},{"id":2,"questId":21}]""",
            "userQuest" to """[{"questId":30}]""",
        )
        add("q12-quest-id-from-the-previous-battle-last-row", result("{}"), questTables, covers = listOf("q12"))
        add(
            "q12-quest-id-from-the-previous-user-battle-last-row",
            result("{}"),
            state(
                "userBattle" to """[{"id":1,"questId":20},{"id":2,"questId":21}]""",
                "userQuest" to """[{"questId":30}]""",
            ),
            covers = listOf("q12"),
        )
        add(
            "q12-quest-id-previous-single-user-quest-row",
            result("{}"),
            state("userQuest" to """[{"questId":30}]"""),
            covers = listOf("q12"),
        )
        add(
            "q12-quest-id-previous-user-quest-only-when-a-single-row",
            result("{}"),
            state("userQuest" to """[{"questId":30},{"questId":31}]"""),
            covers = listOf("q12"),
        )
        add(
            "q12-quest-id-previous-last-row-not-an-object",
            result("{}"),
            state("battle" to """[{"questId":10},7]""", "userBattle" to """[{"questId":20}]"""),
            covers = listOf("q12"),
        )
        add(
            "q12-quest-id-previous-last-battle-row-without-one",
            result("{}"),
            state(
                "battle" to """[{"questId":10},{"id":2}]""",
                "userBattle" to """[{"questId":20}]""",
                "userQuest" to """[1]""",
            ),
            covers = listOf("q12"),
        )

        val shadowed = state("userGame" to """[{"userId":"7"}]""", "tblUserGame" to """[{"userId":"7","exp":100}]""")
        val prior = state(
            "userGame" to """[{"userId":"7","exp":100}]""",
            "tblUserGame" to """[{"userId":"7","exp":5}]""",
        )
        add(
            "q9-a-user-game-row-without-exp-shadows-tbl-user-game",
            result("{}", """{"tblUserGame":[{"userId":"7","exp":160}]}"""),
            shadowed,
            covers = listOf("q9"),
        )
        add(
            "q9-updated-tbl-user-game-against-the-previous-user-game",
            result("{}", """{"tblUserGame":[{"userId":"7","exp":160}]}"""),
            prior,
            covers = listOf("q9"),
        )
        add(
            "q9-updated-user-game-wins-over-tbl-user-game",
            result("{}", """{"userGame":[{"userId":"7","exp":170}],"tblUserGame":[{"userId":"7","exp":999}]}"""),
            prior,
            covers = listOf("q9"),
        )
        add(
            "q9-the-old-result-row-wins",
            result("""{"oldUserGame":[{"userId":"7","exp":150}]}""", """{"tblUserGame":[{"userId":"7","exp":160}]}"""),
            prior,
            covers = listOf("q9"),
        )
        add(
            "q9-an-empty-previous-user-game-falls-back-to-tbl-user-game",
            result("{}", """{"tblUserGame":[{"userId":"7","exp":160}]}"""),
            state("userGame" to "[]", "tblUserGame" to """[{"userId":"7","exp":100}]"""),
            covers = listOf("q9"),
        )
        add(
            "q9-a-previous-first-row-that-is-not-an-object-falls-back",
            result("{}", """{"userGame":[1,{"exp":7}]}"""),
            state("userGame" to """[1,{"exp":5}]""", "tblUserGame" to """[{"exp":3}]"""),
            covers = listOf("q9"),
        )
        add(
            "q9-an-old-result-row-that-is-not-an-object-is-skipped",
            result("""{"oldUserGame":[1,{"exp":4}]}""", """{"userGame":[{"exp":7}]}"""),
            covers = listOf("q9"),
        )
        add(
            "q9-an-old-result-row-without-exp-does-not-fall-back",
            result("""{"oldUserGame":[{"lv":1}]}""", """{"userGame":[{"exp":7}]}"""),
            state("userGame" to """[{"exp":5}]"""),
            covers = listOf("q9"),
        )
        add(
            "q9-an-empty-updated-user-game-falls-back-to-tbl-user-game",
            result("{}", """{"userGame":[],"tblUserGame":[{"exp":9}]}"""),
            state("userGame" to """[{"exp":5}]"""),
            covers = listOf("q9"),
        )

        add(
            "q14-zero-points-are-kept-in-the-gains",
            deckResult("""[{"svtId":10,"friendship":100}]""", """[{"svtId":10,"friendship":100}]"""),
            covers = listOf("q14"),
        )
        add(
            "q14-run-fruit-use-and-items-used",
            result(
                """{"resultDropInfos":[{"type":2,"objectId":100,"num":1},{"type":2,"objectId":6510,"num":3},
            {"type":2,"objectId":49,"num":2},{"type":3,"objectId":8,"num":1}]}""",
                """{"userItem":[{"userId":"7001","itemId":100,"num":4},{"userId":"7001","itemId":101,"num":4},{"userId":"7001","itemId":49,"num":4},
            {"userId":"7001","itemId":6510,"num":4},{"userId":"7001","itemId":94065901,"num":10}],"userGame":[{"userId":"7001","exp":1200}]}""",
            ),
            fruits,
            covers = listOf("q14", "q15"),
        )
        add(
            "q14-run-without-a-user-item-table-leaves-fruit-unknown",
            result("""{"resultDropInfos":[{"type":2,"objectId":6510,"num":3}]}"""),
            state("userGame" to """[{"exp":1}]"""),
            covers = listOf("q14"),
        )
        add(
            "q14-run-holdings-from-duplicated-and-odd-item-rows",
            result(
                """{"resultDropInfos":[{"type":2,"objectId":7,"num":1}]}""",
                """{"userItem":[{"itemId":7,"num":2},{"itemId":"8","num":"9"}]}""",
            ),
            state(
                "userItem" to
                    """[{"itemId":7,"num":5},{"itemId":7,"num":6},null,{"itemId":9},{"num":3},{"itemId":100,"num":0}]""",
            ),
            covers = listOf("q14", "q15"),
        )

        add(
            "user-follower-in-a-battle-result-changes-nothing-here",
            result(
                """{"phaseClearQp":10}""",
                """{"userFollower":[{"followerInfo":[{"type":1,"userId":"90001"}]}],"userSvtCollection":[{"svtId":10,"friendship":5}]}""",
            ),
            state("userSvtCollection" to """[{"svtId":10,"friendship":1}]"""),
        )
        add(
            "duplicate-keys-take-the-last-value",
            """{"response":[{"success":{"phaseClearQp":1}}],"response":[{"success":{"phaseClearQp":2,"phaseClearQp":3,
            "resultDropInfos":[{"type":2,"objectId":5,"num":1,"num":4}],"myDeck":{"svts":[{"svtId":1}]},"myDeck":{"svts":[{"svtId":2},{"svtId":3}]}}}],
            "cache":{"updated":{"userQuest":[{"questId":1}],"userQuest":[{"questId":2,"questId":4}]}}}""",
        )
        add(
            "a-success-row-with-a-duplicate-success-key",
            """{"response":[{"success":{"phaseClearQp":1},"success":null}]}""",
        )
        add(
            "cache-not-an-object",
            """{"response":[{"success":{"phaseClearQp":1}}],"cache":[]}""",
            state("battle" to """[{"questId":4}]"""),
        )
        add(
            "updated-not-an-object",
            """{"response":[{"success":{"phaseClearQp":1}}],"cache":{"updated":[{"userQuest":[{"questId":1}]}]}}""",
            state("battle" to """[{"questId":4}]"""),
        )
        add(
            "updated-tables-that-are-not-arrays",
            result("{}", """{"userQuest":{"questId":1},"userGame":{"exp":5},"userSvtCollection":5}"""),
            state("battle" to """[{"questId":4}]""", "userGame" to """[{"exp":1}]"""),
        )
        add(
            "escaped-strings-in-numbers-and-flags",
            result(
                """{"myDeck":{"svts":[{"svtId":"10","isFollowerSvt":"true"},{"svtId":"20"}]},
            "oldUserSvtCollection":[{"svtId":20,"friendship":"5"}]}""",
                """{"userSvtCollection":[{"svtId":20,"friendship":9}]}""",
            ),
        )
        add(
            "jp-host-battle-result",
            result(
                """{"phaseClearQp":10,"resultDropInfos":[{"type":2,"objectId":6001,"num":2}]}""",
                """{"userGame":[{"userId":"7101","exp":30}]}""",
            ),
            state("userGame" to """[{"userId":"7101","exp":10}]"""),
            server = "JP",
        )
        add(
            "a-full-battle-with-every-section",
            result(
                """{"phaseClearQp":1500,"firstClearRewardQp":500,
            "resultDropInfos":[{"type":1,"objectId":6501,"num":1},{"type":2,"objectId":6001,"num":2},{"type":2,"objectId":1,"num":1000},{"type":2,"objectId":6001,"num":1}],
            "oldUserGame":[{"userId":"7001","exp":1000}],"oldUserSvtCollection":[{"svtId":901,"friendship":100,"friendshipRank":9,"friendshipExceedCount":0}],
            "oldUserSvt":[{"id":101,"svtId":901}],"myDeck":{"svts":[{"id":11,"userSvtId":101},{"id":12,"userSvtId":102,"isFollowerSvt":true},{"id":13,"userSvtId":103}]}}""",
                """{"userGame":[{"userId":"7001","exp":1400}],"userSvtCollection":[{"userId":"7001","svtId":901,"friendship":300,"friendshipRank":10,"friendshipExceedCount":0},
            {"userId":"7001","svtId":903,"friendship":50,"friendshipRank":3}],"userQuest":[{"userId":"7001","questId":94000101}],
            "userItem":[{"userId":"7001","itemId":100,"num":4},{"userId":"7001","itemId":6001,"num":9}]}""",
            ),
            state(
                "userGame" to """[{"userId":"7001","exp":900}]""",
                "userItem" to """[{"userId":"7001","itemId":100,"num":5},{"userId":"7001","itemId":6001,"num":6}]""",
                "userSvtCollection" to """[{"userId":"7001","svtId":903,"friendship":40,"friendshipRank":3}]""",
                "battle" to
                    """[{"id":1,"questId":94000101,"battleInfo":{"myDeck":{"svts":[{"id":13,"userSvtId":103,"svtId":903,"initPos":3}]}}}]""",
            ),
        )
        add(
            "a-setup-response-is-not-a-battle",
            """{"cache":{"updated":{"battle":[{"id":11,"questId":94000101}]}}}""",
            path = "battle/setup",
        )
        add(
            "a-setup-response-with-a-result-row-is-not-a-battle",
            result("""{"phaseClearQp":1}"""),
            path = "battle/setup",
        )
        return out
    }

    private fun call(name: String, vararg fields: Pair<String, Any?>): JsonObject = buildJsonObject {
        put("call", name)
        for ((key, value) in fields) {
            when (value) {
                null -> put(key, JsonNull)
                is Boolean -> put(key, value)
                is Long -> put(key, value)
                is Int -> put(key, value)
                is String -> put(key, value)
                else -> error("unsupported $value")
            }
        }
    }

    fun start(running: Boolean, state: String?, currentId: String? = null, server: String? = null) =
        call("start", "running" to running, "state" to state, "currentId" to currentId, "server" to server)

    fun setRunning(value: Boolean, state: String?) = call("setRunning", "value" to value, "state" to state)

    fun collect(
        target: String,
        body: String,
        previous: String?,
        next: String?,
        routedId: String? = null,
        now: Long = NOW,
    ) = call(
        "collect", "target" to target, "path" to CaptureNames.path(target), "server" to CaptureNames.server(target),
        "body" to body,
        "previous" to previous, "next" to next, "routedId" to routedId, "now" to now,
    )

    fun finish(state: String?, timesRan: Int = 3) = call("finish", "state" to state, "timesRan" to timesRan)

    fun stopCollection(state: String?) = call("stopCollection", "state" to state)

    fun discard() = call("discard")

    private fun items(num: Int) = state("userItem" to """[{"itemId":100,"num":$num}]""")

    private val unitResult = """{"response":[{"success":{"phaseClearQp":100,
        "oldUserGame":[{"exp":10}],"oldUserSvtCollection":[{"svtId":1,"friendship":10}]}}],
        "cache":{"updated":{"userGame":[{"exp":20}],"userSvtCollection":[{"svtId":1,"friendship":50}]}}}"""

    val runs: List<RunSequence> by lazy { buildRuns() }

    private fun buildRuns(): List<RunSequence> {
        val out = ArrayList<RunSequence>()
        val states = mapOf(
            "s5" to items(5), "s4" to items(4), "s3" to items(3), "s1" to items(1),
            "rich" to state(
                "userItem" to """[{"itemId":100,"num":9},{"itemId":101,"num":3},{"itemId":49,"num":7}]""",
                "userGame" to """[{"userId":"7001","exp":100}]""",
                "battle" to """[{"questId":555}]""",
            ),
            "poor" to
                state(
                    "userItem" to
                        """[{"itemId":100,"num":6},{"itemId":101,"num":3},{"itemId":49,"num":2},{"itemId":6001,"num":4}]""",
                    "userGame" to """[{"userId":"7001","exp":400}]""",
                ),
            "plain" to state("userGame" to """[{"userId":"7001","exp":50}]"""),
            "a5" to state("userItem" to """[{"itemId":100,"num":5},{"itemId":101,"num":4}]"""),
            "b" to state("userItem" to """[{"itemId":100,"num":4},{"itemId":101,"num":3},{"itemId":6510,"num":30}]"""),
            "pod5" to state("userItem" to """[{"itemId":49,"num":5}]"""),
            "pod0" to state("userItem" to """[{"itemId":49,"num":0}]"""),
            "pod4" to state("userItem" to """[{"itemId":49,"num":4}]"""),
            "tea30" to state("userItem" to """[{"itemId":94065901,"num":30}]"""),
            "tea10" to state("userItem" to """[{"itemId":94065901,"num":10}]"""),
            "jar1" to state("userItem" to """[{"itemId":6510,"num":1}]"""),
            "jar4" to state("userItem" to """[{"itemId":6510,"num":4}]"""),
            "jar30" to state("userItem" to """[{"itemId":6510,"num":30}]"""), "emptyItems" to state("userItem" to "[]"),
            "rich9999" to state("userItem" to """[{"itemId":100,"num":9999}]"""),
            "forms" to state(
                "userItem" to NUMBER_FORMS.mapIndexed { i, form -> """{"itemId":${i + 1},"num":$form}""" }
                    .plus(
                        listOf("""{"itemId":100,"num":"5"}""", """{"itemId":101,"num":" 5"}"""),
                    ).joinToString(",", "[", "]"),
            ),
            "zeros" to state("userItem" to "[]"),
        )
        val bodies = mapOf(
            "result" to unitResult,
            "quest8" to """{"response":[{"success":{}}],"cache":{"updated":{"userQuest":[{"questId":8}]}}}""",
            "setup7" to """{"cache":{"updated":{"userQuest":[{"questId":7}]}}}""",
            "setup77" to """{"cache":{"updated":{"userBattle":[{"id":1,"questId":77}]}}}""",
            "setupNone" to """{"cache":{"updated":{"userBattle":[{"id":2}]}}}""",
            "setupOrder" to
                """{"cache":{"updated":{"userQuest":[1,{"questId":9}],"battle":[{"id":1}],"userBattle":[{"questId":66},{"questId":67}]}}}""",
            "setupBattle" to """{"cache":{"updated":{"battle":[{"questId":"44"}],"userBattle":[{"questId":45}]}}}""",
            "noResult" to """{"response":[{"nid":"battle_result"}],""" +
                """"cache":{"updated":{"userQuest":[{"questId":3}]}}}""",
            "drops" to
                result(
                    """{"phaseClearQp":10,"resultDropInfos":[{"type":2,"objectId":100,"num":1},{"type":2,"objectId":6001,"num":2},{"type":1,"objectId":9,"num":1}],
                "oldUserSvtCollection":[{"svtId":1,"friendship":10,"friendshipRank":9}],"myDeck":{"svts":[{"svtId":1}]}}""",
                    """{"userSvtCollection":[{"svtId":1,"friendship":30,"friendshipRank":10,"friendshipExceedCount":0}],"userGame":[{"exp":300}]}""",
                ),
            "follower" to
                result(
                    """{"phaseClearQp":5}""",
                    """{"userFollower":[{"followerInfo":[{"type":1,"userId":"90001"}]}],"userSvtCollection":[{"svtId":1,"friendship":60}]}""",
                ),
            "item" to """{"cache":{"updated":{"userItem":[{"itemId":100,"num":3}]}}}""",
            "full" to
                result(
                    """{"phaseClearQp":1000,"resultDropInfos":[{"type":2,"objectId":100,"num":1},{"type":2,"objectId":6510,"num":3},
                {"type":3,"objectId":8,"num":1}],"oldUserGame":[{"exp":0}],"oldUserSvtCollection":[{"svtId":10,"friendship":0}]}""",
                    """{"userGame":[{"exp":200}],"userSvtCollection":[{"svtId":10,"friendship":500}],"userQuest":[{"questId":99}]}""",
                ),
            "plainBattle" to """{"response":[{"success":{}}],"cache":{"updated":{"userQuest":[{"questId":1}]}}}""",
            "drop49" to
                result(
                    """{"resultDropInfos":[{"type":2,"objectId":49,"num":2}]}""",
                    """{"userQuest":[{"questId":1}]}""",
                ),
            "drop6510" to
                result(
                    """{"resultDropInfos":[{"type":2,"objectId":6510,"num":3}]}""",
                    """{"userQuest":[{"questId":1}]}""",
                ),
            "max10" to
                result(
                    """{"myDeck":{"svts":[{"svtId":10}]},"oldUserSvtCollection":[{"svtId":10,"friendship":1,"friendshipRank":9}]}""",
                    """{"userSvtCollection":[{"svtId":10,"friendship":501,"friendshipRank":10,"friendshipExceedCount":0}]}""",
                ),
            "max20" to
                result(
                    """{"myDeck":{"svts":[{"svtId":20}]},"oldUserSvtCollection":[{"svtId":20,"friendship":1,"friendshipRank":10,"friendshipExceedCount":1}]}""",
                    """{"userSvtCollection":[{"svtId":20,"friendship":6,"friendshipRank":11}]}""",
                ),
        )
        fun seq(name: String, vararg calls: JsonObject, covers: List<String> = emptyList()) {
            out +=
                RunSequence(name, states, bodies, calls.toList(), covers)
        }
        val r = "/battle/result?discard=query"
        val kr = target("KR", "battle/result")
        val jp = target("JP", "battle/result")
        val krSetup = target("KR", "battle/setup")

        seq(
            "running-vpn-at-script-start-opens-the-run-and-finish-consumes-it",
            start(true, "s5"),
            collect(r, "result", "s5", "s4"),
            finish("s4"),
            finish("s4"),
        )
        seq(
            "an-inactive-vpn-makes-no-run-but-starting-it-during-the-script-does",
            start(false, null),
            collect("/battle/result", "result", null, null),
            finish(null),
            start(false, null),
            setRunning(true, null),
            collect("/battle/result", "result", null, null),
            finish(null),
        )
        seq(
            "manual-battles-outside-a-script-are-ignored",
            setRunning(true, "s5"),
            collect("/battle/result", "result", "s5", "s4"),
            finish("s4"),
        )
        seq(
            "discard-clears-the-run-and-the-next-run-starts-clean",
            start(true, null),
            collect("/battle/result", "result", null, null),
            discard(),
            finish(null),
            start(true, null),
            finish(null),
        )
        seq(
            "a-vpn-stop-keeps-the-prefix-and-ignores-later-responses",
            start(true, "s5"),
            collect("/battle/result", "result", "s5", "s4"),
            setRunning(false, "s4"),
            collect("/battle/result", "result", "s4", "s1"),
            stopCollection("s1"),
            finish("s1"),
        )
        seq(
            "script-end-freezes-the-run-even-when-a-manual-vpn-stays-running",
            start(true, null),
            collect("/battle/result", "result", null, null),
            stopCollection(null),
            setRunning(true, null),
            collect("/battle/result", "result", null, null),
            finish(null),
        )
        seq(
            "other-responses-update-holdings-but-are-not-battles",
            start(true, "s5"),
            collect("/item/use", "result", "s5", "s3"),
            finish("s3"),
        )
        seq(
            "the-setup-quest-is-kept-without-a-snapshot-and-the-result-quest-wins",
            start(true, null),
            collect("/battle/setup", "setup7", null, null),
            collect("/battle/result", "result", null, null),
            collect("/battle/result", "quest8", null, null),
            finish(null),
            covers = listOf("q12"),
        )
        seq(
            "battles-are-stamped-with-the-given-clock",
            start(true, "s5"),
            collect("/battle/result", "result", "s5", "s4", now = 1_234),
            collect("/battle/result", "result", "s4", "s3", now = 5_678),
            finish("s3", timesRan = 1),
            covers = listOf("q18"),
        )
        seq(
            "a-setup-without-a-quest-id-clears-the-remembered-quest",
            start(true, "s5"),
            collect("/battle/setup", "setup77", "s5", "s5"),
            collect("/battle/setup", "setupNone", "s5", "s5"),
            collect("/battle/result", "result", "s5", "s4"),
            finish("s4"),
            covers = listOf("q12"),
        )
        seq(
            "the-setup-quest-order-skips-tables-whose-first-row-has-none",
            start(true, null, "7001", "KR"),
            collect(krSetup, "setupOrder", null, null, "7001"),
            collect(kr, "result", null, null, "7001"),
            collect(krSetup, "setupBattle", null, null, "7001"),
            collect(kr, "result", null, null, "7001"),
            finish(null),
            covers = listOf("q12"),
        )
        seq(
            "another-server-is-ignored-while-one-is-expected",
            start(true, "rich", "7001", "KR"),
            collect(jp, "result", "rich", "poor", "7001"),
            collect(kr, "result", "rich", "poor", "7001"),
            finish("poor"),
        )
        seq(
            "without-an-expected-server-every-server-collects",
            start(true, "rich", "7001", null),
            collect(jp, "result", "rich", "poor", "7001"),
            collect("/battle/result", "result", "poor", "poor", "7001"),
            finish("poor"),
        )
        seq(
            "the-first-routed-id-fixes-the-account",
            start(true, "rich", null, "KR"),
            collect(kr, "drops", "rich", "poor", "7002"),
            collect(kr, "drops", "poor", "rich", "7001"),
            collect(kr, "drops", "poor", "poor", "7002"),
            finish("poor"),
        )
        seq(
            "the-account-is-fixed-only-after-the-server-check",
            start(true, "rich", null, "KR"),
            collect(jp, "drops", "rich", "poor", "7002"),
            collect(krSetup, "setup7", "rich", "rich", "7001"),
            collect(kr, "drops", "rich", "poor", "7001"),
            finish("poor"),
        )
        seq(
            "a-routed-id-other-than-the-account-is-ignored",
            start(true, "rich", "7001", "KR"),
            collect(kr, "drops", "rich", "poor", "7002"),
            collect(kr, "drops", "rich", "poor", null),
            collect(kr, "drops", "rich", "poor", "7001"),
            finish("rich"),
        )
        seq(
            "a-missing-routed-id-fixes-nothing-and-is-collected",
            start(true, "rich", null, "KR"),
            collect(kr, "drops", "rich", "poor", null),
            collect(kr, "drops", "poor", "poor", "7001"),
            finish("poor"),
        )
        seq(
            "set-running-false-keeps-the-end-state-and-finish-uses-it",
            start(true, "rich", "7001", "KR"),
            collect(kr, "drops", "rich", "poor", "7001"),
            setRunning(false, "plain"),
            finish("rich"),
        )
        seq(
            "finish-while-running-uses-the-given-state",
            start(true, "rich", "7001", "KR"),
            collect(kr, "drops", "rich", "poor", "7001"),
            finish("plain"),
        )
        seq(
            "stop-collection-while-not-running-keeps-the-old-end-state",
            start(true, "rich", "7001", "KR"),
            collect(kr, "drops", "rich", "poor", "7001"),
            setRunning(false, "poor"),
            stopCollection("plain"),
            finish(null),
        )
        seq(
            "start-discards-an-earlier-run",
            start(true, "rich", "7001", "KR"),
            collect(kr, "drops", "rich", "poor", "7001"),
            start(true, "poor", "7002", "JP"),
            collect(jp, "drops", "poor", "rich", "7002"),
            finish("rich"),
        )
        seq(
            "running-again-keeps-the-start-holdings-of-the-run",
            start(true, "rich", "7001", "KR"),
            setRunning(false, "poor"),
            setRunning(true, "plain"),
            collect(kr, "drops", "rich", "poor", "7001"),
            finish("poor"),
        )
        seq(
            "a-response-without-a-state-clears-the-end-state",
            start(true, "rich", "7001", "KR"),
            collect(kr, "drops", "rich", null, "7001"),
            setRunning(false, null),
            finish("poor"),
        )
        seq(
            "a-response-without-a-result-row-adds-no-battle-but-moves-the-end-state",
            start(true, "rich", "7001", "KR"),
            collect(kr, "noResult", "rich", "poor", "7001"),
            stopCollection("poor"),
            finish(null),
        )
        seq(
            "a-response-while-the-vpn-is-off-is-ignored",
            start(false, "rich", "7001", "KR"),
            collect(kr, "drops", "rich", "poor", "7001"),
            setRunning(true, "rich"),
            collect(kr, "drops", "rich", "poor", "7001"),
            finish("poor"),
        )
        seq(
            "several-battles-with-and-without-setup-and-a-quest-reset",
            start(
                true,
                "rich",
                "7001",
                "KR",
            ),
            collect(krSetup, "setup7", "rich", "rich", "7001"), collect(kr, "drops", "rich", "poor", "7001"),
            collect(
                kr,
                "follower",
                "poor",
                "poor",
                "7001",
            ),
            collect(krSetup, "setupNone", "poor", "poor", "7001"), collect(kr, "drops", "poor", "poor", "7001"),
            collect(
                krSetup,
                "setup77",
                "poor",
                "poor",
                "7001",
            ),
            collect(kr, "quest8", "poor", "plain", "7001"), collect(kr, "result", "plain", "poor", "7001"),
            stopCollection("poor"), finish(null, timesRan = 7), covers = listOf("q12", "q15"),
        )
        seq(
            "a-run-without-holdings-on-one-side-leaves-fruit-unknown",
            start(true, "plain", "7001", "KR"),
            collect(kr, "drops", "plain", "poor", "7001"),
            finish("poor"),
            start(true, "rich", "7001", "KR"),
            collect(kr, "drops", "rich", "plain", "7001"),
            finish("plain"),
            covers = listOf("q14"),
        )
        seq(
            "discard-and-stop-without-a-script-change-nothing",
            discard(),
            stopCollection("rich"),
            setRunning(false, "rich"),
            finish("rich"),
            setRunning(true, "rich"),
            finish("rich"),
        )
        seq(
            "totals-include-fruit-gained-and-absolute-end-holdings",
            start(true, "a5"),
            collect(r, "full", null, null),
            collect(r, "full", null, null),
            finish("b", timesRan = 2),
        )
        seq(
            "a-storm-pod-spent-without-drops-is-counted",
            start(true, "pod5"),
            collect(r, "plainBattle", null, null),
            finish("pod0"),
        )
        seq(
            "a-teapot-event-id-is-counted-without-being-listed",
            start(true, "tea30"),
            collect(r, "plainBattle", null, null),
            finish("tea10"),
        )
        seq(
            "a-dropped-and-spent-item-nets-correctly",
            start(true, "pod5"),
            collect(r, "drop49", null, null),
            finish("pod4"),
        )
        seq("gaining-only-gives-no-entry", start(true, "jar1"), collect(r, "drop6510", null, null), finish("jar4"))
        seq(
            "a-missing-start-or-end-gives-empty-items-used",
            start(true, null),
            collect(r, "full", null, null),
            finish("emptyItems"),
            start(true, "emptyItems"),
            collect(r, "full", null, null),
            finish(null),
            covers = listOf("q14"),
        )
        seq(
            "no-start-snapshot-keeps-gains-and-end-holdings-but-fruit-is-unknown",
            start(true, null),
            collect(r, "full", null, null),
            finish("jar30"),
            covers = listOf("q14"),
        )
        seq(
            "no-end-snapshot-makes-holdings-and-fruit-unknown",
            start(true, "emptyItems"),
            collect(r, "full", null, null),
            finish(null),
            covers = listOf("q14"),
        )
        seq(
            "an-empty-run-does-not-invent-exp-or-qp",
            start(true, null),
            finish(null, timesRan = 0),
            covers = listOf("q14"),
        )
        seq(
            "the-stored-run-omits-start-holdings-and-counts-missing-battles",
            start(true, "rich9999"),
            collect(r, "full", null, null),
            finish(null, timesRan = 3),
        )
        seq(
            "extra-captures-never-give-negative-missing-battles",
            start(true, null),
            collect(r, "full", null, null),
            collect(r, "full", null, null),
            finish(null, timesRan = 0),
        )
        seq(
            "finish-unites-bond-max-of-all-battles-and-the-summary-keeps-it",
            start(true, null),
            collect(r, "max10", null, null),
            collect(r, "max20", null, null),
            finish(null),
            covers = listOf("q11"),
        )
        seq(
            "holdings-read-numbers-like-the-json-library",
            start(true, "forms"),
            collect(r, "plainBattle", null, null),
            finish("zeros"),
            covers = listOf("q10"),
        )
        seq(
            "a-user-follower-battle-result-is-collected",
            start(true, "rich", "7001", "KR"),
            collect(kr, "follower", "rich", "poor", "7001"),
            finish("poor"),
        )
        return out
    }
}

class CaptureC2BattleCorpusTest {
    private val folder = File(requireNotNull(System.getProperty("fga.captureC2Battles")) { "fga.captureC2Battles" })
    private val cases = BattleCorpusCases

    private fun battleJson(battle: CapturedBattle?) = BattleCorpusCases.battleJson(battle)

    private fun gainsText(gains: BattleGains?): JsonElement =
        gains?.let { JsonPrimitive(cases.logJson.encodeToString(BattleGains.serializer(), it)) } ?: JsonNull

    private fun runText(run: RunGains?) = BattleCorpusCases.runText(run)

    private fun stateBytes(state: AccountState) = ByteArrayOutputStream().also { state.writeTo(it) }.toByteArray()

    private fun caseFiles(case: BattleCase): Map<String, ByteArray> {
        val out = linkedMapOf<String, ByteArray>()
        val target = cases.target(case.server, case.path)
        out["cases/${case.name}.meta.json"] = buildJsonObject {
            put("target", target)
            put("path", CaptureNames.path(target))
            put("server", CaptureNames.server(target))
            put("now", case.now)
            put("covers", buildJsonArray { case.covers.forEach { add(JsonPrimitive(it)) } })
        }.toString().toByteArray(Charsets.UTF_8)
        val body = case.body.toByteArray(Charsets.UTF_8)
        out["cases/${case.name}.body"] = body
        val previous = case.prev?.let { AccountState.fromJson(it) }
        previous?.let { out["cases/${case.name}.prev.json"] = stateBytes(it) }
        val parsed = KotlinCaptureParser().parse(target, body, null)
        out["cases/${case.name}.golden.json"] = buildJsonObject {
            if (parsed == null) {
                put("parse", "refused")
                return@buildJsonObject
            }
            put("parse", "ok")
            val view = parsed.view
            val next = runCatching { AccountState.applyParsed(previous, target, parsed, case.now) }
            put(
                "merge",
                when {
                    next.isFailure -> "error"
                    next.getOrNull() == null -> "noState"
                    next.getOrNull() === previous -> "unchanged"
                    else -> "changed"
                },
            )
            next.getOrNull()?.let { out["cases/${case.name}.next.json"] = stateBytes(it) }
            val gains = BattleGains.parse(view, previous, case.now)
            put("battleGains", gainsText(gains))
            put("capturedBattle", battleJson(CapturedBattle.parse(view, previous)))
            put("runGains", runText(gains?.let { RunGains.start(previous).add(it).finish(next.getOrNull()) }))
            put("covers", buildJsonArray { case.covers.forEach { add(JsonPrimitive(it)) } })
        }.toString().toByteArray(Charsets.UTF_8)
        return out
    }

    private fun runFiles(sequence: RunSequence): Map<String, ByteArray> {
        val out = linkedMapOf<String, ByteArray>()
        out["runs/${sequence.name}.json"] = buildJsonObject {
            put(
                "states",
                JsonObject(
                    sequence.states.mapValues {
                        JsonPrimitive(String(stateBytes(AccountState.fromJson(it.value)), Charsets.UTF_8))
                    },
                ),
            )
            put("bodies", JsonObject(sequence.bodies.mapValues { JsonPrimitive(it.value) }))
            put("ids", buildJsonArray { cases.ids.forEach { add(JsonPrimitive(it)) } })
            put("calls", JsonArray(sequence.calls))
            put("covers", buildJsonArray { sequence.covers.forEach { add(JsonPrimitive(it)) } })
        }.toString().toByteArray(Charsets.UTF_8)
        out["runs/${sequence.name}.golden.json"] = replay(sequence).toString().toByteArray(Charsets.UTF_8)
        return out
    }

    private fun replay(sequence: RunSequence): JsonArray {
        var now = 0L
        val session = CaptureRunSession { now }
        val states = sequence.states.mapValues { AccountState.fromJson(it.value) }
        fun text(call: JsonObject, key: String) = (call[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content
        fun state(call: JsonObject, key: String) = text(call, key)?.let(states::getValue)
        return buildJsonArray {
            for (call in sequence.calls) {
                val record = linkedMapOf<String, JsonElement>()
                when (call["call"]!!.jsonPrimitive.content) {
                    "start" -> session.start(
                        call["running"]!!.jsonPrimitive.content.toBoolean(),
                        state(call, "state"),
                        text(call, "currentId"),
                        text(call, "server"),
                    )

                    "setRunning" -> session.setRunning(
                        call["value"]!!.jsonPrimitive.content.toBoolean(),
                        state(call, "state"),
                    )

                    "collect" -> {
                        now = call["now"]!!.jsonPrimitive.content.toLong()
                        val target = text(call, "target")!!
                        val view = KotlinCaptureParser().parse(
                            target,
                            sequence.bodies.getValue(text(call, "body")!!).toByteArray(Charsets.UTF_8),
                            null,
                        )!!.view
                        val previous = state(call, "previous")
                        val routed = text(call, "routedId")
                        session.collect(target, view, previous, state(call, "next"), routed)
                        if (CaptureNames.path(target) == "battle/result" && routed != null &&
                            session.collectingFor(routed) &&
                            (session.expectedServer == null || CaptureNames.server(target) == session.expectedServer)
                        ) {
                            record["delivered"] =
                                buildJsonObject { put("battle", battleJson(CapturedBattle.parse(view, previous))) }
                        }
                    }

                    "finish" -> {
                        val gains = session.finish(state(call, "state"))
                        record["finish"] = runText(gains)
                        record["stored"] = cases.storedText(gains, call["timesRan"]!!.jsonPrimitive.content.toInt())
                        record["detail"] = cases.detailText(gains)
                    }

                    "stopCollection" -> session.stopCollection(state(call, "state"))

                    "discard" -> session.discard()

                    else -> error("unknown call $call")
                }
                add(
                    buildJsonObject {
                        put("collecting", buildJsonObject { cases.ids.forEach { put(it, session.collectingFor(it)) } })
                        put("expectedServer", session.expectedServer)
                        put("accountId", session.accountId)
                        record.forEach { (key, value) -> put(key, value) }
                    },
                )
            }
        }
    }

    private fun files(): Map<String, ByteArray> {
        val out = sortedMapOf<String, ByteArray>()
        cases.cases.forEach { out.putAll(caseFiles(it)) }
        cases.runs.forEach { out.putAll(runFiles(it)) }
        return out
    }

    private fun onDisk(): Map<String, ByteArray> = folder.walkTopDown()
        .filter { it.isFile && it.name != ".gitattributes" }
        .associate { it.relativeTo(folder).invariantSeparatorsPath to it.readBytes() }

    @Test fun writeCorpus() {
        assumeTrue(System.getenv("FGA_C2_CORPUS_WRITE") == "1", "FGA_C2_CORPUS_WRITE is not set")
        folder.mkdirs()
        folder.walkTopDown().filter {
            it.isFile && it.name != ".gitattributes"
        }.forEach { assertTrue(it.delete(), it.path) }
        val files = files()
        files.forEach { (path, bytes) -> File(folder, path).also { it.parentFile.mkdirs() }.writeBytes(bytes) }
        println(
            "C2 BATTLE CORPUS cases=${cases.cases.size} runs=${cases.runs.size} " +
                "files=${files.size} bytes=${files.values.sumOf { it.size }}",
        )
    }

    @Test fun corpusMatchesTheKotlinBattleResults() {
        val expected = files()
        val disk = onDisk()
        assertEquals(expected.keys, disk.keys)
        for ((path, bytes) in expected) assertTrue(bytes.contentEquals(disk.getValue(path)), "differs: $path")
    }

    @Test fun caseNamesAreUniqueAndEveryKindHappens() {
        val names = cases.cases.map { it.name } + cases.runs.map { it.name }
        assertEquals(names.size, names.toSet().size)
        assertTrue(
            names.all { Regex("[a-z0-9]+(-[a-z0-9]+)*").matches(it) && it.length <= 90 },
            names.filter {
                it.length >
                    90
            }.toString(),
        )
        val goldens = files().filterKeys { it.startsWith("cases/") && it.endsWith(".golden.json") }.values
            .map { Json.parseToJsonElement(String(it, Charsets.UTF_8)).jsonObject }
        assertTrue(
            goldens.any { it["battleGains"] is JsonNull } &&
                goldens.any { it["battleGains"] is JsonPrimitive && it["battleGains"] !is JsonNull },
        )
        assertTrue(goldens.any { (it["capturedBattle"] as? JsonObject)?.get("drops") is JsonNull })
        assertTrue(goldens.any { (it["capturedBattle"] as? JsonObject)?.get("bond") is JsonNull })
        assertTrue(
            goldens.any {
                ((it["capturedBattle"] as? JsonObject)?.get("bond") as? JsonArray)?.isNotEmpty() ==
                    true
            },
        )
        assertTrue(
            goldens.any { it["merge"]?.jsonPrimitive?.content == "changed" } &&
                goldens.any { it["merge"]?.jsonPrimitive?.content == "noState" },
        )
        assertEquals(
            (9..15).map { "q$it" }.toSet() - setOf("q13"),
            cases.cases.flatMap { it.covers }.filter {
                it !=
                    "q18"
            }.toSet(),
        )
        val runs = files().filterKeys {
            it.startsWith("runs/") && it.endsWith(".golden.json")
        }.values.joinToString("\n") { String(it, Charsets.UTF_8) }
        assertTrue("\"finish\":null" in runs && "\"finish\":\"{" in runs && "\"delivered\"" in runs)
    }
}
