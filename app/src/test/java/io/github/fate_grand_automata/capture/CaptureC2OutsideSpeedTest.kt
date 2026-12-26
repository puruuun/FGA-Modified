package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountDelta
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser
import io.github.fate_grand_automata.scripts.capture.applyParsed
import io.github.fate_grand_automata.scripts.capture.between
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// docs/qa/capture-c2-speed.md
class CaptureC2OutsideSpeedTest {
    @TempDir lateinit var directory: File

    private val before = OutsideCorpus.kst(10, 23)
    private val after = OutsideCorpus.kst(11, 5)
    private val warmUp = 20
    private val rounds = 5
    private val servants = 26_500

    private fun login(grant: Int) =
        """{"response":[{"nid":"login","resCode":"00","success":{"addFriendPoint":$grant}}],"cache":{"replaced":{""" +
            """"userGame":[{"userId":"7001","name":"Probe","exp":100,"qp":1000,"freeStone":3,"actMax":140,""" +
            """"actRecoverAt":1800000000}],""" +
            """"tblUserGame":[{"userId":"7001","friendPoint":5000,"createdAt":5,"flag":0}],""" +
            """"userItem":[{"userId":"7001","itemId":100,"num":10}],"userSvt":[""" +
            (1..servants).joinToString(",") {
                """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it % 400},"lv":${it % 120},""" +
                    """"exp":${it * 37},"limitCount":4,""" +
                    """"skillLv1":10,"skillLv2":9,"skillLv3":8,"treasureDeviceLv1":1,"hp":${1000 + it},"atk":${900 + it},"createdAt":1700000000}"""
            } +
            """]},"serverTime":1800000000}}"""

    private val item = """{"response":[{"nid":"item_use","resCode":"00","success":{}}],""" +
        """"cache":{"updated":{"userItem":[{"userId":"7001","itemId":100,"num":9}]}}}"""

    private val card =
        """{"response":[{"nid":"gacha_draw","resCode":"00","success":{}}],"cache":{"updated":{"userSvt":[""" +
            """{"userId":"7001","id":99999,"svtId":100100,"lv":1,"exp":0,"limitCount":0,"createdAt":1800000000}]}}}"""

    private fun median(values: List<Double>) = values.sorted()[values.size / 2]

    private fun <S> measure(setup: () -> S, block: (S) -> Any?): List<Double> {
        repeat(warmUp) { block(setup()) }
        return (1..rounds).map {
            val prepared = setup()
            val start = System.nanoTime()
            block(prepared)
            (System.nanoTime() - start) / 1e6
        }
    }

    private fun measure(block: () -> Any?) = measure({ }) { block() }

