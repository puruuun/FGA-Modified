package io.github.fate_grand_automata.ui.account

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.EventMissionOverview
import io.github.fate_grand_automata.capture.EventMissionRawTables
import io.github.fate_grand_automata.capture.sampleCaptureSummary
import io.github.fate_grand_automata.prefs.core.WalkthroughView
import io.github.fate_grand_automata.scripts.event.WalkthroughMode
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.more.TOOLS_WALKTHROUGH_TAG
import io.github.fate_grand_automata.ui.more.ToolsContent
import io.github.fate_grand_automata.ui.screenshotRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "ko-w360dp-h800dp-hdpi")
class EventWalkthroughTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun stop() = scope.cancel()

    private fun account(id: String, server: String, updated: Long = 100) =
        CaptureAccount(id, "마스터 $id", sampleCaptureSummary, updated, server)

    private data class Load(val server: String, val raw: EventMissionRawTables?)

    private fun loadThrough(
        target: WalkthroughTarget,
        accounts: List<CaptureAccount>,
        raw: EventMissionRawTables?,
    ): Load {
        val loads = java.util.Collections.synchronizedList(mutableListOf<Load>())
        val reads = java.util.Collections.synchronizedList(mutableListOf<String>())
        val source = walkthroughSource(
            scope,
            target,
            MutableStateFlow(accounts),
            readAccount = { id ->
                reads += id
                raw
            },
            load = { server, r, _, _, now ->
                loads += Load(server, r)
                EventMissionOverview(server, now = now)
            },
            mode = flowOf(WalkthroughMode.TopFirst),
            view = flowOf(WalkthroughView.Chart),
            setMode = {},
            setView = {},
        )
        runBlocking { withTimeout(10_000) { source.state.first { it.overview != null && !it.loading } } }
        if (target is WalkthroughTarget.Account) assertEquals(listOf(target.id), reads.toList())
        if (target is WalkthroughTarget.NoAccount) assertEquals(emptyList<String>(), reads.toList())
        return loads.single()
    }

    @Test fun withoutAnAccountTheServerFollowsTheAppLanguage() {
        assertEquals(WalkthroughTarget.NoAccount("KR"), walkthroughTarget(emptyList(), null, "ko"))
        assertEquals(WalkthroughTarget.NoAccount("JP"), walkthroughTarget(emptyList(), null, "ja"))
        assertEquals(WalkthroughTarget.NoAccount("JP"), walkthroughTarget(emptyList(), null, "en"))
    }

    @Test fun withAccountsTheChosenOneIsUsedAndTheFirstByDefault() {
        val accounts = listOf(account("a", "KR"), account("b", "JP"))
        assertEquals(WalkthroughTarget.Account("a", "KR"), walkthroughTarget(accounts, null, "ja"))
        assertEquals(WalkthroughTarget.Account("b", "JP"), walkthroughTarget(accounts, "b", "ko"))
        assertEquals(WalkthroughTarget.Account("a", "KR"), walkthroughTarget(accounts, "gone", "ko"))
    }

    @Test fun onlyKrAndJpAccountsAreOfferedAndNoneWhileLogCollectionIsUnavailable() {
        val accounts = listOf(account("a", "KR"), account("n", "NA"), account("b", "JP"))
        assertEquals(listOf("a", "b"), walkthroughAccounts(accounts, captureAvailable = true).map { it.id })
        assertEquals(emptyList<CaptureAccount>(), walkthroughAccounts(accounts, captureAvailable = false))
    }

    @Test fun withoutAnAccountTheWalkthroughIsCalculatedWithoutProgress() {
        val raw = EventMissionRawTables("[]", null, null, 5, 9)
        val load = loadThrough(walkthroughTarget(emptyList(), null, "ko"), emptyList(), raw)
        assertEquals("KR", load.server)
        assertNull(load.raw)
        assertEquals("JP", loadThrough(walkthroughTarget(emptyList(), null, "ja"), emptyList(), raw).server)
    }

    @Test fun withAnAccountTheWalkthroughUsesThatAccountsProgress() {
        val raw = EventMissionRawTables("[]", null, null, 5, 9)
        val accounts = listOf(account("a", "KR"), account("b", "JP"))
        val load = loadThrough(walkthroughTarget(accounts, "b", "ko"), accounts, raw)
        assertEquals("JP", load.server)
        assertSame(raw, load.raw)
    }

    @Test fun toolsOpensTheWalkthrough() {
        var opened = 0
        val fixture = DashboardUiFixture()
        compose.setContent {
            FGATheme { ToolsContent(prefs = fixture.prefs, openWalkthrough = { opened++ }) }
        }
        compose.onNodeWithTag(TOOLS_WALKTHROUGH_TAG).performClick()
        assertEquals(1, opened)
    }

    private fun showScreen(accounts: List<CaptureAccount>, selected: String?, onSelect: (String) -> Unit = {}) {
        val source = EventMissionsSource(MutableStateFlow(EventMissionUiState(testOverview())), {})
        compose.setContent {
            FGATheme {
                CompositionLocalProvider(LocalNavigateBack provides {}) {
                    EventWalkthroughContent(accounts, selected, onSelect, source)
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun accountChipsPickTheAccount() {
        var picked: String? = null
        showScreen(listOf(account("a", "KR"), account("b", "JP")), "a") { picked = it }
        compose.onNodeWithTag(WALKTHROUGH_ACCOUNTS_TAG).assertExists()
        compose.onNodeWithTag(walkthroughAccountTag("a")).assertIsSelected()
        compose.onNodeWithTag(walkthroughAccountTag("b")).performClick()
        assertEquals("b", picked)
        compose.onNodeWithTag("event-missions-section").assertExists()
    }

    @Test fun withoutAccountsThereAreNoChips() {
        showScreen(emptyList(), null)
        compose.onNodeWithTag(WALKTHROUGH_ACCOUNTS_TAG).assertDoesNotExist()
        compose.onNodeWithTag("event-missions-section").assertExists()
    }
}
