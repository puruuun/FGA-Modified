package io.github.fate_grand_automata.scripts.event

import io.github.fate_grand_automata.scripts.weekly.FieldEnd
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.NativeEventRouteSearch
import io.github.fate_grand_automata.scripts.weekly.RouteItem
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import io.github.fate_grand_automata.scripts.weekly.WeeklyRouteSolver

data class EventProgress(
    val missionStates: Map<Int, Int> = emptyMap(),
    val conditionProgress: Map<Int, Int> = emptyMap(),
    val questClears: Map<Int, Int> = emptyMap(),
    val questPhases: Map<Int, Int> = emptyMap(),
)

sealed interface WaitReason {
    data class Date(val openAt: Long) : WaitReason
    data class Missions(val ids: Set<Int>) : WaitReason
    data class Quests(val ids: Set<Int>) : WaitReason
    data class Gate(val type: String) : WaitReason
}

data class ManualMission(val mission: EventMission, val reason: String)

data class WaitingMission(val mission: EventMission, val reasons: List<WaitReason>)

data class LockedQuest(val quest: EventQuest, val reasons: List<String>)

data class EventRoutePlan(
    val items: List<RouteItem>,
    val totalAp: Long,
    val manual: List<ManualMission>,
    val waiting: List<WaitingMission>,
    val closed: List<EventMission>,
    val meta: List<EventMission>,
    val lockedQuests: List<LockedQuest>,
    val noEnemyData: List<RouteQuest>,
    val noPhases: List<NoPhaseQuest>,
    val remaining: Map<Int, Int>,
    val randomCount: Int,
    val doneCount: Int,
    val totalCount: Int,
    val usedJp: Boolean,
    val noAccountState: Boolean,
    val solverError: String?,
    val routed: List<EventMission> = emptyList(),
    val done: List<EventMission> = emptyList(),
)

object EventMissionRoute {
    const val MAX_TARGET = 1000
    private val doneStates = setOf(4, 5)

    fun remaining(m: EventMission, progress: EventProgress?): Int {
        val target = m.route.target
        if (progress == null) return target
        val got = when {
            m.detailId != null -> progress.conditionProgress[m.detailId] ?: 0

            m.manualReason == null && m.route.kind == MissionKind.QuestClear ->
                m.route.ids.sumOf { progress.questClears[it] ?: 0 }

            else -> 0
        }
        return maxOf(0, target - got)
    }

    private fun waitReasons(m: EventMission, progress: EventProgress?, doneIds: Set<Int>, now: Long): List<WaitReason> {
        val reasons = mutableListOf<WaitReason>()
        val openAt = m.gates.openAt
        if (openAt != null && openAt > now) reasons += WaitReason.Date(openAt)
        if (progress == null) return reasons
        val missions = m.gates.missionIds - doneIds
        if (missions.isNotEmpty()) reasons += WaitReason.Missions(missions)
        val quests = m.gates.questIds.filter { (progress.questClears[it] ?: 0) < 1 }.toSet()
        if (quests.isNotEmpty()) reasons += WaitReason.Quests(quests)
        m.gates.unknown.forEach { reasons += WaitReason.Gate(it) }
        return reasons
    }

    private fun lockReasons(q: EventQuest, progress: EventProgress?, doneIds: Set<Int>): List<String> {
        if (progress == null || (progress.questClears[q.quest.id] ?: 0) >= 1) return emptyList()
        val reasons = mutableListOf<String>()
        for (r in q.releases) {
            when (r.type) {
                "date" -> Unit

                "questClear", "questClearPhase" ->
                    if ((progress.questClears[r.targetId] ?: 0) < 1) reasons += "quest ${r.targetId} not cleared"

                "eventMissionAchieve" ->
                    if (r.targetId !in doneIds) reasons += "mission ${r.targetId} not achieved"

                else -> if ("story progress needed" !in reasons) reasons += "story progress needed"
            }
        }
        return reasons
    }

    fun plan(
        missions: EventMissions,
        quests: EventQuests,
        enemyTexts: Map<Int, String?>,
        progress: EventProgress?,
        now: Long,
        maxNodes: Int = 200_000,
        search: NativeEventRouteSearch? = null,
        fieldAi: ((Int) -> FieldEnd)? = null,
    ): EventRoutePlan {
        val remaining = missions.missions.associate { it.id to remaining(it, progress) }
        val stateDone = progress?.missionStates.orEmpty().filterValues { it in doneStates }.keys
        val done = missions.missions.filter { m ->
            progress?.missionStates?.get(m.id) in doneStates || (progress != null && remaining.getValue(m.id) == 0)
        }.map { it.id }.toSet()
        val doneIds = done + stateDone

        val closed = mutableListOf<EventMission>()
        val meta = mutableListOf<EventMission>()
        val waiting = mutableListOf<WaitingMission>()
        val manual = mutableListOf<ManualMission>()
        val routable = mutableListOf<EventMission>()
        for (m in missions.missions) {
            if (m.id in done) continue
            if (m.endedAt <= now) {
                closed += m
                continue
            }
            if (m.meta) {
                meta += m
                continue
            }
            val reasons = waitReasons(m, progress, doneIds, now)
            when {
                reasons.isNotEmpty() -> waiting += WaitingMission(m, reasons)
                m.manualReason != null -> manual += ManualMission(m, m.manualReason)
                remaining.getValue(m.id) > MAX_TARGET -> manual += ManualMission(m, "target over $MAX_TARGET")
                else -> routable += m
            }
        }

        val locked = mutableListOf<LockedQuest>()
        val open = mutableListOf<EventQuest>()
        for (q in quests.candidates) {
            val reasons = lockReasons(q, progress, doneIds)
            if (reasons.isEmpty()) open += q else locked += LockedQuest(q, reasons)
        }
        val openQuests = open.map { it.quest.let { q -> EventEnemies.attach(q, enemyTexts[q.id], fieldAi) } }
        val noEnemy = openQuests.filterNot { it.enemyDataAvailable }

        var items = emptyList<RouteItem>()
        var solverError: String? = null
        val byId = routable.associateBy { it.id }
        try {
            val plan = WeeklyRouteSolver.solve(
                routable.map { it.route.copy(target = remaining.getValue(it.id)) },
                openQuests,
                excludedWars = emptySet(),
                maxNodes = maxNodes,
                allowEvent = true,
                search = search,
            )
            items = plan.items.sortedWith(compareBy({ it.quest.spotId }, { it.quest.id }))
            plan.manual.forEach { manual += ManualMission(byId.getValue(it.id), "no open quest counts for it") }
        } catch (e: IllegalArgumentException) {
            solverError = e.message ?: e.toString()
        } catch (e: IllegalStateException) {
            solverError = e.message ?: e.toString()
        }

        return EventRoutePlan(
            items, items.sumOf { it.quest.ap.toLong() * it.count }, manual, waiting, closed, meta, locked, noEnemy,
            quests.noPhases, remaining, missions.randomCount, done.size, missions.missions.size,
            missions.usedJp, progress == null, solverError, routable,
            missions.missions.filter { it.id in done },
        )
    }
}
