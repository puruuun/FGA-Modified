package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.supportSelection.SupportBounds
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelReader
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Horizontally squeezed NP lines (#495, NP level research 2026-11-27): one NP line crop through the production
 * [SupportNpLevelReader]. The "Lv." must be found within [PLACE_TOLERANCE_720] of the case's prefix720, and the
 * level is the truth or unknown, never another level. A row with readRequired must read the level: those are the
 * lines whose suffix crop is the same as before the width sweep and whose level Tesseract read on the device then.
 */
internal fun FixtureApi.verifyNpSqueeze(): JSONObject {
    val row = case.getJSONArray("rows").getJSONObject(0)
    val origin = case.getJSONArray("region720")
    val bound = SupportBounds(locations.support.defaultBounds.copy(y = row.getInt("rowY720") * 2))
    val reader = SupportNpLevelReader(this, ocr)
    val prefix = useSameSnapIn { reader.findLevelPrefix(bound) }
    val level = useSameSnapIn { reader.read(bound) }
    val truth = row.getInt("np")
    val expected = row.getJSONArray("prefix720")
    // 720p, relative to the crop.
    val found = prefix?.let { listOf(it.x / 2 - origin.getInt(0), it.y / 2 - origin.getInt(1), it.width / 2, it.height / 2) }
    val result = JSONObject()
        .put("prefix", found?.let { JSONArray(it) } ?: JSONObject.NULL)
        .put("expectedPrefix", expected)
        .put("np", level ?: JSONObject.NULL)
        .put("truth", truth)
    check(found != null) { "No Lv. found | $result" }
    check(abs(found[0] - expected.getInt(0)) <= PLACE_TOLERANCE_720 && abs(found[1] - expected.getInt(1)) <= PLACE_TOLERANCE_720) {
        "Lv. found at the wrong place | $result"
    }
    check(level == null || level == truth) { "Wrong NP level | $result" }
    if (row.optBoolean("readRequired")) check(level == truth) { "NP level not read | $result" }
    return result
}

private const val PLACE_TOLERANCE_720 = 4
