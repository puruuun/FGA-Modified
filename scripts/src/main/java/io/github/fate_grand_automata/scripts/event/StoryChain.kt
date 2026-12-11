package io.github.fate_grand_automata.scripts.event

import io.github.fate_grand_automata.scripts.weekly.MissionKind

object StoryChain {
    fun prerequisites(q: OneTimeQuest, ids: Set<Int>, missions: Map<Int, EventMission>): Set<Int> {
        val out = mutableSetOf<Int>()
        for (r in q.releases) {
            when (r.type) {
                "questClear", "questClearPhase" -> if (r.targetId in ids) out += r.targetId

                "eventMissionAchieve" -> {
                    val m = missions[r.targetId]
                    if (m != null && m.manualReason == null && m.route.kind == MissionKind.QuestClear) {
                        out += m.route.ids.filter { it in ids }
                    }
                }
            }
        }
        out -= q.id
        return out
    }

    fun mainChain(oneTime: List<OneTimeQuest>, missions: EventMissions): Set<Int> {
        val ids = oneTime.map { it.id }.toSet()
        val byId = missions.missions.associateBy { it.id }
        val chain = oneTime.flatMap { prerequisites(it, ids, byId) }.toSet()
        val children = oneTime.flatMap { q ->
            q.releases.filter { it.type == "questClear" || it.type == "questClearPhase" }
                .map { it.targetId }.filter { it in ids && it != q.id }.distinct().map { it to q.id }
        }.groupBy({ it.first }, { it.second })
        val tails = children.filter { (parent, kids) -> parent in chain && kids.size == 1 }.values.map { it.single() }
        return chain + tails
    }
}
