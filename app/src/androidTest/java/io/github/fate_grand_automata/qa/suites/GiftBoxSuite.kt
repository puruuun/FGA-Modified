package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.entrypoints.AutoGiftBox
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.modules.GiftCountReader
import io.github.lib_automata.Location
import org.json.JSONObject

// #804, #811
internal fun FixtureApi.verifyGiftBox(): JSONObject = useSameSnapIn {
    if (case.has("presentBoxFull")) {
        val region = locations.lottery.fullPresentBoxRegion
        val match = region.find(images[Images.PresentBoxFull])
        check((match != null) == case.getBoolean("presentBoxFull")) {
            "Unexpected present box result $match in $region"
        }
        return@useSameSnapIn JSONObject().put("presentBoxFull", match != null).put("region", region.toString())
    }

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
        val problems = listOfNotNull(mismatch) +
            engineCase.finish(expected, case.optBoolean("engineRequired"), engineReport)
        check(problems.isEmpty()) { "giftBox engine: ${problems.joinToString()} | $engineReport" }
        result.put("engineCase", engineReport)
        if (engine == null) result.put("skipped", GiftCountEngineCase.NOT_IN_BUILD)
    }
    result
}
