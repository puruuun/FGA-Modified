package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.locations.QuestPanelLocations
import io.github.fate_grand_automata.scripts.locations.WeeklyRouteLocations
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyField
import io.github.fate_grand_automata.scripts.modules.PanelVerdict
import io.github.fate_grand_automata.scripts.modules.QuestPanelMatch
import io.github.fate_grand_automata.scripts.modules.QuestPanelReader
import io.github.fate_grand_automata.scripts.modules.VaultPanel
import io.github.fate_grand_automata.scripts.modules.WeeklyCrop
import io.github.fate_grand_automata.scripts.modules.WeeklyVaultReader
import org.json.JSONArray
import org.json.JSONObject

/**
 * The `weeklyRoute` views that read a frame (issue #811 step 3d): the production readers on the engine the providers
 * give ([WeeklyEngineCase]), the only reader of these crops. Without the engine in the build the case is skipped
 * ([WeeklyEngineCase.NOT_IN_BUILD]). An engine-accepted name or spot is the reader's `nameText` or `spotText`, which
 * is how `answeredBy` is told.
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

/** `anchoredPanel`: the panel's reads and verdict go into [actual]; its AP is checked against `targetAp` when the case matches. */
internal fun FixtureApi.verifyWeeklyEngineAnchored(names: List<String>, actual: JSONObject) {
    val engineCase = WeeklyEngineCase(this)
    try {
        val report = JSONObject()
        val answered = mutableListOf<Boolean>()
        val expected = case.getJSONObject("expected")
        val expectMatch = expected.optBoolean("match", false)
        val expectedAp = if (expectMatch) case.getInt("targetAp") else null
        val engine = engineCase.engine
        if (engine == null) {
            actual.put("skipped", WeeklyEngineCase.NOT_IN_BUILD)
            return
        }
        useSameSnapIn {
            val reader = QuestPanelReader(this, QuestPanelLocations(locations), engine = engine)
            val anchor = reader.anchors().getOrNull(case.optInt("anchorIndex", 0))
            actual.put("found", anchor != null)
            if (anchor != null) {
                val from = engineCase.reads.size
                val panel = reader.readAnchored(prefs.gameServer, anchor, names)
                tie(engineCase, from, panel.nameText != null, answered)
                val verdict = QuestPanelMatch.strictVerdict(panel, case.getInt("targetAp"), case.getString("targetName"), prefs.gameServer)
                actual.put("match", verdict == PanelVerdict.Match).put("ap", panel.ap ?: "unread")
                    .put("name", panel.nameText ?: "unread").put("anchorX", anchor.mark.x / 2).put("anchorY", anchor.mark.y / 2)
                report.put("ap", panel.ap ?: "unread").put("name", panel.nameText ?: "unread")
                    .put("answeredBy", JSONObject().put("name", if (panel.nameText != null) "engine" else "none"))
            }
        }
        actual.put("engineCase", finishEngine(engineCase, expectedAp, answered, report))
    } finally {
        engineCase.close()
    }
}

/**
 * `spotPanel`: the production read of every panel (and of the spot ribbon) goes into [actual] as `match`, `by`,
 * `found` and `panels`; the case's `expected` is checked against it by the caller. Each panel reports who answered
 * its name.
 */
internal fun FixtureApi.verifyWeeklyEngineSpot(names: List<String>, warSpots: List<String>, spotQuests: List<String>, actual: JSONObject) {
    val engineCase = WeeklyEngineCase(this)
    try {
        val report = JSONObject()
        val answered = mutableListOf<Boolean>()
        val targetName = case.getString("targetName")
        val targetSpot = case.getString("targetSpot")
        val freeQuests = case.getInt("freeQuests")
        val targetAp = if (case.has("targetAp")) case.getInt("targetAp") else null
        val engine = engineCase.engine
        if (engine == null) {
            actual.put("skipped", WeeklyEngineCase.NOT_IN_BUILD)
            return
        }
        useSameSnapIn {
            val reader = QuestPanelReader(this, QuestPanelLocations(locations), engine = engine)
            val spotFrom = engineCase.reads.size
            val spot = reader.readSpot(prefs.gameServer, warSpots)
            val spotByEngine = spot.text != null
            tie(engineCase, spotFrom, spotByEngine, answered)
            report.put("answeredBy", JSONObject().put("spot", if (spotByEngine) "engine" else "none"))
            if (case.has("ribbon")) {
                val ribbon = QuestPanelMatch.normalizedSpot(case.getString("ribbon"))
                check(spot.text == null || spot.text == ribbon) { "engine spot ${spot.text}, the ribbon shows $ribbon | ${spot.raw}" }
            }
            val only = if (case.has("anchorIndex")) case.getInt("anchorIndex") else null
            var by: String? = null
            val panels = JSONArray()
            for ((index, anchor) in reader.anchors().withIndex()) {
                if (only != null && index != only) continue
                val from = engineCase.reads.size
                var panel = reader.readAnchored(prefs.gameServer, anchor, names, spot, spotQuests)
                val nameByEngine = panel.nameText != null
                tie(engineCase, from, nameByEngine, answered)
                if (case.optBoolean("forceNullName")) panel = panel.copy(nameText = null)
                val found = QuestPanelMatch.matchBy(panel, targetName, targetSpot, freeQuests)
                if (found != null && by == null) by = found
                if (found != null && targetAp != null && panel.ap != null) {
                    check(panel.ap == targetAp) { "AP ${panel.ap} of the matched panel, expected $targetAp" }
                }
                panels.put(JSONObject().put("name", panel.nameText ?: "unread").put("spot", panel.spotText ?: "unread")
                    .put("ap", panel.ap ?: "unread").put("by", found ?: "mismatch")
                    .put("nameAnsweredBy", if (nameByEngine) "engine" else "none"))
            }
            report.put("panels", panels).put("spot", spot.text ?: "unread")
            actual.put("match", by != null).put("by", by ?: "mismatch").put("found", panels.length() > 0).put("panels", panels)
        }
        actual.put("engineCase", finishEngine(engineCase, null, answered, report))
    } finally {
        engineCase.close()
    }
}

