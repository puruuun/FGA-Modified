package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.enums.CardTypeEnum
import io.github.fate_grand_automata.scripts.enums.CommandStartCombineMode
import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.scripts.models.CardColourCounts
import io.github.fate_grand_automata.scripts.models.CommandCard
import io.github.fate_grand_automata.scripts.models.CommandStartCondition
import io.github.fate_grand_automata.scripts.models.CommandStartLine
import io.github.fate_grand_automata.scripts.models.FieldSlot
import io.github.fate_grand_automata.scripts.models.ParsedCard
import io.github.fate_grand_automata.scripts.models.StartCardKind
import io.github.fate_grand_automata.scripts.models.StartDirection
import io.github.fate_grand_automata.scripts.models.TeamSlot
import io.github.fate_grand_automata.scripts.modules.CommandStartGate
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.mockk.every
import io.mockk.mockk
import kotlin.random.Random
import kotlin.test.Test

class CommandStartGateExhaustiveTest {
    private data class CardState(val servant: TeamSlot, val type: CardTypeEnum, val stunned: Boolean)

    private data class Counts(val total: Int, val buster: Int, val arts: Int, val quick: Int)

    private val servants = listOf(TeamSlot.A, TeamSlot.B, TeamSlot.C, TeamSlot.D, TeamSlot.Unknown)
    private val types = listOf(CardTypeEnum.Buster, CardTypeEnum.Arts, CardTypeEnum.Quick, CardTypeEnum.Unknown)
    private val states = servants.flatMap { servant ->
        types.flatMap { type -> listOf(false, true).map { CardState(servant, type, it) } }
    }

    private val positions = listOf(FieldSlot.A, FieldSlot.B, FieldSlot.C)

    private val allLines = StartCardKind.entries.flatMap { kind ->
        (1..5).map { CommandStartLine(kind, StartDirection.AtLeast, it) } +
            (0..5).map { CommandStartLine(kind, StartDirection.AtMost, it) }
    }

    private var configConditions: List<CommandStartCondition> = emptyList()
    private var configLimit = 0

    private val config = mockk<IBattleConfig>().also { config ->
        every { config.commandStartMode } returns CommandStartMode.CardCount
        every { config.commandStartConditions } answers { configConditions }
        every { config.commandStartPreCommand } returns ""
        every { config.commandStartMaxTurns } answers { configLimit }
        every { config.commandStartStunEnabled } returns false
        every { config.commandStartStunTarget } returns ""
        every { config.commandStartStunSkip } returns 1
    }

    private fun gateOf(conditions: List<CommandStartCondition>, limit: Int = 0): CommandStartGate {
        configConditions = conditions
        configLimit = limit
        return CommandStartGate(config)
    }

    private fun handOf(cards: List<CardState>) = CommandCard.Face.list.zip(cards) { face, state ->
        ParsedCard(face, state.servant, null, state.type, isStunned = state.stunned)
    }

    private fun multisets(size: Int, from: Int = 0): Sequence<List<Int>> = sequence {
        if (size == 0) {
            yield(emptyList())
        } else {
            for (first in from until states.size) {
                multisets(size - 1, first).forEach { yield(listOf(first) + it) }
            }
        }
    }

    private fun referenceCounts(hand: List<CardState>, occupant: TeamSlot?): Counts {
        if (occupant == null || occupant == TeamSlot.Unknown) return Counts(0, 0, 0, 0)
        val usable = hand.filter { it.servant == occupant && !it.stunned && it.type != CardTypeEnum.Unknown }
        return Counts(
            usable.size,
            usable.count { it.type == CardTypeEnum.Buster },
            usable.count { it.type == CardTypeEnum.Arts },
            usable.count { it.type == CardTypeEnum.Quick },
        )
    }

    private fun referenceLine(line: CommandStartLine, counts: Counts): Boolean {
        val value = when (line.kind) {
            StartCardKind.Any -> counts.total
            StartCardKind.Buster -> counts.buster
            StartCardKind.Arts -> counts.arts
            StartCardKind.Quick -> counts.quick
        }
        return if (line.direction == StartDirection.AtLeast) value >= line.count else value <= line.count
    }

    private fun referenceCondition(condition: CommandStartCondition, counts: Counts): Boolean = when {
        condition.lines.isEmpty() -> counts.total >= 1
        condition.combine == CommandStartCombineMode.And -> condition.lines.all { referenceLine(it, counts) }
        else -> condition.lines.any { referenceLine(it, counts) }
    }

    private fun reference(
        conditions: List<CommandStartCondition>,
        hand: List<CardState>,
        deployed: Map<FieldSlot, TeamSlot>,
        limitReached: Boolean,
    ): CommandStartGate.Result {
        val counts = conditions.map { referenceCounts(hand, deployed[positions[it.position - 1]]) }
        val colours = counts.map { CardColourCounts(it.buster, it.arts, it.quick) }
        val first = conditions.indices.firstOrNull { referenceCondition(conditions[it], counts[it]) }
        return when {
            first != null -> CommandStartGate.Result.Ready(counts[first].total, first, colours[first])

            conditions.none {
                deployed[positions[it.position - 1]] != null
            } -> CommandStartGate.Result.TargetUnavailable

            limitReached -> CommandStartGate.Result.WaitLimitReached

            else -> CommandStartGate.Result.Wait(
                counts.indices.map {
                    CommandStartGate.WaitEntry(counts[it].total, colours[it])
                },
            )
        }
    }

    private fun neverMet(position: Int) = CommandStartCondition(
        position,
        listOf(
            CommandStartLine(StartCardKind.Any, StartDirection.AtLeast, 1),
            CommandStartLine(StartCardKind.Any, StartDirection.AtMost, 0),
        ),
        CommandStartCombineMode.And,
    )

