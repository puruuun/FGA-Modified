package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isInstanceOf
import io.github.fate_grand_automata.scripts.ScriptNotify
import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.enums.CardTypeEnum
import io.github.fate_grand_automata.scripts.enums.CommandStartCombineMode
import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.scripts.enums.ShuffleCardsEnum
import io.github.fate_grand_automata.scripts.models.CardColourCounts
import io.github.fate_grand_automata.scripts.models.CommandCard
import io.github.fate_grand_automata.scripts.models.CommandStartCondition
import io.github.fate_grand_automata.scripts.models.EnemyTarget
import io.github.fate_grand_automata.scripts.models.FieldSlot
import io.github.fate_grand_automata.scripts.models.NPUsage
import io.github.fate_grand_automata.scripts.models.ParsedCard
import io.github.fate_grand_automata.scripts.models.Skill
import io.github.fate_grand_automata.scripts.models.TeamSlot
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.modules.AutoChooseTarget
import io.github.fate_grand_automata.scripts.modules.AutoSkill
import io.github.fate_grand_automata.scripts.modules.Battle
import io.github.fate_grand_automata.scripts.modules.BattleExecution
import io.github.fate_grand_automata.scripts.modules.Card
import io.github.fate_grand_automata.scripts.modules.Caster
import io.github.fate_grand_automata.scripts.modules.CommandStartGate
import io.github.fate_grand_automata.scripts.modules.ServantTracker
import io.github.fate_grand_automata.scripts.modules.ShuffleChecker
import io.github.fate_grand_automata.scripts.modules.SkillSpam
import io.github.fate_grand_automata.scripts.modules.StageTracker
import io.github.fate_grand_automata.scripts.modules.TurnLimitRetreat
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.lib_automata.Location
import io.github.lib_automata.Region
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BattleCommandStartTest {
    @Test fun `Hakuno token skips plug suit shuffle that turn but normal card selection still runs`() {
        val f = Fixture(mode = CommandStartMode.Basic, shuffleMode = ShuffleCardsEnum.NoEffective)
        every { f.card.readCommandCards() } returns hand(3)
        every { f.shuffle.shouldShuffle(any(), any(), any()) } returns true
        every { f.autoSkill.execute(any(), any()) } answers {
            f.state.hakunoShuffledThisTurn = true
            NPUsage.none
        }
        f.battle.performBattle()
        verify(exactly = 0) { f.shuffle.shouldShuffle(any(), any(), any()) }
        verify(exactly = 0) { f.caster.castMasterSkill(any(), any()) }
        verify(exactly = 1) { f.card.clickCommandCards(any(), NPUsage.none, true) }
    }
    private fun hand(count: Int, secondCount: Int = 5 - count) = CommandCard.Face.list.mapIndexed { index, card ->
        ParsedCard(
            card,
            if (index < count) {
                TeamSlot.A
            } else if (index < count + secondCount) {
                TeamSlot.B
            } else {
                TeamSlot.C
            },
            if (index < count) {
                FieldSlot.A
            } else if (index < count + secondCount) {
                FieldSlot.B
            } else {
                FieldSlot.C
            },
            CardTypeEnum.Buster,
        )
    }

    @Test
    fun `AND waits for the target colour and logs usable counts then starts in the same turn`() {
        val f = Fixture(colours = CardColourCounts(arts = 1))
        every { f.card.readCommandCards() } returns hand(2)
        f.battle.performBattle()
        verify(exactly = 0) { f.autoSkill.execute(any(), any()) }
        verify {
            f.api.messages.notify(
                match<ScriptNotify.CommandStartWaitingMany> {
                    it.targets.single().colours ==
                        CardColourCounts(2)
                },
            )
        }
        val mixed = hand(2).mapIndexed { index, card -> if (index == 0) card.copy(type = CardTypeEnum.Arts) else card }
        every { f.card.readCommandCards() } returns mixed
        f.battle.performBattle()
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
        verify { f.api.messages.notify(match<ScriptNotify.CommandStarted> { it.colours == CardColourCounts(1, 1) }) }
        assertThat(f.gate.waitingTurns).isEqualTo(1)
    }

    @Test
    fun `OR starts below the card count when one colour matches`() {
        val f =
            Fixture(required = 5, colours = CardColourCounts(arts = 1, quick = 1), combine = CommandStartCombineMode.Or)
        every { f.card.readCommandCards() } returns hand(1).mapIndexed { index, card ->
            if (index == 0) card.copy(type = CardTypeEnum.Quick) else card
        }
        f.battle.performBattle()
        assertThat(f.execution.selectedIndex).isEqualTo(0)
        assertThat(f.gate.waitingTurns).isEqualTo(0)
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
    }

    @Test
    fun `count one AND Buster one waits for a non stunned target Buster`() {
        val f = Fixture(required = 1, colours = CardColourCounts(buster = 1))
        every { f.card.readCommandCards() } returns hand(2).mapIndexed { index, card ->
            when (index) {
                0 -> card.copy(isStunned = true)
                1 -> card.copy(type = CardTypeEnum.Arts)
                else -> card
            }
        }
        f.battle.performBattle()
        verify(exactly = 0) { f.autoSkill.execute(any(), any()) }
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
    }

    @Test
    fun `secondary colour condition selects only its own execution and reports both while waiting`() {
        val f = Fixture(
            dual = true,
            colours = CardColourCounts(arts = 1),
            secondRequired = 5,
            secondColours = CardColourCounts(quick = 1),
            secondCombine = CommandStartCombineMode.Or,
        )
        every { f.card.readCommandCards() } returns hand(2, 1)
        f.battle.performBattle()
        verify {
            f.api.messages.notify(
                match<ScriptNotify.CommandStartWaitingMany> {
                    it.targets.map { t -> t.colours } == listOf(CardColourCounts(2), CardColourCounts(1))
                },
            )
        }
        every { f.card.readCommandCards() } returns hand(2, 1).map {
            if (it.servant == TeamSlot.B) it.copy(type = CardTypeEnum.Quick) else it
        }
        f.battle.performBattle()
        assertThat(f.execution.selectedIndex).isEqualTo(1)
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
    }

    @Test
    fun `third target lists every target while waiting then starts the third profile`() {
        val f = Fixture(dual = true, third = true, required = 5, secondRequired = 5, thirdRequired = 2)
        every { f.card.readCommandCards() } returns hand(2, 2)
        f.battle.performBattle()
        verify(exactly = 1) {
            f.api.messages.notify(
                match<ScriptNotify.CommandStartWaitingMany> {
                    it.targets.map { t -> t.position to t.count } == listOf(1 to 2, 2 to 2, 3 to 1)
                },
            )
        }
        verify(exactly = 0) { f.autoSkill.execute(any(), any()) }
        every { f.card.readCommandCards() } returns hand(1, 2)
        f.battle.performBattle()
        assertThat(f.execution.selectedIndex).isEqualTo(2)
        verify { f.api.messages.notify(match<ScriptNotify.CommandStarted> { it.profileIndex == 2 }) }
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
    }

    @Test
    fun `first turn shuffle rechecks colour conditions with the new hand`() {
        val f = Fixture(
            colours = CardColourCounts(arts = 1, quick = 1),
            shuffleMode = ShuffleCardsEnum.FirstTurnStartCondition,
        )
        val mixed = hand(2).mapIndexed { index, card ->
            when (index) {
                0 -> card.copy(type = CardTypeEnum.Arts)
                1 -> card.copy(type = CardTypeEnum.Quick)
                else -> card
            }
        }
        every { f.card.readCommandCards() } returnsMany listOf(hand(2), mixed, mixed)
        f.battle.performBattle()
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.C, null) }
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
        assertThat(f.gate.waitingTurns).isEqualTo(0)
    }

    @Test
    fun `a one turn pre command casts its skills without its attack then judges and starts in the same turn`() {
        val f = Fixture(preCommand = "a")
        every { f.card.readCommandCards() } returns hand(2)
        f.battle.performBattle()
        verifyOrder {
            f.autoSkill.executePre(any(), 0, 0, false)
            f.autoSkill.execute(0, 0)
        }
        verify(exactly = 0) { f.autoSkill.executePre(any(), any(), any(), true) }
        assertThat(f.gate.waitingTurns).isEqualTo(0)
    }

    @Test
    fun `a two turn pre command attacks as written first and judges on its last turn without counting waiting turns`() {
        val f = Fixture(preCommand = "a,b")
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        verify(exactly = 1) { f.autoSkill.executePre(any(), 0, 0, true) }
        verify(exactly = 1) { f.card.clickCommandCards(any(), NPUsage.none, false) }
        verify(exactly = 0) { f.api.messages.notify(any<ScriptNotify.CommandStartWaitingMany>()) }
        assertThat(f.gate.waitingTurns).isEqualTo(0)
        f.battle.performBattle()
        verify(exactly = 1) { f.autoSkill.executePre(any(), 0, 1, false) }
        verify { f.api.messages.notify(any<ScriptNotify.CommandStartWaitingMany>()) }
        assertThat(f.gate.waitingTurns).isEqualTo(1)
        verify(exactly = 0) { f.autoSkill.execute(any(), any()) }
        verify(exactly = 0) { f.spam.spamSkills() }
    }

    @Test
    fun `an unmet judgement attacks normally and the pre command never runs again`() {
        val f = Fixture(preCommand = "a")
        every { f.card.readCommandCards() } returns hand(1)
        repeat(3) { f.battle.performBattle() }
        verify(exactly = 1) { f.autoSkill.executePre(any(), any(), any(), any()) }
        assertThat(f.gate.waitingTurns).isEqualTo(3)
        every { f.card.readCommandCards() } returns hand(2)
        f.battle.performBattle()
        verify(exactly = 1) { f.autoSkill.executePre(any(), any(), any(), any()) }
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
    }

    @Test
    fun `a wave change that skips the rest of the pre command judges on the next turn with no pre command actions`() {
        val f = Fixture(preCommand = "a,b,#,c")
        every { f.card.readCommandCards() } returns hand(2)
        f.battle.performBattle()
        verify(exactly = 1) { f.autoSkill.executePre(any(), 0, 0, true) }
        f.state.nextStage()
        f.state.nextStage()
        f.battle.performBattle()
        verify(exactly = 1) { f.autoSkill.executePre(any(), any(), any(), any()) }
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
    }

    @Test
    fun `the first judgement shuffle waits for the end of the pre command`() {
        val f = Fixture(preCommand = "a,b", shuffleMode = ShuffleCardsEnum.FirstTurnStartCondition)
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        verify(exactly = 0) { f.caster.castMasterSkill(any(), any()) }
        f.battle.performBattle()
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.C, null) }
        f.battle.performBattle()
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.C, null) }
    }

    @Test
    fun `the stun turn is counted from the first judgement and not from the pre command`() {
        val f = Fixture(preCommand = "a,b", stun = true, stunSkip = 2, stunTarget = "1")
        every { f.card.readCommandCards() } returns hand(1)
        repeat(2) { f.battle.performBattle() }
        verify(exactly = 0) { f.caster.castMasterSkill(Skill.Master.B, null) }
        f.battle.performBattle()
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.B, null) }
    }

    @Test
    fun `pre command turns count toward the turn limit and not as waiting turns`() {
        val f = Fixture(preCommand = "a,b,c")
        every { f.card.readCommandCards() } returns hand(1)
        repeat(3) { f.battle.performBattle() }
        verify(exactly = 1) { f.turnLimit.shouldRetreat(1) }
        verify(exactly = 1) { f.turnLimit.shouldRetreat(2) }
        verify(exactly = 1) { f.turnLimit.shouldRetreat(3) }
        assertThat(f.gate.waitingTurns).isEqualTo(1)
        f.battle.performBattle()
        verify(exactly = 2) { f.turnLimit.shouldRetreat(3) }
    }

    private fun Fixture.recordPriorityEntries(): MutableList<Pair<Int, Int>> {
        val seen = mutableListOf<Pair<Int, Int>>()
        every { card.clickCommandCards(any(), any(), any()) } answers {
            seen += state.priorityStage to state.priorityTotalTurn
        }
        return seen
    }

    @Test
    fun `a trailing turn pass attacks on its turn and judges on the next turn`() {
        val f = Fixture(preCommand = "a,")
        every { f.card.readCommandCards() } returns hand(2)
        f.battle.performBattle()
        verify(exactly = 1) { f.autoSkill.executePre(any(), 0, 0, true) }
        verify(exactly = 1) { f.card.clickCommandCards(any(), NPUsage.none, false) }
        verify(exactly = 0) { f.autoSkill.execute(any(), any()) }
        f.battle.performBattle()
        verify(exactly = 1) { f.autoSkill.executePre(any(), 0, 1, false) }
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
    }

    @Test
    fun `a trailing wave pass attacks until the wave ends and judges on the next wave`() {
        val f = Fixture(preCommand = "a,#,")
        every { f.card.readCommandCards() } returns hand(2)
        repeat(3) { f.battle.performBattle() }
        verify(exactly = 3) { f.autoSkill.executePre(any(), 0, any(), true) }
        verify(exactly = 0) { f.autoSkill.execute(any(), any()) }
        f.state.nextStage()
        f.battle.performBattle()
        verify(exactly = 1) { f.autoSkill.executePre(any(), 1, 0, false) }
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
    }

    @Test
    fun `an NP written before a trailing pass is used on its turn`() {
        val f = Fixture(preCommand = "a4,")
        val real = AutoSkill(f.api, f.execution, f.caster, mockk(relaxed = true))
        every { f.autoSkill.executePre(any(), any(), any(), any()) } answers {
            real.executePre(firstArg(), secondArg(), thirdArg(), arg(3))
        }
        every { f.card.readCommandCards() } returns hand(2)
        f.battle.performBattle()
        verify(exactly = 1) {
            f.card.clickCommandCards(any(), match { it.nps == setOf(CommandCard.NP.A) }, false)
        }
        verify(exactly = 0) { f.autoSkill.execute(any(), any()) }
    }

    @Test
    fun `turn split priority follows the pre command then stays frozen while waiting and continues after the match`() {
        val f = Fixture(preCommand = "a,b,")
        val seen = f.recordPriorityEntries()
        every { f.card.readCommandCards() } returns hand(1)
        repeat(4) { f.battle.performBattle() }
        every { f.card.readCommandCards() } returns hand(2)
        repeat(2) { f.battle.performBattle() }
        f.state.nextStage()
        f.battle.performBattle()
        assertThat(seen).isEqualTo(listOf(0 to 0, 0 to 1, 0 to 2, 0 to 2, 0 to 2, 0 to 3, 1 to 4))
    }

    @Test
    fun `wave split priority anchors at a first judgement on wave two when the match is on wave three`() {
        val f = Fixture(preCommand = "a,#,b,")
        val seen = f.recordPriorityEntries()
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        f.state.nextStage()
        repeat(2) { f.battle.performBattle() }
        f.state.nextStage()
        every { f.card.readCommandCards() } returns hand(2)
        repeat(2) { f.battle.performBattle() }
        f.state.nextStage()
        f.battle.performBattle()
        assertThat(seen).isEqualTo(listOf(0 to 0, 1 to 1, 1 to 2, 1 to 2, 1 to 3, 2 to 4))
        assertThat(f.state.commandStage).isEqualTo(1)
    }

    @Test
    fun `a match right after the pre command continues the priority from its end`() {
        val f = Fixture(preCommand = "a,")
        val seen = f.recordPriorityEntries()
        every { f.card.readCommandCards() } returns hand(2)
        repeat(3) { f.battle.performBattle() }
        assertThat(seen).isEqualTo(listOf(0 to 0, 0 to 1, 0 to 2))
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
        verify(exactly = 1) { f.autoSkill.execute(0, 1) }
    }

    @Test
    fun `without a pre command the priority starts at the match as before`() {
        val f = Fixture()
        val seen = f.recordPriorityEntries()
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        every { f.card.readCommandCards() } returns hand(2)
        repeat(2) { f.battle.performBattle() }
        f.state.nextStage()
        f.battle.performBattle()
        assertThat(seen).isEqualTo(listOf(0 to 0, 0 to 0, 0 to 1, 1 to 2))
    }

    @Test
    fun `basic mode priority follows the actual wave and run turn`() {
        val f = Fixture(mode = CommandStartMode.Basic)
        val seen = f.recordPriorityEntries()
        repeat(2) { f.battle.performBattle() }
        f.state.nextStage()
        f.battle.performBattle()
        assertThat(seen).isEqualTo(listOf(0 to 0, 0 to 1, 1 to 2))
    }

    private fun secondRunUsesItsOwnFirstJudgement(endRun: (Fixture) -> Unit) {
        val f = Fixture(preCommand = "a,#,")
        val seen = f.recordPriorityEntries()
        every { f.card.readCommandCards() } returns hand(1)
        repeat(3) { f.battle.performBattle() }
        f.state.nextStage()
        f.battle.performBattle()
        endRun(f)
        every { f.card.readCommandCards() } returns hand(2)
        f.battle.performBattle()
        f.state.nextStage()
        repeat(2) { f.battle.performBattle() }
        assertThat(seen).isEqualTo(listOf(0 to 0, 0 to 1, 0 to 2, 1 to 3, 0 to 0, 1 to 1, 1 to 2))
    }

    @Test
    fun `the next run judges from its own pre command end after a completed run`() {
        secondRunUsesItsOwnFirstJudgement { it.battle.resetState() }
    }

    @Test
    fun `the next run judges from its own pre command end after an abandoned run`() {
        secondRunUsesItsOwnFirstJudgement { it.battle.abandonRun() }
    }

    @Test
    fun `a quest that ends during the pre command reports the command as not started`() {
        val f = Fixture(preCommand = "a,b")
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        f.battle.resetState()
        verify { f.api.messages.notify(any<ScriptNotify.CommandStartSkipped>()) }
    }

    @Test
    fun `a condition on a position follows the servant standing there when the check starts`() {
        val f = Fixture(conditions = listOf(legacyCondition(3, 2)))
        every { f.tracker.deployed } returns mapOf(
            FieldSlot.A to TeamSlot.A,
            FieldSlot.B to TeamSlot.B,
            FieldSlot.C to TeamSlot.D,
        )
        every { f.card.readCommandCards() } returns hand(3, 0).mapIndexed { index, card ->
            when {
                index < 2 -> card.copy(servant = TeamSlot.D)
                card.servant == TeamSlot.C -> card.copy(servant = TeamSlot.B)
                else -> card
            }
        }
        f.battle.performBattle()
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
    }

    private class Fixture(
        mode: CommandStartMode = CommandStartMode.CardCount,
        dual: Boolean = false,
        shuffleMode: ShuffleCardsEnum = ShuffleCardsEnum.None,
        shuffleWave: Int = 1,
        required: Int = 2,
        colours: CardColourCounts = CardColourCounts(),
        combine: CommandStartCombineMode = CommandStartCombineMode.And,
        secondRequired: Int = 2,
        secondColours: CardColourCounts = CardColourCounts(),
        secondCombine: CommandStartCombineMode = CommandStartCombineMode.And,
        third: Boolean = false,
        thirdRequired: Int = 2,
        stun: Boolean = false,
        stunTarget: String = "",
        stunSkip: Int = 1,
        maxTurns: Int = 0,
        conditions: List<CommandStartCondition>? = null,
        preCommand: String = "",
    ) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val config = mockk<IBattleConfig>(relaxed = true)
        val state = BattleState()
        val tracker = mockk<ServantTracker>(relaxed = true)
        val autoSkill = mockk<AutoSkill>(relaxed = true)
        val caster = mockk<Caster>(relaxed = true)
        val card = mockk<Card>(relaxed = true)
        val spam = mockk<SkillSpam>(relaxed = true)
        val shuffle = mockk<ShuffleChecker>(relaxed = true)
        val stage = mockk<StageTracker>(relaxed = true)
        val turnLimit = mockk<TurnLimitRetreat>(relaxed = true)
        val target = mockk<AutoChooseTarget>(relaxed = true)
        val screen = Region(0, 0, 10, 10)
        val back = Location(20, 20)
        val attack = Location(30, 30)
        val execution: BattleExecution
        val gate: CommandStartGate
        val battle: Battle

        init {
            every { config.commandStartMode } returns mode
            every { config.commandStartMode } returns mode
            val conditions = conditions ?: listOfNotNull(
                legacyCondition(1, required, colours.buster, colours.arts, colours.quick, combine),
                legacyCondition(
                    2,
                    secondRequired,
                    secondColours.buster,
                    secondColours.arts,
                    secondColours.quick,
                    secondCombine,
                ).takeIf { dual },
                legacyCondition(3, thirdRequired).takeIf { dual && third },
            )
            config.stubStartConditions(
                conditions,
                *List(conditions.size - 1) { TestExecutionProfile(skillCommand = (it + 5).toString()) }.toTypedArray(),
            )
            every { config.commandStartPreCommand } returns preCommand
            every { config.commandStartMaxTurns } returns maxTurns
            every { config.commandStartStunEnabled } returns stun
            every { config.commandStartStunTarget } returns stunTarget
            every { config.commandStartStunSkip } returns stunSkip
            every { config.skillCommand } returns "4"
            every { config.cardPriority } returns
                io.github.fate_grand_automata.scripts.models.CardPriorityPerWave.default
            every { config.servantPriority } returns
                io.github.fate_grand_automata.scripts.models.ServantPriorityPerWave.default
            every { config.useServantPriority } returns false
            every { config.useServantPriorities } returns emptyList()
            every { config.cardPriorityStyles } returns emptyList()
            every { config.braveChains } returns emptyList()
            every { config.rearrangeCards } returns emptyList()
            every { config.spam } returns emptyList()
            every { config.shuffleCards } returns shuffleMode
            every { config.shuffleCardsWave } returns shuffleWave
            every { tracker.deployed } returns mapOf(
                FieldSlot.A to TeamSlot.A,
                FieldSlot.B to TeamSlot.B,
                FieldSlot.C to TeamSlot.C,
            )
            every { api.locations.battle.screenCheckRegion } returns screen
            every { api.locations.attack.backClick } returns back
            every { api.locations.battle.attackClick } returns attack
            every { api.useSameSnapIn<Unit>(any()) } answers { firstArg<() -> Unit>().invoke() }
            every { with(api) { screen.exists(any(), any(), any()) } } returns true
            every { stage.checkCurrentStage() } answers {
                if (state.stage == -1) state.nextStage()
            }
            every { autoSkill.execute(any(), any()) } returns NPUsage.none
            every { autoSkill.executePre(any(), any(), any(), any()) } returns NPUsage.none
            execution = BattleExecution(config)
            gate = CommandStartGate(config)
            battle = Battle(
                api,
                tracker,
                state,
                config,
                autoSkill,
                caster,
                card,
                spam,
                shuffle,
                stage,
                target,
                gate,
                execution,
                turnLimit,
            )
        }
    }

    private fun servants(cards: List<ParsedCard>) = cards.map { it.servant }

    @Test
    fun `stun on the first skipped turn backs out targets casts Gandr and attacks with the new hand`() {
        val f = Fixture(stun = true, stunTarget = "2")
        val first = hand(1)
        val second = hand(0)
        every { f.card.readCommandCards() } returnsMany listOf(first, second)
        f.battle.performBattle()
        verifyOrder {
            f.card.readCommandCards()
            with(f.api) { f.back.click(any()) }
            f.caster.selectEnemyTarget(EnemyTarget.B)
            f.caster.castMasterSkill(Skill.Master.B, null)
            with(f.api) { f.attack.click(any()) }
            f.card.readCommandCards()
            f.card.clickCommandCards(match { servants(it) == servants(second) }, NPUsage.none, false)
        }
        verify(exactly = 1) { f.card.clickCommandCards(any(), any(), any()) }
        assertThat(f.gate.waitingTurns).isEqualTo(1)
        verify(exactly = 0) { f.autoSkill.execute(any(), any()) }
        verify(exactly = 0) { f.spam.spamSkills() }
    }

    @Test
    fun `second and later skipped turns use no master skill and no back`() {
        val f = Fixture(stun = true, stunTarget = "1")
        every { f.card.readCommandCards() } returns hand(1)
        repeat(3) { f.battle.performBattle() }
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.B, null) }
        verify(exactly = 1) { f.caster.selectEnemyTarget(any()) }
        verify(exactly = 1) { with(f.api) { f.back.click(any()) } }
        verify(exactly = 3) { f.card.clickCommandCards(any(), NPUsage.none, false) }
        assertThat(f.gate.waitingTurns).isEqualTo(3)
    }

    @Test
    fun `skip two stuns only on the second skipped turn`() {
        val f = Fixture(stun = true, stunTarget = "1", stunSkip = 2)
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        verify(exactly = 0) { f.caster.castMasterSkill(any(), any()) }
        verify(exactly = 0) { with(f.api) { f.back.click(any()) } }
        f.battle.performBattle()
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.B, null) }
        verify(exactly = 1) { f.caster.selectEnemyTarget(EnemyTarget.A) }
        verify(exactly = 1) { with(f.api) { f.back.click(any()) } }
        f.battle.performBattle()
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.B, null) }
        verify(exactly = 3) { f.card.clickCommandCards(any(), NPUsage.none, false) }
        assertThat(f.gate.waitingTurns).isEqualTo(3)
    }

    @Test
    fun `skip two never stuns when the hand is ready on the second turn`() {
        val f = Fixture(stun = true, stunTarget = "1", stunSkip = 2)
        every { f.card.readCommandCards() } returnsMany listOf(hand(1), hand(2), hand(2))
        f.battle.performBattle()
        f.battle.performBattle()
        verify(exactly = 0) { f.caster.castMasterSkill(any(), any()) }
        verify(exactly = 0) { f.caster.selectEnemyTarget(any()) }
        verify(exactly = 1) { f.autoSkill.execute(any(), any()) }
    }

    @Test
    fun `skip two keeps the first turn shuffle and stuns on the second skip`() {
        val f = Fixture(stun = true, stunSkip = 2, shuffleMode = ShuffleCardsEnum.FirstTurnStartCondition)
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.C, null) }
        verify(exactly = 0) { f.caster.castMasterSkill(Skill.Master.B, null) }
        f.battle.performBattle()
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.B, null) }
    }

    @Test
    fun `the next run waits for its own Nth skipped turn`() {
        val f = Fixture(stun = true, stunSkip = 2)
        every { f.card.readCommandCards() } returns hand(1)
        repeat(2) { f.battle.performBattle() }
        f.battle.resetState()
        f.battle.performBattle()
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.B, null) }
        f.battle.performBattle()
        verify(exactly = 2) { f.caster.castMasterSkill(Skill.Master.B, null) }
    }

    @Test
    fun `stun with a six layout target selects it and then casts Gandr`() {
        val f = Fixture(stun = true, stunTarget = "5")
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        verifyOrder {
            f.caster.selectEnemyTarget(EnemyTarget.SixTopMiddle)
            f.caster.castMasterSkill(Skill.Master.B, null)
        }
    }

    @Test
    fun `stun target zero casts Gandr without selecting an enemy`() {
        val f = Fixture(stun = true, stunTarget = "")
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        verify(exactly = 0) { f.caster.selectEnemyTarget(any()) }
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.B, null) }
    }

    @Test
    fun `stun off leaves a skipped turn exactly as before`() {
        val f = Fixture(stun = false, stunTarget = "2")
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        verify(exactly = 0) { f.caster.castMasterSkill(any(), any()) }
        verify(exactly = 0) { f.caster.selectEnemyTarget(any()) }
        verify(exactly = 0) { with(f.api) { f.back.click(any()) } }
        verify(exactly = 1) { f.card.clickCommandCards(any(), NPUsage.none, false) }
    }

    @Test
    fun `a ready first turn never stuns`() {
        val f = Fixture(stun = true, stunTarget = "2")
        every { f.card.readCommandCards() } returns hand(2)
        f.battle.performBattle()
        verify(exactly = 0) { f.caster.castMasterSkill(any(), any()) }
        verify(exactly = 0) { f.caster.selectEnemyTarget(any()) }
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
    }

    @Test
    fun `stun after the first turn shuffle follows the shuffle only while the hand is still insufficient`() {
        val poor = Fixture(stun = true, stunTarget = "3", shuffleMode = ShuffleCardsEnum.FirstTurnStartCondition)
        every { poor.card.readCommandCards() } returnsMany listOf(hand(1), hand(1), hand(0))
        poor.battle.performBattle()
        verifyOrder {
            poor.caster.castMasterSkill(Skill.Master.C, null)
            poor.caster.selectEnemyTarget(EnemyTarget.C)
            poor.caster.castMasterSkill(Skill.Master.B, null)
        }
        verify(exactly = 1) { poor.card.clickCommandCards(any(), NPUsage.none, false) }

        val ready = Fixture(stun = true, stunTarget = "3", shuffleMode = ShuffleCardsEnum.FirstTurnStartCondition)
        every { ready.card.readCommandCards() } returnsMany listOf(hand(1), hand(2), hand(2))
        ready.battle.performBattle()
        verify(exactly = 1) { ready.caster.castMasterSkill(Skill.Master.C, null) }
        verify(exactly = 0) { ready.caster.castMasterSkill(Skill.Master.B, any()) }
        verify(exactly = 0) { ready.caster.selectEnemyTarget(any()) }
    }

    @Test
    fun `back failure on the stun path stops without a master skill or cards`() {
        val f = Fixture(stun = true, stunTarget = "2")
        every { f.card.readCommandCards() } returns hand(1)
        every { with(f.api) { f.screen.exists(any(), any(), any()) } } returnsMany listOf(false)
        val error = assertFailsWith<AutoBattle.BattleExitException> { f.battle.performBattle() }
        assertThat(error.reason).isEqualTo(AutoBattle.ExitReason.CommandStartReturnFailed)
        verify(exactly = 0) { f.caster.castMasterSkill(any(), any()) }
        verify(exactly = 0) { f.caster.selectEnemyTarget(any()) }
        verify(exactly = 0) { f.card.clickCommandCards(any(), any(), any()) }
    }

    @Test
    fun `basic mode with the stored stun switch on never casts Gandr`() {
        val f = Fixture(mode = CommandStartMode.Basic, stun = true, stunTarget = "2")
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        verify(exactly = 0) { f.caster.castMasterSkill(any(), any()) }
        verify(exactly = 0) { f.caster.selectEnemyTarget(any()) }
    }

    @Test
    fun `the next run and an abandoned run stun again on their first skipped turn`() {
        val f = Fixture(stun = true, stunTarget = "1")
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.B, null) }
        f.battle.resetState()
        f.battle.performBattle()
        verify(exactly = 2) { f.caster.castMasterSkill(Skill.Master.B, null) }
        f.battle.abandonRun()
        f.battle.performBattle()
        verify(exactly = 3) { f.caster.castMasterSkill(Skill.Master.B, null) }
    }

    @Test
    fun `waiting uses only face cards and never runs skills spam or shuffle`() {
        val f = Fixture()
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()

        verify(exactly = 0) { f.autoSkill.execute(any(), any()) }
        verify(exactly = 0) { f.spam.spamSkills() }
        verify(exactly = 0) { f.shuffle.shouldShuffle(any(), any(), any()) }
        verify(exactly = 0) { f.caster.castMasterSkill(any(), any()) }
        verify(exactly = 1) { f.card.clickCommandCards(any(), NPUsage.none, false) }
        verify(exactly = 0) { with(f.api) { f.back.click(any()) } }
        assertThat(f.gate.waitingTurns).isEqualTo(1)
        assertThat(f.state.turn).isEqualTo(0)
    }

    @Test
    fun `ready hand starts in the same turn and later poor hands are not gated`() {
        val f = Fixture()
        every { f.card.readCommandCards() } returnsMany listOf(hand(1), hand(2), hand(2), hand(0))
        repeat(3) { f.battle.performBattle() }

        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
        verify(exactly = 1) { f.autoSkill.execute(0, 1) }
        verify(exactly = 2) { f.spam.spamSkills() }
        verify(exactly = 4) { f.card.readCommandCards() }
        verify(exactly = 1) { with(f.api) { f.back.click(any()) } }
        verifyOrder {
            f.card.readCommandCards()
            f.card.clickCommandCards(any(), NPUsage.none, false)
            f.card.readCommandCards()
            with(f.api) { f.back.click(any()) }
            f.autoSkill.execute(0, 0)
            f.spam.spamSkills()
            f.card.readCommandCards()
            f.card.clickCommandCards(any(), any(), true)
            f.autoSkill.execute(0, 1)
        }
    }

    @Test
    fun `crossing a wave while waiting shifts the command wave and resets later turn offsets`() {
        val f = Fixture()
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        f.state.nextStage()
        f.battle.performBattle()
        every { f.card.readCommandCards() } returns hand(3)
        f.battle.performBattle()
        f.battle.performBattle()
        f.state.nextStage()
        f.battle.performBattle()

        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
        verify(exactly = 1) { f.autoSkill.execute(0, 1) }
        verify(exactly = 1) { f.autoSkill.execute(1, 0) }
        assertThat(f.state.stage).isEqualTo(2)
        assertThat(f.state.commandStage).isEqualTo(1)
        assertThat(f.state.turn).isEqualTo(0)
    }

    @Test
    fun `unrecognised cards are re-read twice then left out and the turn waits`() {
        val f = Fixture()
        val unknown = hand(2).map { it.copy(servant = TeamSlot.Unknown, fieldSlot = null) }
        every { f.card.readCommandCards() } returns unknown
        val logged = mutableListOf<ScriptLog>()
        every { f.api.messages.log(capture(logged)) } just Runs

        f.battle.performBattle()
        verify(exactly = 3) { f.card.readCommandCards() }
        verify(exactly = 1) { f.card.clickCommandCards(any(), NPUsage.none, false) }
        verify(exactly = 0) { f.autoSkill.execute(any(), any()) }
        assertThat(
            logged.filterIsInstance<ScriptLog.CommandStartCardsLeftOut>().map {
                it.cards.size
            },
        ).isEqualTo(listOf(5))
        assertThat(f.gate.waitingTurns).isEqualTo(1)
        assertTrue(f.gate.isWaiting)
    }

    @Test
    fun `an unknown type card is left out and the recognised cards that meet the condition start the command`() {
        val f = Fixture(required = 2)
        val cards = hand(3).mapIndexed { index, card ->
            if (index == 0) card.copy(type = CardTypeEnum.Unknown) else card
        }
        every { f.card.readCommandCards() } returns cards

        f.battle.performBattle()
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
        assertThat(f.gate.waitingTurns).isEqualTo(0)
        assertFalse(f.gate.isWaiting)
    }

    @Test
    fun `a ready hand with an unknown card is read three times and still starts`() {
        val f = Fixture(required = 2)
        every { f.card.readCommandCards() } returns hand(3).map {
            if (it.card == CommandCard.Face.E) it.copy(servant = TeamSlot.Unknown, fieldSlot = null) else it
        }

        f.battle.performBattle()
        verify(exactly = 4) { f.card.readCommandCards() }
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
        assertThat(f.execution.selectedIndex).isEqualTo(0)
    }

    @Test
    fun `first profile wins after a re-read when only the second condition was met at first`() {
        val f = Fixture(dual = true)
        val first = hand(2, 3).mapIndexed { index, card ->
            if (index == 0) card.copy(servant = TeamSlot.Unknown, fieldSlot = null) else card
        }
        every { f.card.readCommandCards() } returnsMany listOf(first, hand(2, 3), hand(2, 3))

        f.battle.performBattle()
        assertThat(f.execution.selectedIndex).isEqualTo(0)
        verify { f.api.messages.notify(match<ScriptNotify.CommandStarted> { it.profileIndex == 0 }) }
    }

    @Test
    fun `unrecognised cards keep counting waiting turns and the max wait still ends the run`() {
        val f = Fixture(maxTurns = 2)
        every { f.card.readCommandCards() } returns hand(2).map { it.copy(type = CardTypeEnum.Unknown) }

        f.battle.performBattle()
        f.battle.performBattle()
        assertThat(f.gate.waitingTurns).isEqualTo(2)
        val error = assertFailsWith<AutoBattle.BattleExitException> { f.battle.performBattle() }
        assertThat(error.reason).isInstanceOf(AutoBattle.ExitReason.CommandStartWaitLimit::class)
    }

    @Test
    fun `on the wait limit turn a transient unknown that a re-read recognises starts the command`() {
        val f = Fixture(maxTurns = 1)
        val unknown = hand(2).map {
            if (it.card ==
                CommandCard.Face.A
            ) {
                it.copy(servant = TeamSlot.Unknown, fieldSlot = null)
            } else {
                it
            }
        }
        every { f.card.readCommandCards() } returnsMany listOf(hand(1), unknown, hand(2), hand(2))

        f.battle.performBattle()
        assertThat(f.gate.waitingTurns).isEqualTo(1)
        f.battle.performBattle()
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
        assertFalse(f.gate.isWaiting)
    }

    @Test
    fun `on the wait limit turn a persistent unknown is read three times then ends with the wait limit`() {
        val f = Fixture(maxTurns = 1)
        val unknown = hand(2).map {
            if (it.card ==
                CommandCard.Face.A
            ) {
                it.copy(servant = TeamSlot.Unknown, fieldSlot = null)
            } else {
                it
            }
        }
        every { f.card.readCommandCards() } returnsMany listOf(hand(1), unknown, unknown, unknown)

        f.battle.performBattle()
        val error = assertFailsWith<AutoBattle.BattleExitException> { f.battle.performBattle() }
        assertThat(error.reason).isInstanceOf(AutoBattle.ExitReason.CommandStartWaitLimit::class)
        verify(exactly = 4) { f.card.readCommandCards() }
    }

    @Test
    fun `the waiting attack clicks the last re-read cards and not the initial ones`() {
        val f = Fixture()
        fun unknownOf(type: CardTypeEnum) = hand(2).map {
            it.copy(servant = TeamSlot.Unknown, fieldSlot = null, type = type)
        }
        val first = unknownOf(CardTypeEnum.Buster)
        val second = unknownOf(CardTypeEnum.Arts)
        val third = unknownOf(CardTypeEnum.Quick)
        every { f.card.readCommandCards() } returnsMany listOf(first, second, third)
        val clicked = slot<List<ParsedCard>>()
        every { f.card.clickCommandCards(capture(clicked), any(), any()) } returns Unit

        f.battle.performBattle()
        assertThat(clicked.captured.map { it.type }).isEqualTo(third.map { it.type })
    }

    @Test
    fun `re-reading stops as soon as no unrecognised card remains`() {
        val f = Fixture(required = 2)
        val first = hand(2).map {
            if (it.card == CommandCard.Face.A) it.copy(servant = TeamSlot.Unknown, fieldSlot = null) else it
        }
        every { f.card.readCommandCards() } returnsMany listOf(first, hand(2), first, first)

        f.battle.performBattle()
        verify(exactly = 3) { f.card.readCommandCards() }
        assertThat(f.execution.selectedIndex).isEqualTo(0)
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
    }

    @Test
    fun `a malformed hand is still re-read and stops with a recognition failure`() {
        val f = Fixture()
        every { f.card.readCommandCards() } returns hand(2).take(4)

        val error = assertFailsWith<AutoBattle.BattleExitException> { f.battle.performBattle() }
        assertThat(error.reason).isEqualTo(AutoBattle.ExitReason.CommandStartRecognitionFailed)
        verify(exactly = 3) { f.card.readCommandCards() }
        verify(exactly = 0) { f.card.clickCommandCards(any(), any(), any()) }
        assertThat(f.gate.waitingTurns).isEqualTo(0)
    }

    @Test
    fun `a transient recognition failure can recover without consuming a waiting turn`() {
        val f = Fixture()
        every { f.card.readCommandCards() } returnsMany listOf(
            hand(2).map { it.copy(servant = TeamSlot.Unknown, fieldSlot = null) },
            hand(2),
            hand(2),
        )
        f.battle.performBattle()
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
        assertThat(f.gate.waitingTurns).isEqualTo(0)
    }

    @Test
    fun `failure to return to the skill screen cannot run or latch the command`() {
        val f = Fixture()
        every { f.card.readCommandCards() } returns hand(2)
        every { with(f.api) { f.screen.exists(any(), any(), any()) } } returns false
        val error = assertFailsWith<AutoBattle.BattleExitException> { f.battle.performBattle() }
        assertThat(error.reason).isEqualTo(AutoBattle.ExitReason.CommandStartReturnFailed)
        verify(exactly = 0) { f.autoSkill.execute(any(), any()) }
        assertTrue(f.gate.isWaiting)
    }

    @Test
    fun `basic mode keeps skills before the single attack screen read`() {
        val f = Fixture(CommandStartMode.Basic)
        every { f.card.readCommandCards() } returns hand(0)
        f.battle.performBattle()
        verifyOrder {
            f.autoSkill.execute(0, 0)
            f.spam.spamSkills()
            with(f.api) { f.attack.click(any()) }
            f.card.readCommandCards()
            f.card.clickCommandCards(any(), any(), true)
        }
        verify(exactly = 1) { f.card.readCommandCards() }
        verify(exactly = 0) { with(f.api) { f.back.click(any()) } }
    }

    @Test
    fun `completed quest resets command position and waits again`() {
        val f = Fixture()
        every { f.card.readCommandCards() } returns hand(2)
        f.battle.performBattle()
        f.battle.resetState()
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        assertTrue(f.gate.isWaiting)
        assertThat(f.state.runs).isEqualTo(1)
        assertThat(f.state.commandPosition).isEqualTo(null)
        verify(exactly = 1) { f.autoSkill.execute(any(), any()) }
        verify(exactly = 1) { f.card.clickCommandCards(any(), NPUsage.none, false) }
    }

    @Test
    fun `second ready hand selects second settings and never switches back`() {
        val f = Fixture(dual = true)
        every { f.card.readCommandCards() } returns hand(1)
        f.battle.performBattle()
        assertThat(f.execution.selectedIndex).isEqualTo(1)
        assertThat(f.gate.selectedProfile).isEqualTo(1)
        every { f.card.readCommandCards() } returns hand(4)
        f.battle.performBattle()
        assertThat(f.execution.selectedIndex).isEqualTo(1)
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
        verify(exactly = 1) { f.autoSkill.execute(0, 1) }
        verify(exactly = 3) { f.card.readCommandCards() }
        f.battle.resetState()
        assertThat(f.execution.selectedIndex).isEqualTo(null)
        f.battle.performBattle()
        assertThat(f.execution.selectedIndex).isEqualTo(0)
    }

    @Test
    fun `both ready chooses only the first settings`() {
        val f = Fixture(dual = true)
        every { f.card.readCommandCards() } returns hand(2)
        f.battle.performBattle()
        assertThat(f.execution.selectedIndex).isEqualTo(0)
        verify(exactly = 1) { f.autoSkill.execute(0, 0) }
        verify(exactly = 1) { f.spam.spamSkills() }
    }

    @Test
    fun `first turn insufficient hand shuffles and starts the command without spending a turn`() {
        val f = Fixture(shuffleMode = ShuffleCardsEnum.FirstTurnStartCondition, shuffleWave = 3)
        every { f.card.readCommandCards() } returnsMany listOf(hand(1), hand(2), hand(2), hand(0))
        f.battle.performBattle()
        assertThat(f.gate.waitingTurns).isEqualTo(0)
        assertThat(f.state.turn).isEqualTo(0)
        assertThat(f.state.shuffled).isEqualTo(true)
        verifyOrder {
            f.card.readCommandCards()
            with(f.api) { f.back.click(any()) }
            f.caster.castMasterSkill(Skill.Master.C, null)
            f.card.readCommandCards()
            with(f.api) { f.back.click(any()) }
            f.autoSkill.execute(0, 0)
            f.spam.spamSkills()
            f.card.readCommandCards()
            f.card.clickCommandCards(any(), any(), true)
        }
        f.battle.performBattle()
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.C, null) }
        verify(exactly = 0) { f.card.clickCommandCards(any(), any(), false) }
        verify(exactly = 1) { f.autoSkill.execute(0, 1) }
    }

    @Test
    fun `post shuffle both conditions are checked and first still wins a tie`() {
        for ((cards, selected) in listOf(hand(2, 2) to 0, hand(1, 2) to 1)) {
            val f = Fixture(dual = true, shuffleMode = ShuffleCardsEnum.FirstTurnStartCondition)
            every { f.card.readCommandCards() } returnsMany listOf(hand(1, 1), cards, cards)
            f.battle.performBattle()
            assertThat(f.execution.selectedIndex).isEqualTo(selected)
            assertThat(f.gate.selectedProfile).isEqualTo(selected)
            assertThat(f.gate.waitingTurns).isEqualTo(0)
            verify(exactly = 1) { f.autoSkill.execute(0, 0) }
            verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.C, null) }
        }
    }

    @Test
    fun `either initial qualifying condition bypasses shuffle`() {
        for ((cards, selected) in listOf(hand(2, 2) to 0, hand(1, 2) to 1)) {
            val f = Fixture(dual = true, shuffleMode = ShuffleCardsEnum.FirstTurnStartCondition)
            every { f.card.readCommandCards() } returns cards
            f.battle.performBattle()
            assertThat(f.execution.selectedIndex).isEqualTo(selected)
            verify(exactly = 0) { f.caster.castMasterSkill(any(), any()) }
            verify(exactly = 1) { f.autoSkill.execute(0, 0) }
        }
    }

    @Test
    fun `post shuffle insufficient hand attacks with the new cards and does not reshuffle later turns`() {
        val f = Fixture(dual = true, shuffleMode = ShuffleCardsEnum.FirstTurnStartCondition)
        val original = hand(1, 1)
        val newHand = hand(0, 1)
        every { f.card.readCommandCards() } returnsMany listOf(original, newHand, newHand)
        f.battle.performBattle()
        verify(exactly = 1) {
            f.card.clickCommandCards(
                match { it.map { card -> card.servant } == newHand.map { card -> card.servant } },
                NPUsage.none,
                false,
            )
        }
        verify(exactly = 0) {
            f.card.clickCommandCards(
                match { it.map { card -> card.servant } == original.map { card -> card.servant } },
                any(),
                any(),
            )
        }
        assertThat(f.gate.waitingTurns).isEqualTo(1)
        assertThat(f.state.turn).isEqualTo(0)
        f.battle.performBattle()
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.C, null) }
        verify(exactly = 0) { f.autoSkill.execute(any(), any()) }
        verify(exactly = 0) { f.spam.spamSkills() }
        assertThat(f.gate.waitingTurns).isEqualTo(2)
        assertThat(f.state.turn).isEqualTo(1)
    }

    @Test
    fun `malformed hand before shuffle cannot spend the shuffle skill or attack`() {
        val f = Fixture(shuffleMode = ShuffleCardsEnum.FirstTurnStartCondition)
        every { f.card.readCommandCards() } returns hand(1).take(4)
        val error = assertFailsWith<AutoBattle.BattleExitException> { f.battle.performBattle() }
        assertThat(error.reason).isEqualTo(AutoBattle.ExitReason.CommandStartRecognitionFailed)
        verify(exactly = 3) { f.card.readCommandCards() }
        verify(exactly = 0) { f.caster.castMasterSkill(any(), any()) }
        verify(exactly = 0) { f.card.clickCommandCards(any(), any(), any()) }
    }

    @Test
    fun `unrecognised cards after shuffle are re-read then left out and the turn attacks with the new cards`() {
        val f = Fixture(shuffleMode = ShuffleCardsEnum.FirstTurnStartCondition)
        val unknown = hand(2).map { it.copy(servant = TeamSlot.Unknown, fieldSlot = null) }
        every { f.card.readCommandCards() } returnsMany listOf(hand(1), unknown, unknown, unknown)
        f.battle.performBattle()
        verify(exactly = 4) { f.card.readCommandCards() }
        verify(exactly = 1) { f.caster.castMasterSkill(Skill.Master.C, null) }
        verify(exactly = 1) { f.card.clickCommandCards(any(), NPUsage.none, false) }
        verify(exactly = 0) { f.autoSkill.execute(any(), any()) }
        assertThat(f.gate.waitingTurns).isEqualTo(1)
        assertTrue(f.gate.isWaiting)
    }

    @Test
    fun `return failure before or after shuffle prevents the command from starting`() {
        for (before in listOf(true, false)) {
            val f = Fixture(shuffleMode = ShuffleCardsEnum.FirstTurnStartCondition)
            every { f.card.readCommandCards() } returnsMany listOf(hand(1), hand(2))
            every { with(f.api) { f.screen.exists(any(), any(), any()) } } returnsMany
                if (before) listOf(false) else listOf(true, false)
            val error = assertFailsWith<AutoBattle.BattleExitException> { f.battle.performBattle() }
            assertThat(error.reason).isEqualTo(AutoBattle.ExitReason.CommandStartReturnFailed)
            verify(exactly = if (before) 0 else 1) { f.caster.castMasterSkill(Skill.Master.C, null) }
            verify(exactly = 0) { f.autoSkill.execute(any(), any()) }
            verify(exactly = 0) { f.card.clickCommandCards(any(), any(), any()) }
            assertTrue(f.gate.isWaiting)
        }
    }

    @Test
    fun `the next quest can attempt the first turn shuffle again`() {
        val f = Fixture(shuffleMode = ShuffleCardsEnum.FirstTurnStartCondition)
        every { f.card.readCommandCards() } returnsMany listOf(hand(1), hand(2), hand(2), hand(1), hand(2), hand(2))
        f.battle.performBattle()
        f.battle.resetState()
        assertThat(f.state.shuffled).isEqualTo(false)
        f.battle.performBattle()
        verify(exactly = 2) { f.caster.castMasterSkill(Skill.Master.C, null) }
        verify(exactly = 2) { f.autoSkill.execute(0, 0) }
        assertThat(f.gate.waitingTurns).isEqualTo(0)
        assertThat(f.state.turn).isEqualTo(0)
    }

    @Test
    fun `legacy shuffle conditions do not run during waiting and still use common settings after second starts`() {
        for (mode in listOf(ShuffleCardsEnum.NoEffective, ShuffleCardsEnum.NoNPMatching)) {
            val waiting = Fixture(shuffleMode = mode)
            every { waiting.card.readCommandCards() } returns hand(1)
            every { waiting.shuffle.shouldShuffle(any(), any(), any()) } returns true
            waiting.battle.performBattle()
            verify(exactly = 0) { waiting.shuffle.shouldShuffle(any(), any(), any()) }
            verify(exactly = 0) { waiting.caster.castMasterSkill(any(), any()) }

            val ready = Fixture(dual = true, shuffleMode = mode)
            every { ready.card.readCommandCards() } returns hand(1)
            every { ready.shuffle.shouldShuffle(any(), any(), any()) } returns true
            ready.battle.performBattle()
            assertThat(ready.execution.selectedIndex).isEqualTo(1)
            verify(exactly = 1) { ready.shuffle.shouldShuffle(mode, any(), any()) }
            verify(exactly = 1) { ready.caster.castMasterSkill(Skill.Master.C, null) }
        }
    }
}
