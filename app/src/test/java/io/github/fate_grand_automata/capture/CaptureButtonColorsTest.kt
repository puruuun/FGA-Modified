package io.github.fate_grand_automata.capture

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CaptureButtonColorsTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    private fun colors(running: Boolean, dark: Boolean): Triple<CaptureButtonColors, Color, Color> {
        lateinit var result: Triple<CaptureButtonColors, Color, Color>
        compose.setContent {
            FGATheme(darkTheme = dark) {
                result = Triple(
                    captureButtonColors(running),
                    MaterialTheme.colorScheme.primaryContainer,
                    MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
        compose.waitForIdle()
        return result
    }

    @Test fun notCollectingUsesPrimaryContainerInLight() {
        val (colors, container, content) = colors(running = false, dark = false)
        assertEquals(container, colors.container)
        assertEquals(content, colors.content)
        assertEquals(Color(0xFFDAE2FF), colors.container)
        assertEquals(Color(0xFF0F1F4F), colors.content)
    }

    @Test fun notCollectingUsesPrimaryContainerInDark() {
        val (colors, container, content) = colors(running = false, dark = true)
        assertEquals(container, colors.container)
        assertEquals(content, colors.content)
        assertEquals(Color(0xFF2A3F7A), colors.container)
        assertEquals(Color(0xFFDAE2FF), colors.content)
    }

    @Test fun collectingKeepsTheYellowPairInLight() {
        val (colors, _, _) = colors(running = true, dark = false)
        assertEquals(captureStopBackground, colors.container)
        assertEquals(captureStopForeground, colors.content)
    }

    @Test fun collectingKeepsTheYellowPairInDark() {
        val (colors, _, _) = colors(running = true, dark = true)
        assertEquals(captureStopBackground, colors.container)
        assertEquals(captureStopForeground, colors.content)
    }
}
