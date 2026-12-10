package io.github.fate_grand_automata.scripts.event

import io.github.fate_grand_automata.scripts.weekly.MissionKind

object StoryChain {
    fun prerequisites(q: OneTimeQuest, ids: Set<Int>, missions: Map<Int, EventMission>): Set<Int> {
        val out = mutableSetOf<Int>()
        for (r in q.releases) when (r.type) {
            "questClear", "questClearPhase" -> if (r.targetId in ids) out += r.targetId
            "eventMissionAchieve" -> {
                val m = missions[r.targetId]
                if (m != null && m.manualReason == null && m.route.kind == MissionKind.QuestClear) {
                    out += m.route.ids.filter { it in ids }
                }
            }
        }
        out -= q.id
        return out
    }

    fun mainChain(oneTime: List<OneTimeQuest>, missions: EventMissions): Set<Int> {
        val ids = oneTime.map { it.id }.toSet()
        val byId = missions.missions.associateBy { it.id }
        return oneTime.flatMap { prerequisites(it, ids, byId) }.toSet()
    }
}
