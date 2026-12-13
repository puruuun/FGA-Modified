package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.entrypoints.AutoWeeklyRoute
import io.github.fate_grand_automata.scripts.entrypoints.SkillLevelScript
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.SkillLevelLocations
import io.github.fate_grand_automata.scripts.modules.EngineSkillUnknownReason
import io.github.fate_grand_automata.scripts.modules.EngineUnavailableException
import io.github.fate_grand_automata.scripts.modules.EngineWeeklyUnknownReason
import io.github.fate_grand_automata.scripts.modules.RunEndingWeeklyEngine
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import io.github.fate_grand_automata.scripts.modules.SkillLevelDigits
import io.github.fate_grand_automata.scripts.modules.SkillLevelMode
import io.github.fate_grand_automata.scripts.modules.SkillLevelPanelReader
import io.github.fate_grand_automata.scripts.modules.SkillLevelScreens
import io.github.fate_grand_automata.scripts.modules.WeeklyCrop
import io.github.fate_grand_automata.scripts.modules.WeeklyRouteDriver
import io.github.fate_grand_automata.scripts.prefs.IPerServerConfigPrefs
import io.github.fate_grand_automata.scripts.weekly.BattleOutcome
import io.github.fate_grand_automata.scripts.weekly.IWeeklyRouteSession
import io.github.fate_grand_automata.scripts.weekly.RouteItem
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import io.github.fate_grand_automata.scripts.weekly.RouteScreen
import io.github.fate_grand_automata.scripts.weekly.SpotOutcome
import io.github.fate_grand_automata.scripts.weekly.StopStatus
import io.github.fate_grand_automata.scripts.weekly.WeeklyRouteRun
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Location
import io.github.lib_automata.OcrText
import io.github.lib_automata.Pattern
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

// #811
class EngineUnavailableStopTest {
    private val lost = "the engine failed in a read and is not used again in this run: panic: boom"
    private val notLoaded = "UnsatisfiedLinkError: libfga_ffi.so did not load"

    private class SkillRun(engine: FakeSkillEngine, mode: SkillLevelMode = SkillLevelMode.Skill) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val loc = mockk<SkillLevelLocations>(relaxed = true)
        val screens = mockk<SkillLevelScreens>(relaxed = true)
        val panelReader = mockk<SkillLevelPanelReader>()
        val exitManager = ExitManager()
        val script = object : SkillLevelScript(
            exitManager,
            api,
            loc,
            screens,
            mockk<SkillLevelDigits>(relaxed = true),
            panelReader,
            mode,
            engine,
        ) {}

        init {
            every { api.prefs.gameServer } returns GameServer.Kr
            every { api.prefs.skillLevel.targets(any()) } returns listOf(5, 0, 0, 0, 0)
            every { api.prefs.skillLevel.checkOnly } returns false
            every { api.useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
            every { screens.onLabel(any()) } returns true
            every { screens.servantSelected() } returns true
        }

        fun exit() = assertFailsWith<SkillLevelScript.ExitException> { script.script() }
    }

    @Test fun `skill level-up does not start with an unavailable engine and taps nothing`() {
        for (reason in listOf(notLoaded, "this build has no skill level engine", "closed")) {
            val run = SkillRun(FakeSkillEngine(why = reason))
            val stop = assertIs<SkillLevelScript.ExitReason.EngineUnavailable>(run.exit().reason)
            assertEquals(reason, stop.reason)
            assertEquals("EngineUnavailable", stop.logName)
            verify(exactly = 0) { with(run.api) { any<Location>().click(any()) } }
            verify(exactly = 0) { run.screens.unlockButtonVisible() }
        }
    }

    private val stopped = "the run was stopped before the engine loaded; nothing was loaded"

    @Test fun `a stop pressed while the engine loaded ends the level-up as the user's stop`() {
        val run = SkillRun(FakeSkillEngine(why = stopped))
        run.exitManager.exit()
        assertIs<SkillLevelScript.ExitReason.Abort>(run.exit().reason)
        verify(exactly = 0) { with(run.api) { any<Location>().click(any()) } }

        val lostOnRead = SkillRun(FakeSkillEngine())
        every { lostOnRead.panelReader.read(any(), any()) } answers {
            lostOnRead.exitManager.exit()
            throw EngineUnavailableException(stopped)
        }
        assertIs<SkillLevelScript.ExitReason.Abort>(lostOnRead.exit().reason)
    }

