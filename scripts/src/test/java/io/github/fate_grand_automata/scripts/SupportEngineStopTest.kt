package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum
import io.github.fate_grand_automata.scripts.locations.SupportScoreLayout
import io.github.fate_grand_automata.scripts.modules.EngineUnavailableException
import io.github.fate_grand_automata.scripts.modules.Support
import io.github.fate_grand_automata.scripts.modules.SupportClassPicker
import io.github.fate_grand_automata.scripts.modules.SupportModeDecider
import io.github.fate_grand_automata.scripts.modules.SupportScreen
import io.github.fate_grand_automata.scripts.modules.SupportScreenRefresher
import io.github.fate_grand_automata.scripts.modules.SupportSelectionLoop
import io.github.fate_grand_automata.scripts.modules.failure
import io.github.fate_grand_automata.scripts.prefs.ISupportPreferences
import io.github.fate_grand_automata.scripts.prefs.ISupportPreferencesCommon
import io.github.fate_grand_automata.scripts.supportSelection.AppendSkillSelection
import io.github.fate_grand_automata.scripts.supportSelection.CESelection
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpLevel
import io.github.fate_grand_automata.scripts.supportSelection.EngineNpUnknownReason
import io.github.fate_grand_automata.scripts.supportSelection.EngineScore
import io.github.fate_grand_automata.scripts.supportSelection.EngineSupportScoreReader
import io.github.fate_grand_automata.scripts.supportSelection.EngineUnknownReason
import io.github.fate_grand_automata.scripts.supportSelection.NoblePhantasmSelection
import io.github.fate_grand_automata.scripts.supportSelection.NpLevelRead
import io.github.fate_grand_automata.scripts.supportSelection.PreferredSupportSelection
import io.github.fate_grand_automata.scripts.supportSelection.ServantSelection
import io.github.fate_grand_automata.scripts.supportSelection.SupportBounds
import io.github.fate_grand_automata.scripts.supportSelection.SupportBoundsFinder
import io.github.fate_grand_automata.scripts.supportSelection.SupportEngineCheck
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelEngine
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelReader
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpSelection
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreSelection
import io.github.fate_grand_automata.scripts.supportSelection.SupportSelectionGrandChecker
import io.github.fate_grand_automata.scripts.supportSelection.SupportSelectionProvider
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.ScriptAbortException
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.time.Duration

// #811, owner 2026-12-02
class SupportEngineStopTest {
    @kotlin.test.AfterTest
    fun releaseMocks() = io.mockk.clearAllMocks()

    private val notLoaded = "UnsatisfiedLinkError: libfga_ffi.so did not load"
    private val lost = "the engine failed in a read and is not used again in this run: panic: boom"

    private class NpEngine(var reason: String? = null) : SupportNpLevelEngine {
        var asks = 0
        override val unavailableReason: String? get() = reason.also { asks++ }
        override val loadTime: Duration? = null
        override fun readNpLevel(suffix: Pattern): EngineNpLevel = error("the NP reader is mocked in this test")
    }

    private class Run(
        server: GameServer = GameServer.Jp.Original,
        class62: Boolean = false,
        grand16: Boolean = false,
        grandServant: Boolean = true,
        npLevel: Boolean = false,
        servants: List<String> = emptyList(),
        engineReason: String? = null,
        npEngineReason: String? = null,
        answers: List<EngineScore> = emptyList(),
        val fallback: SupportSelectionModeEnum = SupportSelectionModeEnum.First,
        npFake: FakeNpEngine? = null,
    ) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val messages = mockk<IScriptMessages>(relaxed = true)
        val logs = mutableListOf<ScriptLog>()
        val prefs = mockk<ISupportPreferences>(relaxed = true)
        val rows = List(3) { SupportBounds(Region(76, 208 + 400 * it, 2356, 428)) }
        val fields = rows.map { mockk<Pattern>(relaxed = true) }
        private val queue = ArrayDeque(answers)
        val engine = FakeSupportScoreEngine(engineReason) { queue.removeFirst() }
        val npEngine = NpEngine(npEngineReason)
        val npReader: SupportNpLevelReader = if (npFake != null) SupportNpLevelReader(api, engine = npFake) else mockk()
        val exitManager = ExitManager()
        val screen = mockk<SupportScreen>(relaxed = true)
        val refresher = mockk<SupportScreenRefresher>(relaxed = true)
        val classPicker = mockk<SupportClassPicker>(relaxed = true)
        val decider = mockk<SupportModeDecider>()
        val first = mockk<SupportSelectionProvider>()
        val support: Support

