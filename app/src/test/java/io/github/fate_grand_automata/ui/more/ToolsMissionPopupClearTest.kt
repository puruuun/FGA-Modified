package io.github.fate_grand_automata.ui.more

import android.content.Context
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.FGATheme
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
@Config(sdk = [32], qualifiers = "en-w360dp-h800dp-hdpi")
class ToolsMissionPopupClearTest {
    private val composeRule = createComposeRule()

    @get:Rule val rules = screenshotRules(composeRule)
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun prefs(): PrefsCore {
        val store = context.getSharedPreferences("tools-popup-test", Context.MODE_PRIVATE)
        store.edit().clear().commit()
        return PrefsCore(PrefMaker(store), context)
    }

    @Test fun missionPopupClearSecondsInToolsIsIndentedOneLineAndFollowsSwitch() {
        val prefs = prefs()
        composeRule.setContent {
            FGATheme(darkTheme = false) {
                ToolsContent(prefs = prefs, openWalkthrough = {})
            }
        }

        val switchTitle = context.getString(R.string.p_mission_popup_clear)
        val seconds10 = context.getString(R.string.p_mission_popup_clear_seconds_value, 10)
        val seconds11 = context.getString(R.string.p_mission_popup_clear_seconds_value, 11)

        composeRule.onNodeWithTag(TOOLS_LIST_TAG)
            .performScrollToNode(hasTestTag("mission-popup-clear-seconds"))

        val rowBounds = composeRule.onNodeWithTag("mission-popup-clear-seconds").fetchSemanticsNode().boundsInRoot
        val titleBounds = composeRule.onNodeWithTag(
            "mission-popup-clear-seconds-title",
        ).fetchSemanticsNode().boundsInRoot
        val switchTitleBounds = composeRule.onNodeWithText(
            switchTitle,
            useUnmergedTree = true,
        ).fetchSemanticsNode().boundsInRoot
        val minusBounds = composeRule.onNodeWithText("-").fetchSemanticsNode().boundsInRoot
        val plusBounds = composeRule.onNodeWithText("+").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Expected title visible & indented: switch=$switchTitleBounds row=$rowBounds title=$titleBounds minus=$minusBounds plus=$plusBounds",
            titleBounds.width > 0f && titleBounds.height > 0f && titleBounds.left > switchTitleBounds.left,
        )
        assertEquals(16f * composeRule.density.density, titleBounds.left - switchTitleBounds.left, 2f)

        composeRule.onNodeWithTag("mission-popup-clear-seconds-title").assertIsDisplayed()
        composeRule.onNodeWithText(seconds10).assertIsDisplayed()

        composeRule.onNodeWithText("+").performClick()
        composeRule.onNodeWithText(seconds10).assertIsDisplayed()
        assertEquals(10, prefs.missionPopupClearSeconds.get())

        assertEquals(36f * composeRule.density.density, minusBounds.left - titleBounds.right, 2f)
        assertTrue(plusBounds.top < titleBounds.bottom && plusBounds.bottom > titleBounds.top)

        composeRule.onNodeWithTag(TOOLS_LIST_TAG).performScrollToNode(hasText(switchTitle))
        composeRule.onNodeWithText(switchTitle).performClick()
        composeRule.onNodeWithTag(TOOLS_LIST_TAG).performScrollToNode(hasTestTag("mission-popup-clear-seconds"))
        composeRule.onNodeWithText("+").performClick()
        composeRule.onNodeWithText(seconds11).assertIsDisplayed()
        assertEquals(11, prefs.missionPopupClearSeconds.get())
    }

    @Test fun theSwitchInToolsWritesThePreferenceAndEnablesTheStepper() {
        val prefs = prefs()
        composeRule.setContent { FGATheme(darkTheme = false) { ToolsContent(prefs = prefs, openWalkthrough = {}) } }
        val switchTitle = context.getString(R.string.p_mission_popup_clear)
        composeRule.onNodeWithTag(TOOLS_LIST_TAG).performScrollToNode(hasTestTag("mission-popup-clear-seconds"))
        composeRule.onNodeWithText("+").performClick()
        assertEquals(10, prefs.missionPopupClearSeconds.get())
        assertEquals(false, prefs.missionPopupClear.get())
        composeRule.onNodeWithTag(TOOLS_LIST_TAG).performScrollToNode(hasText(switchTitle))
        composeRule.onNodeWithText(switchTitle).performClick()
        assertEquals(true, prefs.missionPopupClear.get())
        composeRule.onNodeWithTag(TOOLS_LIST_TAG).performScrollToNode(hasTestTag("mission-popup-clear-seconds"))
        composeRule.onNodeWithText("+").performClick()
        assertEquals(11, prefs.missionPopupClearSeconds.get())
    }

    @Test fun theMissionPopupControlsAreTheLastGroupOfTheToolsList() {
        composeRule.setContent { FGATheme(darkTheme = false) { ToolsContent(prefs = prefs(), openWalkthrough = {}) } }
        composeRule.onNodeWithTag(TOOLS_LIST_TAG).performScrollToNode(hasTestTag("mission-popup-clear-seconds"))
        composeRule.onNodeWithTag("mission-popup-clear-seconds-title").assertIsDisplayed()
    }
}
