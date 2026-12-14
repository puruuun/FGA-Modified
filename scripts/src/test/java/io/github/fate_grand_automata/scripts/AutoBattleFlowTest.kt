package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.models.BoostItem
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.modules.Battle
import io.github.fate_grand_automata.scripts.modules.MissionPopupClear
import io.github.fate_grand_automata.scripts.modules.PartySelection
import io.github.fate_grand_automata.scripts.modules.QuestItems
import io.github.fate_grand_automata.scripts.modules.QuestLaunch
import io.github.fate_grand_automata.scripts.modules.Refill
import io.github.fate_grand_automata.scripts.modules.Support
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Location
import io.github.lib_automata.Match
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class AutoBattleFlowTest {
    private class Fixture(server: GameServer = GameServer.Kr) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val state = BattleState()

        // #811
        val supportPrefs = mockk<io.github.fate_grand_automata.scripts.prefs.ISupportPreferences>(relaxed = true)
        val scoreEngine = FakeSupportScoreEngine { EngineAnswers.compound(62, 16) }
        val npEngine = FakeNpEngine(otherwise = NpAnswers.level(5))
        val exitManager = ExitManager()
        val support = spyk(
            Support(
                mockk(),
                mockk(),
                supportPrefs,
                io.github.fate_grand_automata.scripts.supportSelection.SupportEngineCheck(
                    api,
                    supportPrefs,
                    scoreEngine,
                    npEngine,
                ),
                exitManager,
            ),
        )
        val refill = mockk<Refill>(relaxed = true)
        val party = mockk<PartySelection>(relaxed = true)
        val items = mockk<QuestItems>(relaxed = true)
        val trace = mutableListOf<String>()
        val close = Location(100, 100)
        val quest = Location(200, 200)
        val start = Location(300, 300)
        val popup = Location(1280, 100)
        val continueRegion = Region(1400, 1000, 800, 300)
        val normalRepeatRegion = Region(1500, 1100, 100, 50)
        val boostRepeatRegion = Region(1700, 1100, 100, 50)
        val continueBoost = Location(1260, 1120)
        val boostItem1 = Location(2560, 418)
        val boostSkip = Location(2932, 1304)
        val clock = TestTimeSource()
        val patterns = mutableMapOf<Images, Pattern>()
        var screen = "dialog"
        var podsEmpty = false
        var missionPopupClear = false
        var missionPopupClearDuration = 2.seconds
        var boostMode = -1
        var repeatVisible = false
        var repeatBoostShifted = false
        var disappearAfterPopupTap = false
        var onLoopWait: (() -> Unit)? = null
        val battle: Battle
        val entry: AutoBattle

        init {
            every { supportPrefs.selectionMode } returns
                io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum.Preferred
            every { supportPrefs.fallbackTo } returns
                io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum.Manual
            every { supportPrefs.score62Check } returns false
            every { supportPrefs.grandScore16Check } returns false
            every { supportPrefs.npLevelCheck } returns false
            every { api.prefs.gameServer } returns server
            every { api.prefs.boostItemSelectionMode } answers { boostMode }
            every { api.prefs.missionPopupClear } answers { missionPopupClear }
            every { api.prefs.missionPopupClearDuration } answers { missionPopupClearDuration }
            every { api.prefs.selectedServerConfigPref.shouldLimitRuns } returns false
            every { api.locations.scriptArea } returns Region(0, 0, 2560, 1440)
            every { api.locations.continueRegion } returns continueRegion
            every { api.locations.continueBoostClick } returns continueBoost
            every { api.locations.missionPopupClearClick } returns popup
            every { api.locations.locate(BoostItem.Enabled.BoostItem1) } returns boostItem1
            every { api.locations.locate(BoostItem.Enabled.Skip) } returns boostSkip
            every { api.locations.ordealCallOutOfPodsClick } returns close
            every { api.locations.menuSelectQuestClick } returns quest
            every { api.locations.menuStartQuestClick } returns start
            every { api.images[any(), any()] } answers { patterns.getOrPut(firstArg()) { mockk() } }
            every { api.useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
            every { with(api) { any<Region>().contains(any<Pattern>()) } } answers {
                patterns[Images.Menu] == secondArg<Pattern>() && screen == "menu"
            }
            every { with(api) { any<Region>().exists(any<Pattern>(), any(), any()) } } answers {
                patterns[Images.SupportScreen] == secondArg<Pattern>() && screen == "support"
            }
            every { with(api) { any<Region>().find(any<Pattern>(), any()) } } answers {
                if (firstArg<Region>() == continueRegion &&
                    secondArg<Pattern>() == patterns[Images.Repeat] &&
                    screen == "repeat"
                ) {
                    trace += "find:repeat"
                    if (!repeatVisible) {
                        null
                    } else {
                        Match(if (repeatBoostShifted) boostRepeatRegion else normalRepeatRegion, 1.0)
                    }
                } else {
                    null
                }
            }
            every { api.findImage(any(), any()) } answers {
                secondArg<Images>() == Images.Close && screen in listOf("dialog", "out-of-pods")
            }
            every { with(api) { any<Location>().click(any()) } } answers {
                val times = secondArg<Int>()
                when (firstArg<Location>()) {
                    close -> {
                        trace += "close:${state.runs}"
                        screen = "menu"
                    }

                    quest -> {
                        trace += "quest:${state.runs}"
                        screen = if (podsEmpty) "out-of-pods" else "selected"
                    }

                    start -> {
                        trace += "start"
                        screen = "started"
                    }

                    popup -> {
                        trace += "popup:$times"
                        clock += 800.milliseconds
                        if (disappearAfterPopupTap) repeatVisible = false
                    }

                    normalRepeatRegion.center -> {
                        trace += "click:repeat"
                    }

                    boostRepeatRegion.center -> {
                        trace += "click:repeatBoost"
                    }

                    continueBoost -> {
                        trace += "click:continueBoost"
                    }

                    boostItem1 -> {
                        trace += "click:boost1"
                    }

                    boostSkip -> {
                        trace += "click:boostSkip"
                    }

                    else -> error("Unexpected click")
                }
            }
            every { with(api) { any<Region>().click(any()) } } answers {
                when (firstArg<Region>()) {
                    normalRepeatRegion -> trace += "click:repeat"
                    boostRepeatRegion -> trace += "click:repeatBoost"
                    else -> error("Unexpected region click")
                }
            }
            every { refill.refill() } answers { throw AutoBattle.BattleExitException(AutoBattle.ExitReason.Abort) }
            every { support.selectSupport(any()) } answers {
                trace += "support"
                screen = "party"
            }
            every { party.selectParty() } answers { trace += "party" }
            every { items.prepare() } answers { trace += "items" }
            for (duration in listOf(0.5.seconds, 1.seconds, 2.seconds, 2.5.seconds, 4.seconds, 5.seconds)) {
                every { with(api) { duration.wait(any()) } } answers {
                    trace += "wait:$duration"
                    if (duration == 0.5.seconds) onLoopWait?.invoke()
                    if (duration == 5.seconds) throw AutoBattle.BattleExitException(AutoBattle.ExitReason.Abort)
                }
            }
            battle = Battle(
                api, mockk(relaxed = true), state, mockk(relaxed = true),
                mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
                mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
                mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            )
            entry = AutoBattle(
                mockk(relaxed = true), api, state, battle, support,
                mockk(relaxed = true), QuestLaunch(api, party, items), mockk(relaxed = true),
                mockk(relaxed = true), refill, mockk(relaxed = true), mockk(relaxed = true),
                mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
                missionPopupClear = MissionPopupClear(api, popup, clock),
            )
        }

        fun run() = assertFailsWith<AutoBattle.ExitException> { entry.script() }.also {
            if (it.reason is AutoBattle.ExitReason.Unexpected) throw it.reason.cause!!
        }
    }

    @Test
    fun `bottom centre dialog closes without exiting and next menu counts the battle exactly once on every server`() {
        for (server in GameServers.values) {
            val f = Fixture(server)
            f.state.nextStage()
            val exit = f.run()
            assertEquals(AutoBattle.ExitReason.Abort, exit.reason)
            assertEquals(listOf("close:0", "wait:500ms", "quest:1", "wait:2.5s"), f.trace)
            assertEquals(1, f.state.runs)
            assertEquals(1, exit.state.timesRan)
            val prefs = f.api.prefs
            verify(exactly = 1) { prefs.updateCompletedRuns(1) }
        }
    }

    @Test fun `out of pods stops at the next quest tap with the completed battle counted once`() {
        val f = Fixture()
        repeat(3) { f.state.nextRun() }
        f.state.nextStage()
        f.podsEmpty = true
        val exit = f.run()
        assertEquals(4, (exit.reason as AutoBattle.ExitReason.LimitRuns).count)
        assertEquals(4, exit.state.timesRan)
        assertEquals(listOf("close:3", "wait:500ms", "quest:4", "wait:2.5s"), f.trace)
        verify(exactly = 0) { f.refill.refill() }
    }

    @Test
    fun `out of pods at quest start retains the current count and the single check after two point five seconds`() {
        for (runs in listOf(0, 3)) {
            val f = Fixture()
            repeat(runs) { f.state.nextRun() }
            f.screen = "menu"
            f.podsEmpty = true
            val exit = f.run()
            assertEquals(runs, (exit.reason as AutoBattle.ExitReason.LimitRuns).count)
            assertEquals(runs, exit.state.timesRan)
            assertEquals(listOf("quest:$runs", "wait:2.5s"), f.trace)
            val region = f.api.locations.ordealCallOutOfPodsRegion
            verify(exactly = 1) { f.api.findImage(region, Images.Close) }
        }
    }

    @Test fun `support to party items and Start has the same fixed waits on every server`() {
        for (server in GameServers.values) {
            val f = Fixture(server)
            f.screen = "support"
            assertEquals(AutoBattle.ExitReason.Abort, f.run().reason)
            assertEquals(
                listOf("support", "wait:4s", "party", "wait:1s", "items", "wait:1s", "start", "wait:2s", "wait:5s"),
                f.trace,
            )
        }
    }

    @Test fun `continuing after support does not select a party or launch again`() {
        val f = Fixture()
        f.screen = "support"
        AutoBattle::class.java.getDeclaredField("isContinuing").apply { isAccessible = true }.set(f.entry, true)
        every { with(f.api) { 0.5.seconds.wait() } } answers {
            throw AutoBattle.BattleExitException(AutoBattle.ExitReason.Abort)
        }
        assertEquals(AutoBattle.ExitReason.Abort, f.run().reason)
        assertEquals(listOf("support"), f.trace)
        verify(exactly = 0) {
            f.party.selectParty()
            f.items.prepare()
        }
    }

    @Test fun `repeatQuest clears mission popups before looking up and clicking Repeat when switch is on`() {
        val f = Fixture().apply {
            screen = "repeat"
            repeatVisible = true
            missionPopupClear = true
            missionPopupClearDuration = 2.seconds
        }
        assertEquals(AutoBattle.ExitReason.Abort, f.run().reason)
        assertEquals(
            listOf("find:repeat", "popup:10", "popup:10", "popup:10", "find:repeat", "click:repeat", "wait:2.5s"),
            f.trace,
        )
    }

    @Test fun `repeatQuest skips mission popup taps when switch is off`() {
        val f = Fixture().apply {
            screen = "repeat"
            repeatVisible = true
            missionPopupClear = false
        }
        assertEquals(AutoBattle.ExitReason.Abort, f.run().reason)
        assertEquals(
            listOf("find:repeat", "find:repeat", "click:repeat", "wait:2.5s"),
            f.trace,
        )
    }

    @Test
    fun `repeatQuest does not click repeat when button vanishes after popup taps and does not re-tap on next loop`() {
        val f = Fixture().apply {
            screen = "repeat"
            repeatVisible = true
            disappearAfterPopupTap = true
            missionPopupClear = true
            missionPopupClearDuration = 2.seconds
            onLoopWait = {
                repeatVisible = true
                disappearAfterPopupTap = false
            }
        }
        assertEquals(AutoBattle.ExitReason.Abort, f.run().reason)
        assertEquals(
            listOf(
                "find:repeat",
                "popup:10",
                "popup:10",
                "popup:10",
                "find:repeat",
                "wait:500ms",
                "find:repeat",
                "find:repeat",
                "click:repeat",
                "wait:2.5s",
            ),
            f.trace,
        )
    }

    @Test fun `repeatQuest runs boost path after clearing mission popups when repeat button is boost-shifted`() {
        val f = Fixture().apply {
            screen = "repeat"
            repeatVisible = true
            repeatBoostShifted = true
            boostMode = 1
            missionPopupClear = true
            missionPopupClearDuration = 2.seconds
        }
        assertEquals(AutoBattle.ExitReason.Abort, f.run().reason)
        assertEquals(
            listOf(
                "find:repeat",
                "popup:10",
                "popup:10",
                "popup:10",
                "find:repeat",
                "click:continueBoost",
                "click:boost1",
                "click:boostSkip",
                "wait:2.5s",
            ),
            f.trace,
        )
    }

    // #811

    private val notLoaded = "UnsatisfiedLinkError: libfga_ffi.so did not load"
    private val lost = "the engine failed in a read and is not used again in this run: panic: boom"

    private fun Fixture.conditions(class62: Boolean = false, grand16: Boolean = false, npLevel: Boolean = false) {
        every { supportPrefs.score62Check } returns class62
        every { supportPrefs.grandScore16Check } returns grand16
        every { supportPrefs.grandServant } returns true
        every { supportPrefs.npLevelCheck } returns npLevel
    }

    @Test fun `with a score or NP level condition and no engine the battle script taps and refills nothing`() {
        val cases = listOf<Pair<GameServer, Fixture.() -> Unit>>(
            GameServer.Kr to { conditions(class62 = true) },
            GameServer.Jp.Original to { conditions(grand16 = true) },
            GameServer.Kr to { conditions(grand16 = true) },
            GameServer.Kr to { conditions(npLevel = true) },
        )
        for ((server, setUp) in cases) {
            for (start in listOf("menu", "repeat")) {
                val f = Fixture(server).apply {
                    setUp()
                    screen = start
                    repeatVisible = true
                }
                f.scoreEngine.reason = notLoaded
                f.npEngine.why = notLoaded
                val stop = assertIs<AutoBattle.ExitReason.SupportEngineUnavailable>(f.run().reason)
                assertEquals(notLoaded, stop.reason)
                assertEquals(emptyList(), f.trace.filter { it != "find:repeat" })
                verify(exactly = 0) { with(f.api) { any<Location>().click(any()) } }
                verify(exactly = 0) { with(f.api) { any<Region>().click(any()) } }
                verify(exactly = 0) { f.refill.refill() }
            }
        }
    }

    @Test fun `the start check comes before any tap on any screen, the weekly route's selected quest included`() {
        val dialog = Fixture().apply {
            conditions(class62 = true)
            screen = "dialog"
        }
        dialog.scoreEngine.reason = notLoaded
        assertIs<AutoBattle.ExitReason.SupportEngineUnavailable>(dialog.run().reason)
        assertEquals(emptyList(), dialog.trace)
        val route = Fixture().apply { conditions(npLevel = true) }
        route.npEngine.why = notLoaded
        val exit = assertFailsWith<AutoBattle.ExitException> { route.entry.runSelectedQuest() }
        assertIs<AutoBattle.ExitReason.SupportEngineUnavailable>(exit.reason)
        verify(exactly = 0) { route.refill.refill() }
        assertEquals(emptyList(), route.trace)
    }

    @Test fun `an engine lost during a run stops the next run before its quest tap and refill`() {
        val f = Fixture().apply {
            conditions(class62 = true)
            screen = "menu"
        }
        var refills = 0
        every { f.refill.refill() } answers {
            if (++refills > 1) throw AutoBattle.BattleExitException(AutoBattle.ExitReason.Abort)
            f.scoreEngine.reason = lost
            f.screen = "menu"
        }
        val stop = assertIs<AutoBattle.ExitReason.SupportEngineUnavailable>(f.run().reason)
        assertEquals(lost, stop.reason)
        assertEquals(listOf("quest:0", "wait:2.5s"), f.trace.filter { it != "wait:500ms" })
        verify(exactly = 1) { f.refill.refill() }
    }

    @Test fun `an engine lost during a run stops the next Continue before its tap and refill`() {
        val f = Fixture().apply {
            conditions(npLevel = true)
            screen = "repeat"
            repeatVisible = true
        }
        var refills = 0
        every { f.refill.refill() } answers {
            if (++refills > 1) throw AutoBattle.BattleExitException(AutoBattle.ExitReason.Abort)
            f.npEngine.why = lost
        }
        val stop = assertIs<AutoBattle.ExitReason.SupportEngineUnavailable>(f.run().reason)
        assertEquals(lost, stop.reason)
        assertEquals(1, f.trace.count { it == "click:repeat" })
        verify(exactly = 1) { f.refill.refill() }
    }

    @Test fun `without a condition, or without the preferred mode, no engine is asked`() {
        val noCondition = Fixture().apply { screen = "menu" }
        noCondition.scoreEngine.reason = notLoaded
        assertEquals(AutoBattle.ExitReason.Abort, noCondition.run().reason)
        assertEquals("quest:0", noCondition.trace.first())
        assertEquals(0, noCondition.scoreEngine.reasonAsks)

        val firstMode = Fixture().apply {
            conditions(class62 = true, npLevel = true)
            screen = "menu"
        }
        every { firstMode.supportPrefs.selectionMode } returns
            io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum.First
        firstMode.scoreEngine.reason = notLoaded
        firstMode.npEngine.why = notLoaded
        assertEquals(AutoBattle.ExitReason.Abort, firstMode.run().reason)
        assertEquals("quest:0", firstMode.trace.first())
        assertEquals(0, firstMode.scoreEngine.reasonAsks)

        val enGrand = Fixture(GameServer.En.Original).apply {
            conditions(grand16 = true)
            screen = "menu"
        }
        enGrand.scoreEngine.reason = notLoaded
        assertEquals(AutoBattle.ExitReason.Abort, enGrand.run().reason)
        assertEquals(0, enGrand.scoreEngine.reasonAsks)
    }

    @Test fun `an available engine lets the run go on as before`() {
        val f = Fixture().apply {
            conditions(class62 = true, npLevel = true)
            screen = "menu"
        }
        assertEquals(AutoBattle.ExitReason.Abort, f.run().reason)
        assertEquals("quest:0", f.trace.first())
    }

    private fun lostAfterFinishedRun(start: String, setUp: Fixture.() -> Unit = {}) = Fixture().apply {
        conditions(class62 = true)
        screen = "dialog"
        repeatVisible = true
        state.nextStage()
        setUp()
        onLoopWait = {
            scoreEngine.reason = lost
            screen = start
            onLoopWait = null
        }
    }

    private fun Fixture.taps() =
        trace.filter { it.startsWith("quest") || it.startsWith("click") || it.startsWith("popup") }

    @Test fun `a finished run is counted before the check, and its normal end wins over the engine stop`() {
        for (start in listOf("menu", "repeat")) {
            val lost = lostAfterFinishedRun(start)
            val exit = lost.run()
            assertIs<AutoBattle.ExitReason.SupportEngineUnavailable>(exit.reason, start)
            assertEquals(1, exit.state.timesRan, start)
            assertEquals(1, lost.state.runs, start)
            assertEquals(emptyList(), lost.taps(), start)
            verify(exactly = 0) { lost.refill.refill() }

            val limit = lostAfterFinishedRun(start) {
                every { api.prefs.selectedServerConfigPref.shouldLimitRuns } returns true
                every { api.prefs.selectedServerConfigPref.limitRuns } returns 1
            }
            val limited = limit.run()
            assertEquals(1, assertIs<AutoBattle.ExitReason.LimitRuns>(limited.reason, start).count, start)
            assertEquals(1, limited.state.timesRan, start)

            val stopAfter = lostAfterFinishedRun(start) { every { api.prefs.stopAfterThisRun } returns true }
            assertEquals(AutoBattle.ExitReason.StopAfterThisRun, stopAfter.run().reason, start)
            assertEquals(1, stopAfter.state.runs, start)
        }
    }

    @Test fun `the fallback mode needs the engine only when the main mode can fall back`() {
        val manual = Fixture().apply {
            conditions(class62 = true)
            screen = "menu"
        }
        every { manual.supportPrefs.selectionMode } returns
            io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum.Manual
        every { manual.supportPrefs.fallbackTo } returns
            io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum.Preferred
        manual.scoreEngine.reason = notLoaded
        assertEquals(AutoBattle.ExitReason.Abort, manual.run().reason)
        assertEquals(0, manual.scoreEngine.reasonAsks)

        val first = Fixture().apply {
            conditions(class62 = true)
            screen = "menu"
        }
        every { first.supportPrefs.selectionMode } returns
            io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum.First
        every { first.supportPrefs.fallbackTo } returns
            io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum.Preferred
        first.scoreEngine.reason = notLoaded
        assertEquals(notLoaded, assertIs<AutoBattle.ExitReason.SupportEngineUnavailable>(first.run().reason).reason)
        assertEquals(emptyList(), first.trace)
    }

    @Test fun `a stop pressed while the engine loaded ends the run as the user's stop, before any tap`() {
        for (start in listOf("menu", "repeat", "dialog")) {
            val f = Fixture().apply {
                conditions(class62 = true)
                screen = start
                repeatVisible = true
            }
            f.scoreEngine.reason = "the run was stopped before the engine loaded; nothing was loaded"
            f.exitManager.exit()
            assertEquals(AutoBattle.ExitReason.Abort, f.run().reason, start)
            assertEquals(emptyList(), f.trace.filter { it != "find:repeat" }, start)
        }
    }
}
