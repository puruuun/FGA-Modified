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
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

// docs/qa/capture-c2-speed.md, scripts/src/test/java/io/github/fate_grand_automata/scripts/capture/CaptureTimingBodies.kt
class CaptureC2BattleSpeedTest {
    private val now = 1_800_000_100L
    private val warmUp = 20
    private val rounds = 5
    private val servants = 26_500
    private val dropRows = 60

    private fun login() =
        """{"response":[{"nid":"login","resCode":"00","success":{"addFriendPoint":0}}],"cache":{"replaced":{""" +
            """"userGame":[{"userId":"7001","name":"Probe","exp":100,"qp":1000,"freeStone":3,"actMax":140,""" +
            """"actRecoverAt":1800000000}],""" +
            """"userItem":[{"userId":"7001","itemId":100,"num":10}],"userSvt":[""" +
            (1..servants).joinToString(",") {
                """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it % 400},"lv":${it % 120},""" +
                    """"exp":${it * 37},"limitCount":4,""" +
                    """"skillLv1":10,"skillLv2":9,"skillLv3":8,"treasureDeviceLv1":1,"hp":${1000 + it},"atk":${900 + it},"createdAt":1700000000}"""
            } +
            """]},"serverTime":1800000000}}"""

    private fun battleResult(deck: List<Int>, bond: Boolean) =
        """{"response":[{"nid":"battle_result","resCode":"00","success":{"battleResult":1,"phaseClearQp":1500,""" +
            """"firstClearRewardQp":0,"resultDropInfos":[""" +
            (1..dropRows).joinToString(",") {
                """{"type":1,"objectId":${6500 + it},"num":${1 + it % 3},"limitCount":0,"lv":0,"rarity":0,"isRare":false,"originalNum":1}"""
            } +
            """],"oldUserGame":[{"userId":"7001","name":"Probe","lv":150,"exp":1000000,"qp":1000,""" +
            """"actMax":140,"actRecoverAt":1800000000}],""" +
            """"oldUserSvtCollection":[""" +
            deck.joinToString(",") {
                """{"userId":"7001","svtId":${100100 + it % 400},"friendship":${1000 * (it % 7)},"friendshipRank":5,"status":1}"""
            } +
            """],"oldUserSvt":[""" +
            (
                if (bond) {
                    ""
                } else {
                    deck.joinToString(",") {
                        """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it},"lv":90,"exp":${it * 37},"limitCount":4}"""
                    }
                }
                ) +
            """],"myDeck":{"svts":[""" +
            deck.mapIndexed { i, it ->
                """{"id":${i + 1},"userSvtId":${5000 + it},"userSvtEquipIds":[${9000 + it}],"isFollowerSvt":false,"npcFollowerSvtId":0}"""
            }.joinToString(",") +
            """]}}}],"cache":{"updated":{"userItem":[""" +
            (1..dropRows).joinToString(",") { """{"userId":"7001","itemId":${6500 + it},"num":${it * 3}}""" } +
            """],"userSvt":[""" +
            deck.joinToString(",") {
                """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it % 400},"lv":90,"exp":${it * 41},"limitCount":4,"hp":${10000 + it},"atk":${9000 + it}}"""
            } +
            (
                if (bond) {
                    "],\"userSvtCollection\":[" + deck.joinToString(",") {
                        """{"userId":"7001","svtId":${100100 + it % 400},"friendship":${1000 * (it % 7) + 250},"friendshipRank":6,"friendshipExceedCount":0,"status":1}"""
                    }
                } else {
                    ""
                }
                ) +
            """],"userQuest":[{"userId":"7001","questId":94000001,"questPhase":1,"clearNum":10,""" +
            """"challengeNum":10,"isEternalOpen":false,"keyCountRemain":0}],""" +
            """"userGame":[{"userId":"7001","name":"Probe","lv":150,"exp":1000100,"qp":2500,"actMax":140,"actRecoverAt":1800000300}]},"serverTime":1800000000}}"""

    private fun battleSetup() =
        """{"response":[{"nid":"battle_setup","resCode":"00","success":{}}],"cache":{"updated":{"battle":[""" +
            """{"id":7700001,"userId":"7001","questId":94000001,"questPhase":1,"status":1,""" +
            """"battleInfo":{"myDeck":{"svts":[""" +
            (1..6).joinToString(",") {
                """{"id":$it,"userSvtId":${5000 + it},"svtId":${100100 + it},"initPos":${it - 1},"isFollowerSvt":false,"followerType":0}"""
            } +
            """]}}}],"userQuest":[{"userId":"7001","questId":94000001,"questPhase":1,"clearNum":10,""" +
            """"challengeNum":11,"isEternalOpen":false}]},""" +
            """"serverTime":1800000000}}"""

    private fun median(values: List<Double>) = values.sorted()[values.size / 2]

    private fun measure(block: () -> Any?): List<Double> {
        repeat(warmUp) { block() }
        return (1..rounds).map {
            val start = System.nanoTime()
            block()
            (System.nanoTime() - start) / 1e6
        }
    }

