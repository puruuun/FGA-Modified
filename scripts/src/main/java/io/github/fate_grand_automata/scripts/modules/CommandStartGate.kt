package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.enums.CardTypeEnum
import io.github.fate_grand_automata.scripts.enums.CommandStartCombineMode
import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.scripts.models.CardColourCounts
import io.github.fate_grand_automata.scripts.models.CommandCard
import io.github.fate_grand_automata.scripts.models.EnemyTarget
import io.github.fate_grand_automata.scripts.models.ParsedCard
import io.github.fate_grand_automata.scripts.models.TeamSlot
import io.github.fate_grand_automata.scripts.models.battle.CommandPosition
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject

@ScriptScope
class CommandStartGate @Inject constructor(config: IBattleConfig) {
    class Condition(
        val slot: TeamSlot,
        val required: Int,
        val colours: CardColourCounts,
        val combineMode: CommandStartCombineMode,
    )

    val mode = config.commandStartMode
    val target = TeamSlot.list[config.commandStartServant.coerceIn(1..3) - 1]
    val secondaryEnabled = mode == CommandStartMode.CardCount && config.secondaryStartEnabled
    val secondaryTarget = if (secondaryEnabled) TeamSlot.list[config.secondaryStartServant.coerceIn(1..3) - 1] else null
    val tertiaryEnabled = secondaryEnabled && config.tertiaryStartEnabled
    val tertiaryTarget = if (tertiaryEnabled) TeamSlot.list[config.tertiaryStartServant.coerceIn(1..3) - 1] else null
    private val primaryColours = CardColourCounts(
        config.commandStartBuster.coerceIn(0..5),
        config.commandStartArts.coerceIn(0..5),
        config.commandStartQuick.coerceIn(0..5),
    )
    val requiredCards = effectiveCount(config.commandStartCardCount, primaryColours)
    private val secondaryColours = if (secondaryEnabled) {
        CardColourCounts(
            config.secondaryStartBuster.coerceIn(0..5),
            config.secondaryStartArts.coerceIn(0..5),
            config.secondaryStartQuick.coerceIn(0..5),
        )
    } else {
        CardColourCounts()
    }
    val secondaryRequired = if (secondaryEnabled) {
        effectiveCount(
            config.secondaryStartCardCount,
            secondaryColours,
        )
    } else {
        0
    }
    private val tertiaryColours = if (tertiaryEnabled) {
        CardColourCounts(
            config.tertiaryStartBuster.coerceIn(0..5),
            config.tertiaryStartArts.coerceIn(0..5),
            config.tertiaryStartQuick.coerceIn(0..5),
        )
    } else {
        CardColourCounts()
    }
    val tertiaryRequired = if (tertiaryEnabled) effectiveCount(config.tertiaryStartCardCount, tertiaryColours) else 0

    val conditions: List<Condition> = listOfNotNull(
        Condition(target, requiredCards, primaryColours, config.commandStartCombineMode),
        secondaryTarget?.let { Condition(it, secondaryRequired, secondaryColours, config.secondaryStartCombineMode) },
        tertiaryTarget?.let { Condition(it, tertiaryRequired, tertiaryColours, config.tertiaryStartCombineMode) },
    )
    val hasDuplicateTargets get() = conditions.map { it.slot }.let { it.size != it.toSet().size }
    private val maxWaitingTurns = config.commandStartMaxTurns.coerceAtLeast(0)
    val stunEnabled = mode == CommandStartMode.CardCount && config.commandStartStunEnabled
    val stunSkip = config.commandStartStunSkip.coerceAtLeast(1)
    val stunTarget: EnemyTarget? =
        if (stunEnabled) EnemyTarget.fromCode(config.commandStartStunTarget) else null

    private var start: CommandPosition? = null
    private var startTotalTurns = 0
    var waitingTurns = 0
        private set
    var selectedProfile: Int? = null
        private set

    val isWaiting get() = mode == CommandStartMode.CardCount && start == null
    val shouldStunNow get() = stunEnabled && isWaiting && waitingTurns == stunSkip - 1

    sealed class Result {
        data class Ready(
            val count: Int,
            val profileIndex: Int = 0,
            val colours: CardColourCounts = CardColourCounts(),
        ) : Result()
        data class Wait(
            val count: Int,
            val secondaryCount: Int? = null,
            val colours: CardColourCounts = CardColourCounts(),
            val secondaryColours: CardColourCounts? = null,
            val tertiaryCount: Int? = null,
            val tertiaryColours: CardColourCounts? = null,
        ) : Result()
        data object RecognitionFailed : Result()
        data object TargetUnavailable : Result()
        data object WaitLimitReached : Result()
        data object DuplicateTargets : Result()
    }