        init {
            every { api.prefs.gameServer } returns server
            every { api.messages } returns messages
            every { messages.log(any()) } answers { logs += firstArg<ScriptLog>() }
            every { api.useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
            every { prefs.preferredServants } returns servants
            every { prefs.preferredCEs } returns emptyList()
            every { prefs.preferredNoblePhantasms } returns emptyList()
            every { prefs.friendNames } returns emptyList()
            every { prefs.friendsOnly } returns false
            every { prefs.score62Check } returns class62
            every { prefs.grandScore16Check } returns grand16
            every { prefs.grandServant } returns grandServant
            every { prefs.npLevelCheck } returns npLevel
            every { prefs.minimumNpLevel } returns 3
            every { prefs.selectionMode } returns SupportSelectionModeEnum.Preferred
            every { prefs.fallbackTo } returns fallback
            if (npFake != null) npRows()
            rows.forEachIndexed { i, row ->
                every { fields[i].width } returns 60
                every { fields[i].height } returns 30
                every {
                    with(api) {
                        SupportScoreLayout.numberRegion(row.region).getPattern(EngineSupportScoreReader.FIELD_TAG)
                    }
                } returns fields[i]
            }
            val finder = mockk<SupportBoundsFinder>()
            every { finder.all() } returns rows
            val servantSelection = mockk<ServantSelection>()
            every { servantSelection.check(any(), any()) } returns true
            val ces = mockk<CESelection>()
            every { ces.check(any(), any()) } returns true
            val append = mockk<AppendSkillSelection>()
            every { append.enabled } returns false
            val noblePhantasms = mockk<NoblePhantasmSelection>()
            every { noblePhantasms.check(any(), any()) } returns true
            val preferred = PreferredSupportSelection(
                prefs, api, finder, mockk(relaxed = true),
                mockk<SupportSelectionGrandChecker>().also {
                    every { it.isGrand(any()) } returns true
                },
                servantSelection, ces, mockk(relaxed = true), append,
                SupportScoreSelection(api, prefs, EngineSupportScoreReader(api, engine)),
                SupportNpSelection(
                    api,
                    prefs,
                    npReader,
                ),
                noblePhantasms, mockk(relaxed = true),
            )
            every { decider.decide(SupportSelectionModeEnum.Preferred) } returns preferred
            every { decider.decide(SupportSelectionModeEnum.First) } returns first
            every { first.select() } returns
                io.github.fate_grand_automata.scripts.supportSelection.SupportSelectionResult.Done
            val common = mockk<ISupportPreferencesCommon>()
            every { common.swipesPerUpdate } returns 2
            every { common.maxUpdates } returns 1
            every { classPicker.shouldAlsoCheckAll() } returns false
            val loop = SupportSelectionLoop(screen, common, refresher, classPicker)
            support =
                Support(decider, loop, prefs, SupportEngineCheck(api, prefs, engine, npFake ?: npEngine), exitManager)
        }

        private fun npRows() {
            val white = mockk<Pattern>(relaxed = true)
            val gold = mockk<Pattern>(relaxed = true)
            for (template in listOf(white, gold)) {
                every { template.width } returns 31
                every { template.height } returns 24
            }
            every {
                api.images[
                    io.github.fate_grand_automata.scripts.Images.SupportNpLevelPrefix,
                    GameServer.Kr,
                ]
            } returns white
            every {
                api.images[
                    io.github.fate_grand_automata.scripts.Images.SupportNpLevelPrefixGold,
                    GameServer.Kr,
                ]
            } returns gold
            val suffix = mockk<Pattern>(relaxed = true)
            every { suffix.width } returns 52
            every { suffix.height } returns 28
            every { with(api) { any<Region>().getPattern(any()) } } returns suffix
            every { with(api) { any<Region>().findAll(any(), any()) } } returns emptyList()
            for (row in rows) {
                val search = io.github.fate_grand_automata.scripts.locations.SupportNpLayout.nameRegion(row.region)
                every { with(api) { search.findAll(white, any()) } } returns
                    listOf(io.github.lib_automata.Match(Region(1300, row.region.y + 272, 62, 48), 0.95))
            }
        }

        fun stop(): AutoBattle.ExitReason.SupportEngineUnavailable {
            val exit = assertFailsWith<AutoBattle.BattleExitException> { support.selectSupport() }
            return assertIs<AutoBattle.ExitReason.SupportEngineUnavailable>(exit.reason)
        }

        fun clicks(row: Int) = verify(exactly = 1) { with(api) { rows[row].region.click(any()) } }

        fun noClick() = verify(exactly = 0) { with(api) { any<Region>().click(any()) } }

        fun untouched() {
            verify(exactly = 0) { refresher.waitForSupportScreenToLoad() }
            verify(exactly = 0) { refresher.refreshSupportList() }
            verify(exactly = 0) { classPicker.selectSupportClass(any()) }
            verify(exactly = 0) { screen.scrollDown() }
            verify(exactly = 0) { screen.scrollToTop() }
            verify(exactly = 0) { screen.refresh() }
            noClick()
        }

        val scoreLogs get() = logs.filterIsInstance<ScriptLog.SupportScoreConditions>()
    }

