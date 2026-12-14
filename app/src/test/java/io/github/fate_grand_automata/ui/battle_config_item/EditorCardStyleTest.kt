package io.github.fate_grand_automata.ui.battle_config_item

import android.app.Application
import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isNotEqualTo
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.captureBitmap
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [32], qualifiers = "w700dp-h3000dp")
class EditorCardStyleTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules = screenshotRules(composeRule)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private var scheme: ColorScheme? = null

    private fun render(dark: Boolean) {
        val config = BattleConfigCore("editor_card_style", context).apply { name.set("Style") }
        composeRule.setContent {
            FGATheme(darkTheme = dark) {
                SchemeProbe { scheme = it }
                BattleConfigContent(
                    config = config,
                    maxSkillText = "",
                    onExport = {},
                    onCopy = {},
                    onDelete = {},
                    navigate = {},
                    paneMode = true,
                )
            }
        }
        composeRule.waitForIdle()
    }

    @Composable
    private fun SchemeProbe(onScheme: (ColorScheme) -> Unit) {
        val current = MaterialTheme.colorScheme
        SideEffect { onScheme(current) }
    }

    private fun pixelInside(node: SemanticsNodeInteraction): Int {
        val bitmap = node.captureToImage().asAndroidBitmap()
        return bitmap.getPixel(3, bitmap.height / 2)
    }

    private fun cardsUseSurfaceContainer(dark: Boolean) {
        render(dark)
        val colors = checkNotNull(scheme)
        assertThat(colors.surfaceContainer.toArgb()).isNotEqualTo(colors.surfaceVariant.toArgb())
        val cards = composeRule.onAllNodesWithTag(EDITOR_CARD_TAG)
        val count = cards.fetchSemanticsNodes().size
        assertThat(count).isGreaterThan(6)
        for (i in 0 until count) {
            val bounds = cards[i].fetchSemanticsNode().boundsInRoot
            val actual = Integer.toHexString(pixelInside(cards[i])) + " #$i $bounds"
            val expected = Integer.toHexString(colors.surfaceContainer.toArgb()) + " #$i $bounds"
            assertThat(actual).isEqualTo(expected)
        }
    }

    private fun titlesArePrimary(dark: Boolean) {
        render(dark)
        val colors = checkNotNull(scheme)
        assertThat(colors.primary.toArgb()).isNotEqualTo(colors.secondary.toArgb())
        val titles = composeRule.onAllNodesWithTag(EDITOR_TITLE_TAG)
        val count = titles.fetchSemanticsNodes().size
        assertThat(count).isGreaterThan(2)
        for (i in 0 until count) {
            val results = mutableListOf<TextLayoutResult>()
            val action = titles[i].fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)
            checkNotNull(action).action?.invoke(results)
            val style = results.single().layoutInput.style
            assertThat(style.color.toArgb()).isEqualTo(colors.primary.toArgb())
            assertThat(style.fontWeight).isEqualTo(FontWeight.Medium)
        }
    }

    @Test
    fun `editor cards are surfaceContainer in the light theme`() = cardsUseSurfaceContainer(dark = false)

    @Test
    fun `editor cards are surfaceContainer in the dark theme`() = cardsUseSurfaceContainer(dark = true)

    @Test
    fun `editor section titles are primary medium in the light theme`() = titlesArePrimary(dark = false)

    @Test
    fun `editor section titles are primary medium in the dark theme`() = titlesArePrimary(dark = true)

    private fun priorityLineHasNoBackground(dark: Boolean) {
        render(dark)
        val colors = checkNotNull(scheme)
        val chip = composeRule.onAllNodesWithTag(CARD_PRIORITY_CHIP_TAG, useUnmergedTree = true)
        assertThat(chip.fetchSemanticsNodes().size).isGreaterThan(0)
        val bitmap = chip[0].captureToImage().asAndroidBitmap()
        assertThat(Integer.toHexString(bitmap.getPixel(3, bitmap.height / 2)))
            .isEqualTo(Integer.toHexString(colors.surfaceContainer.toArgb()))
    }

    @Test
    fun `the card priority letters have no background in the light theme`() = priorityLineHasNoBackground(dark = false)

    @Test
    fun `the card priority letters have no background in the dark theme`() = priorityLineHasNoBackground(dark = true)
}
