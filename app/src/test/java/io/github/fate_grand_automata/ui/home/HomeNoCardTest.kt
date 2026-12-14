package io.github.fate_grand_automata.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.DailyChange
import io.github.fate_grand_automata.capture.DailyChanges
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.scripts.event.BasicEvent
import io.github.fate_grand_automata.ui.LightColors
import io.github.fate_grand_automata.ui.captureBitmap
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "en-w400dp-h2000dp-hdpi")
class HomeNoCardTest {
    private val composeRule = createComposeRule()

    @get:Rule val rules = screenshotRules(composeRule)

    private val now = 1_000_000L
    private val probe = Color(0xFFFF00FF)

    private fun counting(content: @Composable () -> Unit): Int {
        composeRule.setContent {
            MaterialTheme(
                colorScheme = LightColors.copy(
                    surfaceVariant = probe,
                    surfaceContainerHighest = probe,
                    surfaceContainerHigh = probe,
                    surfaceContainer = probe,
                ),
            ) {
                androidx.compose.material3.Surface { Column(Modifier.padding(16.dp)) { content() } }
            }
        }
        composeRule.waitForIdle()
        val bitmap = composeRule.captureBitmap()
        val pixels = IntArray(bitmap.width * bitmap.height)
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        return pixels.count { it == probe.toArgb() }
    }

    @Test
    fun theProbeColourIsVisibleWhenSomethingDrawsIt() {
        val painted = counting {
            androidx.compose.material3.Surface(color = probe) { androidx.compose.material3.Text("x") }
        }
        assertTrue(painted > 0)
    }

    @Test
    fun runningEventsDrawNoSurfaceVariantCard() {
        val event = BasicEvent(1, "Event", "eventQuest", now - 100, now + 5000, listOf(1))
        assertEquals(
            0,
            counting {
                RunningEventsBlockContent(
                    HomeEventsState(
                        listOf(EventColumn("KR", listOf(event), null), EventColumn("JP", emptyList(), null)),
                        now,
                    ),
                )
            },
        )
    }

    @Test
    fun recentRunsAndTopScriptsDrawNoSurfaceVariantCard() {
        val state = recentRunsState(listOf(battleLogFixture("one").copy(configName = "Farm", timesRan = 8)))
        assertEquals(
            0,
            counting {
                RecentRunsBlockContent(state)
                TopScriptsBlockContent(state)
            },
        )
    }

    @Test
    fun recentChangesDrawNoSurfaceVariantCard() {
        val changes = DailyChanges(
            7,
            "2026-12-07",
            listOf(DailyChange("2", 10, 1)),
            listOf(DailyChange("100", 3, -1)),
            listOf(DailyChange("owned", 5, 0)),
        )
        assertEquals(
            0,
            counting {
                RecentChangesBlockContent(
                    accounts = listOf(ChangesAccount("a", "A", 1)),
                    selectedId = "a",
                    onSelect = {},
                    period = 7,
                    changes = changes,
                    names = GameNameMap(),
                )
            },
        )
    }
}
