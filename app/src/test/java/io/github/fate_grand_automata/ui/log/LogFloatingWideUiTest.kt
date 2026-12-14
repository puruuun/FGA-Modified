package io.github.fate_grand_automata.ui.log

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "en-w1020dp-h800dp-hdpi")
class LogFloatingWideUiTest {
    private val rule = createComposeRule()

    @get:Rule val rules = screenshotRules(rule)

    @Test fun theFilterButtonSitsInTheListPaneNotTheDetailPane() {
        rule.setContent {
            FGATheme(darkTheme = false) {
                LogScreenContent(listOf(battleLogFixture("a"), battleLogFixture("b").copy(endedAt = 1)), {}, {})
            }
        }
        val root = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val button = rule.onNodeWithTag("log-filter-button").fetchSemanticsNode().boundsInRoot
        assertTrue(button.right < root.width / 2)
        assertTrue(button.bottom <= root.bottom)
    }
}
