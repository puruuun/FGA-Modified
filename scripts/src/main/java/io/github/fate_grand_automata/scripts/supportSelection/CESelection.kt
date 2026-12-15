package io.github.fate_grand_automata.scripts.supportSelection

import io.github.fate_grand_automata.SupportImageKind
import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.ScriptLog
import io.github.fate_grand_automata.scripts.enums.BondCEEffectEnum
import io.github.fate_grand_automata.scripts.prefs.ISupportPreferences
import io.github.lib_automata.Match
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.dagger.ScriptScope
import java.util.Locale
import javax.inject.Inject

@ScriptScope
class CESelection @Inject constructor(
    api: IFgoAutomataApi,
    private val supportPrefs: ISupportPreferences,
    private val starChecker: SupportSelectionStarChecker,
    private val grandChecker: SupportSelectionGrandChecker,
) : IFgoAutomataApi by api {
    companion object {
        /*
         * Bond CE effect images are pretty small, so we need to lower the similarity threshold to
         * avoid false negatives when images are offset by half a pixel (upstream v3071).
         */
        const val BOND_EFFECT_SIMILARITY = 0.6
    }

    // These options are only shown in the UI while Grand Servant is enabled
    private val bondCEEffect
        get() = if (supportPrefs.grandServant) supportPrefs.bondCEEffect else BondCEEffectEnum.Ignore

    private val requireBothNormalAndRewardMatch
        get() = supportPrefs.grandServant && supportPrefs.requireBothNormalAndRewardMatch

    fun check(ces: List<String>, bounds: SupportBounds): Boolean {
        // TODO: Only check the lower part (excluding Servant)
        val searchRegion = bounds.region.clip(locations.support.listRegion)
        val grandSearchRegion = bounds.region.clip(locations.support.grandCeListRegion)

        if (ces.isEmpty()) {
            // servant must not have blank ce
            return !searchRegion.exists(images[Images.SupportBlankCE])
        }

        if (grandChecker.isGrand(bounds)) {
            val required = effectiveRequiredCE(ces)
            if (required != null) return checkGrandRequired(ces, required, searchRegion, grandSearchRegion)

            val matched = ces
                .flatMap { entry -> images.loadSupportPattern(SupportImageKind.CE, entry) }
                .mapNotNull {
                    grandSearchRegion.find(it)
                }
                .filter {
                    !supportPrefs.mlb || isGrandLimitBroken(it.region)
                }

            val grandCeRegion1 = locations.support.grandCeRegion1.copy(
                y =
                searchRegion.y + locations.support.grandCeRegion1.y,
            )
            val grandCeRegion3 = locations.support.grandCeRegion3.copy(
                y =
                searchRegion.y + locations.support.grandCeRegion3.y,
            )
            val bondRegion = locations.support.bondCeRegion.copy(y = searchRegion.y + locations.support.bondCeRegion.y)

            val normalMatch = matched.any { grandCeRegion1.contains(it.region) }
            val rewardMatch = matched.any { grandCeRegion3.contains(it.region) }

            val ceSlotMatch = if (requireBothNormalAndRewardMatch) {
                normalMatch && rewardMatch
            } else {
                normalMatch || rewardMatch
            }

            val bondEffectMatch = bondEffectMatches(bondRegion)

            val decision = ceSlotMatch && bondEffectMatch
            if (messages.supportCeDiagnosticsEnabled) {
                logGrandDecision(
                    ces,
                    grandSearchRegion,
                    grandCeRegion1,
                    grandCeRegion3,
                    bondRegion,
                    bondEffectMatch,
                    decision,
                )
            }
            return decision
        } else {
            val matched = ces
                .flatMap { entry -> images.loadSupportPattern(SupportImageKind.CE, entry) }
                .mapNotNull {
                    searchRegion.find(it)
                }
                .filter {
                    !supportPrefs.mlb || isLimitBroken(it.region)
                }
            return matched.isNotEmpty() &&
                !requireBothNormalAndRewardMatch &&
                bondCEEffect == BondCEEffectEnum.Ignore
        }
    }

    private fun bondEffectMatches(bondRegion: Region) = when (bondCEEffect) {
        BondCEEffectEnum.Default -> bondRegion.find(images[Images.BondCeEffectDefault], BOND_EFFECT_SIMILARITY) != null
        BondCEEffectEnum.NP -> bondRegion.find(images[Images.BondCeEffectNP], BOND_EFFECT_SIMILARITY) != null
        BondCEEffectEnum.Ignore -> true
    }

    private fun effectiveRequiredCE(ces: List<String>): String? {
        if (!requireBothNormalAndRewardMatch || ces.size < 2) return null
        return supportPrefs.requiredCE.takeIf { it.isNotBlank() }
    }

    private fun checkGrandRequired(
        ces: List<String>,
        required: String,
        searchRegion: Region,
        grandSearchRegion: Region,
    ): Boolean {
        val matched = ces
            .flatMap { entry -> images.loadSupportPattern(SupportImageKind.CE, entry).map { entry to it } }
            .mapNotNull { (entry, pattern) -> grandSearchRegion.find(pattern)?.let { entry to it } }
            .filter { (_, match) -> !supportPrefs.mlb || isGrandLimitBroken(match.region) }

        val grandCeRegion1 = locations.support.grandCeRegion1.copy(
            y =
            searchRegion.y + locations.support.grandCeRegion1.y,
        )
        val grandCeRegion3 = locations.support.grandCeRegion3.copy(
            y =
            searchRegion.y + locations.support.grandCeRegion3.y,
        )
        val bondRegion = locations.support.bondCeRegion.copy(y = searchRegion.y + locations.support.bondCeRegion.y)

        val normalEntries = matched.filter { grandCeRegion1.contains(it.second.region) }.map { it.first }.toSet()
        val rewardEntries = matched.filter { grandCeRegion3.contains(it.second.region) }.map { it.first }.toSet()

        val normalHolds = required in normalEntries && rewardEntries.any { it != required }
        val rewardHolds = required in rewardEntries && normalEntries.any { it != required }
        val ceSlotMatch = normalHolds || rewardHolds

        val bondEffectMatch = bondEffectMatches(bondRegion)

        val decision = ceSlotMatch && bondEffectMatch
        if (messages.supportCeDiagnosticsEnabled) {
            val slot = when {
                normalHolds -> "normal"
                rewardHolds -> "reward"
                required in normalEntries -> "normal"
                required in rewardEntries -> "reward"
                else -> "none"
            }
            logGrandDecision(
                ces,
                grandSearchRegion,
                grandCeRegion1,
                grandCeRegion3,
                bondRegion,
                bondEffectMatch,
                decision,
                "required=$required requiredSlot=$slot otherMatched=$ceSlotMatch",
            )
        }
        return decision
    }

    private fun isLimitBroken(craftEssence: Region): Boolean {
        val limitBreakRegion = locations.support.limitBreakRegion
            .copy(y = craftEssence.y)

        return starChecker.isStarPresent(limitBreakRegion)
    }

    private fun isGrandLimitBroken(craftEssence: Region): Boolean {
        val limitBreakRegion = locations.support.grandLimitBreakRegion
            .copy(y = craftEssence.y)

        return starChecker.isStarPresent(limitBreakRegion)
    }

    private fun logGrandDecision(
        ces: List<String>,
        search: Region,
        normal: Region,
        reward: Region,
        bond: Region,
        bondMatched: Boolean,
        decision: Boolean,
        required: String = "required=none requiredSlot=none otherMatched=false",
    ) {
        val (np, default) = bond.getPattern().use { crop ->
            bestMatch(bond, crop, images[Images.BondCeEffectNP]) to
                bestMatch(bond, crop, images[Images.BondCeEffectDefault])
        }
        val label = locations.support.grandCeLabelRegion.copy(y = search.y + 40)
        val patterns = ces.flatMap { name -> images.loadSupportPattern(SupportImageKind.CE, name).map { name to it } }
        fun slot(name: String, region: Region): String {
            val visible = search.clip(region)
            val best = patterns.mapNotNull { (entry, template) -> bestMatch(visible, template)?.let { entry to it } }
                .maxByOrNull { it.second.score }
            val mlb = best?.let { isGrandLimitBroken(it.second.region) }
            return "$name={ce=${best?.first ?: "none"} best=${describe(best?.second)} search=$region mlb=$mlb}"
        }
        val selected = when (bondCEEffect) {
            BondCEEffectEnum.NP -> np
            BondCEEffectEnum.Default -> default
            BondCEEffectEnum.Ignore -> null
        }
        messages.log(
            ScriptLog.SupportCe(
                "grand={present=true best=${describe(bestMatch(label, images[Images.GrandCeLabel]))} search=$label} " +
                    "${slot("normal", normal)} ${slot("reward", reward)} mlbRequired=${supportPrefs.mlb} " +
                    "bothSlots=$requireBothNormalAndRewardMatch $required " +
                    "bond={setting=$bondCEEffect best=${describe(selected)} search=$bond " +
                    "np=${describe(
                        np,
                    )} default=${describe(default)} threshold=$BOND_EFFECT_SIMILARITY matched=$bondMatched} " +
                    "decision=$decision",
                np,
                default,
                decision,
            ),
        )
    }

    private fun bestMatch(region: Region, template: Pattern): Match? = region.getPattern().use { crop ->
        bestMatch(region, crop, template)
    }

    private fun bestMatch(region: Region, crop: Pattern, template: Pattern): Match? {
        if (crop.width < template.width || crop.height < template.height) return null
        return crop.findMatches(template, 0.01).maxByOrNull { it.score }
            ?.let { Match(it.region * 2.0 + region.location, it.score) }
    }

    private fun describe(match: Match?): String = match?.let {
        "${String.format(Locale.ROOT, "%.4f", it.score)}@${it.region}"
    } ?: "none"
}
