package io.github.fate_grand_automata.ui.main

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.sampleCaptureSummary
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.home.EventColumn
import io.github.fate_grand_automata.ui.home.HomeEventsState
import io.github.fate_grand_automata.ui.home.RunningEventsBlockContent
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "ko-w360dp-h800dp-hdpi")
class HomeEventTapTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    private val kr = CaptureAccount("kr1", "k", sampleCaptureSummary, 1, "KR")
    private val jp1 = CaptureAccount("jp1", "j1", sampleCaptureSummary, 1, "JP")
    private val jp2 = CaptureAccount("jp2", "j2", sampleCaptureSummary, 1, "JP")
    private val jpEvent = BasicEvent(80639, "GUNMA", "eventQuest", 1000, 9000, listOf(1))
    private val krEvent = BasicEvent(1234, "KR event", "eventQuest", 1000, 9000, listOf(1))

    private fun tap(accounts: List<CaptureAccount>, server: String, event: BasicEvent): Route.EventProgress {
        var opened: Route.EventProgress? = null
        compose.setContent {
            FGATheme {
                RunningEventsBlockContent(
                    HomeEventsState(listOf(EventColumn(server, listOf(event), null)), 2000),
                    onOpenEvent = { s, id -> opened = homeEventRoute(s, id, accounts) },
                )
            }
        }
        compose.onNodeWithTag("home-event:$server:${event.id}").performClick()
        return checkNotNull(opened)
    }

    @Test fun tappingARunningEventOpensItsProgressWithTheOnlyAccountOfThatServer() {
        assertEquals(Route.EventProgress(80639, "jp1"), tap(listOf(kr, jp1), "JP", jpEvent))
    }

    @Test fun withSeveralAccountsOfTheServerTheFirstInTheHomeRowIsUsed() {
        assertEquals(Route.EventProgress(80639, "jp2"), tap(listOf(jp2, kr, jp1), "JP", jpEvent))
    }

    @Test fun anAccountOfAnotherServerIsNotUsed() {
        assertEquals(Route.EventProgress(1234, "kr1"), tap(listOf(jp1, kr), "KR", krEvent))
    }

    @Test fun withoutAnAccountForTheServerTheScreenOpensWithoutOne() {
        assertEquals(Route.EventProgress(80639, null), tap(listOf(kr), "JP", jpEvent))
        assertEquals(Route.EventProgress(80639, null), homeEventRoute("JP", 80639, emptyList()))
    }
}