    @Test fun `append level-up does not start with an unavailable engine either`() {
        val run = SkillRun(FakeSkillEngine(why = notLoaded), SkillLevelMode.Append)
        assertIs<SkillLevelScript.ExitReason.EngineUnavailable>(run.exit().reason)
        verify(exactly = 0) { with(run.api) { any<Location>().click(any()) } }
    }

    @Test fun `a wrong screen is still reported before the engine is asked`() {
        val run = SkillRun(FakeSkillEngine(why = notLoaded))
        every { run.screens.onLabel(any()) } returns false
        assertIs<SkillLevelScript.ExitReason.WrongScreen>(run.exit().reason)
    }

    @Test fun `an engine lost during the run ends the level-up at the panel read without a confirm`() {
        val run = SkillRun(FakeSkillEngine())
        every { run.panelReader.read(any(), any()) } throws EngineUnavailableException(lost)
        val stop = assertIs<SkillLevelScript.ExitReason.EngineUnavailable>(run.exit().reason)
        assertEquals(lost, stop.reason)
        verify(exactly = 0) { run.loc.dialogConfirm(any()) }
    }

    @Test fun `a skill level read that did not answer within its deadline ends the level-up with the restart reason`() {
        val timedOut = engineTimedOut("readSkillLevel")
        val engine = FakeSkillEngine(mapOf(SkillLevelCrop.SkillPanel to listOf(FakeSkillEngine.engineError(timedOut))))
        val f = SkillReaderFixture()
        val panel = SkillLevelPanelReader(f.api, f.loc, engine = engine)
        val run = SkillRun(FakeSkillEngine())
        every { run.panelReader.read(any(), any()) } answers { panel.read(SkillLevelMode.Skill, 0) }
        val stop = assertIs<SkillLevelScript.ExitReason.EngineUnavailable>(run.exit().reason)
        assertEquals(timedOut, stop.reason)
        verify(exactly = 0) { run.loc.dialogConfirm(any()) }
        assertEquals(timedOut, engine.unavailableReason)
    }

    @Test fun `an available engine starts the level-up as before`() {
        val run = SkillRun(FakeSkillEngine())
        every { run.panelReader.read(any(), any()) } throws IllegalStateException("past the engine check")
        assertIs<SkillLevelScript.ExitReason.Unexpected>(run.exit().reason)
    }

    private fun digits(f: SkillReaderFixture, engine: FakeSkillEngine) = SkillLevelDigits(f.api, f.loc, engine)

    @Test fun `the dialog reader ends the run when the engine is gone`() {
        val f = SkillReaderFixture()
        val reader = digits(f, FakeSkillEngine(why = lost))
        assertEquals(lost, assertFailsWith<EngineUnavailableException> { reader.read(SkillLevelMode.Skill) }.reason)
    }

    @Test fun `the dialog reader ends the run when a read itself loses the engine`() {
        val f = SkillReaderFixture()
        val engine =
            FakeSkillEngine(mapOf(SkillLevelCrop.SkillCurrent to listOf(FakeSkillEngine.engineError("panic: boom"))))
        val reader = digits(f, engine)
        assertFailsWith<EngineUnavailableException> { reader.read(SkillLevelMode.Skill) }
    }

    @Test fun `a refusal of the reader is an unread side, not a stop`() {
        val f = SkillReaderFixture()
        val engine = FakeSkillEngine(
            mapOf(
                SkillLevelCrop.SkillCurrent to listOf(FakeSkillEngine.refused(EngineSkillUnknownReason.Blank, "")),
                SkillLevelCrop.SkillNext to listOf(FakeSkillEngine.level(SkillLevelCrop.SkillNext, 5)),
            ),
        )
        val reading = digits(f, engine).read(SkillLevelMode.Skill)
        assertEquals(null, reading.current)
        assertEquals("Blank", reading.currentUnread)
        assertEquals(5, reading.next)
    }

    @Test fun `a crop without gray pixels ends the run although the engine stays loaded`() {
        val f = SkillReaderFixture()
        val engine = FakeSkillEngine(mapOf(SkillLevelCrop.SkillCurrent to listOf(FakeSkillEngine.cropError())))
        val reader = digits(f, engine)
        assertEquals(
            FakeSkillEngine.NOT_GRAY,
            assertFailsWith<EngineUnavailableException> { reader.read(SkillLevelMode.Skill) }.reason,
        )
    }

