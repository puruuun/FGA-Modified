package io.github.fate_grand_automata.scripts.event

import io.github.fate_grand_automata.scripts.weekly.AtlasWeekly
import io.github.fate_grand_automata.scripts.weekly.FieldEnd
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.NativeEventRouteSearch
import io.github.fate_grand_automata.scripts.weekly.RouteItem
import io.github.fate_grand_automata.scripts.weekly.RouteQuest

data class StoryQuest(val quest: OneTimeQuest, val enemies: RouteQuest?)

data class WalkthroughInput(
    val missions: EventMissions,
    val war: EventWar,
    val free: List<RouteQuest>,
    val story: List<StoryQuest>,
    val eventStart: Long,
    val eventEnd: Long,
    val commonReleases: Map<Int, List<CommonReleaseRow>> = emptyMap(),
)

sealed interface StepNote {
    data class Party(val note: PartyNote) : StepNote
    data class TrainingOpens(val missions: List<EventMission>) : StepNote
    data class CheckYourself(val mission: EventMission) : StepNote
    data class CheckCondition(val type: String) : StepNote
    data object ScriptedBattle : StepNote
}

sealed interface WalkthroughStep {
    data class StoryClear(val quests: List<OneTimeQuest>, val notes: List<StepNote>) : WalkthroughStep
    data class FirstClears(val quests: List<RouteQuest>) : WalkthroughStep
    data class FreeRuns(
        val items: List<RouteItem>,
        val targets: List<EventMission>,
        val notes: List<StepNote>,
        val firstClearIds: Set<Int> = emptySet(),
    ) : WalkthroughStep
    data class Opens(val at: Long) : WalkthroughStep
    data class AfterStory(
        val items: List<RouteItem>,
        val extraQuests: List<OneTimeQuest>,
        val notes: List<StepNote>,
        val firstClearIds: Set<Int> = emptySet(),
    ) : WalkthroughStep
    data class Ex(
        val farm: RouteQuest?,
        val highDifficulty: List<RouteQuest>,
        val highDifficultyMissions: List<Int>,
        val raidCount: Int = 0,
    ) : WalkthroughStep
    data class Stopped(
        val reason: String,
        val beforeQuest: OneTimeQuest? = null,
        val missions: List<EventMission> = emptyList(),
    ) : WalkthroughStep
}

data class WalkthroughCurrent(
    val untilNextStory: List<WalkthroughStep>,
    val remaining: List<RouteItem>,
    val ex: WalkthroughStep.Ex?,
    val unverified: List<RouteQuest> = emptyList(),
    val remainingFirstClearIds: Set<Int> = emptySet(),
)

enum class StepStatus { Passed, Now, Ahead }

object StoryEnemies {
    fun merge(base: RouteQuest, phaseJsons: List<String>, fieldAi: ((Int) -> FieldEnd)? = null): RouteQuest? {
        val phases = try {
            phaseJsons.map { AtlasWeekly.phase(base, it, checkConsume = false, fieldAi = fieldAi) }
        } catch (e: Exception) {
            return null
        }
        val enemies = phases.flatMap { it.enemies }
        return base.copy(
            ap = 0,
            traits = phases.map {
                it.traits
            }.reduceOrNull { a, b -> a intersect b } ?: emptySet(),
            enemies = enemies,
            enemyDataAvailable = phases.any { it.enemyDataAvailable },
            cappedWaves = phases.flatMap { it.cappedWaves },
            scriptedBattle = phases.any {
                it.scriptedBattle
            },
            unknownBattleEnds = phases.flatMap { it.unknownBattleEnds }.toSet(),
        )
    }
}

