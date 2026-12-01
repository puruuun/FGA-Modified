package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.locations.QuestPanelLocations
import io.github.fate_grand_automata.scripts.locations.WeeklyRouteLocations
import io.github.fate_grand_automata.scripts.modules.PanelVerdict
import io.github.fate_grand_automata.scripts.modules.QuestPanelMatch
import io.github.fate_grand_automata.scripts.modules.QuestPanelReader
import io.github.fate_grand_automata.scripts.modules.WeeklyCrop
import io.github.fate_grand_automata.scripts.modules.WeeklyVaultReader
import org.json.JSONArray
import org.json.JSONObject

/**
 * The engine passes of the `weeklyRoute` views (#weekly engine, part 1): the same frame read again with the
 * engine-first readers on the engine the providers give ([WeeklyEngineCase]). An engine-accepted name or spot is
 * the reader's one reading ([io.github.fate_grand_automata.scripts.modules.QuestPanel.rawNames] or
 * [io.github.fate_grand_automata.scripts.modules.SpotReading.raw] of size one), which is how `answeredBy` is told.
 * `engineRequired` lists crop kinds (`ap`, `name`, `spot`) the engine must answer itself on an engine build. A
 * `spotPanel` case's `ribbon` is the spot name its ribbon shows: the engine-first spot read must be that or nothing.
 * Every pass closes its engine even when one of its own checks fails, so a failure does not leave it open.
 */
private fun FixtureApi.required(): Set<WeeklyCrop> = case.optJSONArray("engineRequired")?.let { list ->
    (0 until list.length()).map {
        when (val kind = list.getString(it)) {
            "ap" -> if (case.optString("view") == "vault") WeeklyCrop.VaultAp else WeeklyCrop.PanelAp
            "name" -> WeeklyCrop.Name
            "spot" -> WeeklyCrop.Spot
            else -> error("unknown engineRequired kind $kind")
        }
    }.toSet()
}.orEmpty()

private fun FixtureApi.finishEngine(engineCase: WeeklyEngineCase, expectedAp: Int?, accepted: Set<WeeklyCrop>, report: JSONObject): JSONObject {
    val problems = engineCase.finish(expectedAp, accepted, required(), report)
    check(problems.isEmpty()) { "weeklyRoute engine: ${problems.joinToString()} | $report" }
    return report
}

/** Runs [pass] on the case's engine, closing the engine when [pass] throws ([WeeklyEngineCase.finish] closes it otherwise). */
private inline fun passOn(engineCase: WeeklyEngineCase, pass: (io.github.fate_grand_automata.scripts.modules.WeeklyEngine) -> Unit) {
    try {
        engineCase.engine?.let(pass)
    } catch (e: Throwable) {
        engineCase.close()
        throw e
    }
}

/** `anchoredPanel`: the engine-first panel must give the verdict the case expects; its AP is checked when it matches. */
internal fun FixtureApi.verifyWeeklyEngineAnchored(names: List<String>): JSONObject {
    val engineCase = WeeklyEngineCase(this)
    val report = JSONObject()
    val accepted = mutableSetOf<WeeklyCrop>()
    val expected = case.getJSONObject("expected")
    val expectMatch = expected.optBoolean("match", false)
    passOn(engineCase) { engine ->
        useSameSnapIn {
            val reader = QuestPanelReader(this, QuestPanelLocations(locations), ocr, engine = engine)
            val anchor = checkNotNull(reader.anchors().getOrNull(case.optInt("anchorIndex", 0))) { "engine pass found no anchor" }
            val panel = reader.readAnchored(prefs.gameServer, anchor, names)
            if (panel.nameText != null && panel.rawNames.size == 1) accepted += WeeklyCrop.Name
            val verdict = QuestPanelMatch.strictVerdict(panel, case.getInt("targetAp"), case.getString("targetName"), prefs.gameServer)
            report.put("ap", panel.ap ?: "unread").put("name", panel.nameText ?: "unread")
                .put("answeredBy", JSONObject().put("name", if (WeeklyCrop.Name in accepted) "engine" else "kotlin"))
            if (expected.has("match")) check((verdict == PanelVerdict.Match) == expectMatch) { "engine-first verdict $verdict | $report" }
        }
    }
    return finishEngine(engineCase, if (expectMatch) case.getInt("targetAp") else null, accepted, report)
}

