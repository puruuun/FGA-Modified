package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.EventFixtures.mission
import io.github.fate_grand_automata.scripts.EventFixtures.missionsOf
import io.github.fate_grand_automata.scripts.EventFixtures.quest
import io.github.fate_grand_automata.scripts.EventFixtures.questsOf
import io.github.fate_grand_automata.scripts.event.EventMissionRoute
import io.github.fate_grand_automata.scripts.weekly.NativeEventRouteSearch
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EventRouteSearchTest {
    private val magic = 0x46524731
    private val missions = missionsOf(
        listOf(
            mission(10, 3, ids = setOf(1, 3)),
            mission(11, 2, ids = setOf(2)),
            mission(12, 1001),
        ),
    )
    private val quests = questsOf(listOf(quest(3, 15, 3), quest(1, 10, 2), quest(2, 20, 1)))

    private fun plan(search: NativeEventRouteSearch? = null, budget: Int = 200_000) =
        EventMissionRoute.plan(missions, quests, emptyMap(), null, 0, maxNodes = budget, search = search)

    @Test
    fun packsOnlyRetainedQuestsAndRoutableGoalsOnce() {
        var calls = 0
        val expected = plan()
        val result = plan(
            NativeEventRouteSearch {
                calls++
                assertContentEquals(intArrayOf(magic, 2, 2, 37, 3, 2, 10, 20, 1, 0, 0, 1), it)
                intArrayOf(magic, 0, 3, 2)
            },
            37,
        )
        assertEquals(1, calls)
        assertEquals(70L, result.totalAp)
        assertEquals(listOf(2, 1), result.items.map { it.quest.id })
        assertEquals(expected, result)
    }

    @Test
    fun aProvenAnswerIsUsedWithoutRepeatingTheSearch() {
        val result = NativeEventRouteSearch { intArrayOf(magic, 0, 1, 2) }
            .solve(listOf(3), listOf(1, 1), listOf(listOf(1), listOf(1)), 37)
        assertContentEquals(intArrayOf(1, 2), result)
    }

    @Test
    fun badReplyLengthsAreNotAccepted() {
        for (reply in listOf(intArrayOf(), intArrayOf(magic), intArrayOf(magic, 0), intArrayOf(magic, 0, 3, 4))) {
            val result = NativeEventRouteSearch { reply }.solve(listOf(3), listOf(1), listOf(listOf(1)), 1)
            assertNull(result)
        }
    }

    @Test
    fun missingInvalidOrUncoveredAnswersUseTheOriginalSolver() {
        val expected = plan()
        for (reply in listOf(
            null,
            intArrayOf(0, 0, 3, 2),
            intArrayOf(magic, 7),
            intArrayOf(magic, 1, 0),
            intArrayOf(magic, 0, 3, -1),
            intArrayOf(magic, 0, 1001, 2),
            intArrayOf(magic, 0, 3, 1),
        )) {
            assertEquals(expected, plan(NativeEventRouteSearch { reply }))
        }
        assertEquals(plan(budget = 0), plan(NativeEventRouteSearch { null }, 0))
    }

    @Test
    fun solverErrorsAreFinalEvenWhenKotlinCouldProduceARoute() {
        for ((code, message) in listOf(
            1 to "weekly solver node limit reached; no proven route",
            2 to "infeasible weekly route",
            3 to "simplex did not converge",
        )) {
            val result = plan(NativeEventRouteSearch { intArrayOf(magic, code) })
            assertEquals(message, result.solverError)
            assertEquals(emptyList(), result.items)
        }
    }

    @Test
    fun oversizedRequestsStayOnTheKotlinSide() {
        val widths = listOf(513 to 513, 65_536 to 65_536)
        for ((n, m) in widths) {
            val row = List(m) { 1 }
            val result = NativeEventRouteSearch { error("oversized request crossed JNI") }
                .solve(row, List(n) { 1 }, List(n) { row }, 1)
            assertNull(result)
        }
    }

    @Test
    fun theProbeCutoffsDoNotDiscardValidInputs() {
        for ((n, m) in listOf(400 to 512, 401 to 513)) {
            val row = List(m) { 1 }
            val result = NativeEventRouteSearch { request ->
                assertEquals(4 + n + m + n * m, request.size)
                intArrayOf(magic, 0, 1) + IntArray(n - 1)
            }.solve(row, List(n) { Int.MAX_VALUE }, List(n) { row }, 1)
            assertContentEquals(intArrayOf(1) + IntArray(n - 1), result)
        }
    }
}
