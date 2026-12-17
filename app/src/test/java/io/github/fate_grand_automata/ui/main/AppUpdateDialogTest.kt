package io.github.fate_grand_automata.ui.main

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.ui.screenshotRules
import io.github.fate_grand_automata.update.UpdateUiState
import io.github.fate_grand_automata.util.GitHubUpdate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class AppUpdateDialogTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)

    private val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val update = GitHubUpdate(
        "1.8.7",
        "https://github.com/puruuun/FGA-Modified/releases/tag/v1.8.7",
        "FGA-mod-1.8.7-arm.apk",
        "https://github.com/puruuun/FGA-Modified/releases/download/v1.8.7/FGA-mod-1.8.7-arm.apk",
        126818938,
        "ab".repeat(32),
    )

    private fun show(state: UpdateUiState, wifiOnly: Boolean) = compose.setContent {
        AppUpdateDialogContent(
            state = state,
            wifiOnly = wifiOnly,
            onUpdateNow = {},
            onLater = {},
            onSkip = {},
            onDismiss = {},
            onCancelDownload = {},
            onUnknownSourcesHandled = {},
        )
    }

    @Test fun withoutInAppInstallOnlyOpenReleaseLaterAndSkipAreOffered() {
        show(UpdateUiState(update = update, inAppInstall = false), false)
        compose.onNodeWithTag("update-now").assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.github_update_open)).assertExists()
        compose.onNodeWithText(context.getString(R.string.github_update_later)).assertExists()
        compose.onNodeWithText(context.getString(R.string.github_update_skip)).assertExists()
    }

    @Test fun onAMeteredNetworkWithoutTheMobileDataOptionUpdateNowWaitsForWifi() {
        show(UpdateUiState(update = update, inAppInstall = true), true)
        compose.onNodeWithTag("update-now").assertIsNotEnabled()
        compose.onNodeWithText(context.getString(R.string.github_update_wifi_only)).assertExists()
    }

    @Test fun onWifiUpdateNowIsEnabledWithoutTheLine() {
        show(UpdateUiState(update = update, inAppInstall = true), false)
        compose.onNodeWithTag("update-now").assertIsEnabled()
        compose.onNodeWithTag("update-wifi-only").assertDoesNotExist()
    }

    @Test fun aDownloadedUpdateIsNotHeldForWifi() {
        show(UpdateUiState(update = update, inAppInstall = true, ready = true), false)
        compose.onNodeWithTag("update-now").assertIsEnabled()
    }
}
