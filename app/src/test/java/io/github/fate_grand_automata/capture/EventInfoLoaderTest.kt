package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.event.EventKind
import io.github.fate_grand_automata.scripts.event.MissionState
import io.github.fate_grand_automata.scripts.event.WarQuestIndex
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
        var onRead: (() -> Unit)? = null
        override fun open(path: String): InputStream? {
            requests += path
            if (failing) throw IOException("network")
            val bytes = bodies[path]?.toByteArray() ?: return null
            val hook = onRead ?: return bytes.inputStream()
            val inner = bytes.inputStream()
            return object : InputStream() {
                override fun read(): Int = inner.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    hook()
                    return inner.read(b, off, minOf(len, 8))
                }
            }
        }
    }

    private class Env(val dir: File, val source: FakeSource, var clock: Long, var allow: Boolean = true) {
        val store = EventMissionStore(dir, source, { allow }) { clock }
        val loader = EventInfoLoader(store)
        val past = loader.PastSession()
    }

    private fun env(nowSeconds: Long, source: FakeSource = FakeSource()) =
        Env(tmp.newFolder(), source, nowSeconds * 1000)

    private val event5 = """{"id":5,"name":"five","warIds":[11,12],"missions":[""" +
        """{"id":5001,"name":"a","dispNo":1},{"id":5002,"name":"b","dispNo":2},{"id":5003,"name":"c","dispNo":3}]}"""
    private val war11 = """{"id":11,"priority":1,"longName":"w","spots":[{"id":1,"name":"s","quests":[""" +
        """{"id":101,"name":"free-a","type":"free","consumeType":"ap","consume":20,"afterClear":"repeatLast",""" +
        """"phases":[1],"flags":["displayLoopmark"]}]}]}"""
    private val war12 = """{"id":12,"priority":2,"longName":"w2","spots":[]}"""
    private val warExport5 = """[{"id":11,"name":"w","spots":[{"id":1,"quests":[{"id":101,"name":"free-a"}]}]},""" +
        """{"id":12,"spots":[]},{"id":99,"spots":[{"id":9,"quests":[{"id":9901}]}]}]"""
    private val listPath = "export/JP/basic_event.json"
    private val warExportPath = "export/JP/nice_war.json"
    private val indexFile get() = EventMissionStore.fileName("index/JP/war_quests")
    private val list5 =
        """[{"id":5,"name":"five","type":"eventQuest","startedAt":1000,"endedAt":2000,"warIds":[11,12]}]"""

    private fun source5() = FakeSource().also {
        it.bodies["export/JP/basic_event.json"] = list5
        it.bodies["nice/JP/event/5"] = event5
        it.bodies["nice/JP/war/11"] = war11
        it.bodies["nice/JP/war/12"] = war12
        it.bodies["export/JP/nice_war.json"] = warExport5
    }

    private fun raw(
        events: String = """[{"eventId":5,"createdAt":777}]""",
        missions: String? = null,
        quests: String? = null,
        points: String? = null,
    ) = EventInfoRawTables(events, points, null, missions, quests, null, 1)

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
    fun homeListOlderThanTenMinutesIsDownloadedAgain() {
        val s = FakeSource(mutableMapOf("export/JP/basic_event.json" to listJp))
        val e = env(during80639, s)
        runBlocking { e.loader.running("JP", during80639) }
        e.clock += 11 * 60 * 1000L
        runBlocking { e.loader.running("JP", during80639) }
        assertEquals(2, s.requests.size)
    }

    @Test
    fun homeListYoungerThanTenMinutesIsNotDownloadedAgain() {
        val s = FakeSource(mutableMapOf("export/JP/basic_event.json" to listJp))
        val e = env(during80639, s)
        runBlocking { e.loader.running("JP", during80639) }
        e.clock += 9 * 60 * 1000L
        runBlocking { e.loader.running("JP", during80639) }
        assertEquals(1, s.requests.size)
    }

    @Test
    fun homeListOlderThanTenMinutesIsNotDownloadedWhileAScriptRuns() {
        val s = FakeSource(mutableMapOf("export/JP/basic_event.json" to listJp))
        val e = env(during80639, s)
        runBlocking { e.loader.running("JP", during80639) }
        e.clock += 11 * 60 * 1000L
        e.allow = false
        val r = runBlocking { e.loader.running("JP", during80639) }
        assertEquals(listOf(80639), r.events?.running?.map { it.id })
        assertEquals(1, s.requests.size)
    }

    @Test
    fun pastEventListKeepsReusingAListOneHourOld() {
        val s = source5()
        val e = env(3000, s)
        runBlocking { e.past.pastList("JP", raw(), 3000) }
        e.clock += 3600 * 1000L
        runBlocking { e.past.pastList("JP", raw(), 3000) }
        assertEquals(1, s.requests.count { it == listPath })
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
        val r = runBlocking { e.past.pastList("JP", raw(), 3000) }
        assertEquals(listOf(5), r.rows?.map { it.eventId })
        assertNull(r.rows?.single()?.joinedAt)
        assertNull(r.rows?.single()?.kinds)
        assertEquals(listOf(listPath, warExportPath), s.requests.toList())
    }

    @Test
    fun pastListShowsKindsOnlyWhenTheDetailIsAlreadyCached() {
        val s = source5()
        val e = env(3000, s)
        File(e.dir, EventMissionStore.fileName("nice/JP/event/5")).also { it.parentFile.mkdirs() }.writeText(event5)
        val r = runBlocking { e.past.pastList("JP", raw(), 3000) }
        assertEquals(listOf(EventKind.Mission), r.rows?.single()?.kinds)
        assertEquals(listOf(listPath, warExportPath), s.requests.toList())
    }

    @Test
    fun openingADetailFetchesExactlyTheEventFileAndItsWarFiles() {
        val s = source5()
        val e = env(3000, s)
        val missions = """[{"missionId":5001,"missionProgressType":5,"updatedAt":9}]"""
        val r = runBlocking { e.past.pastDetail("JP", 5, raw(missions = missions)) }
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
        runBlocking { e.past.pastDetail("JP", 5, raw()) }
        assertTrue(s.requests.none { it.contains("/quest/") })
    }

    @Test
    fun anOpenedDetailStaysInMemoryAndIsNotFetchedAgain() {
        val s = source5()
        val e = env(3000, s)
        runBlocking { e.past.pastDetail("JP", 5, raw()) }
        s.requests.clear()
        File(e.dir, EventMissionStore.fileName("nice/JP/event/5")).delete()
        val r = runBlocking { e.past.pastDetail("JP", 5, raw()) }
        assertNotNull(r.detail)
        assertEquals(emptyList(), s.requests.toList())
    }

    @Test
    fun openingAnotherDetailReleasesThePreviousMapAndCanReadItFromDisk() = runBlocking {
        val s = source5()
        s.bodies["nice/JP/event/6"] = """{"id":6,"name":"six","warIds":[11]}"""
        val e = env(3000, s)
        assertNotNull(e.past.pastDetail("JP", 5, raw()).detail)
        assertNotNull(e.past.pastDetail("JP", 6, raw()).detail)
        s.requests.clear()
        e.allow = false
        val file = File(e.dir, EventMissionStore.fileName("nice/JP/event/5"))
        val original = file.readBytes()
        assertTrue(file.delete())
        val unavailable = e.past.pastDetail("JP", 5, raw())
        assertNull(unavailable.detail)
        assertTrue(unavailable.blocked)
        file.writeBytes(original)
        assertNotNull(e.past.pastDetail("JP", 5, raw()).detail)
        assertTrue(s.requests.isEmpty())
    }

    @Test
    fun noDetailIsDownloadedWhileAScriptRuns() {
        val s = source5()
        val e = env(3000, s)
        e.allow = false
        val r = runBlocking { e.past.pastDetail("JP", 5, raw()) }
        assertNull(r.detail)
        assertTrue(r.blocked)
        assertEquals(emptyList(), s.requests.toList())
    }

    @Test
    fun aMissingWarFileLeavesTheQuestsIncompleteAndIsNotKeptInMemory() {
        val s = source5()
        s.bodies.remove("nice/JP/war/12")
        val e = env(3000, s)
        val r = runBlocking { e.past.pastDetail("JP", 5, raw()) }
        assertNotNull(r.detail)
        assertTrue(r.questsIncomplete)
        s.requests.clear()
        runBlocking { e.past.pastDetail("JP", 5, raw()) }
        assertTrue(s.requests.any { it == "nice/JP/war/12" })
    }

    @Test
    fun questClearCountsComeFromUserQuest() {
        val s = source5()
        val e = env(3000, s)
        val quests = """[{"questId":101,"clearNum":42,"questPhase":1},{"questId":999,"clearNum":8}]"""
        val r = runBlocking { e.past.pastDetail("JP", 5, raw(quests = quests)) }
        assertEquals(42, r.detail?.quests?.free?.single()?.clears)
    }

    private val clearedIn5 = """[{"questId":101,"clearNum":3,"createdAt":1500,"updatedAt":1600}]"""

    @Test
    fun aQuestClearAddsTheEventThroughTheStoredCompactIndex() {
        val s = source5()
        val e = env(3000, s)
        val r = runBlocking { e.past.pastList("JP", raw(events = "[]", quests = clearedIn5), 3000) }
        assertEquals(listOf(5), r.rows?.map { it.eventId })
        assertEquals(1500L, r.rows?.single()?.joinedAt)
        assertEquals(false, r.fromCache)
        val stored = File(e.dir, indexFile)
        assertTrue(stored.exists())
        val index = assertNotNull(WarQuestIndex.decode(stored.readText()))
        assertEquals(setOf(11, 12), index.questsByWar.keys)
        assertEquals(setOf(EventMissionStore.fileName(listPath), indexFile), e.dir.list()!!.toSet())
    }

    @Test
    fun aClearedQuestWithZeroClearsAddsNothing() {
        val s = source5()
        val e = env(3000, s)
        val quests = """[{"questId":101,"clearNum":0,"createdAt":1500,"updatedAt":1600}]"""
        val r = runBlocking { e.past.pastList("JP", raw(events = "[]", quests = quests), 3000) }
        assertEquals(emptyList(), r.rows)
    }

    @Test
    fun withoutTheWarExportTheListUsesPointsAndMissionsAndIsMarked() {
        val s = source5()
        s.bodies.remove(warExportPath)
        val e = env(3000, s)
        val r = runBlocking { e.past.pastList("JP", raw(events = "[]", quests = clearedIn5), 3000) }
        assertEquals(emptyList(), r.rows)
        assertTrue(r.fromCache)
        val points = """[{"eventId":5,"groupId":0,"value":10,"createdAt":1200,"updatedAt":1300}]"""
        val withPoints = runBlocking { e.past.pastList("JP", raw(events = "[]", points = points), 3000) }
        assertEquals(listOf(5), withPoints.rows?.map { it.eventId })
        assertEquals(1200L, withPoints.rows?.single()?.joinedAt)
        assertTrue(withPoints.fromCache)
    }

    @Test
    fun aFailedWarExportDownloadFallsBackAndIsMarked() {
        val s = source5()
        val e = env(3000, s)
        runBlocking { e.past.pastList("JP", raw(), 3000) }
        File(e.dir, indexFile).delete()
        s.failing = true
        s.requests.clear()
        val r = runBlocking { e.past.pastList("JP", raw(events = "[]", quests = clearedIn5), 3000) }
        assertEquals(emptyList(), r.rows)
        assertTrue(r.fromCache)
        assertEquals(listOf(warExportPath), s.requests.toList())
    }

    @Test
    fun aMalformedWarExportIsNotStoredAndTheListIsMarked() {
        val s = source5()
        s.bodies[warExportPath] = warExport5.dropLast(30)
        val e = env(3000, s)
        val r = runBlocking { e.past.pastList("JP", raw(events = "[]", quests = clearedIn5), 3000) }
        assertEquals(emptyList(), r.rows)
        assertTrue(r.fromCache)
        assertTrue(!File(e.dir, indexFile).exists())
    }

    @Test
    fun aFreshIndexIsNotDownloadedAgainAndAStaleOneIs() {
        val s = source5()
        val e = env(3000, s)
        runBlocking { e.past.pastList("JP", raw(), 3000) }
        runBlocking { e.past.pastList("JP", raw(), 3000) }
        assertEquals(1, s.requests.count { it == warExportPath })
        e.clock += EventMissionLoader.LIST_MAX_AGE_MS + 1000
        runBlocking { e.past.pastList("JP", raw(), 3000) }
        assertEquals(2, s.requests.count { it == warExportPath })
    }

    @Test
    fun whileAScriptRunsTheStoredIndexIsUsedAndNothingIsDownloaded() {
        val s = source5()
        val e = env(3000, s)
        runBlocking { e.past.pastList("JP", raw(), 3000) }
        e.clock += EventMissionLoader.LIST_MAX_AGE_MS + 1000
        e.allow = false
        s.requests.clear()
        val r = runBlocking { e.past.pastList("JP", raw(events = "[]", quests = clearedIn5), 3000) }
        assertEquals(listOf(5), r.rows?.map { it.eventId })
        assertTrue(r.fromCache)
        assertEquals(emptyList(), s.requests.toList())
    }

    @Test
    fun aScriptStartingDuringTheWarExportDownloadStopsItAndStoresNothing() {
        val s = source5()
        val e = env(3000, s)
        runBlocking { e.loader.running("JP", 3000) }
        var reads = 0
        s.onRead = { if (++reads > 3) e.allow = false }
        val r = runBlocking { e.past.pastList("JP", raw(events = "[]", quests = clearedIn5), 3000) }
        assertEquals(emptyList(), r.rows)
        assertTrue(r.fromCache)
        assertTrue(!File(e.dir, indexFile).exists())
        assertTrue(e.dir.list()!!.none { it.endsWith(".tmp") })
    }

    @Test
    fun aDerivedDownloadOverItsLimitIsNotStored() {
        val s = FakeSource(mutableMapOf("export/JP/nice_war.json" to warExport5))
        val e = env(3000, s)
        val r = e.store.obtainDerived(
            "export/JP/nice_war.json",
            "index/JP/war_quests",
            16,
            { true },
            { input -> input.readBytes().size.toString() },
        ) { _, _ -> true }
        assertNull(r.text)
        assertTrue(r.failed)
        assertTrue(!File(e.dir, indexFile).exists())
    }
}
