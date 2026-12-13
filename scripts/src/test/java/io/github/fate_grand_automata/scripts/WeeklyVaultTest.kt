package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.WeeklyVaultAnchor
import io.github.fate_grand_automata.scripts.models.battle.BattleState
import io.github.fate_grand_automata.scripts.modules.VaultColor
import io.github.fate_grand_automata.scripts.modules.VaultPanel
import io.github.fate_grand_automata.scripts.modules.WeeklyRouteDriver
import io.github.fate_grand_automata.scripts.modules.WeeklyRouteScreens
import io.github.fate_grand_automata.scripts.modules.WeeklyVaultPolicy
import io.github.fate_grand_automata.scripts.modules.WeeklyVaultReader
import io.github.fate_grand_automata.scripts.weekly.AtlasWeekly
import io.github.fate_grand_automata.scripts.weekly.BattleOutcome
import io.github.fate_grand_automata.scripts.weekly.ChapterList
import io.github.fate_grand_automata.scripts.weekly.ChapterVisit
import io.github.fate_grand_automata.scripts.weekly.ListScrollbar
import io.github.fate_grand_automata.scripts.weekly.MapLocalizer
import io.github.fate_grand_automata.scripts.weekly.MapZoom
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.ProbeScope
import io.github.fate_grand_automata.scripts.weekly.ProbeStatus
import io.github.fate_grand_automata.scripts.weekly.Retap
import io.github.fate_grand_automata.scripts.weekly.RouteDriver
import io.github.fate_grand_automata.scripts.weekly.RouteEnemy
import io.github.fate_grand_automata.scripts.weekly.RouteItem
import io.github.fate_grand_automata.scripts.weekly.RouteMission
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import io.github.fate_grand_automata.scripts.weekly.RouteScreen
import io.github.fate_grand_automata.scripts.weekly.SpotOutcome
import io.github.fate_grand_automata.scripts.weekly.StopStatus
import io.github.fate_grand_automata.scripts.weekly.WeeklyCandidateSettings
import io.github.fate_grand_automata.scripts.weekly.WeeklyLatePanel
import io.github.fate_grand_automata.scripts.weekly.WeeklyProbe
import io.github.fate_grand_automata.scripts.weekly.WeeklyRouteMachine
import io.github.fate_grand_automata.scripts.weekly.WeeklyRouteSolver
import io.github.fate_grand_automata.scripts.weekly.WeeklyVisitOrder
import io.github.lib_automata.Location
import io.github.lib_automata.MeanColor
import io.github.lib_automata.OcrText
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WeeklyVaultTest {
    @Test fun `product driver probe accepts vault without tapping and route taps only the name line`() {
        for (probe in listOf(false, true)) {
            val api = mockk<IFgoAutomataApi>(relaxed = true)
            every { api.useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>()() }
            every { api.useColor<Any?>(any()) } answers { firstArg<() -> Any?>()() }
            val reader = mockk<WeeklyVaultReader>(relaxed = true)
            val panel = VaultPanel(
                WeeklyVaultAnchor(Location(2194, 700)),
                VaultColor(43.5, 0.99),
                null,
                emptyList(),
                null,
                true,
            )
            val later = panel.copy(anchor = WeeklyVaultAnchor(Location(2194, 1000)), name = "中級", ap = 40)
            every { reader.read() } returns listOf(panel, later)
            val driver =
                spyk(
                    WeeklyRouteDriver(
                        api, mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
                        mockk(relaxed = true), mockk(relaxed = true), BattleState(), mockk(relaxed = true),
                        mockk(
                            relaxed = true,
                        ),
                        mockk(relaxed = true), reader,
                    ),
                )
            every { driver.screen() } returns RouteScreen.List
            every { driver.dailyList() } returns true
            val quest = item(1002).quest
            mockkObject(ListScrollbar)
            every { ListScrollbar.read(any<IFgoAutomataApi>(), any(), any()) } returns ListScrollbar.State(
                top = true,
                bottom = false,
            )
            try {
                assertEquals(SpotOutcome.Started, if (probe) driver.probeSpot(quest) else driver.openSpot(quest))
            } finally {
                unmockkObject(ListScrollbar)
            }
            verify(exactly = if (probe) 0 else 1) { with(api) { panel.anchor.tap.click(1) } }
            verify(exactly = 0) { with(api) { later.anchor.tap.click(any()) } }
            if (probe) verify(exactly = 0) { with(api) { any<Location>().click(any()) } }
            assertTrue(driver.closePanel())
        }
    }

    private fun export(
        id: Int = 94061636,
        name: String = "宝物庫の扉を開け 初級",
        war: Int = 1002,
        consume: String = "ap",
        after: String = "repeatLast",
        opened: Int = 0,
        closed: Int = 999,
    ) = """
        [{"id":$war,"eventId":1,"longName":"daily","banner":"daily.png","maps":[],"spots":[{"id":99002,"quests":[
        {"id":$id,"name":"$name","type":"event","consumeType":"$consume","consume":10,"afterClear":"$after",
        "openedAt":$opened,"closedAt":$closed,"phases":[1]}]}]}]
    """.trimIndent()

    @Test fun `only allowlisted open AP repeat vault in war 1002 is selected and retains event type`() {
        val q = AtlasWeekly.quests(export(), 100).single()
        assertEquals(94061636, q.id)
        assertEquals("event", q.type)
        assertTrue(q.repeatable(emptySet()))
        assertTrue(AtlasWeekly.quests(export(name = "보물창고의 문을 열어라 《초급》"), 100).isNotEmpty())
        for (raw in listOf(
            export(id = 94061637),
            export(id = 94061601),
            export(id = 94006801),
            export(war = 1003),
            export(consume = "item"),
            export(after = "close"),
            export(opened = 101),
            export(closed = 100),
        )) {
            assertTrue(AtlasWeekly.quests(raw, 100).isEmpty())
        }
        assertFalse(q.copy(id = 94061637).repeatable(emptySet()))
        assertFalse(q.copy(ap = 0).repeatable(emptySet()))
        assertFalse(q.repeatable(setOf(1002)))
        assertFalse(AtlasWeekly.mainStoryWar(1002))
    }

    @Test fun `failed name check logs the drop and mapless daily war data is retained`() {
        val logs = mutableListOf<String>()
        assertTrue(AtlasWeekly.quests(export(name = "種火集め 初級"), 100, logs::add).isEmpty())
        assertTrue(logs.single().contains("vaultNameMismatch"))
        val war = AtlasWeekly.wars(export(), 100).wars.getValue(1002)
        assertEquals("daily.png", war.banner)
        assertTrue(war.maps.isEmpty())
    }

    @Test fun `vault is enabled by default in candidates and probe and covers caster missions`() {
        val q = AtlasWeekly.quests(export(), 100).single().copy(
            enemyDataAvailable = true,
            enemies = List(9) { RouteEnemy(1, 5, emptySet()) },
        )
        assertEquals(listOf(q), WeeklyCandidateSettings.candidates("KR", listOf(q), emptySet()))
        assertEquals(
            listOf(q.id),
            WeeklyProbe.select("KR", listOf(q), ProbeScope.All, emptySet(), emptySet()).map { it.quest.id },
        )
        val disabled = setOf(WeeklyCandidateSettings.chapterKey("KR", 1002))
        assertTrue(WeeklyProbe.select("KR", listOf(q), ProbeScope.Enabled, emptySet(), disabled).isEmpty())
        val plan = WeeklyRouteSolver.solve(
            listOf(RouteMission(1, "Caster", 15, MissionKind.EnemyClass, setOf(5))),
            listOf(q),
            emptySet(),
        )
        assertEquals(2, plan.items.single().count)
        assertEquals(20L, plan.totalAp)
        assertEquals(ProbeStatus.NoPanel, ProbeStatus.classify("vault panel not found"))
        assertEquals(ProbeStatus.Mismatch, ProbeStatus.classify("vault name mismatch"))
    }

    @Test fun `measured yellow green and red backgrounds only accept yellow`() {
        val yellow = WeeklyVaultPolicy.color(MeanColor(218.69, 159.04, 1.20))
        assertTrue(yellow.yellow)
        assertTrue(yellow.hue in 43.0..44.0)
        assertFalse(WeeklyVaultPolicy.color(MeanColor(120.02, 144.02, 25.88)).yellow)
        assertFalse(WeeklyVaultPolicy.color(MeanColor(170.05, 51.20, 37.83)).yellow)
        assertFalse(WeeklyVaultPolicy.color(MeanColor(220.0, 220.0, 220.0)).yellow)
        assertTrue(VaultColor(38.0, 0.80).yellow)
        assertTrue(VaultColor(52.0, 1.0).yellow)
        assertFalse(VaultColor(37.99, 1.0).yellow)
        assertFalse(VaultColor(52.01, 1.0).yellow)
        assertFalse(VaultColor(44.0, 0.799).yellow)
    }

    @Test fun `the panel is closed when the top-left button is not its close button and no emblem is shown`() {
        // #836
        assertEquals(RouteScreen.Unknown, WeeklyRouteScreens.classify(0.586, 0.372, 0.580))
        assertTrue(WeeklyRouteScreens.panelClosed(RouteScreen.Unknown, 0))
        assertTrue(WeeklyRouteScreens.panelClosed(RouteScreen.Map, 0))
        assertFalse(WeeklyRouteScreens.panelClosed(RouteScreen.List, 0))
        assertFalse(WeeklyRouteScreens.panelClosed(RouteScreen.Unknown, 1))
        assertFalse(WeeklyRouteScreens.panelClosed(RouteScreen.Map, 2))
    }

    @Test
    fun `a spot tap that showed no panel is tapped again only on the map, and never on a screen it cannot name`() {
        assertEquals(Retap.Opened, Retap.decide(RouteScreen.List, onMap = false))
        assertEquals(Retap.Tap, Retap.decide(RouteScreen.Map, onMap = true))
        assertEquals(Retap.Tap, Retap.decide(RouteScreen.Unknown, onMap = true))
        assertEquals(Retap.GiveUp, Retap.decide(RouteScreen.Unknown, onMap = false))
        assertEquals(Retap.GiveUp, Retap.decide(RouteScreen.Home, onMap = false))
    }

    @Test fun `the re-tap decision reads one frame, and judges the map evidence on the screen of that frame`() {
        var frames = 0
        val sequence = listOf(RouteScreen.Map, RouteScreen.List)
        val judged = mutableListOf<RouteScreen>()
        val decision =
            Retap.decideInFrame({ sequence[frames++] }) { screen ->
                judged += screen
                screen == RouteScreen.Map
            }
        assertEquals(1, frames)
        assertEquals(listOf(RouteScreen.Map), judged)
        assertEquals(Retap.Tap, decision)
        assertEquals(Retap.Opened, Retap.decideInFrame({ RouteScreen.List }) { false })
        assertEquals(Retap.GiveUp, Retap.decideInFrame({ RouteScreen.Home }) { false })
    }

    @Test fun `a quest panel that is still shown when the route gives up is closed, and nothing else is tapped`() {
        var closed = 0
        assertTrue(WeeklyLatePanel.leave({ RouteScreen.List }) { closed++ })
        assertEquals(1, closed)
        for (screen in listOf(RouteScreen.Map, RouteScreen.Unknown, RouteScreen.Home)) {
            assertFalse(WeeklyLatePanel.leave({ screen }) { closed++ })
        }
        assertEquals(1, closed)
    }

    @Test
    fun `a panel where the chapter list could be closes only with its emblems, a pinch opening one is unmeasured`() {
        var closed = 0
        assertTrue(WeeklyLatePanel.leaveShown({ RouteScreen.List }, { true }) { closed++ })
        assertFalse(WeeklyLatePanel.leaveShown({ RouteScreen.List }, { false }) { closed++ })
        assertFalse(WeeklyLatePanel.leaveShown({ RouteScreen.Map }, { true }) { closed++ })
        assertEquals(1, closed)
        assertEquals(null, MapZoom.reading(1.0, panelOpened = true))
        assertEquals(0.5, MapZoom.reading(0.5, panelOpened = false))
        assertFalse(MapZoom.confirmed(listOf(0.5, MapZoom.reading(1.0, panelOpened = true))))
        assertTrue(MapZoom.confirmed(listOf(0.5, 1.0, 1.0)))
    }

    @Test
    fun `the map is asked for again only after a panel closed, and the panel closes only without map evidence`() {
        var closes = 0
        var onMap = false
        assertTrue(
            WeeklyLatePanel.mapOrClosePanel({ true }) {
                closes++
                true
            },
        )
        assertEquals(0, closes)
        assertTrue(
            WeeklyLatePanel.mapOrClosePanel({ onMap }) {
                closes++
                onMap = true
                true
            },
        )
        assertEquals(1, closes)
        onMap = false
        assertFalse(
            WeeklyLatePanel.mapOrClosePanel({ onMap }) {
                closes++
                false
            },
        )
        assertFalse(
            WeeklyLatePanel.mapOrClosePanel({ false }) {
                closes++
                true
            },
        )
        assertEquals(3, closes)
    }

    @Test
    fun `the map after a pinch that opened a panel is the same map at a zoom-out scale, with one scale on both axes`() {
        assertTrue(MapZoom.sameMapAfterPanel(0.5, 0.5))
        assertTrue(MapZoom.sameMapAfterPanel(1.0, 1.01))
        assertFalse(MapZoom.sameMapAfterPanel(1.2, 1.2))
        assertFalse(MapZoom.sameMapAfterPanel(0.2, 0.2))
        assertFalse(MapZoom.sameMapAfterPanel(0.5, 0.6))
        assertFalse(MapZoom.sameMapAfterPanel(null, 0.5))
    }

    @Test fun `an unmoved view of the map is the map, and a frame with no consistent correspondences is not`() {
        fun fit(originX: Double, originY: Double, inliers: Int = 400) =
            io.github.fate_grand_automata.scripts.weekly.MapFit(
                0.9,
                1.0,
                1.0,
                originX,
                originY,
                inliers,
                0.4,
                900.0,
                250.0,
            )
        assertTrue(MapLocalizer.sameView(fit(0.3, -0.4)))
        assertTrue(MapLocalizer.sameView(fit(2.0, 2.0)))
        assertFalse(MapLocalizer.sameView(fit(0.0, 3.0)))
        assertFalse(MapLocalizer.sameView(fit(-2.5, 0.0)))
        assertFalse(MapLocalizer.sameView(null))
        assertNull(
            MapLocalizer.fit(
                List(17) { io.github.lib_automata.ImageFeatureMatch(it * 40.0, it * 10.0, it * 40.0, it * 10.0) },
            ),
        )
    }

    @Test fun `only top-left scores classify Home Map List and ambiguous frames stay unknown`() {
        assertEquals(RouteScreen.Home, WeeklyRouteScreens.classify(0.95, 0.2, 0.3))
        assertEquals(RouteScreen.Map, WeeklyRouteScreens.classify(0.2, 0.95, 0.3))
        assertEquals(RouteScreen.List, WeeklyRouteScreens.classify(0.2, 0.3, 0.95))
        assertEquals(RouteScreen.Unknown, WeeklyRouteScreens.classify(0.9, 0.9, 0.2))
        assertEquals(RouteScreen.Unknown, WeeklyRouteScreens.classify(0.2, 0.3, 0.87))
        assertEquals(RouteScreen.Unknown, WeeklyRouteScreens.classify(0.1, 0.2, 0.3))
    }

    private fun item(war: Int) = RouteItem(
        RouteQuest(
            if (war == 1002) 94061636 else war, war, war, "chapter", "spot", "name", 10,
            if (war == 1002) "event" else "free", "repeatLast",
        ),
        1,
    )

    private class Fake : RouteDriver {
        var shown = RouteScreen.Home
        var war = 0
        var failVault = false
        val actions = mutableListOf<String>()
        override fun log(message: String) = Unit
        override fun screen() = shown.also { actions += "screen:$it" }
        override fun openList(list: ChapterList) = true.also {
            actions += "list:$list"
            shown = if (list == ChapterList.ChaldeaGate) RouteScreen.List else RouteScreen.List
        }
        override fun openChapter(warId: Int): Boolean {
            actions += "chapter:$warId"
            war = warId
            if (failVault && warId == 1002) return false
            shown = if (warId == 1002) RouteScreen.List else RouteScreen.Map
            return true
        }
        override fun prepareMap(warId: Int) = true
        override fun openSpot(quest: RouteQuest) = SpotOutcome.Started.also { actions += "panel:${quest.warId}" }
        override fun probeSpot(quest: RouteQuest) = SpotOutcome.Started.also { actions += "probe" }
        override fun battle(quest: RouteQuest, count: Int) =
            BattleOutcome(count, true).also { actions += "battle:$war" }
        override fun closePanel() = true.also { if (war != 1002) shown = RouteScreen.Map }
        override fun terminal() = true.also {
            actions += "terminal:$shown"
            shown = if (war == 1002) RouteScreen.List else RouteScreen.List
        }
        override fun closeList() = true.also {
            actions += "close:$shown"
            shown = RouteScreen.Home
        }
    }

    @Test fun `vault visits last and route and probe end on daily list without a map`() {
        for (server in listOf("JP", "KR")) {
            val visits = WeeklyVisitOrder.order(server, listOf(item(1002), item(307), item(100), item(301)))
            assertEquals(1002, visits.last().warId)
            assertEquals(ChapterList.ChaldeaGate, visits.last().list)
            for (probe in listOf(false, true)) {
                val fake = Fake()
                val result = WeeklyRouteMachine(fake, server, probe).run(visits)
                assertTrue(result.all { it.status == StopStatus.Done })
                assertEquals(RouteScreen.List, fake.shown)
                val gate = fake.actions.indexOf("list:ChaldeaGate")
                assertEquals("screen:Home", fake.actions[gate - 1])
                assertTrue(gate < fake.actions.indexOf("chapter:1002"))
                if (!probe) assertTrue(fake.actions.indexOf("chapter:1002") < fake.actions.indexOf("panel:1002"))
                assertEquals(probe, "probe" in fake.actions)
                if (probe) assertTrue(fake.actions.none { it.startsWith("battle:") })
            }
        }
    }

    @Test fun `leaving vault closes daily to gate to home and gate failure keeps earlier completed stops`() {
        val fake = Fake()
        val visits = listOf(
            ChapterVisit(1002, ChapterList.ChaldeaGate, listOf(item(1002))),
            ChapterVisit(100, ChapterList.MainRecord1, listOf(item(100))),
        )
        WeeklyRouteMachine(fake, "JP").run(visits)
        assertTrue("terminal:List" in fake.actions)
        assertTrue("close:List" in fake.actions)
        val failed = Fake().apply { failVault = true }
        val result = WeeklyRouteMachine(failed, "JP").run(WeeklyVisitOrder.order("JP", listOf(item(100), item(1002))))
        assertEquals(listOf(StopStatus.Done, StopStatus.NotFound), result.map { it.status })
    }
}
