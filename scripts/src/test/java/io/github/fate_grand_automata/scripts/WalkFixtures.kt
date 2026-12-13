package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.event.CommonRelease
import io.github.fate_grand_automata.scripts.event.CommonReleaseRow
import io.github.fate_grand_automata.scripts.event.EventEnemies
import io.github.fate_grand_automata.scripts.event.EventMissions
import io.github.fate_grand_automata.scripts.event.EventProgress
import io.github.fate_grand_automata.scripts.event.EventQuestParser
import io.github.fate_grand_automata.scripts.event.EventWar
import io.github.fate_grand_automata.scripts.event.OneTimeQuest
import io.github.fate_grand_automata.scripts.event.Sim
import io.github.fate_grand_automata.scripts.event.StoryEnemies
import io.github.fate_grand_automata.scripts.event.StoryQuest
import io.github.fate_grand_automata.scripts.event.WalkthroughInput
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.event.WalkthroughState
import io.github.fate_grand_automata.scripts.event.WalkthroughStep
import io.github.fate_grand_automata.scripts.weekly.FieldAi
import io.github.fate_grand_automata.scripts.weekly.FieldEnd
import io.github.fate_grand_automata.scripts.weekly.RouteQuest

internal object WalkFixtures {
    fun text(name: String) = checkNotNull(WalkFixtures::class.java.getResource("/event/walk/$name")).readText()

    fun textOrNull(name: String) = WalkFixtures::class.java.getResource("/event/walk/$name")?.readText()

    fun fieldAi(id: Int): FieldEnd = textOrNull("ai/field-$id.json")?.let { FieldAi.parse(it) } ?: FieldEnd.Missing

    val war9169 by lazy { EventQuestParser.parseWar(text("war-9169-kr.json")) }
    val war9192 by lazy { EventQuestParser.parseWar(text("war-9192-kr.json")) }

    fun story(war: EventWar, dropAll: Boolean = false): List<StoryQuest> = war.oneTime.map { story(it, dropAll) }

    fun story(q: OneTimeQuest, drop: Boolean = false): StoryQuest {
        val base = RouteQuest(q.id, q.warId, 0, "", q.spot, q.name, q.consume, "event", "close")
        val phases = q.battlePhases.map { textOrNull("quest-jp-${q.id}-$it.json") }
        if (drop || phases.any { it == null }) return StoryQuest(q, null)
        return StoryQuest(q, StoryEnemies.merge(base, phases.map { it!! }, ::fieldAi))
    }

    fun free(war: EventWar): List<RouteQuest> = war.free.map {
        EventEnemies.attach(it.quest, textOrNull("quest-jp-${it.quest.id}-${it.quest.repeatPhase}.json"), ::fieldAi)
    }

    fun input(war: EventWar, missions: EventMissions, start: Long, dropStory: Boolean = false) = WalkthroughInput(
        missions,
        war,
        free(war),
        story(war, dropStory),
        start,
        war.free.maxOf { it.closedAt },
    )

    val input80476 by lazy { input(war9169, EventFixtures.kr80476, EventFixtures.START_80476) }
    val commonReleases80476: Map<Int, List<CommonReleaseRow>> by lazy {
        (94097711..94097721).associateWith { checkNotNull(CommonRelease.parse(text("common-release-kr-$it.json"))) }
    }

    val input80476Common by lazy { input80476.copy(commonReleases = commonReleases80476) }

    val input80534 by lazy { input(war9192, EventFixtures.kr80534, EventFixtures.START_80534) }

    fun openFree(input: WalkthroughInput, progress: EventProgress?, now: Long): List<RouteQuest> =
        Sim(input, WalkthroughMode.TopFirst, WalkthroughState.from(progress, input.missions, now)) { true }.openFree()

    fun fresh(input: WalkthroughInput) = WalkthroughState.from(null, input.missions, input.eventStart)

    fun describe(steps: List<WalkthroughStep>): String = steps.mapIndexed { i, s ->
        "${i + 1}. " + when (s) {
            is WalkthroughStep.StoryClear -> "story " + s.quests.joinToString(",") { it.id.toString() } + " " + s.notes

            is WalkthroughStep.FirstClears -> "first " + s.quests.joinToString(",") { it.id.toString() }

            is WalkthroughStep.FreeRuns -> "runs " + s.items.joinToString(",") { "${it.quest.id}x${it.count}" } +
                " for " +
                s.targets.joinToString(",") { it.id.toString() } +
                " " +
                s.notes

            is WalkthroughStep.Opens -> "opens ${s.at}"

            is WalkthroughStep.AfterStory ->
                "after " +
                    s.items.joinToString(",") { "${it.quest.id}(${it.quest.recommendLv})x${it.count}" } +
                    " extra " +
                    s.extraQuests.joinToString(",") { it.id.toString() } +
                    " " +
                    s.notes

            is WalkthroughStep.Ex -> "ex ${s.farm?.id} ${s.highDifficulty.map { it.id }} ${s.highDifficultyMissions}"

            is WalkthroughStep.Stopped -> "stopped ${s.reason}"
        }
    }.joinToString("\n")
}
