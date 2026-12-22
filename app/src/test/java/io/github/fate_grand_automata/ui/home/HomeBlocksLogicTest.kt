package io.github.fate_grand_automata.ui.home

import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.RouletteLine
import io.github.fate_grand_automata.capture.RunningEventsResult
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.scripts.event.RunningEvents
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HomeBlocksLogicTest {
    private fun entry(name: String, endedAt: Long, timesRan: Int = 1, id: String = "$name-$endedAt") =
        battleLogFixture(id).copy(configName = name, endedAt = endedAt, timesRan = timesRan)

    private fun event(id: Int, start: Long = 0, end: Long = 100) =
        BasicEvent(id, "e$id", "eventQuest", start, end, listOf(1))

    private fun requested(
        chosen: List<String>,
        accounts: List<String>,
        results: Map<String, RunningEvents?> = emptyMap(),
    ): List<String> {
        val asked = mutableListOf<String>()
        runBlocking {
            loadHomeEvents(chosen, accounts, 50) { server, now ->
                asked += server
                RunningEventsResult(server, results[server], false)
            }
        }
        return asked
    }

    @Test
    fun theChosenServerIsAskedWhateverTheAppLanguage() {
        assertEquals(listOf("KR"), requested(listOf("KR"), emptyList()))
        assertEquals(listOf("JP"), requested(listOf("JP"), emptyList()))
        assertEquals(listOf("KR", "JP"), requested(listOf("KR", "JP"), emptyList()))
    }

    @Test
    fun accountServerIsAddedOnce() {
        assertEquals(listOf("KR", "JP"), requested(listOf("KR"), listOf("JP", "KR", "JP")))
        assertEquals(listOf("JP", "KR"), requested(listOf("JP"), listOf("KR")))
    }

    @Test
    fun serverWithoutListHasNoColumn() {
        val state = runBlocking {
            loadHomeEvents(listOf("KR"), listOf("JP"), 50) { server, _ ->
                RunningEventsResult(server, if (server == "JP") RunningEvents(listOf(event(1)), null) else null, false)
            }
        }
        assertEquals(listOf("JP"), state.columns.map { it.server })
        assertEquals(50, state.nowSeconds)
    }

    @Test
    fun noListAnywhereGivesNoColumns() {
        val state =
            runBlocking {
                loadHomeEvents(listOf("KR"), emptyList(), 50) { s, _ -> RunningEventsResult(s, null, false) }
            }
        assertTrue(state.columns.isEmpty())
    }

    @Test
    fun timeLeftSplitsDaysAndHours() {
        assertEquals(TimeLeft(2, 4), timeLeft(2 * SECONDS_PER_DAY + 4 * SECONDS_PER_HOUR + 59, 0))
    }

    @Test
    fun timeLeftUnderOneHour() {
        val left = timeLeft(SECONDS_PER_HOUR - 1, 0)
        assertEquals(TimeLeft(0, 0), left)
        assertTrue(left.underOneHour)
    }

    @Test
    fun timeLeftExactlyOneHourAndOneDay() {
        assertEquals(TimeLeft(0, 1), timeLeft(SECONDS_PER_HOUR, 0))
        assertEquals(TimeLeft(1, 0), timeLeft(SECONDS_PER_DAY, 0))
    }

    @Test
    fun timeLeftNothingLeftNeverNegative() {
        assertEquals(TimeLeft(0, 0), timeLeft(100, 100))
        assertEquals(TimeLeft(0, 0), timeLeft(100, 100 + 2 * SECONDS_PER_HOUR))
    }

    @Test
    fun rankingOrdersBySessions() {
        val entries = listOf(entry("a", 1, 50), entry("b", 2, 1), entry("b", 3, 1), entry("c", 4, 1))
        assertEquals(listOf("b", "a", "c"), mostRunScripts(entries).map { it.configName })
        assertEquals(ScriptRank("b", 2, 2, 3), mostRunScripts(entries).first())
    }

    @Test
    fun rankingTieBreaksByTotalRuns() {
        val entries = listOf(entry("a", 9, 1), entry("a", 8, 1), entry("b", 1, 5), entry("b", 2, 5))
        assertEquals(listOf("b", "a"), mostRunScripts(entries).map { it.configName })
    }

    @Test
    fun rankingTieBreaksByNewestEnd() {
        val entries = listOf(entry("a", 1, 3), entry("a", 2, 3), entry("b", 5, 3), entry("b", 6, 3))
        assertEquals(listOf("b", "a"), mostRunScripts(entries).map { it.configName })
    }

    @Test
    fun rankingOnlyLooksAtLatestHundred() {
        val old = (1..40).map { entry("old", it.toLong()) }
        val fresh = (1000..1099).map { entry(if (it < 1050) "x" else "y", it.toLong()) }
        val ranking = mostRunScripts(old + fresh)
        assertEquals(listOf("y", "x"), ranking.map { it.configName })
        assertEquals(50, ranking.first().sessions)
        assertEquals(RANKING_WINDOW, ranking.sumOf { it.sessions })
    }

    @Test
    fun rankingKeepsFourAndHandlesFewer() {
        val many = ('a'..'e').map { entry(it.toString(), it.code.toLong()) }
        assertEquals(4, mostRunScripts(many).size)
        assertEquals(listOf("a"), mostRunScripts(listOf(entry("a", 1))).map { it.configName })
        assertTrue(mostRunScripts(emptyList()).isEmpty())
    }

    @Test
    fun noEntriesHidesRecentRuns() = assertNull(recentRunsState(emptyList()))

    @Test
    fun recentRunsKeepsNewestFour() {
        val state =
            assertNotNull(
                recentRunsState(listOf(entry("a", 1), entry("b", 4), entry("c", 3), entry("d", 2), entry("e", 5))),
            )
        assertEquals(listOf("e", "b", "c", "d"), state.latest.map { it.configName })
    }

    @Test
    fun completedCountOnlyForRunLimit() {
        val done: BattleLogEntry = entry("a", 1, 8).copy(reasonKey = LIMIT_RUNS_KEY)
        assertEquals(8, done.completedRuns())
        assertNull(entry("a", 1, 8).copy(reasonKey = "abort").completedRuns())
    }
}

