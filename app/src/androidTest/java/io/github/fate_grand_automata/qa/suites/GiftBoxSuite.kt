package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.entrypoints.AutoGiftBox
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.modules.GiftCountReader
import io.github.fate_grand_automata.scripts.modules.NoGiftCountEngine
import io.github.lib_automata.Location
import org.json.JSONObject

/**
 * The gold ember count crop of the gift box (#804): the 150x50 crop (720p) `AutoGiftBox` cuts left of a stack's check
 * box, placed on the 720p canvas where the script's own region puts it. The case names the check box location
 * (`giftLocation1440`) and the expected count (`expected`, null for a crop whose text is an item name).
 * `region720` must be `AutoGiftBox.countRegion` of that location at the working scale, so the case reads the very
 * region the script reads.
 *
 * Two passes read the crop with the production [GiftCountReader]: without an engine (the Tesseract read of the
 * app, reported only: it is today's behaviour) and with the engine the providers give ([GiftCountEngineCase]). The
 * engine pass must never return a wrong count; `engineRequired` makes the engine's own answer of `expected`
 * required.
 */
internal fun FixtureApi.verifyGiftBox(): JSONObject = useSameSnapIn {
    val server = checkNotNull(GameServers.deserialize(case.getString("server")))
    val location = case.getJSONArray("giftLocation1440").let { Location(it.getInt(0), it.getInt(1)) }
    val region = AutoGiftBox.countRegion(server, location)
    val scaled = region * 0.5
    val declared = case.getJSONArray("region720")
    check(listOf(scaled.x, scaled.y, scaled.width, scaled.height) == (0 until 4).map { declared.getInt(it) }) {
        "region720 $declared is not the script's count region $scaled"
    }
    val expected = if (case.isNull("expected")) null else case.getInt("expected")

    val tesseract = GiftCountReader(this, NoGiftCountEngine).read(region)
    val result = JSONObject()
        .put("region", region.toString())
        .put("tesseractText", tesseract.text)
        .put("tesseractCount", tesseract.count ?: JSONObject.NULL)

    GiftCountEngineCase(this).use { engineCase ->
        val engineReport = JSONObject()
        var mismatch: String? = null
        engineCase.engine?.let { engine ->
            val first = GiftCountReader(this, engine).read(region)
            engineReport.put("count", first.count ?: JSONObject.NULL)
                .put("text", first.text)
                .put("answeredBy", when {
                    first.answeredByEngine -> "engine"
                    first.count != null -> "kotlin"
                    else -> "none"
                })
            // A count the engine did not give is Tesseract's, as before; only the engine's own answer is judged here.
            if (first.answeredByEngine && first.count != expected) {
                mismatch = "engine-first count ${first.count}, expected $expected"
            }
        }
        // The mismatch is a problem, not a throw here, so finish() still closes the engine and reports it.
        val problems = listOfNotNull(mismatch) +
            engineCase.finish(expected, case.optBoolean("engineRequired"), engineReport, engineReport.opt("count") as? Int)
        check(problems.isEmpty()) { "giftBox engine: ${problems.joinToString()} | $engineReport" }
        result.put("engineCase", engineReport)
    }
    result
}