    @Test
    fun `a score or NP level condition with an unavailable engine stops before the support screen is touched`() {
        val conditions = listOf<(String) -> Run>(
            { Run(class62 = true, engineReason = it, npEngineReason = it) },
            { Run(grand16 = true, engineReason = it, npEngineReason = it) },
            { Run(npLevel = true, servants = listOf("servant"), engineReason = it, npEngineReason = it) },
            { Run(GameServer.Kr, class62 = true, engineReason = it, npEngineReason = it) },
        )
        for (make in conditions) {
            for (reason in listOf(
                notLoaded,
                "this build has no support-score engine",
                "the engine was closed at the end of the run",
            )) {
                val run = make(reason)
                assertEquals(reason, run.stop().reason)
                run.untouched()
                assertThat(run.engine.reads).isEmpty()
                verify(exactly = 0) { run.npReader.readLevel(any(), any(), any()) }
                verify(exactly = 0) { run.decider.decide(any()) }
            }
        }
    }

    @Test
    fun `a fallback to the preferred mode is checked before its loop starts`() {
        val run = Run(class62 = true, engineReason = notLoaded)
        every { run.prefs.selectionMode } returns SupportSelectionModeEnum.First
        every { run.prefs.fallbackTo } returns SupportSelectionModeEnum.Preferred
        every { run.first.select() } returns
            io.github.fate_grand_automata.scripts.supportSelection.SupportSelectionResult.ScrollDown
        assertEquals(notLoaded, run.stop().reason)
        verify(exactly = 0) { run.decider.decide(SupportSelectionModeEnum.Preferred) }
        assertThat(run.engine.reads).isEmpty()
    }

    @Test
    fun `a +16 condition on Korean servers needs the engine`() {
        val run = Run(GameServer.Kr, grand16 = true, servants = listOf("servant"), engineReason = notLoaded)
        assertEquals(notLoaded, run.stop().reason)
        run.noClick()
    }

    @Test
    fun `a +16 condition where Grand scores are not shown needs no engine`() {
        val run = Run(
            GameServer.En.Original,
            grand16 = true,
            servants = listOf("servant"),
            engineReason = notLoaded,
            npEngineReason = notLoaded,
        )
        run.support.selectSupport()
        run.clicks(0)
        assertThat(run.engine.reasonAsks).isEqualTo(0)
        assertThat(run.npEngine.asks).isEqualTo(0)
    }

    @Test
    fun `a +16 condition with Grand Servant off needs no engine`() {
        val run = Run(
            GameServer.Jp.Original,
            grand16 = true,
            grandServant = false,
            servants = listOf("servant"),
            engineReason = notLoaded,
            npEngineReason = notLoaded,
        )
        run.support.selectSupport()
        assertThat(run.engine.reasonAsks).isEqualTo(0)
        assertThat(run.npEngine.asks).isEqualTo(0)
    }

