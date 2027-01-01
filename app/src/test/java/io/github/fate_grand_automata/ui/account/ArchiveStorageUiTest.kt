package io.github.fate_grand_automata.ui.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.fate_grand_automata.battlelog.BattleLogRepository
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.KotlinParserFixture
import io.github.fate_grand_automata.capture.archive.ArchiveBond
import io.github.fate_grand_automata.capture.archive.ArchiveBook
import io.github.fate_grand_automata.capture.archive.ArchiveDay
import io.github.fate_grand_automata.capture.archive.ArchiveOwner
import io.github.fate_grand_automata.capture.archive.ArchiveRecord
import io.github.fate_grand_automata.capture.archive.ArchiveService
import io.github.fate_grand_automata.capture.archive.GrowthTransfer
import io.github.fate_grand_automata.capture.archive.LocalArchiveFolder
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.scripts.capture.from
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "ko")
class ArchiveStorageUiTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    @get:Rule val folder = TemporaryFolder()

    @Test fun disablingOnAShortScreenBlocksImportAndKeepsHistoryAccessible() {
        RuntimeEnvironment.setQualifiers("ko-w740dp-h360dp-mdpi")
        var actions = ""
        compose.setContent {
            var enabled by remember { mutableStateOf(true) }
            FGATheme {
                ArchiveSettings(
                    enabled, "primary:FGA", true, 3, "읽기 실패", false, false, null,
                    { enabled = it }, { actions += "pick" }, { actions += "root" }, {},
                    { actions += "logs" }, { actions += "import" }, {},
                )
            }
        }
        compose.onNodeWithTag("archive-toggle").assertIsOn().performClick()
        compose.onNodeWithTag("archive-toggle").assertIsOff()
        compose.onNodeWithTag("archive-import").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("archive-pick").performScrollTo().performClick()
        compose.onNodeWithText("FGA 폴더 사용").performScrollTo().performClick()
        compose.onNodeWithTag("archive-logs").performScrollTo().performClick()
        compose.runOnIdle { assertEquals("pickrootlogs", actions) }
    }

    @Test fun logsReturnToFreshReportWithTheSelectedItemAndInterval() {
        RuntimeEnvironment.setQualifiers("ko-w1024dp-h720dp-mdpi")
        val fixture = DashboardUiFixture()
        val context = fixture.context
        val prefs = fixture.prefs
        prefs.logRetention.archiveEnabled.set(false)
        val started = CountDownLatch(1)
        val released = CountDownLatch(1)
        val reads = AtomicInteger()
        val book = ArchiveBook(folder.newFolder())
        val root = LocalArchiveFolder(folder.newFolder())
        val slow = LocalArchiveFolder(root.root, onRead = {
            if (reads.incrementAndGet() == 1) {
                started.countDown()
                check(released.await(15, TimeUnit.SECONDS))
            }
        })
        var reading = root
        val service = ArchiveService(book, { false }, { "disk" }, { _, _ -> reading })
        KotlinParserFixture.install()
        CaptureTracker.init(context)
        try {
            CaptureTracker.onGameResponse(
                "https://yfgo-game.netmarble.com/login/top",
                """{"response":[{"nid":"login","resCode":"00"} ],
                "cache":{"replaced":{"userGame":[{"userId":7001,"name":"Sample","lv":120}]}}}""".toByteArray(),
                null,
            )
            val owner = ArchiveOwner.of("KR", "7001")!!
            fun stage(n: Long) {
                val day = ArchiveDay("2026-12-14", 1_797_192_000L + n, emptyMap(), coins = mapOf(1L to n))
                assertTrue(book.stage(owner, ArchiveRecord.day(day)))
            }
            val old = ArchiveDay("2026-11-14", 1_794_600_000L, emptyMap())
            assertTrue(book.stage(owner, ArchiveRecord.day(old)))
            stage(42)
            assertTrue(book.flush(root))
            val vm = AccountArchiveViewModel(BattleLogRepository(context))
            compose.setContent {
                FGATheme { fixture.Icons { AccountArchiveScreen("7001", prefs, vm, service) } }
            }
            fun click(tag: String) {
                val node = compose.onNodeWithTag(tag)
                compose.waitUntil(10000) { runCatching { node.fetchSemanticsNode() }.isSuccess }
                node.performClick()
            }
            click("archive-Inventory")
            click("archive-folder-Coins")
            click("archive-metric-c1")
            click("archive-interval")
            click("archive-interval-Week")
            compose.onNodeWithTag("archive-reading").assertTextContains("42", substring = true)
            reading = slow
            compose.onNodeWithContentDescription("새로고침").performClick()
            compose.waitUntil(10000) { started.count == 0L }
            compose.onNodeWithContentDescription("변동 기록 설정").performClick()
            click("archive-logs")
            compose.onNodeWithTag("archive-reading").assertDoesNotExist()
            released.countDown()
            compose.waitUntil(10000) {
                runCatching { compose.onNodeWithText("이 계정에 보관한 로그가 없습니다.").fetchSemanticsNode() }.isSuccess
            }
            assertEquals(1, reads.get())
            reading = root
            stage(96)
            compose.onNodeWithContentDescription(
                context.getString(io.github.fate_grand_automata.R.string.navigate_back),
            ).performClick()
            val value = compose.onNodeWithTag("archive-reading")
            compose.waitUntil(10000) { runCatching { value.fetchSemanticsNode() }.isSuccess }
            compose.onNodeWithTag("archive-Inventory").assertIsSelected()
            compose.onNodeWithTag("archive-metric-c1").assertIsSelected()
            compose.onNodeWithText("주별").assertExists()
            value.assertTextContains("96", substring = true)
        } finally {
            released.countDown()
            CaptureTracker.delete()
            KotlinParserFixture.restore()
        }
    }

    @Test fun offlineImportOpensFromToolsAndLaterLoginAdoptsTheSameReport() {
        RuntimeEnvironment.setQualifiers("ko-w1024dp-h720dp-mdpi")
        val fixture = DashboardUiFixture()
        val context = fixture.context
        val prefs = fixture.prefs
        prefs.logRetention.archiveEnabled.set(false)
        val owner = ArchiveOwner.of("KR", "7001")!!
        val other = ArchiveOwner.of("JP", "7001")!!
        val book = ArchiveBook(folder.newFolder())
        val source = LocalArchiveFolder(folder.newFolder())
        val target = LocalArchiveFolder(folder.newFolder())
        val service = ArchiveService(book, { false }, { "disk" }, { _, _ -> target })
        val record = ArchiveRecord.run(battleLogFixture("saved").copy(endedAt = 1_797_192_000_000L, totalTime = 8000))
        val data = ArchiveDay(
            "2026-12-14",
            1_797_192_000L,
            mapOf("level" to 144L),
            coins = mapOf(1L to 19L),
            bonds = mapOf(1L to ArchiveBond(77889, 7, "saber"), 2L to ArchiveBond(0, 0)),
        )
        assertTrue(book.stage(owner, record))
        assertTrue(book.stage(owner, ArchiveRecord.day(data)))
        assertTrue(book.flush(source))
        val file = folder.newFile("history.zip")
        val report = file.outputStream().use { GrowthTransfer.export(source, owner, "기존 이름", it) }
        runBlocking { assertTrue(service.restoreGrowth(file, report, "disk")) }
        val vm = AccountArchiveViewModel(BattleLogRepository(context))
        KotlinParserFixture.install()
        CaptureTracker.init(context)
        try {
            assertTrue(CaptureTracker.accounts.value.isEmpty())
            compose.setContent {
                FGATheme { fixture.Icons { AccountArchiveScreen(null, prefs, vm, service) } }
            }
            fun visible(label: String) {
                compose.waitUntil(10000) {
                    runCatching { compose.onNodeWithText(label).fetchSemanticsNode() }.isSuccess
                }
            }
            fun ready() {
                val value = compose.onNodeWithTag("archive-reading")
                compose.waitUntil(10000) {
                    runCatching { value.assertTextContains("77,889", substring = true) }.isSuccess
                }
            }
            visible("기존 이름")
            ready()
            assertTrue(CaptureTracker.accounts.value.isEmpty())
            compose.onNodeWithTag("archive-account").assertDoesNotExist()
            compose.onNodeWithContentDescription("변동 기록 설정").performClick()
            compose.onNodeWithTag("archive-import").assertDoesNotExist()
            compose.onNodeWithTag("archive-logs").performClick()
            visible(record.date)
            compose.onNodeWithText(record.date).performClick()
            visible("전투 기록")
            val back = compose.onNodeWithContentDescription(
                context.getString(io.github.fate_grand_automata.R.string.navigate_back),
            )
            back.performClick()
            visible(record.date)
            back.performClick()
            ready()
            CaptureTracker.onGameResponse(
                "https://yfgo-game.netmarble.com/login/top",
                """{"response":[{"nid":"login","resCode":"00"}],
                "cache":{"replaced":{"userGame":[{"userId":7001,"name":"새 이름","lv":151}]}}}""".toByteArray(),
                null,
            )
            visible("새 이름")
            ready()
            compose.onNodeWithTag("archive-account").assertDoesNotExist()
            val updated = data.copy(
                savedAt = data.savedAt + 1,
                values = mapOf("bond" to 88123L, "rankSum" to 7L),
                bonds = null,
            )
            assertTrue(book.stage(owner, ArchiveRecord.day(updated)))
            assertTrue(book.flush(target))
            compose.onNodeWithContentDescription("새로고침").performClick()
            compose.waitUntil(10000) {
                runCatching {
                    compose.onNodeWithTag("archive-reading").assertTextContains("88,123", substring = true)
                }.isSuccess
            }
            val actual = CaptureTracker.accounts.value.single()
            for (fallback in listOf("7001", "#7001")) {
                val unnamed = checkNotNull(GrowthAccount.live(actual.copy(displayName = fallback)))
                assertEquals("KR · " + owner.code.takeLast(6), unnamed.exportName)
            }
            assertEquals("새 이름", GrowthAccount.live(actual)?.exportName)
            val combined = GrowthAccount.list(
                listOf(actual),
                listOf(report, report.copy(owner = other, name = actual.displayName)),
            )
            assertEquals(2, combined.size)
            assertEquals("7001", combined.single { it.owner == owner }.live?.id)
            assertEquals(null, combined.single { it.owner == other }.live)
        } finally {
            CaptureTracker.delete()
            KotlinParserFixture.restore()
        }
    }

    @Test fun historyOpensTheSelectedDatesLogsWhileSavingIsOff() {
        RuntimeEnvironment.setQualifiers("ko-w390dp-h840dp-mdpi")
        val root = LocalArchiveFolder(folder.newFolder())
        val book = ArchiveBook(folder.newFolder())
        val owner = ArchiveOwner.of("KR", "a")!!
        val record = ArchiveRecord.run(battleLogFixture("saved").copy(endedAt = 1_797_192_000_000L, totalTime = 8000))
        assertTrue(book.stage(owner, record))
        assertTrue(book.flush(root))
        val service = ArchiveService(book, { false }, { "disk" }, { _, _ -> root })
        val fixture = DashboardUiFixture()
        val account = CaptureAccount("a", "은하", AccountSummary.from(fixture.state, 100), 200)
        compose.setContent {
            FGATheme {
                ArchiveLogScreen(service, owner, checkNotNull(GrowthAccount.live(account)), GameNameMap(), null) {}
            }
        }
        fun item(label: String) = compose.onNodeWithText(label).also { node ->
            compose.waitUntil(10000) { runCatching { node.fetchSemanticsNode() }.isSuccess }
        }
        item(record.date).performClick()
        item("전투 기록").performClick()
        item("은하").assertExists()
        compose.onNodeWithContentDescription(
            RuntimeEnvironment.getApplication().getString(io.github.fate_grand_automata.R.string.navigate_back),
        ).performClick()
        item("전투 기록").assertExists()
    }
}
