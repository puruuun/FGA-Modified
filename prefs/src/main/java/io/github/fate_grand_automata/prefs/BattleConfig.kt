package io.github.fate_grand_automata.prefs

import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.map
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig

internal class BattleConfig(
    override val id: String,
    prefsCore: PrefsCore
) : IBattleConfig {
    val prefs = prefsCore.forBattleConfig(id)

    override var name by prefs.name
    override var skillCommand by prefs.skillCommand
    override val commandStartMode by prefs.commandStartMode
    override val commandStartServant by prefs.commandStartServant
    override val commandStartCardCount by prefs.commandStartCardCount
    override val commandStartBuster by prefs.commandStartBuster
    override val commandStartArts by prefs.commandStartArts
    override val commandStartQuick by prefs.commandStartQuick
    override val commandStartCombineMode by prefs.commandStartCombineMode
    override val commandStartMaxTurns by prefs.commandStartMaxTurns
    override val commandStartStunEnabled by prefs.commandStartStunEnabled
    override val commandStartStunSkip by prefs.commandStartStunSkip
    override val commandStartStunTarget by prefs.commandStartStunTarget
    override val secondaryStartEnabled by prefs.secondaryStartEnabled
    override val secondaryStartServant by prefs.secondaryStartServant
    override val secondaryStartCardCount by prefs.secondaryStartCardCount
    override val secondaryStartBuster by prefs.secondaryStartBuster
    override val secondaryStartArts by prefs.secondaryStartArts
    override val secondaryStartQuick by prefs.secondaryStartQuick
    override val secondaryStartCombineMode by prefs.secondaryStartCombineMode
    override val secondaryExecution = ExecutionProfile(prefs.secondaryExecution)
    override val tertiaryStartEnabled by prefs.tertiaryStartEnabled
    override val tertiaryStartServant by prefs.tertiaryStartServant
    override val tertiaryStartCardCount by prefs.tertiaryStartCardCount
    override val tertiaryStartBuster by prefs.tertiaryStartBuster
    override val tertiaryStartArts by prefs.tertiaryStartArts
    override val tertiaryStartQuick by prefs.tertiaryStartQuick
    override val tertiaryStartCombineMode by prefs.tertiaryStartCombineMode
    override val tertiaryExecution = ExecutionProfile(prefs.tertiaryExecution)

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

    override val trackBond by prefs.bond.track
    override val stopOnBondMax by prefs.bond.stopOnMax
    override val bondMaxIgnoredCharacters by prefs.bond.ignoredCharacters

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
        }
    )

    override val addRaidTurnDelay by prefs.addRaidTurnDelay

    override val raidTurnDelaySeconds by prefs.raidTurnDelaySeconds

    override val turnLimitRetreatEnabled by prefs.turnLimitRetreatEnabled

    override val turnLimitRetreatTurns by prefs.turnLimitRetreatTurns

    override val turnLimitRetreatStopAfterStreak by prefs.turnLimitRetreatStopAfterStreak

    override val turnLimitRetreatStreakCount by prefs.turnLimitRetreatStreakCount

    override var spam by prefs.spam

    override fun export(): Map<String, *> = prefs.export()

    override fun import(map: Map<String, *>) =
        prefs.import(map)

    override fun equals(other: Any?): Boolean {
        if (other is IBattleConfig) {
            return other.id == id
        }

        return super.equals(other)
    }

    override fun hashCode() = id.hashCode()
}
