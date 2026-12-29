package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.NativeEventRouteSearch
import io.github.fate_grand_automata.scripts.weekly.RouteMission
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import io.github.fate_grand_automata.scripts.weekly.WeeklyRouteSolver
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RustEventRouteTest {
    private fun plan(search: NativeEventRouteSearch?) = WeeklyRouteSolver.solve(
        listOf(RouteMission(7, "clear", 3, MissionKind.QuestClear)),
        listOf(RouteQuest(10, 1, 1, "", "", "quest", 20, "event", "repeatLast")),
        emptySet(),
        allowEvent = true,
        search = search,
    )

    @Test
    fun onlyNativeBetaDevelopmentAndDeviceTestsUseTheNewSolver() {
        val enabled = listOf("beta", "rust", "deviceTest")
        val disabled = listOf("debug", "release", "ci", "unknown")
        for (build in enabled + disabled) {
            assertNull(RustEventRoute.forBuild(false, build, { error("library absent") }))
        }
        for (build in disabled) {
            assertNull(RustEventRoute.forBuild(true, build, { error("not enabled") }))
        }
        for (build in enabled) {
            val search = RustEventRoute.forBuild(true, build, { null }) { intArrayOf(0x46524731, 1) }
            assertNotNull(search)
            assertEquals(
                "weekly solver node limit reached; no proven route",
                assertFailsWith<IllegalStateException> { plan(search) }.message,
            )
        }
    }

    @Test
    fun betaUsesNativeSearchAndFallsBackOnInvalidCounts() {
        var calls = 0
        val search = RustEventRoute.forBuild(true, "beta", { null }) { input ->
            calls++
            intArrayOf(input[0], 0, if (calls == 1) 2 else 3)
        }
        val expected = plan(null)
        assertEquals(60L, expected.totalAp)
        repeat(2) { assertEquals(expected, plan(search)) }
        assertEquals(2, calls)
    }

    @Test
    fun eachSearchRetriesFailedLoadsAndReusesOnlySuccess() {
        repeat(2) {
            var loads = 0
            var calls = 0
            val search = RustEventRoute.forBuild(true, "rust", {
                when (++loads) {
                    1 -> "library unavailable"
                    2 -> throw UnsatisfiedLinkError()
                    else -> null
                }
            }) { request ->
                calls++
                intArrayOf(request[0], 0, 3)
            }
            repeat(2) { assertEquals(60L, plan(search).totalAp) }
            assertEquals(0, calls)
            repeat(3) { assertEquals(60L, plan(search).totalAp) }
            assertEquals(3, calls)
            assertEquals(3, loads)
        }
    }

    @Test
    fun missingLibraryOrSymbolRetainsThePlan() {
        val expected = plan(null)
        assertEquals(60L, expected.totalAp)
        val unavailable = RustEventRoute.forBuild(true, "rust", { "not packaged" }) { error("library missing") }
        assertEquals(expected, plan(unavailable))
        var calls = 0
        val oldLibrary = RustEventRoute.forBuild(true, "rust", { null }) {
            calls++
            throw UnsatisfiedLinkError("no matching method")
        }
        assertEquals(expected, plan(oldLibrary))
        assertEquals(1, calls)
    }
}
