package io.github.fate_grand_automata.scripts.event

import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.RouteQuest

class WalkthroughState(
    var clock: Long,
    val cleared: MutableMap<Int, Int> = mutableMapOf(),
    val progress: MutableMap<Int, Int> = mutableMapOf(),
    val done: MutableSet<Int> = mutableSetOf(),
    var tracked: Set<Int>? = null
) {
    fun copy() = WalkthroughState(clock, cleared.toMutableMap(), progress.toMutableMap(), done.toMutableSet(), tracked)

    fun counted(m: EventMission) = m.manualReason == null && m.route.kind != MissionKind.Unsupported && !m.meta

    fun questCleared(id: Int) = (cleared[id] ?: 0) >= 1 || (tracked != null && id !in tracked!!)

    fun isOpen(m: EventMission): Boolean =
        (m.gates.openAt ?: Long.MIN_VALUE) <= clock && clock < m.endedAt &&
            m.gates.missionIds.all { it in done } && m.gates.questIds.all { questCleared(it) }

    fun remaining(m: EventMission) = maxOf(0, m.route.target - (progress[m.id] ?: 0))

    fun settle(missions: List<EventMission>) {
        do {
            var changed = false
            for (m in missions) {
                if (m.id in done || !isOpen(m)) continue
                val finished = if (m.meta) {
                    done.count { id -> missions.none { it.id == id && it.meta } } >= m.route.target
                } else counted(m) && remaining(m) <= 0
                if (finished) {
                    done += m.id
                    changed = true
                }
            }
        } while (changed)
    }

    fun apply(quest: RouteQuest, runs: Int, missions: List<EventMission>) {
        if (runs <= 0) return
        var left = runs
        settle(missions)
        while (left > 0) {
            val active = missions.filter { counted(it) && it.id !in done && isOpen(it) }
                .mapNotNull { m -> m.route.contribution(quest).takeIf { it > 0 }?.let { m to it } }
            if (active.isEmpty()) break
            val step = minOf(left, active.minOf { (m, c) -> maxOf(1, (remaining(m) + c - 1) / c) })
            for ((m, c) in active) progress[m.id] = (progress[m.id] ?: 0) + step * c
            left -= step
            settle(missions)
        }
        cleared[quest.id] = (cleared[quest.id] ?: 0) + runs
        settle(missions)
    }

    companion object {
        private val doneStates = setOf(4, 5)

        fun from(progress: EventProgress?, missions: EventMissions, clock: Long): WalkthroughState {
            val state = WalkthroughState(clock)
            if (progress == null) return state
            progress.questClears.forEach { (id, n) -> if (n > 0) state.cleared[id] = n }
            for (m in missions.missions) {
                val rem = EventMissionRoute.remaining(m, progress)
                if (state.counted(m)) state.progress[m.id] = maxOf(0, m.route.target - rem)
                if (progress.missionStates[m.id] in doneStates || rem == 0) state.done += m.id
            }
            state.settle(missions.missions)
            return state
        }
    }
}