    private class RecordingSink : io.github.fate_grand_automata.scripts.diagnostics.IReaderDiagnostics {
        override val enabled = true
        override val runId = "run"
        var records = 0
        override fun record(reader: String, stem: String, images: Map<String, Pattern>, json: String) {
            records++
        }
    }

    @Test
    fun `with the reader diagnostics on a gone engine still ends the dialog and panel reads, after the record`() {
        val f = SkillReaderFixture()
        val sink = RecordingSink()
        val recorder = io.github.fate_grand_automata.scripts.modules.SkillLevelEngineRecorder(f.api, sink)
        val reader = SkillLevelDigits(f.api, f.loc, FakeSkillEngine(why = lost), recorder)
        assertFailsWith<EngineUnavailableException> { reader.read(SkillLevelMode.Skill) }
        assertEquals(1, sink.records)
        val panel = SkillLevelPanelReader(f.api, f.loc, engine = FakeSkillEngine(why = lost), recorder = recorder)
        assertFailsWith<EngineUnavailableException> { panel.read(SkillLevelMode.Skill, 0) }
        assertEquals(2, sink.records)
    }

    @Test fun `with the reader diagnostics switch on an error answer still ends the dialog read`() {
        val f = SkillReaderFixture()
        val sink = RecordingSink()
        val recorder = io.github.fate_grand_automata.scripts.modules.SkillLevelEngineRecorder(f.api, sink)
        val engine = FakeSkillEngine(mapOf(SkillLevelCrop.SkillCurrent to listOf(FakeSkillEngine.cropError())))
        assertFailsWith<EngineUnavailableException> {
            SkillLevelDigits(f.api, f.loc, engine, recorder).read(SkillLevelMode.Skill)
        }
    }

    @Test fun `the panel reader ends the run when the engine is gone`() {
        val f = SkillReaderFixture()
        val reader = SkillLevelPanelReader(f.api, f.loc, engine = FakeSkillEngine(why = lost))
        assertFailsWith<EngineUnavailableException> { reader.read(SkillLevelMode.Skill, 0) }
    }

    @Test fun `the panel reader ends the run when its own read loses the engine`() {
        val f = SkillReaderFixture()
        val engine =
            FakeSkillEngine(mapOf(SkillLevelCrop.SkillPanel to listOf(FakeSkillEngine.engineError("panic: boom"))))
        val reader = SkillLevelPanelReader(f.api, f.loc, engine = engine)
        assertFailsWith<EngineUnavailableException> { reader.read(SkillLevelMode.Skill, 0) }
    }

    private val vaultQuest = RouteQuest(94061636, 1002, 100, "Chaldea Gate", "vault", "vault", 5, "free", "repeatLast")
    private fun items(vault: Boolean = false) = if (vault) {
        listOf(RouteItem(vaultQuest, 1))
    } else {
        (1..2).map { RouteItem(RouteQuest(it, 100, 100, "chapter", "spot", "name", 5, "free", "repeatLast"), 2) }
    }

    private class Route(engine: FakeWeeklyEngine, items: List<RouteItem>, probe: Boolean = false) {
        val config = mockk<IPerServerConfigPrefs>(relaxed = true)
        var limit = 17
        var enabled = false
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val battle = mockk<AutoBattle>(relaxed = true)
        val driver = mockk<WeeklyRouteDriver>(relaxed = true)
        val session = object : IWeeklyRouteSession {
            override var run: WeeklyRouteRun? =
                WeeklyRouteRun("JP", items, emptyList(), emptyMap(), File("unused")).copy(probe = probe)
        }
        val exitManager = ExitManager()
        val script = AutoWeeklyRoute(exitManager, api, session, driver, battle, RunEndingWeeklyEngine(engine))

        init {
            every { config.limitRuns } answers { limit }
            every { config.limitRuns = any() } answers { limit = firstArg() }
            every { config.shouldLimitRuns } answers { enabled }
            every { config.shouldLimitRuns = any() } answers { enabled = firstArg() }
            every { api.prefs.selectedServerConfigPref } returns config
            every { driver.screen() } returns RouteScreen.Home
            every { driver.openList(any()) } returns true
            every { driver.openChapter(any()) } returns true
            every { driver.prepareMap(any()) } returns true
            every { driver.closePanel() } returns true
            every { driver.battle(any(), any()) } answers { BattleOutcome(secondArg(), true) }
        }