    @Test fun kotlinBattleTimesOnThePc() {
        val out = System.getenv("FGA_C2_SPEED_OUT")?.let(::File)
        assumeTrue(out != null, "FGA_C2_SPEED_OUT is not set")
        out!!.mkdirs()
        val parser = KotlinCaptureParser()
        val host = "https://${CaptureNames.GAME_HOST}"
        val loginTarget = "$host/login/top"
        val resultTarget = "$host/battle/result"
        val setupTarget = "$host/battle/setup"
        val loginParsed = assertNotNull(parser.parse(loginTarget, login().toByteArray(Charsets.UTF_8), null))
        val state = assertNotNull(AccountState.applyParsed(null, loginTarget, loginParsed, now))
        File(out, "battle-state.json").writeText(state.toJson(), Charsets.UTF_8)
        val bodies = linkedMapOf(
            "probe" to battleResult((1..6).toList(), bond = false).toByteArray(Charsets.UTF_8),
            "bond" to battleResult((servants - 4..servants).toList(), bond = true).toByteArray(Charsets.UTF_8),
        )
        val setup = battleSetup().toByteArray(Charsets.UTF_8)
        bodies.forEach { (name, bytes) -> File(out, "battle-$name.json").writeBytes(bytes) }
        File(out, "battle-setup.json").writeBytes(setup)
        val log = BattleCorpusCases.logJson
        val results = linkedMapOf<String, List<Double>>()
        val texts = linkedMapOf<String, String>()
        for ((name, bytes) in bodies) {
            val parsed = assertNotNull(parser.parse(resultTarget, bytes, null))
            val view = parsed.view
            val next = assertNotNull(AccountState.applyParsed(state, resultTarget, parsed, now))
            val gains = assertNotNull(BattleGains.parse(view, state, now))
            texts["$name gains"] = log.encodeToString(BattleGains.serializer(), gains)
            texts["$name captured"] = BattleCorpusCases.battleJson(CapturedBattle.parse(view, state)).toString()
            val nine = (1..9).fold(RunGains.start(state)) { run, _ -> run.add(gains) }
            results["$name: parse"] = measure { parser.parse(resultTarget, bytes, null) }
            results["$name: merge"] = measure { AccountState.applyParsed(state, resultTarget, parsed, now) }
            results["$name: BattleGains"] = measure { BattleGains.parse(view, state, now) }
            results["$name: CapturedBattle"] = measure { CapturedBattle.parse(view, state) }
            results["$name: run add (10th battle)"] = measure { nine.add(gains) }
            val session = CaptureRunSession { now }
            session.start(true, state, "7001", "KR")
            results["$name: total"] = measure {
                val p = parser.parse(resultTarget, bytes, null)!!
                val merged = AccountState.applyParsed(state, resultTarget, p, now)
                session.collect(resultTarget, p.view, state, merged, "7001")
                if (session.collectingFor("7001") &&
                    session.expectedServer == CaptureNames.server(resultTarget)
                ) {
                    CapturedBattle.parse(p.view, state)
                } else {
                    null
                }
            }
            if (name == "probe") {
                val ten = nine.add(gains)
                val finished = ten.finish(next)
                texts["finish"] = log.encodeToString(RunGains.serializer(), finished)
                texts["stored"] = log.encodeToString(RunGains.serializer(), finished.withRunCount(10).summarized())
                texts["detail"] = log.encodeToString(ListSerializer(BattleGains.serializer()), finished.battles)
                results["finish: 10 battles"] = measure { ten.finish(next) }
                results["finish: 10 battles and battle log bytes"] = measure {
                    val run = ten.finish(next)
                    log.encodeToString(RunGains.serializer(), run.withRunCount(10).summarized()) +
                        log.encodeToString(ListSerializer(BattleGains.serializer()), run.battles)
                }
            }
        }
        val setupParsed = assertNotNull(parser.parse(setupTarget, setup, null))
        val setupSession = CaptureRunSession { now }
        setupSession.start(true, state, "7001", "KR")
        results["setup: parse"] = measure { parser.parse(setupTarget, setup, null) }
        results["setup: merge"] = measure { AccountState.applyParsed(state, setupTarget, setupParsed, now) }
        results["setup: run session"] =
            measure { setupSession.collect(setupTarget, setupParsed.view, state, state, "7001") }
        results["setup: total"] = measure {
            val p = parser.parse(setupTarget, setup, null)!!
            val merged = AccountState.applyParsed(state, setupTarget, p, now)
            setupSession.collect(setupTarget, p.view, state, merged, "7001")
        }
        assertEquals(
            setOf("probe gains", "probe captured", "bond gains", "bond captured", "finish", "stored", "detail"),
            texts.keys,
        )
        File(out, "battle-kotlin-values.json").writeText(
            texts.entries.joinToString(",", "{", "}") { (k, v) ->
                "\"$k\":" +
                    kotlinx.serialization.json.JsonPrimitive(v).toString()
            },
            Charsets.UTF_8,
        )
        val text = StringBuilder("{")
        results.entries.forEachIndexed { i, (label, values) ->
            if (i > 0) text.append(',')
            text.append("\"").append(label).append("\":{\"median\":").append(median(values)).append(",\"rounds\":")
                .append(values.joinToString(",", "[", "]")).append('}')
        }
        text.append('}')
        File(out, "battle-kotlin.json").writeText(text.toString(), Charsets.UTF_8)
        results.forEach { (label, values) ->
            println(
                "C2 PC KOTLIN BATTLE %-44s median %.4f ms rounds %s".format(
                    label,
                    median(values),
                    values.joinToString {
                        "%.4f".format(it)
                    },
                ),
            )
        }
        println(
            "C2 PC KOTLIN BATTLE warm-up=$warmUp rounds=$rounds state bytes=${File(out, "battle-state.json").length()}",
        )
    }
}
