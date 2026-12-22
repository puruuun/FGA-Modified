package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.enums.CardTypeEnum
import io.github.fate_grand_automata.scripts.enums.CommandStartCombineMode
import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.scripts.models.AutoSkillCommand
import io.github.fate_grand_automata.scripts.models.CardColourCounts
import io.github.fate_grand_automata.scripts.models.CommandCard
import io.github.fate_grand_automata.scripts.models.CommandStartCondition
import io.github.fate_grand_automata.scripts.models.EnemyTarget
import io.github.fate_grand_automata.scripts.models.FieldSlot
import io.github.fate_grand_automata.scripts.models.ParsedCard
import io.github.fate_grand_automata.scripts.models.TeamSlot
import io.github.fate_grand_automata.scripts.models.battle.CommandPosition
import io.github.fate_grand_automata.scripts.models.battle.PriorityPosition
import io.github.fate_grand_automata.scripts.models.matches
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject

enum class CommandStartPhase { PreCommand, Waiting, Started }

enum class PreCommandTurn { Attack, SkillsThenJudge, JudgeOnly }

// owner 2026-12-16, owner 2026-12-17, docs/design/0035-command-start-conditions.md
@ScriptScope
class CommandStartGate @Inject constructor(config: IBattleConfig) {
    val mode = config.commandStartMode
    val conditions: List<CommandStartCondition> = config.commandStartConditions.let {
        if (mode == CommandStartMode.CardCount) it else it.take(1)
    }.ifEmpty {
        listOf(CommandStartCondition(1, emptyList(), CommandStartCombineMode.And))
    }
    private val maxWaitingTurns = config.commandStartMaxTurns.coerceAtLeast(0)
    val stunEnabled = mode == CommandStartMode.CardCount && config.commandStartStunEnabled
    val stunSkip = config.commandStartStunSkip.coerceAtLeast(1)
    val stunTarget: EnemyTarget? =
        if (stunEnabled) EnemyTarget.fromCode(config.commandStartStunTarget) else null

    val preCommand: AutoSkillCommand? =
        if (mode == CommandStartMode.CardCount && config.commandStartPreCommand.isNotBlank()) {
            AutoSkillCommand.parse(config.commandStartPreCommand)
        } else {
            null
        }
    private val preEnd = preCommand?.let(::endPosition)

    private var start: CommandPosition? = null
    private var startTotalTurns = 0
    private var judgementBegun = preEnd == null
    private var firstJudge: PriorityPosition? = null
    var waitingTurns = 0
        private set
    var selectedProfile: Int? = null
        private set

    val isWaiting get() = mode == CommandStartMode.CardCount && start == null
    val isJudging get() = isWaiting && judgementBegun
    val phase
        get() = when {
            !isWaiting -> CommandStartPhase.Started
            judgementBegun -> CommandStartPhase.Waiting
            else -> CommandStartPhase.PreCommand
        }
    val shouldStunNow get() = stunEnabled && isJudging && waitingTurns == stunSkip - 1

    data class WaitEntry(val count: Int, val colours: CardColourCounts)

    sealed class Result {
        data class Ready(
            val count: Int,
            val profileIndex: Int = 0,
            val colours: CardColourCounts = CardColourCounts(),
        ) : Result()
        data class Wait(val entries: List<WaitEntry>) : Result()
        data object RecognitionFailed : Result()
        data object TargetUnavailable : Result()
        data object WaitLimitReached : Result()
    }

    fun planPreCommandTurn(stage: Int, turn: Int): PreCommandTurn {
        check(isWaiting && !judgementBegun)
        val last = checkNotNull(preEnd)
        if (stage < last.stage || (stage == last.stage && turn < last.turn)) return PreCommandTurn.Attack
        judgementBegun = true
        return if (stage == last.stage && turn == last.turn) {
            PreCommandTurn.SkillsThenJudge
        } else {
            PreCommandTurn.JudgeOnly
        }
    }

    fun check(cards: List<ParsedCard>, deployed: Map<FieldSlot, TeamSlot>): Result {
        check(isJudging)

        if (isMalformed(cards)) return Result.RecognitionFailed

        val entries = mutableListOf<WaitEntry>()
        var matched: Result.Ready? = null
        var anyOccupied = false
        conditions.forEachIndexed { index, condition ->
            val servant = deployed[condition.fieldSlot]
            val occupied = servant != null
            anyOccupied = anyOccupied || occupied
            val own = cards.filter { it.servant == servant }
            val usable = own.filter { !it.isStunned && isRecognised(it) }
            val colours = countColours(usable)
            entries += WaitEntry(usable.size, colours)
            if (matched != null) return@forEachIndexed
            if (condition.matches(colours, usable.size)) {
                matched = Result.Ready(usable.size, index, colours)
            }
        }
        matched?.let { return it }
        if (!anyOccupied) return Result.TargetUnavailable
        if (maxWaitingTurns > 0 && waitingTurns >= maxWaitingTurns) return Result.WaitLimitReached
        return Result.Wait(entries)
    }

    fun isMalformed(cards: List<ParsedCard>) =
        cards.map { it.card }.toSet() != CommandCard.Face.list.toSet() || cards.size != CommandCard.Face.list.size

    private fun isRecognised(card: ParsedCard) = card.servant != TeamSlot.Unknown && card.type != CardTypeEnum.Unknown

    fun unrecognised(cards: List<ParsedCard>) = cards.filter { !it.isStunned && !isRecognised(it) }

    private fun countColours(cards: List<ParsedCard>) = CardColourCounts(
        cards.count { it.type == CardTypeEnum.Buster },
        cards.count { it.type == CardTypeEnum.Arts },
        cards.count { it.type == CardTypeEnum.Quick },
    )

    fun markJudgingTurn(stage: Int, totalTurns: Int) {
        check(isJudging)
        if (firstJudge == null) firstJudge = actualPriority(stage, totalTurns)
    }

    fun priorityPosition(stage: Int, totalTurns: Int): PriorityPosition {
        val actual = actualPriority(stage, totalTurns)
        if (mode == CommandStartMode.Basic) return actual
        val first = firstJudge ?: return actual
        val origin = start ?: return first
        return PriorityPosition(first.stage + stage - origin.stage, first.totalTurn + totalTurns - startTotalTurns)
    }

    private fun actualPriority(stage: Int, totalTurns: Int) = PriorityPosition(stage, (totalTurns - 1).coerceAtLeast(0))

    fun recordWaitingTurn() {
        check(isJudging)
        ++waitingTurns
    }

    fun startAt(stage: Int, turn: Int, profileIndex: Int = 0, totalTurns: Int = 0) {
        check(isWaiting)
        require(stage >= 0 && turn >= 0)
        require(profileIndex in conditions.indices)
        selectedProfile = profileIndex
        startTotalTurns = totalTurns
        if (firstJudge == null) firstJudge = actualPriority(stage, totalTurns)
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
        firstJudge = null
        judgementBegun = preEnd == null
    }

    private fun endPosition(command: AutoSkillCommand) =
        CommandPosition(command.stages.lastIndex, command.stages.last().lastIndex)
}
