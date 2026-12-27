package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.event.StepNote
import io.github.fate_grand_automata.scripts.event.StepStatus
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.scripts.event.WalkthroughRuns
import io.github.fate_grand_automata.scripts.event.WalkthroughStep
import io.github.fate_grand_automata.scripts.weekly.NativeEventRouteSearch
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EventMissionLoaderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val start69 = 1770865200L
    private val start80534 = 1793847600L
    private val day = 86400L
    private val now69 = start69 + 10 * day
    private val now34 = start80534 + 10 * day
    private val storyPhases9169 = 42

    private fun text(name: String) = File("../scripts/src/test/resources/event/$name").readText()

    private val walkDir = File("../scripts/src/test/resources/event/walk")

    private fun walkBodies(prefix: String): Map<String, String> =
        walkDir.listFiles().orEmpty().filter { it.name.startsWith("quest-jp-$prefix") }.associate {
            val parts = it.name.removeSuffix(".json").removePrefix("quest-jp-").split("-")
            "nice/JP/quest/${parts[0]}/${parts[1]}" to it.readText()
        }

    private fun aiBodies(): Map<String, String> = File(walkDir, "ai").listFiles().orEmpty().associate {
        "nice/JP/ai/field/" + it.name.removeSuffix(".json").removePrefix("field-") to it.readText()
    }

    private fun commonBodies(): Map<String, String> =
        walkDir.listFiles().orEmpty().filter { it.name.startsWith("common-release-kr-") }.associate {
            "nice/KR/common-release/" + it.name.removeSuffix(".json").removePrefix("common-release-kr-") to
                it.readText()
        }

    private fun commonNoteCount(e: EventMissionEvent) = e.walkthrough!!.chart!!.sumOf { step ->
        val notes = when (step) {
            is WalkthroughStep.StoryClear -> step.notes
            is WalkthroughStep.FreeRuns -> step.notes
            is WalkthroughStep.AfterStory -> step.notes
            else -> emptyList()
        }
        notes.count { it == StepNote.CheckCondition("commonRelease") }
    }

    private fun entry(id: Int, started: Long, ended: Long, wars: String = "[9169]") =
        """{"id":$id,"name":"e$id","startedAt":$started,"endedAt":$ended,"warIds":$wars}"""

    private fun list(vararg entries: String) = "[" + entries.joinToString(",") + "]"

    private class FakeSource(val bodies: MutableMap<String, String> = mutableMapOf()) : EventMissionSource {
        val requests = java.util.Collections.synchronizedList(mutableListOf<String>())
        val failing = mutableSetOf<String>()
        var onRead: (() -> Unit)? = null
        override fun open(path: String): InputStream? {
            requests += path
            if (path in failing) throw IOException("network")
            val body = bodies[path] ?: return null
            val bytes = body.toByteArray()
            val inner = bytes.inputStream()
            return object : InputStream() {
                override fun read() = inner.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    onRead?.invoke()
                    return inner.read(b, off, minOf(len, 1024))
                }
            }
        }
        fun count(prefix: String) = requests.count { it.startsWith(prefix) }
    }

    private class Env(val dir: File, val source: FakeSource, var clock: Long, var allow: Boolean = true) {
        val store = EventMissionStore(dir, source, { allow }) { clock }
        val loader = EventMissionLoader(store) { allow }
    }

    private fun env(clockSeconds: Long, source: FakeSource = FakeSource()) =
        Env(tmp.newFolder(), source, clockSeconds * 1000)

    private fun source69(kr: String = text("event-80476-kr.json")): FakeSource {
        val s = FakeSource()
        s.bodies["export/KR/basic_event.json"] = list(entry(80476, start69, start69 + 30 * day))
        s.bodies["nice/KR/event/80476"] = kr
        s.bodies["nice/KR/war/9169"] = text("walk/war-9169-kr.json")
        s.bodies["nice/JP/event/80476"] = text("event-80476-jp.json")
        s.bodies["nice/JP/war/9169"] = text("walk/war-9169-jp.json")
        s.bodies += walkBodies("9409")
        s.bodies += aiBodies()
        s.bodies += commonBodies()
        return s
    }

    private fun load(
        e: Env,
        now: Long,
        recalc: Boolean = false,
        raw: EventMissionRawTables? = null,
        server: String = "KR",
        mode: WalkthroughMode = WalkthroughMode.TopFirst,
    ) = runBlocking { e.loader.load(server, raw, mode, recalc, now) }

    private fun cacheFile(e: Env, path: String) = File(e.dir, EventMissionStore.fileName(path))

    @Test
    fun cachedFirstThenDownload() {
        val e = env(now69, source69())
        val first = load(e, now69)
        val event = first.events.single()
        assertNotNull(event.plan)
        assertTrue(event.plan.items.isNotEmpty())
        assertEquals(1, e.source.count("export/KR/basic_event.json"))
        assertEquals(15 + storyPhases9169, e.source.count("nice/JP/quest/"))
        e.source.requests.clear()
        val second = load(e, now69)
        assertTrue(e.source.requests.isEmpty())
        assertEquals(event.plan.totalAp, second.events.single().plan!!.totalAp)
        assertFalse(second.cacheOnly)
    }

    @Test
    fun commonReleaseFilesAreDownloadedOnceWithTheEvent() {
        val e = env(now69, source69())
        val first = load(e, now69)
        assertEquals(11, e.source.count("nice/KR/common-release/"))
        assertEquals(0, e.source.count("nice/JP/common-release/"))
        (94097711..94097721).forEach { assertTrue(cacheFile(e, "nice/KR/common-release/$it").exists()) }
        assertEquals(0, commonNoteCount(first.events.single()))
        e.source.requests.clear()
        load(e, now69)
        assertTrue(e.source.requests.isEmpty())
    }

    @Test
    fun noCommonReleaseFileIsFetchedWhileAScriptRuns() {
        val e = env(now69, source69())
        load(e, now69)
        (94097711..94097721).forEach { cacheFile(e, "nice/KR/common-release/$it").delete() }
        e.source.requests.clear()
        e.allow = false
        load(e, now69)
        assertTrue(e.source.requests.isEmpty())
    }

    @Test
    fun aMissingKrCommonReleaseFileFallsBackToJp() {
        val source = source69()
        source.bodies.remove("nice/KR/common-release/94097720")
        source.bodies["nice/JP/common-release/94097720"] = text("walk/common-release-kr-94097720.json")
        val e = env(now69, source)
        val loaded = load(e, now69)
        assertEquals(1, e.source.count("nice/JP/common-release/"))
        assertTrue(cacheFile(e, "nice/JP/common-release/94097720").exists())
        assertFalse(cacheFile(e, "nice/KR/common-release/94097720").exists())
        assertEquals(0, commonNoteCount(loaded.events.single()))
    }

    @Test
    fun aCommonReleaseFileThatCannotBeFoundKeepsTheMark() {
        val source = source69()
        source.bodies.remove("nice/KR/common-release/94097720")
        val e = env(now69, source)
        assertTrue(commonNoteCount(load(e, now69).events.single()) > 0)
    }

    @Test
    fun noDownloadWhileAScriptRuns() {
        val e = env(now69, source69())
        e.allow = false
        val empty = load(e, now69)
        assertTrue(e.source.requests.isEmpty())
        assertEquals(EventMissionIssue.ListMissing, empty.issue)
        assertTrue(empty.cacheOnly)
        e.allow = true
        load(e, now69)
        e.source.requests.clear()
        e.allow = false
        e.clock += 1000
        val cached = load(e, now69, recalc = true)
        assertTrue(e.source.requests.isEmpty())
        assertTrue(cached.cacheOnly)
        assertTrue(cached.events.single().plan!!.items.isNotEmpty())
    }

    @Test
    fun scriptStartingMidDownloadStopsAndLeavesNoTempFile() {
        val e = env(now69, source69())
        e.source.onRead = { e.allow = false }
        val r = load(e, now69)
        assertTrue(r.cacheOnly)
        assertEquals(EventMissionIssue.ListMissing, r.issue)
        assertFalse(cacheFile(e, "export/KR/basic_event.json").exists())
        assertTrue(e.dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun eventListIsRefetchedAfterSixHoursOnly() {
        val e = env(now69, source69())
        load(e, now69)
        e.source.requests.clear()
        e.clock += 5 * 3600 * 1000
        load(e, now69)
        assertEquals(0, e.source.count("export/"))
        e.clock += 2 * 3600 * 1000
        load(e, now69)
        assertEquals(1, e.source.count("export/"))
        assertEquals(0, e.source.count("nice/"))
    }

    @Test
    fun eventListModifiedInTheFutureCountsAsOld() {
        val e = env(now69, source69())
        load(e, now69)
        e.source.requests.clear()
        cacheFile(e, "export/KR/basic_event.json").setLastModified(e.clock + 3600 * 1000)
        load(e, now69)
        assertEquals(1, e.source.count("export/"))
    }

    @Test
    fun corruptCacheFileIsFetchedAgain() {
        val e = env(now69, source69())
        load(e, now69)
        e.source.requests.clear()
        cacheFile(e, "nice/KR/event/80476").writeText("{broken")
        cacheFile(e, "nice/KR/war/9169").writeText("")
        val r = load(e, now69)
        assertEquals(1, e.source.count("nice/KR/event/"))
        assertEquals(1, e.source.count("nice/KR/war/"))
        assertNotNull(r.events.single().plan)
    }

    @Test
    fun krWithoutMissionsFetchesTheJpEvent() {
        val s = source69("""{"id":80476,"name":"x","missions":[]}""")
        val e = env(now69, s)
        val r = load(e, now69)
        assertEquals(1, e.source.count("nice/JP/event/80476"))
        assertTrue(r.events.single().plan!!.usedJp)
    }

    @Test
    fun krWithMissionsAlsoFetchesTheJpEventAndWar() {
        val e = env(now69, source69())
        val r = load(e, now69)
        assertEquals(1, e.source.count("nice/JP/event/80476"))
        assertEquals(1, e.source.count("nice/JP/war/9169"))
        assertTrue(r.events.single().plan!!.usedJp)
        assertEquals(0, r.events.single().krOnly)
    }

    @Test
    fun `a missing JP war makes the whole KR event use KR data`() {
        val s = source69()
        s.bodies.remove("nice/JP/war/9169")
        val e = env(now69, s)
        val event = load(e, now69).events.single()
        assertFalse(event.plan!!.usedJp)
        assertEquals(0, event.krOnly)
        assertEquals(1, e.source.count("nice/JP/event/80476"))
        assertNotNull(event.walkthrough!!.chart)
    }

    @Test
    fun `field AIs are fetched once and reused`() {
        val e = env(now69, source69())
        load(e, now69)
        val ids = e.source.requests.filter { it.startsWith("nice/JP/quest/") }.mapNotNull { e.source.bodies[it] }
            .flatMap { io.github.fate_grand_automata.scripts.weekly.FieldAi.stageIds(it) }.toSet()
        val fetched = e.source.requests.filter { it.startsWith("nice/JP/ai/field/") }
        assertTrue(ids.isNotEmpty())
        assertEquals(ids.map { "nice/JP/ai/field/$it" }.toSet(), fetched.toSet())
        assertEquals(fetched.size, fetched.toSet().size)
        e.source.requests.clear()
        e.clock += 1000
        load(e, now69, recalc = true)
        assertEquals(0, e.source.count("nice/JP/ai/field/"))
    }

    @Test
    fun `a missing field AI is not requested again within six hours`() {
        val s = source69()
        s.bodies.remove("nice/JP/ai/field/94082736")
        val e = env(now69, s)
        load(e, now69)
        e.clock += 1000
        load(e, now69)
        assertEquals(1, s.requests.count { it == "nice/JP/ai/field/94082736" })
    }

    @Test
    fun `field AIs above the cap are not requested`() {
        val quests = (1..101).joinToString(",") {
            """{"id":${94000000 + it},"name":"s$it","type":"main","priority":$it,"consumeType":"ap","consume":0,"afterClear":"close","openedAt":0,"closedAt":99999999999,"phases":[1],"flags":[],"releaseConditions":[]}"""
        }
        val war = """{"id":9169,"priority":1,"longName":"w","spots":[{"id":1,"name":"s","quests":[$quests]}]}"""
        val s = source69()
        s.bodies.clear()
        s.bodies["export/KR/basic_event.json"] = list(entry(80476, start69, start69 + 30 * day))
        s.bodies["nice/KR/event/80476"] = text("event-80476-kr.json")
        s.bodies["nice/KR/war/9169"] = war
        for (i in 1..101) {
            s.bodies["nice/JP/quest/${94000000 + i}/1"] =
                """{"id":${94000000 + i},"warId":9169,"consume":0,"phase":1,"stages":[{"wave":1,"fieldAis":[{"id":${95000000 + i}}],"enemies":[]}]}"""
        }
        val e = env(now69, s)
        val r = load(e, now69).events.single()
        assertNotNull(r.walkthrough)
        assertEquals(EventMissionLoader.MAX_FIELD_AIS, e.source.count("nice/JP/ai/field/"))
    }

    @Test
    fun krWithoutJpDataUsesTheKrData() {
        val s = source69()
        s.bodies.remove("nice/JP/event/80476")
        s.bodies.remove("nice/JP/war/9169")
        val r = load(env(now69, s), now69)
        assertFalse(r.events.single().plan!!.usedJp)
        assertNotNull(r.events.single().walkthrough!!.chart)
    }

    @Test
    fun `KR quests use JP structure with KR dates`() {
        val s = source69()
        val kr = text("walk/war-9169-kr.json")
        val at = kr.indexOf("{\"id\":94097602,")
        val end = kr.indexOf("\"flags\"", at)
        val broken = kr.substring(0, at) + kr.substring(at, end).replace("\"consume\":0", "\"consume\":77").replace(
            "[1,2,3,4]",
            "[1]",
        ) + kr.substring(end)
        s.bodies["nice/KR/war/9169"] = broken
        val chart = load(env(now69, s), now69).events.single().walkthrough!!.chart!!
        val quest =
            chart.filterIsInstance<WalkthroughStep.StoryClear>().flatMap { it.quests }.first { it.id == 94097602 }
        assertEquals(0, quest.consume)
        assertEquals(listOf(2, 3, 4), quest.battlePhases)
        assertEquals(start69, quest.openedAt)
        assertEquals("제1절 지금은 옛 변옥의 밑바닥", quest.name)
    }

    @Test
    fun `section one shadow servants count in the story`() {
        val chart =
            load(env(now69, source69()), now69, mode = WalkthroughMode.Stepwise).events.single().walkthrough!!.chart!!
        val first = chart.filterIsInstance<WalkthroughStep.FreeRuns>().first()
        assertEquals(listOf(94097701 to 1), first.items.map { it.quest.id to it.count })
    }

    @Test
    fun `a KR only quest is dropped and counted`() {
        val s = source69()
        val kr = text("walk/war-9169-kr.json")
        val extra =
            """{"id":94099999,"name":"kr only","type":"main","priority":1,"consumeType":"ap","consume":0,"afterClear":"close","openedAt":0,"closedAt":99999999999,"phases":[1],"flags":[],"releaseConditions":[]},"""
        s.bodies["nice/KR/war/9169"] = kr.replaceFirst("\"quests\":[", "\"quests\":[" + extra)
        val r = load(env(now69, s), now69).events.single()
        assertEquals(1, r.krOnly)
        val chart = r.walkthrough!!.chart!!
        assertTrue(
            chart.filterIsInstance<WalkthroughStep.StoryClear>().none { st -> st.quests.any { it.id == 94099999 } },
        )
    }

    @Test
    fun krWithoutMissionsAndNoJpEventLeavesTheEventOut() {
        val s = source69("""{"id":80476,"name":"x","missions":[]}""")
        s.bodies.remove("nice/JP/event/80476")
        val e = env(now69, s)
        val r = load(e, now69)
        assertTrue(r.events.isEmpty())
        assertEquals(1, e.source.count("nice/JP/event/80476"))
    }

    @Test
    fun anUnparsableKrEventDoesNotFallBackToJp() {
        val s = source69("not json")
        s.bodies["nice/JP/event/80476"] = text("event-80476-jp.json")
        val e = env(now69, s)
        val r = load(e, now69)
        assertEquals(0, e.source.count("nice/JP/event/"))
        assertTrue(r.events.isEmpty())
        assertTrue(r.incomplete)
    }

    private fun source34(): FakeSource {
        val s = FakeSource()
        s.bodies["export/KR/basic_event.json"] = list(entry(80534, start80534, start80534 + 30 * day, "[9192]"))
        s.bodies["nice/KR/event/80534"] = text("event-80534-kr.json")
        s.bodies["nice/KR/war/9192"] = text("war-9192-kr.json")
        s.bodies["nice/JP/event/80534"] = text("event-80534-jp.json")
        s.bodies["nice/JP/war/9192"] = text("walk/war-9192-jp.json")
        s.bodies["nice/JP/quest/94143904/1"] = text("quest-jp-94143904-1.json")
        return s
    }

    @Test
    fun aQuestFileWithoutEnemiesIsFetchedAgainOnRecalculateOnly() {
        val e = env(now34, source34())
        load(e, now34)
        val file = cacheFile(e, "nice/JP/quest/94143904/1")
        file.writeText(text("quest-kr-94143904-1.json"))
        file.setLastModified(e.clock - 1000)
        e.source.requests.clear()
        load(e, now34)
        assertEquals(0, e.source.count("nice/JP/quest/94143904"))
        e.clock += 1000
        load(e, now34, recalc = true)
        assertEquals(1, e.source.count("nice/JP/quest/94143904"))
        assertEquals(text("quest-jp-94143904-1.json"), file.readText())
        e.source.requests.clear()
        e.clock += 1000
        load(e, now34, recalc = true)
        assertEquals(0, e.source.count("nice/JP/quest/94143904"))
    }

    @Test
    fun aQuestFileWithEnemiesIsKeptOnRecalculate() {
        val e = env(now69, source69())
        load(e, now69)
        e.clock += 1000
        e.source.requests.clear()
        load(e, now69, recalc = true)
        assertEquals(0, e.source.count("nice/JP/quest/"))
        assertEquals(1, e.source.count("nice/KR/event/"))
        assertEquals(1, e.source.count("nice/KR/war/"))
    }

    @Test
    fun atMostFourNewestEventsAreFetched() {
        val s = FakeSource()
        s.bodies["export/KR/basic_event.json"] = list(
            *(1..5).map { entry(80470 + it, start69 + it * 100, start69 + 30 * day, "[9169]") }.toTypedArray(),
        )
        for (i in 1..5) s.bodies["nice/KR/event/${80470 + i}"] = text("event-80476-kr.json")
        s.bodies["nice/KR/war/9169"] = text("war-9169-kr.json")
        val e = env(now69, s)
        load(e, now69)
        val fetched = s.requests.filter { it.startsWith("nice/KR/event/") }
        assertEquals(listOf(80475, 80474, 80473, 80472).map { "nice/KR/event/$it" }, fetched)
    }

    @Test
    fun endedAndFutureEventsAndEventsWithoutWarsAreNotFetched() {
        val s = FakeSource()
        s.bodies["export/KR/basic_event.json"] = list(
            entry(1, start69 - 10 * day, start69 - day),
            entry(2, now69 + day, now69 + 5 * day),
            entry(3, start69, start69 + 30 * day, "[]"),
        )
        val e = env(now69, s)
        val r = load(e, now69)
        assertEquals(0, s.count("nice/"))
        assertTrue(r.events.isEmpty())
    }

    @Test
    fun oneWarFailingGivesAnEventWithAnIssueAndNoRoute() {
        val s = source69()
        s.bodies["export/KR/basic_event.json"] = list(entry(80476, start69, start69 + 30 * day, "[9169,9170]"))
        val e = env(now69, s)
        val r = load(e, now69)
        val event = r.events.single()
        assertNull(event.plan)
        assertEquals(EventMissionIssue.DataMissing, event.issue)
        assertEquals(0, s.count("nice/JP/quest/"))
    }

    @Test
    fun aNetworkErrorGivesAResultNotACrash() {
        val s = source69()
        s.failing += "export/KR/basic_event.json"
        val e = env(now69, s)
        val r = load(e, now69)
        assertEquals(EventMissionIssue.ListMissing, r.issue)
    }

    @Test
    fun aStaleCacheIsUsedWhenTheNetworkFails() {
        val s = source69()
        val e = env(now69, s)
        load(e, now69)
        e.clock += 10 * 3600 * 1000
        s.failing += "export/KR/basic_event.json"
        val r = load(e, now69)
        assertNotNull(r.events.single().plan)
    }

    @Test
    fun moreThanEightyCandidatesIsAnIssueNotDownloads() {
        val quests = (1..81).joinToString(",") {
            """{"id":$it,"name":"q$it","consumeType":"ap","consume":10,"afterClear":"repeatLast","openedAt":0,"closedAt":99999999999,"phases":[1],"flags":["displayLoopmark"],"releaseConditions":[]}"""
        }
        val war = """{"id":9169,"priority":1,"longName":"w","spots":[{"id":1,"name":"s","quests":[$quests]}]}"""
        val s = source69()
        s.bodies["nice/KR/war/9169"] = war
        s.bodies.remove("nice/JP/war/9169")
        val e = env(now69, s)
        val r = load(e, now69)
        assertEquals(EventMissionIssue.TooManyQuests, r.events.single().issue)
        assertEquals(0, s.count("nice/JP/quest/"))
    }

    @Test
    fun recalculatePressedTwiceDownloadsOnce() {
        val e = env(now69, source69())
        load(e, now69)
        e.clock += 1000
        e.source.requests.clear()
        runBlocking {
            listOf(
                async { e.loader.load("KR", null, WalkthroughMode.TopFirst, true, now69) },
                async { e.loader.load("KR", null, WalkthroughMode.TopFirst, true, now69) },
            ).awaitAll()
        }
        assertEquals(1, e.source.count("nice/KR/event/"))
        assertEquals(1, e.source.count("nice/KR/war/"))
    }

    @Test
    fun progressFromTheAccountReachesThePlan() {
        val e = env(now69, source69())
        val none = load(e, now69).events.single().plan!!
        assertTrue(none.noAccountState)
        val raw = EventMissionRawTables("""[{"missionId":80476001,"missionProgressType":4}]""", null, null, 777)
        val r = load(e, now69, raw = raw)
        assertEquals(777L, r.lastUpdateTime)
        assertFalse(r.events.single().plan!!.noAccountState)
        assertEquals(1, r.events.single().plan!!.doneCount)
    }

    private fun sourceJp(): FakeSource {
        val s = FakeSource()
        s.bodies["export/JP/basic_event.json"] = list(entry(80476, start69, start69 + 30 * day))
        s.bodies["nice/JP/event/80476"] = text("event-80476-jp.json")
        s.bodies["nice/JP/war/9169"] = text("walk/war-9169-kr.json")
        s.bodies += walkBodies("9409")
        return s
    }

    @Test
    fun stepwiseUsesTheEventSearchOnBothServersAndFallsBackWhenUnavailable() = runBlocking {
        for ((server, start) in listOf("KR" to start69, "JP" to 1717750800L)) {
            val now = start + 10 * day
            val source = source69()
            source.bodies["export/$server/basic_event.json"] = list(entry(80476, start, start + 20 * day))
            val e = env(now, source)
            val expected = e.loader.load(server, null, WalkthroughMode.Stepwise, false, now).events.single()
            val costs = mutableListOf<Int>()
            val search = NativeEventRouteSearch { request ->
                costs += request[4 + request[2]]
                null
            }
            val loader = EventMissionLoader(e.store, search = search)
            val event = loader.load(server, null, WalkthroughMode.Stepwise, false, now).events.single()
            assertTrue(costs.any { it > WalkthroughRuns.RUN_WEIGHT }, "$server walkthrough")
            assertTrue(costs.any { it in 1 until WalkthroughRuns.RUN_WEIGHT }, "$server missions")
            assertNotNull(event.walkthrough)
            assertNull(event.walkthrough.issue)
            assertEquals(expected.walkthrough, event.walkthrough, server)
        }
    }

    @Test
    fun krBuildsAChartAndJpDoesNot() {
        val kr = load(env(now69, source69()), now69).events.single().walkthrough!!
        assertNull(kr.issue)
        assertNotNull(kr.chart)
        assertTrue(kr.chart.isNotEmpty())
        assertEquals(kr.chart.size, kr.status!!.size)
        assertTrue(kr.chart.last() is WalkthroughStep.Ex)
        val jp = load(env(now69, sourceJp()), now69, server = "JP").events.single().walkthrough!!
        assertNull(jp.chart)
        assertNull(jp.status)
        assertNull(jp.issue)
        assertTrue(jp.current.untilNextStory.isNotEmpty() || jp.current.remaining.isNotEmpty())
    }

    @Test
    fun storyPhasesAreFetchedOnceAndReused() {
        val e = env(now69, source69())
        load(e, now69)
        val story = e.source.requests.filter { it.startsWith("nice/JP/quest/940976") }
        assertTrue(story.isNotEmpty())
        assertEquals(story.size, story.toSet().size)
        e.source.requests.clear()
        e.clock += 1000
        load(e, now69, recalc = true)
        assertEquals(0, e.source.count("nice/JP/quest/"))
        e.source.requests.clear()
        load(e, now69)
        assertEquals(0, e.source.count("nice/JP/quest/"))
    }

    private fun missingPhasePath(s: FakeSource): String {
        val path = s.bodies.keys.filter { it.startsWith("nice/JP/quest/940976") }.sorted().first()
        s.bodies.remove(path)
        return path
    }

    @Test
    fun `a missing phase file is not requested again within six hours`() {
        val s = source69()
        val path = missingPhasePath(s)
        val e = env(now69, s)
        load(e, now69)
        assertEquals(1, s.requests.count { it == path })
        e.clock += 1000
        load(e, now69)
        e.clock += 5 * 3600 * 1000
        load(e, now69)
        assertEquals(1, s.requests.count { it == path })
    }

    @Test
    fun `recalculate requests a missing file again`() {
        val s = source69()
        val path = missingPhasePath(s)
        val e = env(now69, s)
        load(e, now69)
        e.clock += 1000
        load(e, now69, recalc = true)
        assertEquals(2, s.requests.count { it == path })
    }

    @Test
    fun `a missing file is requested again after six hours`() {
        val s = source69()
        val path = missingPhasePath(s)
        val e = env(now69, s)
        load(e, now69)
        e.clock += 7 * 3600 * 1000
        load(e, now69)
        assertEquals(2, s.requests.count { it == path })
    }

    @Test
    fun `recalculate refetches a story phase file that does not match its quest`() {
        val s = source69()
        val keys = s.bodies.keys.filter { it.startsWith("nice/JP/quest/940976") }.sorted()
        val path = keys.first()
        val other = s.bodies.getValue(keys.last { it != path })
        val e = env(now69, s)
        load(e, now69)
        val file = cacheFile(e, path)
        file.writeText(other)
        file.setLastModified(e.clock - 1000)
        e.clock += 1000
        e.source.requests.clear()
        load(e, now69, recalc = true)
        assertEquals(1, e.source.requests.count { it == path })
        assertEquals(s.bodies.getValue(path), file.readText())
    }

    @Test
    fun missingStoryPhasesStillGiveAChart() {
        val s = source69()
        s.bodies.keys.filter { it.startsWith("nice/JP/quest/940976") }.forEach { s.bodies.remove(it) }
        val chart = load(env(now69, s), now69).events.single().walkthrough!!
        assertNull(chart.issue)
        assertTrue(chart.chart!!.last() is WalkthroughStep.Ex)
    }

    @Test
    fun tooManyStoryPhasesGiveAnIssueAndNoChartAndNoDownloads() {
        val quests = (1..201).joinToString(",") {
            """{"id":${94000000 + it},"name":"s$it","type":"main","priority":$it,"consumeType":"ap","consume":0,"afterClear":"close","openedAt":0,"closedAt":99999999999,"phases":[1],"flags":[],"releaseConditions":[]}"""
        }
        val free =
            """{"id":94097701,"name":"f","consumeType":"ap","consume":10,"afterClear":"repeatLast","openedAt":0,"closedAt":99999999999,"phases":[1],"flags":["displayLoopmark"],"releaseConditions":[]}"""
        val war = """{"id":9169,"priority":1,"longName":"w","spots":[{"id":1,"name":"s","quests":[$free,$quests]}]}"""
        val s = source69()
        s.bodies["nice/KR/war/9169"] = war
        s.bodies.remove("nice/JP/war/9169")
        val r = load(env(now69, s), now69).events.single()
        assertNotNull(r.plan)
        val walkthrough = r.walkthrough!!
        assertEquals(EventMissionIssue.TooManyQuests, walkthrough.issue)
        assertNull(walkthrough.chart)
        assertEquals(0, s.requests.count { it.startsWith("nice/JP/quest/94000") })
    }

    @Test
    fun theLastUpdateTimeOfTheAccountIsTheReportedTime() {
        val e = env(now69, source69())
        val raw = EventMissionRawTables("[]", null, null, 5, 9)
        assertEquals(9L, load(e, now69, raw = raw).lastUpdateTime)
        val later = EventMissionRawTables("[]", null, null, 5, 20)
        assertEquals(20L, load(e, now69, raw = later).lastUpdateTime)
    }

    @Test
    fun theModeChangesTheChart() {
        val e = env(now69, source69())
        val top = load(e, now69, mode = WalkthroughMode.TopFirst).events.single().walkthrough!!.chart!!
        e.source.requests.clear()
        val step = load(e, now69, mode = WalkthroughMode.Stepwise).events.single().walkthrough!!.chart!!
        assertTrue(e.source.requests.isEmpty())
        assertTrue(top != step)
    }

    @Test
    fun accountProgressMarksTheEarlierStepsPassed() {
        val e = env(now69, source69())
        val chart = load(e, now69).events.single().walkthrough!!.chart!!
        val first = chart.first() as WalkthroughStep.StoryClear
        val clears = first.quests.joinToString(",") { """{"questId":${it.id},"clearNum":1}""" }
        val raw = EventMissionRawTables("[]", null, "[$clears]", 5, 9)
        val marked = load(e, now69, raw = raw).events.single().walkthrough!!
        assertEquals(StepStatus.Passed, marked.status!!.first())
        assertEquals(StepStatus.Ahead, marked.status.last())
    }

    @Test
    fun startUpRemovesTempFilesOldEventsAndExtraQuestFiles() {
        val e = env(now69)
        e.dir.mkdirs()
        File(e.dir, "x.json.tmp").writeText("a")
        val endedOld = (now69 - 15 * day)
        val endedRecent = (now69 - 13 * day)
        File(e.dir, EventMissionStore.fileName("nice/KR/event/1")).writeText("""{"endedAt":$endedOld,"warIds":[11]}""")
        File(e.dir, EventMissionStore.fileName("nice/KR/war/11")).writeText("{}")
        File(e.dir, EventMissionStore.fileName("nice/KR/event/2")).writeText(
            """{"endedAt":$endedRecent,"warIds":[22]}""",
        )
        File(e.dir, EventMissionStore.fileName("nice/KR/war/22")).writeText("{}")
        for (i in 1..502) {
            val f = File(e.dir, EventMissionStore.fileName("nice/JP/quest/$i/1"))
            f.writeText("{}")
            f.setLastModified(1_000_000L + i * 1000L)
        }
        e.store.startUp()
        assertFalse(File(e.dir, "x.json.tmp").exists())
        assertFalse(cacheFile(e, "nice/KR/event/1").exists())
        assertFalse(cacheFile(e, "nice/KR/war/11").exists())
        assertTrue(cacheFile(e, "nice/KR/event/2").exists())
        assertTrue(cacheFile(e, "nice/KR/war/22").exists())
        assertEquals(500, e.dir.listFiles().orEmpty().count { it.name.startsWith("nice-JP-quest-") })
        assertFalse(cacheFile(e, "nice/JP/quest/1/1").exists())
        assertFalse(cacheFile(e, "nice/JP/quest/2/1").exists())
        assertTrue(cacheFile(e, "nice/JP/quest/3/1").exists())
    }

    @Test
    fun startUpRemovesTheCommonReleaseFilesOfAnOldEventAndKeepsTheOthers() {
        val e = env(now69)
        e.dir.mkdirs()
        val release = """{"type":"commonRelease","targetId":%d}"""
        val war = """{"spots":[{"quests":[{"releaseConditions":[{"type":"date","targetId":0},$release]}]}]}"""
        File(
            e.dir,
            EventMissionStore.fileName("nice/KR/event/1"),
        ).writeText("""{"endedAt":${now69 - 15 * day},"warIds":[11]}""")
        File(e.dir, EventMissionStore.fileName("nice/KR/war/11")).writeText(war.format(77))
        File(e.dir, EventMissionStore.fileName("nice/JP/war/11")).writeText(war.format(78))
        File(
            e.dir,
            EventMissionStore.fileName("nice/KR/event/2"),
        ).writeText("""{"endedAt":${now69 - 13 * day},"warIds":[22]}""")
        File(e.dir, EventMissionStore.fileName("nice/KR/war/22")).writeText(war.format(88))
        for (id in listOf(77, 88)) File(e.dir, EventMissionStore.fileName("nice/KR/common-release/$id")).writeText("[]")
        for (id in listOf(78)) File(e.dir, EventMissionStore.fileName("nice/JP/common-release/$id")).writeText("[]")
        File(e.dir, EventMissionStore.fileName("nice/KR/common-release/99")).writeText("[]")
        e.store.startUp()
        assertFalse(cacheFile(e, "nice/KR/common-release/77").exists())
        assertFalse(cacheFile(e, "nice/JP/common-release/78").exists())
        assertTrue(cacheFile(e, "nice/KR/common-release/88").exists())
        assertTrue(cacheFile(e, "nice/KR/common-release/99").exists())
    }

    private fun storedEvent(e: Env, server: String, id: Int, endedAt: Long, vararg wars: Int) = File(
        e.dir,
        EventMissionStore.fileName("nice/$server/event/$id"),
    ).writeText("""{"endedAt":$endedAt,"warIds":[${wars.joinToString(",")}]}""")

    private fun storedWar(e: Env, source: String, id: Int, vararg common: Int) {
        val releases = common.joinToString(",") { """{"type":"commonRelease","targetId":$it}""" }
        File(
            e.dir,
            EventMissionStore.fileName("nice/$source/war/$id"),
        ).writeText("""{"spots":[{"quests":[{"releaseConditions":[$releases]}]}]}""")
    }

    private fun storedCommon(e: Env, source: String, vararg ids: Int) =
        ids.forEach { File(e.dir, EventMissionStore.fileName("nice/$source/common-release/$it")).writeText("[]") }

    @Test
    fun startUpKeepsTheJpFilesOfARunningKrEvent() {
        val e = env(now69)
        e.dir.mkdirs()
        storedEvent(e, "KR", 5, now69 + 5 * day, 55)
        storedEvent(e, "JP", 5, now69 - 700 * day, 55)
        storedWar(e, "KR", 55, 66)
        storedWar(e, "JP", 55, 67)
        storedCommon(e, "KR", 66)
        storedCommon(e, "JP", 67)
        e.store.startUp()
        assertTrue(cacheFile(e, "nice/JP/event/5").exists())
        assertTrue(cacheFile(e, "nice/KR/war/55").exists())
        assertTrue(cacheFile(e, "nice/JP/war/55").exists())
        assertTrue(cacheFile(e, "nice/KR/common-release/66").exists())
        assertTrue(cacheFile(e, "nice/JP/common-release/67").exists())
    }

    @Test
    fun startUpRemovesTheJpEventOnceItsKrEventExpiresToo() {
        val e = env(now69)
        e.dir.mkdirs()
        storedEvent(e, "KR", 5, now69 - 20 * day, 55)
        storedEvent(e, "JP", 5, now69 - 700 * day, 55)
        storedWar(e, "KR", 55, 66)
        storedWar(e, "JP", 55, 67)
        storedCommon(e, "KR", 66)
        storedCommon(e, "JP", 67)
        e.store.startUp()
        assertFalse(cacheFile(e, "nice/JP/event/5").exists())
        assertFalse(cacheFile(e, "nice/KR/event/5").exists())
        assertFalse(cacheFile(e, "nice/KR/common-release/66").exists())
        assertFalse(cacheFile(e, "nice/JP/common-release/67").exists())
    }

    @Test
    fun startUpKeepsACommonReleaseAndAWarThatAKeptEventStillUses() {
        val e = env(now69)
        e.dir.mkdirs()
        storedEvent(e, "KR", 1, now69 - 20 * day, 11)
        storedEvent(e, "KR", 2, now69 + 5 * day, 22)
        storedWar(e, "KR", 11, 77, 78)
        storedWar(e, "KR", 22, 77)
        storedCommon(e, "KR", 77, 78)
        e.store.startUp()
        assertFalse(cacheFile(e, "nice/KR/event/1").exists())
        assertFalse(cacheFile(e, "nice/KR/war/11").exists())
        assertTrue(cacheFile(e, "nice/KR/common-release/77").exists())
        assertFalse(cacheFile(e, "nice/KR/common-release/78").exists())
    }

    @Test
    fun startUpKeepsAWarFileThatAKeptEventListsToo() {
        val e = env(now69)
        e.dir.mkdirs()
        storedEvent(e, "KR", 1, now69 - 20 * day, 11)
        storedEvent(e, "KR", 2, now69 + 5 * day, 11)
        storedWar(e, "KR", 11, 77)
        storedCommon(e, "KR", 77)
        e.store.startUp()
        assertFalse(cacheFile(e, "nice/KR/event/1").exists())
        assertTrue(cacheFile(e, "nice/KR/war/11").exists())
        assertTrue(cacheFile(e, "nice/KR/common-release/77").exists())
    }

    @Test
    fun startUpStillCleansWhenAnExpiredWarFileCannotBeRead() {
        val e = env(now69)
        e.dir.mkdirs()
        storedEvent(e, "KR", 1, now69 - 20 * day, 11)
        storedEvent(e, "KR", 3, now69 - 20 * day, 33)
        File(e.dir, EventMissionStore.fileName("nice/KR/war/11")).writeText("{broken")
        storedWar(e, "KR", 33, 99)
        storedCommon(e, "KR", 99)
        e.store.startUp()
        assertFalse(cacheFile(e, "nice/KR/event/1").exists())
        assertFalse(cacheFile(e, "nice/KR/war/11").exists())
        assertFalse(cacheFile(e, "nice/KR/event/3").exists())
        assertFalse(cacheFile(e, "nice/KR/common-release/99").exists())
    }

    @Test
    fun aKrNetworkErrorDoesNotFallBackToJp() {
        val source = source69()
        source.failing += "nice/KR/common-release/94097720"
        source.bodies["nice/JP/common-release/94097720"] = text("walk/common-release-kr-94097720.json")
        val e = env(now69, source)
        val loaded = load(e, now69)
        assertEquals(0, e.source.count("nice/JP/common-release/"))
        assertTrue(commonNoteCount(loaded.events.single()) > 0)
    }

    @Test
    fun aJpFallbackFileCachedEarlierIsReadWhileDownloadsAreBlocked() {
        val source = source69()
        source.bodies.remove("nice/KR/common-release/94097720")
        source.bodies["nice/JP/common-release/94097720"] = text("walk/common-release-kr-94097720.json")
        val e = env(now69, source)
        load(e, now69)
        e.source.requests.clear()
        val restarted = Env(e.dir, source, now69 * 1000, allow = false)
        val blocked = load(restarted, now69)
        assertTrue(source.requests.isEmpty())
        assertEquals(0, commonNoteCount(blocked.events.single()))
    }

    @Test
    fun aClearedOutsideQuestClosesTheQuestsBehindADirectNotClearCondition() {
        val source = source69()
        source.bodies["nice/JP/war/9169"] = source.bodies.getValue("nice/JP/war/9169")
            .replace(
                "\"releaseConditions\":[",
                "\"releaseConditions\":[{\"type\":\"questNotClear\",\"targetId\":555555,\"value\":0},",
            )
        val e = env(now69, source)
        val open = load(e, now69, raw = EventMissionRawTables("[]", null, "[]", 5, 9)).events.single().walkthrough!!
        assertTrue(open.current.untilNextStory.any { it is WalkthroughStep.StoryClear })
        val cleared = EventMissionRawTables("[]", null, """[{"questId":555555,"clearNum":1}]""", 5, 9)
        val closed = load(e, now69, raw = cleared).events.single().walkthrough!!
        assertTrue(closed.current.untilNextStory.none { it is WalkthroughStep.StoryClear })
    }

    @Test
    fun noMoreThanOneHundredCommonReleaseFilesAreFetchedForAnEvent() {
        val source = source69()
        val extra = (1..120).joinToString(",") { """{"type":"commonRelease","targetId":$it,"value":0}""" }
        source.bodies["nice/JP/war/9169"] = source.bodies.getValue("nice/JP/war/9169")
            .replaceFirst("\"releaseConditions\":[", "\"releaseConditions\":[$extra,")
        val e = env(now69, source)
        load(e, now69)
        assertEquals(100, e.source.count("nice/KR/common-release/"))
    }

    @Test
    fun aDownloadOverTheSizeLimitIsRejected() {
        val e = env(now69)
        e.source.bodies["nice/JP/quest/5/1"] =
            "{\"a\":\"" + "x".repeat((EventMissionStore.QUEST_LIMIT + 10).toInt()) + "\"}"
        val r = e.store.obtain("nice/JP/quest/5/1", EventMissionStore.QUEST_LIMIT, { true }, { _, _ -> false })
        assertNull(r.text)
        assertTrue(r.failed)
        assertFalse(cacheFile(e, "nice/JP/quest/5/1").exists())
        assertTrue(e.dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }
}
