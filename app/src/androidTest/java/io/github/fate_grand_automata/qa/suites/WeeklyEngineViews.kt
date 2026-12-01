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
 * `engineRequired` lists crop kinds (`ap`, `name`, `spot`; on a KR case `name` and `spot` are the Korean
 * recogniser's [WeeklyCrop.KrName] and [WeeklyCrop.KrSpot]) the engine must answer itself on an engine build. A
 * `spotPanel` case's `ribbon` is the spot name its ribbon shows: the engine-first spot read must be that or nothing.
 * Every pass closes its engine in a `finally` around the whole case, so a failure anywhere does not leave it loaded.
 */
private fun FixtureApi.required(): Set<WeeklyCrop> = case.optJSONArray("engineRequired")?.let { list ->
    (0 until list.length()).map {
        when (val kind = list.getString(it)) {
            "ap" -> if (case.optString("view") == "vault") WeeklyCrop.VaultAp else WeeklyCrop.PanelAp
            // KR names and spots are read by the Korean recogniser (issue #795).
            "name" -> if (case.optString("server") == "Kr") WeeklyCrop.KrName else WeeklyCrop.Name
            "spot" -> if (case.optString("server") == "Kr") WeeklyCrop.KrSpot else WeeklyCrop.Spot
            else -> error("unknown engineRequired kind $kind")
        }
    }.toSet()
}.orEmpty()

private fun FixtureApi.finishEngine(engineCase: WeeklyEngineCase, expectedAp: Int?, answered: List<Boolean>, report: JSONObject,
                                    requiredMet: ((WeeklyCrop) -> Boolean)? = null): JSONObject {
    val problems = if (requiredMet == null) engineCase.finish(expectedAp, answered, required(), report)
        else engineCase.finish(expectedAp, answered, required(), report, requiredMet)
    check(problems.isEmpty()) { "weeklyRoute engine: ${problems.joinToString()} | $report" }
    return report
}

/**
 * Whether the reader used each engine answer from [from] on: an AP always, a name or spot text when [textAccepted]
 * (the reader's one reading came from the engine). Appended to [answered], read by read.
 */
private fun tie(engineCase: WeeklyEngineCase, from: Int, textAccepted: Boolean, answered: MutableList<Boolean>) {
    for (i in from until engineCase.reads.size) {
        val (kind, read) = engineCase.reads[i]
        answered += if (kind == WeeklyCrop.PanelAp || kind == WeeklyCrop.VaultAp) read.apOrNull != null else textAccepted
    }
}

/** `anchoredPanel`: the engine-first panel must give the verdict the case expects; its AP is checked when it matches. */
internal fun FixtureApi.verifyWeeklyEngineAnchored(names: List<String>): JSONObject {
    val engineCase = WeeklyEngineCase(this)
    try {
        val report = JSONObject()
        val answered = mutableListOf<Boolean>()
        val expected = case.getJSONObject("expected")
        val expectMatch = expected.optBoolean("match", false)
        val expectedAp = if (expectMatch) case.getInt("targetAp") else null
        engineCase.engine?.let { engine ->
            useSameSnapIn {
                val reader = QuestPanelReader(this, QuestPanelLocations(locations), ocr, engine = engine)
                val anchor = checkNotNull(reader.anchors().getOrNull(case.optInt("anchorIndex", 0))) { "engine pass found no anchor" }
                val from = engineCase.reads.size
                val panel = reader.readAnchored(prefs.gameServer, anchor, names)
                val nameByEngine = panel.nameText != null && panel.rawNames.size == 1
                tie(engineCase, from, nameByEngine, answered)
                val verdict = QuestPanelMatch.strictVerdict(panel, case.getInt("targetAp"), case.getString("targetName"), prefs.gameServer)
                report.put("ap", panel.ap ?: "unread").put("name", panel.nameText ?: "unread")
                    .put("answeredBy", JSONObject().put("name", if (nameByEngine) "engine" else "kotlin"))
                if (expected.has("match")) check((verdict == PanelVerdict.Match) == expectMatch) { "engine-first verdict $verdict | $report" }
            }
        }
        return finishEngine(engineCase, expectedAp, answered, report)
    } finally {
        engineCase.close()
    }
}

/**
 * `spotPanel`: the engine-first read of every panel must give the `match`/`by` the case expects. A case's `expected`
 * records what the Tesseract path does; where the engine reads a name Tesseract cannot (checked against the frame),
 * `engineExpected` says what the engine pass must give instead. Each panel reports who answered its name.
 */
internal fun FixtureApi.verifyWeeklyEngineSpot(names: List<String>, warSpots: List<String>, spotQuests: List<String>): JSONObject {
    val engineCase = WeeklyEngineCase(this)
    try {
        val report = JSONObject()
        val answered = mutableListOf<Boolean>()
        val expected = case.optJSONObject("engineExpected") ?: case.getJSONObject("expected")
        val targetName = case.getString("targetName")
        val targetSpot = case.getString("targetSpot")
        val freeQuests = case.getInt("freeQuests")
        val targetAp = if (case.has("targetAp")) case.getInt("targetAp") else null
        engineCase.engine?.let { engine ->
            useSameSnapIn {
                val reader = QuestPanelReader(this, QuestPanelLocations(locations), ocr, engine = engine)
                val spotFrom = engineCase.reads.size
                val spot = reader.readSpot(prefs.gameServer, warSpots)
                val spotByEngine = spot.text != null && spot.raw.size == 1
                tie(engineCase, spotFrom, spotByEngine, answered)
                report.put("answeredBy", JSONObject().put("spot", if (spotByEngine) "engine" else "kotlin"))
                if (case.has("ribbon")) {
                    val ribbon = QuestPanelMatch.normalizedSpot(case.getString("ribbon"))
                    check(spot.text == null || spot.text == ribbon) { "engine-first spot ${spot.text}, the ribbon shows $ribbon | ${spot.raw}" }
                }
                val only = if (case.has("anchorIndex")) case.getInt("anchorIndex") else null
                var by: String? = null
                val panels = JSONArray()
                for ((index, anchor) in reader.anchors().withIndex()) {
                    if (only != null && index != only) continue
                    val from = engineCase.reads.size
                    var panel = reader.readAnchored(prefs.gameServer, anchor, names, spot, spotQuests)
                    val nameByEngine = panel.nameText != null && panel.rawNames.size == 1
                    tie(engineCase, from, nameByEngine, answered)
                    if (case.optBoolean("forceNullName")) panel = panel.copy(nameText = null)
                    val found = QuestPanelMatch.matchBy(panel, targetName, targetSpot, freeQuests)
                    if (found != null && by == null) by = found
                    if (found != null && targetAp != null && panel.ap != null) {
                        check(panel.ap == targetAp) { "engine-first AP ${panel.ap} of the matched panel, expected $targetAp" }
                    }
                    panels.put(JSONObject().put("name", panel.nameText ?: "unread").put("spot", panel.spotText ?: "unread")
                        .put("ap", panel.ap ?: "unread").put("by", found ?: "mismatch")
                        .put("nameAnsweredBy", if (nameByEngine) "engine" else "kotlin"))
                }
                report.put("panels", panels).put("spot", spot.text ?: "unread")
                // A case that needed the name-band template cannot be compared on the OCR verdict alone.
                if (!case.has("questId")) {
                    if (expected.has("match")) check((by != null) == expected.getBoolean("match")) { "engine-first match ${by != null} | $report" }
                    if (expected.has("by") && by != null) check(by == expected.getString("by")) { "engine-first by $by | $report" }
                }
            }
        }
        return finishEngine(engineCase, null, answered, report)
    } finally {
        engineCase.close()
    }
}

/**
 * `vault`: the engine-first vault read must accept the same panel; its AP is checked when the case knows it. Each
 * panel's AP read is tied to its panel (the reader reads them in panel order), so `engineRequired` `ap` needs the
 * accepted panel's own AP from the engine, not any panel's.
 */
internal fun FixtureApi.verifyWeeklyEngineVault(loc: WeeklyRouteLocations): JSONObject {
    val engineCase = WeeklyEngineCase(this)
    try {
        val report = JSONObject()
        val answered = mutableListOf<Boolean>()
        var acceptedIndex: Int? = null
        engineCase.engine?.let { engine ->
            val panels = WeeklyVaultReader(this, loc, ocr, engine = engine).read()
            tie(engineCase, 0, false, answered)
            val apReads = engineCase.reads.filter { it.first == WeeklyCrop.VaultAp }
            check(apReads.size == panels.size) { "${apReads.size} engine AP reads for ${panels.size} vault panels" }
            report.put("aps", JSONArray(panels.map { it.ap ?: JSONObject.NULL }))
                .put("apAnsweredBy", JSONArray(apReads.map { if (it.second.apOrNull != null) "engine" else "kotlin" }))
            for ((index, panel) in panels.withIndex()) {
                val engineAp = apReads[index].second.apOrNull ?: continue
                check(panel.ap == engineAp) { "vault panel $index has AP ${panel.ap} but the engine read $engineAp | $report" }
            }
            if (case.has("accepted")) check(panels.any { it.accepted } == case.getBoolean("accepted")) { "engine-first vault $report" }
            acceptedIndex = panels.indexOfFirst { it.accepted }.takeIf { it >= 0 }
            if (case.has("expectedAp")) {
                val index = checkNotNull(acceptedIndex) { "no accepted vault panel | $report" }
                check(panels[index].ap == case.getInt("expectedAp")) { "engine-first vault AP | $report" }
            }
        }
        val apReads = engineCase.reads.withIndex().filter { it.value.first == WeeklyCrop.VaultAp }
        return finishEngine(engineCase, null, answered, report) { kind ->
            kind == WeeklyCrop.VaultAp && acceptedIndex?.let { apReads.getOrNull(it)?.value?.second?.apOrNull } != null
        }
    } finally {
        engineCase.close()
    }
}
