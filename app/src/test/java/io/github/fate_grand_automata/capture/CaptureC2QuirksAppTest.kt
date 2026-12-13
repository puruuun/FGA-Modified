package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// docs/design/0027-capture-rust.md, docs/qa/capture-c2.md
class CaptureC2QuirksAppTest {
    @TempDir lateinit var directory: File

    private val kr = "https://yfgo-game.netmarble.com"
    private fun body(text: String) = Json.parseToJsonElement(text).jsonObject

    private val result =
        body(
            """{"response":[{"success":{"phaseClearQp":100,
        "oldUserGame":[{"exp":10}],"oldUserSvtCollection":[{"svtId":1,"friendship":10}]}}],
        "cache":{"updated":{"userGame":[{"exp":20}],"userSvtCollection":[{"svtId":1,"friendship":50}]}}}""",
        )

    private fun state(num: Int) = AccountState(
        mapOf("userItem" to Json.parseToJsonElement("""[{"itemId":100,"num":$num}]""").jsonArray),
        JsonArray(emptyList()),
        snapshotTime = 1,
        lastUpdateTime = 1,
    )

    @AfterTest fun restoreTheTrackerClockAndIds() {
        CaptureTracker.clockSeconds = { System.currentTimeMillis() / 1000 }
        CaptureTracker.periodId = { java.util.UUID.randomUUID().toString() }
    }

    @Test fun theRunSessionStampsItsBattlesWithTheInjectedClock() {
        var now = 1_234L
        val session = CaptureRunSession { now }
        session.start(true, state(5))
        session.collect("/battle/result", result, state(5), state(4))
        now = 5_678L
        session.collect("/battle/result", result, state(4), state(3))
        assertEquals(listOf(1_234L, 5_678L), assertNotNull(session.finish(state(3))).battles.map { it.time })
    }

    @Test fun aSetupWithoutAQuestIdClearsTheRememberedQuest() {
        val session = CaptureRunSession()
        session.start(true, state(5))
        session.collect(
            "/battle/setup",
            body("""{"cache":{"updated":{"userBattle":[{"id":1,"questId":77}]}}}"""),
            state(5),
            state(5),
        )
        session.collect(
            "/battle/setup",
            body("""{"cache":{"updated":{"userBattle":[{"id":2}]}}}"""),
            state(5),
            state(5),
        )
        session.collect("/battle/result", result, state(5), state(4))
        assertNull(assertNotNull(session.finish(state(4))).battles.single().questId)
    }

    private fun login(id: String, fruit: Int = 10, named: Boolean = true) = body(
        """{"response":[{"nid":"login","resCode":"00","success":{}}],
        "cache":{"replaced":{"userGame":[{"userId":"$id"${if (named) ",\"name\":\"Named\"" else ""}}],
        "tblUserGame":[{"userId":"$id","name":"TblName"}],
        "userItem":[{"userId":"$id","itemId":100,"num":$fruit}],"userSvt":[{"userId":"$id","id":1,"svtId":2}],
        "userSvtCollection":[{"userId":"$id","svtId":2,"friendship":1}]},"serverTime":1000}}""",
    )

    private fun item(id: String, num: Int) =
        body("""{"cache":{"updated":{"userItem":[{"userId":"$id","itemId":100,"num":$num}]}}}""")

    @Test fun theOutsidePeriodIdComesFromTheInjectedSupplier() {
        val accounts = CaptureAccounts().apply { load(directory) }
        var now = 100L
        val ids = ArrayDeque(listOf("first-id", "second-id"))
        val session = CaptureOutsideSession(accounts, { }, { now }, periodId = { ids.removeFirst() }).apply {
            load(directory)
            setRunning(true)
        }
        accounts.apply("$kr/login/top", login("7"), now)
        now = 110
        session.collect("$kr/item/use", assertNotNull(accounts.apply("$kr/item/use", item("7", 8), now)))
        assertEquals(listOf("first-id"), session.openEntries.value.map { it.id })
        assertEquals(110_000L, session.openEntries.value.single().startedAt)
    }

