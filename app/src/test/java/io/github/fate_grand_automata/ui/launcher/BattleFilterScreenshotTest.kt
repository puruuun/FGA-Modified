package io.github.fate_grand_automata.ui.launcher

import android.content.Context
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.capture.CaptureLauncherFixture
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.SupportFilterSettings
import io.github.fate_grand_automata.capture.SupportIdLookup
import io.github.fate_grand_automata.capture.SupportListFilterState
import io.github.fate_grand_automata.capture.SupportListLastResult
import io.github.fate_grand_automata.capture.buildSupportFilter
import io.github.fate_grand_automata.prefs.core.SupportFilterServer
import io.github.fate_grand_automata.scripts.capture.SupportListCounts
import io.github.fate_grand_automata.scripts.enums.BondCEEffectEnum
import io.github.fate_grand_automata.scripts.enums.RefillResourceEnum
import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.assertNotNull

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class BattleFilterScreenshotTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    @After fun reset() {
        CaptureTracker.setRunning(false)
        SupportListFilterState.clearResults()
    }

    @Test fun tablet() = launch(820, 661, "ko")

    @Test fun tabletNight() = launch(820, 661, "ko", dark = true)

    @Test fun landscape() = launch(960, 540, "ko")

    @Test fun wide() = launch(1008, 432, "ja")

    @Test fun compact() = launch(640, 360, "en")

    private fun launch(width: Int, height: Int, locale: String, dark: Boolean = false) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val server = if (locale == "ja") SupportFilterServer.JP else SupportFilterServer.KR
        val fixture = CaptureLauncherFixture(context, server.game)
        val prefs = fixture.core
        CaptureTracker.setRunning(true)
        prefs.captureTrackerEnabled.set(true)
        prefs.supportFilter(server).enabled.set(true)
        val config = prefs.forBattleConfig("capture-launcher")
        config.name.set("90++")
        config.folder.set("Grand")
        fixture.bond.ignoredCharacters.set(emptySet())
        listOf("90", "90+", "90★★", "QP", "Raid").forEach {
            val id = "script-$it"
            prefs.battleConfigList.set(prefs.battleConfigList.get() + id)
            prefs.forBattleConfig(id).name.set(it)
        }
        fixture.prefs.selectedServerConfigPref.apply {
            useTeapot = true
            updateResources(setOf(RefillResourceEnum.Copper))
        }
        config.support.apply {
            preferredServants.set(setOf("Artoria (Caster)"))
            preferredCEs.set(setOf("Black Grail.png", "Chaldea Lunchtime.png", "Chaldea Teatime.png"))
            mlb.set(true)
            maxAscended.set(true)
            skill1Max.set(true)
            skill2Max.set(true)
            skill3Max.set(true)
            appendSkillCheck.set(true)
            appendSkillsMax[1].set(true)
            minimumNpLevel.set(2)
            npLevelCheck.set(true)
            grandServant.set(true)
            grandScore16Check.set(true)
            bondCEEffect.set(BondCEEffectEnum.Default)
            requireBothNormalAndRewardMatch.set(true)
            friendsOnly.set(true)
        }
        prefs.addSupportFilterProfile("Event", "event")
        val catalogs = File(context.cacheDir, "support-catalogs").apply { mkdirs() }
        File(catalogs, "${server.name}-servant.json").writeText(
            """[{"id":504500,"collectionNo":284,"name":"Caster","type":"normal","className":"caster","rarity":5}]""",
        )
        val settings = SupportFilterSettings.of(config.support)
        val build = buildSupportFilter(settings, SupportIdLookup.load(context))
        assertNotNull(build.applied, "Cannot render the sample filter for $server: ${build::class.simpleName}")
        compose.shoot("battle-filter", "launcher", width, height, locale = locale, dark = dark, beforeCapture = {
            val result = SupportListFilterState[server].result
            result.record(result.revision, SupportListLastResult.Result.Filtered(SupportListCounts(20, 1, 180, 1)))
        }) {
            ScriptLauncher(ScriptModeEnum.Battle, {}, fixture.prefs, prefs, initialPanel = LauncherPanel.SupportFilter)
        }
    }
}
