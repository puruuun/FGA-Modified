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

    private class Parts(val chain: Set<Int>, val tails: Set<Int>, val post: Set<Int>)

    private fun parts(oneTime: List<OneTimeQuest>, missions: EventMissions): Parts {
        val ids = oneTime.map { it.id }.toSet()
        val byQuest = oneTime.associateBy { it.id }
        val byId = missions.missions.associateBy { it.id }
        val chain = oneTime.flatMap { prerequisites(it, ids, byId) }.toSet()
        val children = oneTime.flatMap { q ->
            q.releases.filter { it.type == "questClear" || it.type == "questClearPhase" }
                .map { it.targetId }.filter { it in ids && it != q.id }.distinct().map { it to q.id }
        }.groupBy({ it.first }, { it.second })
        val tails = children.filter { (parent, kids) ->
            parent in chain && kids.size == 1
        }.values.map { it.single() }.toSet()
        val referenced = missions.missions.flatMap { m ->
            m.gates.questIds + if (m.route.kind == MissionKind.QuestClear) m.route.ids else emptyList()
        }.toSet()
        val post = tails.filter { t ->
            val q = byQuest.getValue(t)
            val parents = oneTime.filter { p -> p.id != t && children[p.id]?.contains(t) == true }
            t !in chain && t !in referenced && !q.ending && parents.isNotEmpty() && parents.all { it.ending }
        }.toSet()
        return Parts(chain, tails, post)
    }

    fun mainChain(oneTime: List<OneTimeQuest>, missions: EventMissions): Set<Int> {
        val p = parts(oneTime, missions)
        return p.chain + (p.tails - p.post)
    }

    fun postStory(oneTime: List<OneTimeQuest>, missions: EventMissions): Set<Int> = parts(oneTime, missions).post
}
