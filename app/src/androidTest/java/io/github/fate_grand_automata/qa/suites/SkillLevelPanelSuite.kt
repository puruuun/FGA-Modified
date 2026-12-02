package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.locations.SkillLevelLocations
import io.github.fate_grand_automata.scripts.modules.PanelLevelEvidence
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import io.github.fate_grand_automata.scripts.modules.SkillLevelMode
import io.github.fate_grand_automata.scripts.modules.SkillLevelPanelReader
import org.json.JSONArray
import org.json.JSONObject

/**
 * Native captures (and, since the skill level engine, crops of the panel row band). Product coordinates and image
 * path, with no synthetic ROI adapter. The append panel is read by [io.github.fate_grand_automata.scripts.modules.PanelAppendMatcher]
 * without OCR. A skill panel is read by the engine alone (issue #811 step 3c): the production reader on the engine the
 * providers give ([SkillEngineCase]) must give the expected level, and `engineRequired` makes the engine's own answer
 * of it required. Without the engine in the build a skill panel case reports itself skipped with
 * [SkillEngineCase.NOT_IN_BUILD] (`run.py --native` turns that into a failure).
 */
internal fun FixtureApi.verifySkillLevelPanel(): JSONObject {
    check(!live) { "Offline panels only" }
    val mode = SkillLevelMode.valueOf(case.getString("mode"))
    val loc = SkillLevelLocations(locations)
    val slot = case.getInt("slot")
    val expected = case.getJSONObject("expected").getInt("level")
    val region = loc.panelLevel(mode, slot) * 0.5
    fun report(e: PanelLevelEvidence): JSONObject {
        val status = if (expected == 0 && e.locked && e.level == null) "locked"
            else if (e.level == expected) "correct" else if (e.level == null) "abstained" else "wrong"
        return JSONObject().put("level", e.level ?: JSONObject.NULL).put("locked", e.locked)
            .put("candidate", e.candidate ?: JSONObject.NULL).put("score", e.score).put("margin", e.margin)
            .put("reason", e.reason).put("status", status)
            .put("region720", JSONArray(listOf(region.x, region.y, region.width, region.height)))
    }
    if (mode == SkillLevelMode.Append) {
        val actual = report(SkillLevelPanelReader(this, loc).read(mode, slot))
        check(actual.getString("status") != "wrong" && (expected != 0 || actual.getBoolean("locked"))) {
            "panel $actual expected=$expected"
        }
        return actual
    }
    var actual = JSONObject().put("region720", JSONArray(listOf(region.x, region.y, region.width, region.height)))
    SkillEngineCase(this).use { engineCase ->
        val engineReport = JSONObject()
        var mismatch: String? = null
        val engine = engineCase.engine
        if (engine != null) {
            actual = report(SkillLevelPanelReader(this, loc, engine = engine).read(mode, slot))
            if (actual.getString("status") != "correct") mismatch = "panel $actual expected=$expected"
        }
        val required = if (case.optBoolean("engineRequired")) setOf(SkillLevelCrop.SkillPanel) else emptySet()
        // The mismatch is a problem, not a throw here, so finish() still closes the engine and reports it.
        val problems = listOfNotNull(mismatch) + engineCase.finish(mapOf(SkillLevelCrop.SkillPanel to expected), required, engineReport)
        check(problems.isEmpty()) { "skillLevelPanel engine: ${problems.joinToString()} | $engineReport" }
        actual.put("engineCase", engineReport)
        if (engine == null) actual.put("skipped", SkillEngineCase.NOT_IN_BUILD)
    }
    return actual
}
