package io.github.fate_grand_automata.scripts.prefs

import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.scripts.enums.CommandStartCombineMode
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.MaterialEnum
import io.github.fate_grand_automata.scripts.enums.ShuffleCardsEnum
import io.github.fate_grand_automata.scripts.models.ServantSpamConfig

interface IBattleConfig : IExecutionProfile {
    val id: String
    var name: String
    val commandStartMode: CommandStartMode
    val commandStartServant: Int
    val commandStartCardCount: Int
    val commandStartBuster: Int
    val commandStartArts: Int
    val commandStartQuick: Int
    val commandStartCombineMode: CommandStartCombineMode
    val commandStartMaxTurns: Int
    val commandStartStunEnabled: Boolean
    val commandStartStunSkip: Int
    val commandStartStunTarget: String
    val secondaryStartEnabled: Boolean
    val secondaryStartServant: Int
    val secondaryStartCardCount: Int
    val secondaryStartBuster: Int
    val secondaryStartArts: Int
    val secondaryStartQuick: Int
    val secondaryStartCombineMode: CommandStartCombineMode
    val secondaryExecution: IExecutionProfile
    val tertiaryStartEnabled: Boolean
    val tertiaryStartServant: Int
    val tertiaryStartCardCount: Int
    val tertiaryStartBuster: Int
    val tertiaryStartArts: Int
    val tertiaryStartQuick: Int
    val tertiaryStartCombineMode: CommandStartCombineMode
    val tertiaryExecution: IExecutionProfile
    var spam: List<ServantSpamConfig>
    val trackBond: Boolean
    val stopOnBondMax: Boolean
    val bondMaxIgnoredCharacters: Set<Int>
    val shuffleCards: ShuffleCardsEnum
    val shuffleCardsWave: Int
    val cardSwapDetection: Boolean

    fun executionProfile(index: Int): IExecutionProfile = when (index) {
        0 -> this
        1 -> secondaryExecution
        2 -> tertiaryExecution
        else -> error("Invalid execution profile: $index")
    }
    val party: Int
    val materials: Set<MaterialEnum>
    val support: ISupportPreferences

    val autoChooseTarget: Boolean

    val server: GameServer?

    val addRaidTurnDelay: Boolean
    val raidTurnDelaySeconds : Int

    val turnLimitRetreatEnabled: Boolean
    val turnLimitRetreatTurns: Int
    val turnLimitRetreatStopAfterStreak: Boolean

    val turnLimitRetreatStreakCount: Int

    fun export(): Map<String, *>

    fun import(map: Map<String, *>)
}