internal class Sim(
    val input: WalkthroughInput,
    val mode: WalkthroughMode,
    var st: WalkthroughState,
    private val search: NativeEventRouteSearch? = null,
    val emit: (WalkthroughStep) -> Boolean,
) {

    val ml = input.missions.missions
    val missionById = ml.associateBy { it.id }
    val oneTime = input.war.oneTime
    val oneTimeById = oneTime.associateBy { it.id }
    val storyById = input.story.associateBy { it.quest.id }
    val chain = StoryChain.mainChain(oneTime, input.missions)
    val post = StoryChain.postStory(oneTime, input.missions)
    val chainOrder = oneTime.filter { it.id in chain }
    val freeEvent = input.war.free.associateBy { it.quest.id }
    val trainingSeen = mutableSetOf<Int>()
    val pending = mutableListOf<StepNote>()
    val steps = mutableListOf<WalkthroughStep>()
    var stopped = false
    var emitted = 0
    var storyDone = false

    init {
        st.tracked = (
            oneTime.map { it.id } + input.war.free.map { it.quest.id } +
                input.war.highDifficulty.map { it.quest.id } + input.free.map { it.id }
            ).toSet()
    }

    fun put(step: WalkthroughStep): Boolean {
        val ok = emit(step)
        if (!ok) {
            stopped = true
            return false
        }
        emitted++
        val last = steps.lastOrNull()
        if (step is WalkthroughStep.StoryClear && last is WalkthroughStep.StoryClear) {
            steps[steps.lastIndex] =
                WalkthroughStep.StoryClear(last.quests + step.quests, (last.notes + step.notes).distinct())
        } else {
            steps += step
        }
        return true
    }

    fun relRow(row: CommonReleaseRow): Rel = when (row.type) {
        "questClear", "questClearPhase" -> rel(QuestRelease(row.type, row.condId, row.condNum))

        "questNotClear" -> rel(QuestRelease(row.type, row.condId, row.condNum)).let {
            if (it == Rel.Unknown) Rel.Met else it
        }

        "notQuestClearPhase" -> if (st.clearedPhase(row.condId) < row.condNum) Rel.Met else Rel.Unmet

        else -> Rel.Unknown
    }

    fun rel(r: QuestRelease): Rel = when (r.type) {
        "commonRelease" -> input.commonReleases[r.targetId]?.let { CommonRelease.evaluate(it, ::relRow) } ?: Rel.Unknown

        "date", "none" -> Rel.Met

        "questNotClear" -> when {
            (st.cleared[r.targetId] ?: 0) > 0 -> Rel.Unmet
            st.clearKnown(r.targetId) -> Rel.Met
            else -> Rel.Unknown
        }

        "questClear", "questClearPhase" -> if (st.questCleared(r.targetId)) Rel.Met else Rel.Unmet

        "eventMissionAchieve" -> when {
            r.targetId in st.done -> Rel.Met
            r.targetId in missionById -> Rel.Unmet
            else -> Rel.Unknown
        }

        else -> Rel.Unknown
    }

    fun unknownTypes(releases: List<QuestRelease>) =
        releases.filter { it.type != "questNotClear" && rel(it) == Rel.Unknown }.map { it.type }.distinct()

    fun storyRoute(q: OneTimeQuest): RouteQuest = storyById[q.id]?.enemies
        ?: RouteQuest(q.id, q.warId, 0, "", q.spot, q.name, 0, "event", "close", enemyDataAvailable = false)

    fun isFreeOpen(q: RouteQuest): Boolean {
        val e = freeEvent[q.id] ?: return true
        return e.openedAt <= st.clock && st.clock < e.closedAt && e.releases.none { rel(it) == Rel.Unmet }
    }

    fun hasUnknownRelease(q: RouteQuest) = freeEvent[q.id]?.releases.orEmpty().any { rel(it) == Rel.Unknown }

    fun openFree() = input.free.filter { isFreeOpen(it) }

    fun runs(targets: List<EventMission>) =
        WalkthroughRuns.runs(mode, targets, st, openFree(), missions = ml, search = search)

    fun clearStory(onlyLeaves: Boolean = false, withPost: Boolean = false): Pair<List<OneTimeQuest>, List<StepNote>> {
        val cleared = mutableListOf<OneTimeQuest>()
        val notes = mutableListOf<StepNote>()
        var any = true
        while (any) {
            any = false
            for (q in oneTime) {
                if ((st.cleared[q.id] ?: 0) > 0 || q.openedAt > st.clock) continue
                if (onlyLeaves && q.id in chain) continue
                if (q.id in post && !withPost) continue
                if (q.releases.any { rel(it) == Rel.Unmet }) continue
                unknownTypes(q.releases).forEach { t ->
                    if (notes.none { it is StepNote.CheckCondition && it.type == t }) {
                        notes +=
                            StepNote.CheckCondition(t)
                    }
                }
                st.apply(storyRoute(q), 1, ml)
                cleared += q
                any = true
            }
        }
        return cleared to notes
    }

    fun training(): List<StepNote> {
        val opened = ml.filter {
            it.manualReason in setOf("svtLimit", "svtFriendship") && it.id !in trainingSeen &&
                it.id !in st.done && st.isOpen(it)
        }
        trainingSeen += opened.map { it.id }
        return if (opened.isEmpty()) emptyList() else listOf(StepNote.TrainingOpens(opened))
    }

    fun flush(): List<StepNote> {
        val out = pending.toList()
        pending.clear()
        return out
    }

    fun scriptNotes(routes: List<RouteQuest>): List<StepNote> {
        val notes = mutableListOf<StepNote>()
        if (routes.any { it.scriptedBattle }) notes += StepNote.ScriptedBattle
        routes.flatMap { it.unknownBattleEnds }.distinct().forEach { notes += StepNote.CheckCondition("battleEnd:$it") }
        return notes
    }

    fun partyNotes(targets: List<EventMission>) =
        targets.mapNotNull { it.partyNote }.distinct().map { StepNote.Party(it) }

    fun storyStep(onlyLeaves: Boolean = false): Boolean {
        val backup = st.copy()
        val (cleared, notes) = clearStory(onlyLeaves)
        if (cleared.isEmpty()) return true
        val step = WalkthroughStep.StoryClear(
            cleared,
            notes + scriptNotes(cleared.map { storyRoute(it) }) + flush() + training(),
        )
        if (!put(step)) {
            st = backup
            return false
        }
        return true
    }

    fun firstClears(): Boolean {
        val fresh = openFree().filter { (st.cleared[it.id] ?: 0) == 0 }.sortedWith(QuestEfficiency.order)
        if (fresh.isEmpty()) return true
        fresh.forEach { st.apply(it, 1, ml) }
        return put(WalkthroughStep.FirstClears(fresh))
    }

    class Needs(val missions: MutableSet<EventMission> = linkedSetOf(), val dates: MutableList<Long> = mutableListOf())

    private fun visitQuest(q: OneTimeQuest, n: Needs, seenQ: MutableSet<Int>, seenM: MutableSet<Int>) {
        if (!seenQ.add(q.id)) return
        if (q.openedAt > st.clock) n.dates += q.openedAt
        for (r in q.releases) {
            when (r.type) {
                "questClear", "questClearPhase" ->
                    if (!st.questCleared(r.targetId)) oneTimeById[r.targetId]?.let { visitQuest(it, n, seenQ, seenM) }

                "eventMissionAchieve" ->
                    if (r.targetId !in st.done) missionById[r.targetId]?.let { visitMission(it, n, seenQ, seenM) }
            }
        }
    }

    private fun visitMission(m: EventMission, n: Needs, seenQ: MutableSet<Int>, seenM: MutableSet<Int>) {
        if (!seenM.add(m.id)) return
        n.missions += m
        m.gates.openAt?.takeIf { it > st.clock }?.let { n.dates += it }
        m.gates.missionIds.filter {
            it !in st.done
        }.forEach { id -> missionById[id]?.let { visitMission(it, n, seenQ, seenM) } }
        m.gates.questIds.filter {
            !st.questCleared(it)
        }.forEach { id -> oneTimeById[id]?.let { visitQuest(it, n, seenQ, seenM) } }
        if (st.counted(m) && m.route.kind == MissionKind.QuestClear) {
            m.route.ids.filter {
                !st.questCleared(it)
            }.forEach { id -> oneTimeById[id]?.let { visitQuest(it, n, seenQ, seenM) } }
        }
    }

    fun needs(next: OneTimeQuest): Needs {
        val n = Needs()
        visitQuest(next, n, mutableSetOf(), mutableSetOf())
        return n
    }

    fun nextDate(needs: Needs?): Long? {
        val dates = mutableListOf<Long>()
        needs?.let { dates += it.dates }
        if (needs != null && needs.missions.any { it.meta && it.id !in st.done }) {
            ml.forEach { m -> m.gates.openAt?.takeIf { it > st.clock }?.let { dates += it } }
        }
        input.war.free.forEach { if (it.openedAt > st.clock) dates += it.openedAt }
        return dates.filter { it > st.clock && it <= input.eventEnd }.minOrNull()
    }

    fun advance(to: Long): Boolean {
        st.clock = to
        st.settle(ml)
        return put(WalkthroughStep.Opens(to))
    }

    fun stop(reason: String, beforeQuest: OneTimeQuest? = null, missions: List<EventMission> = emptyList()): Boolean {
        put(WalkthroughStep.Stopped(reason, beforeQuest, missions))
        stopped = true
        return false
    }

    fun settleStory(): Boolean {
        var guard = 0
        do {
            val before = emitted
            if (!storyStep()) return false
            if (!firstClears()) return false
        } while (emitted != before && guard++ < 1000)
        return true
    }

    fun storyPhase(): Boolean {
        var guard = 0
        while (guard++ < 5000) {
            if (!settleStory()) return false
            val next = chainOrder.firstOrNull { (st.cleared[it.id] ?: 0) == 0 }
            if (next == null) {
                storyDone = true
                return true
            }
            val needs = needs(next)
            val manual = needs.missions.firstOrNull {
                !st.counted(it) && !it.meta && it.id !in st.done && st.isOpen(it)
            }
            if (manual != null) {
                st.done += manual.id
                st.settle(ml)
                pending += StepNote.CheckYourself(manual)
                continue
            }
            val gating = needs.missions.filter { st.counted(it) && it.id !in st.done && st.remaining(it) > 0 }
            val metaNeed = needs.missions.filter { it.meta && it.id !in st.done }
                .maxOfOrNull { m -> m.route.target - st.done.count { id -> missionById[id]?.meta == false } } ?: 0
            val extra = if (metaNeed > gating.size) {
                val open = openFree()
                ml.filter {
                    st.counted(it) && it.id !in st.done && st.isOpen(it) && st.remaining(it) > 0 && it !in gating &&
                        open.any { q -> it.route.contribution(q) > 0 }
                }.sortedBy { st.remaining(it) }.take(metaNeed - gating.size)
            } else {
                emptyList()
            }
            val targets = gating + extra
            if (targets.isNotEmpty()) {
                val res = runs(targets)
                if (res.items.isNotEmpty()) {
                    st = res.after
                    val notes =
                        partyNotes(targets) + unknownFreeNotes(res.items) + scriptNotes(res.items.map { it.quest }) +
                            flush() +
                            training()
                    if (!put(WalkthroughStep.FreeRuns(res.items, targets, notes))) return false
                    continue
                }
            }
            val date = nextDate(needs)
            if (date != null) {
                if (!advance(date)) return false
                continue
            }
            val open = needs.missions.filter { it.id !in st.done }
            val names = open.joinToString(",") { it.id.toString() }
            return stop("blocked before ${next.id} by missions [$names]", next, open)
        }
        return stop("step limit")
    }

    fun unknownFreeNotes(items: List<RouteItem>): List<StepNote> = items.flatMap {
        unknownTypes(freeEvent[it.quest.id]?.releases.orEmpty())
    }.distinct().map { StepNote.CheckCondition(it) }

    fun afterStory(): Boolean {
        val latest = (
            ml.mapNotNull { it.gates.openAt } + input.war.free.map { it.openedAt } +
                oneTime.map { it.openedAt }
            )
            .filter { it <= input.eventEnd }.maxOrNull()
        if (latest != null && latest > st.clock && !advance(latest)) return false
        if (!settleStory()) return false
        val merged = LinkedHashMap<Int, RouteItem>()
        val extra = mutableListOf<OneTimeQuest>()
        val allTargets = linkedSetOf<EventMission>()
        var guard = 0
        while (guard++ < 1000) {
            val before = clearStory(onlyLeaves = true, withPost = true)
            extra += before.first
            val targets = ml.filter { st.counted(it) && it.id !in st.done && st.isOpen(it) && st.remaining(it) > 0 }
            val res = runs(targets)
            if (res.items.isEmpty()) {
                if (before.first.isEmpty()) break
                continue
            }
            st = res.after
            allTargets += targets
            res.items.forEach {
                val old = merged[it.quest.id]
                merged[it.quest.id] = RouteItem(it.quest, (old?.count ?: 0) + it.count)
            }
        }
        val items = merged.values.sortedWith(compareBy(QuestEfficiency.order) { it.quest })
        val notes =
            partyNotes(allTargets.toList()) + unknownFreeNotes(items) + scriptNotes(items.map { it.quest }) + flush() +
                training()
        if (!put(WalkthroughStep.AfterStory(items, extra, notes))) return false
        val farm = openFree().sortedWith(QuestEfficiency.order).firstOrNull()
        val high = input.war.highDifficulty
        val missions = high.flatMap { h -> h.releases.filter { it.type == "eventMissionAchieve" }.map { it.targetId } }
        return put(WalkthroughStep.Ex(farm, high.map { it.quest }, missions.distinct(), input.war.raids.size))
    }

    fun run() {
        if (!storyPhase()) return
        afterStory()
    }
}

