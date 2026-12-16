package io.github.fate_grand_automata.ui.account

import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.fate_grand_automata.capture.ServantBondTable
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// #754
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class DashboardServantSortScreenshotTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val fixture by lazy { DashboardUiFixture() }
    private val curve = listOf(
        3000L, 9125L, 15250L, 21375L, 27500L, 310000L, 610000L, 930000L, 1270000L, 1640000L, 2730000L, 3960000L,
        5320000L, 6820000L, 8460000L, 13460000L,
    )
    private val data by lazy {
        fixture.data.copy(bondTable = ServantBondTable((1L..35L).associateWith { curve }))
    }

    private fun shot(name: String, width: Int, height: Int, tap: List<String> = emptyList()) =
        compose.shoot("dashboard-sort-754", name, width, height, locale = "ko", beforeCapture = {
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("dashboard-servant-row").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("dashboard-icon-ready", useUnmergedTree = true).fetchSemanticsNodes().size >=
                    5
            }
            tap.forEach {
                compose.onNodeWithTag(it).performClick()
                compose.waitForIdle()
            }
        }) {
            fixture.Icons { AccountDashboardContent(data, fixture.names, "샘플 별명", {}, {}, initialSection = 3) }
        }

    @Test fun wideDefault() = shot("WideDefault", 1280, 800)

    @Test fun wideSkillsDescending() = shot("WideSkills", 1280, 800, listOf("dashboard-sort:Skills"))

    @Test fun wideNameAscendingNearTheMinimum() = shot("WideName960", 960, 800, listOf("dashboard-sort:Name"))

    @Test fun wideTablet1020() = shot("WideTablet1020", 1020, 800)

    @Test fun wideAtTheTableMinimum() = shot("WideMinimum", 812, 800)

    @Test fun narrowDefault() = shot("NarrowDefault", 360, 800)

    @Test fun narrowLevelAscending() =
        shot("NarrowLevelAscending", 360, 800, listOf("dashboard-sort:Level", "dashboard-sort:Level"))
}
