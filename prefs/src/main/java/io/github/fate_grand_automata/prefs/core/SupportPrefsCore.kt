package io.github.fate_grand_automata.prefs.core

import io.github.fate_grand_automata.scripts.enums.BondCEEffectEnum
import io.github.fate_grand_automata.scripts.enums.SupportClass
import io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum

class SupportPrefsCore(maker: PrefMaker) {
    val friendNames = maker.stringSet("support_friend_names_list")
    val preferredServants: Pref<Set<String>> = ServantSelectionPref(maker.stringSet("support_pref_servant_list")) {
        preferredNoblePhantasms.set(emptySet())
    }
    val mlb = maker.bool("support_pref_ce_mlb")
    val preferredCEs: Pref<Set<String>> = ServantSelectionPref(maker.stringSet("support_pref_ce_list")) { ces ->
        if (requiredCE.get().let { it.isNotEmpty() && it !in ces }) requiredCE.set("")
    }
    val preferredNoblePhantasms = maker.stringSet("support_pref_np_list")
    val friendsOnly = maker.bool("support_friends_only")
    val autoFriendRequest = maker.bool("support_auto_friend_request")

    val selectionMode = maker.enum(
        "support_mode",
        SupportSelectionModeEnum.Preferred,
    )

    val fallbackTo = maker.enum(
        "support_fallback",
        SupportSelectionModeEnum.Manual,
    )

    val supportClass = maker.enum(
        "autoskill_support_class",
        SupportClass.None,
    )

    val alsoCheckAll = maker.bool("also_check_all")

    val maxAscended = maker.bool("support_max_ascended")

    val skill1Max = maker.bool("support_skill_max_1")
    val skill2Max = maker.bool("support_skill_max_2")
    val skill3Max = maker.bool("support_skill_max_3")
    val appendSkillCheck = maker.bool("support_append_skill_check")
    val appendSkillsMax = (1..5).map { maker.bool("support_append_skill_max_$it") }
    val score62Check = maker.bool("support_score_62_check")
    val grandScore16Check = maker.bool("support_grand_score_16_check")
    val grandBondTotalMin: Pref<Int> = maker.int("support_grand_bond_total_min", 0).map(
        0,
        convert = { if (it in GRAND_BOND_TOTAL_STEPS) it else 0 },
        reverse = { if (it in GRAND_BOND_TOTAL_STEPS) it else 0 },
    )
    val minimumNpLevel = maker.int("support_np_min_level", 5)
    private val storedNpCheck = maker.bool("support_np_level_check")
    private val effectiveNpCheck = storedNpCheck.map(
        false,
        convert = { it && minimumNpLevel.get() > 1 },
        reverse = { enabled ->
            if (enabled && minimumNpLevel.get() <= 1) minimumNpLevel.set(5)
            enabled
        },
    )
    val npLevelCheck: Pref<Boolean> = object : Pref<Boolean> by effectiveNpCheck {
        override fun asFlow() = kotlinx.coroutines.flow.combine(storedNpCheck.asFlow(), minimumNpLevel.asFlow()) {
                enabled,
                level,
            ->
            enabled && level > 1
        }
    }

    val grandServant = maker.bool("support_grand_servant")
    val bondCEEffect = maker.enum(
        "support_bond_ce_effect",
        BondCEEffectEnum.Ignore,
    )
    val requireBothNormalAndRewardMatch = maker.bool("support_require_both_normal_and_reward_match")
    val requiredCE = maker.string("support_pref_ce_required")

    val displayedAscensions = maker.stringSet("support_pref_disp_ascension")

    // #695
    fun copyConditionsFrom(other: SupportPrefsCore, withDisplayedAscensions: Boolean = true) {
        preferredServants.set(other.preferredServants.get())
        preferredNoblePhantasms.set(other.preferredNoblePhantasms.get())
        // #708
        displayedAscensions.set(if (withDisplayedAscensions) other.displayedAscensions.get() else emptySet())
        friendNames.set(other.friendNames.get())
        preferredCEs.set(other.preferredCEs.get())
        requiredCE.set(other.requiredCE.get())
        mlb.set(other.mlb.get())
        friendsOnly.set(other.friendsOnly.get())
        autoFriendRequest.set(other.autoFriendRequest.get())
        selectionMode.set(other.selectionMode.get())
        fallbackTo.set(other.fallbackTo.get())
        supportClass.set(other.supportClass.get())
        alsoCheckAll.set(other.alsoCheckAll.get())
        maxAscended.set(other.maxAscended.get())
        skill1Max.set(other.skill1Max.get())
        skill2Max.set(other.skill2Max.get())
        skill3Max.set(other.skill3Max.get())
        appendSkillCheck.set(other.appendSkillCheck.get())
        appendSkillsMax.zip(other.appendSkillsMax).forEach { (mine, theirs) -> mine.set(theirs.get()) }
        score62Check.set(other.score62Check.get())
        grandScore16Check.set(other.grandScore16Check.get())
        grandBondTotalMin.set(other.grandBondTotalMin.get())
        minimumNpLevel.set(other.minimumNpLevel.get())
        storedNpCheck.set(other.storedNpCheck.get())
        grandServant.set(other.grandServant.get())
        bondCEEffect.set(other.bondCEEffect.get())
        requireBothNormalAndRewardMatch.set(other.requireBothNormalAndRewardMatch.get())
    }

    companion object {
        val GRAND_BOND_TOTAL_STEPS = listOf(0, 180, 200) // owner 2026-12-14, docs/design/0033-grand-bond-filter.md
    }
}

private class ServantSelectionPref(private val base: Pref<Set<String>>, private val changed: (Set<String>) -> Unit) :
    Pref<Set<String>> by base {
    private fun before(value: Set<String>) {
        if (base.get() != value) changed(value)
    }
    override fun set(value: Set<String>) {
        before(value)
        base.set(value)
    }
    override suspend fun setAndCommit(value: Set<String>): Boolean {
        before(value)
        return base.setAndCommit(value)
    }
    override fun setValue(thisRef: Any, property: kotlin.reflect.KProperty<*>, value: Set<String>) = set(value)
    override fun delete() {
        before(defaultValue)
        base.delete()
    }
    override suspend fun deleteAndCommit(): Boolean {
        before(defaultValue)
        return base.deleteAndCommit()
    }
    override fun resetToDefault() = set(defaultValue)
    override fun asCollector() = object : kotlinx.coroutines.flow.FlowCollector<Set<String>> {
        override suspend fun emit(value: Set<String>) = set(value)
    }
    override fun asSyncCollector(throwOnFailure: Boolean) =
        object : kotlinx.coroutines.flow.FlowCollector<Set<String>> {
            override suspend fun emit(value: Set<String>) {
                before(value)
                base.asSyncCollector(throwOnFailure).emit(value)
            }
        }
}