    @Test fun kotlinOutsideTimesOnThePc() {
        val out = System.getenv("FGA_C2_SPEED_OUT")?.let(::File)
        assumeTrue(out != null, "FGA_C2_SPEED_OUT is not set")
        out!!.mkdirs()
        val parser = KotlinCaptureParser()
        val host = "https://${CaptureNames.GAME_HOST}"
        val loginTarget = "$host/login/top"
        val itemTarget = "$host/item/use"
        val grantBytes = login(30).toByteArray(Charsets.UTF_8)
        val itemBytes = item.toByteArray(Charsets.UTF_8)
        val capture = File(directory, "capture")
        val accounts = kotlinAccounts().apply { load(capture) }
        var now = before
        val state = assertNotNull(accounts.apply(loginTarget, Json.parseToJsonElement(login(0)).jsonObject, now)?.next)
        accounts.save()
        val writing = CaptureOutsideSession(accounts, {}, { now }, periodId = { "period-1" }).apply {
            load(capture)
            setRunning(true)
        }
        val itemParsed = assertNotNull(parser.parse(itemTarget, itemBytes, null))
        val itemResponse = assertNotNull(accounts.apply(itemTarget, Json.parseToJsonElement(item).jsonObject, now))
        val next = assertNotNull(itemResponse.next)
        writing.collect(itemTarget, itemResponse)
        val periodFile = File(capture, "accounts/7001/outside-period.json")
        val periodBytes = periodFile.readBytes()
        File(out, "outside-state.json").writeText(state.toJson(), Charsets.UTF_8)
        File(out, "outside-login.json").writeBytes(grantBytes)
        File(out, "outside-item.json").writeBytes(itemBytes)
        File(out, "outside-period.json").writeBytes(periodBytes)
        val cardTarget = "$host/gacha/draw"
        val cardBytes = card.toByteArray(Charsets.UTF_8)
        File(out, "outside-card.json").writeBytes(cardBytes)
        val pending = OutsideCorpus.decodePending(periodBytes)
        assertTrue(OutsideCorpus.encodePending(pending).contentEquals(periodBytes))
        assertEquals(AccountDelta(items = mapOf(100L to -1L)), AccountDelta.between(state, next))
        val results = linkedMapOf<String, List<Double>>()

        fun extending() = CaptureOutsideSession(kotlinAccounts(), {}, { now }, periodId = { "period-1" }).apply {
            setRunning(true)
            collect(itemTarget, KotlinResponse("7001", state, next))
        }
        results["item: parse"] = measure { parser.parse(itemTarget, itemBytes, null) }
        results["item: merge"] = measure { AccountState.applyParsed(state, itemTarget, itemParsed, now) }
        results["item: AccountDelta.between"] = measure { AccountDelta.between(state, next) }
        results["item: record (collect, no file)"] =
            measure(::extending) { it.collect(itemTarget, KotlinResponse("7001", state, next)) }
        results["item: period file bytes"] = measure { OutsideCorpus.encodePending(pending) }
        results["item: total"] = measure(::extending) { session ->
            val p = parser.parse(itemTarget, itemBytes, null)!!
            val merged = AccountState.applyParsed(state, itemTarget, p, now)
            session.collect(itemTarget, KotlinResponse("7001", state, merged))
            OutsideCorpus.encodePending(pending)
        }

        val cardParsed = assertNotNull(parser.parse(cardTarget, cardBytes, null))
        val cardNext = assertNotNull(AccountState.applyParsed(state, cardTarget, cardParsed, now))
        assertEquals(AccountDelta(svts = mapOf(100100L to 1L)), AccountDelta.between(state, cardNext))
        results["card: AccountDelta.between"] = measure { AccountDelta.between(state, cardNext) }
        results["card: total"] = measure(::extending) { session ->
            val p = parser.parse(cardTarget, cardBytes, null)!!
            val merged = AccountState.applyParsed(state, cardTarget, p, now)
            session.collect(cardTarget, KotlinResponse("7001", state, merged))
            OutsideCorpus.encodePending(pending)
        }

        val grantParsed = assertNotNull(parser.parse(loginTarget, grantBytes, null))
        val afterLogin = assertNotNull(AccountState.applyParsed(next, loginTarget, grantParsed, after))
        fun open(): CaptureOutsideSession {
            now = before
            return extending().also { now = after }
        }
        val check = open().apply { collect(loginTarget, KotlinResponse("7001", next, afterLogin)) }
        assertEquals(30L, check.openEntries.value.single().period.total.friendPoint)
        results["login: parse"] = measure { parser.parse(loginTarget, grantBytes, null) }
        results["login: merge"] = measure { AccountState.applyParsed(next, loginTarget, grantParsed, after) }
        results["login: outside (close, checkpoint, grant)"] =
            measure(::open) { it.collect(loginTarget, KotlinResponse("7001", next, afterLogin)) }
        results["login: total"] = measure(::open) { session ->
            val p = parser.parse(loginTarget, grantBytes, null)!!
            val merged = AccountState.applyParsed(next, loginTarget, p, after)
            session.collect(loginTarget, KotlinResponse("7001", next, merged))
        }

        now = after
        results["load: read and decode the period file"] = measure {
            periodFile.inputStream().buffered().use { OutsideCorpus.decodePending(it.readBytes()) }
        }
        results["load: total (read, merge sources, restore)"] = measure {
            CaptureOutsideSession(accounts, {}, { now }).load(capture)
        }
        val text = StringBuilder("{")
        results.entries.forEachIndexed { i, (label, values) ->
            if (i > 0) text.append(',')
            text.append("\"").append(label).append("\":{\"median\":").append(median(values)).append(",\"rounds\":")
                .append(values.joinToString(",", "[", "]")).append('}')
        }
        text.append('}')
        File(out, "outside-kotlin.json").writeText(text.toString(), Charsets.UTF_8)
        results.forEach { (label, values) ->
            println(
                "C2 PC KOTLIN OUTSIDE %-48s median %.4f ms rounds %s".format(
                    label,
                    median(values),
                    values.joinToString {
                        "%.4f".format(it)
                    },
                ),
            )
        }
        println(
            "C2 PC KOTLIN OUTSIDE warm-up=$warmUp rounds=$rounds state bytes=${File(
                out,
                "outside-state.json",
            ).length()} period bytes=${periodBytes.size}",
        )
    }
}