    @Test
    fun `without a score or NP level condition no engine is asked`() {
        val run = Run(servants = listOf("servant"), engineReason = notLoaded, npEngineReason = notLoaded)
        run.support.selectSupport()
        run.clicks(0)
        assertThat(run.engine.reasonAsks).isEqualTo(0)
        assertThat(run.npEngine.asks).isEqualTo(0)
        assertThat(run.engine.reads).isEmpty()
        verify(exactly = 0) { run.npReader.readLevel(any(), any(), any()) }
    }

    @Test
    fun `an engine lost at a row stops there with no further tap, scroll, refresh or fallback`() {
        for (failure in listOf(EngineAnswers.engineError("panic: boom"), EngineAnswers.unavailable())) {
            val run = Run(
                class62 = true,
                grand16 = true,
                answers =
                listOf(EngineAnswers.refused(EngineUnknownReason.Clipped), failure, EngineAnswers.compound(62, 16)),
            )
            assertEquals(failure.detail, run.stop().reason)
            assertThat(run.engine.reads).containsExactly(run.fields[0], run.fields[1])
            run.noClick()
            verify(exactly = 0) { run.screen.scrollDown() }
            verify(exactly = 0) { run.screen.scrollToTop() }
            verify(exactly = 0) { run.refresher.refreshSupportList() }
            verify(exactly = 0) { run.decider.decide(SupportSelectionModeEnum.First) }
            verify(exactly = 0) { run.first.select() }
        }
    }

    @Test
    fun `an engine lost while the NP level is read stops the same way`() {
        val run = Run(npLevel = true, servants = listOf("servant"))
        every { run.npReader.readLevel(run.rows[0], any(), any()) } returns NpLevelRead(2, null)
        every { run.npReader.readLevel(run.rows[1], any(), any()) } throws EngineUnavailableException(lost)
        assertEquals(lost, run.stop().reason)
        run.noClick()
        verify(exactly = 0) { run.npReader.readLevel(run.rows[2], any(), any()) }
        verify(exactly = 0) { run.refresher.refreshSupportList() }
        verify(exactly = 0) { run.decider.decide(SupportSelectionModeEnum.First) }
    }

    @Test
    fun `a row the engine refuses is not matched and the next matching row is chosen`() {
        for (refusal in EngineAnswers.REFUSALS) {
            val run = Run(
                class62 = true,
                grand16 = true,
                answers = listOf(EngineAnswers.refused(refusal), EngineAnswers.compound(62, 16)),
            )
            run.support.selectSupport()
            verify(exactly = 0) { with(run.api) { run.rows[0].region.click(any()) } }
            run.clicks(1)
            assertThat(run.engine.reads).containsExactly(run.fields[0], run.fields[1])
        }
    }

    @Test
    fun `the selection log carries the engine's reason for every unknown row`() {
        val run = Run(
            class62 = true,
            grand16 = true,
            answers = listOf(
                EngineAnswers.refused(EngineUnknownReason.LowConfidence),
                EngineAnswers.compound(40, 16),
                EngineAnswers.compound(62, 16),
            ),
        )
        run.support.selectSupport()
        run.clicks(2)
        assertThat(run.scoreLogs.map { it.unknownReason }).containsExactly(
            "engine class=LowConfidence grand=LowConfidence display=Unknown",
            null,
            null,
        )
        assertThat(run.scoreLogs.map { it.matched }).containsExactly(false, false, true)

        val np = Run(npLevel = true, servants = listOf("servant"))
        every { np.npReader.readLevel(np.rows[0], any(), any()) } returns NpLevelRead(
            null,
            "fast=LowConfidence recovery=Format",
        )
        every { np.npReader.readLevel(np.rows[1], any(), any()) } returns NpLevelRead(4, null)
        np.support.selectSupport()
        np.clicks(1)
        val npLogs = np.logs.filterIsInstance<ScriptLog.SupportNpLevel>()
        assertThat(npLogs.map { it.unknownReason }).containsExactly("fast=LowConfidence recovery=Format", null)
        assertThat(npLogs.map { it.matched }).containsExactly(false, true)
    }