    @Test
    fun `every hand of five cards is counted per position as the design says`() {
        val conditions = listOf(neverMet(1), neverMet(2), neverMet(3))
        val gate = gateOf(conditions)
        val deployments = listOf<Map<FieldSlot, TeamSlot>>(
            mapOf(FieldSlot.A to TeamSlot.A, FieldSlot.B to TeamSlot.B, FieldSlot.C to TeamSlot.C),
            mapOf(FieldSlot.A to TeamSlot.D, FieldSlot.B to TeamSlot.B, FieldSlot.C to TeamSlot.C),
            mapOf(FieldSlot.A to TeamSlot.A),
            mapOf(FieldSlot.A to TeamSlot.Unknown, FieldSlot.B to TeamSlot.B),
        )
        var hands = 0
        multisets(5).forEach { indices ->
            val hand = indices.map { states[it] }
            val parsed = handOf(hand)
            deployments.forEach { deployed ->
                val expected = reference(conditions, hand, deployed, limitReached = false)
                val actual = gate.check(parsed, deployed)
                if (actual != expected) {
                    assertThat("$hand on $deployed -> $actual").isEqualTo("$hand on $deployed -> $expected")
                }
            }
            hands++
        }
        assertThat(hands).isEqualTo(1_086_008)
    }

    @Test
    fun `every card line pair and combine mode is judged as the design says for every target colour mix`() {
        val deployed = mapOf(FieldSlot.A to TeamSlot.A, FieldSlot.B to TeamSlot.B, FieldSlot.C to TeamSlot.C)
        val mixes = (0..5).flatMap { b -> (0..5 - b).flatMap { a -> (0..5 - b - a).map { q -> Triple(b, a, q) } } }
        val hands = mixes.map { (b, a, q) ->
            List(b) { CardState(TeamSlot.A, CardTypeEnum.Buster, false) } +
                List(a) { CardState(TeamSlot.A, CardTypeEnum.Arts, false) } +
                List(q) { CardState(TeamSlot.A, CardTypeEnum.Quick, false) } +
                List(5 - b - a - q) { CardState(TeamSlot.B, CardTypeEnum.Buster, false) }
        }
        val lineLists = listOf(emptyList<CommandStartLine>()) +
            allLines.map { listOf(it) } +
            allLines.flatMap { first -> allLines.map { listOf(first, it) } }
        var judged = 0
        lineLists.forEach { lines ->
            CommandStartCombineMode.entries.forEach { combine ->
                val conditions = listOf(CommandStartCondition(1, lines, combine))
                val gate = gateOf(conditions)
                hands.forEach { hand ->
                    val expected = reference(conditions, hand, deployed, limitReached = false)
                    val actual = gate.check(handOf(hand), deployed)
                    if (actual != expected) {
                        assertThat("$lines $combine $hand -> $actual").isEqualTo("$lines $combine $hand -> $expected")
                    }
                    judged++
                }
            }
        }
        assertThat(judged).isEqualTo((1 + 44 + 44 * 44) * 2 * 56)
    }

    @Test
    fun `up to three conditions pick the first match, stop on empty targets and honour the wait limit`() {
        val lineChoices = listOf(
            emptyList<CommandStartLine>() to CommandStartCombineMode.And,
            listOf(CommandStartLine(StartCardKind.Any, StartDirection.AtLeast, 2)) to CommandStartCombineMode.And,
            listOf(CommandStartLine(StartCardKind.Any, StartDirection.AtMost, 0)) to CommandStartCombineMode.And,
            listOf(
                CommandStartLine(StartCardKind.Buster, StartDirection.AtLeast, 2),
                CommandStartLine(StartCardKind.Quick, StartDirection.AtMost, 1),
            ) to CommandStartCombineMode.And,
            listOf(
                CommandStartLine(StartCardKind.Arts, StartDirection.AtLeast, 3),
                CommandStartLine(StartCardKind.Quick, StartDirection.AtLeast, 2),
            ) to CommandStartCombineMode.Or,
        )
        val single = (1..3).flatMap { position ->
            lineChoices.map { (lines, combine) -> CommandStartCondition(position, lines, combine) }
        }
        val conditionLists = single.map { listOf(it) } +
            single.flatMap { a -> single.map { listOf(a, it) } } +
            single.flatMap { a -> single.flatMap { b -> single.map { listOf(a, b, it) } } }
        val deployments = (0 until 8).map { mask ->
            positions.indices.filter { mask and (1 shl it) != 0 }
                .associate { positions[it] to listOf(TeamSlot.A, TeamSlot.B, TeamSlot.C)[it] }
        }
        val random = Random(1835)
        val hands = List(60) { List(5) { states[random.nextInt(states.size)] } }
        val parsedHands = hands.map { handOf(it) }
        var judged = 0
        conditionLists.forEach { conditions ->
            val unlimited = gateOf(conditions)
            val limited = gateOf(conditions, limit = 1).also { it.recordWaitingTurn() }
            deployments.forEach { deployed ->
                hands.indices.forEach { index ->
                    listOf(unlimited to false, limited to true).forEach { (gate, limitReached) ->
                        val expected = reference(conditions, hands[index], deployed, limitReached)
                        val actual = gate.check(parsedHands[index], deployed)
                        if (actual != expected) {
                            assertThat("$conditions ${hands[index]} $deployed limit=$limitReached -> $actual")
                                .isEqualTo("$conditions ${hands[index]} $deployed limit=$limitReached -> $expected")
                        }
                        judged++
                    }
                }
            }
        }
        assertThat(judged).isEqualTo((15 + 15 * 15 + 15 * 15 * 15) * 8 * 60 * 2)
    }
}