        fun exit() = assertFailsWith<AutoWeeklyRoute.ExitException> { script.script() }.reason
    }

    @Test fun `the weekly route does not start with an unavailable engine, the vault-only route included`() {
        for (vault in listOf(false, true)) {
            val route = Route(FakeWeeklyEngine(why = notLoaded), items(vault))
            val reason = assertIs<AutoWeeklyRoute.ExitReason.EngineUnavailable>(route.exit())
            assertEquals(notLoaded, reason.reason)
            verify(exactly = 0) { route.driver.openList(any()) }
            verify(exactly = 0) { route.driver.openSpot(any()) }
            verify(exactly = 0) { route.driver.battle(any(), any()) }
            assertNull(route.session.run)
        }
    }

    @Test fun `a stop pressed while the engine loaded ends the route as the user's stop, silently`() {
        for (probe in listOf(false, true)) {
            val route = Route(FakeWeeklyEngine(why = stopped), items(), probe = probe)
            route.exitManager.exit()
            assertFailsWith<io.github.lib_automata.ScriptAbortException> { route.script.script() }
            verify(exactly = 0) { route.driver.openList(any()) }
            assertNull(route.session.run)
        }
    }

    @Test fun `the weekly route probe does not start with an unavailable engine`() {
        val route = Route(FakeWeeklyEngine(why = notLoaded), items(), probe = true)
        assertIs<AutoWeeklyRoute.ExitReason.EngineUnavailable>(route.exit())
        verify(exactly = 0) { route.driver.openList(any()) }
        verify(exactly = 1) { route.driver.abortDiagnostic() }
        verify(exactly = 1) { route.driver.close() }
    }

    @Test fun `the Korean recogniser failing ends a KR route at the read that needs it, before the next tap`() {
        val why = "the Korean recogniser did not load"
        val route = Route(FakeWeeklyEngine(koreanWhy = why), items())
        every { route.driver.openSpot(any()) } answers {
            RunEndingWeeklyEngine(FakeWeeklyEngine(koreanWhy = why)).unavailableReason(WeeklyCrop.KrName)
            SpotOutcome.Started
        }
        val reason = assertIs<AutoWeeklyRoute.ExitReason.EngineUnavailable>(route.exit())
        assertEquals(why, reason.reason)
        verify(exactly = 0) { route.driver.battle(any(), any()) }
    }

    @Test fun `an engine lost in the middle of the route ends it at that read and is not a navigation error`() {
        val route = Route(FakeWeeklyEngine(), items())
        every { route.driver.openSpot(any()) } throws EngineUnavailableException(lost)
        val reason = assertIs<AutoWeeklyRoute.ExitReason.EngineUnavailable>(route.exit())
        assertEquals(lost, reason.reason)
        assertEquals(2, reason.results.size)
        assertTrue(reason.results.all { it.done == 0 })
        verify(exactly = 1) { route.driver.openSpot(any()) }
        verify(exactly = 0) { route.driver.battle(any(), any()) }
        verify(exactly = 1) { route.battle.finishRun(false) }
        assertEquals(17, route.limit)
        assertNull(route.session.run)
    }

    @Test fun `a weekly read that did not answer within its deadline ends the route with the restart reason`() {
        val timedOut = engineTimedOut("readWeekly")
        val engine = FakeWeeklyEngine(mapOf(WeeklyCrop.PanelAp to listOf(FakeWeeklyEngine.engineError(timedOut))))
        val route = Route(engine, items())
        every { route.driver.openSpot(any()) } answers {
            RunEndingWeeklyEngine(engine).readWeekly(crop, WeeklyCrop.PanelAp)
            SpotOutcome.Started
        }
        val reason = assertIs<AutoWeeklyRoute.ExitReason.EngineUnavailable>(route.exit())
        assertEquals(timedOut, reason.reason)
        verify(exactly = 1) { route.driver.openSpot(any()) }
        verify(exactly = 0) { route.driver.battle(any(), any()) }
        assertEquals(timedOut, engine.unavailableReason)
        assertNull(route.session.run)
    }