/**
 * `engineText`: one name or ribbon crop, as the reader sends it to the engine (the ink crop), through the engine and the
 * catalogue rule of [QuestPanelReader]. `crop` is `name` (catalogue: the `names:` import of the server) or `spot`
 * (catalogue: the case's `spotNames`, the quest's chapter). The accepted entry goes into [actual] as `entry` (`none`
 * for a refusal). The crop holds a quest name or a spot name only, never account data (issue #836).
 */
internal fun FixtureApi.verifyWeeklyEngineText(actual: JSONObject) {
    val engineCase = WeeklyEngineCase(this)
    try {
        val engine = engineCase.engine
        if (engine == null) {
            actual.put("skipped", WeeklyEngineCase.NOT_IN_BUILD)
            return
        }
        val kr = case.optString("server") == "Kr"
        val isName = case.getString("crop") == "name"
        val kind = if (isName) (if (kr) WeeklyCrop.KrName else WeeklyCrop.Name) else (if (kr) WeeklyCrop.KrSpot else WeeklyCrop.Spot)
        val catalogue = if (isName) {
            val lexicon = JSONArray(fixtureText(imports.getJSONArray("names:${if (kr) "KR" else "JP"}").getString(0)))
            (0 until lexicon.length()).map { lexicon.getString(it) }
        } else case.getJSONArray("spotNames").let { list -> (0 until list.length()).map { list.getString(it) } }
        val variants = if (kr) QuestPanelMatch.KR_ENGINE_VARIANTS else QuestPanelMatch.ENGINE_VARIANTS
        val normalize: (String) -> String = if (isName) QuestPanelMatch::normalizedName else QuestPanelMatch::normalizedSpot
        val read = fixturePattern(case.getString("file")).use { engine.readWeekly(it, kind) }
        val text = read.takeIf { it.field == EngineWeeklyField.Text }
        val match = text?.let {
            QuestPanelMatch.engineCatalogueMatch(it.text, it.confidence, it.charConfidences, it.charCandidates, catalogue, normalize, variants)
        }
        actual.put("entry", match?.entry ?: "none").put("rule", match?.rule?.label ?: "none").put("text", text?.text ?: "none")
        actual.put("engineCase", finishEngine(engineCase, null, listOf(match != null), JSONObject()))
    } finally {
        engineCase.close()
    }
}

/**
 * `vault`: the production vault read on the engine; its panels (null without the engine in the build) and a report.
 * Each panel's AP read is tied to its panel (the reader reads them in panel order), so `engineRequired` `ap` needs the
 * accepted panel's own AP from the engine, not any panel's. A case's `vaultNames` are the names its panels show, in
 * order; the engine's text must equal each one in letters and digits (the ribbon's brackets and dots are not letters).
 */
internal fun FixtureApi.verifyWeeklyEngineVault(loc: WeeklyRouteLocations): Pair<JSONObject, List<VaultPanel>?> {
    val engineCase = WeeklyEngineCase(this)
    try {
        val report = JSONObject()
        val answered = mutableListOf<Boolean>()
        var acceptedIndex: Int? = null
        val engine = engineCase.engine ?: return report to null
        val panels = WeeklyVaultReader(this, loc, engineCase.exitManager, engine = engine).read()
        // The vault reader reads every panel's name and AP; a read is answered when the engine gave a value.
        for ((kind, read) in engineCase.reads) {
            answered += if (kind == WeeklyCrop.VaultAp) read.apOrNull != null
                else read.field == io.github.fate_grand_automata.scripts.modules.EngineWeeklyField.Text && read.text.isNotBlank()
        }
        val apReads = engineCase.reads.filter { it.first == WeeklyCrop.VaultAp }
        check(apReads.size == panels.size) { "${apReads.size} engine AP reads for ${panels.size} vault panels" }
        report.put("aps", JSONArray(panels.map { it.ap ?: JSONObject.NULL }))
            .put("names", JSONArray(panels.map { it.name ?: JSONObject.NULL }))
        for ((index, panel) in panels.withIndex()) {
            val engineAp = apReads[index].second.apOrNull ?: continue
            check(panel.ap == engineAp) { "vault panel $index has AP ${panel.ap} but the engine read $engineAp | $report" }
        }
        case.optJSONArray("vaultNames")?.let { expectedNames ->
            fun letters(s: String?) = s.orEmpty().filter { it.isLetterOrDigit() }
            val read = panels.map { letters(it.name) }
            val want = (0 until expectedNames.length()).map { letters(expectedNames.getString(it)) }
            check(read == want) { "vault names $read, expected $want | $report" }
        }
        if (case.has("accepted")) check(panels.any { it.accepted } == case.getBoolean("accepted")) { "vault $report" }
        acceptedIndex = panels.indexOfFirst { it.accepted }.takeIf { it >= 0 }
        if (case.has("expectedAp")) {
            val index = checkNotNull(acceptedIndex) { "no accepted vault panel | $report" }
            check(panels[index].ap == case.getInt("expectedAp")) { "vault AP | $report" }
        }
        val apIndexes = engineCase.reads.withIndex().filter { it.value.first == WeeklyCrop.VaultAp }
        finishEngine(engineCase, null, answered, report) { kind ->
            kind == WeeklyCrop.VaultAp && acceptedIndex?.let { apIndexes.getOrNull(it)?.value?.second?.apOrNull } != null
        }
        return report to panels
    } finally {
        engineCase.close()
    }
}
