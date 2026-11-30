package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.Collections
import java.util.zip.GZIPOutputStream
import kotlin.system.measureTimeMillis
import kotlin.test.*

/** A hand-made export in the shape of Atlas's `nice_war.json`, with fields the summary must drop. */
internal const val NICE_WAR_FIXTURE = """[
 {"id":100,"name":"특이점F","longName":"특이점F\n염상오염도시 후유키","eventId":0,"eventName":"","age":"-","banner":null,"script":"x",
  "spots":[{"id":10001,"name":"미확인좌표 X-A","image":"https://example.invalid/spot.png","x":1,"quests":[
    {"id":1000000,"name":"프롤로그","type":"main","flags":["enableFollowQuest"],"recommendLv":"0","afterClear":"close",
     "phases":[1],"spotName":"미확인좌표 X-A","gifts":[{"id":1,"objectId":2}],"phaseScripts":[],"releaseConditions":[{"type":"x"}]},
    {"id":93000001,"name":"교회 터","type":"free","flags":[],"recommendLv":"90++","phases":[1,2,3],"spotName":"교회 터","consume":40}
  ]}]},
 {"id":1001,"name":"강화 퀘스트","longName":"강화 퀘스트","eventId":0,"eventName":"",
  "spots":[{"name":"강화 퀘스트","quests":[{"id":94002501,"name":"강화 퀘스트 스파르타쿠스","type":"event","flags":["noDisplayRemain"],"recommendLv":"60","spotName":"강화 퀘스트"}]}]},
 {"id":1002,"name":"요일 퀘스트","longName":"요일 퀘스트","eventId":0,"eventName":"",
  "spots":[{"name":"보물고","quests":[{"id":94006801,"name":"보물고의 문 초급","type":"event","flags":[],"recommendLv":"20","spotName":"보물고"}]}]},
 {"id":1003,"name":"막간의 이야기","longName":"막간의 이야기","eventId":0,"eventName":"",
  "spots":[{"name":"칼데아","quests":[{"id":91000101,"name":"막간: 별의 검","type":"friendship","flags":[],"recommendLv":"70","spotName":"칼데아"}]}]},
 {"id":9100,"name":"서유기","longName":"서유기\n이벤트 전쟁","eventId":80001,"eventName":"서유기 이벤트",
  "spots":[{"name":"오행산","quests":[
    {"id":94010101,"name":"레이드 보스","type":"event","flags":["raid"],"recommendLv":"90+","spotName":"오행산"},
    {"id":94010102,"name":"이벤트 스토리","type":"event","flags":["noBattle"],"recommendLv":"1","spotName":"오행산"},
    {"id":94010103,"name":"이벤트 프리","type":"event","flags":[],"recommendLv":"90","spotName":"오행산"},
    {"id":94010103,"name":"같은 퀘스트의 사본","type":"event","flags":[],"recommendLv":"90","spotName":"다른 곳"}
  ]}]}
]"""

/** The Grand Duel shape of JP's `nice_war`: a parent war without quests, class wars below it, and the event proxy war. */
private const val GRAND_DUEL_FIXTURE = """[
 {"id":8395,"name":"冠位戴冠戦","longName":"冠位戴冠戦","flags":["changeDispClosedMessage"],"parentWarId":0,"eventId":0,"eventName":"","spots":[]},
 {"id":8396,"name":"冠位戴冠戦
セイバー","longName":"冠位戴冠戦
セイバー","flags":["changeDispClosedMessage"],"parentWarId":8395,"eventId":0,"eventName":"",
  "spots":[{"name":"冠位戴冠戦","quests":[{"id":94145400,"name":"セイバー 1","type":"event","flags":["noDisplayRemain"],"recommendLv":"90++","spotName":"冠位戴冠戦"}]}]},
 {"id":8413,"name":"冠位名代戦
エクストラ","longName":"冠位名代戦
エクストラ","parentWarId":8395,"eventId":80637,"eventName":"冠位名代戦",
  "spots":[{"name":"名代","quests":[{"id":94149901,"name":"名代 1","type":"event","flags":["raid","raidConnection"],"recommendLv":"90++","spotName":"名代"}]}]},
 {"id":8400,"name":"失われた創世","longName":"失われた創世","parentWarId":0,"eventId":80559,"eventName":"失われた創世",
  "spots":[{"name":"方舟","quests":[{"id":94147001,"name":"方舟 1","type":"event","flags":["raid"],"recommendLv":"90","spotName":"方舟"}]}]},
 {"id":100,"name":"特異点F","longName":"特異点F","parentWarId":0,"eventId":0,"eventName":"",
  "spots":[{"name":"冬木","quests":[{"id":93000001,"name":"教会跡","type":"free","flags":[],"recommendLv":"90","spotName":"教会跡"}]}]}
]"""

