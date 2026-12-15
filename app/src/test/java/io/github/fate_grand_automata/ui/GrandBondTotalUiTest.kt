package io.github.fate_grand_automata.ui

import android.content.Context
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.SupportFilterBuild
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.SupportPrefsCore
import io.github.fate_grand_automata.ui.pref_support.GRAND_BOND_TOTAL_TAG
import io.github.fate_grand_automata.ui.pref_support.PreferredSupport
import io.github.fate_grand_automata.ui.pref_support.SupportListFilterUi
import io.github.fate_grand_automata.ui.pref_support.SupportViewModel
import io.github.fate_grand_automata.util.StorageProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "ko-w360dp-h800dp-hdpi")
class GrandBondTotalUiTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun support(name: String): Pair<PrefsCore, SupportPrefsCore> {
        val shared = context.getSharedPreferences(name, Context.MODE_PRIVATE)
        shared.edit().clear().commit()
        context.getSharedPreferences("t", Context.MODE_PRIVATE).edit().clear().commit()
        val prefs = PrefsCore(PrefMaker(shared), context)
        return prefs to prefs.forBattleConfig("t").support
    }

    private fun render(prefs: PrefsCore, withFilter: Boolean) {
        val vm = SupportViewModel(StorageProvider(prefs, context))
        val filter = if (withFilter) {
            SupportListFilterUi(R.string.support_list_filter_summary_profile, build = { SupportFilterBuild.Off })
        } else {
            null
        }
        compose.setContent { FGATheme { PreferredSupport(prefs.forBattleConfig("t").support, vm, filter = filter) } }
        compose.waitForIdle()
    }

    private val grandServant get() = context.getString(R.string.p_battle_config_support_grand_servant)
    private val title get() = context.getString(R.string.p_grand_bond_total)

    private fun scrollToGrandServant() {
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(grandServant))
    }

    private fun assertShown(shown: Boolean) {
        scrollToGrandServant()
        if (shown) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(GRAND_BOND_TOTAL_TAG))
            compose.onNodeWithTag(GRAND_BOND_TOTAL_TAG).assertExists()
            compose.onNodeWithText(title).assertExists()
        } else {
            compose.onNodeWithTag(GRAND_BOND_TOTAL_TAG).assertDoesNotExist()
            compose.onNodeWithText(title).assertDoesNotExist()
        }
    }

    @Test fun theBondTotalShowsWithGrandServantAndTheFilter() {
        val (prefs, config) = support("bond_shown")
        config.grandServant.set(true)
        render(prefs, withFilter = true)
        assertShown(true)
        compose.onNode(hasText("꺼짐") and hasAnyAncestor(hasTestTag(GRAND_BOND_TOTAL_TAG)), useUnmergedTree = true)
            .assertExists()
    }

    @Test fun theBondTotalIsHiddenWithoutTheFilter() {
        val (prefs, config) = support("bond_nofilter")
        config.grandServant.set(true)
        render(prefs, withFilter = false)
        assertShown(false)
    }

    @Test fun theBondTotalIsHiddenWithoutGrandServant() {
        val (prefs, config) = support("bond_nogrand")
        config.grandServant.set(false)
        render(prefs, withFilter = true)
        assertShown(false)
    }

    @Test fun choosingAnEntryStoresItsThreshold() {
        val (prefs, config) = support("bond_choose")
        config.grandServant.set(true)
        render(prefs, withFilter = true)
        assertShown(true)
        compose.onNodeWithTag(GRAND_BOND_TOTAL_TAG).performClick()
        compose.onNode(hasText("200 이상") and hasAnyAncestor(isDialog())).performClick()
        compose.waitForIdle()
        assertEquals(200, config.grandBondTotalMin.get())
    }

    @Test fun openingTheScreenWithGrandServantOffResetsTheBondTotal() {
        val (prefs, config) = support("bond_open_off")
        config.grandServant.set(false)
        config.grandBondTotalMin.set(200)
        render(prefs, withFilter = true)
        assertEquals(0, config.grandBondTotalMin.get())
    }

    @Test fun turningGrandServantOffResetsTheBondTotalAndHidesIt() {
        val (prefs, config) = support("bond_turn_off")
        config.grandServant.set(true)
        config.grandBondTotalMin.set(180)
        render(prefs, withFilter = true)
        assertShown(true)
        assertEquals(180, config.grandBondTotalMin.get())
        compose.runOnIdle { config.grandServant.set(false) }
        compose.waitForIdle()
        assertEquals(0, config.grandBondTotalMin.get())
        assertShown(false)
    }
}