class EventProgressLineTest {
    private fun account(server: String, id: String, updatedAt: Long, vararg events: Pair<Long, Long>) =
        AccountEventProgress(
            server,
            id,
            "name-$id",
            updatedAt,
            events.map { (eventId, points) ->
                io.github.fate_grand_automata.capture.EventProgress(eventId, "e", points, 1000, 0, 100)
            },
        )

    @Test
    fun noAccountOnTheServerGivesNoLine() {
        assertEquals(EventProgressLine.None, eventProgressLine("KR", 5, listOf(account("JP", "j", 1, 5L to 10L))))
        assertEquals(EventProgressLine.None, eventProgressLine("KR", 5, emptyList()))
    }

    @Test
    fun anAccountWithoutARecordGivesNoRecord() {
        assertEquals(EventProgressLine.NoRecord, eventProgressLine("KR", 5, listOf(account("KR", "a", 1, 6L to 10L))))
    }

    @Test
    fun aRecordGivesThePointsAndPercentWithoutAnAccountNameForOneAccount() {
        val line = eventProgressLine("KR", 5, listOf(account("KR", "a", 1, 5L to 250L)))
        assertEquals(EventProgressLine.Record(250, 1000, null), line)
        assertEquals(25, (line as EventProgressLine.Record).percent)
    }

    @Test
    fun severalAccountsUseTheMostRecentlyUpdatedOneWithARecordAndShowItsName() {
        val line = eventProgressLine(
            "KR",
            5,
            listOf(account("KR", "old", 1, 5L to 900L), account("KR", "new", 9, 5L to 100L), account("KR", "x", 20)),
        )
        assertEquals(EventProgressLine.Record(100, 1000, "name-new"), line)
    }

    @Test
    fun aMissingMaximumGivesOnlyThePoints() {
        val open = AccountEventProgress(
            "KR",
            "a",
            "n",
            1,
            listOf(io.github.fate_grand_automata.capture.EventProgress(5, "e", 77, null, 0, 100)),
        )
        val line = eventProgressLine("KR", 5, listOf(open)) as EventProgressLine.Record
        assertEquals(null, line.max)
        assertEquals(null, line.percent)
    }
}

class EventRouletteLineTest {
    private fun account(server: String, id: String, updatedAt: Long, vararg lines: RouletteLine) =
        AccountEventProgress(server, id, "name-$id", updatedAt, emptyList(), lines.toList())

    private fun roulette(eventId: Long, box: Int, drawn: Int) = RouletteLine(eventId, box, drawn, 300)

    @Test
    fun noRouletteRecordGivesNoLine() {
        assertNull(eventRouletteLine("KR", 5, emptyList()))
        assertNull(eventRouletteLine("KR", 5, listOf(account("KR", "a", 1))))
        assertNull(eventRouletteLine("KR", 5, listOf(account("KR", "a", 1, roulette(6, 1, 5)))))
        assertNull(eventRouletteLine("KR", 5, listOf(account("JP", "j", 1, roulette(5, 1, 5)))))
    }

    @Test
    fun theRecordGivesBoxDrawnAndSize() {
        val line = eventRouletteLine("KR", 5, listOf(account("KR", "a", 1, roulette(5, 2, 83))))
        assertEquals(EventRouletteLine(2, 83, 300, null), line)
    }

    @Test
    fun twoAccountsShowTheMostRecentlyUpdatedWithItsName() {
        val line = eventRouletteLine(
            "KR",
            5,
            listOf(
                account("KR", "old", 1, roulette(5, 1, 10)),
                account("KR", "new", 9, roulette(5, 3, 40)),
            ),
        )
        assertEquals(EventRouletteLine(3, 40, 300, "name-new"), line)
    }

    @Test
    fun anAccountWithoutTheRecordIsSkippedEvenIfNewer() {
        val line = eventRouletteLine(
            "KR",
            5,
            listOf(account("KR", "old", 1, roulette(5, 1, 10)), account("KR", "new", 9)),
        )
        assertEquals(EventRouletteLine(1, 10, 300, "name-old"), line)
    }
}