    @Test fun `an engine lost in the middle of the probe ends it`() {
        val route = Route(FakeWeeklyEngine(), items(), probe = true)
        every { route.driver.probeSpot(any()) } throws EngineUnavailableException(lost)
        assertIs<AutoWeeklyRoute.ExitReason.EngineUnavailable>(route.exit())
    }

    private val koreanStopped = "the run was stopped before the Korean recogniser loaded; nothing was loaded"

    private fun Route.routeLog(): List<String> {
        val lines = mutableListOf<String>()
        val messages = mockk<IScriptMessages>(relaxed = true)
        every { messages.log(any()) } answers {
            (firstArg<ScriptLog>() as? ScriptLog.WeeklyRoute)?.let { lines += it.message }
        }
        every { api.messages } returns messages
        return lines
    }

    @Test fun `a stop during the Korean recogniser's load in the middle of the route is the user's stop`() {
        val route = Route(FakeWeeklyEngine(), items())
        val log = route.routeLog()
        every { route.driver.openSpot(any()) } answers {
            route.exitManager.exit()
            throw EngineUnavailableException(koreanStopped)
        }
        val reason = assertIs<AutoWeeklyRoute.ExitReason.Finished>(route.exit())
        assertTrue(reason.userStopped)
        assertTrue(log.none { "EngineUnavailable" in it }, log.toString())
        verify(exactly = 0) { route.driver.battle(any(), any()) }
        assertNull(route.session.run)
    }

    @Test fun `a stop during the Korean recogniser's load in the middle of the probe is the user's stop`() {
        val route = Route(FakeWeeklyEngine(), items(), probe = true)
        val log = route.routeLog()
        every { route.driver.probeSpot(any()) } answers {
            route.exitManager.exit()
            throw EngineUnavailableException(koreanStopped)
        }
        val reason = assertIs<AutoWeeklyRoute.ExitReason.Probed>(route.exit())
        assertTrue(reason.userStopped)
        assertTrue(log.none { "EngineUnavailable" in it }, log.toString())
    }

    @Test fun `any other failure of the route is still a navigation error that ends it with its results`() {
        val route = Route(FakeWeeklyEngine(), items())
        every { route.driver.openSpot(any()) } throws IllegalStateException("map")
        assertIs<AutoWeeklyRoute.ExitReason.Finished>(route.exit())
    }

    @Test fun `an available engine runs the route as before`() {
        val route = Route(FakeWeeklyEngine(), items())
        every { route.driver.openSpot(any()) } returns SpotOutcome.Started
        val reason = assertIs<AutoWeeklyRoute.ExitReason.Finished>(route.exit())
        assertTrue(reason.results.all { it.done == 2 && it.status == StopStatus.Done })
    }

    private val crop = mockk<Pattern>()

    @Test fun `the decorator keeps the plain answer for the start check and throws for a panel read`() {
        val engine = RunEndingWeeklyEngine(FakeWeeklyEngine(why = lost))
        assertEquals(lost, engine.unavailableReason)
        assertEquals(
            lost,
            assertFailsWith<EngineUnavailableException> { engine.unavailableReason(WeeklyCrop.PanelAp) }.reason,
        )
        assertFailsWith<EngineUnavailableException> { engine.unavailableReason(WeeklyCrop.KrName) }
    }

    @Test fun `the decorator ends the run at the read that loses the engine`() {
        val fake = FakeWeeklyEngine(mapOf(WeeklyCrop.PanelAp to listOf(FakeWeeklyEngine.engineError("panic: boom"))))
        assertFailsWith<EngineUnavailableException> { RunEndingWeeklyEngine(fake).readWeekly(crop, WeeklyCrop.PanelAp) }
    }

