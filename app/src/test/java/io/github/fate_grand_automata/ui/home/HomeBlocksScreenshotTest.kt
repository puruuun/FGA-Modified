package io.github.fate_grand_automata.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.CaptureMainState
import io.github.fate_grand_automata.capture.DailyChange
import io.github.fate_grand_automata.capture.DailyChanges
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.mainProfiles
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.ui.main.ControlMode
import io.github.fate_grand_automata.ui.main.ControlStatus
import io.github.fate_grand_automata.ui.main.MainScreenContent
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

    private val progress = listOf(
        AccountEventProgress(
            "KR",
            "a",
            "마스터 1",
            1,
            listOf(
                io.github.fate_grand_automata.capture.EventProgress(1, "이벤트 하나", 18_400, 40_000, now - 5 * 86400, now),
            ),
        ),
        AccountEventProgress("KR", "b", "마스터 2", 2, emptyList()),
    )

    private val runEntries = listOf(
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

    private val changeAccounts = listOf(ChangesAccount("a", "마스터 1", 1), ChangesAccount("b", "마스터 2", 1))

    private val sampleChanges = DailyChanges(
        days = 7,
        baseDate = "2026-12-07",
        items = listOf(
            DailyChange("2", 1234, 30),
            DailyChange("16", 540, -12),
            DailyChange("4001", 8, 0),
            DailyChange("teapots", 120, 4),
            DailyChange("49", 80, null),
            DailyChange("3", 900_000, 12_000),
            DailyChange("18", 2400, -200),
            DailyChange("103", 15, 1),
            DailyChange("1", 123_456_789, 4_000_000),
            DailyChange("100", 12, 2),
            DailyChange("101", 5, 0),
            DailyChange("104", 7, -1),
            DailyChange("102", 33, 3),
        ),
        servants = listOf(
            DailyChange("allNp", 905, 0),
            DailyChange("bondSum", 2840, 12),
            DailyChange("itemTotal", 3200, -7),
        ),
    )

    private fun fullHome(profiles: Int, collecting: Boolean = false) = @androidx.compose.runtime.Composable {
        MainScreenContent(
            navigate = {},
            overlayServiceStarted = false,
            toggleOverlayService = {},
            status = ControlStatus(ControlMode.Accessibility, true),
            onStatusClick = {},
            capture = CaptureMainState(showButton = true, profiles = mainProfiles(profiles)),
            events = {
                RunningEventsBlockContent(HomeEventsState(listOf(krRunning, jpRunning), now, progress), { _, _ -> })
            },
            recentRuns = { RecentRunsBlockContent(recentRunsState(runEntries)) },
            topScripts = { TopScriptsBlockContent(recentRunsState(runEntries)) },
            recentChanges = {
                if (profiles > 0) {
                    RecentChangesBlockContent(
                        accounts = changeAccounts.take(profiles),
                        selectedId = "a",
                        onSelect = {},
                        period = 7,
                        changes = if (collecting) {
                            DailyChanges(7, null, emptyList(), emptyList())
                        } else {
                            sampleChanges
                        },
                        names = GameNameMap(),
                    )
                }
            },
        )
    }

    @Test
    fun homePhone() = composeRule.shoot("home-blocks", "home-phone", 360, 1700, locale = "ko", content = fullHome(2))

    @Test
    fun homePhoneDark() =
        composeRule.shoot("home-blocks", "home-phone", 360, 1700, dark = true, locale = "ko", content = fullHome(2))

    @Test
    fun homeLandscapeDark() =
        composeRule.shoot("home-blocks", "home-landscape", 1020, 900, dark = true, locale = "ko", content = fullHome(2))

    @Test
    fun homeTablet() = composeRule.shoot("home-blocks", "home-tablet", 1280, 900, locale = "ko", content = fullHome(2))

    @Test
    fun homeLandscape() =
        composeRule.shoot("home-blocks", "home-landscape", 1020, 900, locale = "ko", content = fullHome(2))

    @Test
    fun homeLandscapeCollecting() = composeRule.shoot(
        "home-blocks",
        "home-landscape-collecting",
        1020,
        900,
        locale = "ko",
        content = fullHome(1, collecting = true),
    )

    @Test
    fun homeLandscapeTallChanges() = composeRule.shoot(
        "home-blocks",
        "home-landscape-tall-changes",
        1020,
        900,
        locale = "ko",
        content = {
            MainScreenContent(
                navigate = {},
                overlayServiceStarted = false,
                toggleOverlayService = {},
                status = ControlStatus(ControlMode.Accessibility, true),
                onStatusClick = {},
                capture = CaptureMainState(showButton = true, profiles = mainProfiles(2)),
                events = { RunningEventsBlockContent(HomeEventsState(listOf(jpRunning), now), { _, _ -> }) },
                recentRuns = { RecentRunsBlockContent(recentRunsState(runEntries.take(1))) },
                recentChanges = {
                    RecentChangesBlockContent(
                        accounts = changeAccounts,
                        selectedId = "a",
                        onSelect = {},
                        period = 7,
                        changes = sampleChanges,
                        names = GameNameMap(),
                    )
                },
            )
        },
    )

    @Test
    fun homeLandscapeWithoutCapture() =
        composeRule.shoot("home-blocks", "home-landscape-no-capture", 1020, 900, locale = "ko", content = fullHome(0))

    @Test
    fun oneColumn() = composeRule.shoot("home-blocks", "events-one", 360, 360, locale = "ko") {
        HomePadded { RunningEventsBlockContent(HomeEventsState(listOf(krRunning), now), { _, _ -> }) }
    }

    @Test
    fun twoColumns() = composeRule.shoot("home-blocks", "events-two", 360, 360, locale = "ko") {
        HomePadded {
            RunningEventsBlockContent(HomeEventsState(listOf(krRunning, jpRunning), now, progress), { _, _ -> })
        }
    }

    @Test
    fun noRunningWithNext() = composeRule.shoot("home-blocks", "events-none-next", 360, 200, locale = "ko") {
        HomePadded { RunningEventsBlockContent(HomeEventsState(listOf(krNext, jpRunning), now), { _, _ -> }) }
    }

    @Test
    fun noRunningWithoutNext() = composeRule.shoot("home-blocks", "events-none", 360, 160, locale = "ko") {
        HomePadded { RunningEventsBlockContent(HomeEventsState(listOf(krNone), now), { _, _ -> }) }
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
        Column(Modifier.padding(horizontal = 16.dp)) {
            RecentRunsBlockContent(recentRunsState(entries))
            TopScriptsBlockContent(recentRunsState(entries))
        }
    }
}
