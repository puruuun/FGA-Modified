package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.event.EventKind
import io.github.fate_grand_automata.scripts.event.MissionState
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EventInfoLoaderTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val listJp = File("../scripts/src/test/resources/eventinfo/basic_event_JP.json").readText()
    private val during80639 = 1795143600L
    private val after = 1797184800L

    private class FakeSource(val bodies: MutableMap<String, String> = mutableMapOf()) : EventMissionSource {
        val requests = java.util.Collections.synchronizedList(mutableListOf<String>())
        var failing = false
        override fun open(path: String): InputStream? {
            requests += path
            if (failing) throw IOException("network")
            return bodies[path]?.toByteArray()?.inputStream()
        }
    }

    private class Env(val dir: File, val source: FakeSource, var clock: Long, var allow: Boolean = true) {
        val store = EventMissionStore(dir, source, { allow }) { clock }
        val loader = EventInfoLoader(store)
    }

    private fun env(nowSeconds: Long, source: FakeSource = FakeSource()) =
        Env(tmp.newFolder(), source, nowSeconds * 1000)

    private val event5 = """{"id":5,"name":"five","warIds":[11,12],"missions":[""" +
        """{"id":5001,"name":"a","dispNo":1},{"id":5002,"name":"b","dispNo":2},{"id":5003,"name":"c","dispNo":3}]}"""
    private val war11 = """{"id":11,"priority":1,"longName":"w","spots":[{"id":1,"name":"s","quests":[""" +
        """{"id":101,"name":"free-a","type":"free","consumeType":"ap","consume":20,"afterClear":"repeatLast",""" +
        """"phases":[1],"flags":["displayLoopmark"]}]}]}"""
    private val war12 = """{"id":12,"priority":2,"longName":"w2","spots":[]}"""
    private val list5 =
        """[{"id":5,"name":"five","type":"eventQuest","startedAt":1000,"endedAt":2000,"warIds":[11,12]}]"""

    private fun source5() = FakeSource().also {
        it.bodies["export/JP/basic_event.json"] = list5
        it.bodies["nice/JP/event/5"] = event5
        it.bodies["nice/JP/war/11"] = war11
        it.bodies["nice/JP/war/12"] = war12
    }

    private fun raw(
        events: String = """[{"eventId":5,"createdAt":777}]""",
        missions: String? = null,
        quests: String? = null,
    ) = EventInfoRawTables(events, null, null, missions, quests, null, 1)

    @Test
    fun runningEventsComeFromTheListAndNeedNothingElse() {
        val s = FakeSource(mutableMapOf("export/JP/basic_event.json" to listJp))
        val e = env(during80639, s)
        val r = runBlocking { e.loader.running("JP", during80639) }
        assertEquals(listOf(80639), r.events?.running?.map { it.id })
        assertEquals(false, r.fromCache)
        assertEquals(listOf("export/JP/basic_event.json"), s.requests.toList())
    }

    @Test
    fun noDownloadWhileAScriptRunsAndNoCacheIsUnavailable() {
        val s = FakeSource(mutableMapOf("export/JP/basic_event.json" to listJp))
        val e = env(during80639, s)
        e.allow = false
        val r = runBlocking { e.loader.running("JP", during80639) }
        assertNull(r.events)
        assertEquals(emptyList(), s.requests.toList())
    }

    @Test
    fun anExpiredCacheIsReturnedWhileAScriptRuns() {
        val s = FakeSource(mutableMapOf("export/JP/basic_event.json" to listJp))
        val e = env(during80639, s)
        runBlocking { e.loader.running("JP", during80639) }
        e.clock += (EventMissionLoader.LIST_MAX_AGE_MS + 1000)
        e.allow = false
        val r = runBlocking { e.loader.running("JP", during80639) }
        assertEquals(listOf(80639), r.events?.running?.map { it.id })
        assertTrue(r.fromCache)
        assertEquals(1, s.requests.size)
    }

    @Test
    fun anExpiredCacheIsReturnedWhenTheDownloadFails() {
        val s = FakeSource(mutableMapOf("export/JP/basic_event.json" to listJp))
        val e = env(during80639, s)
        runBlocking { e.loader.running("JP", during80639) }
        e.clock += (EventMissionLoader.LIST_MAX_AGE_MS + 1000)
        s.failing = true
        val r = runBlocking { e.loader.running("JP", during80639) }
        assertEquals(listOf(80639), r.events?.running?.map { it.id })
        assertTrue(r.fromCache)
    }

    @Test
    fun aFreshCacheIsNotDownloadedAgain() {
        val s = FakeSource(mutableMapOf("export/JP/basic_event.json" to listJp))
        val e = env(during80639, s)
        runBlocking { e.loader.running("JP", during80639) }
        runBlocking { e.loader.running("JP", during80639) }
        assertEquals(1, s.requests.size)
    }

    @Test
    fun theListIsReadFromTheSameFileTheWalkthroughUses() {
        val s = FakeSource(mutableMapOf("export/JP/basic_event.json" to listJp))
        val e = env(during80639, s)
        runBlocking { e.loader.running("JP", during80639) }
        assertTrue(File(e.dir, EventMissionStore.fileName("export/JP/basic_event.json")).exists())
    }

    @Test
    fun pastListFetchesOnlyTheListAndNoEventOrWarFiles() {
        val s = source5()
        val e = env(3000, s)
        val r = runBlocking { e.loader.pastList("JP", raw(), 3000) }
        assertEquals(listOf(5), r.rows?.map { it.eventId })
        assertEquals(777L, r.rows?.single()?.joinedAt)
        assertNull(r.rows?.single()?.kinds)
        assertEquals(listOf("export/JP/basic_event.json"), s.requests.toList())
    }

    @Test
    fun pastListShowsKindsOnlyWhenTheDetailIsAlreadyCached() {
        val s = source5()
        val e = env(3000, s)
        File(e.dir, EventMissionStore.fileName("nice/JP/event/5")).also { it.parentFile.mkdirs() }.writeText(event5)
        val r = runBlocking { e.loader.pastList("JP", raw(), 3000) }
        assertEquals(listOf(EventKind.Mission), r.rows?.single()?.kinds)
        assertEquals(listOf("export/JP/basic_event.json"), s.requests.toList())
    }

    @Test
    fun openingADetailFetchesExactlyTheEventFileAndItsWarFiles() {
        val s = source5()
        val e = env(3000, s)
        val missions = """[{"missionId":5001,"missionProgressType":5,"updatedAt":9}]"""
        val r = runBlocking { e.loader.pastDetail("JP", 5, raw(missions = missions)) }
        assertEquals(listOf("nice/JP/event/5", "nice/JP/war/11", "nice/JP/war/12"), s.requests.toList())
        val detail = checkNotNull(r.detail)
        assertEquals(1, detail.missions?.completed)
        assertEquals(3, detail.missions?.total)
        assertEquals(MissionState.Received, detail.missions?.rows?.first()?.state)
        assertEquals(false, r.questsIncomplete)
    }

    @Test
    fun noQuestPhaseFileIsEverRequested() {
        val s = source5()
        val e = env(3000, s)
        runBlocking { e.loader.pastDetail("JP", 5, raw()) }
        assertTrue(s.requests.none { it.contains("/quest/") })
    }

    @Test
    fun anOpenedDetailStaysInMemoryAndIsNotFetchedAgain() {
        val s = source5()
        val e = env(3000, s)
        runBlocking { e.loader.pastDetail("JP", 5, raw()) }
        s.requests.clear()
        File(e.dir, EventMissionStore.fileName("nice/JP/event/5")).delete()
        val r = runBlocking { e.loader.pastDetail("JP", 5, raw()) }
        assertNotNull(r.detail)
        assertEquals(emptyList(), s.requests.toList())
    }

    @Test
    fun noDetailIsDownloadedWhileAScriptRuns() {
        val s = source5()
        val e = env(3000, s)
        e.allow = false
        val r = runBlocking { e.loader.pastDetail("JP", 5, raw()) }
        assertNull(r.detail)
        assertTrue(r.blocked)
        assertEquals(emptyList(), s.requests.toList())
    }

    @Test
    fun aMissingWarFileLeavesTheQuestsIncompleteAndIsNotKeptInMemory() {
        val s = source5()
        s.bodies.remove("nice/JP/war/12")
        val e = env(3000, s)
        val r = runBlocking { e.loader.pastDetail("JP", 5, raw()) }
        assertNotNull(r.detail)
        assertTrue(r.questsIncomplete)
        s.requests.clear()
        runBlocking { e.loader.pastDetail("JP", 5, raw()) }
        assertTrue(s.requests.any { it == "nice/JP/war/12" })
    }

    @Test
    fun questClearCountsComeFromUserQuest() {
        val s = source5()
        val e = env(3000, s)
        val quests = """[{"questId":101,"clearNum":42,"questPhase":1},{"questId":999,"clearNum":8}]"""
        val r = runBlocking { e.loader.pastDetail("JP", 5, raw(quests = quests)) }
        assertEquals(42, r.detail?.quests?.free?.single()?.clears)
    }
}
