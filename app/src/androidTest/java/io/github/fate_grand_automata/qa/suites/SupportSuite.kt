package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.qa.properties
import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.enums.BondCEEffectEnum
import io.github.fate_grand_automata.scripts.prefs.ISupportPreferences
import io.github.fate_grand_automata.scripts.supportSelection.AppendSkillSelection
import io.github.fate_grand_automata.scripts.supportSelection.CESelection
import io.github.fate_grand_automata.scripts.supportSelection.EngineSupportScoreReader
import io.github.fate_grand_automata.scripts.supportSelection.FriendSelection
import io.github.fate_grand_automata.scripts.supportSelection.NoSupportScoreEngine
import io.github.fate_grand_automata.scripts.supportSelection.NoblePhantasmSelection
import io.github.fate_grand_automata.scripts.supportSelection.PreferredSupportSelection
import io.github.fate_grand_automata.scripts.supportSelection.ServantSelection
import io.github.fate_grand_automata.scripts.supportSelection.SupportBounds
import io.github.fate_grand_automata.scripts.supportSelection.SupportBoundsFinder
import io.github.fate_grand_automata.scripts.supportSelection.SupportFriendChecker
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelReader
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpSelection
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreDisplay
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreSelection
import io.github.fate_grand_automata.scripts.supportSelection.SupportScores
import io.github.fate_grand_automata.scripts.supportSelection.SupportSelectionGrandChecker
import io.github.fate_grand_automata.scripts.supportSelection.SupportSelectionStarChecker
import io.github.fate_grand_automata.scripts.supportSelection.SupportSkillDisplay
import io.github.fate_grand_automata.scripts.supportSelection.SupportSkillLevelReader
import io.github.lib_automata.Location
import io.github.lib_automata.Match
import io.github.lib_automata.Pattern
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

private fun supportPrefs(minimum: Int = 2) = properties<ISupportPreferences> {
    when (it) {
        "getMinimumNpLevel" -> minimum
        "getNpLevelCheck", "getAppendSkillCheck" -> true
        "getAppendSkillsMax" -> listOf(false, true, false, false, false)
        "getPreferredServants" -> listOf("device-test")
        "getBondCEEffect" -> BondCEEffectEnum.Ignore
        "getRequiredCE" -> ""
        else -> false
    }
}

// #811
internal fun FixtureApi.verifySupport(): JSONObject {
    if (case.optString("view") == "CESelection") return verifySupportCe()
    return SupportEngineCase(this).use { engines ->
        val problems = engines.providerProblems()
        check(problems.isEmpty()) { problems.joinToString() }
        verifySupportRows(engines)
    }
}

