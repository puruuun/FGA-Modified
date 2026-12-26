package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser
import io.github.fate_grand_automata.scripts.capture.applyParsed
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// docs/design/0027-capture-rust.md, #952
class CaptureC2MergeRoutingTest {
    @TempDir lateinit var scratch: File
    private val folder = File(requireNotNull(System.getProperty("fga.captureC2Merge")) { "fga.captureC2Merge" })

    private fun summaryText() =
        """{"userId":"7001","summary":{"masterName":"","level":0,"ap":0,"apMax":0,"carryOverActPoint":0,"stone":0,"freeStone":0,"chargeStone":0,"fragments":0,"goldenApples":0,"silverApples":0,"bronzeApples":0,"copperApples":0,"bronzeSaplings":0,"tickets":0,"manaPrisms":0,"rarePrisms":0,"qp":0,"snapshotTime":1,"lastUpdateTime":2}}"""

    @Test fun theRoutingFieldMatchesWhatCaptureAccountsDoesWithEveryCase() {
        val names = folder.listFiles { f ->
            f.name.endsWith(".meta.json")
        }!!.map { it.name.removeSuffix(".meta.json") }.sorted()
        assertTrue(names.size > 100)
        val problems = ArrayList<String>()
        val seen = HashSet<String>()
        names.forEachIndexed { index, name ->
            val meta = Json.parseToJsonElement(File(folder, "$name.meta.json").readText()).jsonObject
            val golden = Json.parseToJsonElement(File(folder, "$name.golden.json").readText()).jsonObject
            val routing = golden.getValue("routing").jsonPrimitive.content
            seen += routing
            val target = meta.getValue("target").jsonPrimitive.content
            val now = meta.getValue("now").jsonPrimitive.long
            val loadPrevious = meta.getValue("loadPrevious").jsonPrimitive.boolean
            val body = File(folder, "$name.body").readBytes()
            val previousFile = File(folder, "$name.prev.json")
            if (routing.startsWith("not-parsed")) {
                assertTrue(CaptureNames.isAccountPath(target) || CaptureNames.server(target) == null, name)
                return@forEachIndexed
            }
            val parsed = KotlinCaptureParser().parse(target, body, null)
            if (routing == "dropped-parse-refused") {
                if (parsed != null) problems += "$name: the parser did not refuse"
                return@forEachIndexed
            }
            val capture = File(scratch, "case-$index")
            if (previousFile.exists()) {
                val server = CaptureNames.server(target)!!
                File(capture, "accounts/7001/account-state.json").apply {
                    parentFile.mkdirs()
                }.writeBytes(previousFile.readBytes())
                File(capture, "accounts/7001/summary.json").writeText(summaryText())
                File(capture, "accounts/7001/account.json").writeText("""{"server":"$server"}""")
                File(capture, "accounts/current-$server").writeText("7001")
            } else {
                capture.mkdirs()
            }
            val accounts = kotlinAccounts().apply { load(capture) }
            val response = accounts.apply(target, parsed!!.view, now, loadPrevious) {
                AccountState.applyParsed(it, target, parsed, now)
            }
            val applied = response != null
            if (applied !=
                (routing == "applied")
            ) {
                problems +=
                    "$name: routing $routing but CaptureAccounts.apply returned ${if (applied) "a response" else "null"}"
            }
            if (response != null) {
                val result = golden.getValue("result").jsonPrimitive.content
                val actual = when {
                    response.next == null -> "none"
                    response.next === response.previous -> "unchanged"
                    else -> "new"
                }
                if (actual != result) problems += "$name: result $result but the app got $actual"
            }
        }
        assertEquals(
            setOf(
                "applied",
                "dropped-conflict",
                "dropped-friend-top",
                "dropped-no-account",
                "dropped-unsafe-id",
                "dropped-parse-refused",
                "not-parsed-account-path",
                "not-parsed-no-server",
            ),
            seen,
        )
        assertTrue(problems.isEmpty(), "${problems.size} problems, first: ${problems.take(10)}")
    }
}