object Walkthrough {
    private val doneStates = setOf(4, 5)

    fun foldFirstClears(steps: List<WalkthroughStep>): List<WalkthroughStep> {
        val out = steps.toMutableList()
        for (i in out.indices) {
            val first = out[i] as? WalkthroughStep.FirstClears ?: continue
            var j = i + 1
            while (j < out.size && (out[j] is WalkthroughStep.Opens || out[j] is WalkthroughStep.FirstClears)) j++
            val target = out.getOrNull(j) ?: continue
            val items = when (target) {
                is WalkthroughStep.FreeRuns -> target.items
                is WalkthroughStep.AfterStory -> target.items
                else -> continue
            }
            val ids = items.map { it.quest.id }.toSet()
            val folded = first.quests.filter { it.id in ids }
            if (folded.isEmpty()) continue
            val foldedIds = folded.map { it.id }.toSet()
            val bumped = items.map { if (it.quest.id in foldedIds) RouteItem(it.quest, it.count + 1) else it }
            out[j] = when (target) {
                is WalkthroughStep.FreeRuns -> target.copy(
                    items = bumped,
                    firstClearIds =
                    target.firstClearIds + foldedIds,
                )

                is WalkthroughStep.AfterStory -> target.copy(
                    items = bumped,
                    firstClearIds =
                    target.firstClearIds + foldedIds,
                )

                else -> target
            }
            out[i] = first.copy(quests = first.quests.filter { it.id !in foldedIds })
        }
        return out.filterNot { it is WalkthroughStep.FirstClears && it.quests.isEmpty() }
    }

