package io.github.fate_grand_automata.ui.account

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.DashboardClassBoard
import io.github.fate_grand_automata.capture.DashboardCommandCodes
import io.github.fate_grand_automata.capture.DashboardData
import io.github.fate_grand_automata.capture.DashboardEquip
import io.github.fate_grand_automata.capture.DashboardPresent
import io.github.fate_grand_automata.capture.DashboardPresentBox
import io.github.fate_grand_automata.capture.DashboardSummon
import io.github.fate_grand_automata.capture.DashboardSummonLog
import io.github.fate_grand_automata.capture.DashboardSummons
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal fun allSectionsData(case: FormationCase): DashboardData = case.fixture.data.copy(
    formations = case.data.formations,
    equips = listOf(DashboardEquip(1, 10, true)),
    presentBox = DashboardPresentBox(totalCount = 3, entries = listOf(DashboardPresent(2, 6510L, 4L))),
    commandCodes = DashboardCommandCodes(ownedIds = listOf(501L), total = 3),
    classBoards = listOf(
        DashboardClassBoard(1L, "세이버", null, acquired = 3, unlockedLocks = 1, squareTotal = 10, lockTotal = 2),
    ),
    summons = DashboardSummons(
        friendPointTotal = 100L,
        otherSummons = listOf(DashboardSummon(10L, "픽업", "stone", null, null, 11L)),
        recentLog = listOf(DashboardSummonLog("2026-10-01", 10L, "픽업", 1)),
    ),
)

// #594
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class DashboardNavScreenshotTest(private val width: Int, private val height: Int, private val dark: Boolean) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}x{1}_dark={2}")
        fun sizes() = listOf(1280 to 800, 360 to 800).flatMap { (w, h) ->
            listOf(false, true).map { arrayOf<Any>(w, h, it) }
        }
    }
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val case by lazy { FormationCase(grand = true) }

    private fun shot(name: String, initialSection: Int, beforeCapture: () -> Unit = {}) =
        compose.shoot("dashboard-594", name, width, height, dark, "ko", beforeCapture = {
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("dashboard-icon-ready").fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodesWithTag("dashboard-section:3").fetchSemanticsNodes().isEmpty()
            }
            beforeCapture()
        }) {
            case.fixture.Icons {
                CompositionLocalProvider(LocalNavigateBack provides {}) {
                    AccountDashboardContent(
                        allSectionsData(case), case.names, "샘플 별명", {
                        }, {}, battle = battleLogFixture("recent"),
                        outside = null, initialSection = initialSection, userId = "synthetic", friendCount = 24,
                    )
                }
            }
        }

    @Test fun overview() = shot("Overview", 0)

    @Test fun formations() = shot("Formations", 7)

    @Test fun tabRowScrolledToTheLastTab() = shot("TabsScrolled", 10) {
        runCatching { compose.onNodeWithTag("dashboard-nav:PresentBox").performScrollTo() }
    }
}