/** Ids and names as in JP's export: copies of one Grand Duel quest, and two story quests of one war that are different quests. */
private const val DUEL_COPIES_FIXTURE = """[
 {"id":8395,"name":"冠位戴冠戦","longName":"冠位戴冠戦","parentWarId":0,"eventId":0,"eventName":"","spots":[]},
 {"id":8396,"name":"冠位戴冠戦
セイバー","longName":"冠位戴冠戦
セイバー","parentWarId":8395,"eventId":0,"eventName":"",
  "spots":[{"name":"冠位戴冠戦","quests":[
    {"id":94145401,"name":"冠位研鑽戦〔セイバー〕 Ⅰ","type":"event","flags":[],"recommendLv":"100","spotName":"冠位戴冠戦"},
    {"id":94145431,"name":"冠位研鑽戦〔セイバー〕 Ⅰ","type":"event","flags":[],"recommendLv":"100","spotName":"冠位戴冠戦"},
    {"id":94145402,"name":"冠位研鑽戦〔セイバー〕 Ⅱ","type":"event","flags":[],"recommendLv":"100","spotName":"冠位戴冠戦"}]}]},
 {"id":8407,"name":"冠位戴冠戦
キャスター","longName":"冠位戴冠戦
キャスター","parentWarId":8395,"eventId":0,"eventName":"",
  "spots":[{"name":"冠位戴冠戦","quests":[
    {"id":94151207,"name":"冠位研鑽戦〔キャスター〕 Ⅶ","type":"event","flags":[],"recommendLv":"100★★★","spotName":"冠位戴冠戦"},
    {"id":94151217,"name":"冠位研鑽戦〔キャスター〕 Ⅶ","type":"event","flags":[],"recommendLv":"100★★★","spotName":"冠位戴冠戦"},
    {"id":94151247,"name":"冠位研鑽戦〔キャスター〕 Ⅶ","type":"event","flags":[],"recommendLv":"100★★★","spotName":"冠位戴冠戦"}]}]},
 {"id":311,"name":"空想樹海決戦","longName":"空想樹海決戦","parentWarId":0,"eventId":0,"eventName":"",
  "spots":[{"name":"樹海","quests":[
    {"id":3001401,"name":"空想樹海決戦","type":"main","flags":[],"recommendLv":"","spotName":"樹海"},
    {"id":3001402,"name":"空想樹海決戦","type":"main","flags":[],"recommendLv":"","spotName":"樹海"}]}]}
]"""

private fun duelRow(id: Long) = row(id, 3)

private fun row(id: Long, clears: Long, challenges: Long = clears, last: Long = 1_700_000_000, phase: Long = 3) =
    """{"userId":"111","questId":$id,"questPhase":$phase,"clearNum":$clears,"challengeNum":$challenges,"lastStartedAt":$last,""" +
        """"createdAt":1600000000,"updatedAt":1700000001,"status":2,"expireAt":0,"isEternalOpen":false,"isNew":false}"""

private val ACCOUNT_TABLE = listOf(
    row(1000000, 1), row(93000001, 687, 690, last = 1_763_600_000), row(94002501, 1), row(94006801, 30, last = 1_763_000_000),
    row(91000101, 1), row(94010101, 120, last = 1_763_700_000), row(94010102, 1), row(94010103, 55), row(99999999, 4),
).joinToString(",", "[", "]")

