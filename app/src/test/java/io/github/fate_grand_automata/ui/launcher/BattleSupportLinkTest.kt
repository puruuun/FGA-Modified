package io.github.fate_grand_automata.ui.launcher

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.capture.CaptureLauncherFixture
import io.github.fate_grand_automata.prefs.core.SupportFilterScope
import io.github.fate_grand_automata.prefs.core.SupportFilterServer
import io.github.fate_grand_automata.prefs.core.SupportFilterSource
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [32], qualifiers = "ko-w960dp-h600dp-hdpi")
class BattleSupportLinkTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val kr = SupportFilterServer.KR
    private val jp = SupportFilterServer.JP
    private var visible by mutableStateOf(true)

    private fun fixture(server: GameServer = GameServer.Kr): CaptureLauncherFixture {
        val fixture = CaptureLauncherFixture(context, server)
        fixture.core.captureTrackerEnabled.set(true)
        fixture.core.forBattleConfig("capture-launcher").support.preferredServants.set(setOf("Arcueid"))
        fixture.core.battleConfigList.set(setOf("capture-launcher", "empty"))
        fixture.core.forBattleConfig("empty").name.set("빈 조건")
        return fixture
    }

    private fun open(fixture: CaptureLauncherFixture, panel: LauncherPanel = LauncherPanel.None) {
        compose.setContent {
            if (visible) {
                FGATheme {
                    ScriptLauncher(ScriptModeEnum.Battle, {}, fixture.prefs, fixture.core, initialPanel = panel)
                }
            }
        }
        compose.waitForIdle()
    }

    private fun chooseProfile() {
        compose.onNodeWithTag(SUPPORT_FILTER_LOAD_PROFILE_TAG).performClick()
        compose.onNodeWithTag("${SUPPORT_FILTER_PROFILE_ITEM_TAG}custom").performClick()
        compose.waitForIdle()
    }

    private fun select(text: String) {
        compose.onNodeWithText(text).performClick()
        compose.waitForIdle()
    }

    @Test fun closedPanelFollowsTheSelectionAndClearsEmptyCriteriaWithoutSwitchingOn() {
        val fixture = fixture()
        val filter = fixture.core.supportFilter(kr)
        filter.conditions.friendsOnly.set(true)
        open(fixture)
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertDoesNotExist()
        assertEquals(setOf("Arcueid"), filter.conditions.preferredServants.get())
        assertFalse(filter.conditions.friendsOnly.get())
        select("빈 조건")
        assertEquals("빈 조건", filter.sourceName.get())
        assertEquals(emptySet(), filter.conditions.preferredServants.get())
        assertFalse(filter.enabled.get())
        select("테스트 주회")
        assertEquals(setOf("Arcueid"), filter.conditions.preferredServants.get())
        compose.onNodeWithText("테스트 주회").assertIsSelected()
    }

    @Test fun profileFollowsOnlyItsScriptAndTheScriptButtonReleasesIt() {
        val fixture = fixture(GameServer.Jp.Original)
        val filter = fixture.core.supportFilter(jp)
        val profile = fixture.core.addSupportFilterProfile("특별", "custom")
        profile.support.friendsOnly.set(true)
        filter.enabled.set(true)
        open(fixture, LauncherPanel.SupportFilter)
        chooseProfile()
        assertEquals("특별", filter.sourceName.get())
        select("빈 조건")
        assertFalse(filter.conditions.friendsOnly.get())
        assertEquals(SupportFilterSource.Config, filter.source.get())
        select("테스트 주회")
        assertTrue(filter.conditions.friendsOnly.get())
        assertEquals(SupportFilterSource.Profile, filter.source.get())
        compose.onNodeWithTag(SUPPORT_FILTER_TAKE_CONFIG_TAG).performClick()
        select("빈 조건")
        select("테스트 주회")
        assertEquals(SupportFilterSource.Config, filter.source.get())
        assertEquals(setOf("Arcueid"), filter.conditions.preferredServants.get())
        assertTrue(filter.enabled.get())
    }

    @Test fun removingAProfileClearsTheLinkEvenIfTheIdIsReused() {
        val fixture = fixture()
        val prefs = fixture.core
        prefs.addSupportFilterProfile("현재", "custom").support.friendsOnly.set(true)
        open(fixture, LauncherPanel.SupportFilter)
        chooseProfile()
        select("빈 조건")
        prefs.removeSupportFilterProfile("custom")
        prefs.addSupportFilterProfile("별개", "custom").support.score62Check.set(true)
        select("테스트 주회")
        val active = prefs.supportFilter(kr)
        assertEquals("테스트 주회", active.sourceName.get())
        assertFalse(active.conditions.friendsOnly.get())
        assertFalse(active.conditions.score62Check.get())
    }

    @Test fun captureAvailabilityActivatesOnlyTheCurrentChoice() {
        val fixture = fixture()
        val prefs = fixture.core
        prefs.captureTrackerEnabled.set(false)
        prefs.supportFilter(kr).conditions.friendsOnly.set(true)
        open(fixture)
        select("빈 조건")
        assertTrue(prefs.supportFilter(kr).conditions.friendsOnly.get())
        compose.runOnIdle { prefs.captureTrackerEnabled.set(true) }
        compose.waitForIdle()
        assertEquals("빈 조건", prefs.supportFilter(kr).sourceName.get())
        assertFalse(prefs.supportFilter(kr).conditions.friendsOnly.get())
        select("테스트 주회")
        assertEquals("테스트 주회", prefs.supportFilter(kr).sourceName.get())
    }

    @Test fun becomingReadyAppliesTheLatestChoiceWithoutOpeningThePanel() {
        val fixture = fixture()
        val prefs = fixture.core
        prefs.supportFilterInitFailed()
        val filter = prefs.supportFilter(kr)
        filter.conditions.friendsOnly.set(true)
        open(fixture)
        select("빈 조건")
        assertTrue(filter.conditions.friendsOnly.get())
        compose.runOnIdle { prefs.prepareSupportFilters() }
        compose.waitForIdle()
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertDoesNotExist()
        assertEquals("빈 조건", filter.sourceName.get())
        assertFalse(filter.conditions.friendsOnly.get())
        assertEquals(emptySet(), filter.conditions.preferredServants.get())
    }

    @Test fun sharedConfigRemembersDifferentProfilesPerServerAndAProfileCannotLeakIntoAnExport() {
        val fixture = fixture()
        val core = fixture.core
        val krOnly = core.addSupportFilterProfile("한국", "custom")
        krOnly.scope.set(SupportFilterScope.KR)
        val jpOnly = core.addSupportFilterProfile("일본", "other")
        jpOnly.scope.set(SupportFilterScope.JP)
        val selected = fixture.prefs.selectedBattleConfig
        val before = selected.export()
        open(fixture, LauncherPanel.SupportFilter)
        chooseProfile()
        compose.runOnIdle { visible = false }
        compose.waitForIdle()
        fixture.prefs.gameServer = GameServer.Jp.Original
        fixture.prefs.selectedBattleConfig = selected
        compose.runOnIdle { visible = true }
        compose.onNodeWithTag(SUPPORT_FILTER_LOAD_PROFILE_TAG).performClick()
        compose.onNodeWithTag("${SUPPORT_FILTER_PROFILE_ITEM_TAG}custom").assertDoesNotExist()
        compose.onNodeWithTag("${SUPPORT_FILTER_PROFILE_ITEM_TAG}other").performClick()
        select("빈 조건")
        assertEquals("빈 조건", core.supportFilter(jp).sourceName.get())
        select("테스트 주회")
        assertEquals("일본", core.supportFilter(jp).sourceName.get())
        compose.runOnIdle { visible = false }
        compose.waitForIdle()
        fixture.prefs.gameServer = GameServer.Kr
        compose.runOnIdle { visible = true }
        select("빈 조건")
        select("테스트 주회")
        assertEquals("한국", core.supportFilter(kr).sourceName.get())
        assertEquals(before, selected.export())
    }

    @Test fun reopeningRefreshesTheChosenProfileAndRejectsAnIncompatibleScope() {
        val fixture = fixture()
        val filter = fixture.core.supportFilter(kr)
        val profile = fixture.core.addSupportFilterProfile("이벤트", "custom")
        open(fixture, LauncherPanel.SupportFilter)
        chooseProfile()
        compose.runOnIdle { visible = false }
        compose.waitForIdle()
        profile.name.set("수정된 이벤트")
        profile.support.mlb.set(true)
        assertFalse(filter.conditions.mlb.get())
        compose.runOnIdle { visible = true }
        compose.waitForIdle()
        assertEquals("수정된 이벤트", filter.sourceName.get())
        assertTrue(filter.conditions.mlb.get())
        select("빈 조건")
        profile.scope.set(SupportFilterScope.JP)
        select("테스트 주회")
        assertFalse(filter.conditions.mlb.get())
        assertEquals(SupportFilterSource.Config, filter.source.get())
        profile.scope.set(SupportFilterScope.KR)
        select("빈 조건")
        select("테스트 주회")
        assertEquals(SupportFilterSource.Config, filter.source.get())
    }
}
