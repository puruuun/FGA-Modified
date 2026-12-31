package io.github.fate_grand_automata.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.fate_grand_automata.ui.prefs.LanguagePref
import io.github.fate_grand_automata.ui.prefs.systemApplicationLanguage
import org.robolectric.RuntimeEnvironment

internal val ScreenshotWidths = listOf(360, 600, 840, 1280, 1600)

internal const val SCREENSHOT_DIR = "build/outputs/roborazzi"

internal fun ComposeContentTestRule.shoot(
    folder: String,
    name: String,
    widthDp: Int,
    heightDp: Int,
    dark: Boolean = false,
    locale: String? = null,
    density: String = "hdpi",
    beforeCapture: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    RuntimeEnvironment.setQualifiers(
        "${locale?.let {
            "$it-"
        } ?: ""}w${widthDp}dp-h${heightDp}dp-${if (dark) "night" else "notnight"}-$density",
    )

    if (locale != null) LanguagePref().set(systemApplicationLanguage())

    setContent {
        FGATheme(darkTheme = dark) {
            content()
        }
    }
    waitForIdle()
    beforeCapture()
    mainClock.advanceTimeBy(500)
    waitForIdle()

    onRoot().captureRoboImage(
        "$SCREENSHOT_DIR/$folder/${name}_${widthDp}x${heightDp}dp${locale?.let {
            "_$it"
        } ?: ""}${if (dark) "_dark" else ""}.png",
    )
}

internal class ComposeHostActivityRule : org.junit.rules.TestWatcher() {
    override fun starting(description: org.junit.runner.Description) {
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        org.robolectric.Shadows.shadowOf(app.packageManager).addActivityIfNotPresent(
            android.content.ComponentName(app.packageName, androidx.activity.ComponentActivity::class.java.name),
        )
    }
}

internal fun screenshotRules(composeRule: ComposeContentTestRule): org.junit.rules.RuleChain =
    org.junit.rules.RuleChain.outerRule(ComposeHostActivityRule()).around(composeRule)

internal fun ComposeContentTestRule.captureBitmap(): android.graphics.Bitmap =
    onRoot().captureToImage().asAndroidBitmap().copy(android.graphics.Bitmap.Config.ARGB_8888, false)
