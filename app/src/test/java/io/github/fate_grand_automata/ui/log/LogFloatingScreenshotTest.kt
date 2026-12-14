package io.github.fate_grand_automata.ui.log

import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.fate_grand_automata.battlelog.battleLogFixture
import io.github.fate_grand_automata.capture.outsideFixture
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.ui.shoot
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class LogFloatingScreenshotTest(private val width: Int, private val height: Int) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}x{1}")
        fun sizes() = listOf(arrayOf<Any>(360, 800), arrayOf<Any>(1020, 800))
    }
    private val rule = createComposeRule()

    @get:Rule val rules = screenshotRules(rule)
    private val battle = battleLogFixture("battle").copy(configName = "이벤트 주회", accountName = "샘플")
    private val older = battleLogFixture("older").copy(configName = "프리퀘스트", endedAt = 1, accountName = "샘플")
    private val outside = outsideFixture().copy(accountName = "샘플")

    @androidx.compose.runtime.Composable
    private fun Logs() = LogScreenContent(listOf(battle, older), {}, {}, openOutsideEntries = listOf(outside))

    @Test fun normal() = rule.shoot("log-floating", "Normal", width, height, false, "ko") { Logs() }

    @Test fun deleteMode() = rule.shoot("log-floating", "DeleteMode", width, height, false, "ko", beforeCapture = {
        rule.longPressCard("log-card:battle")
    }) { Logs() }

    @Test fun deleteModeDark() = rule.shoot(
        "log-floating",
        "DeleteModeDark",
        width,
        height,
        true,
        "ko",
        beforeCapture = { rule.longPressCard("log-card:battle") },
    ) { Logs() }
}
