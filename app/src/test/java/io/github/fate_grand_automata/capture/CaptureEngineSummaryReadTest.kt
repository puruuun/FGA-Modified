package io.github.fate_grand_automata.capture

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.scripts.capture.AccountSummary
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.widget.ApWidgetModel
import io.github.fate_grand_automata.widget.ApWidgetState
import io.github.fate_grand_automata.widget.loadApWidgetState
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

// #952, docs/design/0027-capture-rust.md
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "en-w360dp-h800dp-hdpi")
class CaptureEngineSummaryReadTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    @get:Rule val tmp = TemporaryFolder()

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val previousCore = CaptureTracker.core
    private val previousDisk = CaptureTracker.diskRunner
    private val previousScheduler = CaptureTracker.scheduler
    private val now = 1_800_000_000L
    private val summary = AccountSummary(
        masterName = "Saved Master", level = 120, ap = 0, apMax = 142, carryOverActPoint = 0,
        stone = 312, freeStone = 200, chargeStone = 112, fragments = 45, goldenApples = 12,
        silverApples = 30, bronzeApples = 8, copperApples = 150, bronzeSaplings = 3, tickets = 7,
        manaPrisms = 9000, rarePrisms = 120, qp = 123_456_789,
        snapshotTime = now - 600, lastUpdateTime = now - 300, actRecoverAt = now + 57 * 300,
    )

    @Before fun quietTracker() {
        CaptureTracker.diskRunner = RecordingDisk()
        CaptureTracker.scheduler = object : CaptureScheduler {
            override fun execute(task: () -> Unit) = task()
            override fun schedule(delaySeconds: Long, task: () -> Unit): () -> Unit = {}
        }
    }

    @After fun restoreTracker() {
        CaptureTracker.core = previousCore
        CaptureTracker.restartForTest()
        CaptureTracker.diskRunner = previousDisk
        CaptureTracker.scheduler = previousScheduler
    }

    private fun stoppedEngine(status: ByteArray): CaptureEngine {
        val native = FakeEngineNative(RecordingDisk())
        val engine = CaptureEngine(true, native, RecordingDisk())
        native.queue("retain", byteArrayOf(102))
        native.queue("status", status)
        runCatching { engine.retain(emptyList()) }
        return engine
    }

    private fun unavailableEngines(): List<Pair<CaptureEngine, CaptureEngineUnavailable>> = listOf(
        CaptureEngine(false, FakeEngineNative(), RecordingDisk()) to CaptureEngineUnavailable.NotPackaged,
        CaptureEngine(true, FakeEngineNative().apply { loadFailure = "boom" }, RecordingDisk())
            .also { it.available() } to CaptureEngineUnavailable.LoadFailed("boom"),
        stoppedEngine(EngineReplies["status.unavailable"]) to CaptureEngineUnavailable.Stopped("retain"),
        stoppedEngine(byteArrayOf(100)) to CaptureEngineUnavailable.Stopped(null),
    )

    private fun saveSummary(captureDirectory: File): File {
        val folder = File(captureDirectory, "accounts/70001").apply { mkdirs() }
        File(folder, "account.json").writeText("""{"server":"KR"}""")
        val file = File(folder, "summary.json")
        file.writeText(
            buildJsonObject {
                put("userId", JsonPrimitive("70001"))
                put("gameName", JsonPrimitive("Saved Master"))
                put("summary", Json.encodeToJsonElement(summary))
                put("friendCount", JsonPrimitive(24))
            }.toString(),
        )
        return file
    }

    private fun useEngine(engine: CaptureEngine, expected: CaptureEngineUnavailable) {
        CaptureTracker.core = CaptureTracker.NativeCore(engine)
        CaptureTracker.restartForTest()
        assertEquals(expected, CaptureTracker.engineUnavailable.value)
        assertEquals(expected, CaptureTracker.stateUnavailable.value)
    }

    private val savedAccount = CaptureAccount(
        "70001",
        "Saved Master",
        summary.atTime(now),
        summary.lastUpdateTime,
        "KR",
        24,
        0,
    )

    @Test fun theAccountCardsShowTheSavedSummaryWhileTheEngineIsUnavailable() {
        var profiles by mutableStateOf(emptyList<CaptureAccount>())
        compose.setContent { FGATheme { CaptureProfileRow(profiles, now) {} } }
        for ((engine, expected) in unavailableEngines()) {
            val directory = tmp.newFolder()
            val file = saveSummary(directory)
            val bytes = file.readBytes()
            useEngine(engine, expected)
            CaptureTracker.initAt(directory, directory) { 100 }
            val read = CaptureTracker.accountSummaries(now).map { it.copy(revision = 0) }
            assertEquals(listOf(savedAccount), read)
            assertEquals(85L, read.single().summary.ap)
            profiles = read
            compose.waitForIdle()
            compose.onNodeWithText("AP 85 / 142").assertExists()
            compose.onNodeWithText("KR").assertExists()
            assertArrayEquals(bytes, file.readBytes())
        }
    }

    @Test fun theApWidgetShowsTheSavedSummaryWhileTheEngineIsUnavailable() {
        PrefMaker(context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE))
            .bool("capture_tracker_enabled", false).set(true)
        val directory = CertStore.directory(context)
        for ((engine, expected) in unavailableEngines()) {
            File(directory, "accounts").deleteRecursively()
            val file = saveSummary(directory)
            val bytes = file.readBytes()
            useEngine(engine, expected)
            val state = runBlocking { loadApWidgetState(context, now) }
            assertEquals(
                ApWidgetState.Data(
                    listOf(ApWidgetModel("70001", "Saved Master", 85, 142, now + 57 * 300, now - 300, "KR")),
                ),
                state,
            )
            assertArrayEquals(bytes, file.readBytes())
        }
    }
}
