package io.github.fate_grand_automata.ui.log

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "ko-w360dp-h800dp-hdpi")
class LogFilterButtonColourTest {
    private val rule = createComposeRule()

    @get:Rule val rules = screenshotRules(rule)

    private fun colours(active: Boolean): Pair<Int, Int> {
        var primary = Color.Unspecified
        var error = Color.Unspecified
        rule.setContent {
            FGATheme(false) {
                primary = MaterialTheme.colorScheme.primary
                error = MaterialTheme.colorScheme.error
                LogFilterButton(active) {}
            }
        }
        rule.waitForIdle()
        val button = rule.onNodeWithTag("log-filter-button").captureToImage().toPixelMap()
        assertEquals(primary.toArgb(), button[3, button.height / 2].toArgb())
        if (active) {
            val badge = rule.onNodeWithTag("log-filter-active", useUnmergedTree = true).captureToImage().toPixelMap()
            assertEquals(error.toArgb(), badge[badge.width / 2, badge.height / 2].toArgb())
        }
        return primary.toArgb() to error.toArgb()
    }

    @Test fun theFilterButtonIsPrimary() {
        colours(active = false)
    }

    @Test fun theActiveBadgeStaysVisibleOnThePrimaryButton() {
        val (primary, error) = colours(active = true)
        assert(primary != error)
    }
}