private fun FixtureApi.verifySupportRows(engines: SupportEngineCase): JSONObject {
    val result = JSONObject()
    val display = SupportSkillDisplay(this)
    val full = !isCrop
    var view = SupportSkillDisplay.View.Normal
    if (full) {
        if (live) display.ensureNormal()
        view = display.read()
        result.put("view", view.name)
        if (case.has("view")) check(view.name == case.getString("view")) { "View $view != ${case.getString("view")}" }
    }
    val bounds = if (full) useSameSnapIn { SupportBoundsFinder(this).all() } else emptyList()
    if (full) result.put("bounds", JSONArray(bounds.map { it.region.y / 2.0 }))
    if (case.has("appendEmptyList")) result.put("emptyList", verifyAppendEmptyList(bounds))
    val expected = case.getJSONArray("rows")
    val rows = JSONArray()
    val scoreEvidence = JSONArray()
    val scoreDiagnostics = object : io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics {
        override val enabled = case.optBoolean("scoreDiagnostics")
        override val runId = "device-qa"
        override fun record(reader: String, stem: String, images: Map<String, Pattern>, json: String) {
            scoreEvidence.put(JSONObject(json))
        }
    }
    val np = engines.npLevel?.let { SupportNpLevelReader(this, engine = it) }
    val score = engines.score?.let { EngineSupportScoreReader(this, it, scoreDiagnostics) }
    val scoreUnrecorded = engines.score?.let { EngineSupportScoreReader(this, it) }
    val skills = SupportSkillLevelReader(this)
    var engineReadsLeftOut = false
    var engineReadsMade = false
    for (i in 0 until expected.length()) {
        val row = expected.getJSONObject(i)
        val y = if (full) row.getInt("y") else row.getInt("rowY720")
        val bound = if (full) {
            checkNotNull(bounds.minByOrNull { abs(it.region.y / 2 - y) }).also {
                check(abs(it.region.y / 2 - y) <= 2) { "Missing row $y: $bounds" }
            }
        } else {
            SupportBounds(locations.support.defaultBounds.copy(y = y * 2))
        }
        val readsNp = full || row.has("np")
        val readsScore =
            full || row.optBoolean("readScore") || row.has("class") || row.has("grand") || row.has("policy")
        if ((readsNp && np == null) || (readsScore && score == null)) engineReadsLeftOut = true
        if ((readsNp && np != null) || (readsScore && score != null)) engineReadsMade = true
        val values = JSONObject()
        var scoreReads: List<SupportScores>? = null
        useSameSnapIn {
            if (readsNp && np != null) {
                val read = np.readLevel(bound)
                values.put("np", read.level ?: JSONObject.NULL).put(
                    "npUnknownReason",
                    read.unknownReason ?: JSONObject.NULL,
                )
            }
            if (readsScore && score != null && scoreUnrecorded != null) {
                scoreReads =
                    listOf(
                        scoreUnrecorded.read(bound, true, false),
                        scoreUnrecorded.read(bound, false, true),
                        score.read(bound, true, true),
                    )
            }
            val k = if (full ||
                row.has("skills")
            ) {
                skills.read(bound, view == SupportSkillDisplay.View.Append)
            } else {
                emptyList()
            }
            values.put("skills", JSONArray(k))
        }
        rows.put(values)
        if (row.has(
                "skills",
            )
        ) {
            check(values.getJSONArray("skills").toString() == row.getJSONArray("skills").toString()) {
                "Skills at $y: $values != $row"
            }
        }
        if (readsNp && np != null) {
            if (row.has("np")) {
                check(values.get("np").toString() == row.get("np").toString()) {
                    "np at $y: $values != $row"
                }
            }
            val npChecks = JSONArray()
            if (row.has("np") && !row.isNull("np")) {
                for (minimum in 1..5) {
                    val pass = useSameSnapIn { SupportNpSelection(this, supportPrefs(minimum), np).check(bound) }
                    check(pass == (row.getInt("np") >= minimum)) { "NP minimum $minimum at $y" }
                    npChecks.put(pass)
                }
            }
            values.put("npMinimumChecks", npChecks)
        }
        scoreReads?.let { (classRead, grandRead, both) ->
            checkEngineScores(row, y, values, classRead, grandRead, both)
        }
        if (live && case.optBoolean("appendCycle")) {
            val pass = AppendSkillSelection(this, supportPrefs(), display, skills).check(bound)
            values.put("appendSlot2", pass).put("restoredView", display.read().name)
            if (row.has("appendSlot2")) check(pass == row.getBoolean("appendSlot2"))
            check(display.read() == SupportSkillDisplay.View.Normal) { "Normal display was not restored" }
        }
        val items = row.optJSONArray("matches") ?: JSONArray()
        val checks = JSONArray()
        val star = SupportSelectionStarChecker(this)
        val grand = SupportSelectionGrandChecker(this)
        for (j in 0 until items.length()) {
            val item = items.getJSONObject(j)
            val name = item.getString("name")
            val pass = useSameSnapIn {
                if (item.getString("kind") ==
                    "Servant"
                ) {
                    ServantSelection(this, supportPrefs(), star, skills).check(listOf(name), bound)
                } else {
                    CESelection(this, supportPrefs(), star, grand).check(listOf(name), bound)
                }
            }
            checks.put(JSONObject().put("name", name).put("kind", item.getString("kind")).put("matched", pass))
            check(pass == item.getBoolean("expected")) { "Imported image mismatch at $y: $item -> $pass" }
        }
        values.put("importMatches", checks)
    }
    if (scoreDiagnostics.enabled) result.put("scoreDiagnostics", scoreEvidence)
    val state = engines.state()
    result.put("engine", state)
    if (engineReadsMade) check(state == SupportEngineCase.LOADED) { "engine $state" }
    if (engineReadsLeftOut) result.put("skipped", SupportEngineCase.NOT_IN_BUILD)
    return result.put("rows", rows)
}

