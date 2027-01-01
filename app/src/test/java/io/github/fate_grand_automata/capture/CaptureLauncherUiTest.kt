package io.github.fate_grand_automata.capture

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.launcher.LAUNCHER_BOND_IGNORE_BOX_TAG_PREFIX
import io.github.fate_grand_automata.ui.launcher.LAUNCHER_BOND_IGNORE_TAG_PREFIX
import io.github.fate_grand_automata.ui.launcher.ScriptLauncherResponseBuilder
import io.github.fate_grand_automata.ui.launcher.battleLauncher
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.After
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
@Config(sdk = [32], qualifiers = "en-w840dp-h800dp-hdpi")
class CaptureLauncherUiTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @After fun stop() {
        CaptureTracker.setRunning(false)
    }

    @Test fun runningHidesOnlyGainOptionEvenWhenRuntimeServerIsEn() = checkRule(true, GameServer.En.Original)

    @Test fun stoppedShowsGainOptionEvenWhenRuntimeServerIsKr() = checkRule(false, GameServer.Kr)

    @Test fun runningHidesGainOptionOnOfficialJp() = checkRule(true, GameServer.Jp.Original)

    @Test fun stoppedShowsGainOptionOnOfficialJp() = checkRule(false, GameServer.Jp.Original)

    @Test fun cancellingOnJpLeavesServerChoicesIntactAndIgnoresLegacyScriptValues() {
        val fixture = CaptureLauncherFixture(context, GameServer.Jp.Original)
        val old = fixture.core.forBattleConfig("capture-launcher").bond
        old.track.set(false)
        old.stopOnMax.set(false)
        old.ignoredCharacters.set(setOf(5))
        val open = mutableStateOf(true)
        compose.setContent {
            FGATheme {
                if (open.value) battleLauncher(fixture.prefs, prefsCore = fixture.core)
            }
        }
        compose.onNodeWithText(context.getString(R.string.p_bond_stop)).performScrollTo().performClick()
        compose.runOnIdle { open.value = false }
        compose.waitForIdle()
        val config = fixture.prefs.selectedBattleConfig
        assertTrue(config.stopOnBondMax)
        assertTrue(config.trackBond)
        assertEquals(setOf(2), config.bondMaxIgnoredCharacters)
        assertEquals(false, old.stopOnMax.get())
        assertEquals(setOf(5), old.ignoredCharacters.get())
    }

    @Test fun switchingScriptsKeepsOneDraftAndOnlyConfirmSavesForThisServer() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        val prefs = fixture.prefs
        val other = prefs.addBattleConfig("other")
        other.name = "Second"
        lateinit var response: ScriptLauncherResponseBuilder
        compose.setContent {
            FGATheme {
                Surface(Modifier.fillMaxSize()) {
                    response = battleLauncher(prefs, prefsCore = fixture.core)
                }
            }
        }
        compose.onNodeWithText(context.getString(R.string.p_bond_track)).performScrollTo().performClick()
        val slot = compose.onNodeWithTag("${LAUNCHER_BOND_IGNORE_TAG_PREFIX}1")
        slot.performScrollTo().performClick()
        compose.onNodeWithText("Second").performClick()
        compose.onNodeWithTag("${LAUNCHER_BOND_IGNORE_TAG_PREFIX}1").performScrollTo().assertIsOn()
        compose.runOnIdle {
            assertTrue(prefs.selectedBattleConfig.trackBond)
            assertEquals(setOf(2), other.bondMaxIgnoredCharacters)
            response.build()
            assertEquals("other", prefs.selectedBattleConfig.id)
            for (config in prefs.battleConfigs) {
                assertEquals(false, config.trackBond)
                assertTrue(config.stopOnBondMax)
                assertEquals(setOf(1, 2), config.bondMaxIgnoredCharacters)
            }
            prefs.gameServer = GameServer.Jp.Original
            assertEquals(false, other.stopOnBondMax)
            assertEquals(emptySet<Int>(), other.bondMaxIgnoredCharacters)
            prefs.gameServer = GameServer.Kr
            assertTrue(other.stopOnBondMax)
        }
    }

    @Test fun ignoreCharactersSitUnderTheirTitleWithTheBoxRightUnderEachLabel() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        lateinit var response: ScriptLauncherResponseBuilder
        compose.setContent {
            FGATheme {
                Surface(Modifier.fillMaxSize()) {
                    response =
                        battleLauncher(fixture.prefs, prefsCore = fixture.core)
                }
            }
        }
        val title = compose.onNodeWithText(
            context.getString(R.string.p_bond_ignore_characters),
        ).performScrollTo().getUnclippedBoundsInRoot()
        val label = compose.onNodeWithText(
            context.getString(R.string.p_bond_position, 1),
            useUnmergedTree = true,
        ).getUnclippedBoundsInRoot()
        val box = compose.onNodeWithTag(
            "${LAUNCHER_BOND_IGNORE_BOX_TAG_PREFIX}1",
            useUnmergedTree = true,
        ).getUnclippedBoundsInRoot()
        assertTrue("title to label ${label.top - title.bottom}", label.top - title.bottom >= 6.dp)
        val drawnTop = (box.top + box.bottom) / 2 - 10.dp
        assertTrue("label to box ${drawnTop - label.bottom}", drawnTop - label.bottom <= 8.dp)
        val slot = compose.onNodeWithTag("${LAUNCHER_BOND_IGNORE_TAG_PREFIX}1")
        assertTrue(slot.getUnclippedBoundsInRoot().height >= 48.dp)
        compose.onNodeWithText(context.getString(R.string.p_bond_position, 1)).performClick()
        slot.assertIsOn()
        compose.runOnIdle { response.build() }
        assertEquals(setOf(1, 2), fixture.bond.ignoredCharacters.get())
    }

    private fun checkRule(running: Boolean, server: GameServer) {
        CaptureTracker.setRunning(running)
        val fixture = CaptureLauncherFixture(context, server)
        val redraw = mutableStateOf(0)
        lateinit var response: ScriptLauncherResponseBuilder
        compose.setContent {
            FGATheme {
                Surface(Modifier.fillMaxSize()) {
                    Text("${redraw.value}")
                    response = battleLauncher(fixture.prefs, prefsCore = fixture.core)
                }
            }
        }
        val stopText = context.getString(R.string.p_bond_stop)
        compose.onNodeWithText(stopText).performScrollTo().assertIsDisplayed()
        val track = compose.onNodeWithText(context.getString(R.string.p_bond_track))
        if (running) track.assertDoesNotExist() else track.assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.p_bond_ignore_characters)).assertIsDisplayed()
        compose.runOnIdle {
            CaptureTracker.setRunning(!running)
            redraw.value++
        }
        if (running) track.assertDoesNotExist() else track.assertIsDisplayed()
        compose.runOnIdle { response.build() }
        assertTrue(fixture.bond.track.get())
        assertTrue(fixture.bond.stopOnMax.get())
        assertEquals(setOf(2), fixture.bond.ignoredCharacters.get())
    }
}
