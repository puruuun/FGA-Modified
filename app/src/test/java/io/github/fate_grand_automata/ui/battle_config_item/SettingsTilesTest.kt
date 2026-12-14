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
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.containsExactly
import assertk.assertions.isEqualTo
import assertk.assertions.isFalse
import assertk.assertions.isNotEqualTo
import assertk.assertions.isTrue
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [32], qualifiers = "ko-w1020dp-h3000dp")
class SettingsTilesTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules = screenshotRules(composeRule)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private var scheme: ColorScheme? = null

    @Composable
    private fun SchemeProbe() {
        val current = MaterialTheme.colorScheme
        SideEffect { scheme = current }
    }

    private fun render(config: BattleConfigCore, dark: Boolean = false, subtitle: String? = "sub") {
        composeRule.setContent {
            FGATheme(darkTheme = dark) {
                SchemeProbe()
                BattleConfigContent(
                    config = config,
                    maxSkillText = "",
                    onExport = {},
                    onCopy = {},
                    onDelete = {},
                    navigate = {},
                    paneMode = true,
                    paneSubtitle = subtitle,
                )
            }
        }
        composeRule.waitForIdle()
    }

    private fun config(id: String) = BattleConfigCore("settings_tiles_$id", context).apply { name.set("Tiles") }

    private fun tileTops(): List<Int> = composeRule.onAllNodesWithTag(SETTINGS_TILE_TAG).fetchSemanticsNodes()
        .map { it.boundsInRoot.top.toInt() }

    @Test
    fun `six tiles sit in one row on a wide editor`() {
        render(config("wide"))
        assertThat(tileTops().distinct().size).isEqualTo(1)
        assertThat(tileTops().size).isEqualTo(6)
    }

    @Test
    @Config(qualifiers = "ko-w360dp-h3000dp")
    fun `six tiles form three by two on a phone`() {
        render(config("phone"))
        val tops = tileTops()
        assertThat(tops.size).isEqualTo(6)
        assertThat(tops.groupBy { it }.values.map { it.size }).containsExactly(3, 3)
    }

    @Test
    @Config(qualifiers = "ko-w360dp-h3000dp")
    fun `the retreat and restart label fits inside its tile on a phone`() {
        render(config("label"))
        val label = context.getString(R.string.p_battle_config_turn_limit_retreat_label)
        val results = mutableListOf<TextLayoutResult>()
        val node = composeRule.onNodeWithText(label, useUnmergedTree = true).fetchSemanticsNode()
        checkNotNull(node.config.getOrNull(SemanticsActions.GetTextLayoutResult)).action?.invoke(results)
        val r = results.single()
        val tileWidth = tileWithLabel(R.string.p_battle_config_turn_limit_retreat_label).fetchSemanticsNode().size.width
        assertThat(r.lineCount <= 2).isTrue()
        assertThat(r.didOverflowHeight).isFalse()
        assertThat(r.size.width <= tileWidth).isTrue()
    }

    private fun pixel(tile: androidx.compose.ui.test.SemanticsNodeInteraction): Int {
        val bitmap = tile.captureToImage().asAndroidBitmap()
        return bitmap.getPixel(3, bitmap.height / 2)
    }

    private fun tileWithLabel(resId: Int) =
        composeRule.onNode(hasTestTag(SETTINGS_TILE_TAG) and hasText(context.getString(resId), substring = true))

    @Test
    fun `a tile that is not at its default uses primaryContainer`() {
        val config = config("set").apply { party.set(2) }
        render(config)
        val colors = checkNotNull(scheme)
        assertThat(colors.primaryContainer.toArgb()).isNotEqualTo(colors.surfaceContainerLowest.toArgb())
        assertThat(pixel(tileWithLabel(R.string.p_battle_config_party))).isEqualTo(colors.primaryContainer.toArgb())
        assertThat(pixel(tileWithLabel(R.string.p_battle_config_raid)))
            .isEqualTo(colors.surfaceContainerLowest.toArgb())
    }

    @Test
    fun `a tile at its default uses surfaceContainerLowest in the dark theme`() {
        render(config("dark"), dark = true)
        val colors = checkNotNull(scheme)
        assertThat(pixel(tileWithLabel(R.string.p_battle_config_party)))
            .isEqualTo(colors.surfaceContainerLowest.toArgb())
    }

    @Test
    fun `the face card text is in the info line and not in a card`() {
        render(config("face"))
        val face = context.getString(R.string.face_card_check_auto_off)
        composeRule.onNodeWithTag(PANE_SUBTITLE_TAG).assertTextContains(face, substring = true)
        val inCard = composeRule.onAllNodes(
            hasText(face, substring = true) and hasAnyAncestor(hasTestTag(EDITOR_CARD_TAG)),
        )
        assertThat(inCard.fetchSemanticsNodes().isEmpty()).isTrue()
    }
}