private fun checkEngineScores(
    row: JSONObject,
    y: Int,
    values: JSONObject,
    classRead: SupportScores,
    grandRead: SupportScores,
    both: SupportScores,
) {
    val protective = row.optJSONArray("protectiveUnknown")?.let { fields ->
        (0 until fields.length()).map { fields.getString(it) }.toSet()
    } ?: emptySet()
    require(protective.all { it == "class" || it == "grand" })
    values.put("class", classRead.classScore ?: JSONObject.NULL).put("grand", grandRead.grandScore ?: JSONObject.NULL)
        .put("display", both.display.name)
        .put(
            "scoreUnknownReasons",
            JSONArray(
                listOf(classRead, grandRead, both).map {
                    it.unknownReason
                        ?: JSONObject.NULL
                },
            ),
        )
    for ((key, actual) in listOf("class" to classRead.classScore, "grand" to grandRead.grandScore)) {
        if (!row.has(key)) continue
        val label = if (row.isNull(key)) null else row.getInt(key)
        check(actual == null || actual == label) {
            "$key at $y: the engine read $actual, the label is $label | $values"
        }
        val acted = (key == "class" && label == 62) || (key == "grand" && label == 16)
        if (acted &&
            key !in protective
        ) {
            check(actual == label) { "$key at $y: the engine did not read the labelled $label | $values" }
        }
    }
    if (row.has("display")) {
        val noValues = both.classScore == null && both.grandScore == null
        check(
            both.display.name == row.getString("display") || (noValues && both.display == SupportScoreDisplay.Unknown),
        ) {
            "display at $y: ${both.display} != ${row.getString("display")} | $values"
        }
    }
    val matched = mapOf(
        "classOnly" to SupportScoreSelection.matches(classRead, true, false),
        "grandOnly" to SupportScoreSelection.matches(grandRead, false, true),
        "bothScores" to SupportScoreSelection.matches(both, true, true),
    )
    for ((key, value) in matched) values.put(key, value)
    if (row.has("policy")) {
        val policy = row.getJSONObject("policy")
        for ((key, value) in matched) {
            val missedThroughProtective = when (key) {
                "classOnly" -> "class" in protective && classRead.classScore == null
                "grandOnly" -> "grand" in protective && grandRead.grandScore == null
                else -> protective.isNotEmpty() && both.classScore == null && both.grandScore == null
            }
            val expected = policy.getBoolean(key)
            check(value == expected || (expected && !value && missedThroughProtective)) {
                "$key at $y: $values != $policy"
            }
        }
    }
}

