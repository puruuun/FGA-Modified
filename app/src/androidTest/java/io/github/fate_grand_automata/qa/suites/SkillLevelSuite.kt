package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.locations.SkillLevelLocations
import io.github.fate_grand_automata.scripts.modules.SkillLevelDigits
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import io.github.fate_grand_automata.scripts.modules.SkillLevelMode
import io.github.fate_grand_automata.scripts.modules.SkillLevelScreens
import org.json.JSONArray
import org.json.JSONObject

/**
 * Offline fixtures of the 0008 skill / append level screens: production readers on the owner captures, no gestures.
 * Views: mode (centre label + servant selected), button (bottom-right button label), dialog (confirm dialog),
 * levels (`Lv.current > Lv.next`, read by the engine), locks (padlock per append slot), result,
 * notice (temporarily joined servant notice execute button), selected (#504: 1-based slot whose icon shows the selection
 * glow, 0 for none, plus how many glow sides each slot has).
 *
 * The levels view reads both sides with the production reader on the engine the providers give ([SkillEngineCase]),
 * which reads them alone (issue #811 step 3c), and checks the expected levels after `inferMissing` as the flow uses
 * them; `engineRequired` names the sides (`current`, `next`) the engine must answer itself. Without the engine in the
 * build the case reports itself skipped with [SkillEngineCase.NOT_IN_BUILD] (`run.py --native` turns that into a
 * failure).
 */
internal fun FixtureApi.verifySkillLevel(): JSONObject {
    check(!live) { "skill level QA must never operate a live game" }
    val loc = SkillLevelLocations(locations)
    val screens = SkillLevelScreens(this, loc)
    fun mode(): SkillLevelMode = SkillLevelMode.valueOf(case.getString("slotMode"))
    val actual = when (case.getString("view")) {
        "mode" -> JSONObject().put("mode", screens.detectMode()?.name ?: "none")
            .put("servantSelected", screens.servantSelected())
        "button" -> JSONObject().put("unlockButton", screens.unlockButtonVisible()).put("maxButton", screens.maxButtonVisible())
        "dialog" -> JSONObject().put("dialog", screens.dialogVisible()).put("enhanceTitle", screens.dialogIsEnhance(mode()))
        "levels" -> {
            val result = JSONObject()
            SkillEngineCase(this).use { engineCase ->
                val engineReport = JSONObject()
                val expectedLevels = case.getJSONObject("expected")
                val engine = engineCase.engine
                var mismatch: String? = null
                if (engine != null) {
                    val reading = SkillLevelDigits(this, loc, engine).read(mode())
                    val level = reading.inferMissing()
                    result.put("current", level.current ?: "unread").put("next", level.next ?: "unread")
                        .put("currentInferred", level.currentInferred).put("nextInferred", level.nextInferred)
                    engineReport.put("current", reading.current ?: JSONObject.NULL).put("next", reading.next ?: JSONObject.NULL)
                        .put("currentUnread", reading.currentUnread ?: JSONObject.NULL)
                        .put("nextUnread", reading.nextUnread ?: JSONObject.NULL)
                    for (side in listOf("current", "next")) {
                        if (result.get(side).toString() != expectedLevels.get(side).toString()) {
                            mismatch = (mismatch?.let { "$it, " } ?: "") + "$side ${result.get(side)}, expected ${expectedLevels.get(side)}"
                        }
                    }
                }
                val kinds = mapOf(
                    SkillLevelCrop.current(mode()) to expectedLevels.getInt("current"),
                    SkillLevelCrop.next(mode()) to expectedLevels.getInt("next"),
                )
                val requiredSides = case.optJSONArray("engineRequired")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
                val required = requiredSides.map {
                    when (it) {
                        "current" -> SkillLevelCrop.current(mode())
                        "next" -> SkillLevelCrop.next(mode())
                        else -> error("unknown engineRequired side '$it'")
                    }
                }.toSet()
                // The mismatch is a problem, not a throw here, so finish() still closes the engine and reports it.
                val problems = listOfNotNull(mismatch) + engineCase.finish(kinds, required, engineReport)
                check(problems.isEmpty()) { "skillLevel engine: ${problems.joinToString()} | $engineReport" }
                result.put("engineCase", engineReport)
                if (engine == null) result.put("skipped", SkillEngineCase.NOT_IN_BUILD)
            }
            result
        }
        "notice" -> {
            // Upstream's temporary servant check: Execute in tempServantEnhancementRegion. The match and the tap point must sit inside the 16:9 button.
            val button = with(locations) { io.github.lib_automata.Region(138, 1066, 524, 124).xFromCenter() }
            val pattern = runCatching { images[io.github.fate_grand_automata.scripts.Images.Execute] }.getOrNull()
            val match = pattern?.let { locations.tempServantEnhancementRegion.findAll(it, similarity = 0.5).maxByOrNull { m -> m.score }?.takeIf { m -> m.score >= 0.8 } }
            val click = locations.tempServantEnhancementLocation
            JSONObject().put("noticeExecute", screens.noticeExecuteVisible())
                .put("executeInsideButton", match != null && button.contains(match.region) &&
                    click.x in button.x..button.right && click.y in button.y..button.bottom)
                .put("dialog", screens.dialogVisible()).put("enhanceTitle", screens.dialogIsEnhance(mode()))
        }
        "locks" -> JSONObject().put("locks", JSONArray((0 until mode().slots).map { screens.slotLocked(mode(), it) }))
        "result" -> JSONObject().put("result", screens.onResult())
        "selected" -> {
            val means = screens.slotGlowMeans(mode())
            val selected = SkillLevelScreens.selectedSlotOf(means)
            val glowSides = means.map { sides -> sides?.count { it >= SkillLevelScreens.SELECTED_GLOW_BLUE_MINUS_RED } ?: -1 }
            JSONObject().put("selectedSlot", (selected ?: -1) + 1).put("glowSides", JSONArray(glowSides))
                .put("means", JSONArray(means.map { sides -> JSONArray(sides?.map { Math.round(it) } ?: emptyList<Long>()) }))
        }
        else -> error("unknown skillLevel view")
    }
    if (actual.has("skipped")) return actual
    val expected = case.getJSONObject("expected")
    for (key in expected.keys()) check(actual.get(key).toString() == expected.get(key).toString()) { "skillLevel $key: $actual != $expected" }
    return actual
}
