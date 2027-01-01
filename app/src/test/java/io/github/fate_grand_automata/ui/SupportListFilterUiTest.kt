package io.github.fate_grand_automata.ui

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.CaptureLauncherFixture
import io.github.fate_grand_automata.capture.SupportFilterBuild
import io.github.fate_grand_automata.capture.SupportListFilterController
import io.github.fate_grand_automata.capture.SupportListFilterState
import io.github.fate_grand_automata.capture.SupportListLastResult
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.SupportFilterScope
import io.github.fate_grand_automata.prefs.core.SupportFilterServer
import io.github.fate_grand_automata.prefs.core.SupportFilterSource
import io.github.fate_grand_automata.prefs.core.SupportFilterStatus
import io.github.fate_grand_automata.scripts.capture.SupportListCounts
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum
import io.github.fate_grand_automata.ui.launcher.LauncherPanel
import io.github.fate_grand_automata.ui.launcher.SUPPORT_FILTER_CHIP_TAG
import io.github.fate_grand_automata.ui.launcher.SUPPORT_FILTER_LOAD_PROFILE_TAG
import io.github.fate_grand_automata.ui.launcher.SUPPORT_FILTER_PANEL_TAG
import io.github.fate_grand_automata.ui.launcher.SUPPORT_FILTER_PROFILE_ITEM_TAG
import io.github.fate_grand_automata.ui.launcher.SUPPORT_FILTER_REASON_TAG
import io.github.fate_grand_automata.ui.launcher.SUPPORT_FILTER_TAKE_CONFIG_TAG
import io.github.fate_grand_automata.ui.launcher.SUPPORT_FILTER_TOGGLE_TAG
import io.github.fate_grand_automata.ui.launcher.ScriptLauncher
import io.github.fate_grand_automata.ui.launcher.SupportFilterLauncherPanel
import io.github.fate_grand_automata.ui.more.IMPORT_CONFIG_TAG
import io.github.fate_grand_automata.ui.more.IMPORT_FROM_BATTLE_CONFIG_TAG
import io.github.fate_grand_automata.ui.more.SUPPORT_FILTER_ADD_PROFILE_TAG
import io.github.fate_grand_automata.ui.more.SUPPORT_FILTER_DELETE_CONFIRM_TAG
import io.github.fate_grand_automata.ui.more.SUPPORT_FILTER_DELETE_TAG
import io.github.fate_grand_automata.ui.more.SUPPORT_FILTER_PROFILE_MENU_TAG
import io.github.fate_grand_automata.ui.more.SUPPORT_FILTER_RENAME_TAG
import io.github.fate_grand_automata.ui.more.SUPPORT_FILTER_USE_PROFILE_TAG
import io.github.fate_grand_automata.ui.more.SupportFilterProfile
import io.github.fate_grand_automata.ui.more.SupportListFilterScreen
import io.github.fate_grand_automata.ui.more.SupportListLastResultLine
import io.github.fate_grand_automata.ui.pref_support.DISPLAYED_ASCENSION_CHIP_TAG
import io.github.fate_grand_automata.ui.pref_support.DISPLAYED_ASCENSION_TAG
import io.github.fate_grand_automata.ui.pref_support.FilterScopeLabel
import io.github.fate_grand_automata.ui.pref_support.PreferredSupport
import io.github.fate_grand_automata.ui.pref_support.SUPPORT_LIST_FILTER_HEADER_TAG
import io.github.fate_grand_automata.ui.pref_support.SUPPORT_LIST_FILTER_NOTICE_TAG
import io.github.fate_grand_automata.ui.pref_support.SupportListFilterUi
import io.github.fate_grand_automata.ui.pref_support.SupportViewModel
import io.github.fate_grand_automata.util.StorageProvider
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, sdk = [32], qualifiers = "ko-w360dp-h800dp-hdpi")
class SupportListFilterUiTest {
    private val result get() = SupportListFilterState[SupportFilterServer.KR].result
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before fun reset() = SupportListFilterState.clearResults()