private fun FixtureApi.verifySupportCe(): JSONObject {
    check(!live && !isCrop) { "CE selection QA requires a saved full frame" }
    val ces = case.getJSONArray("builtInCes").let { list -> (0 until list.length()).map { list.getString(it) } }
    val bounds = useSameSnapIn { SupportBoundsFinder(this).all() }
    val rows = JSONArray()
    val expected = case.getJSONArray("rows")
    for (i in 0 until expected.length()) {
        val row = expected.getJSONObject(i)
        val y = row.getInt("y")
        val bound = if (row.optBoolean("partial")) {
            SupportBounds(locations.support.defaultBounds.copy(y = y * 2))
        } else {
            checkNotNull(bounds.minByOrNull { abs(it.region.y / 2 - y) }).also {
                check(abs(it.region.y / 2 - y) <= 2) { "Missing CE row $y: $bounds" }
            }
        }
        val star = SupportSelectionStarChecker(this)
        val grand = SupportSelectionGrandChecker(this)
        val search = bound.region.clip(locations.support.grandCeListRegion)
        val isGrand = useSameSnapIn {
            grand.isGrandPresent(locations.support.grandCeLabelRegion.copy(y = search.y + 40))
        }
        check(isGrand) { "Expected Grand row at $y" }
        val checks = JSONArray()
        val effects = row.getJSONObject("effects")
        for (effect in BondCEEffectEnum.entries) {
            if (!effects.has(effect.name)) continue
            val prefs = properties<ISupportPreferences> {
                when (it) {
                    "getMlb" -> case.getBoolean("mlb")
                    "getRequireBothNormalAndRewardMatch" -> case.getBoolean("bothSlots")
                    "getGrandServant" -> true
                    "getBondCEEffect" -> effect
                    "getRequiredCE" -> ""
                    else -> error("Unexpected CE preference $it")
                }
            }
            val before = supportCeLogs.size
            val matched = useSameSnapIn { CESelection(this, prefs, star, grand).check(ces, bound) }
            check(supportCeLogs.size == before + 1) { "Expected one Grand CE diagnostic per check" }
            val evidence = supportCeLogs.last()
            fun match(value: Match?) = value?.let {
                JSONObject().put("score", it.score).put("region", it.region.toString())
            } ?: JSONObject.NULL
            checks.put(
                JSONObject().put("effect", effect.name).put("matched", matched)
                    .put("bondNP", match(evidence.np)).put("bondDefault", match(evidence.default))
                    .put("log", evidence.message),
            )
            check(matched == effects.getBoolean(effect.name)) { "CE $effect at $y: ${evidence.message}" }
            check(evidence.matched == matched)
            val expectedBond = row.getString("bondIcon")
            check((evidence.np?.score ?: -1.0) >= CESelection.BOND_EFFECT_SIMILARITY == (expectedBond == "NP"))
            check(
                (evidence.default?.score ?: -1.0) >= CESelection.BOND_EFFECT_SIMILARITY == (expectedBond == "Default"),
            )
        }
        rows.put(JSONObject().put("y", y).put("grand", isGrand).put("checks", checks))
    }
    return JSONObject().put("view", "CESelection").put("rows", rows)
}

// #818
private fun FixtureApi.verifyAppendEmptyList(bounds: List<SupportBounds>): JSONObject {
    check(!live && !isCrop) { "Empty list QA requires a saved full frame" }
    check(bounds.isEmpty()) { "Expected no card, found $bounds" }
    val taps = mutableListOf<Location>()
    val delegate: IFgoAutomataApi = this
    val recorder = object : IFgoAutomataApi by delegate {
        override fun Location.click(times: Int) {
            taps += this
        }
    }
    val skills = SupportSkillLevelReader(recorder)
    val star = SupportSelectionStarChecker(recorder)
    val grand = SupportSelectionGrandChecker(recorder)
    val base = supportPrefs()
    val prefs = properties<ISupportPreferences> {
        if (it in listOf("getPreferredCEs", "getFriendNames", "getPreferredNoblePhantasms")) {
            emptyList<String>()
        } else {
            ISupportPreferences::class.java.getMethod(it).invoke(base)
        }
    }
    val display = SupportSkillDisplay(recorder)
    val appendSelection = AppendSkillSelection(recorder, prefs, display, skills)
    check(appendSelection.enabled) { "The append check must be on for this case" }
    val selection = PreferredSupportSelection(
        prefs, recorder, SupportBoundsFinder(recorder),
        SupportFriendChecker(
            recorder,
        ),
        grand, ServantSelection(recorder, prefs, star, skills), CESelection(recorder, prefs, star, grand),
        FriendSelection(
            recorder,
        ),
        appendSelection,
        SupportScoreSelection(
            recorder,
            prefs,
            EngineSupportScoreReader(recorder, NoSupportScoreEngine),
        ),
        SupportNpSelection(recorder, prefs, SupportNpLevelReader(recorder)), NoblePhantasmSelection(recorder), display,
    )
    val actual = selection.select()
    check(taps.isEmpty()) { "Taps on an empty list: $taps" }
    val expected = case.getString("appendEmptyList")
    check(actual::class.simpleName == expected) { "Empty list result $actual != $expected" }
    return JSONObject().put("result", actual::class.simpleName).put("taps", taps.size)
}
