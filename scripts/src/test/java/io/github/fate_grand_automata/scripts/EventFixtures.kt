package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.event.EventMission
import io.github.fate_grand_automata.scripts.event.EventMissionParser
import io.github.fate_grand_automata.scripts.event.EventMissions
import io.github.fate_grand_automata.scripts.event.EventQuest
import io.github.fate_grand_automata.scripts.event.EventQuestParser
import io.github.fate_grand_automata.scripts.event.EventQuests
import io.github.fate_grand_automata.scripts.event.MissionGates
import io.github.fate_grand_automata.scripts.event.QuestRelease
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import io.github.fate_grand_automata.scripts.weekly.RouteQuest

internal object EventFixtures {
    const val START_80476 = 1770865200L
    const val START_80534 = 1793847600L
    const val DAY = 86400L

    fun text(name: String) = checkNotNull(EventFixtures::class.java.getResource("/event/$name")).readText()

    val kr80476 by lazy { EventMissionParser.parse(text("event-80476-kr.json")) }
    val jp80476 by lazy { text("event-80476-jp.json") }
    val kr80534 by lazy { EventMissionParser.parse(text("event-80534-kr.json")) }

    fun quests9169(now: Long) = EventQuestParser.parse(text("war-9169-kr.json"), now)
    fun quests9192(now: Long) = EventQuestParser.parse(text("war-9192-kr.json"), now)

    val enemyTexts9169: Map<Int, String?> = (94097701..94097715).associateWith { text("quest-jp-$it-1.json") }

    fun mission(
        id: Int,
        target: Int = 1,
        kind: MissionKind = MissionKind.QuestClear,
        ids: Set<Int> = emptySet(),
        gates: MissionGates = MissionGates(),
        endedAt: Long = Long.MAX_VALUE,
        detailId: Int? = null,
        manualReason: String? = null,
    ) = EventMission(
        id, "m$id", id, 0, endedAt, endedAt,
        io.github.fate_grand_automata.scripts.weekly.RouteMission(id, "m$id", target, kind, ids),
        detailId, gates, null, manualReason,
    )

    fun quest(id: Int, ap: Int, spot: Int, releases: List<QuestRelease> = emptyList()) = EventQuest(
        RouteQuest(id, 1, 1, "c", "s", "q$id", ap, "event", "repeatLast", enemyDataAvailable = false, spotId = spot),
        0,
        Long.MAX_VALUE,
        releases,
    )

    fun missionsOf(list: List<EventMission>) = EventMissions(1, "e", list, 0, false)
    fun questsOf(list: List<EventQuest>) = EventQuests(list, emptyList())
}
