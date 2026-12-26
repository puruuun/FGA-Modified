package io.github.fate_grand_automata.ui.account

import androidx.compose.material3.Card
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.FRIEND_NOW
import io.github.fate_grand_automata.capture.ceLengthRoster
import io.github.fate_grand_automata.capture.dashboardState
import io.github.fate_grand_automata.capture.friendTestNames
import io.github.fate_grand_automata.capture.longNameRoster
import io.github.fate_grand_automata.capture.syntheticRoster
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.scripts.capture.from
import io.github.fate_grand_automata.ui.more.FriendManagerAccount
import io.github.fate_grand_automata.ui.more.FriendManagerContent
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "ko-w360dp-h800dp-hdpi")
class FriendsRound2ScreenshotTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private fun content() {
        val roster = longNameRoster()
        val accounts = listOf(
            FriendManagerAccount(
                CaptureAccount(
                    "sample",
                    "샘플 마스터",
                    AccountSummary.from(dashboardState("userGame" to """[{"lv":160}]"""), FRIEND_NOW),
                    FRIEND_NOW,
                ),
                roster,
            ),
        )
        compose.shoot("friends-round2", "TableExpanded", 360, 800, locale = "ko", beforeCapture = {
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("friends-row").fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithTag("friends-row")[0].performClick()
        }) { FriendManagerContent(null, friendTestNames(), FRIEND_NOW, accounts, "sample") }
    }

    @Test fun friendTableExpanded360Light() = content()

    @Test
    fun ceLengths360Light() = compose.shoot("friends-round2", "CeLengths", 360, 800, locale = "ko", beforeCapture = {
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("friends-row").fetchSemanticsNodes().size == 9 }
    }) { FriendManagerContent(ceLengthRoster(), friendTestNames(), FRIEND_NOW) }

    @Test
    fun filterSheet360Light() =
        compose.shoot("friends-round2", "FilterSheet", 360, 800, locale = "ko", beforeCapture = {
            compose.waitUntil(10_000) { compose.onAllNodesWithTag("friends-row").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithTag("friends-filter").performClick()
            compose.onNodeWithTag("friends-login-inactive").performScrollTo().performClick()
        }) { FriendManagerContent(syntheticRoster(), friendTestNames(), FRIEND_NOW) }

    @Test fun servantsSection360Light() {
        val fixture = DashboardUiFixture()
        val data = fixture.data.copy(
            servants = fixture.data.servants!!.map {
                it.copy(
                    level = 100,
                    np = 5,
                    skills = listOf(10, 10, 9),
                    appends = listOf(10, 1, null, null, 5),
                )
            },
        )
        compose.shoot("friends-round2", "ServantsSection", 360, 800, locale = "ko", beforeCapture = {
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("dashboard-servant-row").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag(
                    "dashboard-icon-ready",
                    useUnmergedTree = true,
                ).fetchSemanticsNodes().size >= 5
            }
        }) { fixture.Icons { AccountDashboardContent(data, fixture.names, "샘플 별명", {}, {}, initialSection = 3) } }
    }
}
