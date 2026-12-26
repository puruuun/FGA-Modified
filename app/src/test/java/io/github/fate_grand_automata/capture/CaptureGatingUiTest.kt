package io.github.fate_grand_automata.capture

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.account.DashboardUiFixture
import io.github.fate_grand_automata.ui.main.ControlMode
import io.github.fate_grand_automata.ui.main.ControlStatus
import io.github.fate_grand_automata.ui.main.MainScreenContent
import io.github.fate_grand_automata.ui.more.TOOLS_LIST_TAG
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "en-w840dp-h800dp-hdpi")
class CaptureGatingUiTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    @Before fun installParser() {
        KotlinParserFixture.install()
    }
    private val fixture by lazy { DashboardUiFixture() }
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @After fun cleanTracker() {
        CaptureTracker.delete()
        KotlinParserFixture.restore()
    }

    private fun more(on: Boolean) = compose.setContent {
        FGATheme {
            CompositionLocalProvider(LocalNavigateBack provides {}) { fixture.Icons { fixture.More(captureOn = on) } }
        }
    }
    private fun tools(on: Boolean) = compose.setContent {
        FGATheme {
            CompositionLocalProvider(LocalNavigateBack provides {}) { fixture.Icons { fixture.Tools(captureOn = on) } }
        }
    }
    private fun title(res: Int) = context.getString(res)
    private fun tab(res: Int) = compose.onNodeWithText(title(res)).performClick()

    private fun assertTools(shown: Boolean) {
        listOf(R.string.tools_chaldea_export, R.string.friends_title, R.string.support_list_filter).forEach {
            val node = compose.onNode(hasText(title(it)) and hasAnyAncestor(hasTestTag(TOOLS_LIST_TAG)))
            if (shown) node.assertExists() else node.assertDoesNotExist()
        }
        compose.onNode(
            hasText(title(R.string.capture_title)) and hasAnyAncestor(hasTestTag(TOOLS_LIST_TAG)),
        ).assertExists()
    }

    private fun assertStorage(shown: Boolean) {
        tab(R.string.p_storage)
        val icons = compose.onNode(hasText(title(R.string.icon_prefetch_title)))
        if (shown) icons.assertExists() else icons.assertDoesNotExist()
        compose.onNodeWithText(title(R.string.support_menu_extract_default_support_images)).assertExists()
    }

    @Test fun switchOffHidesLogFeaturesButKeepsTheSettingsEntry() {
        tools(false)
        assertTools(false)
    }

    @Test fun switchOffHidesIconDownloadInStorage() {
        more(false)
        assertStorage(false)
    }

    @Test fun switchOnShowsThem() {
        tools(true)
        assertTools(true)
    }

    @Test fun switchOnShowsIconDownloadInStorage() {
        more(true)
        assertStorage(true)
    }

    @Test
    @Config(sdk = [28])
    fun android9HidesLogCollectionFriendsAndExportInToolsEvenWithSwitchOn() {
        tools(true)
        compose.onNodeWithText(title(R.string.friends_title)).assertDoesNotExist()
        compose.onNodeWithText(title(R.string.tools_chaldea_export)).assertDoesNotExist()
        compose.onNodeWithText(title(R.string.capture_title)).assertDoesNotExist()
        compose.onNodeWithText(title(R.string.support_list_filter)).assertDoesNotExist()
    }

    @Test
    @Config(sdk = [28])
    fun android9HidesIconDownloadEvenWithSwitchOn() {
        more(true)
        tab(R.string.p_storage)
        compose.onNodeWithText(title(R.string.icon_prefetch_title)).assertDoesNotExist()
    }

    @Test fun togglingTheSwitchUpdatesTheScreenWithoutLeavingIt() {
        tools(false)
        compose.onNodeWithText(title(R.string.friends_title)).assertDoesNotExist()
        compose.runOnIdle { fixture.prefs.captureTrackerEnabled.set(true) }
        compose.onNodeWithText(title(R.string.friends_title)).assertExists()
        compose.runOnIdle { fixture.prefs.captureTrackerEnabled.set(false) }
        compose.onNodeWithText(title(R.string.friends_title)).assertDoesNotExist()
    }

    @Test fun mainScreenAccountCardsFollowTheSwitchWithoutLeaving() {
        val store = context.getSharedPreferences("gating-main", Context.MODE_PRIVATE).also {
            it.edit().clear().commit()
        }
        val prefs = PrefsCore(PrefMaker(store), context)
        CaptureTracker.init(context)
        CaptureTracker.onGameResponse(
            "https://yfgo-game.netmarble.com/login/top",
            """{"response":[{"nid":"login","resCode":"00"}],
            "cache":{"replaced":{"userGame":[{"userId":7001,"name":"Fictional","actMax":100}]}}}""".toByteArray(),
            null,
        )
        assertTrue(CaptureTracker.accounts.value.isNotEmpty())
        compose.setContent {
            FGATheme {
                val capture = rememberCaptureMain(prefs) {}
                MainScreenContent(
                    navigate = {},
                    overlayServiceStarted = false,
                    toggleOverlayService = {},
                    status = ControlStatus(ControlMode.Accessibility, true),
                    onStatusClick = {},
                    capture = capture.state,
                )
            }
        }
        compose.onAllNodesWithText("KR").assertCountEquals(0)
        compose.runOnIdle { prefs.captureTrackerEnabled.set(true) }
        compose.onAllNodesWithText("KR").assertCountEquals(1)
        compose.runOnIdle { prefs.captureTrackerEnabled.set(false) }
        compose.onAllNodesWithText("KR").assertCountEquals(0)
    }

    @Test
    @Config(sdk = [28])
    fun mainScreenAccountCardsStayHiddenOnAndroid9() {
        val store = context.getSharedPreferences("gating-main", Context.MODE_PRIVATE).also {
            it.edit().clear().commit()
        }
        val prefs = PrefsCore(PrefMaker(store), context).apply { captureTrackerEnabled.set(true) }
        CaptureTracker.init(context)
        CaptureTracker.onGameResponse(
            "https://yfgo-game.netmarble.com/login/top",
            """{"response":[{"nid":"login","resCode":"00"}],
            "cache":{"replaced":{"userGame":[{"userId":7001,"name":"Fictional","actMax":100}]}}}""".toByteArray(),
            null,
        )
        compose.setContent {
            FGATheme {
                val capture = rememberCaptureMain(prefs) {}
                MainScreenContent(
                    navigate = {},
                    overlayServiceStarted = false,
                    toggleOverlayService = {},
                    status = ControlStatus(ControlMode.Accessibility, true),
                    onStatusClick = {},
                    capture = capture.state,
                )
            }
        }
        compose.onAllNodesWithText("KR").assertCountEquals(0)
    }
}
