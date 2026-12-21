package io.github.fate_grand_automata.scripts.prefs

import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.MaterialEnum
import io.github.fate_grand_automata.scripts.enums.ShuffleCardsEnum
import io.github.fate_grand_automata.scripts.models.CommandStartCondition
import io.github.fate_grand_automata.scripts.models.ServantSpamConfig

interface IBattleConfig : IExecutionProfile {
    val id: String
    var name: String
    val commandStartMode: CommandStartMode
    val commandStartConditions: List<CommandStartCondition>
    val commandStartPreCommand: String
    val commandStartMaxTurns: Int
    val commandStartStunEnabled: Boolean
    val commandStartStunSkip: Int
    val commandStartStunTarget: String
    var spam: List<ServantSpamConfig>
    val trackBond: Boolean
    val stopOnBondMax: Boolean
    val bondMaxIgnoredCharacters: Set<Int>
    val shuffleCards: ShuffleCardsEnum
    val shuffleCardsWave: Int
    val cardSwapDetection: Boolean

    fun executionProfile(index: Int): IExecutionProfile

    companion object {
        const val PRE_COMMAND_PROFILE = -1
    }

    val party: Int
    val materials: Set<MaterialEnum>
    val support: ISupportPreferences

    val autoChooseTarget: Boolean

    val server: GameServer?

    val addRaidTurnDelay: Boolean
    val raidTurnDelaySeconds: Int

    val turnLimitRetreatEnabled: Boolean
    val turnLimitRetreatTurns: Int
    val turnLimitRetreatStopAfterStreak: Boolean

    val turnLimitRetreatStreakCount: Int

    fun export(): Map<String, *>

    fun import(map: Map<String, *>)
}
