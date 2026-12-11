package io.github.fate_grand_automata.ui.log

import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.fate_grand_automata.capture.AtlasBasic
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.scripts.capture.GainedItem
import io.github.fate_grand_automata.scripts.capture.RunGains
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

internal val battleDropNames = GameNameMap(
    servants = mapOf(100L to "플레이어블 서번트"),
    svtData = mapOf(
        100L to AtlasBasic(100, "플레이어블 서번트", "normal", "saber"),
        9701500L to
            AtlasBasic(
                9701500,
                "예지의 업화",
                "combineMaterial",
                "saber",
                icon = "https://static.atlasacademy.io/KR/Faces/f_9701500.png",
            ),
        9707500L to AtlasBasic(9707500, "예지의 업화", "combineMaterial", "all"),
        9500100L to AtlasBasic(9500100, "황금 포우", "statusUp"),
    ),
)

internal fun battleDropGains() = RunGains(
    items = listOf(
        GainedItem(1, 100, 1),
        GainedItem(1, 9701500, 3),
        GainedItem(1, 9707500, 2),
        GainedItem(1, 9500100, 5),
        GainedItem(1, 9999999, 1),
    ),
)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [32], qualifiers = "ko-w360dp-h800dp-hdpi")
class BattleDropNamesTest {
    private val rule = createComposeRule()

    @get:Rule val rules = screenshotRules(rule)

    @Test fun type1DropsUseServantEmberFouNamesAndOnlyUnknownIdsFallBack() {
        var actual = emptyList<String>()
        rule.setContent {
            actual =
                battleResources(battleDropGains()).map { resourceName(it.type, it.id, battleDropNames) }
        }
        rule.runOnIdle {
            assertEquals(
                listOf(
                    "예지의 업화 (세이버)",
                    "예지의 업화 (전체)",
                    "황금 포우",
                    "플레이어블 서번트",
                    "Servant #9999999",
                ).sorted(),
                actual.sorted(),
            )
        }
    }

    @Test fun type1WithoutSvtDataStillFallsBackToServantId() {
        var name = ""
        rule.setContent { name = resourceName(1, 9701500, battleDropNames.copy(svtData = emptyMap())) }
        rule.runOnIdle { assertEquals("Servant #9701500", name) }
    }
}
