package io.github.fate_grand_automata.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.CaptureCore
import io.github.fate_grand_automata.capture.CaptureEngine
import io.github.fate_grand_automata.capture.CaptureEngineUnavailable
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.ChaldeaExportStore
import io.github.fate_grand_automata.capture.EngineReplies
import io.github.fate_grand_automata.capture.FakeEngineNative
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.RecordingDisk
import io.github.fate_grand_automata.ui.account.AccountDashboardContent
import io.github.fate_grand_automata.ui.more.ChaldeaSyncUi
import io.github.fate_grand_automata.ui.more.GainsTrackerContent
import io.github.fate_grand_automata.ui.more.GainsTrackerUiState
import io.github.fate_grand_automata.ui.more.chaldeaStatusLines
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// #952, docs/design/0027-capture-rust.md
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "ko-w360dp-h1600dp-hdpi")
class CaptureEngineReasonScreensTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val previousCore = CaptureTracker.core

    @After fun restoreCore() {
        CaptureTracker.core = previousCore
    }

    private class Case(val engine: CaptureEngine, val expected: CaptureEngineUnavailable, val reason: String)

    private fun stoppedEngine(status: ByteArray): CaptureEngine {
        val native = FakeEngineNative(RecordingDisk())
        val engine = CaptureEngine(true, native, RecordingDisk())
        native.queue("retain", byteArrayOf(102))
        native.queue("status", status)
        runCatching { engine.retain(emptyList()) }
        return engine
    }

    private fun cases(): List<Case> {
        val missing = CaptureEngine(false, FakeEngineNative(), RecordingDisk())
        val broken = CaptureEngine(true, FakeEngineNative().apply { loadFailure = "boom" }, RecordingDisk())
            .also { it.available() }
        return listOf(
            Case(
                missing,
                CaptureEngineUnavailable.NotPackaged,
                context.getString(R.string.capture_engine_not_packaged),
            ),
            Case(
                broken,
                CaptureEngineUnavailable.LoadFailed("boom"),
                context.getString(R.string.capture_engine_load_failed, "boom"),
            ),
            Case(
                stoppedEngine(EngineReplies["status.unavailable"]),
                CaptureEngineUnavailable.Stopped("retain"),
                context.getString(R.string.capture_engine_stopped, "retain"),
            ),
            Case(
                stoppedEngine(byteArrayOf(100)),
                CaptureEngineUnavailable.Stopped(null),
                context.getString(R.string.capture_engine_stopped_unknown),
            ),
        )
    }

    private fun stateText(case: Case) =
        context.getString(R.string.capture_state_engine_unavailable) + "\n" + case.reason

    private class Shown(val case: Case, val state: CaptureEngineUnavailable?, val recording: CaptureEngineUnavailable?)

    private fun eachReason(screen: @Composable (Shown) -> Unit, text: (Case) -> String) {
        var current by mutableStateOf<Shown?>(null)
        compose.setContent { FGATheme { current?.let { shown -> key(shown) { screen(shown) } } } }
        for (case in cases()) {
            CaptureTracker.core = CaptureTracker.NativeCore(case.engine)
            assertEquals(case.expected, case.engine.unavailable.value)
            current = Shown(case, CaptureTracker.stateUnavailable.value, CaptureTracker.engineUnavailable.value)
            compose.waitForIdle()
            compose.onNodeWithText(text(case)).assertExists()
        }
    }

    @Test fun theTrackerReportsTheEngineReasonForTheSavedStateAndForRecording() {
        for (case in cases()) {
            CaptureTracker.core = CaptureTracker.NativeCore(case.engine)
            assertEquals(case.expected, CaptureTracker.stateUnavailable.value)
            assertEquals(case.expected, CaptureTracker.engineUnavailable.value)
        }
    }

    @Test fun theDashboardWithoutStateShowsTheEngineReason() = eachReason({
        AccountDashboardContent(
            null,
            GameNameMap(),
            null,
            {},
            {},
            engine = it.state,
        )
    }, ::stateText)

    @Test fun theChaldeaExportWithoutASnapshotShowsTheEngineReason() = eachReason({
        ChaldeaExportResultDialog(ChaldeaExportStore.Result.NoSnapshot) {}
    }, ::stateText)

    @Test fun theChaldeaSyncStatusShowsTheEngineReason() = eachReason({
        val ui = ChaldeaSyncUi(enabled = true, loggingOn = true, engine = it.state)
        Column { chaldeaStatusLines(ui).forEach { Text(it) } }
    }, ::stateText)

    @Test fun theLogCollectionScreenShowsTheEngineReasonWhileRunning() = eachReason({
        GainsTrackerContent(
            state = GainsTrackerUiState(
                enabled = true,
                certExists = true,
                certInstalled = true,
                running = true,
                engineUnavailable = it.recording,
            ),
            onEnabled = {},
            onStopWithService = {},
            onCreateCertificate = {},
            onOpenSecuritySettings = {},
            onStart = {},
            onStop = {},
            onDelete = {},
        )
    }, { it.reason })
}