    fun rawChart(
        input: WalkthroughInput,
        mode: WalkthroughMode,
        from: WalkthroughState,
        search: NativeEventRouteSearch? = null,
    ): List<WalkthroughStep> {
        val sim = Sim(input, mode, from.copy(), search) { true }
        sim.run()
        return sim.steps
    }

    fun chart(
        input: WalkthroughInput,
        mode: WalkthroughMode,
        from: WalkthroughState,
        search: NativeEventRouteSearch? = null,
    ): List<WalkthroughStep> = foldFirstClears(rawChart(input, mode, from, search))

    fun current(
        input: WalkthroughInput,
        mode: WalkthroughMode,
        progress: EventProgress?,
        now: Long,
        search: NativeEventRouteSearch? = null,
    ): WalkthroughCurrent {
        val chain = StoryChain.mainChain(input.war.oneTime, input.missions)
        var blocked = false
        val sim = Sim(input, mode, WalkthroughState.from(progress, input.missions, now), search) { step ->
            when {
                step is WalkthroughStep.StoryClear && blocked && step.quests.any { it.id in chain } -> false

                else -> {
                    if (step is WalkthroughStep.FreeRuns || step is WalkthroughStep.Opens) blocked = true
                    true
                }
            }
        }
        sim.run()
        val steps = foldFirstClears(sim.steps)
        val last = steps.lastOrNull()
        if (last is WalkthroughStep.Ex) {
            val until = steps.dropLast(1)
            val after = until.filterIsInstance<WalkthroughStep.AfterStory>().lastOrNull()
            return WalkthroughCurrent(
                until,
                after?.items.orEmpty(),
                last,
                unverified(sim, progress, until, after?.items.orEmpty()),
                after?.firstClearIds.orEmpty(),
            )
        }
        sim.st.clock = now
        val targets = sim.ml.filter {
            sim.st.counted(it) && it.id !in sim.st.done && sim.st.isOpen(it) &&
                sim.st.remaining(it) > 0
        }
        val remaining = sim.runs(targets).items
        return WalkthroughCurrent(steps, remaining, null, unverified(sim, progress, steps, remaining))
    }

