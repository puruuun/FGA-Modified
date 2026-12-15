package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.models.CommandCard
import io.github.fate_grand_automata.scripts.modules.FaceCardGrouping
import org.json.JSONObject

internal fun FixtureApi.verifySupportTag(): JSONObject = useSameSnapIn {
    val cardName = case.getString("card")
    val card = when (cardName) {
        "A" -> CommandCard.Face.A
        "B" -> CommandCard.Face.B
        "C" -> CommandCard.Face.C
        "D" -> CommandCard.Face.D
        "E" -> CommandCard.Face.E
        else -> error("Unknown card: $cardName")
    }
    val region = locations.attack.supportCheckRegion(card)
    val score = region.find(images[Images.Support], FaceCardGrouping.LOG_SCORE_FLOOR)?.score ?: 0.0
    val found = score >= FaceCardGrouping.SUPPORT_TAG_SIMILARITY
    val minScore = case.getDouble("minScore")
    val maxScore = case.getDouble("maxScore").let { if (it == 1.0) 1.01 else it }
    check(found == case.getBoolean("found")) { "SupportTag $cardName found=$found score=$score" }
    check(score >= minScore && score <= maxScore) { "SupportTag $cardName score=$score" }
    JSONObject()
        .put("found", found)
        .put("score", score)
        .put("region", region.toString())
}