    fun check(cards: List<ParsedCard>, deployed: Collection<TeamSlot>): Result {
        check(isWaiting)
        if (hasDuplicateTargets) return Result.DuplicateTargets
        if (!hasAvailableTarget(deployed)) return Result.TargetUnavailable

        if (isMalformed(cards)) return Result.RecognitionFailed

        fun usableCards(slot: TeamSlot) =
            cards.filter { slot in deployed && it.servant == slot && !it.isStunned && isRecognised(it) }
        val usable = conditions.map { usableCards(it.slot) }
        val colours = usable.map(::countColours)
        conditions.forEachIndexed { index, condition ->
            if (meets(
                    usable[index].size,
                    colours[index],
                    condition.required,
                    condition.colours,
                    condition.combineMode,
                )
            ) {
                return Result.Ready(usable[index].size, index, colours[index])
            }
        }
        if (maxWaitingTurns > 0 && waitingTurns >= maxWaitingTurns) return Result.WaitLimitReached
        return Result.Wait(
            usable[0].size,
            usable.getOrNull(1)?.size,
            colours[0],
            colours.getOrNull(1),
            usable.getOrNull(2)?.size,
            colours.getOrNull(2),
        )
    }

    fun isMalformed(cards: List<ParsedCard>) =
        cards.map { it.card }.toSet() != CommandCard.Face.list.toSet() || cards.size != CommandCard.Face.list.size

    private fun isRecognised(card: ParsedCard) = card.servant != TeamSlot.Unknown && card.type != CardTypeEnum.Unknown

    fun unrecognised(cards: List<ParsedCard>) = cards.filter { !it.isStunned && !isRecognised(it) }

    private fun effectiveCount(raw: Int, colours: CardColourCounts): Int {
        val count = raw.coerceIn(0..5)
        return if (count == 0 && colours.buster == 0 && colours.arts == 0 && colours.quick == 0) 1 else count
    }

    private fun countColours(cards: List<ParsedCard>) = CardColourCounts(
        cards.count { it.type == CardTypeEnum.Buster },
        cards.count { it.type == CardTypeEnum.Arts },
        cards.count { it.type == CardTypeEnum.Quick },
    )

    private fun meets(
        count: Int,
        colours: CardColourCounts,
        required: Int,
        minimums: CardColourCounts,
        mode: CommandStartCombineMode,
    ): Boolean {
        val rules = listOfNotNull(
            (count >= required).takeIf { required > 0 },
            (colours.buster >= minimums.buster).takeIf { minimums.buster > 0 },
            (colours.arts >= minimums.arts).takeIf { minimums.arts > 0 },
            (colours.quick >= minimums.quick).takeIf { minimums.quick > 0 },
        )
        if (rules.isEmpty()) return count >= 1
        return when (mode) {
            CommandStartCombineMode.And -> rules.all { it }
            CommandStartCombineMode.Or -> rules.any { it }
        }
    }

    fun hasAvailableTarget(deployed: Collection<TeamSlot>) = conditions.any { it.slot in deployed }

    fun recordWaitingTurn() {
        check(isWaiting)
        ++waitingTurns
    }

    fun startAt(stage: Int, turn: Int, profileIndex: Int = 0, totalTurns: Int = 0) {
        check(isWaiting)
        require(stage >= 0 && turn >= 0)
        require(profileIndex in conditions.indices)
        selectedProfile = profileIndex
        startTotalTurns = totalTurns
        start = CommandPosition(stage, turn)
    }

    fun position(stage: Int, turn: Int, totalTurns: Int = 0): CommandPosition {
        if (mode == CommandStartMode.Basic) return CommandPosition(stage, turn, (totalTurns - 1).coerceAtLeast(0))
        val origin = checkNotNull(start) { "Command has not started" }
        require(stage >= origin.stage)
        val commandTurn = if (stage == origin.stage) turn - origin.turn else turn
        require(commandTurn >= 0)
        return CommandPosition(stage - origin.stage, commandTurn, (totalTurns - startTotalTurns).coerceAtLeast(0))
    }

    fun nextRun() {
        start = null
        startTotalTurns = 0
        waitingTurns = 0
        selectedProfile = null
    }
}
