package io.github.fate_grand_automata.ui.account

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.sampleCaptureSummary
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class EventProgressScreenshotTest(private val width: Int, private val dark: Boolean, private val locale: String) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}dp_dark={1}_{2}")
        fun cases() = listOf(
            arrayOf<Any>(360, false, "ko"),
            arrayOf<Any>(360, true, "ko"),
            arrayOf<Any>(360, false, "ja"),
            arrayOf<Any>(1280, false, "ko"),
        )
    }

    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    @get:Rule val tmp = org.junit.rules.TemporaryFolder()

    private val accounts = listOf(CaptureAccount("a1", "샘플 마스터", sampleCaptureSummary, 100, "JP"))
    private val height get() = if (width >= 840) 1000 else 1500

    private fun shot(name: String, readyTag: String, then: () -> Unit = {}, content: @Composable () -> Unit) =
        compose.shoot("event-progress-0032", name, width, height, dark, locale, beforeCapture = {
            compose.waitUntil(10_000) { compose.onAllNodesWithTag(readyTag).fetchSemanticsNodes().isNotEmpty() }
            then()
        }) {
            CompositionLocalProvider(LocalNavigateBack provides {}) { content() }
        }

    private fun screen(
        pickedId: Int,
        info: EventInfoState,
        running: RunningListState = RunningListState.Ready(emptyList(), false),
        missionSource: EventMissionsSource? = null,
    ) = @Composable {
        EventProgressContent(
            accounts = accounts,
            selectedId = "a1",
            onSelect = {},
            running = running,
            pickedId = pickedId,
            openedFromPicker = true,
            onPick = {},
            onBackToList = {},
            info = info,
            onRetry = {},
            missionSource = missionSource,
        )
    }

    @Test
    fun missionAndPoint() {
        val detail = EventProgressFixture.missionAndPoint
        val source = EventMissionsSource(
            MutableStateFlow(
                EventMissionUiState(
                    overview = testOverview(testEvent(id = detail.id, name = detail.name), server = "JP"),
                ),
            ),
            {},
        )
        val content = screen(
            detail.id,
            EventProgressFixture.ready(detail, EventProgressFixture.pointAccount(detail, 120)),
            missionSource = source,
        )
        shot("MissionAndPoint", EVENT_PROGRESS_POINTS_TAG) { content() }
    }

    @Test
    fun pointsOnly() {
        val detail = EventProgressFixture.detail(80639)
        val content = screen(
            80639,
            EventProgressFixture.ready(detail, EventProgressFixture.pointAccount(detail, 1_234_567)),
            RunningListState.Ready(listOf(EventProgressFixture.running80639), false),
        )
        shot("Points", EVENT_PROGRESS_POINTS_TAG) { content() }
    }

    @Test
    fun roulette() {
        val detail = EventProgressFixture.detail(80586)
        val content = screen(
            80586,
            EventProgressFixture.ready(detail, EventProgressFixture.lotteryAccount(detail, 4321)),
            RunningListState.Ready(listOf(EventProgressFixture.running80586), false),
        )
        shot("Roulette", EVENT_PROGRESS_ROULETTE_TAG) { content() }
    }

    @Test
    fun noneOfTheThree() {
        val detail = EventProgressFixture.detail(80520)
        val content = screen(
            80520,
            EventProgressFixture.ready(detail, null),
            RunningListState.Ready(listOf(EventProgressFixture.running80520), false),
        )
        shot("None", EVENT_PROGRESS_UNKNOWN_TAG) { content() }
    }

    @Test
    fun noRunningEvent() {
        shot("NoRunningEvent", "event-missions-empty-image") { screen(0, EventInfoState.Loading)() }
    }

    @Test
    fun pastEventList() {
        val loader = PastEventsFixture.loader(tmp.newFolder(), PastEventsFixture.source())
        val source = PastEventsFixture.sourceOf(loader)
        shot("PastEventList", pastEventTag(5)) { PastEventsHost(source) }
    }

    @Test
    fun pastEventDetail() {
        val loader = PastEventsFixture.loader(tmp.newFolder(), PastEventsFixture.source())
        val source = PastEventsFixture.sourceOf(loader)
        shot("PastEventDetail", pastEventTag(5), then = {
            compose.onNodeWithTag(pastEventTag(5)).performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithTag("past-missions-count").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag(PAST_EVENTS_MISSIONS_TOGGLE_TAG).performClick()
            compose.waitForIdle()
        }) { PastEventsHost(source) }
    }
}

@Composable
private fun PastEventsHost(source: PastEventsSource) {
    Column(Modifier.padding(16.dp)) { DashboardPastEventsSection(source) {} }
}