class QuestRecordsTest {
    @TempDir lateinit var directory: File
    private val wars by lazy { GameNames.summarizeWars(NICE_WAR_FIXTURE) }
    private val records by lazy { questRecords(readUserQuest(ACCOUNT_TABLE), wars) }
    private fun ids(filter: QuestFilter, query: String = "", sort: QuestSort = QuestSort.Clears) =
        questView(records, filter, query, sort).rows.map { it.id }

    @Test fun theSummaryKeepsOnlyNamesTypesFlagsAndLevels() {
        val byId = wars.associateBy { it.id }
        assertEquals("특이점F 염상오염도시 후유키", byId.getValue(100).longName)
        assertEquals(null, byId.getValue(100).eventName)
        assertEquals("서유기 이벤트", byId.getValue(9100).eventName)
        val raid = byId.getValue(9100).quests.first { it.id == 94010101L }
        assertEquals(QuestNameSummary(94010101, "레이드 보스", "오행산", "event", "90+", raid = true, noBattle = false), raid)
        assertTrue(byId.getValue(9100).quests.first { it.id == 94010102L }.noBattle)
        // A quest listed twice in one war keeps its first entry.
        assertEquals(listOf("오행산"), byId.getValue(9100).quests.filter { it.id == 94010103L }.map { it.spot })
        val encoded = Json.encodeToString(wars)
        for (dropped in listOf("gifts", "phases", "releaseConditions", "banner", "image", "consume", "afterClear")) {
            assertFalse(dropped in encoded, dropped)
        }
    }

    @Test fun anExportWithoutQuestsIsRejected() {
        assertFails { GameNames.summarizeWars("""[{"id":1,"name":"x","spots":[]}]""") }
        assertFails { GameNames.summarizeWars(NICE_WAR_FIXTURE.dropLast(40)) }
    }

    @Test fun theReaderKeepsTheFourFieldsAndAcceptsQuotedNumbers() {
        val read = readUserQuest("""[{"questId":"5","questPhase":"2","clearNum":"7","challengeNum":9,"lastStartedAt":"100","other":{"a":[1]}},{"questId":0}]""")
        assertTrue(read.complete)
        assertEquals(listOf(UserQuestRow(5, 2, 7, 9, 100)), read.rows)
    }

    @Test fun aDamagedTableKeepsTheRowsBeforeTheDamage() {
        val read = readUserQuest("[" + row(1, 2) + "," + row(2, 3) + ",{\"questId\":3,\"clearNum\":" )
        assertFalse(read.complete)
        assertEquals(listOf(1L, 2L), read.rows.map { it.questId })
    }

