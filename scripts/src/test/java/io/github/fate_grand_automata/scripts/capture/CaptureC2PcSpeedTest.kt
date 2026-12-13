package io.github.fate_grand_automata.scripts.capture

import io.github.fate_grand_automata.scripts.util.replaceFile
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertNotNull

// docs/qa/capture-c2-speed.md, app/src/androidTest/java/io/github/fate_grand_automata/qa/suites/CaptureStateProbeCase.kt
class CaptureC2PcSpeedTest {
    private val now = 1_800_000_100L
    private val warmUp = 5
    private val rounds = 5

    private fun home(n: Int) = """{"response":[{"nid":"home","resCode":"00"}],"cache":{"updated":{"userItem":[""" +
        (1..n).joinToString(",") { """{"userId":"7001","itemId":$it,"num":${it * 3}}""" } +
        """]},"serverTime":1800000000}}"""

    private fun outsideItems() = """{"response":[{"nid":"item","resCode":"00"}],"cache":{"updated":{"userItem":[""" +
        (1..20).joinToString(",") { """{"userId":"7001","itemId":${100 + it},"num":${7 + it}}""" } +
        """]},"serverTime":1800000070}}"""

    private fun median(values: List<Double>) = values.sorted()[values.size / 2]

    private fun measure(block: () -> Any?): List<Double> {
        repeat(warmUp) { block() }
        return (1..rounds).map {
            val start = System.nanoTime()
            block()
            (System.nanoTime() - start) / 1e6
        }
    }

    @Test fun kotlinStateTimesOnThePc() {
        val out = System.getenv("FGA_C2_SPEED_OUT")?.let(::File)
        assumeTrue(out != null, "FGA_C2_SPEED_OUT is not set")
        out!!.mkdirs()
        val parser = KotlinCaptureParser()
        val bodies = linkedMapOf(
            "login" to ("login/top" to CaptureTimingBodies.login(26_500)),
            "home" to ("home/top" to home(20)),
            "battle" to ("battle/result" to CaptureTimingBodies.battleResult(CaptureTimingBodies.BATTLE_ROWS)),
            "item" to ("item/use" to outsideItems()),
        )
        bodies.forEach { (name, body) -> File(out, "$name.json").writeText(body.second, Charsets.UTF_8) }
        val parsed = bodies.mapValues { (_, body) ->
            val target = "https://${CaptureNames.GAME_HOST}/${body.first}"
            target to assertNotNull(parser.parse(target, body.second.toByteArray(Charsets.UTF_8), null))
        }
        val (loginTarget, loginParsed) = parsed.getValue("login")
        val state = assertNotNull(AccountState.applyParsed(null, loginTarget, loginParsed, now))
        val stateFile = File(out, "state.json")
        stateFile.writeText(state.toJson(), Charsets.UTF_8)
        val results = linkedMapOf<String, List<Double>>()
        results["merge login/top onto no state"] =
            measure { AccountState.applyParsed(null, loginTarget, loginParsed, now) }
        for ((name, label) in listOf("home" to "home/top", "battle" to "battle/result", "item" to "item/use")) {
            val (target, response) = parsed.getValue(name)
            results["merge $label onto the 5 MB state"] =
                measure { AccountState.applyParsed(state, target, response, now) }
        }
        val folder = File(out, "kotlin-write").also { it.mkdirs() }
        val target = File(folder, "account-state.json")
        results["write account-state.json"] = measure {
            val temp = File(folder, "account-state.json.tmp")
            temp.outputStream().buffered().use { state.writeTo(it) }
            replaceFile(temp, target)
        }
        results["read account-state.json"] =
            measure { stateFile.inputStream().buffered().use(AccountState::fromStreamChecked) }
        results["AccountSummary"] = measure { AccountSummary.from(state, now) }
        val text = StringBuilder("{")
        results.entries.forEachIndexed { i, (label, values) ->
            if (i > 0) text.append(',')
            text.append("\"").append(label).append("\":{\"median\":").append(median(values)).append(",\"rounds\":")
                .append(values.joinToString(",", "[", "]")).append('}')
        }
        text.append('}')
        File(out, "kotlin.json").writeText(text.toString(), Charsets.UTF_8)
        results.forEach { (label, values) ->
            println(
                "C2 PC KOTLIN %-40s median %.3f ms rounds %s".format(
                    label,
                    median(values),
                    values.joinToString {
                        "%.3f".format(it)
                    },
                ),
            )
        }
        println("C2 PC KOTLIN state bytes=${stateFile.length()} folder=${out.path}")
    }
}
