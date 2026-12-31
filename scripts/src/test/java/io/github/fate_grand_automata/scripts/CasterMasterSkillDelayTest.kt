package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.locations.BattleScreenLocations
import io.github.fate_grand_automata.scripts.locations.IScriptAreaTransforms
import io.github.fate_grand_automata.scripts.locations.Locations
import io.github.fate_grand_automata.scripts.locations.MasterLocations
import io.github.fate_grand_automata.scripts.models.AutoSkillAction
import io.github.fate_grand_automata.scripts.models.FieldSlot
import io.github.fate_grand_automata.scripts.models.OrderChangeMember
import io.github.fate_grand_automata.scripts.models.ServantTarget
import io.github.fate_grand_automata.scripts.models.Skill
import io.github.fate_grand_automata.scripts.models.TeamSlot
import io.github.fate_grand_automata.scripts.modules.Caster
import io.github.fate_grand_automata.scripts.modules.ServantTracker
import io.github.fate_grand_automata.scripts.prefs.IGesturesPreferences
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.lib_automata.AutomataApi
import io.github.lib_automata.Location
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class CasterMasterSkillDelayTest {
    private val transforms = object : IScriptAreaTransforms {
        override val scriptArea = Region(0, 0, 2560, 1440)
        override val isWide = scriptArea.size.isWide()
        override val gameServer: GameServer = GameServers.default
        override val canLongSwipe = false
        override fun Location.xFromCenter() = this + Location(scriptArea.center.x, 0)
        override fun Region.xFromCenter() = this + Location(scriptArea.center.x, 0)
        override fun Location.xFromRight() = this + Location(scriptArea.right, 0)
        override fun Region.xFromRight() = this + Location(scriptArea.right, 0)
        override fun Location.yFromBottom() = this + Location(0, scriptArea.bottom)
        override fun Region.yFromBottom() = this + Location(0, scriptArea.bottom)
    }

    private inner class Fixture(
        delay: Duration = 1000.milliseconds,
        clickWait: Duration = 300.milliseconds,
        readsNpCardTypes: Boolean = false,
        deployed: Map<FieldSlot, TeamSlot> = mapOf(
            FieldSlot.A to TeamSlot.A,
            FieldSlot.B to TeamSlot.B,
            FieldSlot.C to TeamSlot.C,
        ),
        battleScreenReturns: Boolean = true,
    ) {
        val master =
            MasterLocations(
                transforms,
                mockk(relaxed = true),
                mockk<AutomataApi>(relaxed = true),
                mockk(relaxed = true),
            )
        val battleLocations = BattleScreenLocations(transforms, master)
        val locations = Locations(
            transforms,
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            battleLocations,
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
        )
        val gesturesPrefs = mockk<IGesturesPreferences>(relaxed = true).apply {
            every { clickWaitTime } returns clickWait
        }
        val prefs = mockk<IPreferences>(relaxed = true).apply {
            every { masterSkillDelay } returns delay
            every { gestures } returns gesturesPrefs
        }
        val api = mockk<IFgoAutomataApi>(relaxed = true).apply {
            every { this@apply.locations } returns this@Fixture.locations
            every { this@apply.prefs } returns this@Fixture.prefs
            every { any<Region>().exists(any(), any(), any()) } returns battleScreenReturns
        }
        val servantTracker = mockk<ServantTracker>(relaxed = true).apply {
            every { this@apply.readsNpCardTypes } returns readsNpCardTypes
            every { this@apply.deployed } returns deployed
        }
        val caster = Caster(api, mockk(relaxed = true), servantTracker)
    }

    private val orderChange = AutoSkillAction.OrderChange(OrderChangeMember.Starting.A, OrderChangeMember.Sub.A)

    @Test
    fun `master skill subtracts clickWaitTime from the default 1000 ms delay`() {
        val f = Fixture(delay = 1000.milliseconds, clickWait = 300.milliseconds)

        f.caster.castMasterSkill(Skill.Master.A)

        verifyOrder {
            with(f.api) {
                f.master.masterSkillOpenClick.click()
                700.milliseconds.wait(true)
            }
        }
        verify(exactly = 0) { with(f.api) { 1000.milliseconds.wait(any()) } }
    }

    @Test
    fun `master skill delay equal to or below clickWaitTime clamps remaining wait to zero`() {
        val equal = Fixture(delay = 300.milliseconds, clickWait = 300.milliseconds)
        equal.caster.castMasterSkill(Skill.Master.A)
        verifyOrder {
            with(equal.api) {
                equal.master.masterSkillOpenClick.click()
                Duration.ZERO.wait(true)
            }
        }

        val below = Fixture(delay = 300.milliseconds, clickWait = 500.milliseconds)
        below.caster.castMasterSkill(Skill.Master.A)
        verifyOrder {
            with(below.api) {
                below.master.masterSkillOpenClick.click()
                Duration.ZERO.wait(true)
            }
        }
    }

    @Test
    fun `order change subtracts clickWaitTime from masterSkillDelay`() {
        val f = Fixture(delay = 1000.milliseconds, clickWait = 300.milliseconds)

        f.caster.orderChange(orderChange)

        verifyOrder {
            with(f.api) {
                f.master.masterSkillOpenClick.click()
                700.milliseconds.wait(true)
                f.master.locate(Skill.Master.C).click()
            }
        }
        verify(exactly = 0) { with(f.api) { 1000.milliseconds.wait(any()) } }
    }

    @Test
    fun `command spell menu keeps its own 0_5 s wait whatever the master skill delay is`() {
        val f = Fixture(delay = 1000.milliseconds, clickWait = 300.milliseconds)

        runCatching { f.caster.castCommandSpell(Skill.CommandSpell.NpCharge, null) }

        verifyOrder {
            with(f.api) {
                f.master.commandSpellClick.click()
                0.5.seconds.wait(true)
            }
        }
        verify(exactly = 0) { with(f.api) { 700.milliseconds.wait(any()) } }
    }

    @Test
    fun `non-NP choice skill does not refresh Servant Details even when Chain Priority is on`() {
        val f = Fixture(readsNpCardTypes = true)

        f.caster.castServantSkill(Skill.Servant.A1, ServantTarget.SpecialTarget.Choice2OptionA)
        f.caster.castServantSkill(Skill.Servant.B2, ServantTarget.SpecialTarget.Choice3OptionB)

        verify(exactly = 0) { f.servantTracker.refreshNpCardType(any()) }
        verify(exactly = 0) { f.servantTracker.npCardTypeMayHaveChanged(any()) }
    }

    @Test
    fun `NP-changing skill refreshes Servant Details only when readsNpCardTypes is true`() {
        val on = Fixture(readsNpCardTypes = true)
        on.caster.castServantSkill(Skill.Servant.A2, ServantTarget.SpecialTarget.ChangeNp3OptionB)
        verify(exactly = 1) { on.servantTracker.refreshNpCardType(FieldSlot.A) }

        val off = Fixture(readsNpCardTypes = false)
        off.caster.castServantSkill(Skill.Servant.A2, ServantTarget.SpecialTarget.ChangeNp3OptionB)
        off.caster.castServantSkill(Skill.Servant.B3, ServantTarget.Left)
        verify(exactly = 0) { off.servantTracker.refreshNpCardType(any()) }
        verify(exactly = 0) { off.servantTracker.npCardTypeMayHaveChanged(any()) }
    }

    @Test
    fun `Space Ishtar NP type selection keeps fixed 3-option positions with fewer than 3 servants`() {
        val f = Fixture(
            deployed = mapOf(
                FieldSlot.A to TeamSlot.A,
                FieldSlot.C to TeamSlot.C,
            ),
        )

        f.caster.selectSkillTarget(ServantTarget.SpecialTarget.ChangeNp3OptionA)
        f.caster.selectSkillTarget(ServantTarget.SpecialTarget.ChangeNp3OptionB)
        f.caster.selectSkillTarget(ServantTarget.SpecialTarget.ChangeNp3OptionC)

        verifyOrder {
            with(f.api) {
                f.battleLocations.locate(ServantTarget.SpecialTarget.ChangeNp3OptionA)!!.click()
                f.battleLocations.locate(ServantTarget.SpecialTarget.ChangeNp3OptionB)!!.click()
                f.battleLocations.locate(ServantTarget.SpecialTarget.ChangeNp3OptionC)!!.click()
            }
        }
    }
}