    private val lastText = "20명 중 12명 표시"

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun switchingServersRestoresOnlyTheirLastFilter() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        fixture.core.captureTrackerEnabled.set(true)
        fixture.core.addSupportFilterProfile("Shared", "shared").support.friendsOnly.set(true)
        var game by mutableStateOf<GameServer>(GameServer.Kr)
        compose.setContent {
            androidx.compose.runtime.key(game) {
                fixture.prefs.gameServer = game
                FGATheme {
                    ScriptLauncher(
                        ScriptModeEnum.Battle,
                        {},
                        fixture.prefs,
                        fixture.core,
                        initialPanel = LauncherPanel.SupportFilter,
                    )
                }
            }
        }
        compose.onNodeWithTag(SUPPORT_FILTER_LOAD_PROFILE_TAG).performClick()
        compose.onNodeWithTag("${SUPPORT_FILTER_PROFILE_ITEM_TAG}shared").performClick()
        compose.onNodeWithTag(SUPPORT_FILTER_TOGGLE_TAG).performClick()
        compose.onNodeWithTag(SUPPORT_FILTER_TOGGLE_TAG).assertIsOn()
        compose.onNodeWithText("조건 출처: 프로필 Shared").assertExists()
        compose.runOnIdle { game = GameServer.Jp.Original }
        compose.onNodeWithTag(SUPPORT_FILTER_TOGGLE_TAG).assertIsOff()
        compose.onNodeWithText("조건 출처: 프로필 Shared").assertDoesNotExist()
        compose.onNodeWithTag(SUPPORT_FILTER_TAKE_CONFIG_TAG).performClick()
        compose.runOnIdle { game = GameServer.Kr }
        compose.onNodeWithTag(SUPPORT_FILTER_TOGGLE_TAG).assertIsOn()
        compose.onNodeWithText("조건 출처: 프로필 Shared").assertExists()
    }

    @Test fun anUnreadableFilterStopsLoadingWithoutOverwritingProfilesAndCanRecover() {
        val store = context.getSharedPreferences("filter-failure", Context.MODE_PRIVATE)
        val prefs = PrefsCore(PrefMaker(store), context)
        prefs.supportFilterMigrated.set(true)
        prefs.supportFilterToggleMigrated.set(true)
        prefs.addSupportFilterProfile("Daily", "saved").support.friendsOnly.set(true)
        store.edit().putString("support_filter_on", "broken").commit()
        compose.setContent { FGATheme { SupportListFilterScreen(prefs, editProfile = {}) } }
        compose.onNodeWithText("Daily").assertDoesNotExist()
        SupportListFilterController.init(context, prefs)
        try {
            runBlocking { withTimeout(10_000) { SupportListFilterController.watcherForTesting!!.join() } }
            compose.onNodeWithText("필터 설정을 불러올 수 없습니다. FGA를 다시 시작해 주세요.").assertExists()
            compose.onNodeWithText("Daily").assertDoesNotExist()
            store.edit().remove("support_filter_on").commit()
            SupportListFilterController.init(context, prefs)
            compose.waitUntil(10_000) { prefs.supportFilterStatus.value == SupportFilterStatus.Ready }
            compose.onNodeWithText("Daily").assertExists()
            assertTrue(prefs.forSupportFilterProfile("saved").support.friendsOnly.get())
        } finally {
            SupportListFilterController.watcherForTesting?.cancel()
        }
    }

    @Test fun aSharedProfileIsOnlyUnderShowAllAndRequiresADestinationInTools() {
        val prefs = prefs()
        prefs.addSupportFilterProfile("Shared", "shared").support.friendsOnly.set(true)
        compose.setContent { FGATheme { SupportListFilterScreen(prefs, editProfile = {}) } }
        compose.onNodeWithText("Shared").assertExists()
        for (server in listOf("KR", "JP")) {
            compose.onNodeWithTag("supportListFilter:tab:$server").performClick()
            compose.onNodeWithText("Shared").assertDoesNotExist()
        }
        compose.onNodeWithTag("supportListFilter:tab:All").performClick()
        compose.onNodeWithTag("${SUPPORT_FILTER_USE_PROFILE_TAG}shared").performClick()
        compose.onNodeWithTag("supportListFilter:apply:JP").assertExists()
        compose.onNodeWithText(context.getString(android.R.string.cancel)).performClick()
        assertFalse(prefs.supportFilter(SupportFilterServer.KR).conditions.friendsOnly.get())
        assertFalse(prefs.supportFilter(SupportFilterServer.JP).conditions.friendsOnly.get())
        compose.onNodeWithTag("${SUPPORT_FILTER_USE_PROFILE_TAG}shared").performClick()
        compose.onNodeWithTag("supportListFilter:apply:KR").performClick()
        compose.onNodeWithTag("supportListFilter:apply:JP").assertDoesNotExist()
        assertTrue(prefs.supportFilter(SupportFilterServer.KR).conditions.friendsOnly.get())
        assertFalse(prefs.supportFilter(SupportFilterServer.JP).conditions.friendsOnly.get())
        assertEquals(SupportFilterScope.All, prefs.forSupportFilterProfile("shared").scope.get())
        assertEquals("KR에 Shared의 조건을 적용했습니다", ShadowToast.getTextOfLatestToast())
    }

    @Test fun aNewProfileCanMoveBetweenAllServersAndOneServerWithoutLosingConditions() {
        val prefs = prefs()
        val profile = prefs.addSupportFilterProfile("Shared", "s")
        profile.support.friendsOnly.set(true)
        profileScreen(prefs, profile)
        compose.onNodeWithText("모든 서버").assertExists()
        for (scope in listOf("KR", "JP", "All")) {
            compose.onNodeWithTag("supportListFilter:server").performClick()
            compose.onNodeWithTag("supportListFilter:scope:$scope").performClick()
            compose.waitForIdle()
            assertEquals(scope, profile.scope.get().name)
            assertTrue(profile.support.friendsOnly.get())
        }
        compose.onNodeWithText("모든 서버").assertExists()
    }

    @Test fun aScopedProfileMovesToItsNewTabAndAppliesOnlyThere() {
        val prefs = prefs()
        val profile = prefs.addSupportFilterProfile("Daily", "one")
        profile.scope.set(SupportFilterScope.KR)
        profile.support.friendsOnly.set(true)
        var resources by mutableStateOf(context.resources)
        compose.setContent {
            CompositionLocalProvider(LocalResources provides resources) {
                FGATheme { SupportListFilterScreen(prefs, editProfile = {}) }
            }
        }
        compose.onNodeWithTag("supportListFilter:tab:All").assertIsSelected()
        compose.onNodeWithText("Daily").assertExists()
        compose.onNodeWithTag("supportListFilter:tab:JP").performClick()
        compose.onNodeWithText("Daily").assertDoesNotExist()
        compose.onNodeWithTag("supportListFilter:tab:KR").performClick()
        compose.onNodeWithText("Daily").assertExists()
        compose.runOnIdle {
            profile.scope.set(SupportFilterScope.JP)
            resources =
                context.createConfigurationContext(Configuration().apply { setLocale(Locale.JAPANESE) }).resources
        }
        compose.onNodeWithText("Daily").assertDoesNotExist()
        compose.onNodeWithTag("supportListFilter:tab:JP").performClick()
        compose.onNodeWithTag("${SUPPORT_FILTER_USE_PROFILE_TAG}one").performClick()
        compose.waitForIdle()
        assertTrue(prefs.supportFilter(SupportFilterServer.JP).conditions.friendsOnly.get())
        assertFalse(prefs.supportFilter(SupportFilterServer.KR).conditions.friendsOnly.get())
        assertFalse(prefs.supportFilter(SupportFilterServer.JP).enabled.get())
        assertEquals("JPにDailyの条件を適用しました", ShadowToast.getTextOfLatestToast())
    }

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun theLauncherOffersSharedAndMatchingProfilesAndRechecksChanges() {
        val fixture = CaptureLauncherFixture(context, GameServer.Jp.Original)
        val core = fixture.core
        core.addSupportFilterProfile("Both", "both")
        core.addSupportFilterProfile("KR only", "kr").scope.set(SupportFilterScope.KR)
        val moving = core.addSupportFilterProfile("Changing", "move")
        moving.scope.set(SupportFilterScope.JP)
        launcher(fixture, initial = LauncherPanel.SupportFilter)
        compose.onNodeWithTag(SUPPORT_FILTER_LOAD_PROFILE_TAG).performClick()
        compose.onNodeWithTag("${SUPPORT_FILTER_PROFILE_ITEM_TAG}both").assertExists()
        compose.onNodeWithTag("${SUPPORT_FILTER_PROFILE_ITEM_TAG}move").assertExists()
        compose.onNodeWithTag("${SUPPORT_FILTER_PROFILE_ITEM_TAG}kr").assertDoesNotExist()
        compose.runOnIdle { moving.scope.set(SupportFilterScope.KR) }
        compose.onNodeWithTag("${SUPPORT_FILTER_PROFILE_ITEM_TAG}move").assertDoesNotExist()
        compose.onNodeWithTag("${SUPPORT_FILTER_PROFILE_ITEM_TAG}both").performClick()
        compose.waitForIdle()
        assertEquals("Both", core.supportFilter(SupportFilterServer.JP).sourceName.get())
        assertEquals("", core.supportFilter(SupportFilterServer.KR).sourceName.get())
    }

    @Test fun showsNothingBeforeTheFirstList() {
        compose.setContent { FGATheme { SupportListLastResultLine(SupportFilterServer.KR) } }
        compose.onNodeWithText("필터 결과", substring = true).assertDoesNotExist()
    }

    @Test fun showsTheCountsAfterAFilteredList() {
        result.record(result.revision, SupportListLastResult.Result.Filtered(SupportListCounts(20, 12, 498, 15)))
        compose.setContent { FGATheme { SupportListLastResultLine(SupportFilterServer.KR) } }
        compose.onNodeWithText(lastText).assertExists()
        compose.onNodeWithText("필터 결과").assertExists()
        compose.onNodeWithText(context.getString(R.string.capture_support_filter_last, "12", 20)).assertExists()
        val label = compose.onNodeWithText(lastText).fetchSemanticsNode().config[SemanticsProperties.Text].single()
        val emphasis = label.spanStyles.filter { it.item.fontWeight == FontWeight.Bold }
        assertEquals(listOf("12"), emphasis.map { label.text.substring(it.start, it.end) })
    }

    @Test fun aListKeptWithOneFollowerWithoutServantsStillShowsZero() {
        result.record(
            result.revision,
            SupportListLastResult.Result.Filtered(SupportListCounts(20, 0, 40, 0, placeholderKept = true)),
        )
        compose.setContent { FGATheme { SupportListLastResultLine(SupportFilterServer.KR) } }
        compose.onNodeWithText("20명 중 0명 표시").assertExists()
    }

    @Test fun showsNotChangedAfterAPassThrough() {
        result.record(result.revision, SupportListLastResult.Result.Filtered(SupportListCounts(20, 12, 498, 15)))
        result.record(result.revision, SupportListLastResult.Result.Unchanged)
        compose.setContent { FGATheme { SupportListLastResultLine(SupportFilterServer.KR) } }
        compose.onNodeWithText("바꾸지 않음").assertExists()
    }

    private fun prefs(): PrefsCore {
        val store = context.getSharedPreferences("support-filter-ui", Context.MODE_PRIVATE)
        store.edit().clear().commit()
        context.getSharedPreferences(PrefsCore.MANUAL_SUPPORT_FILTER_FILE, Context.MODE_PRIVATE).edit().clear().commit()
        for (id in listOf("t", "src")) context.getSharedPreferences(id, Context.MODE_PRIVATE).edit().clear().commit()
        return PrefsCore(PrefMaker(store), context).also {
            it.captureTrackerEnabled.set(true)
            it.prepareSupportFilters()
        }
    }

    // #708
    private fun profileEditor(
        prefs: PrefsCore,
        build: SupportFilterBuild? = SupportFilterBuild.Off,
        captureAvailable: Boolean = true,
    ): io.github.fate_grand_automata.prefs.core.SupportFilterProfileCore {
        val profile = prefs.addSupportFilterProfile("Farming", "p1")
        profileScreen(prefs, profile, build, captureAvailable)
        return profile
    }

    private fun battleConfigScreen(prefs: PrefsCore) {
        val vm = SupportViewModel(StorageProvider(prefs, context))
        compose.setContent { FGATheme { PreferredSupport(prefs.forBattleConfig("t").support, vm) } }
        compose.waitForIdle()
    }

    @Test fun theProfileEditorHasNoSwitchOfItsOwn() {
        profileEditor(prefs())
        compose.onNodeWithTag(SUPPORT_LIST_FILTER_HEADER_TAG).assertExists()
        compose.onNodeWithText(context.getString(R.string.support_list_filter_summary_profile)).assertExists()
        compose.onAllNodes(
            isToggleable() and hasAnyAncestor(hasTestTag(SUPPORT_LIST_FILTER_HEADER_TAG)),
        ).assertCountEquals(0)
    }

    @Test fun aProfileShowsNoLabelOnItsAppliedConditions() {
        profileEditor(prefs())
        compose.onAllNodesWithText("필터 적용").assertCountEquals(0)
        compose.onAllNodesWithText("화면 판독만").assertCountEquals(0)
    }

    @Test fun theScopeLabelShowsOnlyForAConditionTheFilterDoesNotApply() {
        var applied by mutableStateOf(true)
        compose.setContent { FGATheme { FilterScopeLabel(applied) } }
        compose.waitForIdle()
        compose.onAllNodesWithText("화면 판독만").assertCountEquals(0)
        compose.onAllNodesWithText("필터 적용").assertCountEquals(0)
        compose.runOnIdle { applied = false }
        compose.waitForIdle()
        compose.onAllNodesWithText("화면 판독만").assertCountEquals(1)
        compose.onAllNodesWithText("필터 적용").assertCountEquals(0)
    }

    @Test fun noticeWhenCaptureIsOff() {
        profileEditor(prefs(), captureAvailable = false)
        compose.onNodeWithTag(SUPPORT_LIST_FILTER_NOTICE_TAG).assertExists()
        compose.onNodeWithText(context.getString(R.string.support_list_filter_capture_off)).assertExists()
    }

    @Test fun noticesNameWhatStopsTheFilter() {
        profileEditor(prefs(), build = SupportFilterBuild.Unmapped(listOf("My image"), listOf("My CE.png")))
        compose.onNodeWithText(
            context.getString(R.string.support_list_filter_unmapped, "My image, My CE.png"),
        ).assertExists()
    }

    @Test fun displayedAscensionChipsAreStoredPerServantInAProfile() {
        val prefs = prefs()
        val profile = prefs.addSupportFilterProfile("Farming", "p1")
        profile.support.preferredServants.set(setOf("Arcueid"))
        profileScreen(prefs, profile)
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(DISPLAYED_ASCENSION_TAG))
        compose.onNodeWithTag(DISPLAYED_ASCENSION_TAG).performClick()
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}s3:Arcueid").performClick()
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}c2:Arcueid").performClick()
        compose.waitForIdle()
        assertEquals(setOf("s3|Arcueid", "c2|Arcueid"), profile.support.displayedAscensions.get())
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}s3:Arcueid").performClick()
        compose.waitForIdle()
        assertEquals(setOf("c2|Arcueid"), profile.support.displayedAscensions.get())
    }

    @Test fun theAscensionDialogHasThreeStageChipsAndNoFinalChip() {
        val prefs = prefs()
        val profile = prefs.addSupportFilterProfile("Farming", "p1")
        profile.support.preferredServants.set(setOf("Arcueid"))
        profileScreen(prefs, profile)
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(DISPLAYED_ASCENSION_TAG))
        compose.onNodeWithTag(DISPLAYED_ASCENSION_TAG).performClick()
        for (token in listOf("s1", "s2", "s3", "c1", "c5")) {
            compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}$token:Arcueid").assertExists()
        }
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}s4:Arcueid").assertDoesNotExist()
        compose.onAllNodesWithText("최종").assertCountEquals(0)
    }

    @Test fun costumeChipsAreOneToFiveForEveryServantAndOnlyMashHasPaladinAndSwimsuit() {
        val prefs = prefs()
        val profile = prefs.addSupportFilterProfile("Farming", "p1")
        profile.support.preferredServants.set(setOf("Arcueid", "#800100"))
        profileScreen(prefs, profile)
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(DISPLAYED_ASCENSION_TAG))
        compose.onNodeWithTag(DISPLAYED_ASCENSION_TAG).performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}c7:#800100").fetchSemanticsNodes().isNotEmpty()
        }
        for (servant in listOf("Arcueid", "#800100")) {
            for (token in listOf("c1", "c2", "c3", "c4", "c5")) {
                compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}$token:$servant").assertExists()
            }
            compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}c6:$servant").assertDoesNotExist()
        }
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}c7:#800100").assertExists()
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}c10:#800100").assertExists()
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}c7:Arcueid").assertDoesNotExist()
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}c10:Arcueid").assertDoesNotExist()
        compose.onNodeWithText("팔라딘").assertExists()
        compose.onNodeWithText("한여름의 수영복 Ver.03").assertExists()
    }

    @Test fun aStoredLookWithoutAChipGetsItsOwnChipUntilItIsTurnedOff() {
        val prefs = prefs()
        val profile = prefs.addSupportFilterProfile("Farming", "p1")
        profile.support.preferredServants.set(setOf("Arcueid"))
        profile.support.displayedAscensions.set(setOf("c6|Arcueid", "c10|Arcueid", "s1|Arcueid"))
        profileScreen(prefs, profile)
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(DISPLAYED_ASCENSION_TAG))
        compose.onNodeWithTag(DISPLAYED_ASCENSION_TAG).performClick()
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}c6:Arcueid").assertIsSelected()
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}c10:Arcueid").assertIsSelected()
        compose.onNodeWithText("영의 6").assertExists()
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}c6:Arcueid").performClick()
        compose.waitForIdle()
        assertEquals(setOf("c10|Arcueid", "s1|Arcueid"), profile.support.displayedAscensions.get())
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}c6:Arcueid").assertDoesNotExist()
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}c10:Arcueid").assertIsSelected()
    }

    @Test fun thePanelNamesThePaladinAndSwimsuitLooks() {
        val prefs = prefs()
        prefs.supportFilter(SupportFilterServer.KR).conditions.preferredServants.set(setOf("#800100"))
        prefs.supportFilter(
            SupportFilterServer.KR,
        ).conditions.displayedAscensions.set(setOf("c10|#800100", "c7|#800100", "c1|#800100"))
        panel(prefs)
        compose.onNodeWithText("#800100 (영의 1, 팔라딘, 한여름의 수영복 Ver.03)").assertExists()
    }

    @Test fun aStoredLegacyFinalShowsStageThreeOnAndTurningItOffRemovesBoth() {
        val prefs = prefs()
        val profile = prefs.addSupportFilterProfile("Farming", "p1")
        profile.support.preferredServants.set(setOf("Arcueid"))
        profile.support.displayedAscensions.set(setOf("s4|Arcueid", "s3|Arcueid", "s1|Arcueid"))
        profileScreen(prefs, profile)
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(DISPLAYED_ASCENSION_TAG))
        compose.onNodeWithTag(DISPLAYED_ASCENSION_TAG).performClick()
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}s3:Arcueid").assertIsSelected()
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}s2:Arcueid").assertIsNotSelected()
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}s3:Arcueid").performClick()
        compose.waitForIdle()
        assertEquals(setOf("s1|Arcueid"), profile.support.displayedAscensions.get())
    }

    @Test fun aLoneLegacyFinalIsStageThreeAndTurnsOnWithS3WhenClickedOffAndOn() {
        val prefs = prefs()
        val profile = prefs.addSupportFilterProfile("Farming", "p1")
        profile.support.preferredServants.set(setOf("Arcueid"))
        profile.support.displayedAscensions.set(setOf("s4|Arcueid"))
        profileScreen(prefs, profile)
        compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(DISPLAYED_ASCENSION_TAG))
        compose.onNodeWithTag(DISPLAYED_ASCENSION_TAG).performClick()
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}s3:Arcueid").assertIsSelected()
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}s3:Arcueid").performClick()
        compose.waitForIdle()
        assertEquals(emptySet(), profile.support.displayedAscensions.get())
        compose.onNodeWithTag("${DISPLAYED_ASCENSION_CHIP_TAG}s3:Arcueid").performClick()
        compose.waitForIdle()
        assertEquals(setOf("s3|Arcueid"), profile.support.displayedAscensions.get())
    }

    // #685, #708
    @Test fun theBattleConfigSupportScreenHasNoFilterElementsWithTheFeatureOn() {
        val prefs = prefs()
        prefs.forBattleConfig("t").support.preferredServants.set(setOf("Arcueid"))
        battleConfigScreen(prefs)
        compose.onNodeWithTag(DISPLAYED_ASCENSION_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SUPPORT_LIST_FILTER_HEADER_TAG).assertDoesNotExist()
        compose.onAllNodesWithText("필터 적용").assertCountEquals(0)
        compose.onAllNodesWithText("화면 판독만").assertCountEquals(0)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(autoFriendRequest))
        compose.onNodeWithText(autoFriendRequest).assertExists()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(npImages))
        compose.onNodeWithText(npImages).assertExists()
    }

    private val autoFriendRequest get() = context.getString(R.string.p_battle_config_support_auto_friend_request)
    private val friendsOnlyTitle get() = context.getString(R.string.p_battle_config_support_friends_only)
    private val npImages get() = context.getString(R.string.p_battle_config_support_pref_nps)
    private val grandServant get() = context.getString(R.string.p_battle_config_support_grand_servant)

    private fun profileScreen(
        prefs: PrefsCore,
        profile: io.github.fate_grand_automata.prefs.core.SupportFilterProfileCore,
        build: SupportFilterBuild? = SupportFilterBuild.Off,
        captureAvailable: Boolean = true,
    ) {
        val vm = SupportViewModel(StorageProvider(prefs, context))
        compose.setContent {
            FGATheme {
                SupportFilterProfile(
                    prefs,
                    profile,
                    vm,
                    filter = SupportListFilterUi(
                        R.string.support_list_filter_summary_profile,
                        build = { build },
                        extra = { io.github.fate_grand_automata.ui.more.ImportFromBattleConfig(prefs, profile) },
                        script = false,
                    ),
                    captureAvailable = captureAvailable,
                )
            }
        }
        compose.waitForIdle()
    }

    @Test fun aProfileHidesTheScriptOnlyItems() {
        val prefs = prefs()
        val profile = prefs.addSupportFilterProfile("Farming", "p1")
        profile.support.preferredServants.set(setOf("Arcueid"))
        profile.support.friendsOnly.set(true)
        profileScreen(prefs, profile)
        compose.onNodeWithText("Farming").assertExists()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(friendsOnlyTitle))
        compose.onNodeWithText(friendsOnlyTitle).assertExists()
        compose.onNodeWithText(autoFriendRequest).assertDoesNotExist()
        compose.onNodeWithText(npImages).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.p_battle_config_support_friend_names)).assertDoesNotExist()
    }

    @Test fun withoutAPreferredServantTheGrandSwitchAndCeItemsHaveNoLabelUnderThem() {
        val prefs = prefs()
        val profile = prefs.addSupportFilterProfile("Grand", "p4")
        profile.support.preferredCEs.set(setOf("Black Grail.png"))
        profileScreen(prefs, profile)
        val both = context.getString(R.string.p_battle_config_support_require_both_normal_and_reward_match)
        fun labelRightUnderBoth(label: String): Boolean {
            compose.onNode(hasScrollAction()).performScrollToNode(hasText(both))
            compose.waitForIdle()
            val item = compose.onNodeWithText(both).fetchSemanticsNode()
            val itemBottom = item.positionInRoot.y + item.size.height
            val reach = 40f * context.resources.displayMetrics.density
            return compose.onAllNodesWithText(label).fetchSemanticsNodes()
                .any { it.positionInRoot.y >= itemBottom && it.positionInRoot.y <= itemBottom + reach }
        }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(grandServant))
        compose.onNodeWithText(grandServant).assertExists()
        compose.runOnIdle { profile.support.grandServant.set(true) }
        compose.waitForIdle()
        assertFalse(labelRightUnderBoth("필터 적용"))
        assertFalse(labelRightUnderBoth("화면 판독만"))
        compose.runOnIdle { profile.support.preferredServants.set(setOf("Arcueid")) }
        compose.waitForIdle()
        assertFalse(labelRightUnderBoth("필터 적용"))
        assertFalse(labelRightUnderBoth("화면 판독만"))
    }

    @Test fun aProfileShowsTheGrandItemsTheFilterNowApplies() {
        val prefs = prefs()
        val profile = prefs.addSupportFilterProfile("Grand", "p3")
        profile.support.preferredServants.set(setOf("Arcueid"))
        profile.support.preferredCEs.set(setOf("Black Grail.png"))
        profileScreen(prefs, profile)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(grandServant))
        compose.onNodeWithText(grandServant).performClick()
        compose.waitForIdle()
        assertTrue(profile.support.grandServant.get())
        val grand16 = context.getString(R.string.p_grand_score_16_check)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(grand16))
        compose.onNodeWithText(grand16).performClick()
        compose.waitForIdle()
        assertTrue(profile.support.grandScore16Check.get())
        val both = context.getString(R.string.p_battle_config_support_require_both_normal_and_reward_match)
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(both))
        compose.onNodeWithText(
            context.getString(R.string.p_battle_config_support_bond_ce_effect_preference),
        ).assertExists()
        compose.onNodeWithText(both).performClick()
        compose.waitForIdle()
        assertTrue(profile.support.requireBothNormalAndRewardMatch.get())
        compose.onAllNodesWithText("화면 판독만").assertCountEquals(0)
    }

    @Test fun aProfileImportsABattleConfigsConditions() {
        val prefs = prefs()
        prefs.battleConfigList.set(setOf("src"))
        val source = prefs.forBattleConfig("src")
        source.name.set("Farming")
        source.support.preferredServants.set(setOf("Arcueid"))
        source.support.friendsOnly.set(true)
        source.support.displayedAscensions.set(setOf("s4|Arcueid"))
        val profile = prefs.addSupportFilterProfile("P", "p2")
        profileScreen(prefs, profile)
        compose.onNodeWithTag(IMPORT_FROM_BATTLE_CONFIG_TAG).performClick()
        compose.onNodeWithTag("${IMPORT_CONFIG_TAG}src").performClick()
        compose.waitForIdle()
        assertEquals(setOf("Arcueid"), profile.support.preferredServants.get())
        assertTrue(profile.support.friendsOnly.get())
        assertEquals(emptySet(), profile.support.displayedAscensions.get())
        assertEquals(emptySet(), prefs.supportFilter(SupportFilterServer.KR).conditions.preferredServants.get())
    }

    @Test fun thePanelShowsStageThreeOnceForS3AndLegacyS4() {
        val prefs = prefs()
        prefs.supportFilter(SupportFilterServer.KR).conditions.preferredServants.set(setOf("Arcueid"))
        prefs.supportFilter(
            SupportFilterServer.KR,
        ).conditions.displayedAscensions.set(setOf("s3|Arcueid", "s4|Arcueid"))
        panel(prefs)
        val arcueid = io.github.fate_grand_automata.util.SupportNameResources.getLocalizedServantName(
            context,
            "Arcueid",
        )
        compose.onNodeWithText("$arcueid (3단계)").assertExists()
    }

    private fun panel(prefs: PrefsCore, selected: String? = null, build: SupportFilterBuild? = SupportFilterBuild.Off) {
        if (selected != null) prefs.battleConfigList.set(prefs.battleConfigList.get() + selected)
        compose.setContent {
            FGATheme {
                Surface(Modifier.fillMaxSize()) {
                    SupportFilterLauncherPanel(prefs, selected, SupportFilterServer.KR, build = { build })
                }
            }
        }
        compose.waitForIdle()
    }

    @Test fun thePanelShowsEveryActiveConditionInFull() {
        val prefs = prefs()
        val active = prefs.supportFilter(SupportFilterServer.KR).conditions
        active.preferredServants.set(setOf("Arcueid", "No.2 Somebody"))
        active.displayedAscensions.set(setOf("s4|Arcueid", "s1|Arcueid", "c2|Arcueid"))
        active.preferredCEs.set(setOf("Black Grail.png"))
        active.mlb.set(true)
        active.maxAscended.set(true)
        active.skill1Max.set(true)
        active.appendSkillCheck.set(true)
        active.appendSkillsMax[1].set(true)
        active.minimumNpLevel.set(3)
        active.npLevelCheck.set(true)
        active.score62Check.set(true)
        active.friendsOnly.set(true)
        prefs.supportFilter(SupportFilterServer.KR).source.set(SupportFilterSource.Profile)
        prefs.supportFilter(SupportFilterServer.KR).sourceName.set("주회용")
        panel(prefs)
        val arcueid = io.github.fate_grand_automata.util.SupportNameResources.getLocalizedServantName(
            context,
            "Arcueid",
        )
        val grail = io.github.fate_grand_automata.util.SupportNameResources.getLocalizedCEName(context, "Black Grail")
        compose.onNodeWithText("서번트").assertExists()
        compose.onNodeWithText("$arcueid (1단계, 3단계, 영의 2)").assertExists()
        compose.onNodeWithText("No.2 Somebody").assertExists()
        compose.onNodeWithText("예장").assertExists()
        compose.onNodeWithText(grail).assertExists()
        compose.onNodeWithText("풀돌").assertExists()
        val details = listOf(
            "최종재림", "스킬", "10 / × / ×", "어펜드", "× / 10 / × / × / ×",
            "보구", "3+", "클래스 스코어", "+62", "친구만",
        )
        for (line in details) {
            compose.onNodeWithText(line).assertExists()
        }
        compose.onNodeWithText("조건 출처: 프로필 주회용").assertExists()
        compose.onNodeWithText("가져오기").assertExists()
    }

    @Test fun thePanelListsTheGrandConditionsOnTheBuildersTerms() {
        val prefs = prefs()
        val active = prefs.supportFilter(SupportFilterServer.KR).conditions
        active.preferredServants.set(setOf("Arcueid"))
        active.preferredCEs.set(setOf("Black Grail.png"))
        active.grandServant.set(true)
        active.grandScore16Check.set(true)
        active.bondCEEffect.set(io.github.fate_grand_automata.scripts.enums.BondCEEffectEnum.NP)
        active.requireBothNormalAndRewardMatch.set(true)
        panel(prefs)
        val lines = listOf("관위 서번트", "그랜드 스코어", "+16", "인연예장", "NP 충전", "일반·보상 예장 모두 일치")
        for (line in lines) compose.onNodeWithText(line).assertExists()
        compose.runOnIdle { active.preferredServants.set(emptySet()) }
        compose.waitForIdle()
        for (line in lines) compose.onNodeWithText(line).assertExists()
        compose.runOnIdle { active.grandServant.set(false) }
        compose.waitForIdle()
        compose.onNodeWithText("그랜드 스코어").assertDoesNotExist()
        compose.onNodeWithText("+16").assertDoesNotExist()
        compose.runOnIdle { active.grandServant.set(true) }
        compose.waitForIdle()
        compose.runOnIdle { active.preferredCEs.set(emptySet()) }
        compose.waitForIdle()
        compose.onNodeWithText("관위 서번트").assertExists()
        compose.onNodeWithText("인연예장").assertDoesNotExist()
        compose.onNodeWithText("NP 충전").assertDoesNotExist()
        compose.onNodeWithText("일반·보상 예장 모두 일치").assertDoesNotExist()
    }

    @Test fun takingFromTheSelectedConfigCopiesTheGrandConditions() {
        val prefs = prefs()
        val source = prefs.forBattleConfig("src").support
        source.preferredServants.set(setOf("Arcueid"))
        source.preferredCEs.set(setOf("Black Grail.png"))
        source.grandServant.set(true)
        source.grandScore16Check.set(true)
        source.bondCEEffect.set(io.github.fate_grand_automata.scripts.enums.BondCEEffectEnum.Default)
        source.requireBothNormalAndRewardMatch.set(true)
        panel(prefs, selected = "src")
        compose.onNodeWithTag(SUPPORT_FILTER_TAKE_CONFIG_TAG).performClick()
        compose.waitForIdle()
        val active = prefs.supportFilter(SupportFilterServer.KR).conditions
        assertTrue(active.grandServant.get())
        assertTrue(active.grandScore16Check.get())
        assertEquals(io.github.fate_grand_automata.scripts.enums.BondCEEffectEnum.Default, active.bondCEEffect.get())
        assertTrue(active.requireBothNormalAndRewardMatch.get())
    }

    @Test fun thePanelsCheckboxSwitchesTheFilterAndOffClearsTheLastResult() {
        val prefs = prefs()
        result.record(result.revision, SupportListLastResult.Result.Filtered(SupportListCounts(20, 12, 498, 15)))
        prefs.supportFilter(SupportFilterServer.KR).enabled.set(true)
        panel(prefs)
        compose.onNodeWithText(lastText).assertExists()
        compose.onNodeWithTag(SUPPORT_FILTER_TOGGLE_TAG, useUnmergedTree = true).assertIsOn().performClick()
        compose.waitForIdle()
        assertFalse(prefs.supportFilter(SupportFilterServer.KR).enabled.get())
        assertNull(result.last.value)
        compose.onNodeWithTag(SUPPORT_FILTER_TOGGLE_TAG, useUnmergedTree = true).assertIsOff().performClick()
        compose.waitForIdle()
        assertTrue(prefs.supportFilter(SupportFilterServer.KR).enabled.get())
    }

    @Test fun tappingTheLabelTogglesTheFilter() {
        val prefs = prefs()
        panel(prefs)
        compose.onNodeWithText("서포트 목록 필터 · KR", useUnmergedTree = true).performClick()
        compose.waitForIdle()
        assertTrue(prefs.supportFilter(SupportFilterServer.KR).enabled.get())
    }

    @Test fun thePanelHasNoHintAndTheLabelSitsAboveTheTwoButtons() {
        val prefs = prefs()
        result.record(result.revision, SupportListLastResult.Result.Filtered(SupportListCounts(20, 12, 498, 15)))
        panel(prefs, selected = "src")
        compose.onNodeWithText("서포트 목록은 없을 때만", substring = true).assertDoesNotExist()
        val result = compose.onNodeWithText(lastText).getUnclippedBoundsInRoot()
        val label = compose.onNodeWithText("가져오기").getUnclippedBoundsInRoot()
        val script = compose.onNodeWithTag(SUPPORT_FILTER_TAKE_CONFIG_TAG).getUnclippedBoundsInRoot()
        assertTrue(result.bottom <= label.top && label.bottom <= script.top, "$result $label $script")
    }

    @Test fun theButtonsKeepTheirFullActionForAccessibility() {
        val prefs = prefs()
        panel(prefs, selected = "src")
        compose.onNodeWithTag(SUPPORT_FILTER_TAKE_CONFIG_TAG)
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ContentDescription,
                    listOf(context.getString(R.string.support_filter_take_config)),
                ),
            )
        compose.onNodeWithTag(SUPPORT_FILTER_LOAD_PROFILE_TAG)
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ContentDescription,
                    listOf(context.getString(R.string.support_filter_load_profile)),
                ),
            )
    }

    @Test fun theStopReasonShowsInsteadOfFilteringOnlyWhileTheToggleIsOn() {
        val prefs = prefs()
        prefs.supportFilter(SupportFilterServer.KR).conditions.preferredServants.set(setOf("Arcueid"))
        panel(prefs, build = SupportFilterBuild.UnknownClass(listOf("Arcueid")))
        compose.onNodeWithTag(SUPPORT_FILTER_REASON_TAG).assertDoesNotExist()
        prefs.supportFilter(SupportFilterServer.KR).enabled.set(true)
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.support_list_filter_unknown_class, "Arcueid")).assertExists()
    }

    @Test fun takingFromTheSelectedConfigCopiesItsConditionsWhateverItsMode() {
        val prefs = prefs()
        val source = prefs.forBattleConfig("src")
        source.name.set("일일 주회")
        source.support.preferredServants.set(setOf("Arcueid"))
        source.support.selectionMode.set(io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum.First)
        panel(prefs, selected = "src")
        compose.onNodeWithTag(SUPPORT_FILTER_TAKE_CONFIG_TAG).assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(setOf("Arcueid"), prefs.supportFilter(SupportFilterServer.KR).conditions.preferredServants.get())
        assertEquals(SupportFilterSource.Config, prefs.supportFilter(SupportFilterServer.KR).source.get())
        compose.onNodeWithText("조건 출처: 전투 설정 일일 주회").assertExists()
        source.support.preferredServants.set(setOf("Other"))
        assertEquals(setOf("Arcueid"), prefs.supportFilter(SupportFilterServer.KR).conditions.preferredServants.get())
    }

    @Test fun takingFromAConfigLeavesItsDisplayedAscensionsBehind() {
        val prefs = prefs()
        val source = prefs.forBattleConfig("src")
        source.name.set("Daily")
        source.support.preferredServants.set(setOf("Arcueid"))
        source.support.displayedAscensions.set(setOf("s4|Arcueid"))
        prefs.supportFilter(SupportFilterServer.KR).conditions.displayedAscensions.set(setOf("c1|Other"))
        panel(prefs, selected = "src")
        compose.onNodeWithTag(SUPPORT_FILTER_TAKE_CONFIG_TAG).performClick()
        compose.waitForIdle()
        assertEquals(setOf("Arcueid"), prefs.supportFilter(SupportFilterServer.KR).conditions.preferredServants.get())
        assertEquals(emptySet(), prefs.supportFilter(SupportFilterServer.KR).conditions.displayedAscensions.get())
        assertEquals(setOf("s4|Arcueid"), source.support.displayedAscensions.get())
    }

    @Test fun aProfileKeepsItsDisplayedAscensionsWhenLoaded() {
        val prefs = prefs()
        val profile = prefs.addSupportFilterProfile("P", "p9")
        profile.support.preferredServants.set(setOf("Arcueid"))
        profile.support.displayedAscensions.set(setOf("s4|Arcueid"))
        panel(prefs)
        compose.onNodeWithTag(SUPPORT_FILTER_LOAD_PROFILE_TAG).performClick()
        compose.onNodeWithTag("${SUPPORT_FILTER_PROFILE_ITEM_TAG}p9").performClick()
        compose.waitForIdle()
        assertEquals(
            setOf("s4|Arcueid"),
            prefs.supportFilter(SupportFilterServer.KR).conditions.displayedAscensions.get(),
        )
    }

    @Test fun withoutASelectedConfigOrAProfileTheButtonsAreOff() {
        val prefs = prefs()
        panel(prefs)
        compose.onNodeWithTag(SUPPORT_FILTER_TAKE_CONFIG_TAG).assertIsNotEnabled()
        compose.onNodeWithTag(SUPPORT_FILTER_LOAD_PROFILE_TAG).assertIsNotEnabled()
        compose.onNodeWithText("조건 출처: 아직 없음").assertExists()
    }

    @Test fun loadingAProfileCopiesItsConditions() {
        val prefs = prefs()
        val profile = prefs.addSupportFilterProfile("고난도", "p3")
        profile.support.friendsOnly.set(true)
        panel(prefs)
        compose.onNodeWithTag(SUPPORT_FILTER_LOAD_PROFILE_TAG).assertIsEnabled().performClick()
        compose.onNodeWithTag("${SUPPORT_FILTER_PROFILE_ITEM_TAG}p3").performClick()
        compose.waitForIdle()
        assertTrue(prefs.supportFilter(SupportFilterServer.KR).conditions.friendsOnly.get())
        assertEquals("고난도", prefs.supportFilter(SupportFilterServer.KR).sourceName.get())
        compose.onNodeWithText("조건 출처: 프로필 고난도").assertExists()
    }

    @Test fun aProfileNameIsTrimmedAndCannotBeBlank() {
        assertNull(io.github.fate_grand_automata.ui.more.profileName(""))
        assertNull(io.github.fate_grand_automata.ui.more.profileName("  \t "))
        assertEquals("새 프로필", io.github.fate_grand_automata.ui.more.profileName("  새 프로필 "))
    }

    private fun fakeNameDialog(name: String): io.github.fate_grand_automata.ui.more.ProfileNameDialogContent = {
            title,
            _,
            _,
            onConfirm,
        ->
        androidx.compose.material3.TextButton(
            onClick = { onConfirm(io.github.fate_grand_automata.ui.more.profileName(name)!!) },
            modifier = androidx.compose.ui.Modifier.testTag("fake-name:$title"),
        ) { androidx.compose.material3.Text("ok") }
    }

    @Test fun addingAProfileOpensItsEditorAndRenamingUpdatesTheListButNotTheSourceLine() {
        val prefs = prefs()
        var edited: String? = null
        var typed by androidx.compose.runtime.mutableStateOf(" 주회용 ")
        compose.setContent {
            FGATheme {
                SupportListFilterScreen(prefs, editProfile = {
                    edited = it
                }, nameDialog = { a, b, c, d -> fakeNameDialog(typed)(a, b, c, d) })
            }
        }
        val add = context.getString(R.string.support_filter_profile_add)
        val rename = context.getString(R.string.support_filter_profile_rename)

        compose.onNodeWithTag(SUPPORT_FILTER_ADD_PROFILE_TAG).performClick()
        compose.onNodeWithTag("fake-name:$add").performClick()
        compose.waitForIdle()
        val id = prefs.supportFilterProfiles.get().single()
        assertEquals(id, edited)
        assertEquals("주회용", prefs.forSupportFilterProfile(id).name.get())

        compose.onNodeWithTag("$SUPPORT_FILTER_USE_PROFILE_TAG$id").performClick()
        compose.onNodeWithTag("supportListFilter:apply:KR").performClick()
        compose.waitForIdle()
        assertEquals("주회용", prefs.supportFilter(SupportFilterServer.KR).sourceName.get())

        typed = "고난도"
        compose.onNodeWithTag("$SUPPORT_FILTER_PROFILE_MENU_TAG$id").performClick()
        compose.onNodeWithTag(SUPPORT_FILTER_RENAME_TAG).performClick()
        compose.onNodeWithTag("fake-name:$rename").performClick()
        compose.waitForIdle()
        assertEquals("고난도", prefs.forSupportFilterProfile(id).name.get())
        compose.onNodeWithText("고난도").assertExists()
        compose.onNodeWithText("주회용").assertDoesNotExist()
        assertEquals("주회용", prefs.supportFilter(SupportFilterServer.KR).sourceName.get())
    }

    @Test fun theMoreScreenHasNoFeatureSwitchAndManagesProfiles() {
        val prefs = prefs()
        val id = prefs.addSupportFilterProfile("새 프로필", "m1").id
        prefs.forSupportFilterProfile(id).support.friendsOnly.set(true)
        var edited: String? = null
        compose.setContent { FGATheme { SupportListFilterScreen(prefs, editProfile = { edited = it }) } }
        compose.waitForIdle()
        compose.onNodeWithText("이 기능 사용").assertDoesNotExist()
        compose.onAllNodes(androidx.compose.ui.test.isToggleable()).assertCountEquals(0)
        compose.onNodeWithTag(SUPPORT_FILTER_ADD_PROFILE_TAG).assertExists()

        compose.onNodeWithText("새 프로필").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(40f, height / 2f))
        }
        compose.waitForIdle()
        assertEquals(id, edited)

        compose.onNodeWithTag("$SUPPORT_FILTER_USE_PROFILE_TAG$id").performClick()
        compose.onNodeWithTag("supportListFilter:apply:KR").performClick()
        compose.waitForIdle()
        assertTrue(prefs.supportFilter(SupportFilterServer.KR).conditions.friendsOnly.get())
        assertEquals(SupportFilterSource.Profile, prefs.supportFilter(SupportFilterServer.KR).source.get())
        assertEquals("새 프로필", prefs.supportFilter(SupportFilterServer.KR).sourceName.get())

        prefs.forSupportFilterProfile(id).name.set("이름 바꿈")
        compose.waitForIdle()
        compose.onNodeWithText("이름 바꿈").assertExists()

        compose.onNodeWithTag("$SUPPORT_FILTER_PROFILE_MENU_TAG$id").performClick()
        compose.onNodeWithTag(SUPPORT_FILTER_RENAME_TAG).assertExists()
        compose.onNodeWithTag(SUPPORT_FILTER_DELETE_TAG).performClick()
        compose.onNodeWithTag(SUPPORT_FILTER_DELETE_CONFIRM_TAG).performClick()
        compose.waitForIdle()
        assertEquals(emptySet(), prefs.supportFilterProfiles.get())
        compose.onNodeWithText(context.getString(R.string.support_filter_profiles_none)).assertExists()
        assertTrue(prefs.supportFilter(SupportFilterServer.KR).conditions.friendsOnly.get())
    }

    private fun launcher(
        fixture: CaptureLauncherFixture,
        mode: ScriptModeEnum = ScriptModeEnum.Battle,
        initial: LauncherPanel = LauncherPanel.None,
        captureOn: Boolean = true,
    ) {
        context.getSharedPreferences(PrefsCore.MANUAL_SUPPORT_FILTER_FILE, Context.MODE_PRIVATE).edit().clear().commit()
        fixture.core.captureTrackerEnabled.set(captureOn)
        compose.setContent {
            FGATheme { ScriptLauncher(mode, {}, fixture.prefs, fixture.core, initialPanel = initial) }
        }
        compose.waitForIdle()
    }

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun withCaptureOffTheLauncherHasNoChipAndNoPanel() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        launcher(fixture, initial = LauncherPanel.SupportFilter, captureOn = false)
        compose.onNodeWithTag(SUPPORT_FILTER_CHIP_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun theWeeklyButtonStaysInShizukuModeAndWithoutIt() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        fixture.core.weeklyRouteFeatureEnabled.set(true)
        fixture.core.useShizuku.set(true)
        launcher(fixture)
        compose.onAllNodesWithText(context.getString(R.string.weekly_route_title)).assertCountEquals(1)
        fixture.core.useShizuku.set(false)
        compose.waitForIdle()
        compose.onAllNodesWithText(context.getString(R.string.weekly_route_title)).assertCountEquals(1)
    }

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun theChipOpensTheFilterAndClosesTheWeeklyPanel() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        launcher(fixture)
        compose.onNodeWithText("서포트 필터 · 꺼짐").assertExists()
        compose.onNodeWithTag(SUPPORT_FILTER_CHIP_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertExists()
        compose.onNodeWithTag(SUPPORT_FILTER_TAKE_CONFIG_TAG).assertIsEnabled()
        compose.onNodeWithText(context.getString(R.string.weekly_route_title)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SUPPORT_FILTER_CHIP_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertExists()
        compose.onNodeWithTag(SUPPORT_FILTER_CHIP_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertDoesNotExist()
        assertFalse(fixture.core.supportFilterPanelOpen.get())
    }

    private fun assertPanelAsWideAsTheConfigList() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        launcher(fixture, initial = LauncherPanel.SupportFilter)
        val list = compose.onNodeWithTag(
            io.github.fate_grand_automata.ui.launcher.LAUNCHER_CONFIG_LIST_TAG,
        ).getUnclippedBoundsInRoot()
        val panel = compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).getUnclippedBoundsInRoot()
        assertEquals(list.width.value, panel.width.value, 1f / 1.5f + 0.01f)
        val script = compose.onNodeWithTag(SUPPORT_FILTER_TAKE_CONFIG_TAG).getUnclippedBoundsInRoot()
        val profile = compose.onNodeWithTag(SUPPORT_FILTER_LOAD_PROFILE_TAG).getUnclippedBoundsInRoot()
        assertTrue(script.left >= panel.left && profile.right <= panel.right, "$script $profile in $panel")
        assertTrue(script.right <= profile.left, "$script is left of $profile")
        assertEquals(script.top.value, profile.top.value, 0.5f)
        val labels = if (context.resources.configuration.locales[0].language ==
            "ja"
        ) {
            listOf("スクリプト", "プロファイル")
        } else {
            listOf("스크립트", "프로필")
        }
        for ((tag, label) in listOf(
            SUPPORT_FILTER_TAKE_CONFIG_TAG to labels[0],
            SUPPORT_FILTER_LOAD_PROFILE_TAG to labels[1],
        )) {
            val text = compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
            text.assertExists()
            val layouts = mutableListOf<TextLayoutResult>()
            text.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val layout = layouts.single()
            assertEquals(1, layout.lineCount, "$label is on one line")
            assertFalse(layout.isLineEllipsized(0), "$label is not ellipsized")
            assertTrue(
                layout.getLineRight(0) <= layout.size.width,
                "$label fits its box ${layout.getLineRight(0)} ${layout.size.width}",
            )
        }
    }

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun theFilterPanelIsAsWideAsTheConfigListAt840() = assertPanelAsWideAsTheConfigList()

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun theLimitsHideOnlyNextToTheWeeklyPanel() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        launcher(fixture, initial = LauncherPanel.Weekly)
        val settings = compose.onNodeWithTag(io.github.fate_grand_automata.ui.launcher.LAUNCHER_SETTINGS_LIST_TAG)
        repeat(5) { settings.performTouchInput { swipeUp() } }
        compose.waitForIdle()
        compose.onNodeWithTag(io.github.fate_grand_automata.ui.launcher.LAUNCHER_RESET_ALL_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SUPPORT_FILTER_CHIP_TAG).performClick()
        compose.waitForIdle()
        settings.performScrollToNode(hasTestTag(io.github.fate_grand_automata.ui.launcher.LAUNCHER_RESET_ALL_TAG))
        compose.onNodeWithTag(io.github.fate_grand_automata.ui.launcher.LAUNCHER_RESET_ALL_TAG).assertExists()
    }

    // #719
    private fun assertImportButtonsAreAsHighAsResetAll() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        launcher(fixture, initial = LauncherPanel.SupportFilter)
        val settings = compose.onNodeWithTag(io.github.fate_grand_automata.ui.launcher.LAUNCHER_SETTINGS_LIST_TAG)
        settings.performScrollToNode(hasTestTag(io.github.fate_grand_automata.ui.launcher.LAUNCHER_RESET_ALL_TAG))
        compose.waitForIdle()
        val reset = compose.onNodeWithTag(
            io.github.fate_grand_automata.ui.launcher.LAUNCHER_RESET_ALL_TAG,
        ).getUnclippedBoundsInRoot()
        val script = compose.onNodeWithTag(SUPPORT_FILTER_TAKE_CONFIG_TAG).getUnclippedBoundsInRoot()
        val profile = compose.onNodeWithTag(SUPPORT_FILTER_LOAD_PROFILE_TAG).getUnclippedBoundsInRoot()
        assertEquals(reset.height, script.height, "reset $reset script $script")
        assertEquals(reset.height, profile.height, "reset $reset profile $profile")
        val panelWidth = compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).getUnclippedBoundsInRoot().width
        assertTrue(script.width < panelWidth / 2 && profile.width < panelWidth / 2, "$script $profile $panelWidth")
    }

    @Test
    @Config(qualifiers = "ko-w840dp-h900dp-hdpi")
    fun theImportButtonsAreAsHighAsResetAll() = assertImportButtonsAreAsHighAsResetAll()

    @Test
    @Config(qualifiers = "ja-w1280dp-h720dp-hdpi")
    fun theFilterPanelIsAsWideAsTheConfigListAt1280() = assertPanelAsWideAsTheConfigList()

    // #719
    private fun assertNoFilterInLauncher(mode: ScriptModeEnum) {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        fixture.core.supportFilter(SupportFilterServer.KR).enabled.set(true)
        fixture.core.supportFilterPanelOpen.set(true)
        fixture.core.captureTrackerEnabled.set(true)
        context.getSharedPreferences(PrefsCore.MANUAL_SUPPORT_FILTER_FILE, Context.MODE_PRIVATE).edit().clear().commit()
        val asked = mutableListOf<Float>()
        compose.setContent {
            FGATheme {
                ScriptLauncher(mode, {}, fixture.prefs, fixture.core, onSidePanelExpanded = {
                    asked +=
                        it
                })
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(SUPPORT_FILTER_CHIP_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertDoesNotExist()
        compose.onNodeWithText("서포트 필터 · 켜짐").assertDoesNotExist()
        assertEquals(emptyList(), asked)
        assertTrue(fixture.core.supportFilterPanelOpen.get())
    }

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun theFpLauncherHasNoFilterChipNorPanel() = assertNoFilterInLauncher(ScriptModeEnum.FP)

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun theLotteryLauncherHasNoFilterChipNorPanel() = assertNoFilterInLauncher(ScriptModeEnum.Lottery)

    // #728
    private fun assertConfigListLauncherOffersAndRestoresTheFilter(mode: ScriptModeEnum) {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        fixture.core.supportFilterPanelOpen.set(true)
        fixture.core.captureTrackerEnabled.set(true)
        context.getSharedPreferences(PrefsCore.MANUAL_SUPPORT_FILTER_FILE, Context.MODE_PRIVATE).edit().clear().commit()
        val asked = mutableListOf<Float>()
        compose.setContent {
            FGATheme {
                ScriptLauncher(mode, {}, fixture.prefs, fixture.core, onSidePanelExpanded = {
                    asked +=
                        it
                })
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(SUPPORT_FILTER_CHIP_TAG).assertExists()
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertExists()
        assertEquals(listOf(LauncherPanel.SupportFilter.widen), asked)
        val list = compose.onNodeWithTag(
            io.github.fate_grand_automata.ui.launcher.LAUNCHER_CONFIG_LIST_TAG,
        ).getUnclippedBoundsInRoot()
        val panel = compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).getUnclippedBoundsInRoot()
        assertEquals(list.width.value, panel.width.value, 1f / 1.5f + 0.01f)
        compose.onNodeWithTag(SUPPORT_FILTER_CHIP_TAG).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertDoesNotExist()
        assertFalse(fixture.core.supportFilterPanelOpen.get())
    }

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun theBattleLauncherStillRestoresTheStoredPanelAndWidens() =
        assertConfigListLauncherOffersAndRestoresTheFilter(ScriptModeEnum.Battle)

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun theImageMakerModeLauncherOffersTheFilter() =
        assertConfigListLauncherOffersAndRestoresTheFilter(ScriptModeEnum.SupportImageMaker)

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun theWeeklyRouteModeLauncherOffersTheFilter() =
        assertConfigListLauncherOffersAndRestoresTheFilter(ScriptModeEnum.WeeklyRoute)

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun theTakeFromConfigButtonIsUsableInTheImageMakerModeLauncher() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        launcher(fixture, ScriptModeEnum.SupportImageMaker, LauncherPanel.SupportFilter)
        compose.onNodeWithTag(SUPPORT_FILTER_TAKE_CONFIG_TAG).assertIsEnabled()
    }

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun theOpenStateIsRememberedAcrossTwoLaunchers() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        fixture.core.captureTrackerEnabled.set(true)
        var show by androidx.compose.runtime.mutableStateOf(true)
        compose.setContent {
            FGATheme { if (show) ScriptLauncher(ScriptModeEnum.Battle, {}, fixture.prefs, fixture.core) }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SUPPORT_FILTER_CHIP_TAG).performClick()
        compose.waitForIdle()
        show = false
        compose.waitForIdle()
        show = true
        compose.waitForIdle()
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertExists()
        compose.onNodeWithTag(SUPPORT_FILTER_CHIP_TAG).performClick()
        compose.waitForIdle()
        show = false
        compose.waitForIdle()
        show = true
        compose.waitForIdle()
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun theWeeklyPanelClosingTheFilterPanelIsRemembered() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        fixture.core.supportFilterPanelOpen.set(true)
        launcher(fixture)
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertExists()
        compose.onNodeWithText(context.getString(R.string.weekly_route_title)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertDoesNotExist()
        assertFalse(fixture.core.supportFilterPanelOpen.get())
    }

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun aRememberedOpenPanelIsIgnoredWithCaptureOff() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        fixture.core.supportFilterPanelOpen.set(true)
        launcher(fixture, captureOn = false)
        compose.onNodeWithTag(SUPPORT_FILTER_PANEL_TAG).assertDoesNotExist()
        compose.onNodeWithTag(SUPPORT_FILTER_CHIP_TAG).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun aRestoredOpenPanelAsksTheWindowToWiden() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        fixture.core.supportFilterPanelOpen.set(true)
        fixture.core.captureTrackerEnabled.set(true)
        val asked = mutableListOf<Float>()
        compose.setContent {
            FGATheme {
                ScriptLauncher(ScriptModeEnum.Battle, {}, fixture.prefs, fixture.core, onSidePanelExpanded = {
                    asked +=
                        it
                })
            }
        }
        compose.waitForIdle()
        assertEquals(listOf(LauncherPanel.SupportFilter.widen), asked)
    }

    @Test
    @Config(qualifiers = "ko-w840dp-h480dp-hdpi")
    fun theTwoPanelButtonsShowTheOpenPanelTheSameWay() {
        val fixture = CaptureLauncherFixture(context, GameServer.Kr)
        launcher(fixture)
        val weekly = compose.onNode(
            hasText(context.getString(R.string.weekly_route_title)) and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected),
        )
        val filter = compose.onNodeWithTag(SUPPORT_FILTER_CHIP_TAG)
        val selected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)
        val notSelected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, false)
        weekly.assert(notSelected)
        filter.assert(notSelected)
        filter.performClick()
        compose.waitForIdle()
        filter.assert(selected)
        weekly.assert(notSelected)
        weekly.performClick()
        compose.waitForIdle()
        weekly.assert(selected)
        filter.assert(notSelected)
        assertEquals(
            weekly.getUnclippedBoundsInRoot().height.value,
            filter.getUnclippedBoundsInRoot().height.value,
            0.5f,
        )
    }
}
