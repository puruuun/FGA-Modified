package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.locations.QuestPanelLocations
import io.github.fate_grand_automata.scripts.modules.QuestPanelReader
import org.json.JSONObject

/**
 * Offline fixtures of the 0009 quest panel (owner captures, JP and KR). A case without a `view` checks the Free Quest
 * emblem only, which is a template match; the panel's reads are the `anchoredPanel` and `spotPanel` views, on the
 * engine. `verdict` is `NotFree` when the emblem is absent.
 */
internal fun FixtureApi.verifyWeeklyRoute(): JSONObject {
    check(!live) { "weekly route QA must never operate a live game" }
    if (case.optString("view") == "vault") return verifyWeeklyVault()
    if (case.has("view")) return verifyWeeklyNavigation()
    val reader = QuestPanelReader(this, QuestPanelLocations(locations))
    val free = useSameSnapIn { reader.isFree() }
    val actual = JSONObject().put("free", free).put("verdict", if (free) "Free" else "NotFree")
    val expected = case.getJSONObject("expected")
    for (key in expected.keys()) check(actual.get(key).toString() == expected.get(key).toString()) { "weeklyRoute $key: $actual != $expected" }
    return actual
}