    @Test fun `the decorator passes refusals through and ends the run on a failing Korean recogniser`() {
        val why = "the Korean recogniser did not load"
        val fake = FakeWeeklyEngine(
            mapOf(
                WeeklyCrop.PanelAp to listOf(
                    FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.Blank),
                    FakeWeeklyEngine.ap(21),
                ),
            ),
            koreanWhy = why,
        )
        val engine = RunEndingWeeklyEngine(fake)
        assertNull(engine.readWeekly(crop, WeeklyCrop.PanelAp).apOrNull)
        assertEquals(21, engine.readWeekly(crop, WeeklyCrop.PanelAp).apOrNull)
        assertNull(engine.unavailableReason(WeeklyCrop.PanelAp))
        for (kind in listOf(WeeklyCrop.KrName, WeeklyCrop.KrSpot, WeeklyCrop.KrVaultName)) {
            assertEquals(
                why,
                assertFailsWith<EngineUnavailableException> { engine.unavailableReason(kind) }.reason,
                "$kind",
            )
        }
    }

    @Test fun `the decorator ends the run on a crop error although the engine stays loaded`() {
        val fake = FakeWeeklyEngine(mapOf(WeeklyCrop.PanelAp to listOf(FakeWeeklyEngine.cropError())))
        val error = assertFailsWith<EngineUnavailableException> {
            RunEndingWeeklyEngine(fake).readWeekly(crop, WeeklyCrop.PanelAp)
        }
        assertEquals(FakeWeeklyEngine.NOT_GRAY, error.reason)
        assertNull(fake.unavailableReason)
    }

    private fun answering(why: String?, answer: io.github.fate_grand_automata.scripts.modules.EngineWeekly) =
        object : io.github.fate_grand_automata.scripts.modules.WeeklyEngine {
            override val unavailableReason = why
            override val loadTime: kotlin.time.Duration? = null
            override fun readWeekly(crop: Pattern, kind: WeeklyCrop) = answer
        }

    @Test
    fun `the decorator ends the run on an unavailable answer of a gone engine, or the Korean recogniser with it up`() {
        val unavailable = io.github.fate_grand_automata.scripts.modules.EngineWeekly.unknown(
            EngineWeeklyUnknownReason.Unavailable,
            "no engine",
        )
        val gone = RunEndingWeeklyEngine(answering("the engine is gone", unavailable))
        assertFailsWith<EngineUnavailableException> { gone.readWeekly(crop, WeeklyCrop.PanelAp) }
        val korean = RunEndingWeeklyEngine(answering(null, unavailable))
        assertFailsWith<EngineUnavailableException> { korean.readWeekly(crop, WeeklyCrop.KrName) }
    }

    private class Vault(
        engine: io.github.fate_grand_automata.scripts.modules.WeeklyEngine,
        recorder: io.github.fate_grand_automata.scripts.modules.WeeklyEngineRecorder? = null,
    ) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val loc = mockk<io.github.fate_grand_automata.scripts.locations.WeeklyRouteLocations>(relaxed = true)
        val anchor = io.github.fate_grand_automata.scripts.locations.WeeklyVaultAnchor(Location(400, 400))
        val apCrop = mockk<Pattern>(relaxed = true, name = "vaultAp")
        val colorCrop = mockk<Pattern>(relaxed = true, name = "vaultColor")
        val reader: io.github.fate_grand_automata.scripts.modules.WeeklyVaultReader
        val driver: WeeklyRouteDriver

        init {
            every { api.prefs.gameServer } returns GameServer.Jp.Original
            every { api.useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
            every { api.useColor<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
            every { loc.scriptArea } returns io.github.lib_automata.Region(0, 0, 2560, 1440)
            every { loc.listArea } returns io.github.lib_automata.Region(100, 200, 1500, 1140)
            every { with(api) { loc.listArea.findAll(any(), any()) } } returns listOf(
                io.github.lib_automata.Match(io.github.lib_automata.Region(400, 400, 40, 40), 0.95),
            )
            every { with(api) { anchor.ap.getPattern(any()) } } returns apCrop
            every { with(api) { anchor.color.getPattern(any()) } } returns colorCrop
            every { colorCrop.meanColor() } returns io.github.lib_automata.MeanColor(255.0, 190.0, 0.0)
            reader = if (recorder == null) {
                io.github.fate_grand_automata.scripts.modules.WeeklyVaultReader(
                    api,
                    loc,
                    io.github.lib_automata.ExitManager(),
                    engine = engine,
                )
            } else {
                io.github.fate_grand_automata.scripts.modules.WeeklyVaultReader(
                    api,
                    loc,
                    io.github.lib_automata.ExitManager(),
                    engine = engine,
                    recorder = recorder,
                )
            }
            driver = spyk(
                WeeklyRouteDriver(
                    api, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
                    mockk(relaxed = true),
                    mockk(relaxed = true),
                    io.github.fate_grand_automata.scripts.models.battle.BattleState(),
                    mockk(relaxed = true),
                    mockk(relaxed = true), mockk(relaxed = true), reader,
                ),
            )
            every { driver.screen() } returns RouteScreen.List
            every { driver.dailyList() } returns true
        }

        fun taps() = io.mockk.verify(exactly = 0) { with(api) { any<Location>().click(any()) } }
    }

    @Test fun `a vault read after the engine is lost ends the route and the yellow panel is not tapped`() {
        for (probe in listOf(false, true)) {
            val vault = Vault(RunEndingWeeklyEngine(FakeWeeklyEngine(why = lost)))
            assertFailsWith<EngineUnavailableException> {
                if (probe) {
                    vault.driver.probeSpot(vaultQuest.copy(ap = 5))
                } else {
                    vault.driver.openSpot(
                        vaultQuest.copy(ap = 5),
                    )
                }
            }
            vault.taps()
        }
    }

    @Test
    fun `an engine error on the vault AP read, after the name read, ends the route without a yellow panel tap`() {
        val fake = FakeWeeklyEngine(
            mapOf(
                WeeklyCrop.VaultName to listOf(FakeWeeklyEngine.text("宝物庫の扉を開け 初級")),
                WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.engineError("panic: boom")),
            ),
        )
        val vault = Vault(RunEndingWeeklyEngine(fake))
        assertFailsWith<EngineUnavailableException> { vault.driver.openSpot(vaultQuest) }
        vault.taps()
    }

    @Test fun `a crop error on the vault read ends the route even though the engine stays loaded`() {
        val vault = Vault(
            RunEndingWeeklyEngine(
                FakeWeeklyEngine(
                    mapOf(
                        WeeklyCrop.VaultName to listOf(FakeWeeklyEngine.text("宝物庫の扉を開け 初級")),
                        WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.cropError()),
                    ),
                ),
            ),
        )
        assertFailsWith<EngineUnavailableException> { vault.driver.openSpot(vaultQuest) }
        vault.taps()
    }

    @Test fun `the vault reader itself ends the route on a gone engine or an error answer, without the decorator`() {
        assertFailsWith<EngineUnavailableException> { Vault(FakeWeeklyEngine(why = lost)).reader.read() }
        assertFailsWith<EngineUnavailableException> {
            Vault(
                FakeWeeklyEngine(
                    mapOf(
                        WeeklyCrop.VaultName to listOf(FakeWeeklyEngine.refused(EngineWeeklyUnknownReason.Blank)),
                        WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.cropError()),
                    ),
                ),
            ).reader.read()
        }
    }

    @Test fun `with the reader diagnostics switch on a gone engine still ends the vault read`() {
        val sink = RecordingSink()
        val recorder = io.github.fate_grand_automata.scripts.modules.WeeklyEngineRecorder(
            mockk<IFgoAutomataApi>(relaxed = true),
            sink,
        )
        assertFailsWith<EngineUnavailableException> { Vault(FakeWeeklyEngine(why = lost), recorder).reader.read() }
    }

    @Test fun `an available engine reads the vault AP and the yellow panel is tapped`() {
        val vault = Vault(
            RunEndingWeeklyEngine(
                FakeWeeklyEngine(
                    mapOf(
                        WeeklyCrop.VaultAp to listOf(FakeWeeklyEngine.ap(10)),
                        WeeklyCrop.VaultName to listOf(FakeWeeklyEngine.text("宝物庫の扉を開け 初級")),
                    ),
                ),
            ),
        )
        io.mockk.mockkObject(io.github.fate_grand_automata.scripts.weekly.ListScrollbar)
        try {
            every {
                io.github.fate_grand_automata.scripts.weekly.ListScrollbar.read(any<IFgoAutomataApi>(), any(), any())
            } returns
                io.github.fate_grand_automata.scripts.weekly.ListScrollbar.State(top = true, bottom = false)
            assertEquals(SpotOutcome.Started, vault.driver.openSpot(vaultQuest))
        } finally {
            io.mockk.unmockkObject(io.github.fate_grand_automata.scripts.weekly.ListScrollbar)
        }
        io.mockk.verify(exactly = 1) { with(vault.api) { vault.anchor.tap.click(1) } }
    }
}