    @Test
    fun `only Unavailable and EngineError answers end the run, never a refusal`() {
        for (reason in EngineNpUnknownReason.entries) {
            val stops = reason == EngineNpUnknownReason.Unavailable || reason == EngineNpUnknownReason.EngineError
            assertEquals(stops, EngineNpLevel.unknown(reason, "detail").failure() != null, "$reason")
        }
        for (reason in EngineUnknownReason.entries) {
            val stops = reason == EngineUnknownReason.Unavailable || reason == EngineUnknownReason.EngineError
            assertEquals(stops, EngineScore.unknown(reason, "detail").failure() != null, "$reason")
        }
        assertEquals(null, EngineAnswers.compound(62, 16).failure())
        assertEquals(null, EngineAnswers.ordinaryOutOfRange().failure())
    }

    @Test
    fun `a stop pressed while the engine loaded ends as the user's stop, at the start and on a row`() {
        val stopped = "the run was stopped before the engine loaded; nothing was loaded"
        val start = Run(class62 = true, engineReason = stopped)
        start.exitManager.exit()
        assertFailsWith<ScriptAbortException> { start.support.selectSupport() }
        start.untouched()

        val row = Run(
            class62 = true,
            answers = listOf(EngineAnswers.refused(EngineUnknownReason.Clipped), EngineAnswers.unavailable(stopped)),
        )
        every { row.refresher.waitForSupportScreenToLoad() } answers { row.exitManager.exit() }
        assertFailsWith<ScriptAbortException> { row.support.selectSupport() }
        row.noClick()
    }

    @Test
    fun `with the real NP level reader on the engine a refused row is skipped and a lost engine stops the selection`() {
        val refusing = FakeNpEngine(
            listOf(
                NpAnswers.refused(EngineNpUnknownReason.LowConfidence),
                NpAnswers.refused(EngineNpUnknownReason.Format),
                NpAnswers.level(4),
            ),
        )
        val run = Run(GameServer.Kr, npLevel = true, servants = listOf("servant"), npFake = refusing)
        run.support.selectSupport()
        verify(exactly = 0) { with(run.api) { run.rows[0].region.click(any()) } }
        run.clicks(1)
        assertThat(run.logs.filterIsInstance<ScriptLog.SupportNpLevel>().map { it.unknownReason })
            .containsExactly("fast=LowConfidence recovery=Format", null)

        val losing = FakeNpEngine(listOf(NpAnswers.level(2), NpAnswers.engineError("panic: boom")))
        val lost = Run(GameServer.Kr, npLevel = true, servants = listOf("servant"), npFake = losing)
        assertEquals("panic: boom", lost.stop().reason)
        lost.noClick()
        verify(exactly = 0) { lost.refresher.refreshSupportList() }
        verify(exactly = 0) { lost.screen.scrollDown() }
        assertThat(losing.reads.size).isEqualTo(2)
    }

    @Test
    fun `a score or NP level read that missed its deadline stops the selection with the restart reason`() {
        val score = engineTimedOut("readScore")
        val run = Run(
            class62 = true,
            grand16 = true,
            answers = listOf(EngineAnswers.engineError(score), EngineAnswers.compound(62, 16)),
        )
        assertEquals(score, run.stop().reason)
        run.noClick()
        verify(exactly = 0) { run.screen.scrollDown() }
        verify(exactly = 0) { run.refresher.refreshSupportList() }
        verify(exactly = 0) { run.decider.decide(SupportSelectionModeEnum.First) }
        assertEquals(score, run.engine.unavailableReason)

        val np = engineTimedOut("readNpLevel")
        val hung = FakeNpEngine(listOf(NpAnswers.engineError(np)))
        val npRun = Run(GameServer.Kr, npLevel = true, servants = listOf("servant"), npFake = hung)
        assertEquals(np, npRun.stop().reason)
        npRun.noClick()
        verify(exactly = 0) { npRun.refresher.refreshSupportList() }
        assertEquals(np, hung.unavailableReason)
    }
}
