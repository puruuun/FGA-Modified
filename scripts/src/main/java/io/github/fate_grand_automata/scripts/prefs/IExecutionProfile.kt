package io.github.fate_grand_automata.scripts.prefs

import io.github.fate_grand_automata.scripts.enums.BraveChainEnum
import io.github.fate_grand_automata.scripts.enums.CardPrioritySplit
import io.github.fate_grand_automata.scripts.enums.CardPriorityStyle
import io.github.fate_grand_automata.scripts.models.CardPriorityPerWave
import io.github.fate_grand_automata.scripts.models.ServantCardPriorityPerWave
import io.github.fate_grand_automata.scripts.models.ServantPriorityPerWave
import io.github.fate_grand_automata.scripts.models.battle.ChainPriorityPerWave

/** Battle actions that may differ between the two start conditions. */
interface IExecutionProfile {
    var skillCommand: String
    var cardPriority: CardPriorityPerWave

    /** Whether the card priority entries follow waves (default) or the turns of the run. */
    val cardPrioritySplit: CardPrioritySplit

    /** Legacy single style. A Servant entry ranks cards by field position and type and ignores servant priority, brave chains and rearrange. */
    val cardPriorityStyle: CardPriorityStyle

    /** Style per entry; empty means every entry uses [cardPriorityStyle]. The last entry repeats. */
    val cardPriorityStyles: List<CardPriorityStyle>
    val servantCardPriority: ServantCardPriorityPerWave
    val useServantPriority: Boolean

    /** Servant priority switch per entry; empty means every entry uses [useServantPriority]. */
    val useServantPriorities: List<Boolean>
    val servantPriority: ServantPriorityPerWave
    val rearrangeCards: List<Boolean>
    val braveChains: List<BraveChainEnum>

    /** Chain Priority switch per entry; empty means off for every entry. Ignored on a Servant style entry. */
    val useChainPriorities: List<Boolean>

    /** Chain Priority order per entry, in upstream's format. */
    val chainPriority: ChainPriorityPerWave
}
