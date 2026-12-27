package io.github.fate_grand_automata.scripts.event

import io.github.fate_grand_automata.scripts.weekly.NativeEventRouteSearch
import io.github.fate_grand_automata.scripts.weekly.RouteItem
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import io.github.fate_grand_automata.scripts.weekly.WeeklyRouteSolver

enum class WalkthroughMode { TopFirst, Stepwise }

data class RunResult(
    val items: List<RouteItem>,
    val unreachable: List<EventMission>,
    val error: String?,
    val after: WalkthroughState,
)

object WalkthroughRuns {
    const val RUN_WEIGHT = 100_000
    private const val MAX_TARGET = 1000

    fun runs(
        mode: WalkthroughMode,
        targets: List<EventMission>,
        state: WalkthroughState,
        quests: List<RouteQuest>,
        maxNodes: Int = 200_000,
        missions: List<EventMission> = targets,
        search: NativeEventRouteSearch? = null,
    ): RunResult {
        val st = state.copy()
        st.settle(missions)
        val counts = LinkedHashMap<RouteQuest, Int>()
        var error: String? = null
        val sorted = quests.sortedWith(QuestEfficiency.order)
        val oversized = targets.any { st.counted(it) && it.id !in st.done && st.remaining(it) > MAX_TARGET }
        when (if (oversized) WalkthroughMode.TopFirst else mode) {
            WalkthroughMode.TopFirst -> topFirst(targets, st, sorted, missions, counts)
            WalkthroughMode.Stepwise -> error = stepwise(targets, st, sorted, missions, maxNodes, counts, search)
        }
        val items = counts.entries.sortedWith(
            compareBy(QuestEfficiency.order) {
                it.key
            },
        ).map { RouteItem(it.key, it.value) }
        val unreachable = targets.filter { st.counted(it) && it.id !in st.done }
        return RunResult(items, unreachable, error, st)
    }

    private fun pending(targets: List<EventMission>, st: WalkthroughState) =
        targets.filter { st.counted(it) && it.id !in st.done && st.isOpen(it) && st.remaining(it) > 0 }

    private fun topFirst(
        targets: List<EventMission>,
        st: WalkthroughState,
        sorted: List<RouteQuest>,
        missions: List<EventMission>,
        counts: MutableMap<RouteQuest, Int>,
    ) {
        var changed = true
        while (changed) {
            changed = false
            for (q in sorted) {
                while (true) {
                    val needs = pending(targets, st).mapNotNull { t ->
                        t.route.contribution(q).takeIf { it > 0 }?.let { c -> (st.remaining(t) + c - 1) / c }
                    }
                    val n = needs.maxOrNull() ?: break
                    st.apply(q, n, missions)
                    counts[q] = (counts[q] ?: 0) + n
                    changed = true
                }
            }
        }
    }

    private fun stepwise(
        targets: List<EventMission>,
        st: WalkthroughState,
        sorted: List<RouteQuest>,
        missions: List<EventMission>,
        maxNodes: Int,
        counts: MutableMap<RouteQuest, Int>,
        search: NativeEventRouteSearch?,
    ): String? {
        repeat(targets.size + 1) {
            val open = pending(targets, st).filter { st.remaining(it) <= MAX_TARGET }
            if (open.isEmpty()) return null
            val plan = try {
                WeeklyRouteSolver.solve(
                    open.map { it.route.copy(target = st.remaining(it)) },
                    sorted,
                    emptySet(),
                    maxNodes,
                    allowEvent = true,
                    search = search,
                    cost = { RUN_WEIGHT + it.ap },
                )
            } catch (e: IllegalArgumentException) {
                return e.message ?: e.toString()
            } catch (e: IllegalStateException) {
                return e.message ?: e.toString()
            }
            if (plan.items.isEmpty()) return null
            for (item in plan.items.sortedWith(compareBy(QuestEfficiency.order) { it.quest })) {
                st.apply(item.quest, item.count, missions)
                counts[item.quest] = (counts[item.quest] ?: 0) + item.count
            }
        }
        return null
    }
}
