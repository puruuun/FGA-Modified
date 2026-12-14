package io.github.fate_grand_automata.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.scripts.event.BasicEvent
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
@Config(sdk = [36])
class HomeBlocksScreenshotTest {
    private val composeRule = createComposeRule()

    @get:Rule val rules = screenshotRules(composeRule)

    private val now = 1_797_184_800L

    private fun event(id: Int, name: String, start: Long, end: Long) =
        BasicEvent(id, name, "eventQuest", start, end, listOf(1))

    private val krRunning = EventColumn(
        "KR",
        listOf(
            event(1, "이벤트 하나", now - 5 * 86400, now + 2 * 86400 + 4 * 3600),
            event(2, "이벤트 둘", now - 86400, now + 3600 * 20),
        ),
        null,
    )
    private val jpRunning = EventColumn("JP", listOf(event(3, "イベント三", now - 3 * 86400, now + 9 * 86400)), null)
    private val krNext = EventColumn("KR", emptyList(), event(4, "다음에 열릴 이벤트", now + 4 * 86400, now + 20 * 86400))
    private val krNone = EventColumn("KR", emptyList(), null)

    @Test
    fun oneColumn() = composeRule.shoot("home-blocks", "events-one", 360, 360, locale = "ko") {
        RunningEventsBlockContent(HomeEventsState(listOf(krRunning), now), { _, _ -> })
    }

    @Test
    fun twoColumns() = composeRule.shoot("home-blocks", "events-two", 360, 360, locale = "ko") {
        RunningEventsBlockContent(HomeEventsState(listOf(krRunning, jpRunning), now), { _, _ -> })
    }

    @Test
    fun noRunningWithNext() = composeRule.shoot("home-blocks", "events-none-next", 360, 200, locale = "ko") {
        RunningEventsBlockContent(HomeEventsState(listOf(krNext, jpRunning), now), { _, _ -> })
    }

    @Test
    fun noRunningWithoutNext() = composeRule.shoot("home-blocks", "events-none", 360, 160, locale = "ko") {
        RunningEventsBlockContent(HomeEventsState(listOf(krNone), now), { _, _ -> })
    }

    @Test
    fun recentRuns() = composeRule.shoot("home-blocks", "recent-runs", 360, 480, locale = "ko") {
        val entries = listOf(
            battleLogFixture(
                "one",
            ).copy(configName = "이벤트 주회", endedAt = 1_797_100_000_000, timesRan = 8, reasonKey = LIMIT_RUNS_KEY),
            battleLogFixture(
                "two",
            ).copy(
                configName = "요일 퀘스트",
                endedAt = 1_797_000_000_000,
                timesRan = 3,
                reasonKey = "abort",
                reasonText = "사용자가 중지함",
            ),
            battleLogFixture(
                "three",
            ).copy(
                configName = "이벤트 주회",
                endedAt = 1_796_900_000_000,
                timesRan = 12,
                reasonKey = "ap_ran_out",
                reasonText = "AP가 부족함",
            ),
            battleLogFixture("four").copy(configName = "프리퀘스트", endedAt = 1_796_800_000_000, timesRan = 5),
        )
        Column {
            Spacer(Modifier.height(4.dp))
            RecentRunsBlockContent(recentRunsState(entries))
        }
    }
}
