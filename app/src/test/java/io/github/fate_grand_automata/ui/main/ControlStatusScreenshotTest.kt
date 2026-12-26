package io.github.fate_grand_automata.ui.main

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ControlStatusScreenshotTest(private val locale: String, private val width: Int, private val height: Int) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}x{2}")
        fun cases() = listOf("ko", "ja", "en").flatMap { locale ->
            listOf(320 to 700, 960 to 540, 1260 to 540).map { (w, h) -> arrayOf<Any>(locale, w, h) }
        }
    }

    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    @Test fun labelsFit() {
        compose.shoot("control-status", "home", width, height, locale = locale) {
            Surface {
                Column {
                    for (mode in ControlMode.entries) {
                        for (ready in listOf(true, false)) {
                            MainBuildStatusRow(ControlStatus(mode, ready), false, {
                            }, {}, stringResource(R.string.app_name))
                        }
                    }
                }
            }
        }
        val bounds = compose.onRoot().fetchSemanticsNode().boundsInRoot
        val chips = compose.onAllNodesWithTag("accessibilityStatus", useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(6, chips.size)
        chips.forEach { chip ->
            val results = mutableListOf<TextLayoutResult>()
            chip.children.single().config[SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            val layout = results.single()
            val last = layout.lineCount - 1
            assertEquals(layout.layoutInput.text.length, layout.getLineEnd(last, visibleEnd = true))
            assertTrue(layout.toString(), layout.getLineBottom(last) <= layout.size.height + 1f)
            for (line in 0..last) {
                assertTrue(layout.toString(), layout.getLineRight(line) <= layout.size.width + 1f)
            }
            assertTrue(
                !chip.boundsInRoot.isEmpty && chip.boundsInRoot.right <= bounds.right &&
                    chip.boundsInRoot.bottom <= bounds.bottom,
            )
        }
    }
}
