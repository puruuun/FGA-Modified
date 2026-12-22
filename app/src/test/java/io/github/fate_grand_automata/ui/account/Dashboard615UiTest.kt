package io.github.fate_grand_automata.ui.account

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.bottom
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.top
import io.github.fate_grand_automata.capture.DashboardData
import io.github.fate_grand_automata.capture.DashboardLogin
import io.github.fate_grand_automata.capture.DashboardProgress
import io.github.fate_grand_automata.capture.EventProgress
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// #615
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32])
class Dashboard615UiTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val icons by lazy { DashboardUiFixture() }
    private val fixture by lazy { Round615Fixture() }
    private var primary = 0
    private var tertiary = 0

    private fun show(
        width: Int,
        data: DashboardData = fixture.data(),
        progress: DashboardProgress = fixture.progress,
        section: Int = 0,
    ) {
        RuntimeEnvironment.setQualifiers("ko-w${width}dp-h800dp-hdpi")
        compose.setContent {
            FGATheme {
                CompositionLocalProvider(LocalNavigateBack provides {}) {
                    icons.Icons {
                        val scheme = MaterialTheme.colorScheme
                        SideEffect {
                            primary = scheme.primary.toArgb()
                            tertiary = scheme.tertiary.toArgb()
                        }
                        AccountDashboardContent(data, fixture.names, "샘플", {
                        }, {}, initialSection = section, userId = "r615", friendCount = 143, progress = progress)
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun texts(tag: String) = compose.onNodeWithTag(tag).fetchSemanticsNode().config
        .getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }
    private fun allTexts(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().map {
        it.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { text -> text.text }
    }
    private fun under(tag: String) =
        compose.onAllNodes(hasAnyAncestor(hasTestTag(tag)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
            .fetchSemanticsNodes().joinToString("|") {
                it.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { text -> text.text }
            }
    private fun bounds(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
    private fun waitForServants() = compose.waitUntil(10_000) {
        compose.onAllNodesWithTag("dashboard-servant-row").fetchSemanticsNodes().isNotEmpty()
    }

    @Test fun onNarrowTheBlockSitsBetweenTheApplesAndTheServants() {
        show(360)
        val fruits = bounds("overview-fruits")
        val block = bounds("overview-progress")
        val servants = bounds("overview-servants")
        assertTrue(fruits.bottom <= block.top)
        assertTrue(block.bottom <= servants.top)
        assertEquals(fruits.left.value, block.left.value, 0.5f)
    }

    @Test fun onWideTheBlockLeadsTheRightColumnAboveTheStorage() {
        show(1280)
        val block = bounds("overview-progress")
        val storage = bounds("overview-storage")
        val resources = bounds("overview-resources")
        assertEquals(block.left.value, storage.left.value, 0.5f)
        assertTrue(block.bottom <= storage.top)
        assertTrue(block.left > resources.left)
        assertEquals(resources.top.value, block.top.value, 0.5f)
    }

    @Test fun theWeeklyLineShowsTheSetDatesAndTheDoneCount() {
        show(1280)
        val weekly = fixture.progress.weekly!!
        val (from, to) = weeklyDates(weekly.start, weekly.end)
        assertEquals("주간 미션 · $from ~ $to · 5 / 7 완료", texts("overview-progress-weekly"))
    }

    @Test fun eachRunningEventIsALineWithPointsOverTheLastRewardAndABar() {
        show(1280)
        assertEquals("샘플 여름 이벤트 · 1,234,567 / 2,000,000", under("overview-progress-event:80500"))
        compose.onNodeWithTag("overview-progress-bar:80500").assertExists()
        assertTrue(under("overview-progress-event:80501").contains("3,000,000 / 3,000,000"))
    }

    @Test fun anEventWithoutPointRewardsHasNoBarAndNoTotal() {
        val open = DashboardProgress(null, listOf(EventProgress(7, "샘플 무보상", 1234, null, 0, Long.MAX_VALUE)))
        show(1280, progress = open)
        assertEquals("샘플 무보상 · 포인트 1,234", under("overview-progress-event:7"))
        compose.onNodeWithTag("overview-progress-bar:7").assertDoesNotExist()
    }

    @Test fun aCompletedEventKeepsThePrimaryBar() {
        show(1280)
        fun fill(tag: String) = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap().let {
            it.getPixel(
                6,
                it.height / 2,
            )
        }
        assertNotEquals(primary, tertiary)
        assertEquals(primary, fill("overview-progress-bar:80500"))
        assertEquals(primary, fill("overview-progress-bar:80501"))
    }

    @Test fun eventsThatAreNotRunningAreLeftOutAndAnEmptyBlockIsHidden() {
        val now = System.currentTimeMillis() / 1000
        val notRunning = DashboardProgress(
            null,
            listOf(
                EventProgress(1, "끝남", 1, 10, now - 100, now - 1),
                EventProgress(2, "예정", 1, 10, now + 100, now + 200),
            ),
        )
        show(1280, progress = notRunning)
        compose.onNodeWithTag("overview-progress").assertDoesNotExist()
    }

    @Test fun withoutAnyLineTheBlockIsHiddenOnNarrowToo() {
        show(360, progress = DashboardProgress())
        compose.onNodeWithTag("overview-progress").assertDoesNotExist()
        compose.onNodeWithTag("overview-servants").assertExists()
    }

    @Test fun aWeeklyLineAloneOrEventsAloneStillShowTheBlock() {
        show(1280, progress = fixture.progress.copy(events = emptyList()))
        compose.onNodeWithTag("overview-progress-weekly").assertExists()
        compose.onNodeWithTag("overview-progress-event:80500").assertDoesNotExist()
    }

    @Test fun theLoginCellsShowTheCountsAndTheDaysLeft() {
        show(1280)
        assertEquals("누적 로그인|2,774일", under("overview-account:loginTotal"))
        assertEquals("연속 로그인|1,672일", under("overview-account:loginSeq"))
        assertEquals("다음 누적 보상|2,800일 (26일 후)", under("overview-account:loginNext"))
    }

    @Test fun aMissingLoginTableOrAReachedMilestoneHidesItsCells() {
        show(1280, data = fixture.data().copy(login = DashboardLogin(total = 2800, seq = null, nextRewardDay = 2800)))
        compose.onNodeWithTag("overview-account:loginTotal").assertExists()
        compose.onNodeWithTag("overview-account:loginSeq").assertDoesNotExist()
        compose.onNodeWithTag("overview-account:loginNext").assertDoesNotExist()
    }

    @Test fun aMissingTotalLoginCountHidesItsCellAndTheDaysLeftButNotTheStreak() {
        show(1280, data = fixture.data().copy(login = DashboardLogin(total = null, seq = 5, nextRewardDay = 2800)))
        compose.onNodeWithTag("overview-account:loginTotal").assertDoesNotExist()
        compose.onNodeWithTag("overview-account:loginNext").assertDoesNotExist()
        compose.onNodeWithTag("overview-account:loginSeq").assertExists()
    }

    @Test fun noLoginDataMeansNoLoginCells() {
        show(1280, data = fixture.data().copy(login = null))
        listOf("loginTotal", "loginSeq", "loginNext").forEach {
            compose.onNodeWithTag("overview-account:$it").assertDoesNotExist()
        }
    }

    private fun chips() = compose.onAllNodes(
        hasTestTag("dashboard-party-chips").not() and hasAnyAncestor(hasTestTag("dashboard-party-chips")) and
            hasClickAction(),
    )
    private fun selectParty(no: Int) {
        compose.onNodeWithTag("dashboard-party-chip:$no").performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test fun onlyPartiesWithServantsGetAChipAndTheFirstOneIsSelected() {
        show(360, section = DashboardBlockId.SUPPORT_FORMATION)
        assertEquals(
            listOf("파티 1", "파티 2", "파티 5"),
            chips().fetchSemanticsNodes().map {
                it.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { text -> text.text }
            },
        )
        compose.onNodeWithTag("dashboard-party-chip:3").assertDoesNotExist()
        compose.onNodeWithTag("dashboard-party-chip:1").assertIsSelected()
        compose.onNodeWithTag("dashboard-party-chip:2").assertIsNotSelected()
        compose.onNodeWithTag("dashboard-party:1").assertExists()
        compose.onNodeWithTag("dashboard-party:2").assertDoesNotExist()
        assertEquals(listOf("파티 1 · 주력 파티"), allTexts("dashboard-party-title"))
    }

    @Test fun selectingAChipShowsThatPartyAndItsRows() {
        show(360, section = DashboardBlockId.SUPPORT_FORMATION)
        val first = hasAnyAncestor(hasTestTag("dashboard-party:1"))
        assertEquals(5, compose.onAllNodes(hasTestTag("dashboard-party-row") and first).fetchSemanticsNodes().size)
        compose.onNode(hasText("샘플 서번트 10") and first).assertExists()
        compose.onNode(hasText("샘플 예장 A", substring = true) and first).assertExists()
        compose.onNode(hasText("마술예장: 샘플 전투복") and first).assertExists()

        selectParty(5)
        compose.onNodeWithTag("dashboard-party:1").assertDoesNotExist()
        compose.onNodeWithTag("dashboard-party-chip:5").assertIsSelected()
        assertEquals(listOf("파티 5 · 농장"), allTexts("dashboard-party-title"))
        assertEquals(2, compose.onAllNodes(hasTestTag("dashboard-party-row")).fetchSemanticsNodes().size)
        compose.onAllNodes(hasTestTag("dashboard-party-mystic")).assertCountEquals(0)
        compose.onAllNodes(hasTestTag("dashboard-party-support")).assertCountEquals(0)

        selectParty(2)
        assertEquals(listOf("파티 2"), allTexts("dashboard-party-title"))
    }

    @Test fun theSelectedPartySurvivesARestoredState() {
        RuntimeEnvironment.setQualifiers("ko-w360dp-h800dp-hdpi")
        val restoration = StateRestorationTester(compose)
        restoration.setContent { FGATheme { icons.Icons { PartyFormation(fixture.parties, fixture.names) } } }
        compose.onNodeWithTag("dashboard-party-chip:5").performClick()
        compose.waitForIdle()
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        compose.onNodeWithTag("dashboard-party-chip:5").assertIsSelected()
        compose.onNodeWithTag("dashboard-party:5").assertExists()
    }

    @Test fun aSlotWhoseCeIsUnknownShowsNoCeLineInsteadOfNoCe() {
        val unknown = fixture.parties.first().let { p ->
            p.copy(
                slots = p.slots.map {
                    if (it.position ==
                        3
                    ) {
                        it.copy(ceMissing = true)
                    } else {
                        it
                    }
                },
            )
        }
        show(360, data = fixture.data().copy(parties = listOf(unknown)), section = DashboardBlockId.SUPPORT_FORMATION)
        assertEquals(1, compose.onAllNodes(hasText("예장 없음")).fetchSemanticsNodes().size)
    }

    @Test fun theSupportSlotIsARowWithAPlaceholderAndNoLevelLine() {
        show(360, section = DashboardBlockId.SUPPORT_FORMATION)
        val support = compose.onNodeWithTag("dashboard-party-support")
        support.assertExists()
        compose.onNode(hasText("서포트") and hasAnyAncestor(hasTestTag("dashboard-party-support"))).assertExists()
        assertTrue(bounds("dashboard-party-support").let { (it.bottom - it.top).value } >= 56f)
        assertEquals("서포트", under("dashboard-party-support"))
        assertTrue(
            bounds("dashboard-party-support").top >
                compose.onAllNodes(hasTestTag("dashboard-party-row")).onLast().getUnclippedBoundsInRoot().top,
        )
    }

    @Test fun theMysticLineStartsAtTheSameXAsTheServantRowsAndKeepsAPlaceholderWithoutAnIcon() {
        show(360, section = DashboardBlockId.SUPPORT_FORMATION)
        val face = compose.onAllNodes(hasTestTag("dashboard-party-row")).onFirst().getUnclippedBoundsInRoot().left
        val mystic = compose.onNodeWithTag("dashboard-party-mystic").getUnclippedBoundsInRoot()
        assertEquals(face.value, mystic.left.value, 0.5f)
        val text = compose.onNode(hasText("마술예장: 샘플 전투복"), useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(face.value + 48f, text.left.value, 1f)
    }

    @Test fun thePartyGroupLeadsTheSupportFormationAndTheSupportDecksShowTheirNames() {
        show(1280, section = DashboardBlockId.SUPPORT_FORMATION)
        assertTrue(
            bounds("dashboard-section:${DashboardBlockId.PARTIES}").bottom <=
                bounds("dashboard-section:${DashboardBlockId.SUPPORT_FORMATION}").top,
        )
        compose.onNode(hasText("편성 1 · 샘플 서포트")).assertExists()
        compose.onNode(hasText("편성 2")).assertExists()
    }

    @Test fun noPartiesMeansNoPartyGroup() {
        show(360, data = fixture.data().copy(parties = emptyList()), section = DashboardBlockId.SUPPORT_FORMATION)
        compose.onNodeWithTag("dashboard-section:${DashboardBlockId.PARTIES}").assertDoesNotExist()
        compose.onNodeWithTag("dashboard-section:${DashboardBlockId.SUPPORT_FORMATION}").assertExists()
    }

    @Test fun theWideTableHasTwoMoreColumnsWhenSomeServantHasCodesOrBoost() {
        show(1280, section = 3)
        waitForServants()
        compose.onNode(hasText("코드") and hasAnyAncestor(hasTestTag("dashboard-servant-header"))).assertExists()
        compose.onNode(hasText("카드 강화") and hasAnyAncestor(hasTestTag("dashboard-servant-header"))).assertExists()
        assertEquals("2 / 5", allTexts("dashboard-servant-codes")[0])
        assertEquals("+1,000 (2)", allTexts("dashboard-servant-boost")[0])
        assertTrue(allTexts("dashboard-servant-codes").containsAll(listOf("5 / 5", "0 / 3")))
        assertTrue(allTexts("dashboard-servant-boost").contains("+500 (1)"))
        assertTrue(allTexts("dashboard-servant-codes").any { it.isEmpty() })
    }

    @Test fun withoutAnyCodesOrBoostTheTableKeepsItsColumns() {
        val plain = fixture.data().copy(
            servants = fixture.data().servants!!.map {
                it.copy(commandCodes = null, cardBoost = null)
            },
        )
        show(1280, data = plain, section = 3)
        waitForServants()
        compose.onNode(hasText("코드") and hasAnyAncestor(hasTestTag("dashboard-servant-header"))).assertDoesNotExist()
        compose.onNodeWithTag("dashboard-servant-codes").assertDoesNotExist()
    }

    @Test fun narrowRowsGetAFourthLineWithTheirCodesAndBoostOnlyWhenTheyHaveAny() {
        show(360, section = 3)
        waitForServants()
        val extras = allTexts("dashboard-servant-extras")
        assertEquals(
            listOf("커맨드 코드 2 / 5 · 카드 강화 +1,000 (2장)", "커맨드 코드 5 / 5", "카드 강화 +500 (1장)", "커맨드 코드 0 / 3"),
            extras,
        )
        assertTrue(allTexts("dashboard-servant-levels").none { it.contains("커맨드 코드") || it.contains("카드 강화") })
        compose.onNodeWithTag("dashboard-servant-list").performScrollToIndex(5)
        compose.waitForIdle()
        assertTrue(allTexts("dashboard-servant-levels").isNotEmpty())
        assertTrue(allTexts("dashboard-servant-extras").isEmpty())
    }

    @Test fun aTableTooNarrowForTheColumnsPutsThemOnTheClassLine() {
        show(1100, section = 3)
        waitForServants()
        compose.onNode(hasText("코드") and hasAnyAncestor(hasTestTag("dashboard-servant-header"))).assertDoesNotExist()
        val lines = allTexts("dashboard-servant-subline")
        assertTrue(lines[0], lines[0].contains("커맨드 코드 2 / 5") && lines[0].contains("카드 강화 +1,000 (2장)"))
    }
}
