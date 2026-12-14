package io.github.fate_grand_automata.capture

import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class DailySummaryTrackerTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val kst0400 = 1_797_188_400L
    private val day = 24L * 60 * 60
    private val id = "fictionalA"
    private val file get() = checkNotNull(CaptureTracker.dailySummaryFile(id))

    private fun row(date: String, golden: Long) = DailySummaryRow(date, 0, mapOf("2" to 1L), mapOf("100" to golden))

    @Before fun setup() {
        KotlinParserFixture.install()
        CaptureTracker.init(context)
        CaptureTracker.discardRun()
        CaptureTracker.setRunning(false)
        CaptureTracker.delete()
        CaptureTracker.clockSeconds = { kst0400 }
        CaptureTracker.onGameResponse(
            "https://yfgo-game.netmarble.com/login/top",
            outsideLogin(id).toString().toByteArray(),
            null,
        )
        val deadline = System.currentTimeMillis() + 15_000
        while (CaptureTracker.dailySummaryRows(id).isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
    }

    @After fun clean() {
        KotlinParserFixture.restore()
        CaptureTracker.clockSeconds = { System.currentTimeMillis() / 1000 }
        CaptureTracker.discardRun()
        CaptureTracker.setRunning(false)
        CaptureTracker.delete()
    }

    @Test fun theTrackerSavesASummaryRowAndReadsItBack() {
        val rows = CaptureTracker.dailySummaryRows(id)
        assertEquals(listOf(GameDate.of(kst0400)), rows.map { it.date })
        assertEquals(10L, rows.single().fruits["100"])
        assertEquals(emptyList<DailySummaryRow>(), CaptureTracker.dailySummaryRows("unknownB"))
    }

    @Test fun theTrackerChangesUseTheNewestRowUpToTodayAsTheCurrentValue() {
        val rows = listOf(row(GameDate.of(kst0400 - 7 * day), 2), row(GameDate.of(kst0400), 6), row("2099-01-01", 50))
        writeCaptureFile(
            file,
            kotlinx.serialization.json.Json.encodeToString(DailySummaryFile.serializer(), DailySummaryFile(1, rows)),
        )
        assertEquals(3, CaptureTracker.dailySummaryRows(id).size)
        val changes = CaptureTracker.recentChanges(id, 7, kst0400)
        assertEquals(7, changes.days)
        assertEquals(DailyChange("100", 6, 4), changes.fruits.single())
        val unknown = CaptureTracker.recentChanges("unknownB", 7, kst0400)
        assertTrue(unknown.fruits.isEmpty())
    }
}
