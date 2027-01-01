package io.github.fate_grand_automata.prefs

import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.prefs.core.BondPrefsCore
import io.github.fate_grand_automata.prefs.core.Pref
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.map
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.fate_grand_automata.scripts.prefs.IExecutionProfile

internal class BattleConfig(
    override val id: String,
    prefsCore: PrefsCore,
    private val serverBond: () -> BondPrefsCore,
) : IBattleConfig {
    val prefs = prefsCore.forBattleConfig(id)

    override var name by prefs.name
    override var skillCommand by prefs.skillCommand
    override val commandStartMode by prefs.commandStartMode
    override val commandStartConditions get() = prefs.commandStartSlots.conditions()
    override var commandStartPreCommand by prefs.commandStartSlots.preCommand
    override val commandStartMaxTurns by prefs.commandStartMaxTurns
    override val commandStartStunEnabled by prefs.commandStartStunEnabled
    override val commandStartStunSkip by prefs.commandStartStunSkip
    override val commandStartStunTarget by prefs.commandStartStunTarget

    override fun executionProfile(index: Int): IExecutionProfile = when (index) {
        0 -> this

        IBattleConfig.PRE_COMMAND_PROFILE -> PreCommandProfile(
            ExecutionProfile(prefs.execution),
            prefs.commandStartSlots.preCommand,
        )

        else -> ExecutionProfile(prefs.executionProfile(index))
    }

    override var cardPriority by prefs.cardPriority
    override val cardPrioritySplit by prefs.cardPrioritySplit
    override val cardPriorityStyle by prefs.cardPriorityStyle
    override val cardPriorityStyles by prefs.cardPriorityStyles
    override val servantCardPriority by prefs.servantCardPriority
    override val rearrangeCards by prefs.rearrangeCards
    override val braveChains by prefs.braveChains

    override val servantPriority by prefs.servantPriority
    override val useServantPriority by prefs.useServantPriority
    override val useServantPriorities by prefs.useServantPriorities
    override val useChainPriorities by prefs.useChainPriorities
    override val chainPriority by prefs.chainPriority

    override val party by prefs.party
    override val materials by prefs.materials

    override val trackBond get() = serverBond().track.get()
    override val stopOnBondMax get() = serverBond().stopOnMax.get()
    override val bondMaxIgnoredCharacters get() = serverBond().ignoredCharacters.get()

    override val shuffleCards by prefs.shuffleCards
    override val shuffleCardsWave by prefs.shuffleCardsWave
    override val cardSwapDetection by prefs.cardSwapDetection

    override val support = SupportPreferences(prefs.support)

    override val autoChooseTarget by prefs.autoChooseTarget

    override val server by prefs.server.map(
        defaultValue = null,
        convert = { it.asGameServer() },
        reverse = {
            when (it) {
                null -> BattleConfigCore.Server.NotSet
                else -> BattleConfigCore.Server.Set(it)
            }
        },
    )

    override val addRaidTurnDelay by prefs.addRaidTurnDelay

    override val raidTurnDelaySeconds by prefs.raidTurnDelaySeconds

    override val turnLimitRetreatEnabled by prefs.turnLimitRetreatEnabled

    override val turnLimitRetreatTurns by prefs.turnLimitRetreatTurns

    override val turnLimitRetreatStopAfterStreak by prefs.turnLimitRetreatStopAfterStreak

    override val turnLimitRetreatStreakCount by prefs.turnLimitRetreatStreakCount

    override var spam by prefs.spam

    override fun export(): Map<String, *> = prefs.export()

    override fun import(map: Map<String, *>) = prefs.import(map)

    override fun equals(other: Any?): Boolean {
        if (other is IBattleConfig) {
            return other.id == id
        }

        return super.equals(other)
    }

    override fun hashCode() = id.hashCode()
}

private class PreCommandProfile(base: IExecutionProfile, command: Pref<String>) : IExecutionProfile by base {
    override var skillCommand by command
}
