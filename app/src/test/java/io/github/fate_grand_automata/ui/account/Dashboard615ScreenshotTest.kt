package io.github.fate_grand_automata.ui.account

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// #615
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class Dashboard615ScreenshotTest(
    private val width: Int,
    private val height: Int,
    private val dark: Boolean,
    private val server: String,
) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}x{1}_dark={2}_{3}")
        fun sizes() = listOf("KR", "JP").flatMap { server ->
            listOf(1280 to 800, 360 to 800).flatMap { (w, h) ->
                listOf(false, true).map { arrayOf<Any>(w, h, it, server) }
            }
        }
    }
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val fixture by lazy { Round615Fixture(jp = server == "JP") }

    private fun shot(name: String, section: String? = null, scrollTo: String? = null) = compose.shoot(
        "dashboard-615",
        if (server ==
            "JP"
        ) {
            "${name}_JP"
        } else {
            name
        },
        width,
        height,
        dark,
        "ko",
        beforeCapture = {
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("dashboard-icon-ready").fetchSemanticsNodes().isNotEmpty() ||
                    compose.onAllNodesWithTag("dashboard-section:3").fetchSemanticsNodes().isEmpty()
            }
            section?.let {
                compose.onNodeWithTag("dashboard-nav:$it").performClick()
                compose.waitForIdle()
            }
            if (section ==
                "Servants"
            ) {
                compose.waitUntil(10_000) {
                    compose.onAllNodesWithTag("dashboard-servant-row").fetchSemanticsNodes().isNotEmpty()
                }
            }
            scrollTo?.let { compose.onNodeWithTag(it).performScrollTo() }
            compose.waitForIdle()
        },
    ) {
        fixture.case.fixture.Icons {
            CompositionLocalProvider(LocalNavigateBack provides {}) {
                AccountDashboardContent(
                    fixture.data(), fixture.names, "샘플 별명", {}, {}, userId = "synthetic",
                    friendCount = 24, server = server, progress = fixture.progress,
                )
            }
        }
    }

    @Test fun overview() = shot("Overview")

    @Test fun overviewProgress() = shot("OverviewProgress", scrollTo = "overview-progress")

    @Test fun overviewAccount() = shot("OverviewAccount", scrollTo = "overview-account")

    @Test fun formations() = shot("Formations", "Formations")

    @Test fun servants() = shot("Servants", "Servants")
}
