package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import io.github.fate_grand_automata.scripts.enums.CardTypeEnum
import io.github.fate_grand_automata.scripts.enums.CommandStartCombineMode
import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.scripts.models.CardColourCounts
import io.github.fate_grand_automata.scripts.models.CommandCard
import io.github.fate_grand_automata.scripts.models.CommandStartCondition
import io.github.fate_grand_automata.scripts.models.CommandStartLines
import io.github.fate_grand_automata.scripts.models.EnemyTarget
import io.github.fate_grand_automata.scripts.models.FieldSlot
import io.github.fate_grand_automata.scripts.models.ParsedCard
import io.github.fate_grand_automata.scripts.models.TeamSlot
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.models.battle.CommandPosition
import io.github.fate_grand_automata.scripts.models.battle.PriorityPosition
import io.github.fate_grand_automata.scripts.modules.CommandStartGate
import io.github.fate_grand_automata.scripts.modules.CommandStartPhase
import io.github.fate_grand_automata.scripts.modules.PreCommandTurn
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.mockk.every
import io.mockk.mockk
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CommandStartGateTest {
    private val deployed = mapOf(FieldSlot.A to TeamSlot.A, FieldSlot.B to TeamSlot.B, FieldSlot.C to TeamSlot.C)

    private fun conditionOf(position: Int, required: Int, colours: CardColourCounts, combine: CommandStartCombineMode) =
        CommandStartCondition(
            position,
            CommandStartLines.fromLegacy(required, colours.buster, colours.arts, colours.quick),
            combine,
        )

    private fun gateOf(
        conditions: List<CommandStartCondition>,
        mode: CommandStartMode = CommandStartMode.CardCount,
        limit: Int = 0,
        stun: Boolean = false,
        stunTarget: String = "",
        stunSkip: Int = 1,
        preCommand: String = "",
    ): CommandStartGate {
        val config = mockk<IBattleConfig>()
        every { config.commandStartMode } returns mode
        every { config.commandStartConditions } returns conditions
        every { config.commandStartPreCommand } returns preCommand
        every { config.commandStartMaxTurns } returns limit
        every { config.commandStartStunEnabled } returns stun
        every { config.commandStartStunTarget } returns stunTarget
        every { config.commandStartStunSkip } returns stunSkip
        return CommandStartGate(config)
    }

    private fun gate(
        mode: CommandStartMode = CommandStartMode.CardCount,
        target: Int = 1,
        required: Int = 2,
        limit: Int = 0,
        second: Int? = null,
        secondRequired: Int = 2,
        colours: CardColourCounts = CardColourCounts(),
        combine: CommandStartCombineMode = CommandStartCombineMode.And,
        secondColours: CardColourCounts = CardColourCounts(),
        secondCombine: CommandStartCombineMode = CommandStartCombineMode.And,
        third: Int? = null,
        thirdRequired: Int = 2,
        thirdColours: CardColourCounts = CardColourCounts(),
        thirdCombine: CommandStartCombineMode = CommandStartCombineMode.And,
        stun: Boolean = false,
        stunTarget: String = "",
        stunSkip: Int = 1,
    ) = gateOf(
        listOfNotNull(
            conditionOf(target, required, colours, combine),
            second?.let { conditionOf(it, secondRequired, secondColours, secondCombine) },
            third?.takeIf { second != null }?.let { conditionOf(it, thirdRequired, thirdColours, thirdCombine) },
        ),
        mode,
        limit,
        stun,
        stunTarget,
        stunSkip,
    )

    private fun readyResult(count: Int, profile: Int = 0) =
        CommandStartGate.Result.Ready(count, profile, CardColourCounts(buster = count))

    private fun wait(vararg entries: Pair<Int, CardColourCounts>) = CommandStartGate.Result.Wait(
        entries.map { CommandStartGate.WaitEntry(it.first, it.second) },
    )

    private fun waitResult(count: Int, second: Int? = null) = CommandStartGate.Result.Wait(
        listOfNotNull(
            CommandStartGate.WaitEntry(count, CardColourCounts(buster = count)),
            second?.let { CommandStartGate.WaitEntry(it, CardColourCounts(buster = it)) },
        ),
    )

    private fun hand(count: Int) = CommandCard.Face.list.mapIndexed { index, card ->
        ParsedCard(card, if (index < count) TeamSlot.A else TeamSlot.B, null, CardTypeEnum.Buster)
    }

    @Test
    fun `threshold accepts at least the requested number`() {
        val gate = gate()
        for (count in 0..5) {
            val expected = if (count < 2) waitResult(count) else readyResult(count)
            assertThat(gate.check(hand(count), deployed)).isEqualTo(expected)
        }
    }

    @Test
    fun `counts the selected party slot instead of a card position`() {
        val gate = gate(target = 2, required = 3)
        assertThat(gate.check(hand(2), deployed)).isEqualTo(readyResult(3))
    }

    @Test
    fun `stunned target cards cannot satisfy the condition`() {
        val cards = hand(2).toMutableList()
        cards[0] = cards[0].copy(isStunned = true, type = CardTypeEnum.Unknown)
        assertThat(gate().check(cards, deployed)).isEqualTo(waitResult(1))
    }

    @Test
    fun `an unknown card that would have met the condition does not count`() {
        for (card in listOf(
            hand(2)[0].copy(servant = TeamSlot.Unknown),
            hand(2)[0].copy(type = CardTypeEnum.Unknown),
        )) {
            val cards = hand(2).toMutableList().also { it[0] = card }
            assertThat(gate().check(cards, deployed)).isEqualTo(waitResult(1))
        }
    }

    @Test
    fun `a met condition among the recognised cards is ready with an unknown card in the hand`() {
        val cards = hand(3).toMutableList().also { it[4] = it[4].copy(servant = TeamSlot.Unknown) }
        assertThat(gate().check(cards, deployed)).isEqualTo(readyResult(3))
    }

    @Test
    fun `an unknown type card with a known servant is not counted in colours either`() {
        val gate = gate(required = 0, colours = CardColourCounts(buster = 2))
        val cards = hand(2).toMutableList().also { it[0] = it[0].copy(type = CardTypeEnum.Unknown) }
        assertThat(gate.check(cards, deployed)).isEqualTo(
            wait(1 to CardColourCounts(buster = 1)),
        )
    }

    @Test
    fun `stunned unknown cards are not reported as unrecognised and stay excluded`() {
        val cards = hand(2).toMutableList().also {
            it[0] = it[0].copy(isStunned = true, servant = TeamSlot.Unknown, type = CardTypeEnum.Unknown)
        }
        val gate = gate()
        assertThat(gate.unrecognised(cards)).isEqualTo(emptyList())
        assertThat(gate.check(cards, deployed)).isEqualTo(waitResult(1))
    }

    @Test
    fun `unrecognised lists only non stunned unknown cards`() {
        val cards = hand(2).toMutableList().also { it[0] = it[0].copy(servant = TeamSlot.Unknown) }
        assertThat(gate().unrecognised(cards)).isEqualTo(listOf(cards[0]))
    }

    @Test
    fun `unknown cards still count waiting turns up to the limit`() {
        val gate = gate(limit = 1)
        val cards = hand(2).map { it.copy(servant = TeamSlot.Unknown) }
        assertThat(gate.check(cards, deployed)).isEqualTo(waitResult(0))
        gate.recordWaitingTurn()
        assertThat(gate.check(cards, deployed)).isEqualTo(CommandStartGate.Result.WaitLimitReached)
    }

    @Test
    fun `incomplete or duplicate hands cannot be counted`() {
        assertThat(gate().check(hand(2).take(4), deployed)).isEqualTo(CommandStartGate.Result.RecognitionFailed)
        assertThat(gate().check(List(5) { hand(2)[0] }, deployed)).isEqualTo(CommandStartGate.Result.RecognitionFailed)
    }

    @Test
    fun `an empty field makes every target unavailable`() {
        assertThat(gate().check(hand(2), emptyMap())).isEqualTo(CommandStartGate.Result.TargetUnavailable)
    }

    @Test
    fun `a servant swapped into the position is judged by its own cards`() {
        val swapped = mapOf(FieldSlot.A to TeamSlot.D, FieldSlot.B to TeamSlot.B, FieldSlot.C to TeamSlot.C)
        assertThat(gate().check(dualHand(0, 5), swapped)).isEqualTo(waitResult(0))
        val cards = hand(2).map { if (it.servant == TeamSlot.A) it.copy(servant = TeamSlot.D) else it }
        assertThat(gate().check(cards, swapped)).isEqualTo(readyResult(2))
    }

    @Test
    fun `a condition on a later position follows a swap done before the check`() {
        val swapped = mapOf(FieldSlot.A to TeamSlot.A, FieldSlot.B to TeamSlot.B, FieldSlot.C to TeamSlot.D)
        val cards = dualHand(0, 0).mapIndexed { index, card ->
            if (index < 2) card.copy(servant = TeamSlot.D) else card.copy(servant = TeamSlot.A)
        }
        assertThat(gate(target = 3).check(cards, swapped)).isEqualTo(readyResult(2))
        assertThat(gate(target = 3).check(cards, deployed)).isEqualTo(waitResult(0))
    }

    @Test
    fun `limit counts skipped attacks and still allows a ready hand after the last skip`() {
        val gate = gate(limit = 2)
        repeat(2) {
            assertThat(gate.check(hand(1), deployed)).isEqualTo(waitResult(1))
            gate.recordWaitingTurn()
        }
        assertThat(gate.check(hand(1), deployed)).isEqualTo(CommandStartGate.Result.WaitLimitReached)
        assertThat(gate.check(hand(2), deployed)).isEqualTo(readyResult(2))
    }

    @Test
    fun `unlimited waiting does not latch and can cross waves`() {
        val gate = gate()
        repeat(100) {
            assertThat(gate.check(hand(0), deployed)).isEqualTo(waitResult(0))
            gate.recordWaitingTurn()
        }
        assertTrue(gate.isWaiting)
        gate.startAt(2, 4)
        assertFalse(gate.isWaiting)
        assertThat(gate.position(2, 4)).isEqualTo(CommandPosition(0, 0))
    }

    @Test
    fun `delayed command resets the turn offset on subsequent waves`() {
        val gate = gate()
        gate.startAt(1, 2)
        assertThat(gate.position(1, 2)).isEqualTo(CommandPosition(0, 0))
        assertThat(gate.position(1, 3)).isEqualTo(CommandPosition(0, 1))
        assertThat(gate.position(2, 0)).isEqualTo(CommandPosition(1, 0))
        assertThat(gate.position(2, 1)).isEqualTo(CommandPosition(1, 1))
        assertFalse(gate.isWaiting)
    }

    @Test
    fun `basic mode has no gate or offsets`() {
        val gate = gate(mode = CommandStartMode.Basic)
        assertFalse(gate.isWaiting)
        assertThat(gate.position(2, 4)).isEqualTo(CommandPosition(2, 4))
    }

    @Test
    fun `new quest resets the latch and skipped turns`() {
        val gate = gate()
        gate.recordWaitingTurn()
        gate.startAt(1, 2)
        gate.nextRun()
        assertTrue(gate.isWaiting)
        assertThat(gate.waitingTurns).isEqualTo(0)
        gate.startAt(0, 0)
        assertThat(gate.position(0, 0)).isEqualTo(CommandPosition(0, 0))
    }

    @Test
    fun `actual turn statistics stay independent of command turns`() {
        val state = BattleState()
        state.nextStage()
        repeat(3) { state.nextTurn() }
        state.commandPosition = CommandPosition(0, 0)
        assertThat(state.turn).isEqualTo(2)
        assertThat(state.commandTurn).isEqualTo(0)
        state.nextRun()
        assertThat(state.minTurnsPerRun).isEqualTo(3)
        assertThat(state.commandPosition).isEqualTo(null)
    }

    @Test
    fun `stun target codes map to every enemy layout and an empty code means none`() {
        assertThat(gate(stun = true, stunTarget = "1").stunTarget).isEqualTo(EnemyTarget.A)
        assertThat(gate(stun = true, stunTarget = "2").stunTarget).isEqualTo(EnemyTarget.B)
        assertThat(gate(stun = true, stunTarget = "3").stunTarget).isEqualTo(EnemyTarget.C)
        assertThat(gate(stun = true, stunTarget = "").stunTarget).isEqualTo(null)
        assertThat(gate(stun = true, stunTarget = "5").stunTarget).isEqualTo(EnemyTarget.SixTopMiddle)
        assertThat(gate(stun = true, stunTarget = "R").stunTarget).isEqualTo(EnemyTarget.RaidBoss)
    }

    @Test
    fun `an unknown stun target code counts as none`() {
        for (value in listOf("Z", "0", "10", "t5", " 5", "a")) {
            val gate = gate(stun = true, stunTarget = value)
            assertTrue(gate.stunEnabled)
            assertThat(gate.stunTarget).isEqualTo(null)
        }
    }

    @Test
    fun `stun is never enabled in basic mode or with the switch off`() {
        assertFalse(gate(mode = CommandStartMode.Basic, stun = true, stunTarget = "2").shouldStunNow)
        assertThat(gate(mode = CommandStartMode.Basic, stun = true, stunTarget = "2").stunTarget).isEqualTo(null)
        assertFalse(gate(stun = false, stunTarget = "2").shouldStunNow)
    }

    @Test
    fun `a stored stun skip below one counts as one`() {
        for (value in listOf(0, -3, Int.MIN_VALUE)) {
            val gate = gate(stun = true, stunSkip = value)
            assertThat(gate.stunSkip).isEqualTo(1)
            assertTrue(gate.shouldStunNow)
        }
    }

    @Test
    fun `stun skip two is due only on the second skipped turn of a run`() {
        val gate = gate(stun = true, stunSkip = 2)
        assertFalse(gate.shouldStunNow)
        gate.recordWaitingTurn()
        assertTrue(gate.shouldStunNow)
        gate.recordWaitingTurn()
        assertFalse(gate.shouldStunNow)
        gate.nextRun()
        assertFalse(gate.shouldStunNow)
        gate.recordWaitingTurn()
        assertTrue(gate.shouldStunNow)
    }

    @Test
    fun `stun is due only on the first skipped turn of a run`() {
        val gate = gate(stun = true)
        assertTrue(gate.shouldStunNow)
        gate.recordWaitingTurn()
        assertFalse(gate.shouldStunNow)
        gate.nextRun()
        assertTrue(gate.shouldStunNow)
        gate.startAt(0, 0)
        assertFalse(gate.shouldStunNow)
    }

    @Test
    fun `zero colour minimums leave count as the only rule in both modes`() {
        for (mode in CommandStartCombineMode.entries) {
            for (count in 0..5) {
                val expected = if (count < 2) waitResult(count) else readyResult(count)
                assertThat(gate(combine = mode).check(hand(count), deployed)).isEqualTo(expected)
            }
        }
    }

    @Test
    fun `AND requires the count and every active colour`() {
        val gate = gate(required = 3, colours = CardColourCounts(buster = 1, arts = 1))
        assertThat(gate.check(hand(3), deployed)).isEqualTo(waitResult(3))
        val mixed = hand(3).mapIndexed { index, card -> if (index == 0) card.copy(type = CardTypeEnum.Arts) else card }
        assertThat(
            gate.check(mixed, deployed),
        ).isEqualTo(CommandStartGate.Result.Ready(3, colours = CardColourCounts(2, 1)))
        val tooFew = mixed.mapIndexed { index, card -> if (index == 2) card.copy(servant = TeamSlot.B) else card }
        assertThat(
            gate.check(tooFew, deployed),
        ).isEqualTo(wait(2 to CardColourCounts(1, 1)))
    }

    @Test
    fun `OR accepts count alone or any active colour alone`() {
        val gate =
            gate(
                required = 3,
                colours = CardColourCounts(buster = 2, arts = 1, quick = 1),
                combine = CommandStartCombineMode.Or,
            )
        assertThat(gate.check(hand(3), deployed)).isEqualTo(readyResult(3))
        assertThat(gate.check(hand(1), deployed)).isEqualTo(waitResult(1))
        for (type in listOf(CardTypeEnum.Arts, CardTypeEnum.Quick)) {
            val cards = hand(1).mapIndexed { index, card -> if (index == 0) card.copy(type = type) else card }
            val result = gate.check(cards, deployed) as CommandStartGate.Result.Ready
            assertThat(result.count).isEqualTo(1)
        }
        val countOnly = hand(3).map { it.copy(type = CardTypeEnum.Quick) }
        assertThat(
            (
                gate(required = 3, colours = CardColourCounts(buster = 1), combine = CommandStartCombineMode.Or)
                    .check(countOnly, deployed) as CommandStartGate.Result.Ready
                ).count,
        ).isEqualTo(3)
    }

    @Test
    fun `only target colours count and stunned target colours are excluded`() {
        val gate = gate(required = 5, colours = CardColourCounts(arts = 1), combine = CommandStartCombineMode.Or)
        val otherArts = hand(1).map { if (it.servant == TeamSlot.B) it.copy(type = CardTypeEnum.Arts) else it }
        assertThat(gate.check(otherArts, deployed)).isEqualTo(waitResult(1))
        val stunned = otherArts.mapIndexed { index, card ->
            if (index == 0) card.copy(type = CardTypeEnum.Arts, isStunned = true) else card
        }
        assertThat(gate.check(stunned, deployed)).isEqualTo(waitResult(0))
    }

    @Test
    fun `count one AND Buster one is equivalent to having a usable target Buster`() {
        for (count in 0..5) {
            for (buster in 0..count) {
                val cards = hand(count).mapIndexed { index, card ->
                    if (index in buster until count) card.copy(type = CardTypeEnum.Arts) else card
                }
                val result = gate(required = 1, colours = CardColourCounts(buster = 1)).check(cards, deployed)
                assertThat(result is CommandStartGate.Result.Ready).isEqualTo(buster > 0)
            }
        }
    }

    @Test
    fun `secondary colours and combine mode are independent and primary wins a tie`() {
        val gate = gate(
            required = 2,
            colours = CardColourCounts(arts = 1),
            second = 2,
            secondRequired = 5,
            secondColours = CardColourCounts(quick = 1),
            secondCombine = CommandStartCombineMode.Or,
        )
        val cards = dualHand(2, 1).map { if (it.servant == TeamSlot.B) it.copy(type = CardTypeEnum.Quick) else it }
        assertThat(
            gate.check(cards, deployed),
        ).isEqualTo(CommandStartGate.Result.Ready(1, 1, CardColourCounts(quick = 1)))
        val both = cards.mapIndexed { index, card -> if (index == 0) card.copy(type = CardTypeEnum.Arts) else card }
        assertThat(gate.check(both, deployed)).isEqualTo(CommandStartGate.Result.Ready(2, 0, CardColourCounts(1, 1)))
    }

    @Test
    fun `secondary AND requires all colours and reports both targets while waiting`() {
        val gate =
            gate(required = 5, second = 2, secondRequired = 2, secondColours = CardColourCounts(arts = 1, quick = 1))
        val cards = dualHand(1, 2).mapIndexed { index, card ->
            if (index ==
                1
            ) {
                card.copy(type = CardTypeEnum.Arts)
            } else {
                card
            }
        }
        assertThat(gate.check(cards, deployed)).isEqualTo(
            wait(1 to CardColourCounts(1), 2 to CardColourCounts(1, 1)),
        )
        val ready = cards.mapIndexed { index, card -> if (index == 2) card.copy(type = CardTypeEnum.Quick) else card }
        assertThat(
            gate.check(ready, deployed),
        ).isEqualTo(CommandStartGate.Result.Ready(2, 1, CardColourCounts(0, 1, 1)))
    }

    @Test
    fun `imported colour minimums are bounded to zero through five`() {
        val cards = hand(5).map { it.copy(type = CardTypeEnum.Arts) }
        assertThat(gate(colours = CardColourCounts(-1, 99, -4)).check(cards, deployed))
            .isEqualTo(CommandStartGate.Result.Ready(5, colours = CardColourCounts(arts = 5)))
        assertThat(
            gate(second = 2, required = 5, secondColours = CardColourCounts(99, -1, -4))
                .check(dualHand(0, 5), deployed),
        ).isEqualTo(readyResult(5, 1))
    }

    private fun dualHand(a: Int, b: Int) = CommandCard.Face.list.mapIndexed { index, card ->
        ParsedCard(
            card,
            when {
                index < a -> TeamSlot.A
                index < a + b -> TeamSlot.B
                else -> TeamSlot.C
            },
            null,
            CardTypeEnum.Buster,
        )
    }

    @Test
    fun `two conditions choose first second or wait from the same hand`() {
        val gate = gate(second = 2)
        assertThat(gate.check(dualHand(2, 1), deployed)).isEqualTo(readyResult(2, 0))
        assertThat(gate.check(dualHand(1, 2), deployed)).isEqualTo(readyResult(2, 1))
        assertThat(gate.check(dualHand(2, 2), deployed)).isEqualTo(readyResult(2, 0))
        assertThat(gate.check(dualHand(1, 1), deployed)).isEqualTo(waitResult(1, 1))
    }

    @Test
    fun `first condition wins even if second has more cards`() {
        assertThat(gate(second = 2).check(dualHand(2, 3), deployed))
            .isEqualTo(readyResult(2, 0))
    }

    @Test
    fun `thresholds are independent`() {
        val gate = gate(required = 3, second = 2, secondRequired = 2)
        assertThat(gate.check(dualHand(2, 2), deployed)).isEqualTo(readyResult(2, 1))
        assertThat(gate.check(dualHand(3, 2), deployed)).isEqualTo(readyResult(3, 0))
    }

    @Test
    fun `surviving second target can start after the first dies`() {
        assertThat(gate(second = 2).check(dualHand(0, 2), mapOf(FieldSlot.B to TeamSlot.B, FieldSlot.C to TeamSlot.C)))
            .isEqualTo(readyResult(2, 1))
    }

    @Test
    fun `surviving first target can start after the second dies`() {
        assertThat(gate(second = 2).check(dualHand(2, 0), mapOf(FieldSlot.A to TeamSlot.A, FieldSlot.C to TeamSlot.C)))
            .isEqualTo(readyResult(2, 0))
    }

    @Test
    fun `both missing targets stop instead of waiting forever`() {
        assertThat(gate(second = 2).check(dualHand(0, 0), emptyMap()))
            .isEqualTo(CommandStartGate.Result.TargetUnavailable)
    }

    @Test
    fun `the same position can start several conditions in order`() {
        val gate = gate(second = 1, secondRequired = 1)
        assertThat(gate.check(dualHand(1, 0), deployed)).isEqualTo(readyResult(1, 1))
        assertThat(gate.check(dualHand(2, 0), deployed)).isEqualTo(readyResult(2, 0))
    }

    @Test
    fun `second selection latches and resets on the next quest`() {
        val gate = gate(second = 2)
        gate.startAt(1, 2, 1)
        assertThat(gate.selectedProfile).isEqualTo(1)
        assertFalse(gate.isWaiting)
        assertThat(gate.position(1, 3)).isEqualTo(CommandPosition(0, 1))
        gate.nextRun()
        assertTrue(gate.isWaiting)
        assertThat(gate.selectedProfile).isEqualTo(null)
    }

    private fun typed(count: Int, type: CardTypeEnum) = hand(count).map { it.copy(type = type) }

    @Test
    fun `count zero with Buster two under AND needs only two Busters`() {
        val gate = gate(required = 0, colours = CardColourCounts(buster = 2))
        assertThat(gate.check(typed(2, CardTypeEnum.Buster), deployed)).isEqualTo(readyResult(2))
        assertThat(gate.check(typed(3, CardTypeEnum.Arts), deployed))
            .isEqualTo(wait(3 to CardColourCounts(arts = 3)))
    }

    @Test
    fun `count zero with Buster two OR Quick two accepts either colour`() {
        val gate =
            gate(required = 0, colours = CardColourCounts(buster = 2, quick = 2), combine = CommandStartCombineMode.Or)
        assertThat(gate.check(typed(2, CardTypeEnum.Quick), deployed))
            .isEqualTo(CommandStartGate.Result.Ready(2, 0, CardColourCounts(quick = 2)))
        assertThat(gate.check(typed(2, CardTypeEnum.Buster), deployed)).isEqualTo(readyResult(2))
        assertThat(gate.check(typed(3, CardTypeEnum.Arts), deployed))
            .isEqualTo(wait(3 to CardColourCounts(arts = 3)))
    }

    @Test
    fun `all rules zero falls back to Any one`() {
        val gate = gate(required = 0)
        assertThat(gate.check(hand(0), deployed)).isEqualTo(waitResult(0))
        assertThat(gate.check(hand(1), deployed)).isEqualTo(readyResult(1))
    }

    @Test
    fun `Any three with Buster two under AND still needs both`() {
        val gate = gate(required = 3, colours = CardColourCounts(buster = 2))
        assertThat(gate.check(hand(2), deployed)).isEqualTo(waitResult(2))
        assertThat(gate.check(hand(3), deployed)).isEqualTo(readyResult(3))
    }

    private fun triHand(a: Int, b: Int) = CommandCard.Face.list.mapIndexed { index, card ->
        ParsedCard(
            card,
            when {
                index < a -> TeamSlot.A
                index < a + b -> TeamSlot.B
                else -> TeamSlot.C
            },
            null,
            CardTypeEnum.Buster,
        )
    }

    @Test
    fun `third target meeting alone is ready with profile index 2`() {
        val gate = gate(required = 5, second = 2, secondRequired = 5, third = 3, thirdRequired = 2)
        assertThat(gate.check(triHand(2, 2), deployed)).isEqualTo(
            wait(2 to CardColourCounts(2), 2 to CardColourCounts(2), 1 to CardColourCounts(1)),
        )
        assertThat(gate.check(triHand(2, 1), deployed)).isEqualTo(readyResult(2, 2))
    }

    @Test
    fun `targets 1 and 3 both meeting pick index 0 and 2 and 3 pick index 1`() {
        val first = gate(required = 1, second = 2, secondRequired = 5, third = 3, thirdRequired = 1)
        assertThat(first.check(triHand(1, 1), deployed)).isEqualTo(readyResult(1, 0))
        val second = gate(required = 5, second = 2, secondRequired = 1, third = 3, thirdRequired = 1)
        assertThat(second.check(triHand(1, 1), deployed)).isEqualTo(readyResult(1, 1))
    }

    @Test
    fun `an empty position still lets a later condition start`() {
        val gate = gate(target = 1, second = 2, third = 3)
        val onlyThird: Map<FieldSlot, TeamSlot> = mapOf(FieldSlot.C to TeamSlot.C)
        assertThat(gate.check(triHand(4, 0), onlyThird)).isEqualTo(
            wait(0 to CardColourCounts(), 0 to CardColourCounts(), 1 to CardColourCounts(1)),
        )
        assertThat(gate.check(triHand(3, 0), onlyThird)).isEqualTo(readyResult(2, 2))
        assertThat(gate.check(triHand(1, 1), emptyMap())).isEqualTo(CommandStartGate.Result.TargetUnavailable)
    }

    @Test
    fun `third condition and basic mode keep only the first condition outside card count mode`() {
        assertThat(gate(third = 3).conditions.size).isEqualTo(1)
        assertThat(gate(mode = CommandStartMode.Basic, second = 2, third = 3).conditions.size).isEqualTo(1)
        assertThat(gate(second = 2, third = 3).conditions.size).isEqualTo(3)
    }

    @Test
    fun `third target wait limit behaves like the others and startAt validates index 2`() {
        val gate = gate(required = 5, second = 2, secondRequired = 5, third = 3, thirdRequired = 5, limit = 1)
        assertThat(gate.check(triHand(1, 1), deployed)).isInstanceOf(CommandStartGate.Result.Wait::class)
        gate.recordWaitingTurn()
        assertThat(gate.check(triHand(1, 1), deployed)).isEqualTo(CommandStartGate.Result.WaitLimitReached)
        gate.startAt(0, 0, 2)
        assertThat(gate.selectedProfile).isEqualTo(2)
        assertFailsWith<IllegalArgumentException> { gate(second = 2).startAt(0, 0, 2) }
    }

    private fun lined(vararg texts: String, combine: CommandStartCombineMode = CommandStartCombineMode.And) =
        texts.mapIndexed { index, text ->
            CommandStartCondition(index % 3 + 1, CommandStartLines.parse(text), combine)
        }

    @Test
    fun `any number of conditions are judged in order and the fourth can start`() {
        val gate = gateOf(lined("Any>=5", "Any>=5", "Any>=5", "Any>=1"))
        assertThat(gate.check(hand(1), deployed)).isEqualTo(readyResult(1, 3))
        assertThat(gate.check(dualHand(0, 2), deployed)).isEqualTo(
            wait(
                0 to CardColourCounts(),
                2 to CardColourCounts(buster = 2),
                3 to CardColourCounts(buster = 3),
                0 to CardColourCounts(),
            ),
        )
    }

    @Test
    fun `an empty position matches at most lines and never at least lines`() {
        val field = mapOf<FieldSlot, TeamSlot>(FieldSlot.A to TeamSlot.A, FieldSlot.B to TeamSlot.B)
        val atMost = CommandStartCondition(3, CommandStartLines.parse("Any<=0"), CommandStartCombineMode.And)
        val atLeast = CommandStartCondition(3, CommandStartLines.parse("Any>=1"), CommandStartCombineMode.And)
        assertThat(gateOf(listOf(atMost)).check(hand(2), field)).isEqualTo(
            CommandStartGate.Result.Ready(0, 0, CardColourCounts()),
        )
        assertThat(gateOf(listOf(atLeast)).check(hand(2), field)).isEqualTo(CommandStartGate.Result.TargetUnavailable)
    }

    @Test
    fun `an at least only condition counts usable cards as before even with a stunned card`() {
        val stunned = hand(3).mapIndexed { index, card ->
            if (index == 0) card.copy(isStunned = true, type = CardTypeEnum.Unknown) else card
        }
        assertThat(gateOf(lined("Any>=2")).check(stunned, deployed)).isEqualTo(readyResult(2))
    }

    @Test
    fun `a range matches only inside the range`() {
        val gate = gateOf(lined("B>=1;B<=2"))
        assertThat(gate.check(hand(0), deployed)).isInstanceOf(CommandStartGate.Result.Wait::class)
        assertThat(gate.check(hand(2), deployed)).isInstanceOf(CommandStartGate.Result.Ready::class)
        assertThat(gate.check(hand(3), deployed)).isInstanceOf(CommandStartGate.Result.Wait::class)
    }

    @Test
    fun `no pre command starts judging at once and a blank one is ignored`() {
        assertThat(gate().phase).isEqualTo(CommandStartPhase.Waiting)
        assertThat(gateOf(lined("Any>=1"), preCommand = "  ").phase).isEqualTo(CommandStartPhase.Waiting)
        assertThat(gateOf(lined("Any>=1"), mode = CommandStartMode.Basic, preCommand = "a").phase)
            .isEqualTo(CommandStartPhase.Started)
    }

    @Test
    fun `the pre command attacks before its last turn then skills and judges on it`() {
        val gate = gateOf(lined("Any>=1"), preCommand = "a,b")
        assertThat(gate.phase).isEqualTo(CommandStartPhase.PreCommand)
        assertThat(gate.planPreCommandTurn(0, 0)).isEqualTo(PreCommandTurn.Attack)
        assertFalse(gate.isJudging)
        assertThat(gate.planPreCommandTurn(0, 1)).isEqualTo(PreCommandTurn.SkillsThenJudge)
        assertTrue(gate.isJudging)
        assertThat(gate.phase).isEqualTo(CommandStartPhase.Waiting)
    }

    @Test
    fun `a wave change past the pre command judges without running it`() {
        val gate = gateOf(lined("Any>=1"), preCommand = "a,b,#,c")
        assertThat(gate.planPreCommandTurn(0, 0)).isEqualTo(PreCommandTurn.Attack)
        assertThat(gate.planPreCommandTurn(2, 0)).isEqualTo(PreCommandTurn.JudgeOnly)
        assertTrue(gate.isJudging)
    }

    @Test
    fun `a later turn of the last pre command wave judges without running it`() {
        val gate = gateOf(lined("Any>=1"), preCommand = "a")
        assertThat(gate.planPreCommandTurn(0, 1)).isEqualTo(PreCommandTurn.JudgeOnly)
    }

    @Test
    fun `a trailing turn pass moves the first judgement to the next turn`() {
        val gate = gateOf(lined("Any>=1"), preCommand = "a,")
        assertThat(gate.planPreCommandTurn(0, 0)).isEqualTo(PreCommandTurn.Attack)
        assertFalse(gate.isJudging)
        assertThat(gate.planPreCommandTurn(0, 1)).isEqualTo(PreCommandTurn.SkillsThenJudge)
        assertTrue(gate.isJudging)
    }

    @Test
    fun `a trailing wave pass attacks through the wave and judges on the first turn of the next wave`() {
        val gate = gateOf(lined("Any>=1"), preCommand = "a,#,")
        assertThat(gate.planPreCommandTurn(0, 0)).isEqualTo(PreCommandTurn.Attack)
        assertThat(gate.planPreCommandTurn(0, 1)).isEqualTo(PreCommandTurn.Attack)
        assertThat(gate.planPreCommandTurn(0, 2)).isEqualTo(PreCommandTurn.Attack)
        assertFalse(gate.isJudging)
        assertThat(gate.planPreCommandTurn(1, 0)).isEqualTo(PreCommandTurn.SkillsThenJudge)
        assertTrue(gate.isJudging)
    }

    @Test
    fun `a pre command of passes only is kept and judges after them`() {
        val gate = gateOf(lined("Any>=1"), preCommand = ",")
        assertThat(gate.phase).isEqualTo(CommandStartPhase.PreCommand)
        assertThat(gate.planPreCommandTurn(0, 0)).isEqualTo(PreCommandTurn.Attack)
        assertThat(gate.planPreCommandTurn(0, 1)).isEqualTo(PreCommandTurn.SkillsThenJudge)
    }

    @Test
    fun `a wave that ends before a trailing pass judges on the next card screen without the pre command`() {
        val gate = gateOf(lined("Any>=1"), preCommand = "a,b,")
        assertThat(gate.planPreCommandTurn(0, 0)).isEqualTo(PreCommandTurn.Attack)
        assertThat(gate.planPreCommandTurn(1, 0)).isEqualTo(PreCommandTurn.JudgeOnly)
        assertTrue(gate.isJudging)
    }

    @Test
    fun `the priority entry follows the actual position during the pre command`() {
        val gate = gateOf(lined("Any>=1"), preCommand = "a,#,b,")
        gate.planPreCommandTurn(0, 0)
        assertThat(gate.priorityPosition(0, 1)).isEqualTo(PriorityPosition(0, 0))
        gate.planPreCommandTurn(0, 1)
        assertThat(gate.priorityPosition(0, 2)).isEqualTo(PriorityPosition(0, 1))
        gate.planPreCommandTurn(1, 0)
        assertThat(gate.priorityPosition(1, 3)).isEqualTo(PriorityPosition(1, 2))
    }

    @Test
    fun `the priority entry stays at the first judgement while waiting even across a wave`() {
        val gate = gateOf(lined("Any>=1"), preCommand = "a,")
        gate.planPreCommandTurn(0, 0)
        gate.planPreCommandTurn(0, 1)
        gate.markJudgingTurn(0, 2)
        assertThat(gate.priorityPosition(0, 2)).isEqualTo(PriorityPosition(0, 1))
        gate.recordWaitingTurn()
        gate.markJudgingTurn(0, 3)
        assertThat(gate.priorityPosition(0, 3)).isEqualTo(PriorityPosition(0, 1))
        gate.recordWaitingTurn()
        gate.markJudgingTurn(1, 4)
        assertThat(gate.priorityPosition(1, 4)).isEqualTo(PriorityPosition(0, 1))
    }

    @Test
    fun `after a match the priority entry continues from the first judgement and drops waiting turns`() {
        val gate = gateOf(lined("Any>=1"), preCommand = "a,#,b,")
        gate.planPreCommandTurn(0, 0)
        gate.planPreCommandTurn(1, 0)
        gate.planPreCommandTurn(1, 1)
        gate.markJudgingTurn(1, 3)
        gate.recordWaitingTurn()
        gate.markJudgingTurn(2, 4)
        gate.startAt(2, 0, 0, 4)
        assertThat(gate.priorityPosition(2, 4)).isEqualTo(PriorityPosition(1, 2))
        assertThat(gate.priorityPosition(2, 5)).isEqualTo(PriorityPosition(1, 3))
        assertThat(gate.priorityPosition(3, 6)).isEqualTo(PriorityPosition(2, 4))
    }

    @Test
    fun `without a pre command the priority entry starts at the match as before`() {
        val gate = gateOf(lined("Any>=1"))
        gate.markJudgingTurn(0, 1)
        assertThat(gate.priorityPosition(0, 1)).isEqualTo(PriorityPosition(0, 0))
        gate.recordWaitingTurn()
        gate.markJudgingTurn(0, 2)
        gate.startAt(0, 1, 0, 2)
        assertThat(gate.priorityPosition(0, 2)).isEqualTo(PriorityPosition(0, 0))
        assertThat(gate.priorityPosition(0, 3)).isEqualTo(PriorityPosition(0, 1))
        assertThat(gate.priorityPosition(1, 4)).isEqualTo(PriorityPosition(1, 2))
        gate.nextRun()
        gate.markJudgingTurn(0, 1)
        gate.startAt(0, 0, 0, 1)
        assertThat(gate.priorityPosition(0, 1)).isEqualTo(PriorityPosition(0, 0))
    }

    @Test
    fun `basic mode priority entry is the actual wave and run turn`() {
        val gate = gateOf(lined("Any>=1"), mode = CommandStartMode.Basic)
        assertThat(gate.priorityPosition(0, 1)).isEqualTo(PriorityPosition(0, 0))
        assertThat(gate.priorityPosition(1, 3)).isEqualTo(PriorityPosition(1, 2))
    }

    @Test
    fun `next run restores the pre command and the stun count starts at the first judgement`() {
        val gate = gateOf(lined("Any>=1"), preCommand = "a", stun = true, stunSkip = 1)
        assertFalse(gate.shouldStunNow)
        gate.planPreCommandTurn(0, 0)
        assertTrue(gate.shouldStunNow)
        gate.nextRun()
        assertThat(gate.phase).isEqualTo(CommandStartPhase.PreCommand)
        assertFalse(gate.shouldStunNow)
    }

    @Test
    fun `an unusable card of the target is not counted and the at most condition is still judged`() {
        val stunned = hand(2).mapIndexed { index, card ->
            if (index == 0) unusable(card) else card
        }
        assertThat(gateOf(lined("B<=5", "Any>=1")).check(stunned, deployed)).isEqualTo(readyResult(1))
        assertThat(gateOf(lined("B<=1")).check(stunned, deployed)).isEqualTo(readyResult(1))
        assertThat(gateOf(lined("B<=0")).check(stunned, deployed)).isEqualTo(waitResult(1))
    }

    @Test
    fun `a stunned card with an unknown servant is not the target's card`() {
        val cards = hand(2).mapIndexed { index, card ->
            if (index ==
                0
            ) {
                card.copy(servant = TeamSlot.Unknown, isStunned = true, type = CardTypeEnum.Unknown)
            } else {
                card
            }
        }
        assertThat(gateOf(lined("B<=1")).check(cards, deployed)).isEqualTo(readyResult(1))
    }

    @Test
    fun `an unrecognised card is not the target's card`() {
        val cards = hand(0).mapIndexed { index, card ->
            if (index == 0) card.copy(servant = TeamSlot.Unknown, type = CardTypeEnum.Unknown) else card
        }
        assertThat(gateOf(lined("Q<=0")).check(cards, deployed)).isEqualTo(readyResult(0))
    }

    @Test
    fun `a position whose servant is unknown counts as holding no cards`() {
        val field = mapOf<FieldSlot, TeamSlot>(FieldSlot.A to TeamSlot.Unknown, FieldSlot.B to TeamSlot.B)
        val cards = hand(2).mapIndexed { index, card ->
            if (index < 2) card.copy(servant = TeamSlot.Unknown) else card
        }
        assertThat(gateOf(lined("Any<=0")).check(cards, field)).isEqualTo(readyResult(0))
        assertThat(gateOf(lined("Any>=1")).check(cards, field)).isEqualTo(waitResult(0))
    }

    @Test
    fun `five unusable or unrecognised cards meet a zero card condition`() {
        val cards = hand(3).mapIndexed { index, card -> if (index < 3) unusable(card) else unread(card) }
        assertThat(gateOf(lined("Any<=0")).check(cards, deployed)).isEqualTo(readyResult(0))
        assertThat(gateOf(lined("Any>=1")).check(cards, deployed)).isEqualTo(waitResult(0))
    }

    @Test
    fun `a target card whose colour was not read is not counted`() {
        val cards = hand(2).mapIndexed { index, card ->
            if (index ==
                0
            ) {
                card.copy(type = CardTypeEnum.Unknown)
            } else {
                card
            }
        }
        assertThat(gateOf(lined("Any<=1")).check(cards, deployed)).isEqualTo(readyResult(1))
        assertThat(gateOf(lined("Any>=2")).check(cards, deployed)).isEqualTo(waitResult(1))
    }

    @Test
    fun `a card whose servant was not read is not counted even with its colour read`() {
        val cards = hand(2).mapIndexed { index, card ->
            if (index ==
                0
            ) {
                card.copy(servant = TeamSlot.Unknown)
            } else {
                card
            }
        }
        assertThat(gateOf(lined("B<=1")).check(cards, deployed)).isEqualTo(readyResult(1))
    }

    private fun unusable(card: ParsedCard) = card.copy(isStunned = true, type = CardTypeEnum.Unknown)

    private fun unread(card: ParsedCard) = card.copy(servant = TeamSlot.Unknown, type = CardTypeEnum.Unknown)
}
