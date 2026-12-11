package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.enums.BraveChainEnum
import io.github.fate_grand_automata.scripts.enums.CardPrioritySplit
import io.github.fate_grand_automata.scripts.enums.CardPriorityStyle
import io.github.fate_grand_automata.scripts.models.CardPriorityPerWave
import io.github.fate_grand_automata.scripts.models.ServantCardPriorityPerWave
import io.github.fate_grand_automata.scripts.models.ServantPriorityPerWave
import io.github.fate_grand_automata.scripts.models.battle.ChainPriorityPerWave
import io.github.fate_grand_automata.scripts.prefs.IExecutionProfile

class TestExecutionProfile(
    override var skillCommand: String = "",
    override var cardPriority: CardPriorityPerWave = CardPriorityPerWave.default,
    override val cardPrioritySplit: CardPrioritySplit = CardPrioritySplit.Wave,
    override val cardPriorityStyle: CardPriorityStyle = CardPriorityStyle.Affinity,
    override val cardPriorityStyles: List<CardPriorityStyle> = emptyList(),
    override val servantCardPriority: ServantCardPriorityPerWave = ServantCardPriorityPerWave.default,
    override val useServantPriority: Boolean = false,
    override val useServantPriorities: List<Boolean> = emptyList(),
    override val servantPriority: ServantPriorityPerWave = ServantPriorityPerWave.default,
    override val braveChains: List<BraveChainEnum> = emptyList(),
    override val rearrangeCards: List<Boolean> = emptyList(),
    override val useChainPriorities: List<Boolean> = emptyList(),
    override val chainPriority: ChainPriorityPerWave = ChainPriorityPerWave.default,
) : IExecutionProfile
