package io.github.fate_grand_automata.scripts.event

data class PastEventRow(
    val eventId: Int,
    val name: String,
    val startedAt: Long,
    val endedAt: Long,
    val joinedAt: Long,
    val kinds: List<EventKind>?,
)

enum class MissionState { Received, Achieved, Incomplete }

data class PastMission(val id: Int, val name: String, val dispNo: Int, val state: MissionState, val updatedAt: Long?)

data class PastMissions(val completed: Int, val total: Int, val noRecords: Boolean, val rows: List<PastMission>)

data class PastRaid(val total: Long, val byDay: List<Pair<Long, Long>>)

data class PastQuest(val questId: Int, val name: String, val spot: String, val clears: Int, val free: Boolean)

data class PastQuests(val free: List<PastQuest>, val others: List<PastQuest>)

data class PastEventDetail(
    val eventId: Int,
    val name: String,
    val kinds: List<EventKind>,
    val missions: PastMissions?,
    val points: List<PointGroupProgress>?,
    val raid: PastRaid?,
    val quests: PastQuests,
)

object PastEvents {
    fun list(
        events: List<BasicEvent>,
        account: EventAccountData,
        now: Long,
        cachedKinds: (Int) -> List<EventKind>?,
    ): List<PastEventRow> {
        val joined = LinkedHashMap<Int, Long>()
        for (entry in account.events) {
            val known = joined[entry.eventId]
            if (known == null || entry.createdAt < known) joined[entry.eventId] = entry.createdAt
        }
        val byId = events.associateBy { it.id }
        return joined.mapNotNull { (id, createdAt) ->
            val event = byId[id] ?: return@mapNotNull null
            if (event.endedAt > now || event.warIds.isEmpty()) return@mapNotNull null
            PastEventRow(id, event.name, event.startedAt, event.endedAt, createdAt, cachedKinds(id))
        }.sortedWith(compareByDescending<PastEventRow> { it.endedAt }.thenByDescending { it.eventId })
    }

    fun missions(detail: EventDetail, account: EventAccountData): PastMissions? {
        val own = detail.missions.filter { it.id / 1000 == detail.id }
        if (own.isEmpty()) return null
        val records = account.missions.filter { it.missionId / 1000 == detail.id }.associateBy { it.missionId }
        val rows = own.sortedWith(compareBy<DetailMission> { it.dispNo }.thenBy { it.id }).map { m ->
            val record = records[m.id]
            when (record?.progressType) {
                5 -> PastMission(m.id, m.name, m.dispNo, MissionState.Received, record.updatedAt)
                4 -> PastMission(m.id, m.name, m.dispNo, MissionState.Achieved, record.updatedAt)
                else -> PastMission(m.id, m.name, m.dispNo, MissionState.Incomplete, null)
            }
        }
        return PastMissions(rows.count { it.state != MissionState.Incomplete }, rows.size, records.isEmpty(), rows)
    }

    fun raid(eventId: Int, account: EventAccountData): PastRaid? {
        val rows = account.raids.filter { it.eventId == eventId }
        if (rows.isEmpty()) return null
        val byDay = rows.groupBy { it.day }.map { (day, list) -> day to list.sumOf { it.damage } }.sortedBy { it.first }
        return PastRaid(byDay.sumOf { it.second }, byDay)
    }

    fun quests(wars: List<EventWar>, account: EventAccountData): PastQuests {
        fun clears(id: Int) = account.questClears[id] ?: 0
        val free = wars.flatMap { it.free }.distinctBy { it.quest.id }.map {
            PastQuest(it.quest.id, it.quest.name, it.quest.spot, clears(it.quest.id), true)
        }.sortedWith(compareByDescending<PastQuest> { it.clears }.thenBy { it.questId })
        val freeIds = free.map { it.questId }.toSet()
        val others = (
            wars.flatMap { w -> w.oneTime.map { PastQuest(it.id, it.name, it.spot, clears(it.id), false) } } +
                wars.flatMap { w ->
                    w.highDifficulty.map {
                        PastQuest(it.quest.id, it.quest.name, it.quest.spot, clears(it.quest.id), false)
                    }
                }
            ).distinctBy { it.questId }.filter { it.questId !in freeIds && it.clears > 0 }
            .sortedWith(compareByDescending<PastQuest> { it.clears }.thenBy { it.questId })
        return PastQuests(free, others)
    }

    fun detail(detail: EventDetail, wars: List<EventWar>, account: EventAccountData): PastEventDetail = PastEventDetail(
        detail.id,
        detail.name,
        detail.kinds,
        missions(detail, account),
        if (detail.rewards.isEmpty()) null else EventInfo.points(detail, account),
        raid(detail.id, account),
        quests(wars, account),
    )
}