    @Test fun theReaderStreamsRowsInsteadOfParsingTheWholeTable() {
        val text = (1..7000).joinToString(",", "[", "]") { row(90_000_000L + it, it.toLong()) }
        var consumed = 0L
        val stream = object : InputStream() {
            val inner = text.byteInputStream()
            override fun read(): Int = inner.read().also { if (it >= 0) consumed++ }
            override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len).also { if (it > 0) consumed += it }
        }
        val first = readUserQuestRows(stream).first()
        assertEquals(90_000_001L, first.questId)
        val total = text.toByteArray().size
        assertTrue(consumed < total / 10, "read $consumed of $total bytes for the first row")
    }

    @Test fun storyQuestsAreListedAndCountedUnderAll() {
        // 1000000 is a main story quest, 94010102 an event quest without a battle.
        assertTrue(1000000L in ids(QuestFilter.All))
        assertTrue(94010102L in ids(QuestFilter.All))
        assertTrue(94010102L in ids(QuestFilter.Event))
        val all = questView(records, QuestFilter.All, "", QuestSort.Clears)
        assertEquals(1L + 687 + 1 + 30 + 1 + 120 + 1 + 55 + 4, all.totalClears)
        assertEquals(9, all.clearedQuests)
        assertEquals(records.size, all.rows.size)
    }

    @Test fun eachChipIsDecidedFromThePublicData() {
        assertEquals(listOf(93000001L), ids(QuestFilter.Free))
        assertEquals(setOf(94010101L, 94010102L, 94010103L), ids(QuestFilter.Event).toSet())
        assertEquals(listOf(QuestFilter.All, QuestFilter.Free, QuestFilter.Event, QuestFilter.Daily, QuestFilter.Raid, QuestFilter.GrandDuel), QuestFilter.entries)
        // Interlude (war 1003) and rank-up (war 1001) quests have no chip of their own any more.
        assertEquals(emptySet(), records.single { it.id == 91000101L }.kinds)
        assertEquals(emptySet(), records.single { it.id == 94002501L }.kinds)
        assertEquals(listOf(94006801L), ids(QuestFilter.Daily))
        assertEquals(listOf(94010101L), ids(QuestFilter.Raid))
    }

    @Test fun theGrandDuelWarsAreToldApartByTheirParentWarAlone() {
        val grandDuel = GameNames.summarizeWars(GRAND_DUEL_FIXTURE)
        assertEquals(listOf(0L, 8395L, 8395L, 0L, 0L), grandDuel.map { it.parentWarId })
        val duel = questRecords(readUserQuest(listOf(94145400L, 94149901L, 94147001L, 93000001L).joinToString(",", "[", "]") { duelRow(it) }), grandDuel)
        fun kinds(id: Long) = duel.single { it.id == id }.kinds
        // Owner decision: a Grand Duel quest has no other kind, also the proxy war's raid quest in an event war.
        assertEquals(setOf(QuestFilter.GrandDuel), kinds(94145400))
        assertEquals(setOf(QuestFilter.GrandDuel), kinds(94149901))
        assertTrue(94149901L in questView(duel, QuestFilter.All, "", QuestSort.Clears).rows.map { it.id })
        assertFalse(94149901L in questView(duel, QuestFilter.Raid, "", QuestSort.Clears).rows.map { it.id })
        assertFalse(94149901L in questView(duel, QuestFilter.Event, "", QuestSort.Clears).rows.map { it.id })
        assertEquals(setOf(QuestFilter.Event, QuestFilter.Raid), kinds(94147001))
        assertEquals(setOf(QuestFilter.Free), kinds(93000001))
        assertEquals(setOf(94145400L, 94149901L), questView(duel, QuestFilter.GrandDuel, "", QuestSort.Clears).rows.map { it.id }.toSet())
        // The old fixture has no such war, as the KR export: the chip matches nothing.
        assertEquals(emptyList(), ids(QuestFilter.GrandDuel))
        assertEquals(QuestFilter.Raid, QuestFilter.entries[QuestFilter.entries.indexOf(QuestFilter.GrandDuel) - 1])
    }

    @Test fun aQuestWithoutANameShowsItsNumberOnlyUnderAllAndStaysSearchable() {
        val unknown = records.single { it.id == 99999999L }
        assertEquals(null, unknown.name)
        assertEquals(null, unknown.war)
        assertTrue(99999999L in ids(QuestFilter.All))
        for (filter in QuestFilter.entries - QuestFilter.All) assertFalse(99999999L in ids(filter), filter.name)
        assertEquals(listOf(99999999L), ids(QuestFilter.All, "#99999999"))
        assertEquals(listOf(99999999L), ids(QuestFilter.All, "9999999"))
    }

    @Test fun searchFindsQuestSpotWarAndEventNames() {
        assertEquals(listOf(93000001L), ids(QuestFilter.All, "교회"))
        assertEquals(setOf(94010101L, 94010102L, 94010103L), ids(QuestFilter.All, "오행산").toSet())
        assertEquals(setOf(1000000L, 93000001L), ids(QuestFilter.All, "후유키").toSet())
        assertEquals(setOf(94010101L, 94010102L, 94010103L), ids(QuestFilter.All, "서유기 이벤트").toSet())
        assertEquals(listOf(94010101L), ids(QuestFilter.Raid, " 오행산 "))
        assertEquals(emptyList(), ids(QuestFilter.Free, "오행산"))
    }

    @Test fun rowsCarryTheWarOrEventNameAndTheSpot() {
        val free = records.single { it.id == 93000001L }
        assertEquals("특이점F 염상오염도시 후유키", free.war)
        assertEquals("교회 터", free.spot)
        assertEquals(690, free.challenges)
        assertEquals(1_763_600_000, free.lastStartedAt)
        assertEquals("서유기 이벤트", records.single { it.id == 94010101L }.war)
    }

    @Test fun sortingByClearsLastRunAndName() {
        assertEquals(listOf(93000001L, 94010101L, 94010103L, 94006801L), ids(QuestFilter.All).take(4))
        assertEquals(listOf(94010101L, 93000001L, 94006801L), ids(QuestFilter.All, sort = QuestSort.LastRun).take(3))
        val byName = questView(records, QuestFilter.All, "", QuestSort.Name).rows
        assertEquals(99999999L, byName.last().id)
        assertEquals(byName.dropLast(1).map { it.name }, byName.dropLast(1).map { it.name }.sortedBy { it })
    }

    @Test fun oneRowPerQuestKeepsTheFurthestPhaseAndDoesNotAddClearsTwice() {
        val read = readUserQuest("[" + row(93000001, 5, phase = 2) + "," + row(93000001, 9, phase = 3) + "," + row(93000001, 1, phase = 1) + "]")
        val single = questRecords(read, wars).single()
        assertEquals(9, single.clears)
    }

    private val duelWars by lazy { GameNames.summarizeWars(DUEL_COPIES_FIXTURE) }
    private fun duelView(vararg rows: String, query: String = "") =
        questView(questRecords(readUserQuest(rows.joinToString(",", "[", "]")), duelWars), QuestFilter.All, query, QuestSort.Clears)

    @Test fun theCopiesOfAGrandDuelQuestAreOneRowAndTheTotalCountsThemOnce() {
        val view = duelView(row(94151207, 12), row(94151217, 12), row(94151247, 12), row(94145401, 3), row(94145431, 3))
        assertEquals(2, view.rows.size)
        assertEquals(12L + 3, view.totalClears)
        assertEquals(2, view.clearedQuests)
        assertEquals(12L, view.rows.first().clears)
    }

    @Test fun copiesWithDifferentCountsShowTheMostClearsAndTheLatestStart() {
        val view = duelView(row(94151207, 5, last = 1_763_900_000), row(94151217, 9, last = 1_763_100_000), row(94151247, 2, last = 1_763_500_000))
        val record = view.rows.single()
        assertEquals(94151217L, record.id)
        assertEquals(9L, record.clears)
        assertEquals(1_763_900_000L, record.lastStartedAt)
        assertEquals(9L, view.totalClears)
        // Equal clears: the copy started last is the one shown.
        val tie = duelView(row(94145401, 4, last = 1_763_000_000), row(94145431, 4, last = 1_763_800_000)).rows.single()
        assertEquals(94145431L, tie.id)
    }

    @Test fun aSearchByAnyIdOfTheCopiesFindsTheSingleRow() {
        for (id in listOf(94151207L, 94151217L, 94151247L)) {
            val rows = duelView(row(94151207, 5), row(94151217, 9), row(94151247, 2), row(94145401, 1), query = "#$id").rows
            assertEquals(listOf(94151217L), rows.map { it.id }, "search #$id")
        }
    }

    @Test fun anUnknownQuestAndDifferentQuestsAreNeverMerged() {
        val view = duelView(row(99999991, 2), row(99999992, 3), row(94145401, 1), row(94145402, 1), row(3001401, 6), row(3001402, 6))
        assertEquals(setOf(99999991L, 99999992L, 94145401L, 94145402L, 3001401L, 3001402L), view.rows.map { it.id }.toSet())
        assertEquals(6, view.rows.size)
        assertEquals(2L + 3 + 1 + 1 + 6 + 6, view.totalClears)
    }

    @Test fun sevenThousandRowsAreReadAndProjectedQuickly() {
        val table = (1..7000).joinToString(",", "[", "]") { row(if (it % 7 == 0) 93000001L + it else 90_000_000L + it, (it % 500).toLong(), last = 1_700_000_000L + it) }
        lateinit var view: QuestView
        // Warm-up so that class loading is not measured.
        questView(questRecords(readUserQuest(table), wars), QuestFilter.All, "", QuestSort.Clears)
        val readMs = measureTimeMillis { readUserQuest(table) }
        val read = readUserQuest(table)
        val projectMs = measureTimeMillis { view = questView(questRecords(read, wars), QuestFilter.All, "#9000", QuestSort.Name) }
        println("quest records: read 7,000 rows in $readMs ms, projected and searched in $projectMs ms")
        assertTrue(view.rows.isNotEmpty())
        assertTrue(readMs + projectMs < 2_000, "read $readMs ms + project $projectMs ms")
    }

    @Test fun theDashboardProjectionNeverParsesTheQuestTable() {
        // Not JSON: a parse of userQuest anywhere in dashboardData would throw.
        val state = AccountState(mapOf("userGame" to """[{"name":"x","lv":1}]""", "userQuest" to "not json {"), "[]", null, 100, 200)
        val data = dashboardData(state, GameNameMap())
        assertTrue(data.hasQuestRecords)
        assertFalse(dashboardData(AccountState(mapOf("userGame" to "[]"), "[]", null, 100, 200), GameNameMap()).hasQuestRecords)
    }

    @Test fun aGzipBodyIsUnzipped() {
        val zipped = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(NICE_WAR_FIXTURE.toByteArray()) } }.toByteArray()
        assertEquals(NICE_WAR_FIXTURE, decodedBody(zipped.inputStream(), "gzip").readBytes().decodeToString())
        assertEquals("plain", decodedBody("plain".byteInputStream(), null).readBytes().decodeToString())
    }

    // --- The name list cache ---

    private fun names(script: () -> Boolean = { false }, time: () -> Long = { 1000L }, download: (String) -> String) =
        GameNames(directory, download, time, script)

    @Test fun theListOfTheAccountsOwnServerIsUsedAndNeverTheOther() = runBlocking<Unit> {
        val urls = mutableListOf<String>()
        val cache = names { url -> if (url == AtlasVersions.INFO_URL) error("offline"); urls += url; NICE_WAR_FIXTURE }
        assertTrue(cache.questWars("JP", allowDownload = true).isNotEmpty())
        assertEquals(listOf("https://api.atlasacademy.io/export/JP/nice_war.json"), urls)
        assertTrue(File(directory, "jp_nice_war_summary.json").isFile)
        // A KR account with only the JP list cached gets no names.
        assertEquals(emptyList(), cache.questWars("KR", allowDownload = false))
        assertEquals(emptyList(), cache.questWars("NA", allowDownload = true))
    }

    @Test fun nothingIsDownloadedWhileAScriptRuns() = runBlocking<Unit> {
        var calls = 0
        val cache = names(script = { true }) { calls++; NICE_WAR_FIXTURE }
        assertEquals(emptyList(), cache.questWars("KR", allowDownload = true, force = true))
        assertEquals(0, calls)
        // The same holds with a cache of the version before parentWarId on disk: it stays and nothing is fetched.
        val old = oldCache()
        assertEquals(emptyList(), cache.questWars("JP", allowDownload = true, force = true))
        assertEquals(0, calls)
        assertTrue(old.isFile)
    }

    private fun oldCache(): File = File(directory, "jp_nice_war_summary.json").also {
        // Written by the version before parentWarId: no such key in any war.
        it.writeText("""[{"id":8396,"name":"冠位戴冠戦","quests":[{"id":94145400,"name":"セイバー 1","type":"event"}]}]""")
        File(directory, "jp_nice_war_summary.fetched").writeText("1000")
    }

    @Test fun aSummaryCachedBeforeTheParentWarFieldIsRebuiltAndNotMisread() = runBlocking<Unit> {
        oldCache()
        var calls = 0
        val cache = names { url -> if (url == AtlasVersions.INFO_URL) error("offline"); calls++; GRAND_DUEL_FIXTURE }
        // While a script runs the old file is neither used nor replaced.
        val running = GameNames(directory, { calls++; GRAND_DUEL_FIXTURE }, { 1000L }, { true })
        assertEquals(emptyList(), running.questWars("JP", allowDownload = true))
        assertEquals(0, calls)
        assertTrue("parentWarId" !in File(directory, "jp_nice_war_summary.json").readText())
        // Otherwise it counts as missing, although it is fresh by its age, and is downloaded again.
        val rebuilt = cache.questWars("JP", allowDownload = true, force = true)
        assertEquals(1, calls)
        assertEquals(8395L, rebuilt.single { it.id == 8396L }.parentWarId)
        assertTrue("parentWarId" in File(directory, "jp_nice_war_summary.json").readText())
        // The rebuilt file is current: no further download, and the script flag does not matter for reading it.
        assertEquals(rebuilt, cache.questWars("JP", allowDownload = true))
        assertEquals(rebuilt, running.questWars("JP", allowDownload = true))
        assertEquals(1, calls)
    }

    @Test fun anOldSummaryIsReplacedAtOnceEvenRightAfterAnAttempt() = runBlocking<Unit> {
        var calls = 0
        val body: (String) -> String = { url -> if (url == AtlasVersions.INFO_URL) error("offline"); calls++; GRAND_DUEL_FIXTURE }
        // The attempt that saved the old cache is a minute old: no wait applies to a cache that cannot be used.
        oldCache()
        File(directory, "jp_nice_war_summary.attempt").writeText("1000")
        val cache = names(time = { 61_000L }, download = body)
        assertEquals(5, cache.questWars("JP", allowDownload = true).size)
        assertEquals(1, calls)
        // With a script running nothing is fetched.
        oldCache()
        File(directory, "jp_nice_war_summary.attempt").writeText("1000")
        calls = 0
        assertEquals(emptyList(), GameNames(directory, body, { 61_000L }, { true }).questWars("JP", allowDownload = true))
        assertEquals(0, calls)
        // A failed attempt since the save keeps the wait, so a broken network does not loop.
        File(directory, "jp_nice_war_summary.attempt").writeText("30000")
        assertEquals(emptyList(), cache.questWars("JP", allowDownload = true))
        assertEquals(0, calls)
    }

    @Test fun aUsableSummaryWithARecentAttemptIsNotDownloadedAgain() = runBlocking<Unit> {
        var calls = 0
        val body: (String) -> String = { url -> if (url == AtlasVersions.INFO_URL) error("offline"); calls++; GRAND_DUEL_FIXTURE }
        val first = names(download = body).questWars("JP", allowDownload = true)
        assertEquals(1, calls)
        // Old by age, but the attempt is a minute old and the cache is in the current format: the wait applies.
        val later = 8 * 86_400_000L
        File(directory, "jp_nice_war_summary.attempt").writeText((later - 60_000L).toString())
        assertEquals(first, names(time = { later }, download = body).questWars("JP", allowDownload = true))
        assertEquals(1, calls)
    }

    @Test fun aDamagedDownloadLeavesTheOldSummaryInPlace() = runBlocking<Unit> {
        var body = NICE_WAR_FIXTURE
        var time = 1000L
        val cache = names(time = { time }) { url -> if (url == AtlasVersions.INFO_URL) error("offline"); body }
        val first = cache.questWars("KR", allowDownload = true)
        val file = File(directory, "nice_war_summary.json")
        val saved = file.readText()
        body = NICE_WAR_FIXTURE.substring(0, NICE_WAR_FIXTURE.length / 2)
        time += 8 * 86_400_000L
        assertEquals(first, cache.questWars("KR", allowDownload = true))
        assertEquals(saved, file.readText())
    }

    @Test fun aRetrySkipsTheWaitBetweenFailedAttempts() = runBlocking<Unit> {
        var calls = 0
        val cache = names { url -> if (url == AtlasVersions.INFO_URL) error("offline"); calls++; error("offline") }
        assertEquals(emptyList(), cache.questWars("KR", allowDownload = true))
        assertEquals(emptyList(), cache.questWars("KR", allowDownload = true))
        assertEquals(1, calls)
        cache.questWars("KR", allowDownload = true, force = true)
        assertEquals(2, calls)
    }

    // --- The loader ---

    private class Harness(scriptInitially: Boolean = false, private val cachedWars: List<QuestWarSummary>, private val fetchedWars: List<QuestWarSummary>) {
        val keys = MutableStateFlow(RecordsKey(1, "KR"))
        val running = MutableStateFlow(scriptInitially)
        val retries = MutableStateFlow(0)
        var reads = 0
        val calls: MutableList<Pair<Boolean, Boolean>> = Collections.synchronizedList(mutableListOf())
        val states: MutableList<QuestRecordsState> = Collections.synchronizedList(mutableListOf())
        /** When set, the volatile script flag; otherwise it follows [running], as both do in the app. */
        @Volatile var flag: Boolean? = null
        val loader = RecordsLoader(
            readTable = { reads++; ACCOUNT_TABLE },
            parse = ::readUserQuest,
            names = { _, allow, force -> calls += allow to force; if (allow && !running.value) fetchedWars else cachedWars },
            hasNames = { it.isNotEmpty() },
            project = ::questRecords,
            scriptRunning = running,
            isScriptRunning = { flag ?: running.value },
        )
        val scope = CoroutineScope(Dispatchers.Default)
        fun start() { scope.launch { loader.load("u", keys, retries).collect { states += it } } }
        suspend fun until(what: String, check: (QuestRecordsState) -> Boolean) = withTimeout(5_000) {
            while (states.lastOrNull()?.let(check) != true) delay(10)
        }.also { assertTrue(states.last().let(check), what) }
    }

    @Test fun nothingIsRebuiltWhileAScriptRunsAndTheBuildFollowsItsEnd() = runBlocking<Unit> {
        val h = Harness(cachedWars = wars, fetchedWars = wars)
        try {
            h.start()
            h.until("names") { it.names == RecordNameStatus.Ready && it.records != null }
            assertEquals(1, h.reads)
            h.running.value = true
            h.keys.value = RecordsKey(2, "KR")
            h.until("paused") { it.paused }
            delay(100)
            assertEquals(1, h.reads)
            h.running.value = false
            h.until("rebuilt") { !it.paused && it.records != null }
            assertEquals(2, h.reads)
        } finally { h.scope.cancel() }
    }

    @Test fun anAccountUpdateBeforeTheScriptFlowIsNotRebuiltWhenTheFlagSaysRunning() = runBlocking<Unit> {
        val h = Harness(cachedWars = wars, fetchedWars = wars)
        try {
            h.start()
            h.until("names") { it.names == RecordNameStatus.Ready && it.records != null }
            val before = h.states.size
            // The script has started (the flag is set first) but the flow has not delivered it yet; then the account changes.
            h.flag = true
            h.keys.value = RecordsKey(2, "KR")
            withTimeout(5_000) { while (h.states.size == before) delay(10) }
            assertTrue(h.states.last().paused)
            assertEquals(1, h.reads)
            assertFalse(h.running.value)
        } finally { h.scope.cancel() }
    }

    @Test fun noDownloadIsAskedForWhileAScriptRuns() = runBlocking<Unit> {
        val h = Harness(scriptInitially = true, cachedWars = emptyList(), fetchedWars = wars)
        try {
            h.start()
            h.until("waiting") { it.names == RecordNameStatus.Waiting }
            assertTrue(h.states.last().records!!.all { it.name == null })
            assertEquals(listOf(false to false), h.calls.toList())
            h.running.value = false
            h.until("names after the script") { it.names == RecordNameStatus.Ready }
            assertTrue(true to false in h.calls)
            assertEquals(1, h.reads)
            assertEquals("교회 터", h.states.last().records!!.single { it.id == 93000001L }.name)
        } finally { h.scope.cancel() }
    }

    @Test fun aFailedDownloadShowsNumbersAndTheRetryForcesANewAttempt() = runBlocking<Unit> {
        val h = Harness(cachedWars = emptyList(), fetchedWars = emptyList())
        try {
            h.start()
            h.until("missing") { it.names == RecordNameStatus.Missing }
            assertTrue(h.states.last().records!!.isNotEmpty())
            h.retries.value = 1
            withTimeout(5_000) { while (true to true !in h.calls) delay(10) }
            assertEquals(1, h.reads)
        } finally { h.scope.cancel() }
    }
}
