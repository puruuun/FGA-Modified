package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.entrypoints.isBond10RewardScreen
import io.github.fate_grand_automata.scripts.entrypoints.isCeDetailsScreen
import io.github.fate_grand_automata.scripts.modules.CommandCodeReward
import org.json.JSONObject

internal fun FixtureApi.verifyCommandCode(): JSONObject = useSameSnapIn {
    check(!case.optBoolean("live")) { "Command code QA requires an offline fixture" }
    val expected = case.getJSONObject("expected")
    val commandCode = CommandCodeReward(this).isRewardScreen()
    val bond10 = isBond10RewardScreen()
    val ceDetails = isCeDetailsScreen()
    val score = locations.resultCommandCodeRegion.find(images[Images.CommandCodeLabel], similarity = 0.01)?.score ?: 0.0
    check(commandCode == expected.getBoolean("commandCode")) { "commandCode=$commandCode (score=$score)" }
    check(bond10 == expected.getBoolean("bond10")) { "bond10=$bond10" }
    check(ceDetails == expected.getBoolean("ceDetails")) { "ceDetails=$ceDetails" }
    JSONObject().put("commandCode", commandCode).put("bond10", bond10).put("ceDetails", ceDetails).put("score", score)
}
