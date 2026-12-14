package io.github.fate_grand_automata.scripts.event

import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.RouteQuest

class WalkthroughState(
    var clock: Long,
    val cleared: MutableMap<Int, Int> = mutableMapOf(),
    val counters: MutableMap<Int, Int> = mutableMapOf(),
    val done: MutableSet<Int> = mutableSetOf(),
    var tracked: Set<Int>? = null,
    var account: Boolean = false,
    var phases: Map<Int, Int> = emptyMap(),
) {
    fun copy() = WalkthroughState(
        clock,
        cleared.toMutableMap(),
        counters.toMutableMap(),
        done.toMutableSet(),
        tracked,
        account,
        phases,
    )

    fun clearedPhase(id: Int) = if ((cleared[id] ?: 0) > 0) Int.MAX_VALUE else (phases[id] ?: 0)

    fun clearKnown(id: Int) = account || tracked == null || id in tracked!!

    fun counted(m: EventMission) = m.manualReason == null && m.route.kind != MissionKind.Unsupported && !m.meta

    fun questCleared(id: Int) = (cleared[id] ?: 0) >= 1 || (tracked != null && id !in tracked!!)

    fun isOpen(m: EventMission): Boolean = (m.gates.openAt ?: Long.MIN_VALUE) <= clock && clock < m.endedAt &&
        m.gates.missionIds.all { it in done } && m.gates.questIds.all { questCleared(it) }

    fun counterKey(m: EventMission) = m.detailId ?: -m.id

    fun remaining(m: EventMission) = maxOf(0, m.route.target - (counters[counterKey(m)] ?: 0))

    fun settle(missions: List<EventMission>) {
        do {
            var changed = false
            for (m in missions) {
                if (m.id in done || !isOpen(m)) continue
                val finished = if (m.meta) {
                    done.count { id -> missions.none { it.id == id && it.meta } } >= m.route.target
                } else {
                    counted(m) && remaining(m) <= 0
                }
                if (finished) {
                    done += m.id
                    changed = true
                }
            }
        } while (changed)
    }

    fun apply(quest: RouteQuest, runs: Int, missions: List<EventMission>) {
        if (runs <= 0) return
        val counting = missions.filter { counted(it) }
        val party = counting.filter { it.partyNote != null }.groupBy { counterKey(it) }
        val seen = mutableSetOf<Int>()
        for (m in counting) {
            val key = counterKey(m)
            if (key in party && party.getValue(key).none { isOpen(it) }) continue
            if (!seen.add(key)) continue
            val c = m.route.contribution(quest)
            if (c > 0) counters[key] = (counters[key] ?: 0) + runs * c
        }
        cleared[quest.id] = (cleared[quest.id] ?: 0) + runs
        settle(missions)
    }

    companion object {
        private val doneStates = setOf(4, 5)

        fun from(progress: EventProgress?, missions: EventMissions, clock: Long): WalkthroughState {
            val state = WalkthroughState(clock)
            if (progress == null) return state
            state.account = true
            state.phases = progress.questPhases
            progress.questClears.forEach { (id, n) -> if (n > 0) state.cleared[id] = n }
            progress.conditionProgress.forEach { (id, n) -> if (n > 0) state.counters[id] = n }
            for (m in missions.missions) {
                val rem = EventMissionRoute.remaining(m, progress)
                if (state.counted(m) &&
                    m.detailId == null
                ) {
                    state.counters[state.counterKey(m)] = maxOf(0, m.route.target - rem)
                }
                if (progress.missionStates[m.id] in doneStates || rem == 0) state.done += m.id
            }
            state.settle(missions.missions)
            return state
        }
    }
}
