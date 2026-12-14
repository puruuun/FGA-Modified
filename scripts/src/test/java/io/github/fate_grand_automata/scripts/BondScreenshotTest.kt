package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.models.BondFrame
import io.github.fate_grand_automata.scripts.models.BondValue
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.modules.BondReader
import io.github.fate_grand_automata.scripts.modules.BondTracker
import io.github.fate_grand_automata.scripts.modules.ScreenshotDrops
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.lib_automata.Location
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BondScreenshotTest {
    private class Fixture(
        screenshotBond: Boolean = true,
        stopOnBondMax: Boolean = true,
        trackBond: Boolean = false,
        frames: List<BondFrame> = emptyList(),
    ) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        private var lastFrame: BondFrame? = null
        val reader = mockk<BondReader>().also {
            every { it.lastColumns } answers {
                (lastFrame as? BondFrame.Normal)?.values
                    ?.mapIndexed { column, value -> BondReader.ColumnReading(column, value, null, null) }
                    .orEmpty()
            }
            every { it.lastLevelUnknownReason } returns null
        }
        val messages = mockk<IScriptMessages>(relaxed = true)
        val state = BattleState()
        val config = mockk<IBattleConfig>()
        val drops = mockk<ScreenshotDrops>(relaxed = true)
        val tracker = BondTracker(api, reader, state, config)
        val tap = Location(7, 7)
        val taps = mutableListOf<Int>()
        val entry: AutoBattle

        init {
            every { api.messages } returns messages
            every { api.prefs.bondTrackingFeatureEnabled } returns true
            every { api.prefs.gameServer } returns GameServer.Kr
            every { api.prefs.screenshotBond } returns screenshotBond
            every { api.prefs.selectedServerConfigPref.shouldLimitRuns } returns false
            every { api.locations.resultClick } returns tap
            every { config.trackBond } returns trackBond
            every { config.stopOnBondMax } returns stopOnBondMax
            every { config.bondMaxIgnoredCharacters } returns emptySet()
            every { with(api) { any<Location>().click(any()) } } answers { taps += secondArg<Int>() }
            if (frames.isNotEmpty()) {
                var index = 0
                every { reader.read(any(), any(), any()) } answers
                    { frames[minOf(index++, frames.size - 1)].also { lastFrame = it } }
            }
            entry = AutoBattle(
                mockk(relaxed = true), api, state, mockk(relaxed = true), mockk(relaxed = true),
                mockk(relaxed = true), mockk(relaxed = true), drops, mockk(relaxed = true),
                mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), tracker,
                mockk(relaxed = true), mockk(relaxed = true),
            )
        }

        fun call(name: String) {
            val method = AutoBattle::class.java.getDeclaredMethod(name).apply { isAccessible = true }
            try {
                method.invoke(entry)
            } catch (
                e: java.lang.reflect.InvocationTargetException,
            ) {
                throw e.targetException
            }
        }
    }

    @Test fun `a level up at ten or above saves one screenshot and then stops the run`() {
        for (level in listOf(10, 12, 16)) {
            val f = Fixture(frames = listOf(BondFrame.LevelUp(level, 2), BondFrame.LevelUp(level, 2)))
            val error = assertFailsWith<AutoBattle.BattleExitException> { f.call("trackedBondResult") }
            assertIs<AutoBattle.ExitReason.BondMax>(error.reason)
            verify(exactly = 1) { f.drops.screenshotBond() }
            verify(exactly = 1) { f.messages.notify(ScriptNotify.BondLevelUp) }
        }
    }

    @Test fun `a confirmation frame that is not a level up still leaves exactly one screenshot`() {
        for (next in listOf(BondFrame.Other, BondFrame.LevelUp(7, null), BondFrame.LevelUp(null, null))) {
            val f = Fixture(frames = listOf(BondFrame.LevelUp(10, null), next))
            f.call("trackedBondResult")
            verify(exactly = 1) { f.drops.screenshotBond() }
        }
    }

    @Test fun `a level up below ten saves one screenshot and does not stop`() {
        for (level in listOf(7, 9)) {
            val f = Fixture(frames = listOf(BondFrame.LevelUp(level, 2)))
            f.call("trackedBondResult")
            verify(exactly = 1) { f.drops.screenshotBond() }
            assertEquals(0, f.state.runs)
        }
    }

    @Test fun `nothing is saved when the screenshot setting is off even at the MAX stop`() {
        val below = Fixture(screenshotBond = false, frames = listOf(BondFrame.LevelUp(7, 2)))
        below.call("trackedBondResult")
        val max = Fixture(screenshotBond = false, frames = listOf(BondFrame.LevelUp(10, 2), BondFrame.LevelUp(10, 2)))
        assertFailsWith<AutoBattle.BattleExitException> { max.call("trackedBondResult") }
        verify(exactly = 0) { below.drops.screenshotBond() }
        verify(exactly = 0) { max.drops.screenshotBond() }
    }

    @Test fun `a level up that follows an ordinary result frame is saved once before the stop`() {
        val f =
            Fixture(
                trackBond = true,
                frames = listOf(
                    BondFrame.Normal(
                        List(5) {
                            BondValue.Unknown
                        },
                    ),
                    BondFrame.LevelUp(11, 2),
                ),
            )
        assertFailsWith<AutoBattle.BattleExitException> { f.call("trackedBondResult") }
        verify(exactly = 1) { f.drops.screenshotBond() }
    }

    @Test fun `results are tapped once while the bond screenshot is on and fifteen times when it is off`() {
        val off = Fixture(screenshotBond = false, stopOnBondMax = false)
        off.call("result")
        assertEquals(listOf(15), off.taps)
        val on = Fixture(screenshotBond = true, stopOnBondMax = false)
        on.call("result")
        assertEquals(listOf(1), on.taps)
        val tracked = Fixture(screenshotBond = false, stopOnBondMax = true)
        assertTrue(tracked.tracker.enabled)
        tracked.call("result")
        assertEquals(listOf(1), tracked.taps)
    }
}
