package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.EventFixtures.DAY
import io.github.fate_grand_automata.scripts.EventFixtures.START_80476
import io.github.fate_grand_automata.scripts.EventFixtures.START_80534
import io.github.fate_grand_automata.scripts.EventFixtures.text
import io.github.fate_grand_automata.scripts.event.EventEnemies
import io.github.fate_grand_automata.scripts.event.EventMissionParser
import io.github.fate_grand_automata.scripts.event.EventMissionRoute
import io.github.fate_grand_automata.scripts.event.EventProgress
import io.github.fate_grand_automata.scripts.event.EventQuestParser
import io.github.fate_grand_automata.scripts.event.EventQuests
import io.github.fate_grand_automata.scripts.event.MissionGates
import io.github.fate_grand_automata.scripts.event.NoPhaseQuest
import io.github.fate_grand_automata.scripts.event.PartyNote
import io.github.fate_grand_automata.scripts.event.PartyNoteKind
import io.github.fate_grand_automata.scripts.event.QuestRelease
import io.github.fate_grand_automata.scripts.weekly.MissionKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EventMissionParserTest {
    private fun event(conds: String, id: Int = 1) =
        """{"id":80476,"name":"e","missions":[{"id":$id,"name":"m","dispNo":1,"startedAt":10,"endedAt":20,"closedAt":30,"conds":[$conds]}]}"""

    private fun clearDetail(detail: String, num: Int = 3) =
        """{"id":9,"missionProgressType":"clear","condType":"missionConditionDetail","targetIds":[7],"targetNum":$num,"details":[$detail]}"""

    private fun detail(
        type: Int,
        link: String = "missionStart",
        logic: Int = 1,
        add: String = "[]",
        events: String = "[80476]",
        ids: String = "[2001]",
    ) =
        """{"id":7,"missionCondType":$type,"logicType":$logic,"targetIds":$ids,"addTargetIds":$add,"targetQuestIndividualities":[{"id":55}],"conditionLinkType":"$link","targetEventIds":$events}"""

    private fun single(conds: String) = EventMissionParser.parse(event(conds)).missions.single()

    @Test fun `80476 KR classification is pinned per kind manual reason and party note`() {
        val e = EventFixtures.kr80476
        assertEquals(100, e.missions.size)
        assertEquals(0, e.randomCount)
        assertFalse(e.usedJp)
        assertEquals(
            mapOf(
                MissionKind.QuestClear to 22,
                MissionKind.EnemyTraitAny to 40,
                MissionKind.EnemyTraitAll to 19,
                MissionKind.ServantClass to 1,
                MissionKind.Unsupported to 18,
            ),
            e.missions.groupingBy { it.route.kind }.eachCount(),
        )
        assertEquals(
            mapOf("loot" to 9, "svtLimit" to 2, "svtFriendship" to 1, "mission count" to 6),
            e.missions.mapNotNull { it.manualReason }.groupingBy { it }.eachCount(),
        )
        val noted = e.missions.filter { it.partyNote != null }
        assertEquals(3, noted.size)
        assertTrue(noted.all { it.partyNote?.kind == PartyNoteKind.Servant && it.partyNote?.ids?.isNotEmpty() == true })
        assertTrue(
            noted.all { it.route.kind == MissionKind.QuestClear && it.route.ids.isEmpty() && it.detailId != null },
        )
        assertEquals(13, e.missions.count { it.manualReason == null && it.detailId == null })
        assertEquals(
            6,
            e.missions.count { it.route.kind == MissionKind.QuestClear && it.detailId != null && it.partyNote == null },
        )
        assertEquals(0, e.missions.count { it.meta })
    }

    @Test fun `80476 KR gates are read by condition type`() {
        val e = EventFixtures.kr80476
        assertEquals(74, e.missions.count { it.gates.openAt != null })
        assertEquals(48, e.missions.count { it.gates.missionIds.isNotEmpty() })
        assertEquals(51, e.missions.count { it.gates.questIds.isNotEmpty() })
        assertTrue(e.missions.all { it.gates.unknown.isEmpty() })
        val m = e.missions.first { it.id == 80476003 }
        assertEquals(1770951600L, m.gates.openAt)
        assertEquals(setOf(80476012), m.gates.missionIds)
        assertEquals(setOf(94097605), m.route.ids)
        assertEquals(1, m.route.target)
    }

    @Test fun `80476 mission times are kept and detail ids are shared between missions with different targets`() {
        val e = EventFixtures.kr80476
        val first = e.missions.first()
        assertEquals(80476001, first.id)
        assertEquals(START_80476, first.startedAt)
        assertEquals(1772722799L, first.endedAt)
        assertEquals(1773327599L, first.closedAt)
        val byDetail = e.missions.filter { it.detailId != null }.groupBy { it.detailId }
        assertTrue(byDetail.size < e.missions.count { it.detailId != null })
        assertTrue(byDetail.values.any { group -> group.map { it.route.target }.toSet().size > 1 })
    }

    @Test fun `80534 random missions are counted and not returned and multi detail missions are manual`() {
        val e = EventFixtures.kr80534
        assertEquals(195, e.randomCount)
        assertEquals(100, e.missions.size)
        assertEquals(11, e.missions.count { it.manualReason == "multiple details" })
        assertEquals(6, e.missions.count { it.meta })
        assertTrue(e.missions.filter { it.meta }.all { it.manualReason == null })
    }

    @Test fun `80534 achieve gates are prerequisites and random start conds are not gates`() {
        val e = EventFixtures.kr80534
        val m = e.missions.first { it.id == 80534202 }
        assertEquals(setOf(80534216), m.gates.missionIds)
        assertEquals(1793934000L, m.gates.openAt)
        assertEquals(76, e.missions.count { it.gates.missionIds.isNotEmpty() })
        assertEquals(listOf("questGroupClear"), e.missions.flatMap { it.gates.unknown })
    }

    @Test fun `KR without missions falls back to JP and says so`() {
        val kr = """{"id":80476,"name":"kr name","missions":[]}"""
        val e = EventMissionParser.parse(kr, EventFixtures.jp80476)
        assertTrue(e.usedJp)
        assertEquals(100, e.missions.size)
        assertEquals(1717750800L, e.missions.first().startedAt)
        assertEquals("kr name", e.name)
    }

    @Test fun `KR with missions never uses JP conditions`() {
        val e = EventMissionParser.parse(text("event-80476-kr.json"), EventFixtures.jp80476)
        assertFalse(e.usedJp)
        assertEquals(START_80476, e.missions.first().startedAt)
    }

    @Test fun `KR without missions and without JP gives an empty event`() {
        val e = EventMissionParser.parse("""{"id":80639,"name":"n","missions":[]}""")
        assertTrue(e.missions.isEmpty())
        assertFalse(e.usedJp)
        val none =
            EventMissionParser.parse("""{"id":80639,"name":"n","missions":[]}""", """{"id":80639,"missions":[]}""")
        assertFalse(none.usedJp)
    }

    @Test fun `detail form must be logic 1 without additional ids and a start link of this event`() {
        val ok = single(clearDetail(detail(2)))
        assertEquals(MissionKind.EnemyTraitAny, ok.route.kind)
        assertNull(ok.manualReason)
        assertEquals(7, ok.detailId)
        assertEquals(setOf(55), ok.route.questTraits)
        assertEquals(setOf(2001), ok.route.ids)
        assertEquals(3, ok.route.target)
        assertNull(single(clearDetail(detail(2, link = "masterMissionStart", events = "[]"))).manualReason)
        assertNull(single(clearDetail(detail(2, events = "[]"))).manualReason)
        assertEquals("detail form", single(clearDetail(detail(2, link = "other"))).manualReason)
        assertEquals("detail form", single(clearDetail(detail(2, logic = 2))).manualReason)
        assertEquals("detail form", single(clearDetail(detail(2, add = "[1]"))).manualReason)
        assertEquals("detail form", single(clearDetail(detail(2, events = "[999]"))).manualReason)
        assertEquals("detail form", single(clearDetail(detail(2, events = "[80476,999]"))).manualReason)
    }

    @Test fun `detail condition types map to kinds party notes and manual reasons`() {
        assertEquals(MissionKind.EnemyId, single(clearDetail(detail(1))).route.kind)
        assertEquals(MissionKind.EnemyTraitAll, single(clearDetail(detail(13))).route.kind)
        assertEquals(MissionKind.EnemyClass, single(clearDetail(detail(14))).route.kind)
        assertEquals(MissionKind.ServantClass, single(clearDetail(detail(15))).route.kind)
        val ten = single(clearDetail(detail(10, ids = "[94097602]")))
        assertEquals(MissionKind.QuestClear, ten.route.kind)
        assertEquals(setOf(94097602), ten.route.ids)
        val servant = single(clearDetail(detail(22, ids = "[100100,100200]")))
        assertEquals(MissionKind.QuestClear, servant.route.kind)
        assertTrue(servant.route.ids.isEmpty())
        assertEquals(PartyNote(PartyNoteKind.Servant, setOf(100100, 100200)), servant.partyNote)
        val cls = single(clearDetail(detail(18, ids = "[1,2]")))
        assertTrue(cls.route.ids.isEmpty())
        assertEquals(PartyNote(PartyNoteKind.Class, setOf(1, 2)), cls.partyNote)
        assertEquals("loot", single(clearDetail(detail(12))).manualReason)
        assertEquals("loot", single(clearDetail(detail(8))).manualReason)
        assertEquals("type 77", single(clearDetail(detail(77))).manualReason)
        assertEquals(MissionKind.Unsupported, single(clearDetail(detail(12))).route.kind)
    }

    @Test fun `clear cond shapes decide manual reasons meta and quest clear`() {
        fun cond(type: String, ids: String = "[5]", num: Int = 2, details: String = "", progress: String = "clear") =
            """{"id":9,"missionProgressType":"$progress","condType":"$type","targetIds":$ids,"targetNum":$num,"details":[$details]}"""
        val plain = single(cond("questClear"))
        assertEquals(MissionKind.QuestClear, plain.route.kind)
        assertEquals(setOf(5), plain.route.ids)
        assertEquals(2, plain.route.target)
        assertNull(plain.detailId)
        assertEquals(MissionKind.QuestClear, single(cond("questClearPhase")).route.kind)
        assertEquals("mission count", single(cond("eventMissionAchieve")).manualReason)
        assertEquals("svtLimit", single(cond("svtLimit")).manualReason)
        val meta = single(cond("eventMissionClear"))
        assertTrue(meta.meta)
        assertNull(meta.manualReason)
        assertEquals("clear conds", single(cond("questClear") + "," + cond("questClear")).manualReason)
        assertEquals("clear conds", single(cond("questClear", progress = "start")).manualReason)
        assertEquals(
            "multiple details",
            single(clearDetail(detail(2) + "," + detail(2))).manualReason,
        )
    }

    @Test fun `random missions are recognised by cond type or by detail link and only counted`() {
        val byCond =
            """{"id":9,"missionProgressType":"start","condType":"startRandomMission","targetIds":[1],"targetNum":1,"details":[]}"""
        val clear =
            """{"id":9,"missionProgressType":"clear","condType":"questClear","targetIds":[5],"targetNum":1,"details":[]}"""
        val e1 = EventMissionParser.parse(event("$byCond,$clear"))
        assertEquals(1, e1.randomCount)
        assertTrue(e1.missions.isEmpty())
        val e2 = EventMissionParser.parse(event(clearDetail(detail(2, link = "randomMissionStart"))))
        assertEquals(1, e2.randomCount)
        assertTrue(e2.missions.isEmpty())
    }

    @Test fun `gate conds are read by cond type`() {
        fun gate(type: String, ids: String, num: Long) =
            """{"id":8,"missionProgressType":"openCondition","condType":"$type","targetIds":$ids,"targetNum":$num,"details":[]}"""
        val clear =
            """{"id":9,"missionProgressType":"clear","condType":"questClear","targetIds":[5],"targetNum":1,"details":[]}"""
        val m = single(
            listOf(
                gate("date", "[]", 1770951600),
                gate("eventMissionAchieve", "[3,4]", 1),
                gate("questClear", "[10]", 1),
                gate("questClearPhase", "[11]", 1),
                gate("questGroupClear", "[12]", 1),
                clear,
            ).joinToString(","),
        )
        assertEquals(
            MissionGates(1770951600L, setOf(3, 4), setOf(10, 11), listOf("questGroupClear")),
            m.gates,
        )
    }

    @Test fun `quest selection of war 9169 and 9192 when all are open`() {
        val q69 = EventFixtures.quests9169(START_80476 + 10 * DAY)
        assertEquals(15, q69.candidates.size)
        assertTrue(q69.candidates.all { it.quest.type == "event" && it.quest.ap >= 30 && it.quest.repeatPhase == 1 })
        assertEquals(94097701, q69.candidates.first().quest.id)
        assertEquals(916943, q69.candidates.first().quest.spotId)
        assertEquals(
            listOf(QuestRelease("date", 0, 0), QuestRelease("commonRelease", 94097711, 0)),
            q69.candidates.first().releases,
        )
        val q92 = EventFixtures.quests9192(START_80534 + 10 * DAY)
        assertEquals(17, q92.candidates.size)
        assertTrue(q92.candidates.all { it.quest.ap >= 30 })
        assertTrue(q92.noPhases.isEmpty())
    }

    @Test fun `at the event start only quests opened at the start pass the date check`() {
        assertEquals(4, EventFixtures.quests9169(START_80476).candidates.size)
        assertTrue(EventFixtures.quests9169(START_80476).candidates.all { it.openedAt == START_80476 })
        assertEquals(6, EventFixtures.quests9192(START_80534).candidates.size)
        assertTrue(EventFixtures.quests9192(START_80534).candidates.all { it.openedAt == START_80534 })
        assertTrue(EventFixtures.quests9169(START_80476 - 1).candidates.isEmpty())
        assertTrue(EventFixtures.quests9169(Long.MAX_VALUE - 1).candidates.isEmpty())
    }

    @Test fun `quest filters need repeatLast ap cost loopmark and phases`() {
        fun q(id: Int, extra: String) =
            """{"id":$id,"name":"q$id","consumeType":"ap","consume":40,"afterClear":"repeatLast","openedAt":0,"closedAt":100,"phases":[1,3],"flags":["displayLoopmark"],"releaseConditions":[]$extra}"""
        val good = q(1, "")
        val noLoop = good.replace("displayLoopmark", "other").replace("\"id\":1,", "\"id\":2,")
        val noAp = good.replace("\"ap\"", "\"free\"").replace("\"id\":1,", "\"id\":3,")
        val zero = good.replace("\"consume\":40", "\"consume\":0").replace("\"id\":1,", "\"id\":4,")
        val once = good.replace("repeatLast", "closed").replace("\"id\":1,", "\"id\":5,")
        val noPhases = good.replace("[1,3]", "[]").replace("\"id\":1,", "\"id\":6,")
        val json =
            """{"id":9,"priority":2,"longName":"war","spots":[{"id":50,"name":"spot","x":1.5,"y":2.5,"mapId":7,"quests":[$good,$noLoop,$noAp,$zero,$once,$noPhases]}]}"""
        val r = EventQuestParser.parse(json, 50)
        assertEquals(listOf(1), r.candidates.map { it.quest.id })
        assertEquals(listOf(NoPhaseQuest(6, "q1")), r.noPhases)
        val c = r.candidates.single().quest
        assertEquals(3, c.repeatPhase)
        assertEquals(50, c.spotId)
        assertEquals(9, c.warId)
        assertEquals("event", c.type)
        assertEquals(40, c.ap)
        assertTrue(EventQuestParser.parse(json, 100).candidates.isEmpty())
    }

    @Test fun `enemy data is missing for null text mismatching json and a KR file without enemies`() {
        val quests = EventFixtures.quests9169(START_80476 + 10 * DAY).candidates.map { it.quest }
        val q = quests.first { it.id == 94097701 }
        assertTrue(EventEnemies.attach(q, text("quest-jp-94097701-1.json")).enemyDataAvailable)
        assertTrue(EventEnemies.attach(q, text("quest-jp-94097701-1.json")).enemies.isNotEmpty())
        assertFalse(EventEnemies.attach(q, null).enemyDataAvailable)
        assertFalse(EventEnemies.attach(q, text("quest-kr-94143904-1.json")).enemyDataAvailable)
        assertFalse(EventEnemies.attach(q, "not json").enemyDataAvailable)
        val q92 =
            EventFixtures.quests9192(START_80534 + 10 * DAY).candidates.map { it.quest }.first { it.id == 94143904 }
        assertFalse(EventEnemies.attach(q92, text("quest-kr-94143904-1.json")).enemyDataAvailable)
        assertTrue(EventEnemies.attach(q92, text("quest-jp-94143904-1.json")).enemyDataAvailable)
    }

    @Test fun `manual detail missions keep their detail id`() {
        assertEquals(7, single(clearDetail(detail(12))).detailId)
        assertEquals(7, single(clearDetail(detail(8))).detailId)
        assertEquals(7, single(clearDetail(detail(77))).detailId)
        assertEquals("loot", single(clearDetail(detail(12))).manualReason)
    }

    @Test fun `a quest whose only non date release is questClearPhase is gated by that quest`() {
        val json =
            """{"id":9,"priority":2,"longName":"war","spots":[{"id":50,"name":"spot","quests":[{"id":1,"name":"q1","consumeType":"ap","consume":40,"afterClear":"repeatLast","openedAt":0,"closedAt":100,"phases":[1],"flags":["displayLoopmark"],"releaseConditions":[{"type":"date","targetId":0,"value":5},{"type":"questClearPhase","targetId":77,"value":1}]}]}]}"""
        val q = EventQuestParser.parse(json, 50).candidates.single()
        assertEquals(listOf(QuestRelease("date", 0, 5), QuestRelease("questClearPhase", 77, 1)), q.releases)
        val locked = EventMissionRoute.plan(
            EventFixtures.missionsOf(emptyList()),
            EventQuests(listOf(q), emptyList()),
            emptyMap(),
            EventProgress(),
            50,
        )
        assertEquals(listOf("quest 77 not cleared"), locked.lockedQuests.single().reasons)
        val open = EventMissionRoute.plan(
            EventFixtures.missionsOf(emptyList()),
            EventQuests(listOf(q), emptyList()),
            emptyMap(),
            EventProgress(questClears = mapOf(77 to 1)),
            50,
        )
        assertTrue(open.lockedQuests.isEmpty())
    }
}