/** `spotPanel`: the engine-first read of every panel must give the `match`/`by` the case expects. */
internal fun FixtureApi.verifyWeeklyEngineSpot(names: List<String>, warSpots: List<String>, spotQuests: List<String>): JSONObject {
    val engineCase = WeeklyEngineCase(this)
    val report = JSONObject()
    val accepted = mutableSetOf<WeeklyCrop>()
    val expected = case.getJSONObject("expected")
    passOn(engineCase) { engine ->
        useSameSnapIn {
            val reader = QuestPanelReader(this, QuestPanelLocations(locations), ocr, engine = engine)
            val spot = reader.readSpot(prefs.gameServer, warSpots)
            if (spot.text != null && spot.raw.size == 1) accepted += WeeklyCrop.Spot
            report.put("answeredBy", JSONObject().put("spot", if (WeeklyCrop.Spot in accepted) "engine" else "kotlin"))
            if (case.has("ribbon")) {
                val ribbon = QuestPanelMatch.normalizedSpot(case.getString("ribbon"))
                check(spot.text == null || spot.text == ribbon) { "engine-first spot ${spot.text}, the ribbon shows $ribbon | ${spot.raw}" }
            }
            val only = if (case.has("anchorIndex")) case.getInt("anchorIndex") else null
            var by: String? = null
            val panels = JSONArray()
            for ((index, anchor) in reader.anchors().withIndex()) {
                if (only != null && index != only) continue
                var panel = reader.readAnchored(prefs.gameServer, anchor, names, spot, spotQuests)
                if (case.optBoolean("forceNullName")) panel = panel.copy(nameText = null)
                if (panel.nameText != null && panel.rawNames.size == 1) accepted += WeeklyCrop.Name
                val found = QuestPanelMatch.matchBy(panel, case.getString("targetName"), case.getString("targetSpot"), case.getInt("freeQuests"))
                if (found != null && by == null) by = found
                if (found != null && case.has("targetAp") && panel.ap != null) {
                    check(panel.ap == case.getInt("targetAp")) { "engine-first AP ${panel.ap} of the matched panel, expected ${case.getInt("targetAp")}" }
                }
                panels.put(JSONObject().put("name", panel.nameText ?: "unread").put("spot", panel.spotText ?: "unread")
                    .put("ap", panel.ap ?: "unread").put("by", found ?: "mismatch"))
            }
            report.put("panels", panels).put("spot", spot.text ?: "unread")
            // A case that needed the name-band template cannot be compared on the OCR verdict alone.
            if (!case.has("questId")) {
                if (expected.has("match")) check((by != null) == expected.getBoolean("match")) { "engine-first match ${by != null} | $report" }
                if (expected.has("by") && by != null) check(by == expected.getString("by")) { "engine-first by $by | $report" }
            }
        }
    }
    return finishEngine(engineCase, null, accepted, report)
}

/** `vault`: the engine-first vault read must accept the same panel; its AP is checked when the case knows it. */
internal fun FixtureApi.verifyWeeklyEngineVault(loc: WeeklyRouteLocations): JSONObject {
    val engineCase = WeeklyEngineCase(this)
    val report = JSONObject()
    passOn(engineCase) { engine ->
        val panels = WeeklyVaultReader(this, loc, ocr, engine = engine).read()
        report.put("aps", JSONArray(panels.map { it.ap ?: JSONObject.NULL }))
        if (case.has("accepted")) check(panels.any { it.accepted } == case.getBoolean("accepted")) { "engine-first vault $report" }
        if (case.has("expectedAp")) {
            check(panels.first { it.accepted }.ap == case.getInt("expectedAp")) { "engine-first vault AP | $report" }
        }
    }
    return finishEngine(engineCase, null, emptySet(), report)
}
