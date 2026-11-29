package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.supportSelection.SupportBounds
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelReader
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * Horizontally squeezed NP lines (#495, NP level research 2026-11-27): NP line crops through the production
 * [SupportNpLevelReader]. Each row's "Lv." must be found within [PLACE_TOLERANCE_720] of its prefix720 and with a
 * width within [WIDTH_TOLERANCE_720] of prefixWidth720 (the squeezed template width), and the level is the truth or
 * unknown, never another level. A row with readRequired must read the level: those are the lines whose suffix crop
 * is the same as before the width sweep and whose level Tesseract read on the device then.
 */
internal fun FixtureApi.verifyNpSqueeze(): JSONObject {
    val origin = case.getJSONArray("region720")
    val rows = case.getJSONArray("rows")
    val results = JSONArray()
    val problems = mutableListOf<String>()
    for (index in 0 until rows.length()) {
        val row = rows.getJSONObject(index)
        val rowY = row.getInt("rowY720")
        val bound = SupportBounds(locations.support.defaultBounds.copy(y = rowY * 2))
        val reader = SupportNpLevelReader(this, ocr)
        val prefix = useSameSnapIn { reader.findLevelPrefix(bound) }
        val level = useSameSnapIn { reader.read(bound) }
        val truth = row.getInt("np")
        val expected = row.getJSONArray("prefix720")
        val expectedWidth = row.getInt("prefixWidth720")
        // 720p, relative to the crop.
        val found = prefix?.let {
            listOf(it.x / 2 - origin.getInt(0), it.y / 2 - origin.getInt(1) - rowY, it.width / 2, it.height / 2)
        }
        val result = JSONObject()
            .put("rowY720", rowY)
            .put("prefix", found?.let { JSONArray(it) } ?: JSONObject.NULL)
            .put("expectedPrefix", expected)
            .put("expectedWidth", expectedWidth)
            .put("np", level ?: JSONObject.NULL)
            .put("truth", truth)
        results.put(result)
        when {
            found == null -> problems += "row $rowY: no Lv. found"
            abs(found[0] - expected.getInt(0)) > PLACE_TOLERANCE_720 || abs(found[1] - expected.getInt(1)) > PLACE_TOLERANCE_720 ->
                problems += "row $rowY: Lv. found at the wrong place"
            abs(found[2] - expectedWidth) > WIDTH_TOLERANCE_720 -> problems += "row $rowY: Lv. found at the wrong width"
        }
        if (level != null && level != truth) problems += "row $rowY: wrong NP level"
        if (row.optBoolean("readRequired") && level != truth) problems += "row $rowY: NP level not read"
    }
    check(problems.isEmpty()) { "${problems.joinToString()} | $results" }
    return JSONObject().put("rows", results)
}

private const val PLACE_TOLERANCE_720 = 4
private const val WIDTH_TOLERANCE_720 = 1
