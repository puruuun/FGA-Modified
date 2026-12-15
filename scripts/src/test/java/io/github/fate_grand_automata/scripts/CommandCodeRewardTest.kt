package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.modules.BondTracker
import io.github.fate_grand_automata.scripts.modules.CommandCodeReward
import io.github.fate_grand_automata.scripts.modules.ConnectionRetry
import io.github.lib_automata.Location
import io.github.lib_automata.Match
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class CommandCodeRewardTest {
    private data class Frame(val images: Set<Images> = emptySet(), val retry: Boolean = false)

    private val reward = Frame(setOf(Images.CommandCodeLabel))
    private val details = Frame(setOf(Images.CEDetails))
    private val bond10 = Frame(setOf(Images.Bond10Reward))
    private val rankUp = Frame(setOf(Images.RankUp))
    private val result = Frame(setOf(Images.Result))
    private val repeat = Frame(setOf(Images.Repeat))
    private val bond10AndLabel = Frame(setOf(Images.Bond10Reward, Images.CommandCodeLabel))
    private val retry = Frame(retry = true)
    private val nothing = Frame()

    private class Fixture(server: GameServer = GameServer.Kr, stopOnCeGet: Boolean = false) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val bonds = mockk<BondTracker>(relaxed = true)
        val connectionRetry = mockk<ConnectionRetry>(relaxed = true)
        val state = BattleState()
        val patterns = mutableMapOf<Images, Pattern>()
        val lookups = mutableListOf<Images>()
        val trace = mutableListOf<String>()
        val center = Location(1280, 720)
        val close = Location(80, 60)
        val middle = Location(5, 5)
        val resultTap = Location(7, 7)
        var frames: List<Frame> = emptyList()
        var pass = 0
        val unit = CommandCodeReward(api)
        val entry: AutoBattle

        private val frame get() = frames[pass]

        private fun visible(pattern: Pattern) = patterns.entries.any { it.value == pattern && it.key in frame.images }

        init {
            every { api.prefs.gameServer } returns server
            every { api.prefs.stopOnCEGet } returns stopOnCeGet
            every { api.prefs.selectedServerConfigPref.shouldLimitRuns } returns false
            every { api.locations.scriptArea } returns Region(0, 0, 2560, 1440)
            every { api.locations.resultCeRewardCloseClick } returns close
            every { api.locations.middleOfScreenClick } returns middle
            every { api.locations.resultClick } returns resultTap
            every { api.locations.scriptArea } returns Region(0, 0, 2560, 1440)
            every { api.images[any(), any()] } answers {
                lookups += firstArg<Images>()
                patterns.getOrPut(firstArg()) { mockk() }
            }
            every { api.useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
            every { with(api) { any<Region>().contains(any<Pattern>()) } } answers { visible(secondArg()) }
            every { with(api) { any<Region>().exists(any<Pattern>(), any(), any()) } } answers { visible(secondArg()) }
            every { with(api) { any<Region>().find(any<Pattern>(), any()) } } answers {
                if (visible(secondArg()) && secondArg<Pattern>() == patterns[Images.Repeat]) {
                    Match(
                        Region(1500, 1100, 100, 50),
                        1.0,
                    )
                } else {
                    null
                }
            }
            every { with(api) { any<Region>().click(any()) } } answers { trace += "repeat" }
            every { with(api) { any<Location>().click(any()) } } answers {
                trace += when (firstArg<Location>()) {
                    center -> "center"
                    close -> "close"
                    middle -> "middle"
                    resultTap -> "result"
                    else -> error("Unexpected click")
                }
            }
            every { connectionRetry.needsToRetry() } answers { frame.retry }
            every { connectionRetry.retry() } answers { trace += "retry" }
            every { with(api) { 0.5.seconds.wait(any()) } } answers {
                if (++pass >= frames.size) throw AutoBattle.BattleExitException(AutoBattle.ExitReason.Abort)
            }
            entry = AutoBattle(
                mockk(relaxed = true), api, state, mockk(relaxed = true), mockk(relaxed = true),
                mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), connectionRetry,
                mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), bonds,
                mockk(relaxed = true), mockk(relaxed = true), commandCodeReward = unit,
            )
        }

        fun run(vararg passes: Frame): AutoBattle.ExitReason {
            frames = passes.toList()
            return assertFailsWith<AutoBattle.ExitException> { entry.script() }.also {
                if (it.reason is AutoBattle.ExitReason.Unexpected) throw it.reason.cause!!
            }.reason
        }
    }

    @Test
    fun `only Kr and Jp match the screen and the others never look the template up`() {
        for (server in GameServers.values) {
            val f = Fixture(server)
            assertEquals(AutoBattle.ExitReason.Abort, f.run(reward))
            if (server is GameServer.Kr || server is GameServer.Jp) {
                assertEquals(listOf("center"), f.trace, "$server")
                assertTrue(Images.CommandCodeLabel in f.lookups, "$server")
            } else {
                assertEquals(emptyList(), f.trace, "$server")
                assertFalse(Images.CommandCodeLabel in f.lookups, "$server")
                assertFalse(f.unit.pending, "$server")
            }
        }
    }

    @Test
    fun `the reward screen taps the centre and sets the flag`() {
        val f = Fixture()
        assertEquals(AutoBattle.ExitReason.Abort, f.run(reward))
        assertEquals(listOf("center"), f.trace)
        assertTrue(f.unit.pending)
    }

    @Test
    fun `the reward handler taps the centre and sets the flag without the loop`() {
        val f = Fixture()
        f.unit.onReward()
        assertEquals(listOf("center"), f.trace)
        assertTrue(f.unit.isDetailAfterReward())
        f.unit.clear()
        assertFalse(f.unit.isDetailAfterReward())
    }

    @Test
    fun `the detail screen seen twice keeps the flag and never stops or notifies with Stop on CE GET on`() {
        val f = Fixture(stopOnCeGet = true)
        assertEquals(AutoBattle.ExitReason.Abort, f.run(reward, details, details))
        assertEquals(listOf("center", "close", "close"), f.trace)
        assertTrue(f.unit.pending)
        verify(exactly = 2) { f.bonds.finishResult() }
        verify(exactly = 0) { f.api.messages.notify(any()) }
        assertEquals(0, f.state.runs)
    }

    @Test
    fun `the detail screen without the flag stops with CEGet when Stop on CE GET is on`() {
        val f = Fixture(stopOnCeGet = true)
        assertEquals(AutoBattle.ExitReason.CEGet, f.run(details))
        assertEquals(emptyList(), f.trace)
        verify(exactly = 1) { f.bonds.finishResult() }
        verify(exactly = 0) { f.api.messages.notify(any()) }
        assertEquals(1, f.state.runs)
    }

    @Test
    fun `the detail screen without the flag notifies CEGet and taps Close when Stop on CE GET is off`() {
        val f = Fixture(stopOnCeGet = false)
        assertEquals(AutoBattle.ExitReason.Abort, f.run(details))
        assertEquals(listOf("close"), f.trace)
        verify(exactly = 1) { f.bonds.finishResult() }
        verify(exactly = 1) { f.api.messages.notify(ScriptNotify.CEGet) }
    }

    @Test
    fun `another screen clears the flag so the next detail screen is a CE`() {
        val f = Fixture(stopOnCeGet = true)
        assertEquals(AutoBattle.ExitReason.CEGet, f.run(reward, rankUp, details))
        assertEquals(listOf("center", "middle"), f.trace)
        assertFalse(f.unit.pending)
    }

    @Test
    fun `a CE reward after a command code in the same result flow is handled as a CE`() {
        val f = Fixture(stopOnCeGet = true)
        assertEquals(AutoBattle.ExitReason.CEGet, f.run(reward, bond10, details))
        assertEquals(listOf("center", "center"), f.trace)
        verify(exactly = 0) { f.api.messages.notify(any()) }
    }

    @Test
    fun `a CE after a command code notifies CEGet when Stop on CE GET is off`() {
        val f = Fixture(stopOnCeGet = false)
        assertEquals(AutoBattle.ExitReason.Abort, f.run(reward, bond10, details))
        assertEquals(listOf("center", "center", "close"), f.trace)
        verify(exactly = 1) { f.api.messages.notify(ScriptNotify.CEGet) }
    }

    @Test
    fun `the connection retry keeps the flag`() {
        val f = Fixture(stopOnCeGet = true)
        assertEquals(AutoBattle.ExitReason.Abort, f.run(reward, retry, details))
        assertEquals(listOf("center", "retry", "close"), f.trace)
        assertTrue(f.unit.pending)
        verify(exactly = 0) { f.api.messages.notify(any()) }
    }

    @Test
    fun `a pass with no matching screen keeps the flag`() {
        val f = Fixture(stopOnCeGet = true)
        assertEquals(AutoBattle.ExitReason.Abort, f.run(reward, nothing, nothing, details))
        assertEquals(listOf("center", "close"), f.trace)
        assertTrue(f.unit.pending)
    }

    @Test
    fun `a new run clears a flag left by the previous one`() {
        val f = Fixture(stopOnCeGet = true)
        f.unit.onReward()
        f.trace.clear()
        assertEquals(AutoBattle.ExitReason.CEGet, f.run(details))
        assertEquals(emptyList(), f.trace)
    }

    @Test
    fun `a weekly route quest clears a flag left by the previous quest`() {
        val f = Fixture(stopOnCeGet = true)
        f.unit.onReward()
        f.trace.clear()
        f.frames = listOf(details)
        val exit = assertFailsWith<AutoBattle.ExitException> { f.entry.runSelectedQuest() }
        assertEquals(AutoBattle.ExitReason.CEGet, exit.reason)
        assertEquals(emptyList(), f.trace)
    }

    @Test
    fun `a frame matching both the CE reward and the command code label is handled as a CE and sets no flag`() {
        val f = Fixture(stopOnCeGet = true)
        assertEquals(AutoBattle.ExitReason.CEGet, f.run(bond10AndLabel, details))
        assertEquals(listOf("center"), f.trace)
        assertFalse(f.unit.pending)
        verify(exactly = 0) { f.api.messages.notify(any()) }
    }

    @Test
    fun `a frame matching both CE reward and label notifies CEGet on next detail screen when Stop on CE GET is off`() {
        val f = Fixture(stopOnCeGet = false)
        assertEquals(AutoBattle.ExitReason.Abort, f.run(bond10AndLabel, details))
        assertEquals(listOf("center", "close"), f.trace)
        verify(exactly = 1) { f.api.messages.notify(ScriptNotify.CEGet) }
    }

    @Test
    fun `command code then its detail then a CE reward then its detail stops as a CE with Stop on CE GET on`() {
        val f = Fixture(stopOnCeGet = true)
        assertEquals(AutoBattle.ExitReason.CEGet, f.run(reward, details, bond10, details))
        assertEquals(listOf("center", "close", "center"), f.trace)
        assertFalse(f.unit.pending)
        verify(exactly = 0) { f.api.messages.notify(any()) }
    }

    @Test
    fun `command code then its detail then a CE reward then its detail notifies CEGet with Stop on CE GET off`() {
        val f = Fixture(stopOnCeGet = false)
        assertEquals(AutoBattle.ExitReason.Abort, f.run(reward, details, bond10, details))
        assertEquals(listOf("center", "close", "center", "close"), f.trace)
        verify(exactly = 1) { f.api.messages.notify(ScriptNotify.CEGet) }
    }

    @Test
    fun `the result screen clears the flag so the next detail screen is a CE`() {
        val f = Fixture(stopOnCeGet = true)
        assertEquals(AutoBattle.ExitReason.CEGet, f.run(reward, result, details))
        assertEquals(listOf("center", "result"), f.trace)
        assertFalse(f.unit.pending)
    }

    @Test
    fun `the repeat screen clears the flag so the next detail screen is a CE`() {
        val f = Fixture(stopOnCeGet = true)
        assertEquals(AutoBattle.ExitReason.CEGet, f.run(reward, repeat, details))
        assertEquals(listOf("center", "repeat"), f.trace)
        assertFalse(f.unit.pending)
    }
}
