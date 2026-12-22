package io.github.fate_grand_automata.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class DailySummaryTest {
    @TempDir lateinit var directory: File

    private val kst0300 = 1_797_184_800L
    private val kst0359 = kst0300 + 59 * 60
    private val kst0400 = kst0300 + 60 * 60
    private val day = 24L * 60 * 60

    private fun kr(path: String) = "https://yfgo-game.netmarble.com/$path"
    private fun jp(path: String) = "https://game.fate-go.jp/$path"
    private fun body(text: String) = Json.parseToJsonElement(text).jsonObject
    private fun login(id: Int, golden: Int, stone: Int = 30) = body(
        """{"response":[{"nid":"login","resCode":"00"}],
        "cache":{"replaced":{"userGame":[{"userId":$id,"name":"M","stone":$stone,"qp":1000,"mana":5,"rarePri":2}],
        "userItem":[{"userId":$id,"itemId":100,"num":$golden},{"userId":$id,"itemId":101,"num":7}]}}}""",
    )
    private fun golden(id: Int, num: Int) =
        body("""{"cache":{"updated":{"userItem":[{"userId":$id,"itemId":100,"num":$num}]}}}""")

    private fun store(writer: DailySummaryWriter? = dailySummaryWriter { GameNameMap() }) =
        CaptureAccounts(daily = writer).apply { load(directory) }

    private val accounts get() = File(directory, "accounts")
    private fun summaryFile(id: String) = DailySummaryStore.file(accounts, id)
    private fun rows(id: String) = DailySummaryStore.rows(summaryFile(id))

    private fun row(date: String, golden: Long, stone: Long = 30, servants: DailyServants? = null) =
        DailySummaryRow(date, 0, mapOf("2" to stone, "1" to 1000L), mapOf("100" to golden), servants)

    private fun dateBefore(days: Long, now: Long = kst0400) = GameDate.of(now - days * day)

    @Test fun aKrStateSavedAt0359KstLandsOnThePreviousGameDate() {
        val store = store()
        store.apply(kr("login/top"), login(7001, 3), kst0359)
        store.save()
        assertEquals(listOf("2026-12-13"), rows("7001").map { it.date })
    }

    @Test fun aKrStateSavedAt0400KstLandsOnTheNewGameDate() {
        val store = store()
        store.apply(kr("login/top"), login(7001, 3), kst0400)
        store.save()
        assertEquals(listOf("2026-12-14"), rows("7001").map { it.date })
    }

    @Test fun aJpStateFollowsTheSame0400Boundary() {
        val store = store()
        store.apply(jp("login/top"), login(8001, 3), kst0359)
        store.save()
        assertEquals("JP", store.serverOf("8001"))
        assertEquals(listOf("2026-12-13"), rows("8001").map { it.date })
        store.apply(jp("item/use"), golden(8001, 4), kst0400)
        store.save()
        assertEquals(listOf("2026-12-13", "2026-12-14"), rows("8001").map { it.date })
        assertEquals(listOf(3L, 4L), rows("8001").map { it.fruits["100"] })
    }

    @Test fun twoSavesOnTheSameGameDateLeaveOneRowWithTheLaterValues() {
        val store = store()
        store.apply(kr("login/top"), login(7001, 3), kst0400)
        store.save()
        store.apply(kr("item/use"), golden(7001, 9), kst0400 + 3600)
        store.save()
        val saved = rows("7001").single()
        assertEquals("2026-12-14", saved.date)
        assertEquals(9L, saved.fruits["100"])
        assertEquals(kst0400 + 3600, saved.savedAt)
    }

    @Test fun theFileHasVersionOneAndTheDashboardResourceAndFruitKeys() {
        val store = store()
        store.apply(kr("login/top"), login(7001, 3, stone = 42), kst0400)
        store.save()
        val tree = Json.parseToJsonElement(summaryFile("7001").readText()).jsonObject
        assertEquals(1, tree["version"]!!.jsonPrimitive.int)
        val saved = tree["rows"]!!.jsonArray.single().jsonObject
        assertEquals("2026-12-14", saved["date"]!!.jsonPrimitive.content)
        val resources = saved["resources"]!!.jsonObject
        assertEquals(listOf("2", "16", "4001", "49", "3", "18", "103", "1"), resources.keys.toList())
        assertEquals(42L, resources["2"]!!.jsonPrimitive.long)
        assertEquals(listOf("100", "101"), saved["fruits"]!!.jsonObject.keys.toList())
        assertNull(saved["servants"])
    }

    @Test fun rowsOlderThan35DaysAreDroppedOnWrite() {
        val file = summaryFile("7001")
        accounts.mkdirs()
        val today = GameDate.of(kst0400)
        val old = listOf(36L, 35L, 1L).map { row(dateBefore(it), it) }
        file.writeText(Json.encodeToString(DailySummaryFile.serializer(), DailySummaryFile(1, old)))
        assertTrue(DailySummaryStore.write(file, row(today, 0)))
        assertEquals(listOf(dateBefore(35), dateBefore(1), today), DailySummaryStore.rows(file).map { it.date })
    }

    @Test fun anUnreadableFileIsKeptAndNotOverwritten() {
        accounts.mkdirs()
        val file = summaryFile("7001").apply { writeText("{not json") }
        assertEquals(DailySummaryRead.Unreadable, DailySummaryStore.read(file))
        assertFalse(DailySummaryStore.write(file, row("2026-12-14", 1)))
        assertEquals("{not json", file.readText())

        val store = store()
        store.apply(kr("login/top"), login(7001, 3), kst0400)
        store.save()
        assertEquals("{not json", file.readText())
        assertNotNull(store.readState("7001"))
    }

    @Test fun aRowWithAnInvalidDateMakesTheFileUnreadableAndKept() {
        accounts.mkdirs()
        val text = """{"version":1,"rows":[{"date":"2026-13-40","savedAt":1,"resources":{},"fruits":{}}]}"""
        val file = summaryFile("7001").apply { writeText(text) }
        assertEquals(DailySummaryRead.Unreadable, DailySummaryStore.read(file))
        assertFalse(DailySummaryStore.write(file, row("2026-12-14", 1)))
        assertEquals(text, file.readText())
    }

    @Test fun aVersionTwoFileIsNotReadAndNotOverwritten() {
        accounts.mkdirs()
        val text = """{"version":2,"rows":[{"date":"2026-12-13","savedAt":1,"resources":{},"fruits":{}}]}"""
        val file = summaryFile("7001").apply { writeText(text) }
        assertEquals(DailySummaryRead.Newer, DailySummaryStore.read(file))
        assertEquals(emptyList(), DailySummaryStore.rows(file))
        assertFalse(DailySummaryStore.write(file, row("2026-12-14", 1)))
        assertEquals(text, file.readText())

        val store = store()
        store.apply(kr("login/top"), login(7001, 3), kst0400)
        store.save()
        assertEquals(text, file.readText())
    }

    @Test fun aSummaryWriterFailureDoesNotFailTheAccountSave() {
        val warnings = mutableListOf<String>()
        var calls = 0
        val store = CaptureAccounts(
            warn = { warnings += it },
            daily = DailySummaryWriter { _, _ ->
                calls++
                throw java.io.IOException("disk full")
            },
        ).apply { load(directory) }
        store.apply(kr("login/top"), login(7001, 3), kst0400)
        assertEquals(listOf("7001"), store.save())
        assertEquals(1, calls)
        assertTrue(File(accounts, "7001/account-state.json").isFile)
        assertTrue(File(accounts, "7001/summary.json").isFile)
        assertEquals("7001", File(accounts, "current").readText())
        assertFalse(store.hasUnsaved)
        assertEquals(listOf("writing the daily summary failed"), warnings)
        val reloaded = CaptureAccounts().apply { load(directory) }
        assertEquals(3, reloaded.summary("7001", kst0400)!!.goldenApples)
        assertFalse(summaryFile("7001").exists())
    }

    @Test fun deletingAnAccountRemovesItsSummaryFile() {
        val store = store()
        store.apply(kr("login/top"), login(7001, 3), kst0400)
        store.apply(kr("login/top"), login(7002, 3), kst0400)
        store.save()
        assertTrue(summaryFile("7001").isFile)
        assertTrue(summaryFile("7002").isFile)
        store.delete("7001")
        assertFalse(summaryFile("7001").exists())
        assertTrue(summaryFile("7002").isFile)
    }

    @Test fun clearingAllAccountsRemovesEverySummaryFile() {
        val store = store()
        store.apply(kr("login/top"), login(7001, 3), kst0400)
        store.save()
        assertTrue(summaryFile("7001").isFile)
        store.clear()
        assertFalse(summaryFile("7001").exists())
    }

    @Test fun theReadApiFileIsOnlyGivenForAKnownAccount() {
        val store = store()
        store.apply(kr("login/top"), login(7001, 3), kst0400)
        store.save()
        assertEquals(summaryFile("7001"), store.dailySummaryFile("7001"))
        assertNull(store.dailySummaryFile("7002"))
        assertNull(store.dailySummaryFile("../7001"))
    }

    @Test fun theChangeUsesTheRowExactlyNDaysAgo() {
        val rows = listOf(row(dateBefore(10), 1), row(dateBefore(7), 4, stone = 20), row(dateBefore(3), 6))
        val changes = dailyChanges(row(GameDate.of(kst0400), 10, stone = 25).values, rows, 7, kst0400)
        assertEquals(7, changes.days)
        assertEquals(dateBefore(7), changes.baseDate)
        assertEquals(DailyChange("100", 10, 6), changes.fruits.single())
        assertEquals(DailyChange("2", 25, 5), changes.resources.first())
    }

    @Test fun aMissingDayUsesTheNearestEarlierRow() {
        val rows = listOf(row(dateBefore(12), 1), row(dateBefore(9), 2), row(dateBefore(3), 6))
        val changes = dailyChanges(row(GameDate.of(kst0400), 10).values, rows, 7, kst0400)
        assertEquals(7, changes.days)
        assertEquals(dateBefore(9), changes.baseDate)
        assertEquals(DailyChange("100", 10, 8), changes.fruits.single())
    }

    @Test fun onlyNewerRowsUseTheOldestRowAndReportTheDaysCovered() {
        val rows = listOf(row(dateBefore(2), 5), row(dateBefore(4), 1))
        val changes = dailyChanges(row(GameDate.of(kst0400), 10).values, rows, 7, kst0400)
        assertEquals(4, changes.days)
        assertEquals(dateBefore(4), changes.baseDate)
        assertEquals(DailyChange("100", 10, 9), changes.fruits.single())
    }

    @Test fun theDaySpanCountsGameDatesAcrossThe0400Boundary() {
        val rows = listOf(row(GameDate.of(kst0359 - day), 1))
        val changes = dailyChanges(row(GameDate.of(kst0400), 10).values, rows, 7, kst0400)
        assertEquals(2, changes.days)
        assertEquals(DailyChange("100", 10, 9), changes.fruits.single())
    }

    @Test fun noRowsGiveNoChangeForAnyItem() {
        val current = row(GameDate.of(kst0400), 10, servants = DailyServants(5, 2, 9)).values
        val changes = dailyChanges(current, emptyList(), 7, kst0400)
        assertEquals(7, changes.days)
        assertNull(changes.baseDate)
        val all = changes.resources + changes.fruits + changes.servants
        assertTrue(all.isNotEmpty())
        assertTrue(all.all { it.change == null })
        assertEquals(DailyChange("100", 10, null), changes.fruits.single())
        assertEquals(DailyChange("allNp", 9, null), changes.servants.first())
    }

    @Test fun anItemMissingOnOneSideHasNoChangeInsteadOfZero() {
        val base = DailySummaryRow(dateBefore(7), 0, mapOf("2" to 10L), mapOf("101" to 3L), DailyServants(5, 2, 9))
        val current = DailySummaryValues(mapOf("2" to 10L, "16" to 4L), mapOf("100" to 1L), null)
        val changes = dailyChanges(current, listOf(base), 7, kst0400)
        assertEquals(listOf(DailyChange("2", 10, 0), DailyChange("16", 4, null)), changes.resources)
        assertEquals(listOf(DailyChange("100", 1, null), DailyChange("101", null, null)), changes.fruits)
        assertEquals(
            listOf(DailyChange("allNp", null, null)),
            changes.servants,
        )
    }

    @Test fun rowsAfterTodayAreNotUsedAsTheBase() {
        val rows = listOf(row(GameDate.of(kst0400 + 2 * day), 1))
        val changes = dailyChanges(row(GameDate.of(kst0400), 10).values, rows, 7, kst0400)
        assertNull(changes.baseDate)
        assertNull(changes.fruits.single().change)
    }

    private fun stockNames() = dashboardNames().copy(
        itemData = mapOf(
            6001L to AtlasBasic(6001, "Gem", "skillLvUp"),
            7001L to AtlasBasic(7001, "Piece", "tdLvUp"),
            6999L to AtlasBasic(6999, "Grail", "skillLvUp"),
            500L to AtlasBasic(500, "Material", "skillLvUp"),
            9000L to AtlasBasic(9000, "Event item", "eventItem"),
            1L to AtlasBasic(1, "Coin", "qp"),
        ),
    )

    @Test fun theItemTotalCountsGrailsMaterialsGemsAndPiecesOnly() {
        val items = mapOf("6001" to 10L, "7001" to 20L, "6999" to 3L, "500" to 100L, "9000" to 777L, "1" to 555L)
        assertEquals(133L, stockItemTotal(items, stockNames()))
    }

    @Test fun theItemTotalSkipsNegativeZeroUnknownAndNonNumericItems() {
        val items = mapOf("6001" to -5L, "7001" to 0L, "6999" to 3L, "123456" to 40L, "abc" to 9L)
        assertEquals(3L, stockItemTotal(items, stockNames()))
    }

    @Test fun theItemTotalIsNullWithoutItemsOrWithoutTheNameData() {
        assertNull(stockItemTotal(emptyMap(), stockNames()))
        assertNull(stockItemTotal(mapOf("6001" to 10L), dashboardNames().copy(itemData = emptyMap())))
    }

    @Test fun theRecentChangesListTheServantStatsInOrderWithTheItemTotal() {
        val names = stockNames()
        val base = DailySummaryRow(
            dateBefore(7),
            0,
            emptyMap(),
            emptyMap(),
            DailyServants(5, 2, 9, 70),
            mapOf("6001" to 4L, "9000" to 50L),
        )
        val current = DailySummaryValues(
            emptyMap(),
            emptyMap(),
            DailyServants(6, 3, 12, 77),
            mapOf("6001" to 10L, "9000" to 90L),
        )
        val changes = dailyChanges(current, listOf(base), 7, kst0400, itemTotal = { stockItemTotal(it, names) })
        assertEquals(
            listOf(
                DailyChange("allNp", 12, 3),
                DailyChange("bondSum", 77, 7),
                DailyChange("itemTotal", 10, 6),
            ),
            changes.servants,
        )
    }

    @Test fun homeChangesTakeTheItemTotalFromTheState() {
        val state = dashboardState("userItem" to """[{"itemId":6001,"num":10},{"itemId":9000,"num":90}]""")
        val changes = dailyRecentChangesOf(emptyList(), 7, kst0400, state, stockNames(), emptyList())
        assertEquals(DailyChange("itemTotal", 10, null), changes.servants.single { it.key == "itemTotal" })
    }

    @Test fun theStoredValuesMatchTheDashboardProjectionOfTheSameState() {
        val names = dashboardNames().copy(
            itemData = mapOf(
                94_065_901L to AtlasBasic(94_065_901, "Teapot", "friendshipUpItem"),
                94_065_902L to AtlasBasic(94_065_902, "Teapot 2", "friendshipUpItem"),
            ),
        )
        val state = dashboardState(
            "userGame" to """[{"userId":1,"stone":300,"qp":123456,"mana":800,"rarePri":40}]""",
            "userItem" to
                """[{"itemId":100,"num":3},{"itemId":101,"num":12},{"itemId":102,"num":400},{"itemId":16,"num":5},
                {"itemId":4001,"num":2},{"itemId":94065901,"num":4},{"itemId":94065902,"num":1},{"itemId":103,"num":6}]""",
            "userSvtCollection" to
                """[{"svtId":10,"status":2},{"svtId":11,"status":2},{"svtId":13,"status":2},{"svtId":14,"status":1}]""",
            "userSvt" to
                """[{"id":1,"svtId":10,"lv":90,"treasureDeviceLv1":3},{"id":2,"svtId":10,"lv":80,"treasureDeviceLv1":5},
                {"id":3,"svtId":13,"lv":80,"treasureDeviceLv1":2}]""",
            "userSvtAppendPassiveSkillLv" to
                """[{"userSvtId":1,"appendPassiveSkillNums":[100,101],"appendPassiveSkillLvs":[10,9]}]""",
            "userSvtCommandCode" to """[{"svtId":10,"userCommandCodeIds":[5,0,0,0,0]}]""",
        )
        val values = dailySummaryValues(state, names)
        assertEquals(dailySummaryValues(dashboardData(state, names)), values)
        assertEquals(
            listOf("2", "16", "4001", "teapots", "49", "3", "18", "103", "1"),
            values.resources.keys.toList(),
        )
        assertEquals(5L, values.resources["teapots"])
        assertEquals(listOf("100", "101", "102"), values.fruits.keys.toList())
        assertEquals(DailyServants(owned = 3, star5Np = 3, allNp = 3 + 0 + 2, bondSum = 0), values.servants)
        assertEquals(4L, values.items["94065901"])
        assertEquals(6L, values.items["103"])
        assertEquals(94_065_901L, values.teapotIcon)
    }

    @Test fun summaryNamesPreferKrRowsAndAddJpOnlyRows() {
        val kr = mapOf(1L to AtlasBasic(1, "KR", "normal", rarity = 5), 2L to AtlasBasic(2, "KR2", "normal"))
        val jp = mapOf(1L to AtlasBasic(1, "JP", "normal", rarity = 4), 3L to AtlasBasic(3, "JP3", "normal"))
        val names = DailySummaryNames { list, server ->
            if (list == "basic_servant") if (server == "KR") kr else jp else emptyMap()
        }.get()
        assertEquals(setOf(1L, 2L, 3L), names.servantData.keys)
        assertEquals("KR", names.servantData.getValue(1L).name)
        assertTrue(names.itemData.isEmpty())
    }

    @Test fun summaryNamesAreMergedAgainOnlyWhenASourceListChanges() {
        var kr = mapOf(1L to AtlasBasic(1, "KR", "normal"))
        val jp = mapOf(3L to AtlasBasic(3, "JP3", "normal"))
        val cache = DailySummaryNames { list, server ->
            if (list == "basic_servant") if (server == "KR") kr else jp else emptyMap()
        }
        val first = cache.get()
        assertSame(first, cache.get())
        kr = mapOf(1L to AtlasBasic(1, "KR new", "normal"))
        val second = cache.get()
        assertNotSame(first, second)
        assertEquals("KR new", second.servantData.getValue(1L).name)
        assertSame(second, cache.get())
    }

    @Test fun gameDatesConvertToEpochDaysAndBack() {
        assertEquals("2026-12-14", GameDate.of(kst0400))
        val epochDay = assertNotNull(GameDate.epochDay("2026-12-14"))
        assertEquals("2026-12-14", GameDate.ofEpochDay(epochDay))
        assertEquals(epochDay - 1, GameDate.epochDay("2026-12-13"))
        assertNull(GameDate.epochDay("2026-02-30"))
        assertNull(GameDate.epochDay("garbage"))
    }

    private class Posting : DiskRunner {
        val executor: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor()
        override fun <T> run(block: () -> T): T = block()
        override fun post(block: () -> Unit) {
            executor.execute(block)
        }
        override fun <T> afterPosted(block: () -> T): T =
            executor.submit(java.util.concurrent.Callable { block() }).get()
        fun drain() {
            executor.submit {}.get()
        }
    }

    @Test fun saveReturnsWhileTheSummaryWriterIsStillRunning() {
        val runner = Posting()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val store = CaptureAccounts(
            disk = runner,
            daily = DailySummaryWriter { _, _ ->
                started.countDown()
                release.await(10, TimeUnit.SECONDS)
                finished.countDown()
            },
        ).apply { load(directory) }
        store.apply(kr("login/top"), login(7001, 3), kst0400)
        try {
            assertEquals(listOf("7001"), store.save())
            assertTrue(started.await(5, TimeUnit.SECONDS))
            assertEquals(1L, finished.count)
            assertTrue(File(accounts, "7001/account-state.json").isFile)
        } finally {
            release.countDown()
            runner.drain()
            runner.executor.shutdown()
        }
        assertEquals(0L, finished.count)
    }

    private fun pendingWriteThen(action: (CaptureAccounts) -> Unit) {
        val runner = Posting()
        val release = CountDownLatch(1)
        val real = dailySummaryWriter { GameNameMap() }
        val store = CaptureAccounts(
            disk = runner,
            daily = DailySummaryWriter { file, state ->
                release.await(10, TimeUnit.SECONDS)
                real.write(file, state)
            },
        ).apply { load(directory) }
        store.apply(kr("login/top"), login(7001, 3), kst0400)
        store.save()
        val thread = Thread { action(store) }.apply { start() }
        Thread.sleep(200)
        release.countDown()
        thread.join(5000)
        runner.drain()
        runner.executor.shutdown()
        assertFalse(thread.isAlive)
    }

    @Test fun aPendingSummaryWriteDoesNotRecreateTheFileOfADeletedAccount() {
        pendingWriteThen { it.delete("7001") }
        assertFalse(summaryFile("7001").exists())
        assertFalse(File(accounts, "7001").exists())
    }

    @Test fun aPendingSummaryWriteDoesNotRecreateTheFileAfterClear() {
        pendingWriteThen { it.clear() }
        assertFalse(summaryFile("7001").exists())
        assertFalse(accounts.exists())
    }

    @Test fun aStateWithoutAnUpdateTimeWritesNoSummary() {
        val store = store()
        store.apply(kr("login/top"), login(7001, 3), 0)
        store.save()
        assertTrue(File(accounts, "7001/account-state.json").isFile)
        assertFalse(summaryFile("7001").exists())
    }

    @Test fun aFutureRowDoesNotMakeRetentionDropTheRowJustWritten() {
        accounts.mkdirs()
        val file = summaryFile("7001")
        val future = row("2099-01-01", 99)
        file.writeText(Json.encodeToString(DailySummaryFile.serializer(), DailySummaryFile(1, listOf(future))))
        val today = GameDate.of(kst0400)
        assertTrue(DailySummaryStore.write(file, row(today, 5)))
        assertEquals(listOf(today, "2099-01-01"), DailySummaryStore.rows(file).map { it.date })
    }

    @Test fun datesAreWrittenWithAsciiDigitsUnderAnArabicLocale() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale("ar", "EG"))
            assertEquals("2026-12-14", GameDate.of(kst0400))
            val store = store()
            store.apply(kr("login/top"), login(7001, 3), kst0400)
            store.save()
            assertEquals(listOf("2026-12-14"), rows("7001").map { it.date })
            val changes = dailyRecentChanges(rows("7001"), 7, kst0400 + day)
            assertEquals(1, changes.days)
            assertEquals(DailyChange("100", 3, 0), changes.fruits.first())
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test fun looseDatesMakeTheFileUnreadableAndKept() {
        accounts.mkdirs()
        for (date in listOf(
            "2026-12-14-bad",
            "-2026-12-14",
            "2026-1-5",
            "\u0662\u0660\u0662\u0666-12-14",
            "2026-12-14 ",
        )) {
            val text = """{"version":1,"rows":[{"date":"$date","savedAt":1,"resources":{},"fruits":{}}]}"""
            val file = summaryFile("7001").apply { writeText(text) }
            assertEquals(DailySummaryRead.Unreadable, DailySummaryStore.read(file), date)
            assertFalse(DailySummaryStore.write(file, row("2026-12-14", 1)), date)
            assertEquals(text, file.readText(), date)
        }
        assertNull(GameDate.epochDay("2026-1-5"))
        assertNull(GameDate.epochDay("+2026-12-14"))
    }

    @Test fun aFileWithoutAVersionIsKeptAndNotOverwritten() {
        accounts.mkdirs()
        val text = """{"rows":[{"date":"2026-12-13","savedAt":1,"resources":{},"fruits":{}}]}"""
        val file = summaryFile("7001").apply { writeText(text) }
        assertEquals(DailySummaryRead.Unreadable, DailySummaryStore.read(file))
        assertFalse(DailySummaryStore.write(file, row("2026-12-14", 1)))
        assertEquals(text, file.readText())
    }

    @Test fun onlyTodaysRowGivesASpanOfZeroDaysAgainstThatRow() {
        val today = GameDate.of(kst0400)
        val changes = dailyChanges(row(today, 10).values, listOf(row(today, 7)), 7, kst0400)
        assertEquals(0, changes.days)
        assertEquals(today, changes.baseDate)
        assertEquals(DailyChange("100", 10, 3), changes.fruits.single())
    }

    @Test fun deletingAnAccountRemovesTheSummaryTemporaryFile() {
        val store = store()
        store.apply(kr("login/top"), login(7001, 3), kst0400)
        store.save()
        val temp = File(accounts, "7001.daily-summary.json.tmp").apply { writeText("partial") }
        store.delete("7001")
        assertFalse(temp.exists())
        assertFalse(summaryFile("7001").exists())
    }

    @Test fun theReadApiReturnsTheStoredRowsOfAKnownAccount() {
        val store = store()
        store.apply(kr("login/top"), login(7001, 3), kst0400 - day)
        store.save()
        store.apply(kr("item/use"), golden(7001, 8), kst0400)
        store.save()
        val file = assertNotNull(store.dailySummaryFile("7001"))
        assertEquals(listOf(dateBefore(1), GameDate.of(kst0400)), store.readDailySummary(file).map { it.date })
        assertEquals(listOf(3L, 8L), store.readDailySummary(file).map { it.fruits["100"] })
    }

    @Test fun recentChangesUseTheNewestRowUpToTodayAsTheCurrentValue() {
        val rows = listOf(row(dateBefore(7), 2), row(GameDate.of(kst0400), 6), row("2099-01-01", 50))
        assertEquals(GameDate.of(kst0400), currentSummaryRow(rows, kst0400)?.date)
        val changes = dailyRecentChanges(rows, 7, kst0400)
        assertEquals(DailyChange("100", 6, 4), changes.fruits.single())
        assertEquals(7, changes.days)
    }

    @Test fun recentChangesNormalizeThePeriodAndPreferAGivenCurrentValue() {
        val rows = listOf(row(dateBefore(7), 2), row(GameDate.of(kst0400), 6))
        val changes = dailyRecentChanges(rows, 3, kst0400, current = row("", 9).values)
        assertEquals(7, changes.days)
        assertEquals(DailyChange("100", 9, 7), changes.fruits.single())
        val none = dailyRecentChanges(emptyList(), 30, kst0400)
        assertEquals(30, none.days)
        assertTrue(none.fruits.isEmpty())
    }

    @kotlinx.serialization.Serializable
    private class LegacyRow(
        val date: String,
        val savedAt: Long,
        val resources: Map<String, Long>,
        val fruits: Map<String, Long>,
        val servants: DailyServants? = null,
    )

    @kotlinx.serialization.Serializable
    private class LegacyFile(val version: Int, val rows: List<LegacyRow>)

    @Test fun aFileWithoutItemsReadsWithEmptyItems() {
        accounts.mkdirs()
        val text = """{"version":1,"rows":[{"date":"2026-12-13","savedAt":1,"resources":{"2":5},"fruits":{"100":2}}]}"""
        val file = summaryFile("7001").apply { writeText(text) }
        val saved = DailySummaryStore.rows(file).single()
        assertEquals(emptyMap(), saved.items)
        assertNull(saved.teapotIcon)
        assertEquals(5L, saved.resources["2"])
    }

    @Test fun everyUserItemCountIsWrittenAndReadBack() {
        val store = store()
        store.apply(kr("login/top"), login(7001, 3), kst0400)
        store.save()
        val saved = rows("7001").single()
        assertEquals(mapOf("100" to 3L, "101" to 7L), saved.items)
        assertEquals(saved.items, DailySummaryStore.rows(summaryFile("7001")).single().items)
    }

    @Test fun aFileWrittenWithItemsStillReadsInTheOldFormat() {
        val store = store()
        store.apply(kr("login/top"), login(7001, 3), kst0400)
        store.save()
        val legacy = Json { ignoreUnknownKeys = true }
            .decodeFromString(LegacyFile.serializer(), summaryFile("7001").readText())
        assertEquals(1, legacy.version)
        assertEquals(3L, legacy.rows.single().fruits["100"])
    }

    @Test fun anEmptyItemMapIsNotWrittenSoOldRowsKeepTheirBytes() {
        accounts.mkdirs()
        val file = summaryFile("7001")
        assertTrue(DailySummaryStore.write(file, row("2026-12-14", 1)))
        val tree = Json.parseToJsonElement(file.readText()).jsonObject["rows"]!!.jsonArray.single().jsonObject
        assertNull(tree["items"])
        assertNull(tree["teapotIcon"])
    }

    @Test fun anItemThatExistsOnlyInTheItemsMapHasAChange() {
        val base = DailySummaryRow(dateBefore(7), 0, emptyMap(), emptyMap(), items = mapOf("6001" to 5L))
        val current = DailySummaryValues(emptyMap(), emptyMap(), null, mapOf("6001" to 9L))
        val changes = dailyChanges(current, listOf(base), 7, kst0400, listOf("6001", "6002"))
        assertEquals(listOf(DailyChange("6001", 9, 4)), changes.items)
    }

    @Test fun aSelectedItemWithoutHistoryShowsNoChange() {
        val base = DailySummaryRow(dateBefore(7), 0, mapOf("2" to 1L), emptyMap())
        val current = DailySummaryValues(mapOf("2" to 1L), emptyMap(), null, mapOf("6001" to 9L))
        val changes = dailyChanges(current, listOf(base), 7, kst0400, listOf("2", "6001"))
        assertEquals(listOf(DailyChange("2", 1, 0), DailyChange("6001", 9, null)), changes.items)
    }

    @Test fun resourcesWinOverFruitsAndFruitsWinOverItems() {
        val current = DailySummaryValues(
            mapOf("2" to 1L),
            mapOf("100" to 4L),
            null,
            mapOf("2" to 99L, "100" to 98L, "6001" to 97L),
        )
        val changes = dailyChanges(current, emptyList(), 7, kst0400, listOf("2", "100", "6001"))
        assertEquals(listOf(1L, 4L, 97L), changes.items.map { it.current })
    }

    @Test fun theSelectionOrderIsTheDisplayOrderAndRepeatsAreDropped() {
        val current = DailySummaryValues(mapOf("2" to 1L), mapOf("100" to 4L), null, mapOf("6001" to 97L))
        val changes = dailyChanges(current, emptyList(), 7, kst0400, listOf("6001", "2", "6001", "100"))
        assertEquals(listOf("6001", "2", "100"), changes.items.map { it.key })
    }

    @Test fun theDefaultKeysAreTodaysResourcesThenFruits() {
        val current = DailySummaryValues(
            RESOURCE_ORDER_FOR_TEST.associateWith { 1L },
            mapOf("100" to 1L, "101" to 1L, "104" to 1L, "102" to 1L),
            null,
        )
        val changes = dailyChanges(current, emptyList(), 7, kst0400)
        assertEquals(RESOURCE_ORDER_FOR_TEST + listOf("100", "101", "104", "102"), changes.items.map { it.key })
    }

    @Test fun theTeapotIconIsKeptFromTheCurrentValuesThenTheBaseRow() {
        val base = DailySummaryRow(dateBefore(7), 0, emptyMap(), emptyMap(), teapotIcon = 11)
        assertEquals(11L, dailyChanges(null, listOf(base), 7, kst0400).teapotIcon)
        val current = DailySummaryValues(emptyMap(), emptyMap(), null, teapotIcon = 22)
        assertEquals(22L, dailyChanges(current, listOf(base), 7, kst0400).teapotIcon)
    }

    private val RESOURCE_ORDER_FOR_TEST get() = io.github.fate_grand_automata.ui.account.RESOURCE_ORDER

    @kotlinx.serialization.Serializable
    private class LegacyServants(val owned: Int, val star5Np: Long, val allNp: Long)

    @kotlinx.serialization.Serializable
    private class LegacyServantRow(val date: String, val savedAt: Long, val servants: LegacyServants? = null)

    @kotlinx.serialization.Serializable
    private class LegacyServantFile(val version: Int, val rows: List<LegacyServantRow>)

    private fun servant(id: Long, bond: Long?) = DashboardServant(id, null, bond, null, 1, emptyList(), null)

    @Test fun theBondSumAddsEveryServantBondLevelAndCountsAnUnknownOneAsZero() {
        val values = dailySummaryValues(
            io.github.fate_grand_automata.ui.account.OverviewResources(emptyList(), emptyList()),
            listOf(servant(1, 10), servant(2, 5), servant(3, null)),
        )
        assertEquals(15L, values.servants?.bondSum)
        assertEquals(3, values.servants?.owned)
    }

    @Test fun anOldRowWithoutABondSumReadsAsNullAndShowsNoChange() {
        accounts.mkdirs()
        val text = """{"version":1,"rows":[{"date":"${dateBefore(7)}","savedAt":1,"resources":{},"fruits":{},""" +
            """"servants":{"owned":5,"star5Np":2,"allNp":9}}]}"""
        val file = summaryFile("7001").apply { writeText(text) }
        val old = DailySummaryStore.rows(file).single()
        assertNull(old.servants?.bondSum)
        val current = DailySummaryValues(emptyMap(), emptyMap(), DailyServants(5, 2, 9, 12))
        val changes = dailyChanges(current, listOf(old), 7, kst0400, emptyList())
        assertEquals(DailyChange("bondSum", 12, null), changes.servants.last())
        assertEquals(DailyChange("allNp", 9, 0), changes.servants.first())
    }

    @Test fun theBondSumIsWrittenReadBackAndStillReadableByTheOldFormat() {
        accounts.mkdirs()
        val file = summaryFile("7001")
        val saved = DailySummaryRow("2026-12-14", 1, emptyMap(), emptyMap(), DailyServants(5, 2, 9, 77))
        assertTrue(DailySummaryStore.write(file, saved))
        assertEquals(77L, DailySummaryStore.rows(file).single().servants?.bondSum)
        val legacy = Json { ignoreUnknownKeys = true }.decodeFromString(LegacyServantFile.serializer(), file.readText())
        assertEquals(5, legacy.rows.single().servants?.owned)
        val base = DailySummaryRow(dateBefore(7), 0, emptyMap(), emptyMap(), DailyServants(5, 2, 9, 70))
        val changes = dailyChanges(saved.values, listOf(base), 7, kst0400, emptyList())
        assertEquals(DailyChange("bondSum", 77, 7), changes.servants.last())
    }

    private fun stateWithItemsAndTeapots() = dashboardState(
        "userGame" to """[{"userId":1,"stone":300,"qp":123456,"mana":800,"rarePri":40}]""",
        "userItem" to """[{"itemId":103,"num":6},{"itemId":94065901,"num":4}]""",
        "userSvtCollection" to """[{"svtId":10,"status":2,"friendshipRank":5}]""",
        "userSvt" to """[{"id":1,"svtId":10,"lv":90,"treasureDeviceLv1":3}]""",
    )

    private fun teapotNames() = dashboardNames().copy(
        itemData = mapOf(94_065_901L to AtlasBasic(94_065_901, "Teapot", "friendshipUpItem")),
    )

    @Test fun homeChangesTakeCurrentValuesFromTheStateWhenTheStoredRowsPredateTheKeys() {
        val old = DailySummaryRow(dateBefore(7), 0, mapOf("2" to 100L), emptyMap(), DailyServants(5, 2, 9))
        val changes = dailyRecentChangesOf(
            listOf(old),
            7,
            kst0400,
            stateWithItemsAndTeapots(),
            teapotNames(),
            listOf("103", "2"),
        )
        assertEquals(DailyChange("103", 6, null), changes.items.single { it.key == "103" })
        assertEquals(94_065_901L, changes.teapotIcon)
        assertEquals(DailyChange("bondSum", 5, null), changes.servants.single { it.key == "bondSum" })
    }

    @Test fun homeChangesWithoutAStateComeFromTheNewestStoredRowOnly() {
        val old = DailySummaryRow(dateBefore(7), 0, mapOf("2" to 100L), emptyMap(), DailyServants(5, 2, 9))
        val changes = dailyRecentChangesOf(listOf(old), 7, kst0400, null, teapotNames(), listOf("103", "2"))
        assertNull(changes.items.singleOrNull { it.key == "103" })
        assertNull(changes.teapotIcon)
        assertNull(changes.servants.singleOrNull { it.key == "bondSum" })
        assertEquals(changes, dailyRecentChanges(listOf(old), 7, kst0400, null, listOf("103", "2")))
    }
}
