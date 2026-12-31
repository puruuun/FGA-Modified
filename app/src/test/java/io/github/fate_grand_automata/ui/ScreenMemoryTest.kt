package io.github.fate_grand_automata.ui

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.fate_grand_automata.battlelog.BattleLogRepository
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.GameNames
import io.github.fate_grand_automata.capture.JpNamesFixture
import io.github.fate_grand_automata.capture.KotlinParserFixture
import io.github.fate_grand_automata.capture.archive.AccountArchive
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.account.AccountArchiveScreen
import io.github.fate_grand_automata.ui.account.AccountArchiveViewModel
import io.github.fate_grand_automata.ui.account.AccountDashboardScreen
import io.github.fate_grand_automata.ui.account.AccountDashboardViewModel
import io.github.fate_grand_automata.ui.account.DashboardUiFixture
import io.github.fate_grand_automata.ui.log.LogScreen
import io.github.fate_grand_automata.ui.log.LogViewModel
import io.github.fate_grand_automata.ui.more.FriendManagerScreen
import io.github.fate_grand_automata.ui.more.FriendManagerViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "en-w840dp-h800dp-hdpi")
class ScreenMemoryTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val context get() = RuntimeEnvironment.getApplication()
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.STARTED }
    }

    @Before fun prepare() {
        KotlinParserFixture.install()
        CaptureTracker.init(context)
        CaptureTracker.delete()
    }

    @After fun clean() {
        CaptureTracker.delete()
        KotlinParserFixture.restore()
    }

    private fun awaitContent(ready: () -> Boolean) {
        compose.waitUntil(10_000) {
            compose.waitForIdle()
            ready()
        }
    }

    private fun moveTo(state: Lifecycle.State) {
        compose.runOnIdle { owner.lifecycle.currentState = state }
        compose.waitForIdle()
    }

    private fun login(qp: Int) {
        val body = """
            {"response":[{"nid":"login","resCode":"00"}],"cache":{"replaced":{
              "userGame":[{"userId":7001,"name":"Synthetic","lv":120,"qp":$qp}]},"serverTime":1800000000}}
        """.trimIndent()
        CaptureTracker.onGameResponse("https://yfgo-game.netmarble.com/login/top", body.toByteArray(), null)
    }

    private fun roster(count: Int, revision: Int = count) {
        val friends = (1..count).joinToString(",") { """{"userId":7001,"friendId":${5500 + it}}""" }
        val names = (1..count).joinToString(",") { """{"userId":${5500 + it},"userName":"Test $it","lv":120}""" }
        val body = """
            {"response":[{"nid":"friend","resCode":"00"}],"cache":{"replaced":{"tblFriend":[$friends]},
              "updated":{"otherUserGame":[$names]},"serverTime":${1800000000 + revision}}}
        """.trimIndent()
        CaptureTracker.onGameResponse("https://yfgo-game.netmarble.com/friend/top", body.toByteArray(), null)
    }

    @Test fun hiddenArchiveReleasesTheReportAndReopensTheSameMetricWithCurrentValues() {
        val fixture = DashboardUiFixture()
        val vm = AccountArchiveViewModel(BattleLogRepository(context))
        val prefs = fixture.prefs
        AccountArchive.start(context, prefs)
        try {
            login(1000)
            compose.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalNavigateBack provides {}) {
                    FGATheme { fixture.Icons { AccountArchiveScreen("7001", prefs, vm) } }
                }
            }
            fun present(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
            fun amount(text: String) = compose.onAllNodes(
                hasTestTag("archive-reading") and hasText(text, substring = true),
            ).fetchSemanticsNodes().isNotEmpty()
            awaitContent { present("archive-Wallet") }
            compose.onNodeWithTag("archive-Wallet").performClick()
            compose.onNodeWithTag("archive-metric-1").performClick()
            awaitContent { amount("1,000") }
            moveTo(Lifecycle.State.CREATED)
            compose.onNodeWithTag("archive-plot").assertDoesNotExist()
            login(2000)
            compose.waitForIdle()
            compose.onNodeWithTag("archive-reading").assertDoesNotExist()
            moveTo(Lifecycle.State.STARTED)
            awaitContent { amount("2,000") }
        } finally {
            AccountArchive.update(false)
        }
    }

    @Test fun hiddenFriendsReleaseRosterUntilRestart() {
        login(1000)
        roster(2)
        assertEquals(2, CaptureTracker.accounts.value.single().friendCount)
        val vm = FriendManagerViewModel(context)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                FGATheme { FriendManagerScreen(vm, "7001") }
            }
        }
        awaitContent { vm.accounts.value.singleOrNull()?.roster?.friends?.size == 2 }
        compose.onNodeWithTag("friends-filter").performClick()
        compose.onNodeWithTag("friends-filter-panel").assertExists()
        moveTo(Lifecycle.State.CREATED)
        compose.onNodeWithTag("friends-filter-panel").assertDoesNotExist()
        awaitContent { vm.accounts.value.isEmpty() }
        roster(3)
        compose.waitForIdle()
        assertEquals(3, CaptureTracker.accounts.value.single().friendCount)
        assertTrue("hidden refresh", vm.accounts.value.isEmpty())
        moveTo(Lifecycle.State.STARTED)
        awaitContent { vm.accounts.value.singleOrNull()?.roster?.friends?.size == 3 }
        compose.onNodeWithTag("friends-filter-panel").assertExists()
    }

    @Test fun hiddenFriendsOverviewReleasesTheRosterAndDropsRemovedFriends() {
        login(1000)
        roster(3)
        val vm = FriendManagerViewModel(context)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                FGATheme { FriendManagerScreen(vm, "7001") }
            }
        }
        awaitContent { vm.accounts.value.singleOrNull()?.roster?.friends?.size == 3 }
        compose.onNodeWithTag("friends-filter").performClick()
        compose.onNodeWithTag("check-UniqueDecks").performClick()
        compose.onNodeWithTag("friends-close").performClick()
        compose.onNodeWithTag("people").performScrollToIndex(2)
        compose.onNodeWithText("Test 3").performClick()
        compose.onNodeWithTag("all-formations").assertExists()
        moveTo(Lifecycle.State.CREATED)
        compose.onNodeWithTag("all-formations").assertDoesNotExist()
        awaitContent { vm.accounts.value.isEmpty() }
        roster(2, revision = 4)
        assertEquals(2, CaptureTracker.accounts.value.single().friendCount)
        assertTrue(vm.accounts.value.isEmpty())
        moveTo(Lifecycle.State.STARTED)
        awaitContent { vm.accounts.value.singleOrNull()?.roster?.friends?.size == 2 }
        compose.onNodeWithTag("all-formations").assertDoesNotExist()
        compose.onAllNodesWithTag("friends-overview-button").assertCountEquals(2)
        compose.onNodeWithText("Test 3").assertDoesNotExist()
    }

    @Test fun hiddenLogReleasesEntriesAndReopensLatest() {
        val repo = BattleLogRepository(context)
        val prefs = PrefsCore(PrefMaker(context.getSharedPreferences("log", Context.MODE_PRIVATE)), context)
        val vm = LogViewModel(repo, prefs, context)
        runBlocking { repo.add(battleLogFixture("first")) }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) { FGATheme { LogScreen(vm) } }
        }
        awaitContent { vm.entries.value.singleOrNull()?.id == "first" }
        moveTo(Lifecycle.State.CREATED)
        awaitContent { vm.entries.value.isEmpty() }
        runBlocking { repo.add(battleLogFixture("second")) }
        compose.waitForIdle()
        assertTrue("hidden entry", vm.entries.value.isEmpty())
        moveTo(Lifecycle.State.STARTED)
        awaitContent { vm.entries.value.size == 2 }
        assertEquals(setOf("first", "second"), vm.entries.value.map { it.id }.toSet())
    }

    @Test fun dashboardDropsProjectionAndReadsHiddenChangesOnRestart() {
        login(1000)
        val cache = GameNames(java.io.File(context.filesDir, "names-test"), JpNamesFixture::download) { 1000 }
        val vm = AccountDashboardViewModel(BattleLogRepository(context), context, cache)
        val account = vm.account("7001")
        val fixture = DashboardUiFixture()
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalNavigateBack provides {}) {
                FGATheme { fixture.Icons { AccountDashboardScreen("7001", {}, {}, vm = vm) } }
            }
        }
        awaitContent { account.value.data?.game?.get("qp").toString() == "1000" }
        moveTo(Lifecycle.State.CREATED)
        awaitContent { account.value.data == null }
        assertTrue(account.value.loading)
        login(2000)
        compose.waitForIdle()
        assertTrue("hidden dashboard", account.value.data == null)
        moveTo(Lifecycle.State.STARTED)
        awaitContent { account.value.data?.game?.get("qp").toString() == "2000" }
    }
}
