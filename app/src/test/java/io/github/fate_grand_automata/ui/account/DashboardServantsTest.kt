package io.github.fate_grand_automata.ui.account

import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.capture.AtlasBasic
import io.github.fate_grand_automata.capture.DashboardServant
import io.github.fate_grand_automata.capture.ServantBondTable
import io.github.fate_grand_automata.capture.ServantSort
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32])
class DashboardServantsTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val fixture by lazy { DashboardUiFixture() }
    private val scheme = lightColorScheme(
        primary = Color.Blue,
        tertiary = Color(0xFF7A5900),
        onSurface = Color.Black,
        onSurfaceVariant = Color.Gray,
    )

    @Test fun cellsMarkTenAsMaxedAndMissingOrZeroAppendsAsLocked() {
        assertEquals(ServantCell("10", CellKind.Maxed), skillCell(10))
        assertEquals(ServantCell("9", CellKind.Normal), skillCell(9))
        assertEquals(ServantCell("–", CellKind.Locked), skillCell(null))
        assertEquals(ServantCell("–", CellKind.Locked), appendCell(null))
        assertEquals(ServantCell("–", CellKind.Locked), appendCell(0))
        assertEquals(ServantCell("1", CellKind.Normal), appendCell(1))
        assertEquals(ServantCell("10", CellKind.Maxed), appendCell(10))
    }

    @Test fun maxedValuesAreGoldNotPrimary() {
        assertEquals(scheme.tertiary, CellKind.Maxed.color(scheme))
        assertNotEquals(scheme.primary, CellKind.Maxed.color(scheme))
        assertNotEquals(scheme.tertiary, CellKind.Normal.color(scheme))
        assertNotEquals(scheme.tertiary, CellKind.Locked.color(scheme))
        assertNotEquals(scheme.onSurface, CellKind.Locked.color(scheme))
    }

    @Test fun annotatedCellsColourOnlyTheMaxedNumber() {
        val text = annotatedCells(listOf(skillCell(10), skillCell(9), skillCell(null)), scheme)
        assertEquals("10/9/–", text.text)
        val gold = text.spanStyles.filter { it.item.color == scheme.tertiary }
        assertEquals(listOf(0 to 2), gold.map { it.start to it.end })
    }

    @Test fun classChipsShareDisplayedLabels() {
        val groups = classGroups(listOf("beast", "beastEresh", "saber")) { if (it.startsWith("beast")) "Beast" else it }
        assertEquals(listOf("saber", "Beast"), groups.keys.toList())
        assertEquals(setOf("beast", "beastEresh"), groups["Beast"])
        assertEquals("120", levelText(120))
        assertEquals("–", levelText(null))
    }

    @Test fun classChipsFollowTheGameOrderWithBeastsAndUnknownLast() {
        val raw = listOf(
            "unknownB",
            "beast",
            "foreigner",
            "avenger",
            "saber",
            "alterEgo",
            "unBeastOlgaMarie",
            "shielder",
            "archer",
            "pretender",
            "moonCancer",
            "ruler",
            "berserker",
            "assassin",
            "caster",
            "rider",
            "lancer",
            "beastEresh",
            "unknownA",
        )
        assertEquals(
            listOf(
                "saber",
                "archer",
                "lancer",
                "rider",
                "caster",
                "assassin",
                "berserker",
                "shielder",
                "ruler",
                "alterEgo",
                "avenger",
                "moonCancer",
                "foreigner",
                "pretender",
            ),
            classGroups(raw) { it }.keys.take(14),
        )
        assertEquals(
            listOf("beast", "beastEresh", "unBeastOlgaMarie", "unknownA", "unknownB"),
            classGroups(raw) { it }.keys.drop(14),
        )
        val grouped =
            classGroups(listOf("beast", "saber", "beastEresh")) { if (it.startsWith("beast")) "Beast" else it }
        assertEquals(listOf("saber", "Beast"), grouped.keys.toList())
    }

    private fun rows() = listOf(
        DashboardServant(
            1,
            AtlasBasic(1, "Alpha", "normal", "saber", 5),
            5,
            0,
            2,
            listOf(10, 10, 9),
            90,
            50,
            listOf(10, 0, null, null, null),
        ),
        DashboardServant(
            2,
            AtlasBasic(2, "Beta", "normal", "caster", 4),
            10,
            0,
            1,
            listOf(1, 1, 1),
            100,
            80,
            listOf(null, null, null, null, null),
        ),
        DashboardServant(
            3,
            AtlasBasic(3, "Gamma", "normal", "saber", 3),
            7,
            0,
            5,
            listOf(10, 10, 10),
            120,
            120,
            listOf(10, 10, 10, 10, 10),
        ),
    )

    private fun show(width: Int, servants: List<DashboardServant> = rows(), bondTable: ServantBondTable? = null) {
        RuntimeEnvironment.setQualifiers("ko-w${width}dp-h800dp-hdpi")
        compose.setContent {
            FGATheme {
                CompositionLocalProvider(LocalNavigateBack provides {}) {
                    fixture.Icons {
                        AccountDashboardContent(
                            fixture.data.copy(servants = servants, inventory = null, bondTable = bondTable),
                            fixture.names,
                            "샘플",
                            {},
                            {},
                            initialSection = 3,
                        )
                    }
                }
            }
        }
        compose.waitUntil(10_000) {
            compose.onAllNodesWithTag("dashboard-servant-row").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun order(): List<String> = listOf("Alpha", "Beta", "Gamma")
        .mapNotNull { n ->
            compose.onAllNodesWithText(n).fetchSemanticsNodes().firstOrNull()?.let { n to it.boundsInRoot.top }
        }
        .sortedBy { it.second }.map { it.first }

    private fun header(sort: ServantSort) = compose.onNodeWithTag("dashboard-sort:${sort.name}")
    private fun arrowIn(sort: ServantSort) = compose.onAllNodes(
        hasTestTag("dashboard-sort-arrow") and hasAnyAncestor(hasTestTag("dashboard-sort:${sort.name}")),
        useUnmergedTree = true,
    )
    private fun description(sort: ServantSort) =
        header(sort).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription)!!.joinToString()

    @Test fun headerTapsSortAndSecondTapReverses() {
        show(1280)
        compose.waitUntil(10_000) { order() == listOf("Beta", "Gamma", "Alpha") }
        arrowIn(ServantSort.Bond).assertCountEquals(1)
        assertEquals("인연, 내림차순 정렬됨", description(ServantSort.Bond))
        header(ServantSort.Level).performClick()
        compose.waitUntil(10_000) { order() == listOf("Gamma", "Beta", "Alpha") }
        arrowIn(ServantSort.Level).assertCountEquals(1)
        arrowIn(ServantSort.Bond).assertCountEquals(0)
        assertEquals("Lv, 내림차순 정렬됨", description(ServantSort.Level))
        header(ServantSort.Level).performClick()
        compose.waitUntil(10_000) { order() == listOf("Alpha", "Beta", "Gamma") }
        assertEquals("Lv, 오름차순 정렬됨", description(ServantSort.Level))
        header(ServantSort.Cost).performClick()
        compose.waitUntil(10_000) { order() == listOf("Alpha", "Beta", "Gamma") }
        assertEquals("코스트, 내림차순 정렬됨", description(ServantSort.Cost))
        header(ServantSort.Cost).performClick()
        compose.waitUntil(10_000) { order() == listOf("Gamma", "Beta", "Alpha") }
        assertEquals("인연 기준으로 정렬", description(ServantSort.Bond))
    }

    @Test fun nameHeaderStartsAscending() {
        show(1280)
        header(ServantSort.Name).performClick()
        compose.waitUntil(10_000) { order() == listOf("Alpha", "Beta", "Gamma") }
        assertEquals("이름, 오름차순 정렬됨", description(ServantSort.Name))
        header(ServantSort.Name).performClick()
        compose.waitUntil(10_000) { order() == listOf("Gamma", "Beta", "Alpha") }
        assertEquals("이름, 내림차순 정렬됨", description(ServantSort.Name))
    }

    @Test fun everyHeaderCellIsATouchTargetOfAtLeast48dp() {
        show(1280)
        (ServantSort.entries - ServantSort.Np).forEach {
            header(it).assertHasClickAction().assertHeightIsAtLeast(48.dp)
        }
    }

    @Test fun wideLayoutHasNoSortChipsAndShowsTheCostColumn() {
        show(1280)
        compose.onAllNodesWithTag("dashboard-sort-chips").assertCountEquals(0)
        compose.onAllNodes(
            hasTestTag("dashboard-sort:Cost") and !hasAnyAncestor(hasTestTag("dashboard-servant-header")),
        ).assertCountEquals(0)
        val costs = compose.onAllNodesWithTag("dashboard-servant-cost").fetchSemanticsNodes()
            .map { it.config.getOrNull(SemanticsProperties.Text)!!.joinToString("") { t -> t.text } }
        assertEquals(setOf("16", "12", "7"), costs.toSet())
    }

    @Test fun narrowLayoutKeepsOneChipRowWithTheSameColumns() {
        show(360)
        compose.onNodeWithTag("dashboard-servant-header").assertDoesNotExist()
        compose.onAllNodesWithTag("dashboard-sort-chips").assertCountEquals(1)
        ServantSort.entries.forEach { header(it).assertExists() }
        header(ServantSort.Bond).assertIsSelected()
        arrowIn(ServantSort.Bond).assertCountEquals(1)
        compose.waitUntil(10_000) { order() == listOf("Beta", "Gamma", "Alpha") }
        header(ServantSort.Level).performClick().assertIsSelected()
        compose.waitUntil(10_000) { order() == listOf("Gamma", "Beta", "Alpha") }
        header(ServantSort.Level).performClick()
        compose.waitUntil(10_000) { order() == listOf("Alpha", "Beta", "Gamma") }
        assertEquals("Lv, 오름차순 정렬됨", description(ServantSort.Level))
    }

    @Test fun classChipFiltersAndAllRestores() {
        show(1280)
        compose.onNodeWithTag("dashboard-class:all").assertIsSelected()
        compose.onNodeWithTag("dashboard-class:세이버").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Beta").fetchSemanticsNodes().isEmpty() }
        compose.onAllNodesWithText("Alpha").assertCountEquals(1)
        compose.onAllNodesWithText("Gamma").assertCountEquals(1)
        compose.onNodeWithTag("dashboard-class:all").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Beta").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun wideLayoutIsATableWithHeaderAndLockedAppendDashes() {
        show(1280)
        compose.onNodeWithTag("dashboard-servant-header").assertExists()
        listOf("이름", "코스트", "Lv", "인연", "스킬", "어펜드").forEach {
            compose.onNode(hasText(it) and hasAnyAncestor(hasTestTag("dashboard-servant-header"))).assertExists()
        }
        compose.onNode(hasText("보구") and hasAnyAncestor(hasTestTag("dashboard-servant-header"))).assertDoesNotExist()
        header(ServantSort.Np).assertDoesNotExist()
        compose.onAllNodesWithTag("dashboard-servant-np").assertCountEquals(0)
        compose.onAllNodesWithTag("dashboard-servant-detail").assertCountEquals(0)
        compose.onAllNodesWithTag("dashboard-servant-appends").filter(hasText("10/–/–/–/–")).assertCountEquals(1)
        compose.onAllNodesWithTag("dashboard-servant-appends").filter(hasText("–/–/–/–/–")).assertCountEquals(1)
        compose.onAllNodesWithTag("dashboard-servant-skills").filter(hasText("10/10/9")).assertCountEquals(1)
        compose.onNodeWithTag("dashboard-servant-owned").assertTextContains("보유 3", substring = true)
        compose.onNodeWithTag("dashboard-servant-all-np").assertTextContains("전체 보합 8", substring = true)
    }

    @Test fun narrowLayoutHasThreeLineRowsWithTheSameNumbers() {
        show(360)
        compose.onNodeWithTag("dashboard-servant-header").assertDoesNotExist()
        compose.onAllNodesWithTag("dashboard-servant-detail").assertCountEquals(3)
        fun texts(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes()
            .map { node -> node.config.getOrNull(SemanticsProperties.Text)!!.joinToString("") { it.text } }
        assertTrue(
            texts("dashboard-servant-detail").toString(),
            "코스트 16 · Lv 50 · 인연 5 · 보구 2" in texts("dashboard-servant-detail"),
        )
        assertTrue(
            texts("dashboard-servant-levels").toString(),
            "스킬 10/10/9 · 어펜드 10/–/–/–/–" in texts("dashboard-servant-levels"),
        )
        compose.onAllNodesWithTag("dashboard-servant-levels").assertCountEquals(3)
        texts("dashboard-servant-detail").plus(texts("dashboard-servant-levels")).forEach {
            assertFalse(it.trimEnd().endsWith("·"))
        }
    }

    @Test fun titleStaysOnOneLineAt360() {
        show(360)
        val layout = compose.onNodeWithTag("dashboard-title").fetchSemanticsNode().config
            .getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.let { f ->
                val out = mutableListOf<TextLayoutResult>()
                f(out)
                out.first()
            }
        assertEquals(1, layout!!.lineCount)
        assertFalse(layout.hasVisualOverflow)
    }

    private val curve = listOf(
        3000L, 9125L, 15250L, 21375L, 27500L, 310000L, 610000L, 930000L, 1270000L, 1640000L, 2730000L, 3960000L,
        5320000L, 6820000L, 8460000L, 13460000L,
    )
    private val table = ServantBondTable(mapOf(1L to curve, 2L to curve, 3L to curve))

    private fun bondRows() = listOf(
        rows()[0].copy(bond = 9, friendship = 1_500_000),
        rows()[1].copy(bond = 14, friendship = 7_000_000),
        rows()[2].copy(bond = 15, friendship = 13_460_000, bondExceed = 5),
    )

    private fun textOf(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes()
        .map { node -> node.config.getOrNull(SemanticsProperties.Text)!!.joinToString("") { it.text } }

    @Test fun wideBondColumnShowsLevelPointsWithinTheLevelAndThePercentOnOneLine() {
        show(1280, bondRows(), table)
        assertEquals(
            setOf("9 · 230,000 (62%)", "14 · 180,000 (10%)", "15 · 0"),
            textOf("dashboard-servant-bond").toSet(),
        )
    }

    @Test fun aServantAtItsBondCapShowsZeroInsteadOfPoints() {
        show(1280, listOf(rows()[0].copy(bond = 13, friendship = 5_520_000, bondExceed = 3)), table)
        assertEquals(listOf("13 · 0"), textOf("dashboard-servant-bond"))
    }

    @Test fun aNarrowRowAtItsBondCapShowsZero() {
        show(360, listOf(rows()[0].copy(bond = 13, friendship = 5_520_000, bondExceed = 3)), table)
        assertTrue(textOf("dashboard-servant-detail").any { "인연 13 · 0" in it })
    }

    @Test fun wideBondColumnShowsTheLevelOnlyWithoutATable() {
        show(1280, bondRows(), null)
        assertEquals(setOf("9", "14", "15 · 0"), textOf("dashboard-servant-bond").toSet())
    }

    @Test fun theWidestBondCellFitsOnOneLineWithoutOverflow() {
        val widest = listOf(rows()[1].copy(bond = 14, friendship = 13_400_000))
        show(1280, widest, table)
        assertEquals(listOf("14 · 6,580,000 (99%)"), textOf("dashboard-servant-bond"))
        val layout = compose.onNodeWithTag("dashboard-servant-bond").fetchSemanticsNode().config
            .getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.let { f ->
                val out = mutableListOf<TextLayoutResult>()
                f(out)
                out.first()
            }
        assertEquals(1, layout!!.lineCount)
        assertFalse(layout.hasVisualOverflow)
    }

    @Test fun narrowRowsReadBondAndPointsWithinTheLevel() {
        show(360, bondRows(), table)
        val detail = textOf("dashboard-servant-detail")
        assertTrue(detail.toString(), detail.any { "인연 9 · 230,000 (62%)" in it })
        assertTrue(detail.toString(), detail.any { "인연 14 · 180,000 (10%)" in it })
        assertTrue(detail.toString(), detail.any { "인연 15 · 0" in it })
    }

    @Test fun wideLevelColumnShowsTheCurrentLevelOnly() {
        show(1280)
        assertEquals(setOf("50", "80", "120"), textOf("dashboard-servant-level").toSet())
    }

    @Test fun narrowLevelShowsTheCurrentLevelOnly() {
        show(360)
        val detail = textOf("dashboard-servant-detail")
        assertTrue(detail.toString(), detail.any { "Lv 50 · " in it })
        assertTrue(detail.toString(), detail.none { "50/90" in it || "/120" in it })
    }

    @Test fun everyColumnStartsWhereItsHeaderLabelStarts() {
        show(1280, bondRows(), table)
        listOf(
            ServantSort.Cost to "dashboard-servant-cost",
            ServantSort.Level to "dashboard-servant-level",
            ServantSort.Bond to "dashboard-servant-bond",
            ServantSort.Skills to "dashboard-servant-skills",
            ServantSort.Appends to "dashboard-servant-appends",
        ).forEach { (column, tag) ->
            val headerLeft = header(column).fetchSemanticsNode().boundsInRoot.left
            compose.onAllNodesWithTag(tag).fetchSemanticsNodes().forEach {
                val out = mutableListOf<TextLayoutResult>()
                it.config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!(out)
                assertEquals(column.name, headerLeft, it.boundsInRoot.left + out.first().getLineLeft(0), 0.5f)
            }
        }
    }

    @Test fun bondSumFollowsTheClassChip() {
        show(1280, bondRows(), table)
        compose.onNodeWithTag("dashboard-servant-bond-sum").assertTextContains("인연 합 38", substring = true)
        compose.onNodeWithTag("dashboard-class:세이버").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Beta").fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("dashboard-servant-bond-sum").assertTextContains("인연 합 24", substring = true)
    }
}
