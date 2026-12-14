package io.github.fate_grand_automata.ui.battle_config_item

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.test.core.app.ApplicationProvider
import assertk.assertThat
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isNotEqualTo
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.card_priority.CardPriorityScreen
import io.github.fate_grand_automata.ui.card_priority.CardPriorityViewModel
import io.github.fate_grand_automata.ui.pref_support.PreferredSupport
import io.github.fate_grand_automata.ui.pref_support.SupportViewModel
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.util.StorageProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "en-w700dp-h3000dp-hdpi")
class SubScreenCardStyleTest {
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

    private fun prefs(name: String): PrefsCore {
        val shared = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        shared.edit().clear().commit()
        return PrefsCore(PrefMaker(shared), context)
    }

    private fun assertCardsAreSurfaceContainer(minimumCards: Int) {
        val colors = checkNotNull(scheme)
        assertThat(colors.surfaceContainer.toArgb()).isNotEqualTo(colors.surfaceVariant.toArgb())
        val cards = composeRule.onAllNodesWithTag(EDITOR_CARD_TAG)
        val count = cards.fetchSemanticsNodes().size
        assertThat(count).isGreaterThan(minimumCards - 1)
        for (i in 0 until count) {
            val bitmap = cards[i].captureToImage().asAndroidBitmap()
            assertThat(Integer.toHexString(bitmap.getPixel(3, bitmap.height / 2)) + " #$i")
                .isEqualTo(Integer.toHexString(colors.surfaceContainer.toArgb()) + " #$i")
        }
    }

    private fun supportScreen(dark: Boolean) {
        val core = prefs("subscreen_support_$dark")
        val vm = SupportViewModel(StorageProvider(core, context))
        composeRule.setContent {
            FGATheme(darkTheme = dark) {
                SchemeProbe()
                PreferredSupport(core.forBattleConfig("t").support, vm)
            }
        }
        composeRule.waitForIdle()
        assertCardsAreSurfaceContainer(minimumCards = 3)
    }

    private fun cardPriorityScreen(dark: Boolean) {
        val core = prefs("subscreen_priority_$dark")
        val vm = CardPriorityViewModel(core, "subscreen_priority_$dark", profileIndex = 0)
        composeRule.setContent {
            FGATheme(darkTheme = dark) {
                SchemeProbe()
                CardPriorityScreen(vm = vm)
            }
        }
        composeRule.waitForIdle()
        assertCardsAreSurfaceContainer(minimumCards = 2)
    }

    @Test
    fun `support preference cards are surfaceContainer in the light theme`() = supportScreen(dark = false)

    @Test
    fun `support preference cards are surfaceContainer in the dark theme`() = supportScreen(dark = true)

    @Test
    fun `card priority cards are surfaceContainer in the light theme`() = cardPriorityScreen(dark = false)

    @Test
    fun `card priority cards are surfaceContainer in the dark theme`() = cardPriorityScreen(dark = true)
}