    private fun unverified(
        sim: Sim,
        progress: EventProgress?,
        steps: List<WalkthroughStep>,
        items: List<RouteItem>,
    ): List<RouteQuest> {
        if (progress == null) return emptyList()
        val used = linkedSetOf<Int>()
        steps.forEach { s ->
            when (s) {
                is WalkthroughStep.FirstClears -> s.quests.forEach { used += it.id }
                is WalkthroughStep.FreeRuns -> s.items.forEach { used += it.quest.id }
                is WalkthroughStep.AfterStory -> s.items.forEach { used += it.quest.id }
                else -> Unit
            }
        }
        items.forEach { used += it.quest.id }
        return sim.input.free.filter {
            it.id in used && sim.hasUnknownRelease(it) &&
                (progress.questClears[it.id] ?: 0) < 1
        }
    }

    private fun missionDone(m: EventMission, progress: EventProgress) =
        progress.missionStates[m.id] in doneStates || EventMissionRoute.remaining(m, progress) == 0

    fun mark(chart: List<WalkthroughStep>, progress: EventProgress?, missions: EventMissions): List<StepStatus> {
        if (progress == null) return chart.mapIndexed { i, _ -> if (i == 0) StepStatus.Now else StepStatus.Ahead }
        fun cleared(id: Int) = (progress.questClears[id] ?: 0) >= 1
        val raw = BooleanArray(chart.size)
        for (i in chart.indices.reversed()) {
            raw[i] = when (val s = chart[i]) {
                is WalkthroughStep.StoryClear -> s.quests.all { cleared(it.id) }

                is WalkthroughStep.FirstClears -> s.quests.all { cleared(it.id) }

                is WalkthroughStep.FreeRuns -> {
                    val next = (i + 1 until chart.size).firstOrNull { chart[it] is WalkthroughStep.StoryClear }
                    s.firstClearIds.all { cleared(it) } &&
                        ((next != null && raw[next]) || s.targets.all { missionDone(it, progress) })
                }

                is WalkthroughStep.Opens -> i + 1 < chart.size && raw[i + 1]

                is WalkthroughStep.AfterStory -> s.firstClearIds.all { cleared(it) } && missions.missions.filter { m ->
                    m.manualReason == null && m.route.kind != MissionKind.Unsupported && !m.meta
                }.all { missionDone(it, progress) }

                is WalkthroughStep.Ex -> false

                is WalkthroughStep.Stopped -> false
            }
        }
        for (i in chart.indices) {
            val s = chart[i] as? WalkthroughStep.Ex ?: continue
            raw[i] = i > 0 && chart[i - 1] is WalkthroughStep.AfterStory && raw[i - 1] &&
                s.highDifficulty.all { cleared(it.id) }
        }
        val firstOpen = raw.indexOfFirst { !it }
        return chart.indices.map { i ->
            when {
                firstOpen == -1 || i < firstOpen -> StepStatus.Passed
                i == firstOpen -> StepStatus.Now
                else -> StepStatus.Ahead
            }
        }
    }
}
