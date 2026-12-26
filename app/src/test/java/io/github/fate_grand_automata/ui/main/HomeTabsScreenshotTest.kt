package io.github.fate_grand_automata.ui.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.CaptureMainState
import io.github.fate_grand_automata.capture.mainProfiles
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.ui.home.EventColumn
import io.github.fate_grand_automata.ui.home.HomeEventsState
import io.github.fate_grand_automata.ui.home.RecentRunsBlockContent
import io.github.fate_grand_automata.ui.home.RunningEventsBlockContent
import io.github.fate_grand_automata.ui.home.recentRunsState
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class HomeTabsScreenshotTest(private val width: Int, private val height: Int, private val accounts: Int) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}x{1} accounts={2}")
        fun cases() = listOf(360 to 800, 1280 to 800).flatMap { (width, height) ->
            listOf(0, 1, 2).map { arrayOf<Any>(width, height, it) }
        }
    }

    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    @Test fun home() = compose.shoot(
        folder = "design-0031",
        name = "Home${accounts}Accounts",
        widthDp = width,
        heightDp = height,
        locale = "ko",
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            MainTabLayout(TopLevelDestination.Home, wideNavigation(), {}) { modifier ->
                Box(modifier) {
                    MainScreenContent(
                        navigate = {},
                        overlayServiceStarted = false,
                        toggleOverlayService = {},
                        status = ControlStatus(ControlMode.Accessibility, true),
                        onStatusClick = {},
                        capture = CaptureMainState(
                            showButton = accounts > 0,
                            profiles = mainProfiles(accounts),
                            now = 1_762_000_000,
                        ),
                        events = {
                            RunningEventsBlockContent(
                                HomeEventsState(
                                    listOf(
                                        EventColumn(
                                            "KR",
                                            listOf(
                                                BasicEvent(
                                                    1,
                                                    "이벤트 하나",
                                                    "eventQuest",
                                                    1_761_500_000,
                                                    1_762_200_000,
                                                    listOf(1),
                                                ),
                                            ),
                                            null,
                                        ),
                                    ),
                                    1_762_000_000,
                                ),
                                { _, _ -> },
                            )
                        },
                        recentRuns = {
                            RecentRunsBlockContent(
                                recentRunsState(listOf(battleLogFixture("a").copy(configName = "이벤트 주회"))),
                            )
                        },
                    )
                }
            }
        }
    }
}
