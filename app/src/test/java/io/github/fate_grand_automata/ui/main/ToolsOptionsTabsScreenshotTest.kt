package io.github.fate_grand_automata.ui.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.fate_grand_automata.ui.account.DashboardUiFixture
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ToolsOptionsTabsScreenshotTest(private val width: Int, private val height: Int) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}x{1}")
        fun sizes() = listOf(arrayOf<Any>(360, 800), arrayOf<Any>(1280, 800))
    }

    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val fixture by lazy { DashboardUiFixture() }

    private fun tab(name: String, tab: TopLevelDestination, content: @Composable () -> Unit) = compose.shoot(
        folder = "design-0031",
        name = name,
        widthDp = width,
        heightDp = height,
        locale = "ko",
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            MainTabLayout(tab, wideNavigation(), {}) { modifier ->
                Box(modifier) { content() }
            }
        }
    }

    @Test fun tools() = tab("Tools", TopLevelDestination.Tools) { fixture.Icons { fixture.Tools() } }

    @Test fun options() = tab("Options", TopLevelDestination.Options) { fixture.More() }
}
