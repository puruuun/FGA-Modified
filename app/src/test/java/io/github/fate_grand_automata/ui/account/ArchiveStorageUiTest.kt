package io.github.fate_grand_automata.ui.account

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.archive.ArchiveBook
import io.github.fate_grand_automata.capture.archive.ArchiveOwner
import io.github.fate_grand_automata.capture.archive.ArchiveRecord
import io.github.fate_grand_automata.capture.archive.ArchiveService
import io.github.fate_grand_automata.capture.archive.LocalArchiveFolder
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.scripts.capture.from
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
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
                ArchiveLogScreen(service, owner, account, GameNameMap(), null) {}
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
