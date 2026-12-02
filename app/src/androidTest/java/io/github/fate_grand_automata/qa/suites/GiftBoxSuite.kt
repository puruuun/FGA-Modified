package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.entrypoints.AutoGiftBox
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.modules.GiftCountReader
import io.github.lib_automata.Location
import org.json.JSONObject

/**
 * The gold ember count crop of the gift box (#804): the 150x50 crop (720p) `AutoGiftBox` cuts left of a stack's check
 * box, placed on the 720p canvas where the script's own region puts it. The case names the check box location
 * (`giftLocation1440`) and the expected count (`expected`, null for a crop whose text is an item name).
 * `region720` must be `AutoGiftBox.countRegion` of that location at the working scale, so the case reads the very
 * region the script reads.
 *
 * The count is read by the engine alone (issue #811 step 3b): the production [GiftCountReader] reads the crop on the
 * engine the providers give ([GiftCountEngineCase]). It must give the expected count, or no count with its reason
 * where the crop shows none; `engineRequired` makes the engine's own answer of `expected` required. Without the
 * engine in the build the case reports itself skipped with [GiftCountEngineCase.NOT_IN_BUILD] (`run.py --native`
 * turns that into a failure).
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
    val result = JSONObject().put("region", region.toString())

    GiftCountEngineCase(this).use { engineCase ->
        val engineReport = JSONObject()
        var mismatch: String? = null
        val engine = engineCase.engine
        if (engine != null) {
            val reading = GiftCountReader(this, engine).read(region)
            engineReport.put("count", reading.count ?: JSONObject.NULL)
                .put("text", reading.text)
                .put("unknownReason", reading.unknownReason ?: JSONObject.NULL)
                .put("answeredBy", if (reading.count != null) "engine" else "none")
            if (reading.count != expected) {
                mismatch = "count ${reading.count} (${reading.unknownReason}), expected $expected"
            }
        }
        // The mismatch is a problem, not a throw here, so finish() still closes the engine and reports it.
        val problems = listOfNotNull(mismatch) +
            engineCase.finish(expected, case.optBoolean("engineRequired"), engineReport)
        check(problems.isEmpty()) { "giftBox engine: ${problems.joinToString()} | $engineReport" }
        result.put("engineCase", engineReport)
        if (engine == null) result.put("skipped", GiftCountEngineCase.NOT_IN_BUILD)
    }
    result
}
