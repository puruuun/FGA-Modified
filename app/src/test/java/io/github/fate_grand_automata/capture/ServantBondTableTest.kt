package io.github.fate_grand_automata.capture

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

class ServantBondTableTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val artoria = listOf(
        3000L, 9125L, 15250L, 21375L, 27500L, 310000L, 610000L, 930000L, 1270000L, 1640000L, 2730000L, 3960000L,
        5320000L, 6820000L, 8460000L, 13460000L,
    )
    private val other = listOf(4000L, 12000L, 20000L, 28000L)
    private val export = """[
        {"id":100100,"name":"Artoria","type":"normal","className":"saber","bondGrowth":${artoria.joinToString(
        ",",
        "[",
        "]",
    )},"skills":[{"id":1,"detail":"ignored"}]},
        {"id":200100,"bondGrowth":${other.joinToString(",", "[", "]")}},
        {"id":300100,"name":"No bond table","bondGrowth":[]}
    ]"""

    private fun servant(id: Long, level: Long?, points: Long?) =
        DashboardServant(id, null, level, points, null, emptyList(), null)

    private fun table() = ServantBondTable.parse(export.byteInputStream())!!

    @Test fun extractionKeepsOnlyTheIdAndItsBondGrowth() {
        val t = table()
        assertEquals(setOf(100100L, 200100L), t.growth.keys)
        assertEquals(artoria, t.growth[100100L])
        assertEquals(other, t.growth[200100L])
    }

    @Test fun pointsWithinTheLevelAtLevelZeroAMiddleLevelAndLevel14() {
        val t = table()
        assertEquals(0L, t.inLevel(servant(100100, 0, 0)))
        assertEquals(1000L, t.inLevel(servant(100100, 0, 1000)))
        assertEquals(730000L, t.inLevel(servant(100100, 9, 2000000)))
        assertEquals(200000L, t.inLevel(servant(100100, 13, 5520000)))
        assertEquals(180000L, t.inLevel(servant(100100, 14, 7000000)))
    }

    @Test fun theRealCurveOfServant100100GivesPointsPastTheCurrentLevelStart() {
        val t = table()
        assertEquals(BondNext.Points(200_000L, 13), servant(100100, 13, 5_520_000).bondNext(t))
        assertEquals(BondNext.Points(1_000L, 33), servant(100100, 0, 1_000).bondNext(t))
    }

    @Test fun aServantAtItsReleasedCapShowsZeroEvenWithPointsLeft() {
        val t = table()
        val capped = servant(100100, 13, 5_520_000).copy(bondExceed = 3)
        assertEquals(BondNext.Capped, capped.bondNext(t))
        assertEquals(BondNext.Points(200_000L, 13), capped.copy(bondExceed = 4).bondNext(t))
        assertEquals(BondNext.Points(200_000L, 13), servant(100100, 13, 5_520_000).bondNext(t))
        assertEquals(BondNext.Capped, servant(800100, 5, 100).copy(bondExceed = 0).bondNext(t))
        assertEquals(BondNext.Capped, servant(100100, 10, 100).copy(bondExceed = 0).bondNext(null))
    }

    @Test fun levelFifteenAtTheCapShowsZeroAndShowsItsPointsOnceSixteenIsReleased() {
        val t = table()
        assertEquals(BondNext.Capped, servant(100100, 15, 8_460_000).copy(bondExceed = 5).bondNext(t))
        assertEquals(
            BondNext.Points(434_344L, 8),
            servant(100100, 15, 8_894_344).copy(bondExceed = 6).bondNext(t),
        )
    }

    @Test fun anUnknownOrOutOfRangeServantGivesTheLevelOnly() {
        val t = table()
        assertNull(servant(999, 3, 100).bondNext(t))
        assertNull(servant(200100, 9, 100).bondNext(t))
        assertNull(servant(100100, 9, 1_000_000).bondNext(t))
        assertNull(servant(100100, null, 10).bondNext(t))
        assertNull(servant(100100, 3, null).bondNext(t))
        assertNull(servant(100100, 3, 100).bondNext(null))
        assertEquals(BondNext.Points(100L, 1), servant(100100, 3, 15350L).bondNext(t))
    }

    @Test fun theStoredTableReadsBackTheSame() {
        val text = table().encode()
        val back = assertNotNull(ServantBondTable.decode(text))
        assertEquals(table().growth, back.growth)
        assertTrue(text.length < 1000)
    }

    @Test fun aStoredTableOfAnotherVersionOrWithoutServantsIsRefused() {
        assertNull(ServantBondTable.decode("""{"version":99,"servants":[{"id":1,"growth":[1]}]}"""))
        assertNull(ServantBondTable.decode("""{"version":1,"servants":[]}"""))
        assertNull(ServantBondTable.decode("not json"))
    }

    private class Source(val bodies: Map<String, String>) : EventMissionSource {
        val requests = mutableListOf<String>()
        var failing = false
        override fun open(path: String): InputStream? {
            requests += path
            if (failing) throw IOException("network")
            return bodies[path]?.byteInputStream()
        }
    }

    private val exportPath = "export/JP/nice_servant.json"
    private val storedFile get() = EventMissionStore.fileName("index/JP/servant_bond")
    private val hour = 3600L * 1000

    @Test fun theLoaderStoresOnlyTheSmallTableAndNeverTheExport() {
        val dir = tmp.newFolder()
        val source = Source(mapOf(exportPath to export))
        val loader = EventInfoLoader(EventMissionStore(dir, source, { true }) { 1_000_000L })
        val result = runBlocking { loader.bondTable("JP") }
        assertEquals(artoria, result.table?.growth?.get(100100L))
        assertEquals(listOf(storedFile), dir.list()!!.toList())
        assertTrue(File(dir, storedFile).length() < export.length)
    }

    @Test fun aFreshStoredTableIsReadWithoutDownloadingAgain() {
        val dir = tmp.newFolder()
        val source = Source(mapOf(exportPath to export))
        var clock = 1_000_000L
        val loader = EventInfoLoader(EventMissionStore(dir, source, { true }) { clock })
        runBlocking { loader.bondTable("JP") }
        clock += hour
        val again = runBlocking { loader.bondTable("JP") }
        assertEquals(artoria, again.table?.growth?.get(100100L))
        assertEquals(1, source.requests.size)
    }

    @Test fun aFailedRefreshFallsBackToTheStoredTable() {
        val dir = tmp.newFolder()
        val source = Source(mapOf(exportPath to export))
        var clock = 1_000_000L
        val loader = EventInfoLoader(EventMissionStore(dir, source, { true }) { clock })
        runBlocking { loader.bondTable("JP") }
        clock += 24 * hour
        source.failing = true
        val again = runBlocking { loader.bondTable("JP") }
        assertEquals(artoria, again.table?.growth?.get(100100L))
        assertTrue(again.degraded)
    }

    @Test fun withoutAnyTableTheResultIsNullAndNothingIsFetchedWhileAScriptRuns() {
        val source = Source(mapOf(exportPath to export))
        val blocked = EventInfoLoader(EventMissionStore(tmp.newFolder(), source, { false }) { 1_000_000L })
        val result = runBlocking { blocked.bondTable("JP") }
        assertNull(result.table)
        assertTrue(source.requests.isEmpty())
        source.requests.clear()
        val missing = EventInfoLoader(EventMissionStore(tmp.newFolder(), Source(emptyMap()), { true }) { 1L })
        assertNull(runBlocking { missing.bondTable("JP") }.table)
        assertNull(runBlocking { missing.bondTable("NA") }.table)
    }
}
