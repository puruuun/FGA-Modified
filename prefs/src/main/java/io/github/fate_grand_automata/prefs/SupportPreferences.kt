package io.github.fate_grand_automata.prefs

import io.github.fate_grand_automata.prefs.core.SupportPrefsCore
import io.github.fate_grand_automata.prefs.core.map
import io.github.fate_grand_automata.scripts.prefs.ISupportPreferences

internal class SupportPreferences(val prefs: SupportPrefsCore) : ISupportPreferences {
    override val friendNames by prefs.friendNames
        .map { it.toList() }

    override val preferredServants by prefs.preferredServants
        .map { it.toList() }

    override val mlb by prefs.mlb

    override val preferredCEs by prefs.preferredCEs
        .map { it.toList() }

    override val preferredNoblePhantasms by prefs.preferredNoblePhantasms
        .map { it.toList() }

    override val friendsOnly by prefs.friendsOnly
    override val autoFriendRequest by prefs.autoFriendRequest

    override val selectionMode by prefs.selectionMode

    override val fallbackTo by prefs.fallbackTo

    override val supportClass by prefs.supportClass

    override val alsoCheckAll by prefs.alsoCheckAll

    override val maxAscended by prefs.maxAscended

    override val skill1Max by prefs.skill1Max
    override val skill2Max by prefs.skill2Max
    override val skill3Max by prefs.skill3Max
    override val appendSkillCheck by prefs.appendSkillCheck
    override val appendSkillsMax get() = prefs.appendSkillsMax.map { it.get() }
    override val score62Check by prefs.score62Check
    override val grandScore16Check by prefs.grandScore16Check
    override val npLevelCheck by prefs.npLevelCheck
    override val minimumNpLevel by prefs.minimumNpLevel

    override val grandServant by prefs.grandServant
    override val bondCEEffect by prefs.bondCEEffect
    override val requireBothNormalAndRewardMatch by prefs.requireBothNormalAndRewardMatch
    override val requiredCE by prefs.requiredCE
}
