package io.github.fate_grand_automata

import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.fate_grand_automata.runner.ScriptRunnerService
import io.github.fate_grand_automata.ui.prefs.LanguagePref
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.util.FakedComposeView
import io.github.fate_grand_automata.util.showOverlayDialog
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "zh-rCN-w800dp-h360dp-land-hdpi")
class LanguageOverlayTest {
    private val compose = createComposeRule()

    @get:Rule
    val rules = screenshotRules(compose)

    @Test
    fun anOpenOverlayUsesTheNewChoiceWithoutReopening() {
        val (overlay, dialog) = compose.runOnIdle {
            LanguagePref().set("ja")
            val service = Robolectric.buildService(ScriptRunnerService::class.java).get()
            val overlay = FakedComposeView(service) {
                Text(stringResource(R.string.notification_stop))
            }
            overlay to showOverlayDialog(service) { setView(overlay.view) }
        }
        try {
            compose.onNodeWithText("停止").assertIsDisplayed()
            compose.runOnIdle { LanguagePref().set("ko") }
            compose.onNodeWithText("멈춤").assertIsDisplayed()
            compose.onNodeWithText("停止").assertDoesNotExist()
        } finally {
            compose.runOnIdle {
                dialog.dismiss()
                overlay.close()
            }
        }
    }
}