    @Test fun theTrackerClockAndPeriodIdDriveTheRunTheOutsidePeriodTheDropRecordAndTheSummaryDefault() {
        KotlinParserFixture.use {
            CaptureTracker.discardRun()
            CaptureTracker.setRunning(false)
            CaptureTracker.delete()
            CaptureTracker.clockSeconds = { 4_000L }
            CaptureTracker.periodId = { "tracker-period" }
            CaptureTracker.setRunning(true)
            val loginBody =
                body(
                    """{"response":[{"nid":"login","resCode":"00","success":{}}],
                "cache":{"replaced":{"userGame":[{"userId":"9","name":"N","actMax":140,"actRecoverAt":7000}],
                "userItem":[{"userId":"9","itemId":100,"num":10}],
                "userSvtCollection":[{"userId":"9","svtId":2,"friendship":1}]},"serverTime":1000}}""",
                )
            CaptureTracker.onGameResponse("$kr/login/top", loginBody.toString().toByteArray(), null)
            CaptureTracker.startRun("KR")
            CaptureTracker.onGameResponse("$kr/battle/result", result.toString().toByteArray(), null)
            CaptureTracker.onGameResponse("$kr/item/use", item("9", 3).toString().toByteArray(), null)
            val open = CaptureTracker.openOutsideEntries.value
            assertTrue(open.isEmpty())
            assertEquals(130L, assertNotNull(CaptureTracker.summary()).ap)
            CaptureTracker.recordDroppedResponse("battle/result", 5, CaptureDropReason.TooLarge)
            assertEquals(4_000L, CaptureTracker.droppedEntries.value.single().time)
            CaptureTracker.endRunCollection()
            assertEquals(listOf(4_000L), assertNotNull(CaptureTracker.finishRun()).battles.map { it.time })
            CaptureTracker.onGameResponse("$kr/item/use", item("9", 2).toString().toByteArray(), null)
            val period = CaptureTracker.openOutsideEntries.value.single()
            assertEquals("tracker-period", period.id)
            assertEquals(4_000_000L, period.startedAt)
            CaptureTracker.setRunning(false)
            CaptureTracker.delete()
        }
    }

    @Test fun restoringTheBaselineMovesTheResourceTablesToTheEndAndASummaryNewerThanItSkipsTheRestore() {
        val accounts = CaptureAccounts().apply { load(directory) }
        accounts.apply("$kr/login/top", login("7"), 100)
        accounts.apply(
            "$kr/x",
            body("""{"cache":{"updated":{"userQuest":[{"userId":"7","questId":1,"clearNum":0}]}}}"""),
            120,
        )
        accounts.save()
        val before = assertNotNull(accounts.stateOf("7")).rawTables
        assertEquals("userQuest", before.keys.last())
        val baseline = before.filterKeys { it in setOf("userGame", "tblUserGame", "userItem", "userSvt") }
        accounts.restoreResourceBaseline("7", baseline, 130)
        val moved = assertNotNull(accounts.stateOf("7")).rawTables
        assertEquals(
            listOf("userSvtCollection", "userQuest", "userGame", "tblUserGame", "userItem", "userSvt"),
            moved.keys.toList(),
        )
        val stale = CaptureAccounts().apply { load(directory) }
        stale.restoreResourceBaseline("7", baseline, 50)
        assertEquals(before.keys.toList(), assertNotNull(stale.stateOf("7")).rawTables.keys.toList())
        assertTrue(!stale.hasUnsaved)
    }

    @Test fun theGameNameComesOnlyFromTheUserGameTableAndNeverFromTblUserGame() {
        val accounts = CaptureAccounts().apply { load(directory) }
        accounts.apply("$kr/login/top", login("7", named = false), 100)
        assertEquals("#7", accounts.displayName("7"))
        accounts.apply("$kr/login/top", login("8", named = true), 101)
        assertEquals("Named", accounts.displayName("8"))
    }

    @Test fun aResponseForAnotherAccountClosesTheOldPeriodEvenWhileABattleScriptIsActive() {
        val accounts = CaptureAccounts().apply { load(directory) }
        var now = 100L
        val written = mutableListOf<OutsideLogEntry>()
        val session = CaptureOutsideSession(accounts, {
            written += it
        }, { now }, periodId = { "p-${written.size}" }).apply { load(directory) }
        session.setRunning(true)
        accounts.apply("$kr/login/top", login("7"), now)
        now = 110
        session.collect("$kr/item/use", assertNotNull(accounts.apply("$kr/item/use", item("7", 8), now)))
        accounts.save()
        val reloaded = CaptureOutsideSession(accounts, { written += it }, { now }, periodId = { "p-${written.size}" })
        reloaded.scriptStart(battle = true, server = "KR")
        reloaded.load(directory)
        reloaded.setRunning(true)
        assertEquals(listOf("7"), reloaded.openEntries.value.map { it.accountId })
        now = 130
        accounts.apply("$kr/login/top", login("8"), now)
        val other = assertNotNull(accounts.apply("$kr/item/use", item("8", 4), now))
        reloaded.collect("$kr/item/use", other)
        assertEquals(listOf("7"), written.map { it.accountId })
        assertTrue(reloaded.openEntries.value.isEmpty())
    }

    @Test fun theFriendFieldDiagnosticSortsNumericKeysAsText() {
        val accounts = CaptureAccounts().apply { load(directory) }
        fun grand(change: Int) = """{"svtId":1,"script":{"equipTarget2SkillChange":$change}}"""
        val top =
            body(
                """{"cache":{"updated":{"otherUserGame":[{"userId":"1","userSvtGrandHash":[${grand(
                    2,
                )},${grand(10)},${grand(1)}]}]}}}""",
            )
        accounts.recordFriendFields("$kr/friend/top", top, 1)
        val file = File(directory, "diagnostics/friend-fields.json")
        val values = body(file.readText()).getValue("bondEffectValues").jsonObject
        assertEquals(listOf("1", "10", "2"), values.keys.toList())
        assertEquals("1", values.getValue("10").jsonPrimitive.content)
    }
}
